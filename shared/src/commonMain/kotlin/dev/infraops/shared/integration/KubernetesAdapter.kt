package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.DataValue
import dev.infraops.shared.model.MachineSummary
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.ProductSummary
import dev.infraops.shared.model.ResourceCount
import dev.infraops.shared.model.SummaryNotice
import dev.infraops.shared.network.ApiCallException
import dev.infraops.shared.network.JsonApiClient
import dev.infraops.shared.network.apiResult
import dev.infraops.shared.platform.currentEpochMillis
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.coroutines.CancellationException

/**
 * Kubernetes adapter backed by the Kubernetes JSON API. Discovery and RBAC are
 * consulted at runtime; a missing API or permission is reported as unavailable
 * instead of being presented as an empty resource set.
 */
class KubernetesAdapter : ProductAdapter {
    override val product: ProductId = ProductId.KUBERNETES
    override val features: List<FeatureDefinition> = featuresFor(product)

    override suspend fun verify(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<Verification> = apiResult {
        validateConnection(profile, credentials)
        val client = client(profile, credentials)
        val version = try {
            client.get<JsonObject>("version")
        } catch (error: ApiCallException) {
            // A 403 means the API server accepted the bearer token but RBAC
            // denied this particular verification read. A 401 is rejected.
            if (error.error.statusCode == 403) {
                return@apiResult Verification(profile.displayName.ifBlank { hostLabel(profile) }, profile.endpoint)
            }
            throw error
        }
        try {
            client.get<JsonObject>("api/v1/nodes")
        } catch (error: ApiCallException) {
            if (error.error.statusCode == 401) throw error
            if (error.error.statusCode != 403) throw error
        }
        val gitVersion = version.string("gitVersion")
        Verification(
            suggestedName = profile.displayName.ifBlank { hostLabel(profile) },
            normalizedEndpoint = profile.endpoint.trimEnd('/'),
            productVersion = gitVersion,
        )
    }

    override suspend fun loadSummary(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<ProductSummary> = apiResult {
        validateConnection(profile, credentials)
        val client = client(profile, credentials)
        val nodes = client.get<JsonObject>("api/v1/nodes").items()
        val podsResult = readItemsOrNull(client, "api/v1/pods")
        val namespacesResult = readItemsOrNull(client, "api/v1/namespaces")
        val deploymentsResult = readItemsOrNull(client, "apis/apps/v1/deployments")
        val metricsResult = readMetrics(client, "apis/metrics.k8s.io/v1beta1/nodes")

        val capacities = nodes.mapNotNull { it.obj("status")?.obj("capacity") }
        val cpuCapacity = capacities.sumOf { it.quantity("cpu") ?: 0.0 }
        val memoryCapacity = capacities.sumOf { it.quantity("memory") ?: 0.0 }.toLongOrNull()
        val metrics = metricsResult.items
        val nodeNames = nodes.mapNotNull { it.obj("metadata")?.string("name") }
        val cpuSamplesByNode = metrics.mapNotNull { metric ->
            val name = metric.obj("metadata")?.string("name")
            val usage = metric.obj("usage")?.quantity("cpu")
                ?.takeIf { it.isFinite() && it >= 0.0 }
            if (name == null || usage == null) null else name to usage
        }.groupBy({ it.first }, { it.second })
        val validCpuSampleCount = nodeNames.count { cpuSamplesByNode[it]?.size == 1 }
        val hasCompleteCpuMetrics = nodes.isNotEmpty() &&
            nodeNames.size == nodes.size &&
            metrics.size == nodes.size &&
            cpuSamplesByNode.keys == nodeNames.toSet() &&
            validCpuSampleCount == nodeNames.size
        val cpuUsage = if (hasCompleteCpuMetrics) {
            cpuSamplesByNode.values.sumOf { it.single() }.takeIf(Double::isFinite)
        } else null
        val memorySamplesByNode = metrics.mapNotNull { metric ->
            val name = metric.obj("metadata")?.string("name")
            val usage = metric.obj("usage")?.quantity("memory")
                ?.takeIf { it.isFinite() && it >= 0.0 }
            if (name == null || usage == null) null else name to usage
        }.groupBy({ it.first }, { it.second })
        val validMemorySampleCount = nodeNames.count { memorySamplesByNode[it]?.size == 1 }
        val hasCompleteMemoryMetrics = nodes.isNotEmpty() &&
            nodeNames.size == nodes.size &&
            metrics.size == nodes.size &&
            memorySamplesByNode.keys == nodeNames.toSet() &&
            validMemorySampleCount == nodeNames.size
        val memoryUsage = if (hasCompleteMemoryMetrics) {
            memorySamplesByNode.values.sumOf { it.single() }.toLongOrNull()
        } else null
        val memoryUsageValue = when {
            !metricsResult.available -> DataValue.Unavailable(metricsResult.error ?: "Metrics API is unavailable")
            metrics.isEmpty() -> DataValue.Unavailable("Metrics API returned no node metrics")
            !hasCompleteMemoryMetrics -> DataValue.Unavailable(
                "Memory metrics are incomplete or do not match the listed nodes ($validMemorySampleCount/${nodes.size} valid node samples)",
            )
            memoryUsage == null -> DataValue.Unavailable("Memory metrics total is outside the supported range")
            else -> DataValue.Available(memoryUsage)
        }
        val cpuPercent = when {
            !metricsResult.available -> DataValue.Unavailable(metricsResult.error ?: "Metrics API is unavailable")
            metrics.isEmpty() -> DataValue.Unavailable("Metrics API returned no node metrics")
            !hasCompleteCpuMetrics -> DataValue.Unavailable(
                "CPU metrics are incomplete or do not match the listed nodes ($validCpuSampleCount/${nodes.size} valid node samples)",
            )
            cpuUsage == null -> DataValue.Unavailable("CPU metrics total is outside the supported range")
            cpuCapacity > 0 -> DataValue.Available((cpuUsage / cpuCapacity * 100.0).coerceIn(0.0, 100.0))
            else -> DataValue.Unavailable("Metrics API returned no node metrics")
        }
        val readyNodes = nodes.count { it.nodeReady() }
        val incompleteDeployments = deploymentsResult.items.count { deployment ->
            val desired = (deployment.obj("spec")?.int("replicas") ?: 1).coerceAtLeast(0)
            val ready = (deployment.obj("status")?.int("readyReplicas") ?: 0).coerceAtLeast(0)
            ready < desired
        }.takeIf { deploymentsResult.available } ?: 0
        val attentionLinks = buildList {
            if (readyNodes < nodes.size) {
                val count = nodes.size - readyNodes
                add(SummaryNotice("$count node${if (count == 1) "" else "s"} not Ready", "nodes"))
            }
            if (incompleteDeployments > 0) {
                add(SummaryNotice("$incompleteDeployments deployment${if (incompleteDeployments == 1) "" else "s"} not fully ready", "workloads"))
            }
            var attentionPods = 0
            podsResult.items.forEach { pod ->
                val phase = pod.obj("status")?.string("phase")
                val waiting = pod.containerStatuses().any { it.obj("state")?.obj("waiting") != null }
                val restarts = pod.containerStatuses().sumOf { it.int("restartCount") ?: 0 }
                if (phase == "Failed" || phase == "Unknown" || waiting || restarts >= 5) {
                    attentionPods++
                }
            }
            if (attentionPods > 0) {
                val podLabel = "$attentionPods pod${if (attentionPods == 1) "" else "s"}"
                add(SummaryNotice("$podLabel ${if (attentionPods == 1) "needs" else "need"} attention", "workloads"))
            }
            if (podsResult.error != null) add(SummaryNotice("Pod status unavailable", "workloads"))
        }
        ProductSummary.Machine(
            MachineSummary(
                cpuPercent = cpuPercent,
                cpuLabel = if (cpuCapacity > 0) {
                    DataValue.Available("${formatNumber(cpuCapacity)} cores · ${nodes.size} ${if (nodes.size == 1) "node" else "nodes"}")
                } else DataValue.Missing,
                memoryUsedBytes = memoryUsageValue,
                memoryTotalBytes = memoryCapacity?.let { DataValue.Available(it) } ?: DataValue.Missing,
                loadAverage = DataValue.Missing,
                counts = listOf(
                    ResourceCount("Nodes", DataValue.Available(nodes.size)),
                    ResourceCount("Ready nodes", DataValue.Available(readyNodes)),
                    countValue("Pods", podsResult),
                    countValue("Namespaces", namespacesResult),
                ),
                attention = attentionLinks.map { it.message },
                attentionLinks = attentionLinks,
            ),
        )
    }

    override suspend fun loadFeature(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): InfraResult<FeatureContent> = apiResult {
        validateConnection(profile, credentials)
        val client = client(profile, credentials)
        when {
            featureId == "overview" -> loadOverview(client)
            featureId == "nodes" -> loadNodes(client)
            featureId == "workloads" -> loadWorkloads(client)
            featureId.startsWith("pod:") -> loadPodLogs(client, featureId.removePrefix("pod:"))
            featureId.startsWith("pod-terminal:") -> loadPodTerminalDetails(client, featureId.removePrefix("pod-terminal:"))
            featureId.startsWith("rollout:") -> loadDeploymentRolloutHistory(client, featureId.removePrefix("rollout:"))
            featureId == "resources" -> loadResources(client)
            featureId.startsWith("resource:") -> loadResourceObjects(client, featureId.removePrefix("resource:"))
            featureId.startsWith("object:") -> loadResourceObjectDetails(client, featureId.removePrefix("object:"))
            featureId.startsWith("helm:") -> loadHelmReleaseDetails(client, featureId.removePrefix("helm:"))
            featureId == "manifests" -> FeatureContent(
                "Manifests",
                fields = mapOf(
                    "Apply mode" to "Kubernetes server-side apply",
                    "Format" to "YAML or JSON, including multi-document streams and Kubernetes List objects",
                    "Safety" to "Parse and review every resource before applying; invalid input sends no writes",
                ),
                warning = "Opening this screen never applies a manifest. Preview the parsed resources and confirm separately before applying.",
            )
            featureId == "helm" -> loadHelmReleases(client)
            else -> throw IllegalArgumentException("Unsupported Kubernetes feature: $featureId")
        }
    }

    override suspend fun performAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): InfraResult<ActionReceipt> = apiResult {
        validateConnection(profile, credentials)
        if (action.requiresConfirmation && !action.isConfirmed()) {
            throw IllegalArgumentException("Confirm this Kubernetes action before continuing")
        }
        val client = client(profile, credentials)
        when (action.id) {
            "k8s.workload.restart", "workload.restart", "restart" -> restart(client, action)
            "k8s.workload.scale", "workload.scale", "scale" -> scale(client, action)
            "k8s.rollout.rollback", "rollout.rollback" -> rollback(client, action)
            "k8s.node.drain.preflight", "node.drain.preflight" -> drainPreflight(client, action)
            "k8s.node.drain", "node.drain" -> drain(client, action)
            "k8s.manifest.preview", "manifest.preview" -> previewManifests(client, action)
            "k8s.manifest.apply", "manifest.apply", "apply" -> applyManifests(client, action)
            "k8s.resource.delete", "resource.delete", "delete" -> deleteResource(client, action)
            "k8s.resource.edit", "resource.edit" -> editResource(client, action)
            else -> throw IllegalArgumentException("Unsupported Kubernetes action: ${action.id}")
        }
    }

    private suspend fun loadOverview(client: JsonApiClient): FeatureContent {
        val nodes = client.get<JsonObject>("api/v1/nodes").items()
        val pods = readItemsOrNull(client, "api/v1/pods")
        val namespaces = readItemsOrNull(client, "api/v1/namespaces")
        val deployments = readItemsOrNull(client, "apis/apps/v1/deployments")
        val metrics = readMetrics(client, "apis/metrics.k8s.io/v1beta1/nodes")
        val ready = nodes.count { it.nodeReady() }
        val desiredReplicas = deployments.items.sumOf { (it.obj("spec")?.int("replicas") ?: 1).coerceAtLeast(0).toLong() }
        val readyReplicas = deployments.items.sumOf { (it.obj("status")?.int("readyReplicas") ?: 0).coerceAtLeast(0).toLong() }
        val incompleteDeployments = deployments.items.count { deployment ->
            val desired = (deployment.obj("spec")?.int("replicas") ?: 1).coerceAtLeast(0)
            val ready = (deployment.obj("status")?.int("readyReplicas") ?: 0).coerceAtLeast(0)
            ready < desired
        }
        val fields = linkedMapOf(
            "Nodes" to "${nodes.size}",
            "Ready nodes" to "$ready/${nodes.size}",
            "Pods" to (pods.count?.toString() ?: "Unavailable"),
            "Namespaces" to (namespaces.count?.toString() ?: "Unavailable"),
            "Deployments" to (deployments.count?.toString() ?: "Unavailable"),
            "Deployment readiness" to if (deployments.available) "$readyReplicas/$desiredReplicas" else "Unavailable",
            "Deployments not fully ready" to if (deployments.available) incompleteDeployments.toString() else "Unavailable",
            "Node metrics" to if (metrics.available) "Available" else "Unavailable",
        )
        val warnings = listOfNotNull(
            pods.error?.let { "Pods: $it" },
            namespaces.error?.let { "Namespaces: $it" },
            deployments.error?.let { "Deployments: $it" },
            metrics.error?.let { "Metrics: $it" },
        )
        return FeatureContent("Cluster overview", items = nodes.map { nodeItem(it) }, fields = fields, warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("; "))
    }

    private suspend fun loadNodes(client: JsonApiClient): FeatureContent {
        val nodes = client.get<JsonObject>("api/v1/nodes").items()
        val podsResult = readItemsOrNull(client, "api/v1/pods")
        val clusterRules = readPermissionRules(client, null)
        val namespaceRules = mutableMapOf<String, PermissionRules>()
        val permissionWarnings = linkedSetOf<String>()
        clusterRules.error?.let(permissionWarnings::add)
        val nodeItems = nodes.map { node ->
            val name = node.obj("metadata")?.string("name")
            val patchPermission = if (name.isNullOrBlank()) PermissionState.UNKNOWN else
                clusterRules.allows("", "nodes", "patch", name)
            val assignedPods = if (podsResult.available && !name.isNullOrBlank()) {
                podsResult.items.filter { it.obj("spec")?.string("nodeName") == name }
            } else emptyList()
            var drainPermission = patchPermission
            var permissionError = clusterRules.error ?: podsResult.error
            if (drainPermission == PermissionState.ALLOWED && !podsResult.available) {
                drainPermission = PermissionState.UNKNOWN
            }
            if (drainPermission == PermissionState.ALLOWED) {
                assignedPods.forEach { pod ->
                    val metadata = pod.obj("metadata")
                    val namespace = metadata?.string("namespace") ?: "default"
                    val podName = metadata?.string("name")
                    val staticPod = metadata?.obj("annotations")?.string("kubernetes.io/config.mirror") != null
                    val daemonSetPod = metadata?.array("ownerReferences").orEmpty().any { it.string("kind") == "DaemonSet" }
                    if (staticPod || daemonSetPod) return@forEach
                    val rules = if (!podName.isNullOrBlank() && isSafeSegment(namespace)) {
                        namespaceRules[namespace]
                            ?: readPermissionRules(client, namespace).also { namespaceRules[namespace] = it }
                    } else PermissionRules.unavailable("A scheduled pod identity is unavailable")
                    rules.error?.let { permissionWarnings += "$namespace: $it" }
                    val evictionPermission = if (podName.isNullOrBlank()) PermissionState.UNKNOWN else
                        rules.allows("", "pods/eviction", "create", podName)
                    if (evictionPermission == PermissionState.DENIED) {
                        drainPermission = PermissionState.DENIED
                        permissionError = "The token cannot evict pod $namespace/${podName.orEmpty()}"
                        return@forEach
                    }
                    if (evictionPermission == PermissionState.UNKNOWN && drainPermission != PermissionState.DENIED) {
                        drainPermission = PermissionState.UNKNOWN
                        permissionError = rules.error
                    }
                }
            }
            nodeItem(node, drainPermission, permissionError)
        }
        return FeatureContent(
            "Nodes",
            nodeItems,
            fields = mapOf(
                "Node count" to nodes.size.toString(),
                "Pods available for drain permission review" to if (podsResult.available) podsResult.count.toString() else "Unavailable",
            ),
            warning = buildList {
                podsResult.error?.let { add("Node drain permission review is incomplete because pods could not be listed: $it") }
                permissionWarnings.forEach { add("Node drain permission review: $it") }
            }.takeIf { it.isNotEmpty() }?.joinToString("; "),
        )
    }

    private fun nodeItem(
        node: JsonObject,
        drainPermission: PermissionState? = null,
        permissionError: String? = null,
    ): FeatureItem {
        val metadata = node.obj("metadata")
        val status = node.obj("status")
        val conditions = status?.array("conditions").orEmpty()
        val ready = conditions.firstOrNull { it.string("type") == "Ready" }
        val reason = ready?.string("reason") ?: ready?.string("message")
        val capacity = status?.obj("capacity")
        val allocatable = status?.obj("allocatable")
        val cpuCapacity = capacity?.quantity("cpu")
        val cpuAllocatable = allocatable?.quantity("cpu")
        val memoryCapacity = capacity?.quantity("memory")
        val memoryAllocatable = allocatable?.quantity("memory")
        val addresses = status?.array("addresses").orEmpty()
        val internalIp = addresses.firstOrNull { it.string("type") == "InternalIP" }?.string("address")
        val roles = metadata?.obj("labels")?.keys.orEmpty()
            .filter { it.startsWith("node-role.kubernetes.io/") }
            .map { it.substringAfterLast('/') }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("worker") }
        val fields = linkedMapOf<String, String?>(
            "API version" to "v1",
            "Resource key" to "core/v1/nodes",
            "Roles" to roles.joinToString(", "),
            "Internal IP" to internalIp,
            "Kubernetes version" to status?.obj("nodeInfo")?.string("kubeletVersion"),
            "CPU capacity" to capacity?.string("cpu"),
            "CPU allocatable" to allocatable?.string("cpu"),
            "CPU allocatable fraction" to allocatableFraction(cpuAllocatable, cpuCapacity),
            "Memory capacity" to capacity?.string("memory"),
            "Memory allocatable" to allocatable?.string("memory"),
            "Memory allocatable fraction" to allocatableFraction(memoryAllocatable, memoryCapacity),
            "Ephemeral storage capacity" to capacity?.string("ephemeral-storage"),
            "Ephemeral storage allocatable" to allocatable?.string("ephemeral-storage"),
            "Pod capacity" to capacity?.string("pods"),
            "Conditions" to conditions.joinToString { "${it.string("type")}: ${it.string("status")}" },
            "Taints" to node.obj("spec")?.array("taints")?.joinToString { "${it.string("key")}${it.string("value")?.let { value -> "=$value" }.orEmpty()}:${it.string("effect")}" },
            "RBAC drain permission" to drainPermission?.label,
            "RBAC permission detail" to permissionError,
        )
        return FeatureItem(
            id = metadata?.string("name") ?: "unknown-node",
            title = metadata?.string("name") ?: "Unnamed node",
            subtitle = listOfNotNull(roles.joinToString(", "), internalIp).joinToString(" · "),
            status = if (ready?.string("status") == "True") "Ready" else "NotReady${reason?.let { " · $it" }.orEmpty()}",
            fields = fields,
        )
    }

    private fun allocatableFraction(allocatable: Double?, capacity: Double?): String? {
        if (allocatable == null || capacity == null || !allocatable.isFinite() || !capacity.isFinite() || capacity <= 0.0) return null
        val fraction = allocatable / capacity
        return fraction.takeIf { it.isFinite() && it in 0.0..1.0 }?.toString()
    }

    private suspend fun loadWorkloads(client: JsonApiClient): FeatureContent {
        val sources = listOf(
            "Pods" to "api/v1/pods",
            "Deployments" to "apis/apps/v1/deployments",
            "StatefulSets" to "apis/apps/v1/statefulsets",
            "DaemonSets" to "apis/apps/v1/daemonsets",
            "Jobs" to "apis/batch/v1/jobs",
            "CronJobs" to "apis/batch/v1/cronjobs",
        )
        val discovery = discoverResources(client)
        val results = sources.map { (label, path) -> label to readItemsOrNull(client, path) }
        val permissionRulesByNamespace = mutableMapOf<String, PermissionRules>()
        val permissionWarnings = linkedSetOf<String>()
        val items = mutableListOf<FeatureItem>()
        results.forEach { (label, result) ->
            val resource = discovery.resources.firstOrNull { it.apiVersion == workloadApiVersion(label) && it.name == workloadResourceName(label) }
            result.items.forEach { item ->
                val metadata = item.obj("metadata")
                val namespace = metadata?.string("namespace") ?: "default"
                val name = metadata?.string("name")
                val group = resource?.group.orEmpty()
                val plural = resource?.name.orEmpty()
                val rules = if (resource != null && !name.isNullOrBlank() && isSafeSegment(namespace)) {
                    permissionRulesByNamespace[namespace]
                        ?: readPermissionRules(client, namespace).also { permissionRulesByNamespace[namespace] = it }
                } else PermissionRules.unavailable("Resource discovery or object identity is unavailable")
                rules.error?.let { permissionWarnings += "$namespace: $it" }
                val permissions = if (resource != null && !name.isNullOrBlank()) {
                    mapOf(
                        "patch" to rules.allows(group, plural, "patch", name),
                        "delete" to rules.allows(group, plural, "delete", name),
                    )
                } else emptyMap()
                items += workloadItem(label, item, resource?.verbs, permissions, rules.error)
            }
        }
        val fields = results.associate { (label, result) -> label to (result.count?.toString() ?: "Unavailable") }
        val warnings = buildList {
            results.filter { it.second.error != null }.forEach { (label, result) -> add("$label: ${result.error}") }
            discovery.warning()?.let { add("API discovery incomplete: $it") }
            permissionWarnings.forEach { add("RBAC action availability: $it") }
        }
        return FeatureContent(
            "Workloads",
            items,
            fields,
            warnings.takeIf { it.isNotEmpty() }?.joinToString("; "),
        )
    }

    private fun workloadItem(
        kind: String,
        item: JsonObject,
        verbs: Set<String>? = null,
        permissions: Map<String, PermissionState> = emptyMap(),
        permissionError: String? = null,
    ): FeatureItem {
        val metadata = item.obj("metadata")
        val namespace = metadata?.string("namespace") ?: "default"
        val name = metadata?.string("name") ?: "unknown"
        val status = item.obj("status")
        val spec = item.obj("spec")
        val podScheduled = status?.array("conditions")?.firstOrNull { it.string("type") == "PodScheduled" }
        val unschedulable = kind == "Pods" && podScheduled?.string("status") == "False"
        val schedulingMessage = podScheduled?.string("message") ?: podScheduled?.string("reason")
        val phase = when (kind) {
            "Pods" -> {
                val reason = status?.string("reason") ?: status?.array("containerStatuses")
                    ?.firstNotNullOfOrNull { it.obj("state")?.obj("waiting")?.string("reason") }
                if (unschedulable) "Unschedulable" else reason ?: status?.string("phase") ?: "Unknown"
            }
            "Deployments", "StatefulSets", "DaemonSets" -> {
                val desired = if (kind == "DaemonSets") status?.int("desiredNumberScheduled") else spec?.int("replicas") ?: 1
                val ready = if (kind == "DaemonSets") status?.int("numberReady") else status?.int("readyReplicas") ?: 0
                when {
                    desired == null || ready == null -> "Unknown"
                    ready == desired -> "Available"
                    else -> "Progressing"
                }
            }
            "Jobs" -> when {
                (status?.int("failed") ?: 0) > 0 -> "Failed"
                status?.string("completionTime") != null -> "Complete"
                else -> "Running"
            }
            else -> if (spec?.bool("suspend") == true) "Suspended" else "Scheduled"
        }
        val restarts = item.containerStatuses().sumOf { it.int("restartCount") ?: 0 }
        val desiredReplicas = when (kind) {
            "Deployments", "StatefulSets" -> spec?.int("replicas") ?: 1
            "DaemonSets" -> status?.int("desiredNumberScheduled")
            else -> null
        }
        val readyReplicas = when (kind) {
            "Deployments", "StatefulSets" -> status?.int("readyReplicas") ?: 0
            "DaemonSets" -> status?.int("numberReady")
            else -> null
        }
        val detail = when (kind) {
            "Pods" -> "$namespace · ${status?.string("phase") ?: "Unknown"}${if (unschedulable) " · Unschedulable" else ""}${if (restarts > 0) " · $restarts restarts" else ""}"
            "Deployments", "StatefulSets" -> "$namespace · ${status?.int("readyReplicas") ?: 0}/${spec?.int("replicas") ?: 1} ready"
            "DaemonSets" -> "${status?.int("numberReady")?.toString() ?: "Unavailable"}/${status?.int("desiredNumberScheduled")?.toString() ?: "Unavailable"} ready"
            "Jobs" -> "$namespace · ${status?.int("succeeded") ?: 0} succeeded · ${status?.int("failed") ?: 0} failed"
            else -> "$namespace · ${spec?.string("schedule") ?: ""}"
        }
        val apiVersion = when (kind) {
            "Pods" -> "v1"
            "Deployments", "StatefulSets", "DaemonSets" -> "apps/v1"
            "Jobs", "CronJobs" -> "batch/v1"
            else -> null
        }
        val group = apiVersion?.substringBefore('/')?.takeUnless { it == apiVersion }.orEmpty()
        val version = apiVersion?.substringAfter('/') ?: "v1"
        val resourceName = when (kind) {
            "Pods" -> "pods"
            "Deployments" -> "deployments"
            "StatefulSets" -> "statefulsets"
            "DaemonSets" -> "daemonsets"
            "Jobs" -> "jobs"
            "CronJobs" -> "cronjobs"
            else -> kind.lowercase()
        }
        val resourceKey = "${group.ifBlank { "core" }}/$version/$resourceName"
        val podSpec = when (kind) {
            "Pods" -> spec
            "CronJobs" -> spec?.obj("jobTemplate")?.obj("spec")?.obj("template")?.obj("spec")
            else -> spec?.obj("template")?.obj("spec")
        }
        val containers = podSpec?.array("containers").orEmpty().mapNotNull { it as? JsonObject }
        return FeatureItem(
            id = "${kind.lowercase()}/$namespace/$name",
            title = name,
            subtitle = detail,
            status = phase,
            fields = mapOf(
                "API version" to apiVersion,
                "Resource key" to resourceKey,
                "Kind" to kind.removeSuffix("s"),
                "Namespace" to namespace,
                "Name" to name,
                "Ready replicas" to readyReplicas?.toString(),
                "Desired replicas" to desiredReplicas?.toString(),
                "UID" to metadata?.string("uid"),
                "Created" to metadata?.string("creationTimestamp"),
                "Restarts" to if (kind == "Pods") restarts.toString() else null,
                "Scheduling" to if (unschedulable) "Unschedulable${schedulingMessage?.let { " · $it" }.orEmpty()}" else null,
                "Succeeded" to if (kind == "Jobs") status?.int("succeeded")?.toString() else null,
                "Failed" to if (kind == "Jobs") status?.int("failed")?.toString() else null,
                "Schedule" to if (kind == "CronJobs") spec?.string("schedule") else null,
                "Labels" to metadata?.obj("labels")?.entries?.joinToString { "${it.key}=${it.value.primitiveText()}" },
                "Node" to spec?.string("nodeName"),
                "Containers" to containers.mapNotNull { it.string("name") }.joinToString(", ").takeIf { it.isNotBlank() },
                "Images" to containers.mapNotNull { it.string("image") }.joinToString(", ").takeIf { it.isNotBlank() },
                "Container ports" to containerPortDescriptions(podSpec).takeIf { it.isNotEmpty() }?.joinToString(", "),
                "API verbs" to verbs?.sorted()?.joinToString(", "),
                "RBAC patch permission" to permissions["patch"]?.label,
                "RBAC delete permission" to permissions["delete"]?.label,
                "RBAC permission detail" to permissionError,
            ),
        )
    }

    private fun workloadApiVersion(kind: String): String? = when (kind) {
        "Pods" -> "v1"
        "Deployments", "StatefulSets", "DaemonSets" -> "apps/v1"
        "Jobs", "CronJobs" -> "batch/v1"
        else -> null
    }

    private fun workloadResourceName(kind: String): String? = when (kind) {
        "Pods" -> "pods"
        "Deployments" -> "deployments"
        "StatefulSets" -> "statefulsets"
        "DaemonSets" -> "daemonsets"
        "Jobs" -> "jobs"
        "CronJobs" -> "cronjobs"
        else -> null
    }

    /** Loads a bounded recent log tail before the screen opens its live follow stream. */
    private suspend fun loadPodLogs(client: JsonApiClient, route: String): FeatureContent {
        val parts = route.split(':', limit = 2)
        require(parts.size == 2 && isSafeSegment(parts[0]) && isSafeSegment(parts[1])) {
            "Pod route must contain a valid namespace and name"
        }
        val (namespace, name) = parts
        val pod = client.get<JsonObject>("api/v1/namespaces/$namespace/pods/$name")
        val metadata = pod.obj("metadata")
        val spec = pod.obj("spec")
        val execRules = readPermissionRules(client, namespace)
        val execPermission = execRules.allows("", "pods/exec", "get", name)
        val portForwardPermission = execRules.allows("", "pods/portforward", "get", name)
        val statuses = pod.containerStatuses()
        val containerNames = spec?.array("containers").orEmpty().mapNotNull { (it as? JsonObject)?.string("name") }
        val container = containerNames.firstOrNull()
        val query = buildList {
            add("tailLines=$POD_LOG_TAIL_LINES")
            add("timestamps=true")
            container?.let { add("container=${it.encodeURLParameter()}") }
        }.joinToString("&")
        val podPath = "api/v1/namespaces/$namespace/pods/$name"
        val logs = try {
            client.request("GET", "$podPath/log?$query")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            return FeatureContent(
                title = "Pod logs · $namespace/$name",
                fields = podLogFields(pod, containerNames, container, null) + podExecPermissionFields(execPermission, portForwardPermission, execRules.error),
                warning = listOfNotNull(
                    "Pod details loaded, but logs are unavailable: ${errorMessage(error)}",
                    execRules.error?.let { "Pod terminal permission is unknown: $it" },
                ).joinToString(" "),
            )
        }
        val boundedLogs = if (logs.length > MAX_POD_LOG_CHARS) {
            "[Older output omitted; showing the last $MAX_POD_LOG_CHARS characters]\n" + logs.takeLast(MAX_POD_LOG_CHARS)
        } else logs
        val statusWarning = statuses.firstOrNull { it.obj("state")?.obj("waiting") != null }
            ?.obj("state")?.obj("waiting")?.string("message")
        return FeatureContent(
            title = "Pod logs · $namespace/$name",
            fields = podLogFields(pod, containerNames, container, boundedLogs) + podExecPermissionFields(execPermission, portForwardPermission, execRules.error),
            warning = buildList {
                if (containerNames.size > 1) add("Showing the first container only: ${container.orEmpty()}.")
                if (containerNames.isEmpty()) add("This pod has no regular containers to read logs from.")
                if (!statusWarning.isNullOrBlank()) add("Container status: $statusWarning")
                if (containerNames.size > 1) add("The live log stream uses the first container by default.")
                if (execPermission == PermissionState.DENIED) add("The token does not have get permission on pods/exec; the terminal action is unavailable.")
                if (portForwardPermission == PermissionState.DENIED) add("The token does not have get permission on pods/portforward; port forwarding is unavailable.")
                execRules.error?.let { add("Pod terminal permission is unknown: $it") }
            }.joinToString(" ").ifBlank { null },
        )
    }

    private suspend fun loadPodTerminalDetails(client: JsonApiClient, route: String): FeatureContent {
        val parts = route.split(':', limit = 2)
        require(parts.size == 2 && isSafeSegment(parts[0]) && isSafeSegment(parts[1])) {
            "Pod terminal route must contain a valid namespace and name"
        }
        val (namespace, name) = parts
        val pod = client.get<JsonObject>("api/v1/namespaces/$namespace/pods/$name")
        val metadata = pod.obj("metadata")
        val spec = pod.obj("spec")
        val containerNames = spec?.array("containers").orEmpty()
            .mapNotNull { (it as? JsonObject)?.string("name") }
        val selected = containerNames.firstOrNull()
        val phase = pod.obj("status")?.string("phase")
        val execRules = readPermissionRules(client, namespace)
        val execPermission = execRules.allows("", "pods/exec", "get", name)
        val portForwardPermission = execRules.allows("", "pods/portforward", "get", name)
        return FeatureContent(
            title = "Pod terminal · $namespace/$name",
            fields = (podLogFields(pod, containerNames, selected, null) + podExecPermissionFields(execPermission, portForwardPermission, execRules.error))
                .filterKeys { it != "Recent log tail" },
            warning = when {
                execPermission == PermissionState.DENIED -> "Kubernetes RBAC denied get pods/exec for $namespace/$name. Grant the required pod exec permission to the service account."
                execRules.error != null -> "Pod exec permission could not be verified: ${execRules.error}"
                phase != "Running" -> "A shell usually requires a running pod. Current phase: ${phase ?: "unknown"}."
                containerNames.isEmpty() -> "This pod has no regular containers available for exec."
                else -> "The terminal starts `sh` through the pods/exec subresource. It requires Kubernetes WebSocket remotecommand support and the service account's pod exec permissions."
            },
        )
    }

    private fun podLogFields(
        pod: JsonObject,
        containerNames: List<String>,
        selectedContainer: String?,
        logs: String?,
    ): Map<String, String?> {
        val metadata = pod.obj("metadata")
        val status = pod.obj("status")
        val spec = pod.obj("spec")
        val containerPorts = containerPortDescriptions(spec).joinToString(", ").takeIf { it.isNotBlank() }
        return linkedMapOf(
            "Namespace" to metadata?.string("namespace"),
            "Pod" to metadata?.string("name"),
            "Phase" to status?.string("phase"),
            "Node" to spec?.string("nodeName"),
            "Pod IP" to status?.string("podIP"),
            "Containers" to containerNames.joinToString(", "),
            "Container ports" to containerPorts,
            "Selected container" to selectedContainer,
            "Recent log tail" to logs?.ifBlank { "No log output was returned." },
        )
    }

    private fun podExecPermissionFields(
        execPermission: PermissionState,
        portForwardPermission: PermissionState?,
        error: String?,
    ): Map<String, String?> = buildMap {
        put("RBAC exec permission", execPermission.label)
        portForwardPermission?.let { put("RBAC port-forward permission", it.label) }
        error?.let { put("RBAC permission detail", it) }
    }

    private fun containerPortDescriptions(podSpec: JsonObject?): List<String> =
        podSpec?.array("containers").orEmpty()
            .mapNotNull { it as? JsonObject }
            .flatMap { container ->
                val containerName = container.string("name") ?: "container"
                container.array("ports").orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { port ->
                    port.int("containerPort")?.let { number ->
                        val protocol = port.string("protocol") ?: "TCP"
                        "$containerName: $number/$protocol"
                    }
                }
            }

    private suspend fun loadDeploymentRolloutHistory(client: JsonApiClient, route: String): FeatureContent {
        val parts = route.split(':', limit = 2)
        require(parts.size == 2 && isSafeSegment(parts[0]) && isSafeSegment(parts[1])) {
            "Rollout route must contain a valid namespace and deployment name"
        }
        val (namespace, name) = parts
        val path = "apis/apps/v1/namespaces/$namespace/deployments/$name"
        val deployment = client.get<JsonObject>(path)
        val metadata = deployment.obj("metadata")
        val spec = deployment.obj("spec")
        val status = deployment.obj("status")
        val rollbackRules = readPermissionRules(client, namespace)
        val rollbackPermission = rollbackRules.allows("apps", "deployments", "patch", name)
        val uid = metadata?.string("uid")
        val currentRevision = metadata?.obj("annotations")?.string("deployment.kubernetes.io/revision")?.toIntOrNull()
        val history = if (uid.isNullOrBlank()) {
            ReadResult(emptyList(), null, available = false, error = "Deployment UID is missing")
        } else {
            readItemsOrNull(client, "apis/apps/v1/namespaces/$namespace/replicasets").let { result ->
                val owned = result.items.filter { replicaSet ->
                    replicaSet.obj("metadata")?.array("ownerReferences")?.any {
                        it.string("uid") == uid && it.string("kind") == "Deployment"
                    } == true
                }
                result.copy(items = owned, count = if (result.available) owned.size else null)
            }
        }
        val items = history.items.mapNotNull { replicaSet ->
            val rsMetadata = replicaSet.obj("metadata") ?: return@mapNotNull null
            val rsStatus = replicaSet.obj("status")
            val rsSpec = replicaSet.obj("spec")
            val revision = rsMetadata?.obj("annotations")?.string("deployment.kubernetes.io/revision")?.toIntOrNull() ?: return@mapNotNull null
            val templateSpec = rsSpec?.obj("template")?.obj("spec")
            val images = templateSpec?.array("containers").orEmpty().mapNotNull { (it as? JsonObject)?.string("image") }
            val desired = rsSpec?.int("replicas") ?: 0
            FeatureItem(
                id = "revision:$revision",
                title = "Revision $revision",
                subtitle = listOfNotNull(rsMetadata.string("name"), rsMetadata.string("creationTimestamp"), "${rsStatus?.int("readyReplicas") ?: 0}/$desired ready").joinToString(" · "),
                status = if (revision == currentRevision) "Current" else "Previous",
                fields = mapOf(
                    "Revision" to revision.toString(),
                    "Deployment" to name,
                    "Namespace" to namespace,
                    "ReplicaSet" to rsMetadata.string("name"),
                    "Desired replicas" to desired.toString(),
                    "Ready replicas" to (rsStatus?.int("readyReplicas")?.toString() ?: "0"),
                    "Images" to images.joinToString(", "),
                    "Created" to rsMetadata.string("creationTimestamp"),
                    "RBAC patch permission" to rollbackPermission.label,
                    "RBAC permission detail" to rollbackRules.error,
                ),
            )
        }.sortedByDescending { it.fields["Revision"]?.toIntOrNull() ?: 0 }
        return FeatureContent(
            title = "Rollout history · $namespace/$name",
            items = items,
            fields = mapOf(
                "Current revision" to currentRevision?.toString(),
                "Desired replicas" to spec?.int("replicas")?.toString(),
                "Ready replicas" to status?.int("readyReplicas")?.toString(),
                "Updated replicas" to status?.int("updatedReplicas")?.toString(),
                "Available replicas" to status?.int("availableReplicas")?.toString(),
                "History entries" to history.count?.toString(),
                "RBAC rollback permission" to rollbackPermission.label,
            ),
            warning = listOfNotNull(
                history.error?.let { "Deployment loaded, but rollout history is unavailable: $it" },
                rollbackRules.error?.let { "Rollback action availability is unknown: $it" },
            ).takeIf { it.isNotEmpty() }?.joinToString(" "),
        )
    }

    private suspend fun loadResources(client: JsonApiClient): FeatureContent {
        val discovered = discoverResources(client)
        val resources = discovered.resources
        val core = resources.filter { it.group.isEmpty() }
        val grouped = resources.groupBy { resourceCategory(it.kind, it.group) }
        val items = resources.map { resource ->
            FeatureItem(
                id = resource.featureKey,
                title = resource.kind,
                subtitle = "${if (resource.namespaced) "Namespaced" else "Cluster-scoped"} · ${resource.group.ifBlank { "core" }}/${resource.version}",
                status = if ("list" in resource.verbs) "API supports list · token checked when opened" else "List API unavailable",
                fields = mapOf(
                    "Resource path" to resource.name,
                    "API group" to resource.group.ifBlank { "core" },
                    "Version" to resource.version,
                    "Namespaced" to resource.namespaced.toString(),
                    "API verbs" to resource.verbs.sorted().joinToString(", "),
                    "Category" to resourceCategory(resource.kind, resource.group),
                    "Short names" to resource.shortNames.joinToString(", "),
                ),
            )
        }
        val fields = linkedMapOf("Discovered resource types" to resources.size.toString())
        ResourceCategoryNames.forEach { category -> fields[category] = grouped[category]?.size?.toString() ?: "0" }
        val warnings = buildList {
            discovered.warning()?.let { add("API discovery incomplete: $it") }
            if (core.isEmpty()) add("Core API discovery returned no listable resources.")
            if (resources.isEmpty() && isEmpty()) add("No listable API resources were discovered.")
        }
        return FeatureContent(
            "Resource explorer",
            items,
            fields,
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString(" "),
        )
    }

    private suspend fun loadResourceObjects(client: JsonApiClient, key: String): FeatureContent {
        val discovered = discoverResources(client)
        val resource = discovered.resources.firstOrNull { it.featureKey == key }
            ?: throw IllegalArgumentException(discoveryFailureMessage("This API resource was not discovered or is no longer available", discovered))
        if ("list" !in resource.verbs) throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "The Kubernetes API does not expose list for ${resource.kind}"))
        val path = resource.collectionPath()
        val headers = if (resource.kind == "Secret") mapOf("Accept" to PARTIAL_METADATA_ACCEPT) else emptyMap()
        val result = client.get<JsonObject>(path, headers = headers).items()
        val objectItems = objectItems(client, resource, result)
        return FeatureContent(
            resource.kind,
            objectItems,
            fields = mapOf(
                "Object count" to result.size.toString(),
                "API" to "${resource.group.ifBlank { "core" }}/${resource.version}",
                "Resource path" to resource.name,
                "API group" to resource.group.ifBlank { "core" },
                "Version" to resource.version,
                "Namespaced" to resource.namespaced.toString(),
                "API verbs" to resource.verbs.sorted().joinToString(", "),
                "Category" to resourceCategory(resource.kind, resource.group),
                "Short names" to resource.shortNames.joinToString(", "),
            ),
            warning = buildList {
                discovered.warning()?.let { add("API discovery incomplete: $it") }
                objectItems.mapNotNull { it.fields["RBAC permission detail"] }.distinct()
                    .forEach { add("RBAC action availability: $it") }
            }.takeIf { it.isNotEmpty() }?.joinToString("; "),
        )
    }

    private suspend fun loadResourceObjectDetails(client: JsonApiClient, route: String): FeatureContent {
        val parts = route.split(':', limit = 3)
        require(parts.size == 3 && parts[0].isNotBlank() && parts[2].isNotBlank()) {
            "Object route must be object:<resource-key>:<namespace-or-empty>:<name>"
        }
        val (resourceKey, namespacePart, name) = parts
        require(isSafeSegment(name)) { "Invalid resource name" }
        val namespace = namespacePart.takeIf { it.isNotBlank() }
        if (namespace != null) require(isSafeSegment(namespace)) { "Invalid namespace" }

        val discovered = discoverResources(client)
        val resource = discovered.resources.firstOrNull { it.featureKey == resourceKey }
            ?: throw IllegalArgumentException(discoveryFailureMessage("This API resource was not discovered or is no longer available", discovered))
        if ("get" !in resource.verbs) {
            throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "The Kubernetes API does not expose get for ${resource.kind}"))
        }
        val objectNamespace = if (resource.namespaced) {
            namespace ?: throw IllegalArgumentException("A namespace is required for ${resource.kind}")
        } else {
            require(namespace == null) { "${resource.kind} is cluster-scoped and must not specify a namespace" }
            "default"
        }
        val headers = if (resource.kind == "Secret") mapOf("Accept" to PARTIAL_METADATA_ACCEPT) else emptyMap()
        val item = client.get<JsonObject>(resource.objectPath(objectNamespace, name), headers = headers)
        val metadata = item.obj("metadata")
        val actualName = metadata?.string("name") ?: name
        val actualNamespace = metadata?.string("namespace") ?: namespace
        val safeObject = if (resource.kind == "Secret") {
            JsonObject(item.filterKeys { it != "data" && it != "stringData" })
        } else item
        val permissionRules = readPermissionRules(client, objectNamespace.takeIf { resource.namespaced })
        val patchPermission = permissionRules.allows(resource.group, resource.name, "patch", actualName)
        val deletePermission = permissionRules.allows(resource.group, resource.name, "delete", actualName)
        val eventsPath = if (actualNamespace != null) "api/v1/namespaces/$actualNamespace/events" else "api/v1/events"
        val eventsResult = readItemsOrNull(client, eventsPath)
        val uid = metadata?.string("uid")
        val relatedEvents = eventsResult.items.filter { event ->
            val involved = event.obj("involvedObject") ?: return@filter false
            val sameUid = !uid.isNullOrBlank() && involved.string("uid") == uid
            val sameObject = involved.string("name") == actualName &&
                involved.string("kind").equals(resource.kind, ignoreCase = true) &&
                (actualNamespace == null || involved.string("namespace") == actualNamespace)
            sameUid || sameObject
        }.sortedByDescending { event ->
            event.string("eventTime") ?: event.string("lastTimestamp") ?: event.obj("metadata")?.string("creationTimestamp").orEmpty()
        }
        val eventWarning = eventsResult.error?.let { "Associated events unavailable: $it" }
        return FeatureContent(
            title = "${resource.kind} ${actualNamespace?.let { "$it/" }.orEmpty()}$actualName",
            items = relatedEvents.mapIndexed { index, event -> eventItem(event, index) },
            fields = mapOf(
                "API version" to resource.apiVersion,
                "Kind" to resource.kind,
                "Namespace" to actualNamespace,
                "Name" to actualName,
                "UID" to metadata?.string("uid"),
                "Created" to metadata?.string("creationTimestamp"),
                "API verbs" to resource.verbs.sorted().joinToString(", "),
                "RBAC patch permission" to patchPermission.label,
                "RBAC delete permission" to deletePermission.label,
                "RBAC permission detail" to permissionRules.error,
                "Labels" to metadata?.obj("labels")?.entries?.joinToString { "${it.key}=${it.value.primitiveText()}" },
                "YAML (JSON syntax)" to safeObject.toString(),
                "Associated events" to if (eventsResult.available) relatedEvents.size.toString() else "Unavailable",
            ),
            warning = buildList {
                discovered.warning()?.let { add("API discovery incomplete: $it") }
                if (resource.kind == "Secret") add("Secret data and stringData are omitted from object details.")
                permissionRules.error?.let { add("RBAC action availability: $it") }
                eventWarning?.let(::add)
            }.takeIf { it.isNotEmpty() }?.joinToString(" "),
        )
    }

    private fun eventItem(event: JsonObject, index: Int): FeatureItem {
        val metadata = event.obj("metadata")
        val involved = event.obj("involvedObject")
        return FeatureItem(
            id = metadata?.string("uid") ?: "event-$index-${metadata?.string("name") ?: "unknown"}",
            title = event.string("reason") ?: event.string("type") ?: "Event",
            subtitle = listOfNotNull(involved?.string("kind"), involved?.string("name"), event.string("eventTime") ?: event.string("lastTimestamp"))
                .joinToString(" · "),
            status = event.string("type"),
            fields = mapOf(
                "Message" to event.string("message"),
                "Count" to event.int("count")?.toString(),
                "First seen" to event.string("firstTimestamp"),
                "Last seen" to (event.string("eventTime") ?: event.string("lastTimestamp")),
                "Action" to event.string("action"),
                "Reporting controller" to event.string("reportingController"),
                "Source" to event.obj("source")?.string("component"),
            ),
        )
    }

    private suspend fun loadHelmReleases(client: JsonApiClient): FeatureContent {
        // Helm 3 can store release revisions as Secrets or ConfigMaps. Metadata
        // negotiation ensures release data and chart values are never fetched.
        val (latest, warnings) = helmReleaseMetadata(client)
        if (latest.isEmpty() && warnings.size == 2) {
            return FeatureContent("Helm releases", warning = "Helm release metadata is unavailable: ${warnings.joinToString("; ")}")
        }
        return FeatureContent(
            "Helm releases",
            latest.map { release -> release.toFeatureItem() },
            fields = mapOf("Release count" to latest.size.toString(), "Metadata source" to "Helm release Secret/ConfigMap labels"),
            warning = buildList {
                add("Only release metadata labels are shown. Helm values and rendered manifests are not fetched.")
                warnings.takeIf { it.isNotEmpty() }?.let { add("Some Helm metadata sources are unavailable: ${it.joinToString("; ")}") }
            }.joinToString(" "),
        )
    }

    private suspend fun loadHelmReleaseDetails(client: JsonApiClient, route: String): FeatureContent {
        val parts = route.split(':', limit = 2)
        require(parts.size == 2 && isSafeSegment(parts[0]) && isSafeSegment(parts[1])) {
            "Helm release route must contain a valid namespace and release name"
        }
        val (namespace, name) = parts
        val (releases, warnings) = helmReleaseMetadata(client, namespace, name)
        val release = releases.firstOrNull()
            ?: throw IllegalArgumentException("Helm release $namespace/$name is no longer available")
        val item = release.toFeatureItem()
        return FeatureContent(
            title = "Helm release · $namespace/$name",
            fields = item.fields + mapOf(
                "Release" to name,
                "Storage object" to release.objectKind,
                "Stored release data" to "Not fetched",
            ),
            warning = buildList {
                add("This view reads Kubernetes metadata only. Release values and manifests may contain secrets and are not retrieved.")
                warnings.takeIf { it.isNotEmpty() }?.let { add("Some Helm metadata sources are unavailable: ${it.joinToString("; ")}") }
            }.joinToString(" "),
        )
    }

    private suspend fun helmReleaseMetadata(
        client: JsonApiClient,
        namespace: String? = null,
        releaseName: String? = null,
    ): Pair<List<HelmReleaseMetadata>, List<String>> {
        val selector = buildList {
            add("owner%3Dhelm")
            releaseName?.let { add("name%3D${it.encodeURLParameter()}") }
        }.joinToString("%2C")
        val namespacePath = namespace?.let { "namespaces/${it.encodeURLParameter()}/" }.orEmpty()
        val headers = mapOf("Accept" to PARTIAL_METADATA_ACCEPT)
        val results = listOf("Secret" to "secrets", "ConfigMap" to "configmaps").mapNotNull { (kind, plural) ->
            try {
                val items = client.get<JsonObject>("api/v1/${namespacePath}$plural?labelSelector=$selector", headers = headers).items()
                kind to items
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                null
            }
        }
        val warnings = listOf("secrets", "configmaps").filter { plural -> results.none { (kind, _) -> (kind == "Secret" && plural == "secrets") || (kind == "ConfigMap" && plural == "configmaps") } }
        val all = results.flatMap { (kind, items) -> items.mapNotNull { row ->
            val metadata = row.obj("metadata") ?: return@mapNotNull null
            val labels = metadata.obj("labels")
            if (labels?.string("owner") != "helm") return@mapNotNull null
            val parsed = helmReleaseNameAndRevision(metadata.string("name"), labels)
            val name = labels.string("name") ?: parsed.first ?: return@mapNotNull null
            val version = labels.string("version")?.toIntOrNull() ?: parsed.second ?: 0
            val rowNamespace = metadata.string("namespace") ?: "default"
            if (releaseName != null && name != releaseName) return@mapNotNull null
            HelmReleaseMetadata(
                namespace = rowNamespace,
                name = name,
                revision = version,
                status = labels.string("status"),
                chart = labels.string("chart"),
                updated = metadata.string("creationTimestamp"),
                objectKind = kind,
            )
        } }
        val latest = all.groupBy { "${it.namespace}/${it.name}" }.values.mapNotNull { versions ->
            versions.maxByOrNull { it.revision }
        }.sortedWith(compareBy<HelmReleaseMetadata> { it.namespace }.thenBy { it.name })
        return latest to warnings
    }

    private fun helmReleaseNameAndRevision(objectName: String?, labels: JsonObject?): Pair<String?, Int?> {
        val labelName = labels?.string("name")
        val labelVersion = labels?.string("version")?.toIntOrNull()
        if (!labelName.isNullOrBlank()) return labelName to labelVersion
        val prefix = "sh.helm.release.v1."
        val suffix = objectName?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix) ?: return null to labelVersion
        val match = Regex("^(.+)\\.v([0-9]+)$").matchEntire(suffix) ?: return suffix to labelVersion
        return match.groupValues[1] to (labelVersion ?: match.groupValues[2].toIntOrNull())
    }

    private data class HelmReleaseMetadata(
        val namespace: String,
        val name: String,
        val revision: Int,
        val status: String?,
        val chart: String?,
        val updated: String?,
        val objectKind: String,
    ) {
        fun toFeatureItem() = FeatureItem(
            id = "$namespace/$name",
            title = name,
            subtitle = "$namespace · revision ${revision.takeIf { it > 0 } ?: "unknown"}",
            status = status ?: "unknown",
            fields = mapOf(
                "Namespace" to namespace,
                "Revision" to revision.takeIf { it > 0 }?.toString(),
                "Status" to status,
                "Chart" to chart,
                "Updated" to updated,
                "Storage object" to objectKind,
            ),
        )
    }

    private suspend fun restart(client: JsonApiClient, action: PanelAction): ActionReceipt {
        val target = action.resourceTarget(requireKind = true)
        val workload = workloadResource(target.apiVersion, target.kind)
        if (workload == null || target.kind == "ReplicaSet") {
            throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "Restart supports Deployments, StatefulSets, and DaemonSets"))
        }
        requireWorkloadPatchPermission(client, workload, target.namespace, target.name)
        val path = workload.objectPath(target.namespace, target.name)
        val patch = jsonObject(
            "spec" to jsonObject(
                "template" to jsonObject(
                    "metadata" to jsonObject(
                        "annotations" to jsonObject(
                            "kubectl.kubernetes.io/restartedAt" to JsonPrimitive(currentEpochMillis().toString()),
                        ),
                    ),
                ),
            ),
        )
        client.request("PATCH", path, body = patch.toString(), headers = mapOf("Content-Type" to "application/merge-patch+json"))
        return awaitWorkloadReadiness(
            client,
            workload,
            target.namespace,
            target.name,
            "Rolling restart requested for ${target.kind} ${target.namespace}/${target.name}.",
        )
    }

    private suspend fun scale(client: JsonApiClient, action: PanelAction): ActionReceipt {
        val target = action.resourceTarget(requireKind = true)
        val workload = workloadResource(target.apiVersion, target.kind)
        if (workload == null || target.kind !in setOf("Deployment", "StatefulSet", "ReplicaSet")) {
            throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "Scale supports Deployments, StatefulSets, and ReplicaSets"))
        }
        val replicas = action.parameters.int("replicas") ?: throw IllegalArgumentException("Enter a target replica count")
        require(replicas in 0..10_000) { "Replica count must be between 0 and 10000" }
        if (replicas == 0) action.requireConfirmation("Confirm scaling this workload to zero replicas")
        requireWorkloadPatchPermission(client, workload, target.namespace, target.name)
        val path = workload.objectPath(target.namespace, target.name)
        val patch = jsonObject("spec" to jsonObject("replicas" to JsonPrimitive(replicas)))
        client.request("PATCH", path, body = patch.toString(), headers = mapOf("Content-Type" to "application/merge-patch+json"))
        return awaitWorkloadReadiness(
            client,
            workload,
            target.namespace,
            target.name,
            "Scale requested for ${target.kind} ${target.namespace}/${target.name}: $replicas replicas.",
        )
    }

    private suspend fun rollback(client: JsonApiClient, action: PanelAction): ActionReceipt {
        action.requireConfirmation("Confirm the rollout rollback")
        val target = action.resourceTarget(requireKind = true)
        require(target.kind.equals("Deployment", ignoreCase = true) && target.apiVersion == "apps/v1") {
            "Rollout rollback is supported for apps/v1 Deployments"
        }
        val workload = workloadResource("apps/v1", "Deployment")!!
        requireWorkloadPatchPermission(client, workload, target.namespace, target.name)
        val deploymentPath = "apis/apps/v1/namespaces/${target.namespace}/deployments/${target.name}"
        val deployment = client.get<JsonObject>(deploymentPath)
        val currentTemplate = deployment.obj("spec")?.obj("template")
            ?: throw IllegalArgumentException("Deployment has no pod template")
        val uid = deployment.obj("metadata")?.string("uid")
        require(!uid.isNullOrBlank()) { "Deployment UID is missing; rollback cannot safely identify its revisions" }
        val replicasets = client.get<JsonObject>("apis/apps/v1/namespaces/${target.namespace}/replicasets").items()
            .filter { rs ->
                rs.obj("metadata")?.array("ownerReferences")?.any {
                    it.string("uid") == uid && it.string("kind") == "Deployment"
                } == true
            }
        val currentRevision = deployment.obj("metadata")?.obj("annotations")?.string("deployment.kubernetes.io/revision")?.toIntOrNull()
            ?: throw IllegalArgumentException("Deployment revision is unavailable; rollback cannot be selected safely")
        val requestedRevision = action.parameters.int("revision")
        require(requestedRevision == null || requestedRevision > 0) { "Revision must be a positive number" }
        val previous = replicasets
            .mapNotNull { rs ->
                val revision = rs.obj("metadata")?.obj("annotations")?.string("deployment.kubernetes.io/revision")?.toIntOrNull()
                val template = rs.obj("spec")?.obj("template")
                if (revision == null || template == null || template == currentTemplate) null else revision to template
            }
            .filter { (revision, _) -> if (requestedRevision == null) revision < currentRevision else revision == requestedRevision }
            .maxByOrNull { it.first }
            ?: throw IllegalArgumentException("No matching previous ReplicaSet revision is available")
        val patch = jsonObject("spec" to jsonObject("template" to previous.second))
        client.request("PATCH", deploymentPath, body = patch.toString(), headers = mapOf("Content-Type" to "application/merge-patch+json"))
        return awaitWorkloadReadiness(
            client,
            workload,
            target.namespace,
            target.name,
            "Rollback to revision ${previous.first} requested for Deployment ${target.namespace}/${target.name}.",
        )
    }

    private suspend fun awaitWorkloadReadiness(
        client: JsonApiClient,
        workload: WorkloadResource,
        namespace: String,
        name: String,
        acceptedMessage: String,
    ): ActionReceipt {
        var observation = RolloutObservation(pending = true, detail = "Waiting for the Kubernetes controller to observe the change")
        for (attempt in 0 until ROLLOUT_READINESS_ATTEMPTS) {
            val current = try {
                client.get<JsonObject>(workload.objectPath(namespace, name))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                return ActionReceipt(
                    message = "$acceptedMessage Could not verify readiness: ${errorMessage(error)}",
                    completed = false,
                )
            }
            observation = workloadReadiness(current, workload.kind)
            if (observation.ready) {
                return ActionReceipt(message = "$acceptedMessage Rollout is ready: ${observation.detail}.", completed = true)
            }
            if (observation.failure != null) {
                return ActionReceipt(message = "$acceptedMessage Rollout failed: ${observation.failure}", completed = true)
            }
            if (attempt < ROLLOUT_READINESS_ATTEMPTS - 1) delay(ROLLOUT_READINESS_POLL_INTERVAL_MS)
        }
        return ActionReceipt(
            message = "$acceptedMessage Rollout is still progressing after the readiness wait: ${observation.detail}. Refresh the workload to check again.",
            completed = false,
        )
    }

    private suspend fun requireWorkloadPatchPermission(
        client: JsonApiClient,
        workload: WorkloadResource,
        namespace: String,
        name: String,
    ) {
        val rules = readPermissionRules(client, namespace)
        requireAllowedPermission(
            rules.allows(workload.apiVersion.substringBefore('/'), workload.plural, "patch", name),
            "patch ${workload.kind} $namespace/$name",
            rules.error,
        )
    }

    private fun workloadReadiness(workload: JsonObject, kind: String): RolloutObservation {
        val metadata = workload.obj("metadata")
        val spec = workload.obj("spec")
        val status = workload.obj("status")
        val generation = metadata?.int("generation")
            ?: return RolloutObservation(pending = true, detail = "workload generation is unavailable")
        val observedGeneration = status?.int("observedGeneration") ?: 0
        if (observedGeneration < generation) {
            return RolloutObservation(pending = true, detail = "controller has observed generation $observedGeneration of $generation")
        }
        if (kind == "Deployment") {
            val failedCondition = status?.array("conditions").orEmpty().firstOrNull { condition ->
                condition.string("type") == "Progressing" && condition.string("status") == "False" &&
                    condition.string("reason") == "ProgressDeadlineExceeded"
            }
            if (failedCondition != null) {
                return RolloutObservation(
                    pending = false,
                    failure = failedCondition.string("message") ?: "the deployment exceeded its progress deadline",
                    detail = "Deployment progress deadline exceeded",
                )
            }
        }
        val desired = spec?.int("replicas") ?: 1
        val ready = status?.int("readyReplicas") ?: 0
        val updated = status?.int("updatedReplicas") ?: 0
        val available = status?.int("availableReplicas") ?: 0
        val detail = when (kind) {
            "DaemonSet" -> {
                val target = status?.int("desiredNumberScheduled") ?: 0
                val current = status?.int("updatedNumberScheduled") ?: 0
                val readyCount = status?.int("numberReady") ?: 0
                val availableCount = status?.int("numberAvailable") ?: 0
                if (current >= target && readyCount >= target && availableCount >= target) {
                    return RolloutObservation(pending = false, ready = true, detail = "$current/$target updated and ready")
                }
                "$current/$target updated, $readyCount ready, $availableCount available"
            }
            "StatefulSet" -> {
                val partition = spec?.obj("updateStrategy")?.obj("rollingUpdate")?.int("partition") ?: 0
                val expectedUpdated = (desired - partition).coerceAtLeast(0)
                val replicas = status?.int("replicas") ?: 0
                if (updated >= expectedUpdated && ready >= desired && (desired > 0 || replicas == 0)) {
                    return RolloutObservation(pending = false, ready = true, detail = "$ready/$desired replicas ready, $updated updated")
                }
                "$ready/$desired ready, $updated/$expectedUpdated expected updated, $replicas current"
            }
            "ReplicaSet" -> {
                val replicas = status?.int("replicas") ?: 0
                if (ready >= desired && (desired > 0 || replicas == 0)) {
                    return RolloutObservation(pending = false, ready = true, detail = "$ready/$desired replicas ready")
                }
                "$ready/$desired ready, $replicas current"
            }
            else -> {
                val replicas = status?.int("replicas") ?: 0
                if (updated >= desired && ready >= desired && available >= desired && (desired > 0 || replicas == 0)) {
                    return RolloutObservation(pending = false, ready = true, detail = "$ready/$desired replicas ready and available")
                }
                "$ready/$desired ready, $updated updated, $available available"
            }
        }
        return RolloutObservation(pending = true, detail = detail)
    }

    private suspend fun drainPreflight(client: JsonApiClient, action: PanelAction): ActionReceipt {
        val nodeName = action.parameters.string("node") ?: action.targetId?.takeIf(::isSafeSegment)
            ?: throw IllegalArgumentException("Select a node to preview")
        require(isSafeSegment(nodeName)) { "Invalid node name" }
        val node = client.get<JsonObject>("api/v1/nodes/$nodeName")
        val pods = client.get<JsonObject>("api/v1/pods").items()
            .filter { it.obj("spec")?.string("nodeName") == nodeName }
        val pdbs = readItemsOrNull(client, "apis/policy/v1/poddisruptionbudgets")
        val blockers = mutableListOf<String>()
        val daemonSetPods = mutableListOf<String>()
        val mirrorPods = mutableListOf<String>()
        val emptyDirPods = mutableListOf<String>()
        val ordinaryPods = mutableListOf<String>()
        pods.forEach { pod ->
            val metadata = pod.obj("metadata")
            val podName = "${metadata?.string("namespace") ?: "default"}/${metadata?.string("name") ?: "unknown"}"
            val owners = metadata?.array("ownerReferences").orEmpty()
            when {
                metadata?.obj("annotations")?.string("kubernetes.io/config.mirror") != null -> mirrorPods += podName
                owners.any { it.string("kind") == "DaemonSet" } -> daemonSetPods += podName
                pod.obj("spec")?.array("volumes")?.any { it.obj("emptyDir") != null } == true -> emptyDirPods += podName
                else -> ordinaryPods += podName
            }
        }
        if (!pdbs.available) blockers += "Pod disruption budgets unavailable (${pdbs.error})"
        val exhaustedBudgets = pdbs.items.filter { budget ->
            (budget.obj("status")?.int("disruptionsAllowed") ?: 0) <= 0 &&
                pods.any { pod ->
                    val metadata = pod.obj("metadata")
                    val staticPod = metadata?.obj("annotations")?.string("kubernetes.io/config.mirror") != null
                    val daemonSetPod = metadata?.array("ownerReferences").orEmpty().any { it.string("kind") == "DaemonSet" }
                    !staticPod && !daemonSetPod && podMatchesBudgetSelector(pod, budget)
                }
        }
        val ready = node.obj("status")?.array("conditions")?.firstOrNull { it.string("type") == "Ready" }?.string("status")
        val summary = buildString {
            append("Drain preflight for node $nodeName (${ready ?: "Ready status unknown"}): ${pods.size} pod(s) found. ")
            append("Potential eviction candidates: ${ordinaryPods.size}; DaemonSet pods kept: ${daemonSetPods.size}; static pods kept: ${mirrorPods.size}; pods using emptyDir: ${emptyDirPods.size}. ")
            append("${exhaustedBudgets.size} disruption budget(s) currently report zero allowed disruptions.")
            if (ordinaryPods.isNotEmpty()) append(" Candidate pods: ${ordinaryPods.joinToString()}.")
            if (daemonSetPods.isNotEmpty()) append(" DaemonSet pods: ${daemonSetPods.joinToString()}.")
            if (mirrorPods.isNotEmpty()) append(" Static pods: ${mirrorPods.joinToString()}.")
            if (emptyDirPods.isNotEmpty()) append(" emptyDir pods are skipped unless data deletion is explicitly allowed: ${emptyDirPods.joinToString()}.")
            if (exhaustedBudgets.isNotEmpty()) append(" Check PodDisruptionBudgets before proceeding.")
            blockers.takeIf { it.isNotEmpty() }?.let { append(" Preflight warnings: ${it.joinToString("; ")}.") }
            append(" No changes were made. The actual drain will re-list pods and the API may reject evictions if cluster state changes.")
        }
        return ActionReceipt(message = summary, completed = true)
    }

    private fun podMatchesBudgetSelector(pod: JsonObject, budget: JsonObject): Boolean {
        val podMetadata = pod.obj("metadata") ?: return false
        val budgetMetadata = budget.obj("metadata") ?: return false
        val podNamespace = podMetadata.string("namespace") ?: "default"
        val budgetNamespace = budgetMetadata.string("namespace") ?: "default"
        if (podNamespace != budgetNamespace) return false
        val selector = budget.obj("spec")?.obj("selector") ?: return false
        val labels = podMetadata.obj("labels").orEmpty().mapValues { it.value.primitiveText().orEmpty() }
        val matchLabels = selector.obj("matchLabels").orEmpty()
        if (matchLabels.any { (key, value) -> labels[key] != value.primitiveText() }) return false
        return selector.array("matchExpressions").orEmpty().all { rawRequirement ->
            val requirement = rawRequirement as? JsonObject ?: return@all false
            val key = requirement.string("key") ?: return@all false
            val operator = requirement.string("operator") ?: return@all false
            val value = labels[key]
            val values = requirement.array("values").orEmpty().mapNotNull { it.primitiveText() }.toSet()
            when (operator) {
                "In" -> value != null && value in values
                "NotIn" -> value == null || value !in values
                "Exists" -> value != null
                "DoesNotExist" -> value == null
                else -> false
            }
        }
    }

    private suspend fun drain(client: JsonApiClient, action: PanelAction): ActionReceipt {
        action.requireConfirmation("Confirm node drain. The node will remain cordoned after draining.")
        val nodeName = action.parameters.string("node") ?: action.targetId?.takeIf(::isSafeSegment)
            ?: throw IllegalArgumentException("Select a node to drain")
        require(isSafeSegment(nodeName)) { "Invalid node name" }
        val gracePeriodSeconds = action.parameters.int("gracePeriodSeconds") ?: 30
        require(gracePeriodSeconds in 0..86_400) { "gracePeriodSeconds must be between 0 and 86400" }
        // Check the known node and pod permissions before cordoning. Refresh
        // after cordoning so any pods caught by a state change are still seen.
        val initialPods = client.get<JsonObject>("api/v1/pods").items()
            .filter { it.obj("spec")?.string("nodeName") == nodeName }
        val nodeRules = readPermissionRules(client, null)
        val nodePatch = nodeRules.allows("", "nodes", "patch", nodeName)
        require(nodePatch == PermissionState.ALLOWED) {
            if (nodePatch == PermissionState.DENIED) "Kubernetes RBAC denied patch nodes/$nodeName; the node was not changed"
            else "Could not verify patch permission for nodes/$nodeName; the node was not changed. ${nodeRules.error.orEmpty()}"
        }
        val deleteEmptyDirData = action.parameters.bool("deleteEmptyDirData") == true
        val evictionRulesByNamespace = mutableMapOf<String, PermissionRules>()
        initialPods.forEach { pod ->
            val metadata = pod.obj("metadata")
            val podName = metadata?.string("name") ?: return@forEach
            val namespace = metadata.string("namespace") ?: "default"
            val owners = metadata.array("ownerReferences").orEmpty()
            val isStatic = metadata.obj("annotations")?.string("kubernetes.io/config.mirror") != null
            val isDaemonSet = owners.any { it.string("kind") == "DaemonSet" }
            val hasEmptyDir = pod.obj("spec")?.array("volumes")?.any { it.obj("emptyDir") != null } == true
            if (isStatic || isDaemonSet || (hasEmptyDir && !deleteEmptyDirData)) return@forEach
            val rules = if (isSafeSegment(namespace) && isSafeSegment(podName)) {
                evictionRulesByNamespace[namespace]
                    ?: readPermissionRules(client, namespace).also { evictionRulesByNamespace[namespace] = it }
            } else PermissionRules.unavailable("A scheduled pod identity is invalid")
            val permission = rules.allows("", "pods/eviction", "create", podName)
            require(permission == PermissionState.ALLOWED) {
                if (permission == PermissionState.DENIED) "Kubernetes RBAC denied create pods/eviction for $namespace/$podName; the node was not changed"
                else "Could not verify create pods/eviction for $namespace/$podName; the node was not changed. ${rules.error.orEmpty()}"
            }
        }
        val nodePath = "api/v1/nodes/$nodeName"
        val patch = jsonObject("spec" to jsonObject("unschedulable" to JsonPrimitive(true)))
        client.request("PATCH", nodePath, body = patch.toString(), headers = mapOf("Content-Type" to "application/merge-patch+json"))
        val pods = client.get<JsonObject>("api/v1/pods").items().filter { it.obj("spec")?.string("nodeName") == nodeName }
        var evicted = 0
        val skipped = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for (pod in pods) {
            val metadata = pod.obj("metadata")
            val namespace = metadata?.string("namespace") ?: "default"
            val name = metadata?.string("name") ?: continue
            val uid = metadata?.string("uid")
            val annotations = metadata.obj("annotations")
            val owners = metadata.array("ownerReferences").orEmpty()
            if (annotations?.string("kubernetes.io/config.mirror") != null) {
                skipped += "$namespace/$name (static pod)"
                continue
            }
            if (owners.any { it.string("kind") == "DaemonSet" }) {
                skipped += "$namespace/$name (DaemonSet-managed)"
                continue
            }
            val hasEmptyDir = pod.obj("spec")?.array("volumes")?.any { it.obj("emptyDir") != null } == true
            if (hasEmptyDir && action.parameters.bool("deleteEmptyDirData") != true) {
                skipped += "$namespace/$name (uses emptyDir; set deleteEmptyDirData to opt in)"
                continue
            }
            if (!isSafeSegment(namespace) || !isSafeSegment(name) || uid.isNullOrBlank()) {
                failed += "$namespace/$name (invalid resource identity; eviction requires a pod UID)"
                continue
            }
            val eviction = jsonObject(
                "apiVersion" to JsonPrimitive("policy/v1"),
                "kind" to JsonPrimitive("Eviction"),
                "metadata" to jsonObject("name" to JsonPrimitive(name), "namespace" to JsonPrimitive(namespace)),
                "deleteOptions" to jsonObject(
                    "gracePeriodSeconds" to JsonPrimitive(gracePeriodSeconds),
                    "preconditions" to jsonObject("uid" to JsonPrimitive(uid)),
                ),
            )
            try {
                client.post<JsonObject, JsonObject>("api/v1/namespaces/$namespace/pods/$name/eviction", eviction)
                evicted++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                failed += "$namespace/$name (${errorMessage(error)})"
            }
        }
        val summary = buildString {
            append("Node $nodeName is cordoned; requested eviction of $evicted/${pods.size} pods.")
            if (skipped.isNotEmpty()) append(" Skipped: ${skipped.joinToString()}. ")
            if (failed.isNotEmpty()) append("Failed: ${failed.joinToString()}")
        }
        return ActionReceipt(message = summary.trim(), completed = failed.isEmpty() && skipped.isEmpty())
    }

    private suspend fun previewManifests(client: JsonApiClient, action: PanelAction): ActionReceipt {
        val planned = planManifests(client, action)
        val permissions = manifestPermissions(client, planned)
        val summary = permissions.joinToString("; ") { permission ->
            val entry = permission.document
            val namespace = entry.namespace?.let { "$it/" }.orEmpty()
            "${entry.number}. ${entry.kind} $namespace${entry.name} (patch: ${permission.state.label}${permission.error?.let { " · $it" }.orEmpty()})"
        }
        return ActionReceipt(
            message = "Validated ${planned.size} manifest resource(s); no resources were changed. $summary. Apply checks permissions again before the first write.",
            completed = true,
        )
    }

    private suspend fun applyManifests(client: JsonApiClient, action: PanelAction): ActionReceipt {
        action.requireConfirmation("Confirm applying the reviewed manifests")
        val planned = planManifests(client, action)
        val permissions = manifestPermissions(client, planned)
        val blocked = permissions.filter { it.state != PermissionState.ALLOWED }
        if (blocked.isNotEmpty()) {
            val details = blocked.joinToString("; ") { permission ->
                val entry = permission.document
                "${entry.kind} ${entry.namespace?.let { "$it/" }.orEmpty()}${entry.name}: ${permission.state.label}${permission.error?.let { " ($it)" }.orEmpty()}"
            }
            throw ApiCallException(InfraError(ErrorKind.PERMISSION, "Manifest apply was not started because RBAC permission is denied or unknown: $details"))
        }
        val results = mutableListOf<String>()
        var succeeded = 0
        for (entry in planned) {
            try {
                client.request(
                    "PATCH",
                    "${entry.path}?fieldManager=infraops",
                    body = entry.document.toString(),
                    headers = mapOf("Content-Type" to "application/apply-patch+yaml"),
                )
                succeeded++
                results += "Document ${entry.number}: applied ${entry.kind} ${entry.namespace?.let { "$it/" }.orEmpty()}${entry.name}"
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                results += "Document ${entry.number}: failed (${errorMessage(error)})"
            }
        }
        return ActionReceipt(
            message = "Applied $succeeded/${planned.size} manifest resources. ${results.joinToString("; ")}",
            completed = succeeded == planned.size,
        )
    }

    private suspend fun planManifests(client: JsonApiClient, action: PanelAction): List<ManifestDocument> {
        val namespace = action.parameters.string("namespace")?.trim().orEmpty().ifBlank { "default" }
        val input = action.parameters["documents"] ?: action.parameters["manifest"]
        val source = when (input) {
            is JsonArray -> input.toString()
            is JsonPrimitive -> input.contentOrNull
            null -> null
            else -> input.toString()
        } ?: throw IllegalArgumentException("Provide YAML or JSON manifest input")
        val parsed = KubernetesManifestParser.parse(source, namespace)
        if (!parsed.isValid) throw IllegalArgumentException(parsed.errors.joinToString("; "))

        val discovery = discoverResources(client, requireListVerb = false)
        val resources = discovery.resources
        // Validate the complete batch before the first write. Per-object API or
        // RBAC failures can still leave a partial server-side apply result.
        return parsed.documents.map { manifest ->
            val resource = resources.firstOrNull {
                it.apiVersion == manifest.apiVersion && it.kind.equals(manifest.kind, ignoreCase = true) && it.name == resourceNameForKind(manifest.kind)
            } ?: resources.firstOrNull {
                it.apiVersion == manifest.apiVersion && it.kind.equals(manifest.kind, ignoreCase = true)
            } ?: throw IllegalArgumentException(discoveryFailureMessage("Document ${manifest.number}: ${manifest.apiVersion} ${manifest.kind} is not discoverable", discovery))
            if ("patch" !in resource.verbs) {
                throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "Document ${manifest.number}: the Kubernetes API does not expose apply for ${resource.kind}"))
            }
            val explicitNamespace = manifest.body.obj("metadata")?.string("namespace")
            if (!resource.namespaced && !explicitNamespace.isNullOrBlank()) {
                throw IllegalArgumentException("Document ${manifest.number}: ${resource.kind} is cluster-scoped and must not specify a namespace")
            }
            val objectNamespace = if (resource.namespaced) manifest.namespace ?: namespace else "default"
            ManifestDocument(
                number = manifest.number,
                kind = resource.kind,
                namespace = objectNamespace.takeIf { resource.namespaced },
                name = manifest.name,
                path = resource.objectPath(objectNamespace, manifest.name),
                document = manifest.body,
                apiGroup = resource.group,
                resourceName = resource.name,
            )
        }
    }

    private suspend fun manifestPermissions(
        client: JsonApiClient,
        documents: List<ManifestDocument>,
    ): List<ManifestPermission> {
        val rulesByNamespace = mutableMapOf<String?, PermissionRules>()
        return documents.map { document ->
            val rules = rulesByNamespace[document.namespace]
                ?: readPermissionRules(client, document.namespace).also { rulesByNamespace[document.namespace] = it }
            ManifestPermission(
                document = document,
                state = rules.allows(document.apiGroup, document.resourceName, "patch", document.name),
                error = rules.error,
            )
        }
    }

    private suspend fun deleteResource(client: JsonApiClient, action: PanelAction): ActionReceipt {
        action.requireConfirmation("Confirm deletion of the selected Kubernetes resource")
        val discovery = discoverResources(client, requireListVerb = false)
        val resources = discovery.resources
        val target = if (!action.parameters.string("kind").isNullOrBlank()) {
            val legacy = action.resourceTarget(requireKind = true)
            val resource = resources.firstOrNull {
                it.apiVersion == legacy.apiVersion && it.kind.equals(legacy.kind, ignoreCase = true)
            } ?: throw IllegalArgumentException(discoveryFailureMessage("${legacy.apiVersion} ${legacy.kind} is not discoverable", discovery))
            require(resource.namespaced || action.parameters.string("namespace").isNullOrBlank()) {
                "${resource.kind} is cluster-scoped and must not specify a namespace"
            }
            ResourceObjectTarget(resource, legacy.namespace.takeIf { resource.namespaced }, legacy.name)
        } else {
            resolveObjectTarget(action.targetId ?: action.parameters.string("objectId"), resources, discovery)
        }
        val resource = target.resource
        if ("delete" !in resource.verbs) {
            throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "The Kubernetes API does not expose delete for ${resource.kind}"))
        }
        val permissionRules = readPermissionRules(client, target.namespace.takeIf { resource.namespaced })
        requireAllowedPermission(
            permissionRules.allows(resource.group, resource.name, "delete", target.name),
            "delete ${resource.kind} ${target.namespace?.let { "$it/" }.orEmpty()}${target.name}",
            permissionRules.error,
        )
        val path = resource.objectPath(target.namespace ?: "default", target.name)
        client.delete(path)
        return ActionReceipt(
            message = "Deletion accepted for ${resource.kind} ${target.namespace?.let { "$it/" }.orEmpty()}${target.name}.",
            completed = true,
        )
    }

    private suspend fun editResource(client: JsonApiClient, action: PanelAction): ActionReceipt {
        val targetId = action.targetId ?: action.parameters.string("objectId")
        val discovery = discoverResources(client, requireListVerb = false)
        val target = resolveObjectTarget(targetId, discovery.resources, discovery)
        val resource = target.resource
        if (resource.kind == "Secret") {
            throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "Secret editing is disabled because InfraOps does not expose secret values in object details"))
        }
        if ("patch" !in resource.verbs) {
            throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "The Kubernetes API does not expose patch for ${resource.kind}"))
        }
        val permissionRules = readPermissionRules(client, target.namespace.takeIf { resource.namespaced })
        requireAllowedPermission(
            permissionRules.allows(resource.group, resource.name, "patch", target.name),
            "patch ${resource.kind} ${target.namespace?.let { "$it/" }.orEmpty()}${target.name}",
            permissionRules.error,
        )
        val source = action.parameters.string("manifest")
            ?: throw IllegalArgumentException("Enter the edited Kubernetes object as YAML or JSON")
        val parsed = KubernetesManifestParser.parse(source, target.namespace ?: "default")
        if (!parsed.isValid || parsed.documents.size != 1) {
            throw IllegalArgumentException(parsed.errors.joinToString("; ").ifBlank { "Edit exactly one Kubernetes object" })
        }
        val document = parsed.documents.single()
        require(document.apiVersion == resource.apiVersion) {
            "The edited object apiVersion must remain ${resource.apiVersion}"
        }
        require(document.kind.equals(resource.kind, ignoreCase = true)) {
            "The edited object kind must remain ${resource.kind}"
        }
        require(document.name == target.name) { "The edited object name must remain ${target.name}" }
        if (resource.namespaced) {
            require(document.namespace == null || document.namespace == target.namespace) {
                "The edited object namespace must remain ${target.namespace}"
            }
        } else {
            require(document.namespace == null) { "${resource.kind} is cluster-scoped and must not specify a namespace" }
        }

        val metadata = document.body.obj("metadata") ?: throw IllegalArgumentException("metadata must be an object")
        val writableMetadata = JsonObject(metadata.filterKeys {
            it !in setOf("managedFields", "resourceVersion", "uid", "creationTimestamp", "generation", "selfLink")
        } + buildMap {
            put("name", JsonPrimitive(target.name))
            if (resource.namespaced) put("namespace", JsonPrimitive(target.namespace.orEmpty()))
        })
        val writableBody = JsonObject(document.body.filterKeys { it != "status" } + ("metadata" to writableMetadata))
        client.request(
            "PATCH",
            resource.objectPath(target.namespace ?: "default", target.name),
            body = writableBody.toString(),
            headers = mapOf("Content-Type" to "application/merge-patch+json"),
        )
        return ActionReceipt(
            message = "Update accepted for ${resource.kind} ${target.namespace?.let { "$it/" }.orEmpty()}${target.name}.",
            completed = true,
        )
    }

    private fun resolveObjectTarget(targetId: String?, resources: List<ApiResource>, discovery: ApiDiscovery): ResourceObjectTarget {
        require(!targetId.isNullOrBlank()) { "Select the exact Kubernetes object to delete" }
        if (targetId.startsWith("object:")) {
            val parts = targetId.removePrefix("object:").split(':', limit = 3)
            require(parts.size == 3 && parts[0].isNotBlank() && parts[2].isNotBlank()) { "Invalid Kubernetes object target" }
            val resource = resources.firstOrNull { it.featureKey == parts[0] }
                ?: throw IllegalArgumentException(discoveryFailureMessage("${parts[0]} is not discoverable", discovery))
            val namespace = parts[1].takeIf { it.isNotBlank() }
            val name = parts[2]
            require(isSafeSegment(name)) { "Invalid resource name" }
            if (resource.namespaced) {
                require(!namespace.isNullOrBlank() && isSafeSegment(namespace)) { "Namespace is required for ${resource.kind}" }
            } else {
                require(namespace == null) { "${resource.kind} is cluster-scoped and must not specify a namespace" }
            }
            return ResourceObjectTarget(resource, namespace, name)
        }

        val parts = targetId.split('/')
        require(parts.size >= 4) { "Object target must contain a resource key and object name" }
        val resourceKey = parts.take(3).joinToString("/")
        val resource = resources.firstOrNull { it.featureKey == resourceKey }
            ?: throw IllegalArgumentException(discoveryFailureMessage("$resourceKey is not discoverable", discovery))
        val namespace: String?
        val name: String
        if (resource.namespaced) {
            require(parts.size == 5) { "Namespaced object target must contain resource, namespace, and name" }
            namespace = parts[3]
            name = parts[4]
            require(isSafeSegment(namespace)) { "Invalid namespace" }
        } else {
            require(parts.size == 4) { "Cluster-scoped object target must contain resource and name only" }
            namespace = null
            name = parts[3]
        }
        require(isSafeSegment(name)) { "Invalid resource name" }
        return ResourceObjectTarget(resource, namespace, name)
    }

    private suspend fun discoverResources(client: JsonApiClient, requireListVerb: Boolean = true): ApiDiscovery {
        val groups = mutableListOf<Pair<String, String>>()
        val failures = mutableListOf<String>()
        try {
            val core = client.get<JsonObject>("api")
            core.array("versions").orEmpty().mapNotNull { it.primitiveText() }.filter(::isSafeSegment).forEach { groups += "" to it }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            failures += "api: ${errorMessage(error)}"
        }
        try {
            val apis = client.get<JsonObject>("apis")
            apis.array("groups").orEmpty().forEach { group ->
                val name = group.string("name") ?: return@forEach
                if (!isSafeSegment(name)) return@forEach
                val versions = group.array("versions").orEmpty().mapNotNull { it.string("version") }
                versions.filter(::isSafeSegment).forEach { version -> groups += name to version }
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            failures += "apis: ${errorMessage(error)}"
        }
        val resources = mutableListOf<ApiResource>()
        for ((group, version) in groups.distinct()) {
            val path = if (group.isBlank()) "api/$version" else "apis/$group/$version"
            try {
                val response = client.get<JsonObject>(path)
                response.array("resources").orEmpty().forEach { item ->
                    val name = item.string("name") ?: return@forEach
                    val kind = item.string("kind") ?: return@forEach
                    if ('/' in name || !isSafeSegment(name) || !isSafeSegment(version) || (group.isNotBlank() && !isSafeSegment(group))) return@forEach // skip subresources
                    val verbs = item.array("verbs").orEmpty().mapNotNull { it.primitiveText() }.toSet()
                    if (requireListVerb && "list" !in verbs) return@forEach
                    resources += ApiResource(
                        group = group,
                        version = version,
                        name = name,
                        kind = kind,
                        namespaced = item.bool("namespaced") ?: false,
                        verbs = verbs,
                        shortNames = item.array("shortNames").orEmpty().mapNotNull { it.primitiveText() },
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                failures += "$path: ${errorMessage(error)}"
            }
        }
        return ApiDiscovery(resources.distinctBy { it.featureKey }, failures)
    }

    private fun discoveryFailureMessage(message: String, discovery: ApiDiscovery): String =
        discovery.warning()?.let { "$message. API discovery was incomplete: $it" } ?: message

    /**
     * Discovery reports which verbs an API resource implements, not which verbs
     * the connected identity may use. A SelfSubjectRulesReview supplies the
     * latter once per namespace and also preserves resourceNames restrictions.
     */
    private suspend fun readPermissionRules(client: JsonApiClient, namespace: String?): PermissionRules {
        return try {
            val response = client.post<JsonObject, JsonObject>(
                "apis/authorization.k8s.io/v1/selfsubjectrulesreviews",
                jsonObject(
                    "apiVersion" to JsonPrimitive("authorization.k8s.io/v1"),
                    "kind" to JsonPrimitive("SelfSubjectRulesReview"),
                    "spec" to jsonObject("namespace" to namespace?.let { JsonPrimitive(it) }),
                ),
            )
            val status = response.obj("status")
                ?: return PermissionRules.unavailable("Kubernetes did not return authorization review status")
            val rules = status.array("resourceRules").orEmpty().mapNotNull { it as? JsonObject }.map { rule ->
                ResourcePermissionRule(
                    apiGroups = rule.stringSet("apiGroups"),
                    resources = rule.stringSet("resources"),
                    verbs = rule.stringSet("verbs"),
                    resourceNames = rule.stringSet("resourceNames"),
                )
            }
            val evaluationError = status.string("evaluationError")?.takeIf { it.isNotBlank() }
            val incomplete = status.bool("incomplete") == true
            PermissionRules(
                rules = rules,
                error = evaluationError ?: if (incomplete) "Kubernetes returned incomplete authorization rules" else null,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            PermissionRules.unavailable("RBAC permissions could not be determined: ${errorMessage(error)}")
        }
    }

    private fun JsonObject.stringSet(key: String): Set<String> =
        array(key).orEmpty().mapNotNull { it.primitiveText() }.toSet()

    private suspend fun readItemsOrNull(client: JsonApiClient, path: String): ReadResult = try {
        val response = client.get<JsonObject>(path)
        val items = response.items()
        ReadResult(items, items.size, available = true)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        ReadResult(emptyList(), null, available = false, error = errorMessage(error))
    }

    private suspend fun readMetrics(client: JsonApiClient, path: String): ReadResult = readItemsOrNull(client, path)

    private fun countValue(label: String, result: ReadResult): ResourceCount = ResourceCount(
        label,
        if (result.available) DataValue.Available(result.count ?: 0) else DataValue.Unavailable(result.error ?: "Permission denied or API unavailable"),
    )

    private suspend fun objectItems(client: JsonApiClient, resource: ApiResource, items: List<JsonObject>): List<FeatureItem> {
        val permissionRulesByNamespace = mutableMapOf<String?, PermissionRules>()
        return items.map { item ->
            val metadata = item.obj("metadata")
            val name = metadata?.string("name") ?: "unknown"
            val namespace = metadata?.string("namespace")?.takeIf { resource.namespaced }
            val rules = if (isSafeSegment(name) && (namespace == null || isSafeSegment(namespace))) {
                permissionRulesByNamespace[namespace]
                    ?: readPermissionRules(client, namespace).also { permissionRulesByNamespace[namespace] = it }
            } else PermissionRules.unavailable("Object identity is unavailable")
            objectItem(
                resource,
                item,
                rules.allows(resource.group, resource.name, "patch", name),
                rules.allows(resource.group, resource.name, "delete", name),
                rules.error,
            )
        }
    }

    private fun objectItem(
        resource: ApiResource,
        item: JsonObject,
        patchPermission: PermissionState,
        deletePermission: PermissionState,
        permissionError: String?,
    ): FeatureItem {
        val metadata = item.obj("metadata")
        val name = metadata?.string("name") ?: "unknown"
        val namespace = metadata?.string("namespace")
        return FeatureItem(
            id = listOf(resource.featureKey, namespace, name).filterNotNull().joinToString("/"),
            title = name,
            subtitle = listOfNotNull(namespace, metadata?.string("creationTimestamp")).joinToString(" · "),
            status = item.obj("status")?.string("phase") ?: item.obj("status")?.string("state"),
            fields = mapOf(
                "Kind" to resource.kind,
                "API version" to resource.apiVersion,
                "API verbs" to resource.verbs.sorted().joinToString(", "),
                "RBAC patch permission" to patchPermission.label,
                "RBAC delete permission" to deletePermission.label,
                "RBAC permission detail" to permissionError,
                "Namespace" to namespace,
                "Name" to name,
                "Labels" to metadata?.obj("labels")?.entries?.joinToString { "${it.key}=${it.value.primitiveText()}" },
                "Object JSON" to if (resource.kind == "Secret") {
                    JsonObject(item.filterKeys { it != "data" && it != "stringData" }).toString()
                } else item.toString(),
            ),
        )
    }

    private fun PanelAction.resourceTarget(requireKind: Boolean): ResourceTarget {
        val parts = targetId?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val kind = parameters.string("kind") ?: parts.firstOrNull()?.takeIf { parts.size == 3 }
        val namespace = parameters.string("namespace") ?: if (parts.size >= 3) parts.getOrNull(parts.size - 2) else null
        val name = parameters.string("name") ?: parts.lastOrNull()
        val inferredApi = parameters.string("apiVersion") ?: when (kind?.lowercase()) {
            "pod", "pods", "service", "services", "configmap", "secret", "namespace", "node" -> "v1"
            "deployment", "deployments", "statefulset", "statefulsets", "daemonset", "daemonsets", "replicaset", "replicasets" -> "apps/v1"
            else -> null
        }
        require(!requireKind || !kind.isNullOrBlank()) { "Resource kind is required" }
        require(inferredApi != null) { "API version is required for this resource" }
        require(name != null && isSafeSegment(name)) { "Resource name is required and must be valid" }
        val normalizedKind = kind?.let(::canonicalKind) ?: ""
        val normalizedNamespace = namespace?.takeIf { it.isNotBlank() } ?: "default"
        require(isSafeSegment(normalizedNamespace)) { "Namespace is invalid" }
        return ResourceTarget(inferredApi, normalizedKind, normalizedNamespace, name)
    }

    private fun PanelAction.requireConfirmation(message: String) {
        if (!isConfirmed()) throw IllegalArgumentException(message)
    }

    private fun requireAllowedPermission(permission: PermissionState, operation: String, detail: String?) {
        when (permission) {
            PermissionState.ALLOWED -> Unit
            PermissionState.DENIED -> throw ApiCallException(InfraError(ErrorKind.PERMISSION, "Kubernetes RBAC denied $operation"))
            PermissionState.UNKNOWN -> throw ApiCallException(
                InfraError(ErrorKind.PERMISSION, "Cannot safely verify Kubernetes RBAC for $operation${detail?.let { ": $it" }.orEmpty()}"),
            )
        }
    }

    private fun PanelAction.isConfirmed(): Boolean = parameters.bool("confirmed") == true

    private fun client(profile: ConnectionProfile, credentials: CredentialPayload) = JsonApiClient(
        profile = profile,
        defaultHeaders = mapOf("Authorization" to "Bearer ${credentials.apiToken.trim()}"),
    )

    private fun validateConnection(profile: ConnectionProfile, credentials: CredentialPayload) {
        require(profile.product == ProductId.KUBERNETES) { "This connection is not a Kubernetes cluster" }
        require(!profile.isDemo) { "Demo connections are handled locally and cannot use the live Kubernetes API" }
        require(credentials.apiToken.isNotBlank()) { "A Kubernetes bearer token is required" }
    }

    private fun hostLabel(profile: ConnectionProfile): String = profile.endpoint.substringAfter("://").substringBefore('/').substringBefore(':')

    private fun errorMessage(error: Throwable): String = when (error) {
        is ApiCallException -> when (error.error.statusCode) {
            401 -> "Kubernetes rejected the bearer token (401 Unauthorized)"
            403 -> "Kubernetes RBAC denied this request (403 Forbidden): ${error.error.message}"
            404 -> "The Kubernetes API resource or operation is unavailable (404)"
            else -> error.error.message
        }
        else -> error.message ?: "Kubernetes request failed"
    }

    private data class ReadResult(
        val items: List<JsonObject>,
        val count: Int?,
        val available: Boolean,
        val error: String? = null,
    )

    private data class ApiDiscovery(
        val resources: List<ApiResource>,
        val failures: List<String>,
    ) {
        fun warning(): String? = failures.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private enum class PermissionState(val label: String) {
        ALLOWED("Allowed"),
        DENIED("Denied"),
        UNKNOWN("Unknown"),
    }

    private data class ResourcePermissionRule(
        val apiGroups: Set<String>,
        val resources: Set<String>,
        val verbs: Set<String>,
        val resourceNames: Set<String>,
    )

    private data class PermissionRules(
        val rules: List<ResourcePermissionRule>,
        val error: String? = null,
    ) {
        fun allows(group: String, resource: String, verb: String, name: String): PermissionState {
            val explicitlyAllowed = rules.any { rule ->
                ("*" in rule.apiGroups || group in rule.apiGroups) &&
                    ("*" in rule.resources || resource in rule.resources) &&
                    ("*" in rule.verbs || verb in rule.verbs) &&
                    (rule.resourceNames.isEmpty() || name in rule.resourceNames)
            }
            return when {
                explicitlyAllowed -> PermissionState.ALLOWED
                error != null -> PermissionState.UNKNOWN
                else -> PermissionState.DENIED
            }
        }

        companion object {
            fun unavailable(message: String) = PermissionRules(emptyList(), message)
        }
    }

    private data class ApiResource(
        val group: String,
        val version: String,
        val name: String,
        val kind: String,
        val namespaced: Boolean,
        val verbs: Set<String>,
        val shortNames: List<String>,
    ) {
        val apiVersion: String get() = if (group.isBlank()) version else "$group/$version"
        val featureKey: String get() = "${group.ifBlank { "core" }}/$version/$name"
        fun collectionPath(): String = if (group.isBlank()) "api/$version/$name" else "apis/$group/$version/$name"
        fun objectPath(namespace: String, objectName: String): String {
            require(isSafeKubernetesSegment(objectName)) { "Invalid object name" }
            return if (namespaced) {
                require(isSafeKubernetesSegment(namespace)) { "Invalid namespace" }
                "${collectionPath().substringBeforeLast("/")}/namespaces/$namespace/$name/$objectName"
            } else "${collectionPath()}/$objectName"
        }
    }

    private data class ResourceTarget(val apiVersion: String, val kind: String, val namespace: String, val name: String)

    private data class ResourceObjectTarget(val resource: ApiResource, val namespace: String?, val name: String)

    private data class ManifestDocument(
        val number: Int,
        val kind: String,
        val namespace: String?,
        val name: String,
        val path: String,
        val document: JsonObject,
        val apiGroup: String,
        val resourceName: String,
    )

    private data class ManifestPermission(
        val document: ManifestDocument,
        val state: PermissionState,
        val error: String?,
    )

    private data class RolloutObservation(
        val pending: Boolean,
        val ready: Boolean = false,
        val failure: String? = null,
        val detail: String,
    )

    private data class WorkloadResource(val apiVersion: String, val plural: String, val kind: String) {
        fun objectPath(namespace: String, name: String): String {
            require(isSafeKubernetesSegment(namespace) && isSafeKubernetesSegment(name)) { "Invalid workload name or namespace" }
            val groupPath = if (apiVersion.startsWith("apps/")) "apis/$apiVersion" else "api/$apiVersion"
            return "$groupPath/namespaces/$namespace/$plural/$name"
        }
    }

    private fun workloadResource(apiVersion: String, kind: String): WorkloadResource? {
        val canonical = canonicalKind(kind)
        return when (apiVersion to canonical) {
            "apps/v1" to "Deployment" -> WorkloadResource("apps/v1", "deployments", canonical)
            "apps/v1" to "StatefulSet" -> WorkloadResource("apps/v1", "statefulsets", canonical)
            "apps/v1" to "DaemonSet" -> WorkloadResource("apps/v1", "daemonsets", canonical)
            "apps/v1" to "ReplicaSet" -> WorkloadResource("apps/v1", "replicasets", canonical)
            else -> null
        }
    }

    private fun JsonObject.items(): List<JsonObject> = (this["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): List<JsonElement>? = (this[key] as? JsonArray)?.toList()
    private fun JsonObject.string(key: String): String? = this[key]?.primitiveText()
    private fun JsonObject.int(key: String): Int? = this[key]?.primitiveText()?.toIntOrNull()
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
    private fun JsonObject.quantity(key: String): Double? = this[key]?.primitiveText()?.let(::parseQuantity)
    private fun JsonElement.obj(key: String): JsonObject? = (this as? JsonObject)?.obj(key)
    private fun JsonElement.array(key: String): List<JsonElement>? = (this as? JsonObject)?.array(key)
    private fun JsonElement.string(key: String): String? = (this as? JsonObject)?.string(key)
    private fun JsonElement.int(key: String): Int? = (this as? JsonObject)?.int(key)
    private fun JsonElement.bool(key: String): Boolean? = (this as? JsonObject)?.bool(key)
    private fun JsonObject.nodeReady(): Boolean = obj("status")?.array("conditions")?.firstOrNull { it.string("type") == "Ready" }?.string("status") == "True"
    private fun JsonObject.containerStatuses(): List<JsonObject> = obj("status")?.array("containerStatuses").orEmpty().mapNotNull { it as? JsonObject }
    private fun JsonObject.namespaceName(): String = "${obj("metadata")?.string("namespace") ?: "default"}/${obj("metadata")?.string("name") ?: "unknown"}"

    private fun JsonElement.primitiveText(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun jsonObject(vararg values: Pair<String, JsonElement?>): JsonObject = JsonObject(values.mapNotNull { (key, value) -> value?.let { key to it } }.toMap())

    private fun resourceCategory(kind: String, group: String = ""): String = when {
        kind in setOf("Deployment", "StatefulSet", "DaemonSet", "ReplicaSet", "Pod", "Job", "CronJob", "ReplicationController") -> "Workloads"
        kind in setOf("Service", "Ingress", "IngressClass", "NetworkPolicy", "EndpointSlice", "Endpoints", "Gateway", "HTTPRoute") -> "Network"
        kind in setOf("ConfigMap", "Secret", "ResourceQuota", "LimitRange") -> "Config"
        kind in setOf("PersistentVolume", "PersistentVolumeClaim", "StorageClass", "VolumeAttachment", "CSIDriver", "CSINode") -> "Storage"
        kind in setOf("Node", "Namespace", "Event", "ComponentStatus", "PodTemplate", "PriorityClass", "RuntimeClass") -> "Cluster"
        kind in setOf("ServiceAccount", "Role", "ClusterRole", "RoleBinding", "ClusterRoleBinding") -> "Access Control"
        group.isNotBlank() -> "Custom Resources"
        else -> "Cluster"
    }

    private fun canonicalKind(kind: String): String = when (kind.lowercase().removeSuffix("s")) {
        "deployment" -> "Deployment"
        "statefulset" -> "StatefulSet"
        "daemonset" -> "DaemonSet"
        "replicaset" -> "ReplicaSet"
        "pod" -> "Pod"
        "service" -> "Service"
        "configmap" -> "ConfigMap"
        "secret" -> "Secret"
        "node" -> "Node"
        "namespace" -> "Namespace"
        else -> kind
    }

    private fun resourceNameForKind(kind: String): String? = when (canonicalKind(kind)) {
        "Deployment" -> "deployments"
        "StatefulSet" -> "statefulsets"
        "DaemonSet" -> "daemonsets"
        "ReplicaSet" -> "replicasets"
        "Pod" -> "pods"
        "Service" -> "services"
        "ConfigMap" -> "configmaps"
        "Secret" -> "secrets"
        "Node" -> "nodes"
        "Namespace" -> "namespaces"
        else -> null
    }

    private fun isSafeSegment(value: String): Boolean = isSafeKubernetesSegment(value)

    private fun parseQuantity(raw: String): Double? {
        val match = Regex("^([+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+))(n|u|m|k|K|M|G|T|P|E|Ki|Mi|Gi|Ti|Pi|Ei)?$").matchEntire(raw.trim()) ?: return raw.toDoubleOrNull()
        val number = match.groupValues[1].toDoubleOrNull() ?: return null
        val multiplier = when (match.groupValues[2]) {
            "n" -> 1e-9
            "u" -> 1e-6
            "m" -> 1e-3
            "k", "K" -> 1e3
            "M" -> 1e6
            "G" -> 1e9
            "T" -> 1e12
            "P" -> 1e15
            "E" -> 1e18
            "Ki" -> 1024.0
            "Mi" -> 1024.0 * 1024
            "Gi" -> 1024.0 * 1024 * 1024
            "Ti" -> 1024.0 * 1024 * 1024 * 1024
            "Pi" -> 1024.0 * 1024 * 1024 * 1024 * 1024
            "Ei" -> 1024.0 * 1024 * 1024 * 1024 * 1024 * 1024
            else -> 1.0
        }
        return number * multiplier
    }

    private fun Double.toLongOrNull(): Long? = if (isFinite() && this >= 0.0 && this <= Long.MAX_VALUE.toDouble()) toLong() else null
    private fun formatNumber(value: Double): String = if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
}

private val ResourceCategoryNames = listOf("Workloads", "Network", "Config", "Storage", "Cluster", "Access Control", "Custom Resources")
private const val PARTIAL_METADATA_ACCEPT = "application/json;as=PartialObjectMetadata;g=meta.k8s.io;v=v1"
private const val POD_LOG_TAIL_LINES = 200
private const val MAX_POD_LOG_CHARS = 50_000
private const val ROLLOUT_READINESS_ATTEMPTS = 15
private const val ROLLOUT_READINESS_POLL_INTERVAL_MS = 2_000L

private fun isSafeKubernetesSegment(value: String): Boolean =
    value.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,252}")) && value != "." && value != ".."
