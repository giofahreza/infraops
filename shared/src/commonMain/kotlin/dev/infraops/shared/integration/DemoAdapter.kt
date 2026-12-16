package dev.infraops.shared.integration

import dev.infraops.shared.model.AccountSummary
import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.ConnectionHealth
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.DataValue
import dev.infraops.shared.model.MachineSummary
import dev.infraops.shared.model.ProductCategory
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.ProductSummary
import dev.infraops.shared.model.ResourceCount
import dev.infraops.shared.model.SummaryNotice
import dev.infraops.shared.platform.currentEpochMillis
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Local, in-memory demo behavior. It has no network dependency by construction. */
class DemoAdapter(override val product: ProductId) : ProductAdapter {
    override val features: List<FeatureDefinition> = featuresFor(product)
    private val sessionState = mutableMapOf<Pair<String, String>, FeatureContent>()

    /** Drop all state owned by a removed demo profile. */
    fun discardProfileState(profileId: String) {
        sessionState.keys.removeAll { it.first == profileId }
    }

    override suspend fun verify(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<Verification> {
        demoProfileError(profile)?.let { return InfraResult.Failure(it) }
        return InfraResult.Success(Verification(profile.displayName, profile.endpoint, "Sample data"))
    }

    override suspend fun loadSummary(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<ProductSummary> {
        demoProfileError(profile)?.let { return InfraResult.Failure(it) }
        val proxmoxNodes = if (product == ProductId.PROXMOX) {
            sessionState[profile.id to "nodes"] ?: demoContent("nodes")
        } else null
        val proxmoxGuests = if (product == ProductId.PROXMOX) {
            sessionState[profile.id to "guests"] ?: demoContent("guests")
        } else null
        val proxmoxTasks = if (product == ProductId.PROXMOX) {
            sessionState[profile.id to "tasks"] ?: demoContent("tasks")
        } else null
        val proxmoxStorage = if (product == ProductId.PROXMOX) {
            sessionState[profile.id to "storage"] ?: demoContent("storage")
        } else null
        val kubernetesNodes = if (product == ProductId.KUBERNETES) {
            sessionState[profile.id to "nodes"] ?: demoContent("nodes")
        } else null
        val kubernetesWorkloads = if (product == ProductId.KUBERNETES) {
            sessionState[profile.id to "workloads"] ?: demoContent("workloads")
        } else null
        val kubernetesOverview = if (product == ProductId.KUBERNETES) {
            sessionState[profile.id to "overview"] ?: demoContent("overview")
        } else null
        return InfraResult.Success(if (product.category == ProductCategory.ACCOUNT_SERVICE) {
            ProductSummary.Account(
                AccountSummary(
                    accounts = DataValue.Available(2),
                    zones = DataValue.Available(4),
                    attentionLinks = listOf(SummaryNotice("2 DNS records need review", "dns")),
                ),
            )
        } else {
            val proxmoxAttentionLinks = if (product == ProductId.PROXMOX) buildList {
                val offlineNodes = proxmoxNodes?.items.orEmpty().count { it.status == "offline" }
                val failedTasks = proxmoxTasks?.items.orEmpty().count { it.status == "failed" }
                val runningTasks = proxmoxTasks?.items.orEmpty().count { it.status == "running" }
                val storageWarnings = proxmoxStorage?.items.orEmpty().count { it.status == "warning" }
                if (offlineNodes > 0) add(SummaryNotice("$offlineNodes node${if (offlineNodes == 1) "" else "s"} offline", "nodes"))
                if (storageWarnings > 0) add(SummaryNotice("$storageWarnings storage target${if (storageWarnings == 1) "" else "s"} ≥85% full", "storage"))
                if (runningTasks > 0) add(SummaryNotice("$runningTasks running task${if (runningTasks == 1) "" else "s"}", "tasks"))
                if (failedTasks > 0) add(SummaryNotice("$failedTasks recent task${if (failedTasks == 1) "" else "s"} failed", "tasks"))
            } else emptyList()
            val kubernetesAttentionLinks = if (product == ProductId.KUBERNETES) buildList {
                val notReadyNodes = kubernetesNodes?.items.orEmpty().count { !it.status.equals("Ready", ignoreCase = true) }
                val incompleteDeployments = kubernetesWorkloads?.items.orEmpty().count { item ->
                    val desired = item.fields["Desired replicas"]?.toIntOrNull()
                    val ready = item.fields["Ready replicas"]?.toIntOrNull()
                    desired != null && ready != null && ready < desired
                }
                val attentionPods = kubernetesWorkloads?.items.orEmpty().count {
                    it.status.equals("CrashLoopBackOff", ignoreCase = true) || it.status.equals("Failed", ignoreCase = true)
                }
                if (notReadyNodes > 0) add(SummaryNotice("$notReadyNodes node${if (notReadyNodes == 1) "" else "s"} not Ready", "nodes"))
                if (incompleteDeployments > 0) add(SummaryNotice("$incompleteDeployments deployment${if (incompleteDeployments == 1) "" else "s"} not fully ready", "workloads"))
                if (attentionPods > 0) {
                    val podLabel = "$attentionPods pod${if (attentionPods == 1) "" else "s"}"
                    add(SummaryNotice("$podLabel ${if (attentionPods == 1) "needs" else "need"} attention", "workloads"))
                }
            } else emptyList()
            val attentionLinks = when (product) {
                ProductId.PROXMOX -> proxmoxAttentionLinks
                ProductId.KUBERNETES -> kubernetesAttentionLinks
                else -> emptyList()
            }
            val summaryCounts = when (product) {
                ProductId.PROXMOX -> listOf(
                    ResourceCount("Nodes", DataValue.Available(proxmoxNodes?.items?.size ?: 0)),
                    ResourceCount("Guests", DataValue.Available(proxmoxGuests?.items.orEmpty().count { it.status != "template" })),
                    ResourceCount("Running", DataValue.Available(proxmoxGuests?.items.orEmpty().count { it.status == "running" })),
                    ResourceCount("Templates", DataValue.Available(proxmoxGuests?.items.orEmpty().count { it.status == "template" })),
                    ResourceCount("Storage", DataValue.Available(proxmoxStorage?.items?.size ?: 0)),
                    ResourceCount("Running tasks", DataValue.Available(proxmoxTasks?.items.orEmpty().count { it.status == "running" })),
                )
                ProductId.KUBERNETES -> listOf(
                    ResourceCount("Nodes", DataValue.Available(kubernetesNodes?.items?.size ?: 0)),
                    ResourceCount("Ready nodes", DataValue.Available(kubernetesNodes?.items.orEmpty().count { it.status.equals("Ready", ignoreCase = true) })),
                    ResourceCount("Pods", DataValue.Available(kubernetesOverview?.fields?.get("Pods")?.toIntOrNull() ?: 0)),
                    ResourceCount("Namespaces", DataValue.Available(kubernetesOverview?.fields?.get("Namespaces")?.toIntOrNull() ?: 0)),
                )
                else -> emptyList()
            }
            ProductSummary.Machine(
                MachineSummary(
                    cpuPercent = if (product in setOf(ProductId.PLESK, ProductId.CPANEL)) {
                        DataValue.Missing
                    } else DataValue.Available(21.3),
                    cpuLabel = if (product in setOf(ProductId.PLESK, ProductId.CPANEL)) {
                        DataValue.Available("Load 0.74 · 0.61 · 0.55")
                    } else if (product == ProductId.PROXMOX) {
                        DataValue.Available("Node pve-01")
                    } else DataValue.Available("12 cores · AMD EPYC"),
                    memoryUsedBytes = DataValue.Available(8_200_000_000L),
                    memoryTotalBytes = DataValue.Available(25_000_000_000L),
                    diskUsedBytes = DataValue.Available(41_000_000_000L),
                    diskTotalBytes = DataValue.Available(100_000_000_000L),
                    counts = summaryCounts,
                    attention = attentionLinks.map { it.message },
                    attentionLinks = attentionLinks,
                ),
            )
        })
    }

    override suspend fun loadFeature(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): InfraResult<FeatureContent> {
        demoProfileError(profile)?.let { return InfraResult.Failure(it) }
        val content = if (product == ProductId.PROXMOX && featureId == "overview") {
            proxmoxOverview(profile.id)
        } else if (product == ProductId.PROXMOX && featureId.startsWith("backups:guest:")) {
            proxmoxGuestBackupArchives(profile.id, featureId)
        } else if (product == ProductId.PROXMOX && featureId.startsWith("tasks:guest:")) {
            proxmoxGuestTaskHistory(profile.id, featureId)
        } else if (product == ProductId.PROXMOX && featureId.startsWith("guest:")) {
            proxmoxGuestDetails(profile.id, featureId)
        } else if (product == ProductId.PROXMOX && featureId.startsWith("node:")) {
            proxmoxNodeDetails(profile.id, featureId.removePrefix("node:"))
        } else sessionState[profile.id to featureId] ?: demoContent(featureId)
        return InfraResult.Success(content)
    }

    private fun proxmoxGuestBackupArchives(profileId: String, featureId: String): FeatureContent {
        val target = parseProxmoxGuestRoute(featureId, "backups:guest:")
            ?: return FeatureContent("Guest backups", warning = "The sample guest backup route is invalid.")
        val (node, kind, vmid) = target
        val archives = sessionState[profileId to "backups:archives"] ?: demoContent("backups:archives")
        val matchingArchives = archives.items.filter {
            it.fields["Node"] == node && it.fields["Guest ID"] == vmid
        }
        return FeatureContent(
            "Backups · ${if (kind == "qemu") "VM" else "container"} $vmid",
            matchingArchives,
        )
    }

    private fun proxmoxGuestTaskHistory(profileId: String, featureId: String): FeatureContent {
        val target = parseProxmoxGuestRoute(featureId, "tasks:guest:")
            ?: return FeatureContent("Guest task history", warning = "The sample guest task route is invalid.")
        val (node, kind, vmid) = target
        val tasks = sessionState[profileId to "tasks"] ?: demoContent("tasks")
        val matchingTasks = tasks.items.filter {
            it.fields["Node"] == node && it.fields["Target"] == vmid
        }
        return FeatureContent(
            "Task history · ${if (kind == "qemu") "VM" else "container"} $vmid",
            matchingTasks,
        )
    }

    private fun proxmoxGuestDetails(profileId: String, featureId: String): FeatureContent {
        val target = parseProxmoxGuestRoute(featureId, "guest:") ?: return demoContent(featureId)
        val (node, kind, vmid) = target
        val detail = sessionState[profileId to featureId] ?: demoContent(featureId)
        val firewall = sessionState[profileId to "firewall:$node:$kind:$vmid"] ?: demoContent("firewall:$node:$kind:$vmid")
        val backups = proxmoxGuestBackupArchives(profileId, "backups:guest:$node:$kind:$vmid")
        val snapshots = sessionState[profileId to "snapshots:$node:$kind:$vmid"] ?: demoContent("snapshots:$node:$kind:$vmid")
        val tasks = proxmoxGuestTaskHistory(profileId, "tasks:guest:$node:$kind:$vmid")
        return detail.copy(fields = detail.fields + mapOf(
            "Firewall status" to firewall.fields["Enabled"],
            "Backup archive count" to backups.items.size.toString(),
            "Snapshot count" to snapshots.items.count { it.fields["Snapshot"] != "current" }.toString(),
            "Task count" to tasks.items.size.toString(),
        ))
    }

    private fun parseProxmoxGuestRoute(featureId: String, prefix: String): Triple<String, String, String>? {
        if (!featureId.startsWith(prefix)) return null
        val parts = featureId.removePrefix(prefix).split(':')
        if (parts.size != 3 || parts.any(String::isBlank) || parts[1] !in setOf("qemu", "lxc") || parts[2].toIntOrNull() == null) {
            return null
        }
        return Triple(parts[0], parts[1], parts[2])
    }

    private fun proxmoxNodeDetails(profileId: String, node: String): FeatureContent {
        val details = demoNodeDetails(node)
        val nodes = sessionState[profileId to "nodes"] ?: demoContent("nodes")
        val guests = sessionState[profileId to "guests"] ?: demoContent("guests")
        val nodeGuests = guests.items.filter { it.fields["Node"] == node }
        val status = nodes.items.firstOrNull { it.id == node }?.status ?: "unknown"
        val createFields = guests.fields["Create options JSON"]?.let { mapOf("Create options JSON" to it) }.orEmpty()
        if (status == "online") return details.copy(
            items = details.items + nodeGuests,
            fields = details.fields + createFields,
        )
        return details.copy(
            items = emptyList(),
            fields = details.fields + mapOf(
                "Status" to status,
                "Uptime seconds" to null,
                "CPU load" to null,
            ) + createFields,
            warning = "Live node metrics are unavailable while this sample node is $status.",
        )
    }

    private fun proxmoxOverview(profileId: String): FeatureContent {
        val nodes = sessionState[profileId to "nodes"] ?: demoContent("nodes")
        val guests = sessionState[profileId to "guests"] ?: demoContent("guests")
        val tasks = sessionState[profileId to "tasks"] ?: demoContent("tasks")
        val storage = sessionState[profileId to "storage"] ?: demoContent("storage")
        val disks = sessionState[profileId to "disks"] ?: demoContent("disks")
        val guestCount = guests.items.count { it.status != "template" }
        val templateCount = guests.items.count { it.status == "template" }
        val runningCount = guests.items.count { it.status == "running" }
        val storageWarnings = storage.items.count { it.status == "warning" }
        val failedTasks = tasks.items.count { it.status == "failed" }
        val runningTasks = tasks.items.count { it.status == "running" }
        val inventory = buildList {
            guests.items.forEach { item -> add(item.copy(fields = item.fields + mapOf("Inventory section" to "VMs and containers", "Inventory type" to "guests"))) }
            nodes.items.forEach { item -> add(item.copy(fields = item.fields + mapOf("Inventory section" to "Nodes", "Inventory type" to "nodes"))) }
            storage.items.forEach { item ->
                val route = item.id.split(':', limit = 2).takeIf { it.size == 2 }?.let { "storage:${it[0]}:${it[1]}" }
                add(item.copy(fields = item.fields + mapOf("Feature route" to route, "Inventory section" to "Storage", "Inventory type" to "storage")))
            }
            disks.items.forEach { item -> add(item.copy(fields = item.fields + mapOf("Inventory section" to "Disks", "Inventory type" to "disks"))) }
        }
        return FeatureContent("Cluster overview", items = inventory, fields = mapOf(
            "Proxmox version" to "9.1.1",
            "Nodes" to nodes.items.size.toString(),
            "Guests and templates" to guests.items.size.toString(),
            "Storage targets" to storage.items.size.toString(),
            "Physical disks" to disks.items.size.toString(),
            "Guest count" to guestCount.toString(),
            "Template count" to templateCount.toString(),
            "Running guests" to runningCount.toString(),
            "Storage alerts" to "$storageWarnings target${if (storageWarnings == 1) "" else "s"} above 85%",
            "Failed tasks" to failedTasks.toString(),
            "Running tasks" to runningTasks.toString(),
            "Sample data" to "Yes",
        ))
    }

    override suspend fun performAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): InfraResult<ActionReceipt> {
        demoProfileError(profile)?.let { return InfraResult.Failure(it) }
        if ((action.requiresConfirmation || action.destructive) && action.parameters["confirmed"]?.jsonPrimitive?.contentOrNull != "true") {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Confirm this demo action before continuing"))
        }
        validateCloudflareMcpDemoAction(action)?.let { return InfraResult.Failure(it) }
        if (product == ProductId.CLOUDFLARE && action.id == "warp-device.tags.update") {
            val accountId = action.parameters.string("accountId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a Cloudflare account"))
            val deviceId = action.parameters.string("deviceId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a WARP device"))
            val rawTags = action.parameters.string("tags") ?: action.parameters.string("tagsJson")
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter device tags, one name=value pair per line"))
            val tags = try {
                parseCloudflareWarpDeviceTags(rawTags)
            } catch (error: IllegalArgumentException) {
                return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Device tags are invalid"))
            }
            val tagSummary = tags.entries.sortedBy { it.key.lowercase() }.joinToString(" · ") { (name, value) ->
                "$name=${(value as JsonPrimitive).contentOrNull.orEmpty()}"
            }.ifBlank { "None" }
            val tagFields = mapOf("Tags" to tagSummary, "Edit payload JSON" to tags.toString())
            val listRoute = "warp-devices:$accountId"
            val listKey = profile.id to listRoute
            val list = sessionState[listKey] ?: demoContent(listRoute)
            if (list.items.none { it.id == deviceId }) {
                return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The selected WARP device is no longer available"))
            }
            sessionState[listKey] = list.copy(items = list.items.map { item ->
                if (item.id == deviceId) item.copy(fields = item.fields + tagFields) else item
            })
            val detailRoute = "warp-device:$accountId:$deviceId"
            val detailKey = profile.id to detailRoute
            val detail = sessionState[detailKey] ?: demoContent(detailRoute)
            sessionState[detailKey] = detail.copy(fields = detail.fields + tagFields)
            return InfraResult.Success(ActionReceipt(
                operationId = "demo-${currentEpochMillis()}",
                message = "Device tags updated in demo. No server was changed.",
                completed = true,
                simulated = true,
            ))
        }
        if (product == ProductId.PROXMOX) {
            if (!isSupportedProxmoxDemoAction(action.id)) {
                return InfraResult.Failure(
                    InfraError(ErrorKind.UNSUPPORTED, "This Proxmox action is not available in the local demo"),
                )
            }
            val parameters = action.parameters
            val guest = demoGuestContext(action)
            val node = parameters.string("node") ?: guest["node"] ?: "pve-01"
            val kind = parameters.string("kind") ?: guest["kind"] ?: "qemu"
            val vmid = parameters.string("vmid") ?: guest["vmid"] ?: "100"
            if (action.id == "guest.delete" && parameters.string("confirmTarget") != vmid) {
                return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter guest ID $vmid to confirm deletion"))
            }
            if (action.id == "node.reboot" || action.id == "node.shutdown") {
                val nodeTarget = parameters.string("node") ?: action.targetId
                if (nodeTarget.isNullOrBlank() || parameters.string("confirmTarget") != nodeTarget) {
                    return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter the exact node name to confirm this power action"))
                }
            }
            if (action.id in setOf("backup.archive.delete", "backup.file.delete")) {
                val archiveId = action.targetId.orEmpty().removePrefix("archive:").split(':', limit = 3).lastOrNull()
                if (archiveId.isNullOrBlank() || parameters.string("confirmArchive") != archiveId) {
                    return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter the exact archive identifier to delete it"))
                }
            }
            if (action.id in setOf("backup.archive.restore", "backup.file.restore") && parameters.string("confirmVmid") != vmid) {
                return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter the exact guest ID to confirm this restore"))
            }
            val target = action.targetId.orEmpty()
            val featureId = when {
                action.id.startsWith("snapshot.") -> target.takeIf { it.startsWith("snapshots:") }
                    ?: "snapshots:$node:$kind:$vmid"
                action.id.startsWith("firewall.") -> target.takeIf { it.startsWith("firewall:") }
                    ?: "firewall:$node:$kind:$vmid"
                action.id.startsWith("backup.archive.") || action.id.startsWith("backup.file.") -> "backups:archives"
                action.id.startsWith("backup-job.") -> "backups:jobs"
                action.id == "backup.create" -> "backups:archives"
                action.id == "replication.run" -> "replication"
                action.id.startsWith("node.") -> "nodes"
                action.id.startsWith("guest.") || action.id.startsWith("vm.") || action.id.startsWith("lxc.") || action.id.startsWith("disk.") -> "guests"
                else -> "overview"
            }
            return performProxmoxDemoAction(profile, featureId, action)
        }
        if (product == ProductId.CLOUDFLARE && action.id == "access.user.passkey.delete") {
            val accountId = action.parameters.string("accountId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a Cloudflare account"))
            val userId = action.parameters.string("userId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select an Access user"))
            val authenticatorId = action.parameters.string("authenticatorId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a passkey"))
            if (action.targetId != authenticatorId || action.parameters.string("confirmTarget") != authenticatorId) {
                return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter the exact passkey ID to confirm removal"))
            }
            val featureId = "access-user:$accountId:$userId"
            val key = profile.id to featureId
            val content = sessionState[key] ?: demoContent(featureId)
            if (content.items.none { it.id == authenticatorId && it.fields["Authenticator ID"] == authenticatorId }) {
                return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The selected passkey is no longer enrolled"))
            }
            val nextItems = content.items.filterNot { it.id == authenticatorId }
            sessionState[key] = content.copy(
                items = nextItems,
                fields = content.fields + ("Passkeys" to nextItems.count { it.fields["Authenticator ID"] != null }.toString()),
            )
            return InfraResult.Success(ActionReceipt(
                operationId = "demo-${currentEpochMillis()}",
                message = "Passkey removal simulated in demo. No server was changed.",
                completed = true,
                simulated = true,
            ))
        }
        if (product == ProductId.CLOUDFLARE && action.id == "access.user.seats.update") {
            val accountId = action.parameters.string("accountId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a Cloudflare account"))
            val userId = action.parameters.string("userId")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select an Access user"))
            val seatUid = action.parameters.string("seatUid")?.takeIf(String::isNotBlank)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a Zero Trust seat"))
            val accessSeat = action.parameters.string("accessSeat")?.let(::parseStrictBoolean)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Choose whether the Access seat is enabled"))
            val gatewaySeat = action.parameters.string("gatewaySeat")?.let(::parseStrictBoolean)
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Choose whether the Gateway seat is enabled"))
            val listKey = profile.id to "access-users:$accountId"
            val users = sessionState[listKey] ?: demoContent("access-users:$accountId")
            val user = users.items.firstOrNull { it.id == userId && it.fields["Seat UID"] == seatUid }
                ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The selected Zero Trust seat is no longer available"))
            val seatFields = mapOf(
                "Seat UID" to seatUid.takeUnless { !accessSeat && !gatewaySeat },
                "Access seat enabled" to accessSeat.toString(),
                "Gateway seat enabled" to gatewaySeat.toString(),
                "Seats" to demoAccessSeatSummary(accessSeat, gatewaySeat),
            )
            sessionState[listKey] = users.copy(items = users.items.map { item ->
                if (item.id == userId) item.copy(fields = item.fields + seatFields) else item
            })
            val detailKey = profile.id to "access-user:$accountId:$userId"
            val detail = sessionState[detailKey] ?: demoContent("access-user:$accountId:$userId")
            sessionState[detailKey] = detail.copy(fields = detail.fields + seatFields)
            return InfraResult.Success(ActionReceipt(
                operationId = "demo-${currentEpochMillis()}",
                message = "Seat changes simulated in demo. No server was changed.",
                completed = true,
                simulated = true,
            ))
        }
        if (product == ProductId.CLOUDFLARE && action.id in setOf(
                "access.organization.mfa.update", "access.organization.mfa.reset",
                "access.organization.piv.update", "access.organization.piv.reset",
            )) {
            return performCloudflareOrganizationAction(profile, action)
        }
        val featureId = when {
            action.id.startsWith("dns.") -> "dns"
            action.id.startsWith("guest.") || action.id.startsWith("vm.") || action.id.startsWith("lxc.") -> "guests"
            action.id.startsWith("service.") -> "services"
            action.id.startsWith("backup.") -> "backups"
            else -> "overview"
        }
        val key = profile.id to featureId
        val content = sessionState[key] ?: demoContent(featureId)
        val target = action.targetId
        val nextItems = when {
            action.id.endsWith("delete") && target != null -> content.items.filterNot { it.id == target }
            target != null && (action.id.endsWith("start") || action.id.endsWith("resume")) -> content.items.map {
                if (it.id == target) it.copy(status = "running") else it
            }
            target != null && action.id.endsWith("stop") -> content.items.map {
                if (it.id == target) it.copy(status = "stopped") else it
            }
            target != null && action.id.endsWith("pause") -> content.items.map {
                if (it.id == target) it.copy(status = "paused") else it
            }
            else -> content.items
        }
        sessionState[key] = content.copy(items = nextItems)
        val returnsSecret = product == ProductId.CLOUDFLARE && action.id in setOf(
            "access.service-token.create", "access.service-token.rotate", "access.service-token.refresh", "tunnel.token.get",
        )
        return InfraResult.Success(
            ActionReceipt(
                operationId = "demo-${currentEpochMillis()}",
                message = if (returnsSecret) "Simulated secret preview. This value is fake and cannot authenticate." else "Simulated in demo. No server was changed.",
                completed = true,
                simulated = true,
                oneTimeSecret = if (returnsSecret) "DEMO-ONLY-NOT-A-REAL-SECRET" else null,
            ),
        )
    }

    private fun validateCloudflareMcpDemoAction(action: PanelAction): InfraError? {
        if (product != ProductId.CLOUDFLARE || !action.id.startsWith("mcp.")) return null
        return runCatching {
            val parameters = action.parameters
            fun serverId(value: String?) {
                require(!value.isNullOrBlank() && value.length <= 32 && MCP_SERVER_ID_PATTERN.matches(value)) {
                    "Enter a lowercase MCP server ID using letters, numbers, and hyphens"
                }
            }
            fun portalId(value: String?) {
                require(!value.isNullOrBlank() && value.length <= 32 && MCP_PORTAL_ID_PATTERN.matches(value)) {
                    "Enter a lowercase MCP portal ID"
                }
            }
            fun requiredText(key: String, message: String) {
                require(!parameters.string(key).isNullOrBlank()) { message }
            }
            fun jsonArray(key: String, label: String): JsonArray? {
                val raw = parameters.string(key)?.trim()?.takeIf(String::isNotEmpty) ?: return null
                val parsed = runCatching { Json.parseToJsonElement(raw) }
                    .getOrElse { throw IllegalArgumentException("$label must contain valid JSON") }
                require(parsed is JsonArray) { "$label must be a JSON array" }
                return parsed
            }
            fun validateServerFields() {
                requiredText("name", "Enter an MCP server name")
                requiredText("hostname", "Enter the upstream MCP endpoint URL")
                require(parameters.string("authType") in MCP_AUTH_TYPES) {
                    "Choose OAuth, bearer token, or unauthenticated access"
                }
                jsonArray("updatedToolsJson", "Tool overrides")
                jsonArray("updatedPromptsJson", "Prompt overrides")
            }
            fun validatePortalFields() {
                requiredText("name", "Enter an MCP portal name")
                requiredText("hostname", "Enter the portal hostname")
                parameters.string("codeMode")?.takeIf(String::isNotBlank)?.let { codeMode ->
                    require(codeMode in MCP_PORTAL_CODE_MODES) { "Choose a supported MCP portal code mode" }
                }
                jsonArray("serversJson", "Attached servers")?.forEach { element ->
                    val server = element as? JsonObject
                        ?: throw IllegalArgumentException("Each attached server must be a JSON object")
                    serverId(server.string("server_id"))
                }
            }
            when (action.id) {
                "mcp.server.create" -> {
                    serverId(parameters.string("id"))
                    validateServerFields()
                }
                "mcp.server.update" -> {
                    serverId(parameters.string("serverId"))
                    validateServerFields()
                }
                "mcp.server.delete", "mcp.server.sync" -> serverId(parameters.string("serverId"))
                "mcp.portal.create" -> {
                    portalId(parameters.string("id"))
                    validatePortalFields()
                }
                "mcp.portal.update" -> {
                    portalId(parameters.string("portalId"))
                    validatePortalFields()
                }
                "mcp.portal.delete" -> portalId(parameters.string("portalId"))
                "mcp.portal.server.update", "mcp.portal.server.delete" -> {
                    portalId(parameters.string("portalId"))
                    serverId(parameters.string("serverId"))
                    if (action.id.endsWith(".update")) {
                        jsonArray("updatedToolsJson", "Portal tool overrides")
                        jsonArray("updatedPromptsJson", "Portal prompt overrides")
                    }
                }
            }
        }.exceptionOrNull()?.let { error ->
            InfraError(ErrorKind.VALIDATION, error.message ?: "Check the MCP settings and try again")
        }
    }

    private fun demoProfileError(profile: ConnectionProfile): InfraError? = when {
        profile.product != product -> InfraError(ErrorKind.VALIDATION, "This sample adapter only supports ${product.label} profiles")
        !profile.isDemo -> InfraError(ErrorKind.VALIDATION, "Live connections cannot use sample data")
        else -> null
    }

    private fun isSupportedProxmoxDemoAction(actionId: String): Boolean = actionId in setOf(
        "node.reboot", "node.shutdown",
        "guest.create-vm", "guest.create-lxc", "guest.configure", "guest.delete", "guest.clone", "guest.migrate",
        "guest.start", "guest.shutdown", "guest.reboot", "guest.stop", "guest.reset", "guest.suspend", "guest.resume",
        "guest.convert-template", "guest.disk.add", "guest.disk.detach", "guest.move-disk", "guest.resize-disk",
        "guest.network.configure", "guest.media.mount", "guest.media.eject",
        "vm.start", "vm.shutdown", "vm.reboot", "vm.stop", "vm.reset", "vm.suspend", "vm.resume", "vm.convert-template",
        "lxc.start", "lxc.shutdown", "lxc.reboot", "lxc.stop", "lxc.convert-template",
        "disk.move", "disk.resize",
        "snapshot.create", "snapshot.update", "snapshot.delete", "snapshot.rollback",
        "firewall.options", "firewall.create-rule", "firewall.delete-rule", "firewall.rule.delete",
        "firewall.rule.enable", "firewall.rule.disable",
        "backup.create", "backup.archive.notes", "backup.archive.protection", "backup.archive.restore", "backup.archive.delete",
        "backup.file.update", "backup.file.notes", "backup.file.protection", "backup.file.restore", "backup.file.delete",
        "backup-job.enable", "backup-job.pause", "replication.run",
    )

    private fun performProxmoxDemoAction(
        profile: ConnectionProfile,
        featureId: String,
        action: PanelAction,
    ): InfraResult<ActionReceipt> {
        val key = profile.id to featureId
        val current = sessionState[key] ?: demoContent(featureId)
        val target = action.targetId
        val parameters = action.parameters
        val context = demoGuestContext(action)
        val sourceNode = context["node"] ?: parameters.string("node") ?: "pve-01"
        val kind = context["kind"] ?: parameters.string("kind") ?: if (action.id == "guest.create-lxc") "lxc" else "qemu"
        val vmid = context["vmid"] ?: parameters.string("vmid") ?: "100"
        val guestId = "$kind:$sourceNode:$vmid"
        val guestInventory = sessionState[profile.id to "guests"] ?: demoContent("guests")
        val selectedGuest = guestInventory.items.firstOrNull { it.id == guestId }
        val guestStatus = selectedGuest?.status
        val template = guestStatus == "template"
        val eligibilityError = when (action.id) {
            "guest.start", "vm.start", "lxc.start" -> if (guestStatus != "stopped" || template) "Start is available only for stopped non-template guests" else null
            "guest.shutdown", "vm.shutdown", "lxc.shutdown", "guest.reboot", "vm.reboot", "lxc.reboot" -> if (guestStatus != "running" || template) "This action is available only for running guests" else null
            "guest.stop", "vm.stop", "lxc.stop" -> if (guestStatus != "running" && !(kind == "qemu" && guestStatus == "paused")) "Force stop is unavailable for this guest state" else null
            "guest.reset", "vm.reset", "guest.suspend", "vm.suspend" -> if (kind != "qemu" || guestStatus != "running" || template) "This action is available only for running QEMU virtual machines" else null
            "guest.resume", "vm.resume" -> if (kind != "qemu" || guestStatus != "paused" || template) "Resume is available only for paused QEMU virtual machines" else null
            "guest.delete" -> if (guestStatus != "stopped" && !template) "Stop the guest before deleting it" else null
            "guest.convert-template", "vm.convert-template", "lxc.convert-template" -> if (guestStatus != "stopped" || template) "Convert only a stopped non-template guest" else null
            "guest.configure" -> if (guestStatus != "stopped" || template) "Change guest hardware only while a non-template guest is stopped" else null
            "guest.disk.add", "guest.disk.detach", "guest.move-disk", "disk.move", "guest.network.configure", "guest.media.mount", "guest.media.eject" -> if (kind != "qemu" || guestStatus != "stopped" || template) "This hardware action requires a stopped QEMU virtual machine" else null
            "guest.resize-disk", "disk.resize" -> if (template || guestStatus == null) "Disk resize is unavailable for this guest" else null
            "guest.clone" -> if (selectedGuest == null || guestStatus in setOf("running", "paused", "unknown")) "Stop the source guest before cloning it" else null
            "guest.migrate" -> if (selectedGuest == null || template || guestStatus !in setOf("running", "stopped")) "This guest cannot be migrated in its current state" else null
            else -> null
        }
        if (eligibilityError != null) return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, eligibilityError))
        var next = current
        when (action.id) {
            "guest.create-vm", "guest.create-lxc", "guest.clone" -> {
                val newKind = if (action.id == "guest.create-lxc") "lxc" else kind
                val newNode = if (action.id == "guest.clone") parameters.string("target") ?: sourceNode else parameters.string("node") ?: "pve-01"
                val requestedId = if (action.id == "guest.clone") {
                    parameters.string("newid")
                } else {
                    parameters.string("vmid")
                        ?: guestInventory.items.mapNotNull { it.id.substringAfterLast(':').toIntOrNull() }.maxOrNull()?.plus(1)?.toString()
                        ?: "103"
                }
                val newId = requestedId ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter a numeric guest ID of at least 100"))
                val numericId = newId.toIntOrNull()?.takeIf { it >= 100 }
                    ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Enter a numeric guest ID of at least 100"))
                if (guestInventory.items.any { it.id.substringAfterLast(':').toIntOrNull() == numericId }) return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Guest ID $newId is already in use"))
                val name = parameters.string("name") ?: parameters.string("hostname") ?: "demo-$newId"
                val newGuestId = "$newKind:$newNode:$newId"
                val guest = FeatureItem(newGuestId, name, "${if (newKind == "qemu") "QEMU" else "LXC"} · $newNode · $newId", "stopped",
                    fields = mapOf("Guest ID" to newId, "Kind" to newKind, "Node" to newNode, "Status" to "stopped", "Demo action" to "Created locally"))
                if (current.items.none { it.id == newGuestId }) next = current.copy(items = current.items + guest)
                val detailKey = profile.id to "guest:$newNode:$newKind:$newId"
                sessionState[detailKey] = FeatureContent("$name details", fields = mapOf("Name" to name, "Guest ID" to newId, "Kind" to newKind, "Node" to newNode, "Status" to "stopped", "Sample data" to "Yes", "Demo action" to "Created locally"))
            }
            "guest.delete" -> {
                next = current.copy(items = current.items.filterNot { it.id == guestId || it.id == target })
                sessionState.remove(profile.id to "guest:$sourceNode:$kind:$vmid")
            }
            "guest.convert-template", "vm.convert-template", "lxc.convert-template" -> if (target != null) {
                next = current.copy(items = current.items.map { item ->
                    if (item.id == guestId || item.id == target) item.copy(status = "template", fields = item.fields + ("Status" to "template")) else item
                })
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail -> detail.copy(fields = detail.fields + ("Status" to "template")) }
            }
            "guest.start", "vm.start", "lxc.start", "guest.resume", "vm.resume" -> {
                next = updateDemoGuest(current, guestId, "running")
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { demoStatusDetail(it, "running") }
            }
            "guest.shutdown", "vm.shutdown", "lxc.shutdown", "guest.stop", "vm.stop", "lxc.stop" -> {
                next = updateDemoGuest(current, guestId, "stopped")
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { demoStatusDetail(it, "stopped") }
            }
            "guest.suspend", "vm.suspend" -> {
                next = updateDemoGuest(current, guestId, "paused")
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { demoStatusDetail(it, "paused") }
            }
            "guest.reboot", "vm.reboot", "lxc.reboot", "guest.reset", "vm.reset" -> {
                next = updateDemoGuest(current, guestId, "running")
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { demoStatusDetail(it, "running") }
            }
            "guest.configure" -> {
                val values = parameters.strings().filterKeys { it in setOf("cores", "sockets", "memory", "balloon", "bios", "machine", "description", "onboot", "agent") }
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail -> detail.copy(fields = detail.fields + values + mapOf("Demo action" to "Updated locally")) }
            }
            "guest.disk.add" -> {
                val slot = parameters.string("slot") ?: "scsi1"
                val disk = "$slot: ${parameters.string("storage") ?: "local-lvm"}:${parameters.string("size") ?: "20G"}"
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail ->
                    val existing = detail.fields["Attached disks"].orEmpty()
                    detail.copy(fields = detail.fields + mapOf("Attached disks" to listOf(existing, disk).filter { it.isNotBlank() }.joinToString("\n"), "Demo action" to "Disk added locally"))
                }
            }
            "guest.disk.detach" -> {
                val disk = parameters.string("disk") ?: "scsi0"
                updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail ->
                    val attached = detail.fields["Attached disks"].orEmpty().lines().filterNot { it.startsWith("$disk:") }
                    val unused = (detail.fields["Unused disks"].orEmpty().lines().filter { it != "None" } + detail.fields["Attached disks"].orEmpty().lines().filter { it.startsWith("$disk:") })
                    detail.copy(fields = detail.fields + mapOf("Attached disks" to attached.joinToString("\n").ifBlank { "Unavailable" }, "Unused disks" to unused.joinToString("\n").ifBlank { "None" }, "Demo action" to "Disk detached locally"))
                }
            }
            "guest.move-disk", "disk.move" -> updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail ->
                val disk = parameters.string("disk") ?: "scsi0"
                val storage = parameters.string("storage") ?: "local-lvm"
                detail.copy(fields = detail.fields + mapOf("Attached disks" to detail.fields["Attached disks"].orEmpty().replace(Regex("^${Regex.escape(disk)}: .*", RegexOption.MULTILINE), "$disk: $storage: moved locally"), "Demo action" to "Disk moved locally"))
            }
            "guest.resize-disk", "disk.resize" -> updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail ->
                val disk = parameters.string("disk") ?: "scsi0"
                val size = parameters.string("size") ?: "+5G"
                detail.copy(fields = detail.fields + mapOf("Disk resize" to "$disk grew by $size (demo)", "Demo action" to "Disk resized locally"))
            }
            "guest.network.configure" -> updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail ->
                val key = parameters.string("key") ?: "net0"
                val device = "${parameters.string("model") ?: "virtio"},bridge=${parameters.string("bridge") ?: "vmbr0"}" +
                    (parameters.string("vlan")?.takeIf { it.isNotBlank() }?.let { ",tag=$it" } ?: "") +
                    (if (parameters.string("firewall") in setOf("true", "1")) ",firewall=1" else "")
                detail.copy(fields = detail.fields + mapOf("Network devices" to "${key}: $device", "Demo action" to "Network updated locally"))
            }
            "guest.media.mount", "guest.media.eject" -> updateDemoGuestDetail(profile.id, sourceNode, kind, vmid) { detail ->
                val device = parameters.string("device") ?: "ide2"
                val value = if (action.id == "guest.media.eject") "$device: none,media=cdrom" else "$device: ${parameters.string("iso") ?: "local:iso/debian-12.iso"},media=cdrom"
                val rows = detail.fields["Attached disks"].orEmpty().lines().filterNot { it.startsWith("$device:") } + value
                detail.copy(fields = detail.fields + mapOf("Attached disks" to rows.joinToString("\n"), "Demo action" to "Media updated locally"))
            }
            "guest.migrate" -> {
                val destination = parameters.string("target") ?: sourceNode
                val nodes = sessionState[profile.id to "nodes"] ?: demoContent("nodes")
                if (destination == sourceNode || nodes.items.none { it.id == destination && it.status == "online" }) {
                    return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Choose a different online destination node"))
                }
                if (parameters.string("online") in setOf("true", "1") && (kind != "qemu" || guestStatus != "running")) {
                    return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Live migration is available only for running QEMU virtual machines"))
                }
                val moved = current.items.firstOrNull { it.id == guestId || it.id == target }
                if (moved != null) {
                    next = current.copy(items = current.items.filterNot { it.id == guestId || it.id == target } + moved.copy(id = "$kind:$destination:$vmid", subtitle = "${if (kind == "qemu") "QEMU" else "LXC"} · $destination · $vmid", fields = moved.fields + mapOf("Node" to destination, "Demo action" to "Migrated locally")))
                    val detail = sessionState.remove(profile.id to "guest:$sourceNode:$kind:$vmid") ?: demoContent("guest:$sourceNode:$kind:$vmid")
                    sessionState[profile.id to "guest:$destination:$kind:$vmid"] = detail.copy(fields = detail.fields + mapOf("Node" to destination, "Demo action" to "Migrated locally"))
                }
            }
            "snapshot.create" -> {
                val snapshotContent = sessionState[profile.id to featureId] ?: demoContent(featureId)
                val name = parameters.string("snapname") ?: "demo-snapshot-${currentEpochMillis()}"
                if (name == "current" || snapshotContent.items.any { it.id == name }) return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Choose a new snapshot name"))
                if (parameters.string("vmstate") in setOf("true", "1") && (kind != "qemu" || guestStatus != "running")) {
                    return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Memory capture is available only for running QEMU virtual machines"))
                }
                if (snapshotContent.items.none { it.id == name }) sessionState[profile.id to featureId] = snapshotContent.copy(items = snapshotContent.items + FeatureItem(
                    name, name, parameters.string("description") ?: "No description", fields = mapOf("Snapshot" to name, "Parent" to "current", "Memory state" to if (parameters.string("vmstate") in setOf("true", "1")) "Included" else "Not included", "Demo action" to "Created locally"),
                ))
            }
            "snapshot.update" -> {
                val snapshot = parameters.string("snapshot") ?: target
                if (snapshot == "current") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The current state cannot be edited as a snapshot"))
                updateDemoFeature(profile.id, featureId) { content -> content.copy(items = content.items.map { item ->
                    if (item.id == snapshot) item.copy(subtitle = parameters.string("description"), fields = item.fields + mapOf("Description" to parameters.string("description"), "Demo action" to "Updated locally")) else item
                }) }
            }
            "snapshot.delete" -> {
                val snapshot = parameters.string("snapshot") ?: target
                if (snapshot == "current") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The current state cannot be deleted as a snapshot"))
                updateDemoFeature(profile.id, featureId) { content -> content.copy(items = content.items.filterNot { it.id == snapshot }) }
            }
            "snapshot.rollback" -> {
                val snapshot = parameters.string("snapshot") ?: target
                if (snapshot == "current") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The current state cannot be rolled back to itself"))
                if (guestStatus != "stopped") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Stop the guest before rolling back a snapshot"))
                updateDemoFeature(profile.id, featureId) { content -> content.copy(items = content.items.map { item ->
                    item.copy(status = if (item.id == snapshot) "current" else item.status?.takeUnless { it == "current" }, title = if (item.id == snapshot) "Current state" else item.title)
                }) }
            }
            "firewall.create-rule" -> {
                val content = sessionState[profile.id to featureId] ?: demoContent(featureId)
                val pos = ((content.items.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: -1) + 1).toString()
                sessionState[profile.id to featureId] = content.copy(items = content.items + FeatureItem(pos, "${parameters.string("type") ?: "IN"} · ${parameters.string("action") ?: "ACCEPT"}", parameters.string("macro") ?: parameters.string("dport"), "enabled", parameters.strings() + ("Demo action" to "Created locally")))
            }
            "firewall.delete-rule", "firewall.rule.delete" -> {
                val position = parameters.string("pos") ?: target
                val content = sessionState[profile.id to featureId] ?: demoContent(featureId)
                if (content.items.none { it.id == position }) return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Firewall rule was not found"))
                updateDemoFeature(profile.id, featureId) { content -> content.copy(items = content.items.filterNot { it.id == position }) }
            }
            "firewall.rule.enable", "firewall.rule.disable" -> {
                val position = parameters.string("pos") ?: target
                val enabled = action.id == "firewall.rule.enable"
                val content = sessionState[profile.id to featureId] ?: demoContent(featureId)
                val rule = content.items.firstOrNull { it.id == position }
                    ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Firewall rule was not found"))
                if (enabled && rule.status != "disabled") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "This firewall rule is already enabled"))
                if (!enabled && rule.status != "enabled") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "This firewall rule is already disabled"))
                updateDemoFeature(profile.id, featureId) { content -> content.copy(items = content.items.map { item ->
                    if (item.id == position) item.copy(status = if (enabled) "enabled" else "disabled", fields = item.fields + mapOf("Enabled" to if (enabled) "Yes" else "No", "Demo action" to "Updated locally")) else item
                }) }
            }
            "firewall.options" -> updateDemoFeature(profile.id, featureId) { content -> content.copy(fields = content.fields + parameters.strings() + ("Demo action" to "Updated locally")) }
            "backup.archive.notes", "backup.archive.protection", "backup.file.update", "backup.file.notes", "backup.file.protection" -> if (target != null) {
                val values = parameters.strings()
                val updated = updateDemoArchive(profile.id, target) { item ->
                    val fields = item.fields.toMutableMap()
                    values["notes"]?.let { fields["Notes"] = it }
                    values["protected"]?.let { value ->
                        val protected = value in setOf("true", "1", "yes", "on")
                        fields["Protected"] = if (protected) "Yes" else "No"
                    }
                    fields["Demo action"] = "Updated locally"
                    item.copy(
                        fields = fields,
                        status = values["protected"]?.let { value ->
                            if (value in setOf("true", "1", "yes", "on")) "protected" else "available"
                        } ?: item.status,
                    )
                }
                if (!updated) return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Sample backup archive was not found"))
            }
            "backup.archive.delete", "backup.file.delete" -> if (target != null) {
                val archives = sessionState[profile.id to "backups:archives"] ?: demoContent("backups:archives")
                val archive = archives.items.firstOrNull { sameDemoArchive(it, target) }
                    ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Sample backup archive was not found"))
                if (archive.fields["Protected"] == "Yes") return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Unprotect this backup archive before deleting it"))
                removeDemoArchive(profile.id, target)
            }
            "backup-job.enable", "backup-job.pause" -> if (target != null) {
                val status = if (action.id.endsWith("enable")) "enabled" else "paused"
                updateDemoFeature(profile.id, "backups:jobs") { content -> content.copy(items = content.items.map { item ->
                    if (item.id == target || item.id == "job:$target") item.copy(status = status, fields = item.fields + mapOf("Enabled" to if (status == "enabled") "Yes" else "No", "Demo action" to "Updated locally")) else item
                }) }
                updateDemoFeature(profile.id, "backups") { content -> content.copy(items = content.items.map { item ->
                    if (item.id == target || item.id == "job:$target") item.copy(status = status, fields = item.fields + mapOf("Enabled" to if (status == "enabled") "Yes" else "No", "Demo action" to "Updated locally")) else item
                }) }
            }
            "replication.run" -> if (target != null) updateDemoFeature(profile.id, "replication") { content -> content.copy(items = content.items.map { if (it.id == target) it.copy(status = "running", fields = it.fields + ("Demo action" to "Run simulated")) else it }) }
            "node.reboot", "node.shutdown" -> {
                val node = parameters.string("node") ?: target ?: "pve-01"
                val status = if (action.id == "node.reboot") "rebooting" else "offline"
                updateDemoFeature(profile.id, "nodes") { content -> content.copy(items = content.items.map { if (it.id == node) it.copy(status = status) else it }) }
            }
            "backup.create" -> {
                val backupVmid = parameters.string("vmid") ?: vmid
                val node = parameters.string("node") ?: sourceNode
                val storage = parameters.string("storage") ?: "backup-nfs"
                val backupGuestId = backupVmid
                val volume = "backup/vzdump-${kind}-$backupGuestId-demo-${currentEpochMillis()}.vma.zst"
                val archive = FeatureItem("archive:$node:$storage:$volume", volume.substringAfterLast('/'), "Backup archive · ${parameters.string("mode") ?: "snapshot"}", "available", mapOf("Node" to node, "Storage" to storage, "Volume" to volume, "Guest ID" to backupGuestId, "Notes" to parameters.string("notes"), "Protected" to "No", "Demo action" to "Created locally"))
                addDemoArchive(profile.id, archive)
            }
            "backup.archive.restore", "backup.file.restore" -> {
                val restoredId = parameters.string("vmid") ?: "103"
                val restoredKind = parameters.string("kind") ?: "qemu"
                val restoredNode = parameters.string("node") ?: sourceNode
                val archive = target.orEmpty()
                val item = FeatureItem("$restoredKind:$restoredNode:$restoredId", "Restored guest $restoredId", "$restoredKind · $restoredNode · $restoredId", "stopped", mapOf("Guest ID" to restoredId, "Kind" to restoredKind, "Node" to restoredNode, "Status" to "stopped", "Demo action" to "Restore simulated", "Source archive" to archive))
                updateDemoFeature(profile.id, "guests") { content -> content.copy(items = content.items.filterNot { it.id == item.id } + item) }
                val detailKey = profile.id to "guest:$restoredNode:$restoredKind:$restoredId"
                val detail = demoStatusDetail(demoGuestDetails("guest:$restoredNode:$restoredKind:$restoredId"), "stopped")
                sessionState[detailKey] = detail.copy(
                    title = "Restored guest $restoredId",
                    items = emptyList(),
                    fields = detail.fields + mapOf(
                        "Name" to "Restored guest $restoredId",
                        "Source archive" to archive,
                        "Demo action" to "Restore simulated locally",
                    ),
                    warning = "This sample guest was restored locally in demo mode.",
                )
            }
            else -> Unit
        }
        if (next != current) sessionState[key] = next
        return InfraResult.Success(ActionReceipt(
            operationId = "demo-${currentEpochMillis()}",
            message = "Simulated in demo. No server was changed.",
            completed = true,
            simulated = true,
        ))
    }

    private fun updateDemoFeature(profileId: String, featureId: String, update: (FeatureContent) -> FeatureContent) {
        val current = sessionState[profileId to featureId] ?: demoContent(featureId)
        sessionState[profileId to featureId] = update(current)
    }

    private fun performCloudflareOrganizationAction(
        profile: ConnectionProfile,
        action: PanelAction,
    ): InfraResult<ActionReceipt> {
        val accountId = action.parameters.string("accountId")?.takeIf(String::isNotBlank)
            ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Select a Cloudflare account"))
        val featureId = "organization:$accountId"
        val key = profile.id to featureId
        val current = sessionState[key] ?: demoContent(featureId)
        val validationMessage = validateCloudflareOrganizationSettings(action, current)
        if (validationMessage != null) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, validationMessage))
        }
        val fields = current.fields.toMutableMap()
        when (action.id) {
            "access.organization.mfa.update" -> {
                val methods = action.parameters.stringArray("allowedAuthenticators")
                if ("allowedAuthenticators" in action.parameters) {
                    if (methods.isEmpty()) fields.remove("MFA methods")
                    else fields["MFA methods"] = methods.joinToString(", ", transform = ::demoAuthenticatorLabel)
                }
                action.parameters.string("sessionDuration")?.takeIf(String::isNotBlank)?.let { fields["MFA session"] = it }
                action.parameters.string("amrMatchingSessionDuration")?.takeIf(String::isNotBlank)?.let { fields["IdP MFA skip window"] = it }
                (action.parameters.string("requiredAaguids")?.takeIf(String::isNotBlank)
                    ?: action.parameters.string("requiredAaguidOption")?.takeIf(String::isNotBlank))
                    ?.let { fields["Required FIDO2 AAGUID"] = it }
                fields["MFA requirements"] = "Configured"
            }
            "access.organization.mfa.reset" -> listOf(
                "MFA methods", "MFA session", "IdP MFA skip window", "Required FIDO2 AAGUID", "MFA requirements",
            ).forEach(fields::remove)
            "access.organization.piv.update" -> {
                action.parameters.string("pinPolicy")?.takeIf(String::isNotBlank)?.let { fields["PIV PIN policy"] = demoPivPinPolicyLabel(it) }
                action.parameters.string("requireFipsDevice")?.let {
                    fields["PIV FIPS device"] = if (it.equals("true", ignoreCase = true)) "Required" else "Not required"
                }
                val keyTypes = action.parameters.stringArray("sshKeyTypes")
                if ("sshKeyTypes" in action.parameters) {
                    if (keyTypes.isEmpty()) fields.remove("PIV SSH key types")
                    else fields["PIV SSH key types"] = keyTypes.joinToString(", ", transform = ::demoPivKeyTypeLabel)
                }
                val keySizes = action.parameters.stringArray("sshKeySizes")
                if ("sshKeySizes" in action.parameters) {
                    if (keySizes.isEmpty()) fields.remove("PIV SSH key sizes")
                    else fields["PIV SSH key sizes"] = keySizes.joinToString(", ")
                }
                action.parameters.string("touchPolicy")?.takeIf(String::isNotBlank)?.let { fields["PIV touch policy"] = demoPivTouchPolicyLabel(it) }
                fields["PIV requirements"] = "Configured"
            }
            "access.organization.piv.reset" -> listOf(
                "PIV PIN policy", "PIV FIPS device", "PIV SSH key types", "PIV SSH key sizes",
                "PIV touch policy", "PIV requirements",
            ).forEach(fields::remove)
        }
        fields["Demo action"] = "Updated locally"
        sessionState[key] = current.copy(fields = fields)
        return InfraResult.Success(ActionReceipt(
            operationId = "demo-${currentEpochMillis()}",
            message = "Organization security settings simulated in demo. No server was changed.",
            completed = true,
            simulated = true,
        ))
    }

    private fun validateCloudflareOrganizationSettings(action: PanelAction, current: FeatureContent): String? = try {
        val parameters = action.parameters
        when (action.id) {
            "access.organization.mfa.update" -> {
                parameters.string("sessionDuration")?.trim()?.takeIf(String::isNotEmpty)?.let {
                    CloudflareOrganizationSettingsValidation.validateDuration(it, "MFA session duration")
                }
                parameters.string("amrMatchingSessionDuration")?.trim()?.takeIf(String::isNotEmpty)?.let {
                    CloudflareOrganizationSettingsValidation.validateDuration(it, "IdP MFA matching duration")
                }
                (parameters.string("requiredAaguids")?.trim()?.takeIf(String::isNotEmpty)
                    ?: parameters.string("requiredAaguidOption")?.trim()?.takeIf(String::isNotEmpty))?.let {
                    CloudflareOrganizationSettingsValidation.validateAaguid(it)
                }
                if ("allowedAuthenticators" in parameters) {
                    val existing = current.fields["MFA methods"]?.split(',')?.map(String::trim)
                        ?.map(::demoAuthenticatorValue)?.toSet().orEmpty()
                    CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
                        parameters.stringArray("allowedAuthenticators"), existing,
                        CloudflareOrganizationSettingsValidation.authenticators, "MFA methods",
                    )
                }
            }
            "access.organization.piv.update" -> {
                val pin = parameters.string("pinPolicy")?.trim()?.takeIf(String::isNotEmpty)
                if (pin != null) {
                    CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
                        listOf(pin), setOfNotNull(current.fields["PIV PIN policy"]?.let(::demoPivPinPolicyValue)),
                        setOf("never", "once", "always"), "PIV PIN policy",
                    )
                }
                val touch = parameters.string("touchPolicy")?.trim()?.takeIf(String::isNotEmpty)
                if (touch != null) {
                    CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
                        listOf(touch), setOfNotNull(current.fields["PIV touch policy"]?.let(::demoPivTouchPolicyValue)),
                        setOf("never", "always", "cached"), "PIV touch policy",
                    )
                }
                val types = parameters.stringArray("sshKeyTypes")
                val existingTypes = current.fields["PIV SSH key types"]?.split(',')?.map(String::trim)
                    ?.map(::demoPivKeyTypeValue)?.toSet().orEmpty()
                CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
                    types, existingTypes, CloudflareOrganizationSettingsValidation.pivKeyTypes, "PIV SSH key types",
                )
                val sizes = parameters.stringArray("sshKeySizes")
                val existingSizes = current.fields["PIV SSH key sizes"]?.split(',')?.map(String::trim)?.toSet().orEmpty()
                val effectiveTypes = if ("sshKeyTypes" in parameters) types else existingTypes.toList()
                CloudflareOrganizationSettingsValidation.validatePivKeySizeCombination(sizes, effectiveTypes, existingSizes)
            }
        }
        null
    } catch (error: IllegalArgumentException) {
        error.message ?: "The organization security settings are invalid"
    }

    private fun demoAuthenticatorLabel(value: String): String = when (value) {
        "totp" -> "Authenticator app"
        "biometrics" -> "Biometrics"
        "security_key" -> "Security key"
        "piv_key" -> "PIV key (infrastructure)"
        "ssh_fido2_key" -> "SSH FIDO2 key (infrastructure)"
        else -> "Other: $value"
    }

    private fun demoAuthenticatorValue(label: String): String = when (label) {
        "Authenticator app" -> "totp"
        "Biometrics" -> "biometrics"
        "Security key" -> "security_key"
        "PIV key (infrastructure)" -> "piv_key"
        "SSH FIDO2 key (infrastructure)" -> "ssh_fido2_key"
        else -> label.removePrefix("Other: ")
    }

    private fun demoPivPinPolicyLabel(value: String): String = when (value) {
        "never" -> "Never"
        "once" -> "Once per session"
        "always" -> "Every use"
        else -> "Other: $value"
    }

    private fun demoPivPinPolicyValue(label: String): String = when (label) {
        "Never" -> "never"
        "Once per session" -> "once"
        "Every use" -> "always"
        else -> label.removePrefix("Other: ")
    }

    private fun demoPivTouchPolicyLabel(value: String): String = when (value) {
        "never" -> "Never"
        "always" -> "Every use"
        "cached" -> "Cached for 15 seconds"
        else -> "Other: $value"
    }

    private fun demoPivTouchPolicyValue(label: String): String = when (label) {
        "Never" -> "never"
        "Every use" -> "always"
        "Cached for 15 seconds" -> "cached"
        else -> label.removePrefix("Other: ")
    }

    private fun demoPivKeyTypeLabel(value: String): String = when (value) {
        "ecdsa" -> "ECDSA"
        "ed25519" -> "Ed25519"
        "rsa" -> "RSA"
        else -> "Other: $value"
    }

    private fun demoPivKeyTypeValue(label: String): String = when (label) {
        "ECDSA" -> "ecdsa"
        "Ed25519" -> "ed25519"
        "RSA" -> "rsa"
        else -> label.removePrefix("Other: ")
    }

    private fun updateDemoArchive(
        profileId: String,
        target: String,
        update: (FeatureItem) -> FeatureItem,
    ): Boolean {
        val archiveId = target.removePrefix("archive:")
        var changed: FeatureItem? = null
        updateDemoFeature(profileId, "backups:archives") { content ->
            content.copy(items = content.items.map { item ->
                if (sameDemoArchive(item, target)) update(item).also { changed = it } else item
            })
        }
        val archive = changed ?: return false
        updateDemoFeature(profileId, "backups") { content ->
            content.copy(items = content.items.map { item ->
                if (sameDemoArchive(item, target)) archive else item
            })
        }
        val route = "backup:$archiveId"
        val detail = sessionState[profileId to route] ?: demoContent(route)
        sessionState[profileId to route] = detail.copy(
            title = "Backup archive",
            items = detail.items.map { item -> if (sameDemoArchive(item, target)) archive else item },
            fields = detail.fields + mapOf(
                "Node" to archive.fields["Node"],
                "Storage" to archive.fields["Storage"],
                "Archive ID" to archive.fields["Volume"],
            ),
        )
        return true
    }

    private fun addDemoArchive(profileId: String, archive: FeatureItem) {
        updateDemoFeature(profileId, "backups:archives") { content ->
            content.copy(items = content.items.filterNot { it.id == archive.id } + archive)
        }
        updateDemoFeature(profileId, "backups") { content ->
            content.copy(items = content.items.filterNot { it.id == archive.id } + archive)
        }
        val archiveId = archive.id.removePrefix("archive:")
        sessionState[profileId to "backup:$archiveId"] = FeatureContent(
            "Backup archive",
            items = listOf(archive),
            fields = mapOf(
                "Node" to archive.fields["Node"],
                "Storage" to archive.fields["Storage"],
                "Archive ID" to archive.fields["Volume"],
                "Saved configuration" to "Sample configuration is available for this archive.",
                "Sample data" to "Yes",
            ),
        )
    }

    private fun removeDemoArchive(profileId: String, target: String) {
        val archiveId = target.removePrefix("archive:")
        updateDemoFeature(profileId, "backups:archives") { content ->
            content.copy(items = content.items.filterNot { sameDemoArchive(it, target) })
        }
        updateDemoFeature(profileId, "backups") { content ->
            content.copy(items = content.items.filterNot { sameDemoArchive(it, target) })
        }
        sessionState[profileId to "backup:$archiveId"] = FeatureContent(
            "Backup archive",
            warning = "This sample archive was deleted in demo mode.",
        )
    }

    private fun sameDemoArchive(item: FeatureItem, target: String): Boolean {
        val id = target.removePrefix("archive:")
        return item.id == target || item.id == id || item.id.removePrefix("archive:") == id
    }

    private fun updateDemoGuestDetail(profileId: String, node: String, kind: String, vmid: String, update: (FeatureContent) -> FeatureContent) {
        val featureId = "guest:$node:$kind:$vmid"
        val current = sessionState[profileId to featureId] ?: demoContent(featureId)
        sessionState[profileId to featureId] = update(current)
    }

    private fun demoStatusDetail(content: FeatureContent, status: String): FeatureContent = content.copy(
        fields = content.fields + mapOf(
            "Status" to status,
            "CPU usage" to if (status == "running") content.fields["CPU usage"] ?: "21.3%" else null,
            "Memory usage" to if (status == "running") content.fields["Memory usage"] ?: "3.4 GiB" else null,
            "Disk usage" to if (status == "running") content.fields["Disk usage"] ?: "18 GiB" else null,
            "Network received total" to if (status == "running") content.fields["Network received total"] ?: "1.4 TiB" else null,
            "Network sent total" to if (status == "running") content.fields["Network sent total"] ?: "862 GiB" else null,
            "Uptime seconds" to if (status == "running") content.fields["Uptime seconds"] ?: "298415" else null,
            "Demo action" to "Status simulated locally",
        ),
    )

    private fun demoGuestContext(action: PanelAction): Map<String, String> {
        val targetParts = action.targetId.orEmpty().split(':')
        val fromTarget = when {
            targetParts.size == 3 && targetParts[0] in setOf("qemu", "lxc") -> mapOf(
                "kind" to targetParts[0], "node" to targetParts[1], "vmid" to targetParts[2],
            )
            targetParts.size == 4 && targetParts[0] in setOf("guest", "snapshots", "firewall") -> mapOf(
                "node" to targetParts[1], "kind" to targetParts[2], "vmid" to targetParts[3],
            )
            else -> emptyMap()
        }
        val selectedGuestParts = action.parameters.string("guest").orEmpty().split(':')
        val fromSelectedGuest = if (selectedGuestParts.size == 3 && selectedGuestParts[0] in setOf("qemu", "lxc")) {
            mapOf("kind" to selectedGuestParts[0], "node" to selectedGuestParts[1], "vmid" to selectedGuestParts[2])
        } else emptyMap()
        val explicitContext = action.parameters.entries.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
        }.filter { it.first in setOf("node", "kind", "vmid") }.toMap()
        return fromTarget + fromSelectedGuest + explicitContext
    }

    private fun updateDemoGuest(content: FeatureContent, target: String?, status: String): FeatureContent = content.copy(items = content.items.map { item ->
        if (item.id == target) item.copy(status = status, fields = item.fields + ("Status" to status)) else item
    })

    private fun parseStrictBoolean(value: String): Boolean? = when (value) {
        "true" -> true
        "false" -> false
        else -> null
    }

    private fun demoAccessSeatSummary(accessSeat: Boolean?, gatewaySeat: Boolean?): String = when {
        accessSeat == null || gatewaySeat == null -> "Unavailable"
        accessSeat && gatewaySeat -> "Access + Gateway"
        accessSeat -> "Access only"
        gatewaySeat -> "Gateway only"
        else -> "No seats"
    }

    private fun demoContent(featureId: String): FeatureContent = when (product) {
        ProductId.PROXMOX -> proxmoxDemo(featureId)
        ProductId.KUBERNETES -> kubernetesDemo(featureId)
        ProductId.CLOUDFLARE -> cloudflareDemo(featureId)
        ProductId.PANELICA, ProductId.PLESK, ProductId.CPANEL -> hostingDemo(featureId)
    }

    private fun proxmoxDemo(feature: String): FeatureContent = when {
        feature == "overview" -> FeatureContent("Cluster overview", fields = mapOf(
            "Proxmox version" to "9.1.1", "Nodes" to "3", "Guests and templates" to "5", "Running guests" to "3",
            "Storage alerts" to "1 target above 85%", "Sample data" to "Yes",
        ))
        feature == "nodes" -> FeatureContent("Nodes", listOf(
            FeatureItem("pve-01", "pve-01", "12 CPU cores · 25 GiB memory", "online", mapOf(
                "CPU usage" to "21.3%", "CPU cores" to "12", "Memory used" to "18 GiB", "Memory total" to "25 GiB",
                "Root disk used" to "49 GiB", "Root disk total" to "96 GiB", "Uptime seconds" to "1555200", "Feature route" to "node:pve-01",
            )),
            FeatureItem("pve-02", "pve-02", "8 CPU cores · 16 GiB memory", "offline", mapOf(
                "CPU usage" to null, "CPU cores" to "8", "Memory used" to null, "Memory total" to "16 GiB",
                "Root disk used" to null, "Root disk total" to null, "Uptime seconds" to null, "Feature route" to "node:pve-02",
            )),
            FeatureItem("pve-03", "pve-03", "8 CPU cores · 16 GiB memory", "online", mapOf(
                "CPU usage" to "8.2%", "CPU cores" to "8", "Memory used" to "14 GiB", "Memory total" to "16 GiB",
                "Root disk used" to "49 GiB", "Root disk total" to "96 GiB", "Uptime seconds" to "3628800", "Feature route" to "node:pve-03",
            )),
        ))
        feature.startsWith("node:") -> demoNodeDetails(feature.removePrefix("node:"))
        feature == "guests" -> FeatureContent("Virtual machines and containers", listOf(
            demoGuest("qemu", "pve-01", "100", "web-01", "running", "21.3%", "3.4 GiB", "40 GiB", "18 GiB"),
            demoGuest("qemu", "pve-01", "101", "db-01", "running", "38.4%", "11 GiB", "160 GiB", "111.8 GiB"),
            demoGuest("qemu", "pve-03", "102", "build-worker", "stopped", null, null, "80 GiB", null),
            demoGuest("lxc", "pve-01", "200", "dns-01", "running", "4.1%", "384 MiB", "8 GiB", "3.2 GiB"),
            demoGuest("qemu", "pve-03", "900", "debian-template", "template", null, null, "32 GiB", null),
        ), fields = mapOf(
            "Guest count" to "4", "Template count" to "1", "Next guest ID" to "103",
            "Guest node statuses" to "pve-01=online,pve-02=offline,pve-03=online",
            "Create options JSON" to buildJsonObject {
                put("nextId", "103")
                put("nodes", kotlinx.serialization.json.JsonArray(listOf(
                    buildJsonObject {
                        put("name", "pve-01")
                        put("vmStorage", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject { put("id", "local-lvm"); put("free", 161061273600L); put("total", 214748364800L) })))
                        put("lxcStorage", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject { put("id", "local-lvm"); put("free", 161061273600L); put("total", 214748364800L) })))
                        put("isos", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("local:iso/debian-12.iso"))))
                        put("templates", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("local:vztmpl/debian-12-standard_12.7-1_amd64.tar.zst"))))
                        put("bridges", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("vmbr0"), kotlinx.serialization.json.JsonPrimitive("vmbr1"))))
                        put("cpuTypes", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("x86-64-v2-AES"), kotlinx.serialization.json.JsonPrimitive("host"))))
                    },
                    buildJsonObject {
                        put("name", "pve-03")
                        put("vmStorage", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject { put("id", "local-lvm"); put("free", 85899345920L); put("total", 128849018880L) })))
                        put("lxcStorage", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject { put("id", "local-lvm"); put("free", 85899345920L); put("total", 128849018880L) })))
                        put("isos", kotlinx.serialization.json.JsonArray(emptyList()))
                        put("templates", kotlinx.serialization.json.JsonArray(emptyList()))
                        put("bridges", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("vmbr0"))))
                        put("cpuTypes", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("host"))))
                    },
                )))
            }.toString(),
        ))
        feature.startsWith("guest:") -> demoGuestDetails(feature)
        feature.startsWith("disk:") -> demoDiskContent(feature)
        feature == "storage" -> FeatureContent("Storage browser", listOf(
            FeatureItem("pve-01:local", "local", "pve-01 · 32 GiB / 96 GiB", "online", mapOf("Type" to "Directory", "Content" to "iso, vztmpl, backup", "Available" to "64 GiB", "Used bytes" to "34359738368", "Total bytes" to "103079215104", "Available bytes" to "68719476736", "Feature route" to "storage:pve-01:local")),
            FeatureItem("pve-01:local-lvm", "local-lvm", "pve-01 · 132 GiB / 200 GiB", "warning", mapOf("Type" to "LVM-thin", "Content" to "images, rootdir", "Available" to "68 GiB", "Used bytes" to "141733920768", "Total bytes" to "214748364800", "Available bytes" to "73014444032", "Feature route" to "storage:pve-01:local-lvm")),
            FeatureItem("pve-01:backup-nfs", "backup-nfs", "pve-01 · 7.8 TiB / 10 TiB", "online", mapOf("Type" to "NFS", "Content" to "backup", "Available" to "2.2 TiB", "Used bytes" to "8589934592000", "Total bytes" to "10995116277760", "Available bytes" to "2415919104000", "Feature route" to "storage:pve-01:backup-nfs")),
        ))
        feature.startsWith("storage:") -> demoStorageContent(feature)
        feature == "disks" -> FeatureContent("Physical disks", listOf(
            FeatureItem("pve-01:/dev/nvme0n1", "/dev/nvme0n1", "pve-01 · 1.8 TiB · Samsung PM983", "PASSED", mapOf("Node" to "pve-01", "Capacity" to "1.8 TiB", "Capacity bytes" to "1979120929996", "Model" to "Samsung PM983", "Serial" to "S4Y...103", "Type" to "NVMe", "Health" to "PASSED", "Wear" to "96%", "Temperature" to "38 °C", "Feature route" to "disk:pve-01:/dev/nvme0n1")),
            FeatureItem("pve-01:/dev/sda", "/dev/sda", "pve-01 · 12 TiB · Seagate Exos", "PASSED", mapOf("Node" to "pve-01", "Capacity" to "12 TiB", "Capacity bytes" to "13194139533312", "Model" to "Seagate Exos", "Serial" to "ZL...781", "Type" to "SATA", "Health" to "PASSED", "Wear" to "100%", "Temperature" to "34 °C", "Feature route" to "disk:pve-01:/dev/sda")),
            FeatureItem("pve-03:/dev/sdb", "/dev/sdb", "pve-03 · 8 TiB · WDC Ultrastar", "warning", mapOf("Node" to "pve-03", "Capacity" to "8 TiB", "Capacity bytes" to "8796093022208", "Model" to "WDC Ultrastar", "Serial" to "WX...992", "Type" to "SATA", "Health" to "Warning", "Wear" to "Unavailable", "Temperature" to "49 °C", "Feature route" to "disk:pve-03:/dev/sdb")),
        ))
        feature == "updates" -> FeatureContent("Package updates", listOf(
            FeatureItem("pve-01:proxmox-ve", "proxmox-ve", "8.3.2 → 8.3.5", "pve-enterprise", mapOf("Current version" to "8.3.2", "Available version" to "8.3.5", "Origin" to "pve-enterprise")),
            FeatureItem("pve-01:corosync", "corosync", "3.1.7-pve1 → 3.1.8-pve1", "pve-no-subscription", mapOf("Current version" to "3.1.7-pve1", "Available version" to "3.1.8-pve1", "Origin" to "pve-no-subscription")),
        ))
        feature == "services" -> FeatureContent("Node services", warning = "Node service controls are outside the current Proxmox scope.")
        feature == "tasks" -> demoTasks()
        feature.startsWith("task:") -> demoTaskLog(feature)
        feature == "snapshots" -> FeatureContent("Snapshots", warning = "Choose a VM or container to preview its snapshot tree.")
        feature.startsWith("snapshots:") -> demoSnapshots(feature)
        feature == "firewall" -> FeatureContent("Guest firewall", warning = "Choose a VM or container to preview its guest firewall.")
        feature.startsWith("firewall:") -> demoFirewall(feature)
        feature == "backups" -> FeatureContent("Backup archives and jobs", demoBackupJobs().items + demoBackupArchives().items)
        feature == "backups:jobs" -> demoBackupJobs()
        feature == "backups:archives" -> demoBackupArchives()
        feature == "backups:coverage" -> demoBackupCoverage()
        feature.startsWith("backup:") -> demoBackupArchive(feature)
        feature == "replication" -> FeatureContent("Replication", listOf(
            FeatureItem("101-0", "Job 101-0", "*/15 · pve-01 → pve-03", "enabled", mapOf("Enabled" to "Yes", "Source" to "pve-01", "Target" to "pve-03", "Last result" to "Succeeded", "Last error" to null, "Failure count" to "0", "Last attempt" to "1733474700", "Last success" to "1733474700", "Next run" to "1733475600", "Duration seconds" to "24")),
            FeatureItem("200-0", "Job 200-0", "hourly · pve-03 → pve-01", "failed", mapOf("Enabled" to "Yes", "Source" to "pve-03", "Target" to "pve-01", "Last result" to "Failed", "Last error" to "remote node unavailable", "Failure count" to "3", "Last attempt" to "1733474100", "Last success" to "1733466900", "Next run" to "1733477700", "Duration seconds" to null)),
            FeatureItem("300-0", "Job 300-0", "daily · pve-01 → pve-03", "running", mapOf("Enabled" to "Yes", "Source" to "pve-01", "Target" to "pve-03", "Last result" to "Running", "Last error" to null, "Next run" to null)),
        ))
        feature == "terminal" -> demoTerminalList()
        feature.startsWith("terminal:") -> FeatureContent("Host and container terminal", fields = mapOf("Target" to feature.removePrefix("terminal:"), "Sample data" to "Yes"), warning = "A live Proxmox connection is required for a remote terminal. No connection or WebSocket was attempted in demo mode.")
        feature == "console" -> demoConsoleList()
        feature.startsWith("console:") -> FeatureContent("Virtual machine console", fields = mapOf("Target" to feature.removePrefix("console:"), "Sample data" to "Yes"), warning = "A live Proxmox connection is required for a remote VM console. No ticket or WebSocket was requested in demo mode.")
        else -> FeatureContent("Cluster overview", fields = mapOf("Version" to "9.1.1", "Sample data" to "Yes"))
    }

    private fun demoGuest(kind: String, node: String, vmid: String, name: String, status: String, cpu: String?, memory: String?, disk: String, diskUsage: String?): FeatureItem = FeatureItem(
        "$kind:$node:$vmid",
        name,
        "${if (kind == "qemu") "QEMU" else "LXC"} · $node · $vmid · ${memory ?: "usage unavailable"}",
        status,
        mapOf(
            "Guest ID" to vmid, "Kind" to if (kind == "qemu") "QEMU virtual machine" else "LXC container", "Node" to node,
            "Status" to status, "Pool" to if (kind == "qemu" && vmid == "101") "production" else null,
            "CPU usage" to cpu, "CPU capacity" to if (kind == "lxc") "2" else "4",
            "Memory usage" to memory, "Memory capacity" to if (kind == "lxc") "1 GiB" else "16 GiB",
            "Disk usage" to diskUsage, "Disk capacity" to disk,
            "Uptime seconds" to if (status == "running") "298415" else null,
            "Feature route" to "guest:$node:$kind:$vmid",
        ),
    )

    private fun demoNodeDetails(node: String): FeatureContent {
        val isOffline = node == "pve-02"
        return FeatureContent(
            "Node $node",
            items = if (isOffline) emptyList() else demoNodeHistory(node),
            fields = mapOf(
                "Node" to node, "Status" to if (isOffline) "offline" else "online",
                "Uptime seconds" to if (isOffline) null else if (node == "pve-03") "3628800" else "1555200",
                "Proxmox version" to "8.3.2", "Kernel version" to "6.8.12-4-pve",
                "CPU model" to if (node == "pve-03") "AMD EPYC 7232P 8-Core Processor" else "AMD EPYC 7272 12-Core Processor",
                "CPU cores" to if (node == "pve-03") "8" else "12", "CPU threads" to if (node == "pve-03") "16" else "24",
                "CPU frequency MHz" to "3900", "CPU load" to if (isOffline) null else "1.12 · 0.94 · 0.81",
                "CPU utilization" to if (isOffline) null else "21.3%",
                "Memory used" to if (isOffline) null else if (node == "pve-03") "14 GiB" else "18 GiB",
                "Memory total" to if (node == "pve-03") "16 GiB" else "25 GiB", "Root disk used" to if (isOffline) null else "49 GiB",
                "Root disk total" to "96 GiB", "Root disk available" to if (isOffline) null else "47 GiB",
                "History unavailable ranges" to if (isOffline) "hour,day,week,month" else "",
                "Sample data" to "Yes",
            ),
            warning = if (isOffline) "Historical node metrics are unavailable for this offline sample node." else null,
        )
    }

    private fun demoGuestDetails(feature: String): FeatureContent {
        val parts = feature.removePrefix("guest:").split(':')
        if (parts.size != 3) return FeatureContent("Guest details", warning = "Sample guest target is unavailable.")
        val (node, kind, vmid) = parts
        val template = vmid == "900"
        val stopped = vmid == "102" || template
        val name = when (vmid) { "100" -> "web-01"; "101" -> "db-01"; "102" -> "build-worker"; "200" -> "dns-01"; else -> "debian-template" }
        return FeatureContent(
            "$name details",
            items = if (template) emptyList() else demoGuestHistory(vmid),
            fields = mapOf(
                "Name" to name, "Guest ID" to vmid, "Kind" to if (kind == "qemu") "QEMU virtual machine" else "LXC container",
                "Node" to node, "Status" to if (template) "template" else if (stopped) "stopped" else "running",
                "Assigned CPU" to if (kind == "lxc") "2 cores" else "1 socket · 4 cores", "sockets" to if (kind == "qemu") "1" else null,
                "cores" to if (kind == "lxc") "2" else "4", "memory" to if (kind == "lxc") "1024 MiB" else "16384 MiB",
                "swap" to if (kind == "lxc") "512 MiB" else null, "ostype" to if (kind == "lxc") "debian" else "l26",
                "bios" to if (kind == "qemu") "OVMF (UEFI)" else null, "machine" to if (kind == "qemu") "q35" else null,
                "scsihw" to if (kind == "qemu") "VirtIO SCSI single" else null, "vga" to if (kind == "qemu") "Default" else null,
                "boot" to if (kind == "qemu") "order=scsi0;ide2;net0" else null, "agent" to if (kind == "qemu") "Enabled" else "Unavailable",
                "onboot" to "Yes", "CPU usage" to if (stopped) null else when (vmid) { "101" -> "38.4%"; "200" -> "4.1%"; else -> "21.3%" },
                "Memory usage" to if (stopped) null else when (vmid) { "101" -> "11 GiB"; "200" -> "384 MiB"; else -> "3.4 GiB" },
                "Memory capacity" to if (kind == "lxc") "1 GiB" else "16 GiB", "Disk usage" to if (stopped) null else when (vmid) { "101" -> "111.8 GiB"; "200" -> "3.2 GiB"; else -> "18 GiB" },
                "Disk capacity" to if (kind == "lxc") "8 GiB" else if (vmid == "101") "160 GiB" else "40 GiB", "Uptime seconds" to if (stopped) null else "298415",
                "Network received total" to if (stopped) null else "1.4 TiB",
                "Network sent total" to if (stopped) null else "862 GiB",
                "Disk read total" to if (stopped) null else "614 GiB",
                "Disk write total" to if (stopped) null else "403 GiB",
                "Guest agent" to if (kind == "qemu") "Enabled" else "Unavailable", "Start at boot" to "Yes",
                "Attached disks" to if (kind == "qemu") "scsi0: local-lvm:vm-100-disk-0, size=40G\nide2: local:iso/debian-12.iso, media=cdrom" else "rootfs: local-lvm:vm-200-disk-0, size=8G",
                "Unused disks" to if (vmid == "102") "unused0: local-lvm:vm-102-disk-1, size=20G" else "None",
                "Network devices" to "net0: virtio,bridge=vmbr0,firewall=1,ip=dhcp",
                "Sample data" to "Yes",
            ),
            warning = null,
        )
    }

    private fun demoNodeHistory(node: String): List<FeatureItem> {
        val cpuProfiles = mapOf(
            "hour" to listOf(.16f, .20f, .27f, .18f, .23f),
            "day" to listOf(.12f, .18f, .24f, .19f, .21f),
            "week" to listOf(.11f, .17f, .25f, .20f, .22f),
            "month" to listOf(.15f, .13f, .19f, .24f, .21f),
        )
        val starts = mapOf("hour" to 1733474700L, "day" to 1733436000L, "week" to 1733090400L, "month" to 1730882400L)
        val steps = mapOf("hour" to 720L, "day" to 21_600L, "week" to 86_400L, "month" to 518_400L)
        val nodeOffset = if (node == "pve-03") -.04f else 0f
        val memoryBase = if (node == "pve-03") 14L * 1024 * 1024 * 1024 else 18L * 1024 * 1024 * 1024
        val networkBase = if (node == "pve-03") 630_000L else 1_250_000L
        return cpuProfiles.flatMap { (range, cpuValues) ->
            cpuValues.mapIndexed { index, baseCpu ->
                val time = starts.getValue(range) + steps.getValue(range) * index
                val cpu = (baseCpu + nodeOffset).coerceIn(.01f, .95f)
                val memory = (memoryBase * (.96 + index * .018)).toLong()
                FeatureItem(
                    "$range:$time",
                    "$range sample ${index + 1}",
                    "CPU ${(cpu * 100).toInt()}% · memory ${memory / (1024 * 1024 * 1024)} GiB",
                    fields = mapOf(
                        "Range" to range,
                        "Time" to time.toString(),
                        "CPU fraction" to cpu.toString(),
                        "Memory bytes" to memory.toString(),
                        "Network in bytes/sec" to (networkBase * (.68 + index * .12)).toLong().toString(),
                        "Network out bytes/sec" to (networkBase * .42 * (.7 + index * .1)).toLong().toString(),
                    ),
                )
            }
        }
    }

    private fun demoGuestHistory(vmid: String): List<FeatureItem> {
        val cpuProfiles = mapOf(
            "hour" to listOf(.14f, .18f, .27f, .17f, .21f),
            "day" to listOf(.12f, .18f, .25f, .16f, .21f),
            "week" to listOf(.10f, .17f, .26f, .19f, .21f),
            "month" to listOf(.15f, .13f, .19f, .24f, .21f),
        )
        val starts = mapOf("hour" to 1733474700L, "day" to 1733436000L, "week" to 1733090400L, "month" to 1730882400L)
        val steps = mapOf("hour" to 720L, "day" to 21_600L, "week" to 86_400L, "month" to 518_400L)
        val cpuOffset = when (vmid) { "101" -> .14f; "200" -> -.17f; else -> 0f }
        val memoryBytes = when (vmid) { "101" -> 11L * 1024 * 1024 * 1024; "200" -> 384L * 1024 * 1024; else -> 3_650_722_201L }
        val networkIn = if (vmid == "200") 60_000L else 819_200L
        val networkOut = if (vmid == "200") 30_000L else 409_600L
        return cpuProfiles.flatMap { (range, cpuValues) ->
            cpuValues.mapIndexed { index, baseCpu ->
                val time = starts.getValue(range) + steps.getValue(range) * index
                val cpu = (baseCpu + cpuOffset).coerceIn(.01f, .95f)
                val memoryFactor = .92 + index * .035
                FeatureItem(
                    "$range:$time",
                    "$range sample ${index + 1}",
                    "CPU ${(cpu * 100).toInt()}%",
                    fields = mapOf(
                        "Range" to range,
                        "Time" to time.toString(),
                        "CPU fraction" to cpu.toString(),
                        "Memory bytes" to (memoryBytes * memoryFactor).toLong().toString(),
                        "Network in bytes/sec" to (networkIn * (.65 + index * .12)).toLong().toString(),
                        "Network out bytes/sec" to (networkOut * (.72 + index * .09)).toLong().toString(),
                        "Disk read bytes/sec" to (180_000L * (.6 + index * .12)).toLong().toString(),
                        "Disk write bytes/sec" to (99_000L * (.6 + index * .12)).toLong().toString(),
                    ),
                )
            }
        }
    }

    private fun demoStorageContent(feature: String): FeatureContent {
        val parts = feature.removePrefix("storage:").split(':', limit = 2)
        if (parts.size != 2) return FeatureContent("Storage contents", warning = "Sample storage target is unavailable.")
        val (node, storage) = parts
        val rows = when (storage) {
            "local" -> listOf(
                FeatureItem("$node:$storage:local:iso/debian-12.iso", "debian-12.iso", "ISO image · 4.1 GiB", "iso", mapOf("Volume" to "local:iso/debian-12.iso", "Content type" to "iso", "Format" to "iso", "Size" to "4.1 GiB")),
                FeatureItem("$node:$storage:local:vztmpl/debian-12-standard.tar.zst", "debian-12-standard.tar.zst", "Container template · 125 MiB", "vztmpl", mapOf("Volume" to "local:vztmpl/debian-12-standard.tar.zst", "Content type" to "vztmpl", "Format" to "tar.zst", "Size" to "125 MiB")),
            )
            "backup-nfs" -> demoBackupArchives().items.map { item -> item.copy(id = item.id.removePrefix("archive:").replaceFirst("backup-nfs:", "$storage:")) }
            else -> listOf(
                FeatureItem("$node:$storage:images:vm-100-disk-0", "vm-100-disk-0", "Disk image · 40 GiB", "images", mapOf("Volume" to "$storage:vm-100-disk-0", "Content type" to "images", "Format" to "raw", "Size" to "40 GiB", "Guest ID" to "100")),
                FeatureItem("$node:$storage:images:vm-101-disk-0", "vm-101-disk-0", "Disk image · 160 GiB", "images", mapOf("Volume" to "$storage:vm-101-disk-0", "Content type" to "images", "Format" to "raw", "Size" to "160 GiB", "Guest ID" to "101")),
            )
        }
        val pool = when (storage) {
            "local" -> Triple(34_359_738_368L, 103_079_215_104L, 68_719_476_736L)
            "backup-nfs" -> Triple(8_589_934_592_000L, 10_995_116_277_760L, 2_415_919_104_000L)
            else -> Triple(141_733_920_768L, 214_748_364_800L, 73_014_444_032L)
        }
        return FeatureContent("$storage on $node", rows, mapOf(
            "Item count" to rows.size.toString(),
            "Total listed size" to if (storage == "local") "4.2 GiB" else "200 GiB",
            "Pool used bytes" to pool.first.toString(), "Pool total bytes" to pool.second.toString(), "Pool available bytes" to pool.third.toString(),
            "Pool type" to when (storage) { "local" -> "Directory"; "backup-nfs" -> "NFS"; else -> "LVM-thin" },
            "Pool status" to "online", "Sample data" to "Yes",
        ))
    }

    private fun demoDiskContent(feature: String): FeatureContent {
        val target = feature.removePrefix("disk:")
        val separator = target.indexOf(':')
        if (separator <= 0 || separator == target.lastIndex) return FeatureContent("Physical disk", warning = "Sample disk target is unavailable.")
        val node = target.substring(0, separator)
        val device = target.substring(separator + 1)
        val disk = proxmoxDemo("disks").items.firstOrNull {
            it.fields["Node"] == node && (it.fields["Feature route"] == feature || it.title == device)
        } ?: return FeatureContent("$device on $node", warning = "This disk is no longer listed in the sample data.")
        return FeatureContent(
            "$device on $node",
            fields = disk.fields.filterKeys { it !in setOf("Feature route", "Capacity bytes") } + mapOf("Sample data" to "Yes"),
        )
    }

    private fun demoTasks(): FeatureContent {
        val tasks = listOf(
            FeatureItem("pve-01:UPID:pve-01:000A1B2C:00112233:674F0001:vzdump::root@pam:", "Backup", "pve-01 · VM 100", "running", mapOf("Node" to "pve-01", "Target" to "100", "Feature route" to "task:pve-01:UPID:pve-01:000A1B2C:00112233:674F0001:vzdump::root@pam:", "Started" to "1733474700", "Ended" to null, "Duration seconds" to null, "Result" to null)),
            FeatureItem("pve-01:UPID:pve-01:000A1B20:00112221:674EFF00:qmclone:101:root@pam:", "Clone", "pve-01 · VM 101", "OK", mapOf("Node" to "pve-01", "Target" to "101", "Feature route" to "task:pve-01:UPID:pve-01:000A1B20:00112221:674EFF00:qmclone:101:root@pam:", "Started" to "1733470000", "Ended" to "1733470042", "Duration seconds" to "42", "Result" to "OK")),
            FeatureItem("pve-02:UPID:pve-02:000A1B10:00112211:674EFE00:vzdump:200:root@pam:", "Backup", "pve-02 · CT 200", "failed", mapOf("Node" to "pve-02", "Target" to "200", "Feature route" to "task:pve-02:UPID:pve-02:000A1B10:00112211:674EFE00:vzdump:200:root@pam:", "Started" to "1733469000", "Ended" to "1733469045", "Duration seconds" to "45", "Result" to "unable to connect to storage")),
        )
        return FeatureContent("Recent tasks", tasks, fields = mapOf("Sample data" to "Yes"))
    }

    private fun demoTaskLog(feature: String): FeatureContent {
        val parts = feature.removePrefix("task:").split(':', limit = 2)
        val node = parts.firstOrNull() ?: "pve-01"
        val upid = parts.getOrNull(1) ?: "Unavailable UPID"
        val failed = upid.contains("vzdump:200")
        val task = demoTasks().items.firstOrNull { it.fields["UPID"] == upid }
        return FeatureContent("Task log", listOf(
            FeatureItem("0", "Line 1", "starting task $upid"),
            FeatureItem("1", "Line 2", if (failed) "unable to connect to backup storage" else "reading guest configuration"),
            FeatureItem("2", "Line 3", if (failed) "TASK ERROR: storage unavailable" else "TASK OK"),
        ), fields = mapOf(
            "Node" to node, "UPID" to upid, "State" to (task?.status ?: if (failed) "failed" else "running"),
            "Target" to task?.fields?.get("Target"), "Feature route" to "task:$node:$upid",
            "Started" to task?.fields?.get("Started"), "Ended" to task?.fields?.get("Ended"),
            "Duration seconds" to task?.fields?.get("Duration seconds"), "Result" to task?.fields?.get("Result"), "Sample data" to "Yes",
        ))
    }

    private fun demoSnapshots(feature: String): FeatureContent {
        val target = feature.removePrefix("snapshots:")
        val snapshots = listOf(
            FeatureItem("current", "Current state", "Current guest state · date unavailable", "current", mapOf("Snapshot" to "current", "Parent" to "base", "Memory state" to "Not included", "Description" to "Current state")),
            FeatureItem("before-upgrade", "before-upgrade", "Package upgrade · 1733460000", fields = mapOf("Snapshot" to "before-upgrade", "Parent" to "base", "Created" to "1733460000", "Memory state" to "Included", "Description" to "Before package upgrade")),
            FeatureItem("base", "base", "Initial configuration · 1733300000", fields = mapOf("Snapshot" to "base", "Parent" to null, "Created" to "1733300000", "Memory state" to "Not included", "Description" to "Initial configuration")),
        )
        return FeatureContent("Snapshots", snapshots, fields = mapOf("Target" to target, "Tree" to "base → before-upgrade; current is the live guest state", "Sample data" to "Yes"))
    }

    private fun demoFirewall(feature: String): FeatureContent {
        val target = feature.removePrefix("firewall:")
        return FeatureContent("Guest firewall", listOf(
            FeatureItem("0", "IN · ACCEPT", "SSH · TCP/22 · 192.0.2.0/24", "enabled", mapOf("Direction" to "IN", "Action" to "ACCEPT", "Protocol" to "tcp", "Port" to "22", "Source" to "192.0.2.0/24", "Macro" to "SSH", "Comment" to "Admin SSH", "Enabled" to "Yes")),
            FeatureItem("1", "IN · DROP", "TCP/8080", "disabled", mapOf("Direction" to "IN", "Action" to "DROP", "Protocol" to "tcp", "Port" to "8080", "Source" to null, "Comment" to "Maintenance rule", "Enabled" to "No")),
        ), fields = mapOf("Target" to target, "Enabled" to "Yes", "Inbound" to "DROP", "Outbound" to "ACCEPT", "Log level inbound" to "nolog", "Log level outbound" to "nolog", "DHCP" to "Yes", "NDP" to "Yes", "MAC filter" to "Yes", "Sample data" to "Yes"), warning = "Restrictive firewall rules can block guest access.")
    }

    private fun demoBackupJobs() = FeatureContent("Scheduled backup jobs", listOf(
        FeatureItem("job:backup-prod", "Production guests", "daily · 01:30", "enabled", mapOf("Scope" to "Guest IDs 100, 101", "Guest IDs" to "100, 101", "Excluded guest IDs" to null, "Pool" to null, "Schedule" to "daily 01:30", "Enabled" to "Yes", "Storage" to "backup-nfs", "Mode" to "snapshot", "Node" to "pve-01", "Comment" to "Production backup", "Next run" to "1733535000")),
        FeatureItem("job:backup-all", "All guests", "weekly · Saturday 02:00", "paused", mapOf("Scope" to "All guests", "Guest IDs" to null, "Excluded guest IDs" to "900", "Pool" to null, "Schedule" to "weekly Saturday 02:00", "Enabled" to "No", "Storage" to "backup-nfs", "Mode" to "snapshot", "Node" to null, "Comment" to "Weekly full backup", "Next run" to null)),
    ), fields = mapOf("Sample data" to "Yes"))

    private fun demoBackupArchives() = FeatureContent("Backup archives", listOf(
        FeatureItem("archive:pve-01:backup-nfs:backup/vzdump-qemu-100-2026_12_03-01_30_00.vma.zst", "vzdump-qemu-100-2026_12_03-01_30_00.vma.zst", "VM 100 · 36 GiB · 3 Dec 2026", "available", mapOf("Node" to "pve-01", "Storage" to "backup-nfs", "Volume" to "backup/vzdump-qemu-100-2026_12_03-01_30_00.vma.zst", "Guest ID" to "100", "Date" to "1796251800", "Size" to "36 GiB", "Notes" to "nightly production backup", "Protected" to "No", "Format" to "vma.zst")),
        FeatureItem("archive:pve-01:backup-nfs:backup/vzdump-lxc-200-2026_12_02-01_30_00.tar.zst", "vzdump-lxc-200-2026_12_02-01_30_00.tar.zst", "CT 200 · 3.2 GiB · 2 Dec 2026", "protected", mapOf("Node" to "pve-01", "Storage" to "backup-nfs", "Volume" to "backup/vzdump-lxc-200-2026_12_02-01_30_00.tar.zst", "Guest ID" to "200", "Date" to "1796165400", "Size" to "3.2 GiB", "Notes" to "protected DNS backup", "Protected" to "Yes", "Format" to "tar.zst")),
    ), fields = mapOf("Storage targets" to "2", "Archive count" to "2", "Sample data" to "Yes"))

    private fun demoBackupArchive(feature: String): FeatureContent {
        val parts = feature.removePrefix("backup:").split(':', limit = 3)
        if (parts.size != 3) return FeatureContent("Backup archive", warning = "Sample backup target is unavailable.")
        val archiveId = "archive:${parts.joinToString(":")}"
        val item = demoBackupArchives().items.firstOrNull { it.id == archiveId }
            ?: return FeatureContent("Backup archive", warning = "Sample backup target is unavailable.")
        return FeatureContent("Backup archive", listOf(item), fields = mapOf("Node" to parts[0], "Storage" to parts[1], "Archive ID" to parts[2], "Saved configuration" to "name: ${item.fields["Guest ID"]}\ncores: 4\nmemory: 16384", "Sample data" to "Yes"))
    }

    private fun demoBackupCoverage() = FeatureContent("Backup coverage", listOf(
        FeatureItem("qemu:pve-01:100", "web-01", "qemu · pve-01 · 100", "covered", mapOf("Guest ID" to "100", "Matching jobs" to "backup-prod", "Coverage certainty" to "Guest ID scope")),
        FeatureItem("qemu:pve-01:101", "db-01", "qemu · pve-01 · 101", "covered", mapOf("Guest ID" to "101", "Matching jobs" to "backup-prod", "Coverage certainty" to "Guest ID scope")),
        FeatureItem("qemu:pve-03:102", "build-worker", "qemu · pve-03 · 102", "paused or disabled job only", mapOf("Guest ID" to "102", "Matching jobs" to "backup-all", "Coverage certainty" to "Guest ID scope")),
        FeatureItem("lxc:pve-01:200", "dns-01", "lxc · pve-01 · 200", "no enabled backup job", mapOf("Guest ID" to "200", "Matching jobs" to null, "Coverage certainty" to "Guest ID scope")),
    ), fields = mapOf("Sample data" to "Yes"))

    private fun demoTerminalList() = FeatureContent("Host and container terminals", listOf(
        FeatureItem("node:pve-01", "Host shell · pve-01", "Separate Linux login required; the API token is not a shell login", "online", mapOf("Feature route" to "terminal:node:pve-01")),
        FeatureItem("node:pve-03", "Host shell · pve-03", "Separate Linux login required; the API token is not a shell login", "online", mapOf("Feature route" to "terminal:node:pve-03")),
        FeatureItem("lxc:pve-01:200", "Container terminal · dns-01", "pve-01 · 200", "running", mapOf("Feature route" to "terminal:lxc:pve-01:200")),
    ), fields = mapOf("Sample data" to "Yes"))

    private fun demoConsoleList() = FeatureContent("Virtual machine consoles", listOf(
        FeatureItem("qemu:pve-01:100", "web-01", "pve-01 · 100", "running", mapOf("Feature route" to "console:qemu:pve-01:100")),
        FeatureItem("qemu:pve-01:101", "db-01", "pve-01 · 101", "paused", mapOf("Feature route" to "console:qemu:pve-01:101")),
    ), fields = mapOf("Sample data" to "Yes"))

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.stringArray(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    private companion object {
        val MCP_SERVER_ID_PATTERN = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
        val MCP_PORTAL_ID_PATTERN = Regex("^[a-z0-9_]+(?:-[a-z0-9_]+)*$")
        val MCP_AUTH_TYPES = setOf("oauth", "bearer", "unauthenticated")
        val MCP_PORTAL_CODE_MODES = setOf("off", "opt_in", "default_on", "enforced")
    }

    private fun kotlinx.serialization.json.JsonObject.strings(): Map<String, String> = entries.mapNotNull { (key, value) ->
        (value as? JsonPrimitive)?.contentOrNull?.let { key to it }
    }.toMap()

    private fun kubernetesDemo(feature: String): FeatureContent {
        if (feature.startsWith("resource:")) {
            return kubernetesDemoResourceList(feature.removePrefix("resource:"))
        }
        if (feature.startsWith("object:")) {
            return kubernetesDemoObject(feature.removePrefix("object:"))
        }
        if (feature.startsWith("pod:")) {
            val parts = feature.removePrefix("pod:").split(':', limit = 2)
            val namespace = parts.firstOrNull().orEmpty().ifBlank { "production" }
            val name = parts.getOrNull(1).orEmpty().ifBlank { "api-7d8f6" }
            val phase = if (name.contains("crash", ignoreCase = true) || name.contains("worker", ignoreCase = true)) "CrashLoopBackOff" else "Running"
            return FeatureContent(
                title = "Pod logs · $namespace/$name",
                fields = mapOf(
                    "Namespace" to namespace,
                    "Pod" to name,
                    "Phase" to phase,
                    "Node" to "worker-east-1",
                    "Pod IP" to "10.42.2.18",
                    "Containers" to "api",
                    "Selected container" to "api",
                    "Recent log tail" to "2026-12-04T08:12:41Z INFO  server listening on :8080\n2026-12-04T08:12:43Z INFO  ready to accept requests\n",
                ),
                warning = "Sample log output only. No Kubernetes request is sent.",
            )
        }
        if (feature.startsWith("pod-terminal:")) {
            val parts = feature.removePrefix("pod-terminal:").split(':', limit = 2)
            val namespace = parts.firstOrNull().orEmpty().ifBlank { "production" }
            val name = parts.getOrNull(1).orEmpty().ifBlank { "api-7d8f6" }
            return FeatureContent(
                title = "Pod terminal · $namespace/$name",
                fields = mapOf("Namespace" to namespace, "Pod" to name, "Phase" to "Running", "Containers" to "api", "Selected container" to "api"),
                warning = "Demo preview only. No shell is started and no Kubernetes request is sent.",
            )
        }
        return when (feature) {
        "nodes" -> FeatureContent("Nodes", listOf(
            FeatureItem("node-1", "worker-east-1", "worker · 10.42.0.11", "Ready", mapOf(
                "Roles" to "worker", "Internal IP" to "10.42.0.11", "Kubernetes version" to "v1.30.3",
                "CPU capacity" to "8", "CPU allocatable" to "7.8", "CPU allocatable fraction" to "0.975",
                "Memory capacity" to "32Gi", "Memory allocatable" to "31Gi", "Memory allocatable fraction" to "0.96875",
                "Ephemeral storage capacity" to "100Gi", "Ephemeral storage allocatable" to "96Gi", "Pod capacity" to "110",
                "Conditions" to "Ready: True, MemoryPressure: False, DiskPressure: False, PIDPressure: False",
                "Taints" to null, "RBAC drain permission" to "Allowed", "RBAC permission detail" to null,
            )),
            FeatureItem("node-2", "worker-west-1", "worker · 10.42.1.12", "Ready", mapOf(
                "Roles" to "worker", "Internal IP" to "10.42.1.12", "Kubernetes version" to "v1.30.3",
                "CPU capacity" to "8", "CPU allocatable" to "7.8", "CPU allocatable fraction" to "0.975",
                "Memory capacity" to "32Gi", "Memory allocatable" to "30Gi", "Memory allocatable fraction" to "0.9375",
                "Ephemeral storage capacity" to "100Gi", "Ephemeral storage allocatable" to "94Gi", "Pod capacity" to "110",
                "Conditions" to "Ready: True, MemoryPressure: False, DiskPressure: False, PIDPressure: False",
                "Taints" to null, "RBAC drain permission" to "Allowed", "RBAC permission detail" to null,
            )),
            FeatureItem("node-3", "worker-west-2", "worker · 10.42.1.13", "NotReady", mapOf(
                "Roles" to "worker", "Internal IP" to "10.42.1.13", "Kubernetes version" to "v1.30.2",
                "CPU capacity" to "4", "CPU allocatable" to "3.9", "CPU allocatable fraction" to "0.975",
                "Memory capacity" to "16Gi", "Memory allocatable" to "15Gi", "Memory allocatable fraction" to "0.9375",
                "Ephemeral storage capacity" to "80Gi", "Ephemeral storage allocatable" to "75Gi", "Pod capacity" to "110",
                "Conditions" to "Ready: False, MemoryPressure: False, DiskPressure: False, PIDPressure: False",
                "Taints" to "node.kubernetes.io/not-ready:NoSchedule", "RBAC drain permission" to "Unknown",
                "RBAC permission detail" to "The token cannot verify pod eviction permission on this node.",
            )),
        ))
        "workloads" -> FeatureContent("Workloads", listOf(
            FeatureItem("deployments/production/api", "api", "production · 3/3 ready", "Available", mapOf(
                "Resource key" to "deployments", "Namespace" to "production", "Name" to "api",
                "Ready replicas" to "3", "Desired replicas" to "3",
            )),
            FeatureItem("deployments/production/web", "web", "production · 2/3 ready", "Progressing", mapOf(
                "Resource key" to "deployments", "Namespace" to "production", "Name" to "web",
                "Ready replicas" to "2", "Desired replicas" to "3",
            )),
            FeatureItem("statefulsets/production/queue", "queue", "production · 3/3 ready", "Available", mapOf(
                "Resource key" to "statefulsets", "Namespace" to "production", "Name" to "queue",
                "Ready replicas" to "3", "Desired replicas" to "3",
            )),
            FeatureItem("pods/jobs/worker-7f6", "worker-7f6", "jobs · BackOff", "CrashLoopBackOff", mapOf(
                "Resource key" to "pods", "Namespace" to "jobs", "Name" to "worker-7f6",
                "Restarts" to "7",
            )),
        ))
        "resources" -> FeatureContent("Resource explorer", listOf(
            FeatureItem("pods", "Pods", "Core · 42 resources", fields = kubernetesResourceCardFields("pods", "core", "v1", "Workloads")),
            FeatureItem("services", "Services", "Core · 12 resources", fields = kubernetesResourceCardFields("services", "core", "v1", "Network")),
            FeatureItem("deployments", "Deployments", "apps · 8 resources", fields = kubernetesResourceCardFields("deployments", "apps", "v1", "Workloads")),
            FeatureItem("widgets", "Widgets", "example.io · 2 resources", fields = kubernetesResourceCardFields("widgets", "example.io", "v1", "Custom Resources")),
        ))
        "helm" -> FeatureContent("Helm releases", listOf(
            FeatureItem("prod/api", "api", "production · chart 2.4.1", "deployed"),
            FeatureItem("prod/redis", "redis", "production · chart 18.1.0", "deployed"),
        ))
            "overview" -> FeatureContent("Cluster overview", fields = mapOf(
                "Nodes" to "3",
                "Ready nodes" to "2/3",
                "Namespaces" to "6",
                "Pods" to "42",
                "Deployments" to "2",
                "Deployment readiness" to "5/6",
                "Deployments not fully ready" to "1",
            ))
            else -> FeatureContent("Cluster overview", fields = mapOf("Nodes" to "3", "Namespaces" to "6", "Pods" to "42"))
        }
    }

    private fun kubernetesResourceCardFields(path: String, group: String, version: String, category: String) = mapOf(
        "Resource path" to path,
        "API group" to group,
        "Version" to version,
        "Category" to category,
    )

    private fun kubernetesDemoResourceList(resourceKey: String): FeatureContent {
        val items = when (resourceKey) {
            "core/v1/pods" -> listOf(
                kubernetesDemoResourceItem(resourceKey, "Pod", "v1", "production", "api-7d8f6", "3/3 ready", "Running"),
                kubernetesDemoResourceItem(resourceKey, "Pod", "v1", "production", "web-6c9b4", "2/2 ready", "Running"),
                kubernetesDemoResourceItem(resourceKey, "Pod", "v1", "jobs", "worker-7f6", "BackOff", "CrashLoopBackOff"),
            )
            "core/v1/services" -> listOf(
                kubernetesDemoResourceItem(resourceKey, "Service", "v1", "production", "api", "ClusterIP · 8080/TCP", "Active"),
                kubernetesDemoResourceItem(resourceKey, "Service", "v1", "production", "web", "ClusterIP · 80/TCP", "Active"),
            )
            "apps/v1/deployments" -> listOf(
                kubernetesDemoResourceItem(resourceKey, "Deployment", "apps/v1", "production", "api", "3/3 ready", "Available"),
                kubernetesDemoResourceItem(resourceKey, "Deployment", "apps/v1", "production", "web", "2/3 ready", "Progressing"),
            )
            "example.io/v1/widgets" -> listOf(
                kubernetesDemoResourceItem(resourceKey, "Widget", "example.io/v1", "production", "status-page", "Kind · StatusPage", "Ready"),
                kubernetesDemoResourceItem(resourceKey, "Widget", "example.io/v1", "tools", "maintenance-window", "Kind · MaintenanceWindow", "Scheduled"),
            )
            else -> emptyList()
        }
        val apiVersion = resourceKey.split('/').take(2).joinToString("/")
        val resourceSegments = resourceKey.split('/')
        val group = resourceSegments.getOrNull(0)?.takeIf(String::isNotBlank) ?: "core"
        val version = resourceSegments.getOrNull(1).orEmpty()
        val resourcePath = resourceSegments.getOrNull(2).orEmpty()
        val category = when (resourcePath) {
            "pods", "deployments" -> "Workloads"
            "services" -> "Network"
            "widgets" -> "Custom Resources"
            else -> "Cluster"
        }
        return FeatureContent(
            title = resourceKey.substringAfterLast('/').replaceFirstChar(Char::uppercase),
            items = items,
            fields = mapOf(
                "Object count" to items.size.toString(),
                "API" to apiVersion,
                "Resource path" to resourcePath,
                "API group" to group,
                "Version" to version,
                "Namespaced" to "true",
                "API verbs" to "get, list, watch",
                "Category" to category,
                "Sample data" to "Yes",
            ),
            warning = if (items.isEmpty()) "No sample objects are available for this resource." else null,
        )
    }

    private fun kubernetesDemoResourceItem(
        resourceKey: String,
        kind: String,
        apiVersion: String,
        namespace: String,
        name: String,
        subtitle: String,
        status: String,
    ) = FeatureItem(
        id = "$resourceKey/$namespace/$name",
        title = name,
        subtitle = "$namespace · $subtitle",
        status = status,
        fields = mapOf(
            "Resource key" to resourceKey,
            "API version" to apiVersion,
            "Kind" to kind,
            "Namespace" to namespace,
            "Name" to name,
            "Sample data" to "Yes",
        ),
    )

    private fun kubernetesDemoObject(route: String): FeatureContent {
        val parts = route.split(':', limit = 3)
        if (parts.size != 3 || parts[0].isBlank() || parts[2].isBlank()) {
            return FeatureContent("Kubernetes object", warning = "The sample object route is invalid.")
        }
        val (resourceKey, namespace, name) = parts
        val resourcePath = resourceKey.substringAfterLast('/')
        val apiVersion = resourceKey.split('/').take(2).joinToString("/")
        val kind = when (resourcePath) {
            "services" -> "Service"
            "deployments" -> "Deployment"
            "statefulsets" -> "StatefulSet"
            "widgets" -> "Widget"
            else -> resourcePath.removeSuffix("s").replaceFirstChar(Char::uppercase)
        }
        val sampleStatus = when (resourceKey) {
            "apps/v1/deployments" -> if (name == "web") "Progressing" else "Available"
            "example.io/v1/widgets" -> if (name == "maintenance-window") "Scheduled" else "Ready"
            else -> "Active"
        }
        val namespaceField = namespace.takeIf { it.isNotBlank() }
        val objectJson = buildJsonObject {
            put("apiVersion", apiVersion)
            put("kind", kind)
            put("metadata", buildJsonObject {
                put("name", name)
                namespaceField?.let { put("namespace", it) }
                put("labels", buildJsonObject {
                    put("app.kubernetes.io/name", name.substringBefore('-'))
                    put("infraops.dev/sample", "true")
                })
            })
            put("status", buildJsonObject { put("state", sampleStatus) })
        }.toString()
        return FeatureContent(
            title = "$kind · $name",
            fields = mapOf(
                "Kind" to kind,
                "API version" to apiVersion,
                "Resource key" to resourceKey,
                "Namespace" to namespaceField,
                "Name" to name,
                "Status" to sampleStatus,
                "Sample data" to "Yes",
                "YAML (JSON syntax)" to objectJson,
            ),
        )
    }

    private fun cloudflareDemo(route: String): FeatureContent {
        val routeParts = route.substringBefore('?').split(':')
        val feature = routeParts.firstOrNull().orEmpty()
        val accountId = routeParts.getOrNull(1)?.takeIf(String::isNotBlank) ?: "acct-northwind"
        val providerId = routeParts.getOrNull(2)?.takeIf(String::isNotBlank) ?: "idp-google"
        val accessUserId = routeParts.getOrNull(2)?.takeIf(String::isNotBlank) ?: "user-ada"
        val accessUserName = if (accessUserId == "user-grace") "Grace Hopper" else "Ada Lovelace"
        val accessUserEmail = if (accessUserId == "user-grace") "grace@northwind.example" else "ada@northwind.example"
        val accessUserKey = accessUserId.removePrefix("user-")
        val accessSeat = true
        val gatewaySeat = accessUserId == "user-ada"
        val seatUid = "seat-$accessUserKey"
        return when (feature) {
        "zero-trust" -> if (routeParts.size == 1) FeatureContent(
            "Zero Trust accounts",
            listOf(
                FeatureItem("acct-northwind", "Northwind Studio", "Account · acct-northwind", fields = mapOf("Account ID" to "acct-northwind", "Feature route" to "zero-trust:acct-northwind")),
                FeatureItem("acct-contoso", "Contoso", "Account · acct-contoso", fields = mapOf("Account ID" to "acct-contoso", "Feature route" to "zero-trust:acct-contoso")),
            ),
            mapOf("Accounts" to "2", "Sample data" to "Yes"),
        ) else {
            val sections = listOf(
                Triple("access-apps", "Applications", "Protect public and private apps"),
                Triple("access-policies", "Reusable policies", "Share access rules across apps"),
                Triple("access-groups", "Groups", "Combine identity and device rules"),
                Triple("identity-providers", "Identity providers", "Connect login providers"),
                Triple("access-users", "Access users", "Review identities and active sessions"),
                Triple("access-logs", "Access requests", "Review recent authentication decisions"),
                Triple("service-tokens", "Service tokens", "Manage machine access"),
                Triple("device-management", "Devices & WARP", "WARP devices, registrations, and posture"),
                Triple("organization", "Organization", "Login domain, sessions, and defaults"),
                Triple("access-management", "Access administration", "Bookmarks, certificates, populations, and keys"),
                Triple("gateway-policies", "Gateway policies", "Control DNS, network, and HTTP traffic"),
                Triple("gateway-lists", "Gateway lists", "Reuse domains, IPs, and other values in rules"),
                Triple("gateway-management", "Gateway configuration", "Locations, profiles, logging, and certificates"),
                Triple("dlp-management", "Data protection", "DLP profiles, detections, and usage"),
                Triple("tunnels", "Cloudflare Tunnels", "Connect private services"),
                Triple("mcp-servers", "MCP servers", "Secure upstream tools and prompts"),
                Triple("mcp-portals", "MCP portals", "Choose which MCP servers users can access"),
            )
            FeatureContent("Zero Trust", sections.map { (id, name, subtitle) ->
                FeatureItem(id, name, subtitle, fields = mapOf("Feature route" to "$id:$accountId"))
            }, mapOf("Account ID" to accountId, "Sample data" to "Yes"))
        }
        "device-management" -> FeatureContent("Devices & WARP", listOf(
            FeatureItem("warp-devices", "WARP devices", "Review client devices and manage tags", fields = mapOf("Feature route" to "warp-devices:$accountId")),
            FeatureItem("warp-registrations", "WARP registrations", "Review users and remove client registrations", fields = mapOf("Feature route" to "warp-registrations:$accountId")),
            FeatureItem("warp-device-profiles", "Device settings profiles", "Review WARP settings and split tunnel routes", fields = mapOf("Feature route" to "warp-device-profiles:$accountId")),
            FeatureItem("device-posture", "Device posture", "Require trusted device state", fields = mapOf("Feature route" to "device-posture:$accountId")),
            FeatureItem("posture-integrations", "Posture integrations", "Connect endpoint security tools", fields = mapOf("Feature route" to "posture-integrations:$accountId")),
        ), mapOf("Account ID" to accountId, "Sample data" to "Yes"))
        "dlp-management" -> FeatureContent("Data protection", listOf(
            FeatureItem("dlp-profiles", "Profiles", "Combine detections into policies", fields = mapOf("Feature route" to "dlp-profiles:$accountId")),
            FeatureItem("dlp-custom-entries", "Custom detections", "Match content with regular expressions", fields = mapOf("Feature route" to "dlp-custom-entries:$accountId")),
            FeatureItem("dlp-data-classes", "Data classes", "Define reusable sensitive data types", fields = mapOf("Feature route" to "dlp-data-classes:$accountId")),
            FeatureItem("dlp-limits", "Usage limits", "See current DLP capacity", fields = mapOf("Feature route" to "dlp-limits:$accountId")),
            FeatureItem("dlp-settings", "Account settings", "OCR, AI context, and payload logging", fields = mapOf("Feature route" to "dlp-settings:$accountId")),
        ), mapOf("Account ID" to accountId, "Sample data" to "Yes"))
        "dlp-profiles" -> FeatureContent("DLP profiles", listOf(
            FeatureItem("profile-identifiers", "Sensitive identifiers", "2 detections · Custom", "custom", mapOf(
                "Type" to "custom", "Description" to "Employee identifiers and case references",
                "Edit payload JSON" to "{\"name\":\"Sensitive identifiers\",\"description\":\"Employee identifiers and case references\"}",
                "Feature route" to "dlp-profile:$accountId:profile-identifiers",
            )),
            FeatureItem("profile-payment", "Payment card data", "Predefined · Read only", "predefined", mapOf(
                "Type" to "predefined", "Description" to "Cloudflare managed profile",
                "Edit payload JSON" to "{\"name\":\"Payment card data\"}",
                "Feature route" to "dlp-profile:$accountId:profile-payment",
            )),
        ), mapOf("Account ID" to accountId, "Profiles" to "2", "Sample data" to "Yes"))
        "dlp-profile" -> {
            val profileId = routeParts.getOrNull(2) ?: "profile-identifiers"
            val custom = profileId != "profile-payment"
            FeatureContent(
                if (custom) "Sensitive identifiers" else "Payment card data",
                fields = mapOf(
                    "Type" to if (custom) "custom" else "predefined",
                    "Description" to if (custom) "Employee identifiers and case references" else "Cloudflare managed profile",
                    "Allowed match count" to if (custom) "0" else null,
                    "Edit payload JSON" to if (custom) "{\"name\":\"Sensitive identifiers\",\"description\":\"Employee identifiers and case references\"}" else "{\"name\":\"Payment card data\"}",
                    "Resource ID" to profileId,
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "dlp-custom-entries" -> FeatureContent("Custom DLP detections", listOf(FeatureItem(
            "entry-employee-id", "Employee ID", "EMP- followed by 6 digits", "enabled", mapOf(
                "Type" to "custom", "Enabled" to "true", "Description" to "Internal employee identifier",
                "Regex" to "EMP-[0-9]{6}", "Edit payload JSON" to "{\"name\":\"Employee ID\",\"enabled\":true,\"pattern\":{\"regex\":\"EMP-[0-9]{6}\"},\"description\":\"Internal employee identifier\"}",
                "Feature route" to "dlp-entry:$accountId:entry-employee-id",
            ),
        )), mapOf("Account ID" to accountId, "Items" to "1", "Sample data" to "Yes"))
        "dlp-entry" -> FeatureContent("Employee ID", fields = mapOf(
            "Type" to "custom", "Enabled" to "true", "Description" to "Internal employee identifier", "Regex" to "EMP-[0-9]{6}",
            "Resource ID" to (routeParts.getOrNull(2) ?: "entry-employee-id"),
            "Edit payload JSON" to "{\"name\":\"Employee ID\",\"enabled\":true,\"pattern\":{\"regex\":\"EMP-[0-9]{6}\"},\"description\":\"Internal employee identifier\"}",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "dlp-data-classes" -> FeatureContent("DLP data classes", listOf(FeatureItem(
            "class-employee-id", "Employee ID", "Internal employee identifier", "configured", mapOf(
                "Description" to "Internal employee identifier", "Edit payload JSON" to "{\"name\":\"Employee ID\",\"description\":\"Internal employee identifier\",\"expression\":\"...\",\"sensitivity_levels\":[],\"data_tags\":[]}",
                "Feature route" to "dlp-data-class:$accountId:class-employee-id",
            ),
        )), mapOf("Account ID" to accountId, "Items" to "1", "Sample data" to "Yes"))
        "dlp-data-class" -> FeatureContent("Employee ID", fields = mapOf(
            "Description" to "Internal employee identifier", "Resource ID" to (routeParts.getOrNull(2) ?: "class-employee-id"),
            "Edit payload JSON" to "{\"name\":\"Employee ID\",\"description\":\"Internal employee identifier\",\"expression\":\"...\",\"sensitivity_levels\":[],\"data_tags\":[]}",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "dlp-limits" -> FeatureContent("DLP usage limits", listOf(
            FeatureItem("used_custom_regex_entries", "Custom regex entries", "12 of 100 used", fields = mapOf("Used" to "12", "Maximum" to "100"), progressPercent = .12),
            FeatureItem("used_dataset_cells", "Dataset cells", "350 of 5,000 used", fields = mapOf("Used" to "350", "Maximum" to "5000"), progressPercent = .07),
            FeatureItem("used_document_fingerprints", "Document fingerprints", "2 of 20 used", fields = mapOf("Used" to "2", "Maximum" to "20"), progressPercent = .10),
        ), mapOf("Account ID" to accountId, "Quotas" to "3", "Sample data" to "Yes"))
        "dlp-settings" -> FeatureContent("DLP account settings", fields = mapOf(
            "AI context analysis" to "false", "OCR" to "true", "Payload logging" to "disabled",
            "Edit payload JSON" to "{\"ocr\":true}", "Account ID" to accountId, "Sample data" to "Yes",
        ), warning = "Payload logging can retain matched content. Review encryption and masking settings before enabling it.")
        "warp-devices" -> FeatureContent("WARP devices", listOf(
            FeatureItem("device-pixel-ada", "Ada's Pixel 9", "Android · Google Pixel 9 · WARP 2026.11.123", "active", mapOf(
                "Device ID" to "device-pixel-ada", "Platform" to "android", "Client version" to "2026.11.123",
                "OS version" to "Android 16", "Manufacturer" to "Google", "Model" to "Pixel 9",
                "Last seen" to "2026-12-10T08:12:00Z", "Last seen user" to "ada@northwind.example",
                "Active registrations" to "1", "Tags" to "environment=production · team=engineering",
                "Edit payload JSON" to "{\"environment\":\"production\",\"team\":\"engineering\"}",
                "Feature route" to "warp-device:$accountId:device-pixel-ada",
            )),
            FeatureItem("device-mac-grace", "Grace's MacBook Pro", "mac · Apple MacBook Pro · WARP 2026.10.87", "inactive", mapOf(
                "Device ID" to "device-mac-grace", "Platform" to "mac", "Client version" to "2026.10.87",
                "OS version" to "macOS 15.7", "Manufacturer" to "Apple", "Model" to "MacBook Pro",
                "Last seen" to "2026-11-30T14:45:00Z", "Last seen user" to "grace@northwind.example",
                "Active registrations" to "0", "Tags" to "None", "Edit payload JSON" to "{}",
                "Feature route" to "warp-device:$accountId:device-mac-grace",
            )),
        ), mapOf("Account ID" to accountId, "Devices" to "2", "Active registrations" to "1", "Sample data" to "Yes"))
        "warp-device" -> {
            val deviceId = routeParts.getOrNull(2) ?: "device-pixel-ada"
            val isMac = deviceId == "device-mac-grace"
            val tagsJson = if (isMac) "{}" else "{\"environment\":\"production\",\"team\":\"engineering\"}"
            FeatureContent(
                if (isMac) "Grace's MacBook Pro" else "Ada's Pixel 9",
                fields = mapOf(
                    "Device ID" to deviceId,
                    "Platform" to if (isMac) "mac" else "android",
                    "Client version" to if (isMac) "2026.10.87" else "2026.11.123",
                    "OS version" to if (isMac) "macOS 15.7" else "Android 16",
                    "Manufacturer" to if (isMac) "Apple" else "Google",
                    "Model" to if (isMac) "MacBook Pro" else "Pixel 9",
                    "Last seen" to if (isMac) "2026-11-30T14:45:00Z" else "2026-12-10T08:12:00Z",
                    "Last seen user" to if (isMac) "grace@northwind.example" else "ada@northwind.example",
                    "Active registrations" to if (isMac) "0" else "1",
                    "Tags" to if (isMac) "None" else "environment=production · team=engineering",
                    "Edit payload JSON" to tagsJson,
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "warp-registrations" -> FeatureContent("WARP registrations", listOf(
            FeatureItem("reg-pixel-ada", "Ada's Pixel 9", "ada@northwind.example · seat management", "active", mapOf(
                "Registration ID" to "reg-pixel-ada", "Status" to "active", "Registration type" to "seat management",
                "Device" to "Ada's Pixel 9", "Device ID" to "device-pixel-ada", "Client version" to "2026.11.123",
                "User" to "ada@northwind.example", "Profile" to "Northwind employees", "Tunnel type" to "wireguard",
                "Virtual IPv4" to "100.96.0.12", "Last seen" to "2026-12-10T08:12:00Z",
                "Feature route" to "warp-registration:$accountId:reg-pixel-ada",
            )),
            FeatureItem("reg-mac-grace", "Grace's MacBook Pro", "grace@northwind.example · seat management", "revoked", mapOf(
                "Registration ID" to "reg-mac-grace", "Status" to "revoked", "Registration type" to "seat management",
                "Device" to "Grace's MacBook Pro", "Device ID" to "device-mac-grace", "Client version" to "2026.10.87",
                "User" to "grace@northwind.example", "Profile" to "Northwind employees", "Tunnel type" to "wireguard",
                "Virtual IPv4" to "100.96.0.18", "Revoked at" to "2026-12-01T10:00:00Z",
                "Feature route" to "warp-registration:$accountId:reg-mac-grace",
            )),
        ), mapOf("Account ID" to accountId, "Registrations" to "2", "Active" to "1", "Inactive" to "1", "Sample data" to "Yes"))
        "warp-registration" -> {
            val registrationId = routeParts.getOrNull(2) ?: "reg-pixel-ada"
            val isRevoked = registrationId == "reg-mac-grace"
            FeatureContent(
                if (isRevoked) "Grace's MacBook Pro" else "Ada's Pixel 9",
                fields = mapOf(
                    "Registration ID" to registrationId,
                    "Status" to if (isRevoked) "revoked" else "active",
                    "Registration type" to "seat management",
                    "Device" to if (isRevoked) "Grace's MacBook Pro" else "Ada's Pixel 9",
                    "Device ID" to if (isRevoked) "device-mac-grace" else "device-pixel-ada",
                    "Client version" to if (isRevoked) "2026.10.87" else "2026.11.123",
                    "User" to if (isRevoked) "grace@northwind.example" else "ada@northwind.example",
                    "Profile" to "Northwind employees",
                    "Tunnel type" to "wireguard",
                    "Virtual IPv4" to if (isRevoked) "100.96.0.18" else "100.96.0.12",
                    "Last seen" to if (isRevoked) null else "2026-12-10T08:12:00Z",
                    "Revoked at" to if (isRevoked) "2026-12-01T10:00:00Z" else null,
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "warp-device-profiles" -> {
            val engineeringMatch = "identity.groups.name == \"Engineering\""
            val engineeringSettings = buildJsonObject {
                put("name", "Northwind employees")
                put("description", "WARP settings for Northwind employees")
                put("enabled", true)
                put("precedence", 100)
                put("match", engineeringMatch)
                put("tunnel_protocol", "wireguard")
                put("auto_connect", true)
                put("allow_mode_switch", false)
                put("switch_locked", true)
            }.toString()
            FeatureContent("Device settings profiles", listOf(
                FeatureItem("default", "Default WARP settings", "Default WARP client settings", "default", mapOf(
                    "Profile ID" to "default", "Name" to "Default WARP settings", "Profile type" to "warp", "Default" to "true",
                    "Tunnel protocol" to "wireguard", "Auto connect" to "false", "Allow mode switch" to "true",
                    "Edit payload JSON" to "{\"allow_mode_switch\":true,\"tunnel_protocol\":\"wireguard\",\"auto_connect\":false,\"exclude_office_ips\":true}",
                    "Feature route" to "warp-device-profile:$accountId:default",
                )),
                FeatureItem("profile-northwind-engineering", "Northwind employees", "warp · precedence 100 · enabled", "enabled", mapOf(
                    "Profile ID" to "profile-northwind-engineering", "Name" to "Northwind employees", "Profile type" to "warp", "Default" to "false",
                    "Enabled" to "true", "Precedence" to "100", "Match expression" to engineeringMatch,
                    "Description" to "WARP settings for Northwind employees", "Tunnel protocol" to "wireguard", "Auto connect" to "true",
                    "Allow mode switch" to "false", "Switch locked" to "true",
                    "Edit payload JSON" to engineeringSettings,
                    "Feature route" to "warp-device-profile:$accountId:profile-northwind-engineering",
                )),
            ), mapOf("Account ID" to accountId, "Profiles" to "2", "Custom profiles" to "1", "Default profile" to "Available", "Sample data" to "Yes"))
        }
        "warp-device-profile" -> {
            val profileId = routeParts.getOrNull(2) ?: "profile-northwind-engineering"
            val isDefault = profileId == "default"
            val profileName = if (isDefault) "Default WARP settings" else "Northwind employees"
            val engineeringMatch = "identity.groups.name == \"Engineering\""
            val settingsJson = if (isDefault) {
                buildJsonObject {
                    put("allow_mode_switch", true)
                    put("tunnel_protocol", "wireguard")
                    put("auto_connect", false)
                    put("exclude_office_ips", true)
                }.toString()
            } else {
                buildJsonObject {
                    put("name", "Northwind employees")
                    put("description", "WARP settings for Northwind employees")
                    put("enabled", true)
                    put("precedence", 100)
                    put("match", engineeringMatch)
                    put("tunnel_protocol", "wireguard")
                    put("auto_connect", true)
                    put("allow_mode_switch", false)
                    put("switch_locked", true)
                }.toString()
            }
            val excluded = if (isDefault) 1 else 2
            val included = if (isDefault) 1 else 1
            val fallbackCount = if (isDefault) 2 else 2
            FeatureContent(
                profileName,
                items = listOf(
                    FeatureItem("exclude", "Split tunnel exclusions", "$excluded route${if (excluded == 1) "" else "s"} excluded from WARP", fields = mapOf(
                        "Feature route" to "warp-split-tunnel:$accountId:$profileId:exclude",
                    )),
                    FeatureItem("include", "Split tunnel inclusions", "$included route${if (included == 1) "" else "s"} sent through WARP", fields = mapOf(
                        "Feature route" to "warp-split-tunnel:$accountId:$profileId:include",
                    )),
                    FeatureItem("fallback-domains", "Local domain fallback", "$fallbackCount domains resolved locally", fields = mapOf(
                        "Feature route" to "warp-fallback-domains:$accountId:$profileId",
                    )),
                ),
                fields = mapOf(
                    "Account ID" to accountId, "Profile ID" to profileId, "Name" to profileName, "Profile type" to "warp",
                    "Default" to isDefault.toString(), "Enabled" to if (isDefault) null else "true", "Precedence" to if (isDefault) null else "100",
                    "Match expression" to if (isDefault) null else engineeringMatch,
                    "Description" to if (isDefault) null else "WARP settings for Northwind employees",
                    "Tunnel protocol" to "wireguard", "Auto connect" to if (isDefault) "false" else "true",
                    "Allow mode switch" to if (isDefault) "true" else "false", "Switch locked" to if (isDefault) null else "true",
                    "Split tunnel mode" to "Exclude selected routes", "Excluded routes" to excluded.toString(), "Included routes" to included.toString(),
                    "Fallback domains" to fallbackCount.toString(),
                    "Edit payload JSON" to settingsJson, "Sample data" to "Yes",
                ),
            )
        }
        "warp-fallback-domains" -> {
            val profileId = routeParts.getOrNull(2) ?: "profile-northwind-engineering"
            val entries = if (profileId == "default") {
                listOf(
                    buildJsonObject { put("suffix", "intranet") },
                    buildJsonObject { put("suffix", "local"); put("description", "Local network names") },
                )
            } else {
                listOf(
                    buildJsonObject {
                        put("suffix", "corp.northwind.example")
                        put("dns_server", JsonArray(listOf(JsonPrimitive("10.20.0.53"), JsonPrimitive("10.20.0.54"))))
                        put("description", "Northwind corporate DNS")
                    },
                    buildJsonObject {
                        put("suffix", "dev.northwind.example")
                        put("dns_server", JsonArray(listOf(JsonPrimitive("10.20.0.53"))))
                        put("description", "Development services")
                    },
                )
            }
            FeatureContent(
                "Local domain fallback",
                items = entries.mapIndexed { index, entry ->
                    val suffix = entry["suffix"]?.jsonPrimitive?.contentOrNull ?: "Fallback domain ${index + 1}"
                    val servers = (entry["dns_server"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
                    val description = entry["description"]?.jsonPrimitive?.contentOrNull
                    FeatureItem(
                        id = "$suffix-$index", title = suffix,
                        subtitle = description ?: if (servers.isEmpty()) "Use the device's default local DNS" else "${servers.size} local DNS server${if (servers.size == 1) "" else "s"}",
                        fields = mapOf(
                            "Suffix" to suffix,
                            "DNS servers" to servers.takeIf { it.isNotEmpty() }?.joinToString(),
                            "Description" to description,
                        ),
                    )
                },
                fields = mapOf(
                    "Account ID" to accountId,
                    "Profile ID" to profileId,
                    "Domains" to entries.size.toString(),
                    "Behavior" to "Matching domains bypass Gateway DNS and use the listed local DNS servers.",
                    "Edit payload JSON" to JsonArray(entries).toString(),
                    "Sample data" to "Yes",
                ),
            )
        }
        "warp-split-tunnel" -> {
            val profileId = routeParts.getOrNull(2) ?: "profile-northwind-engineering"
            val routeType = routeParts.getOrNull(3) ?: "exclude"
            val isInclude = routeType == "include"
            val entries = if (isInclude) {
                listOf(
                    buildJsonObject { put("address", "10.20.0.0/16"); put("description", "Northwind engineering network") },
                )
            } else if (profileId == "default") {
                listOf(buildJsonObject { put("host", "*.northwind.example"); put("description", "Northwind internal services") })
            } else {
                listOf(
                    buildJsonObject { put("host", "*.northwind.example"); put("description", "Northwind internal services") },
                    buildJsonObject { put("address", "192.0.2.0/24"); put("description", "Engineering lab network") },
                )
            }
            val label = if (isInclude) "inclusions" else "exclusions"
            FeatureContent(
                "Split tunnel $label",
                items = entries.mapIndexed { index, entry ->
                    val host = entry["host"]?.toString()?.trim('"')
                    val address = entry["address"]?.toString()?.trim('"')
                    val description = entry["description"]?.toString()?.trim('"')
                    FeatureItem(
                        host ?: address ?: "route-${index + 1}", host ?: address ?: "Split tunnel route ${index + 1}",
                        description ?: if (host != null) "Domain route" else "IP range", if (isInclude) "included" else "excluded",
                        mapOf("Host" to host, "Address" to address, "Description" to description),
                    )
                },
                fields = mapOf(
                    "Account ID" to accountId, "Profile ID" to profileId, "Routes" to entries.size.toString(),
                    "Routing behavior" to if (isInclude) "Only listed routes use WARP" else "Listed routes bypass WARP",
                    "Edit payload JSON" to JsonArray(entries).toString(), "Sample data" to "Yes",
                ),
            )
        }
        "access-apps" -> FeatureContent("Access applications", listOf(
            FeatureItem("app-portal", "Customer portal", "portal.northwind.example", "self_hosted", mapOf(
                "Application ID" to "app-portal", "Domain" to "portal.northwind.example", "Type" to "self_hosted",
                "Session duration" to "24h", "Launcher visible" to "true", "Auto redirect" to "false",
                "Identity provider IDs" to "idp-google", "Logo URL" to "https://assets.northwind.example/customer-portal.svg",
                "Feature route" to "access-application:$accountId:app-portal",
            )),
            FeatureItem("app-admin", "Operations console", "ops.northwind.example", "self_hosted", mapOf(
                "Application ID" to "app-admin", "Domain" to "ops.northwind.example", "Type" to "self_hosted",
                "Session duration" to "8h", "Launcher visible" to "true", "Auto redirect" to "true",
                "Identity provider IDs" to "idp-okta", "Logo URL" to "https://assets.northwind.example/operations-console.svg",
                "Feature route" to "access-application:$accountId:app-admin",
            )),
        ), mapOf("Account ID" to accountId, "Applications" to "2", "Sample data" to "Yes"))
        "access-application" -> {
            val appId = routeParts.getOrNull(2) ?: "app-portal"
            val isOperationsConsole = appId == "app-admin"
            val applicationPolicies = listOf(
                FeatureItem("policy-staff", "Northwind staff", "1 include · 0 exclude · 1 require", "allow", mapOf(
                    "Policy ID" to "policy-staff", "Decision" to "allow", "Precedence" to "1",
                    "Include rules" to "1", "Exclude rules" to "0", "Require rules" to "1",
                    "Include rules JSON" to "[{\"email_domain\":{\"domain\":\"northwind.example\"}}]", "Exclude rules JSON" to "[]",
                    "Require rules JSON" to "[{\"auth_method\":{\"auth_method\":\"mfa\"}}]",
                    "Include rules input" to "domain:northwind.example", "Exclude rules input" to "", "Require rules input" to "auth_method:mfa",
                    "Advanced settings JSON" to "{}",
                )),
                FeatureItem("policy-contractors", "Contractors", "1 include · 1 exclude · 0 require", "allow", mapOf(
                    "Policy ID" to "policy-contractors", "Decision" to "allow", "Precedence" to "2",
                    "Include rules" to "1", "Exclude rules" to "1", "Require rules" to "0",
                    "Include rules JSON" to "[{\"email_domain\":{\"domain\":\"contractor.example\"}}]", "Exclude rules JSON" to "[{\"email\":{\"email\":\"former@contractor.example\"}}]",
                    "Require rules JSON" to "[]", "Include rules input" to "domain:contractor.example",
                    "Exclude rules input" to "email:former@contractor.example", "Require rules input" to "", "Advanced settings JSON" to "{}",
                )),
                FeatureItem("policy-ci-service-auth", "CI service token", "1 include · 0 exclude · 0 require", "non_identity", mapOf(
                    "Policy ID" to "policy-ci-service-auth", "Decision" to "non_identity", "Precedence" to "30",
                    "Include rules" to "1", "Exclude rules" to "0", "Require rules" to "0",
                    "Include rules JSON" to "[{\"any_valid_service_token\":{}}]", "Exclude rules JSON" to "[]",
                    "Require rules JSON" to "[]", "Include rules input" to "any_valid_service_token",
                    "Exclude rules input" to "", "Require rules input" to "", "Advanced settings JSON" to "{}",
                )),
            )
            val displayedPolicies = if (isOperationsConsole) listOf(
                FeatureItem("policy-approved-devices", "Approved devices", "1 include · 0 exclude · 1 require", "allow", mapOf(
                    "Policy ID" to "policy-approved-devices", "Decision" to "allow", "Precedence" to "10",
                    "Include rules" to "1", "Exclude rules" to "0", "Require rules" to "1",
                    "Include rules JSON" to "[{\"email_domain\":{\"domain\":\"northwind.example\"}}]", "Exclude rules JSON" to "[]",
                    "Require rules JSON" to "[{\"device_posture\":{\"integration_uid\":\"posture-disk\"}}]",
                    "Include rules input" to "domain:northwind.example", "Exclude rules input" to "", "Require rules input" to "device_posture:posture-disk",
                    "Advanced settings JSON" to "{}",
                    "Reusable" to "true",
                )),
            ) else applicationPolicies
            FeatureContent(if (isOperationsConsole) "Operations console" else "Customer portal", displayedPolicies, mapOf(
                "Account ID" to accountId,
                "Domain" to if (isOperationsConsole) "ops.northwind.example" else "portal.northwind.example",
                "Type" to "self_hosted",
                "Session duration" to if (isOperationsConsole) "8h" else "24h",
                "Launcher visible" to "true",
                "Auto redirect" to isOperationsConsole.toString(),
                "Allowed identity providers" to "1",
                "Identity provider IDs" to if (isOperationsConsole) "idp-okta" else "idp-google",
                "Logo URL" to if (isOperationsConsole) "https://assets.northwind.example/operations-console.svg" else "https://assets.northwind.example/customer-portal.svg",
                "Application ID" to appId,
                "Policy mode" to if (isOperationsConsole) "Reusable" else "Application specific",
                "Next policy precedence" to if (isOperationsConsole) "11" else "3",
                "Reusable policy options" to if (isOperationsConsole) "[{\"id\":\"policy-vpn-required\",\"name\":\"VPN required\"}]" else "[]",
                "Application settings JSON" to "{\"allow_iframe\":false,\"skip_interstitial\":false}",
                "Advanced settings JSON" to "{\"self_hosted_domains\":[\"portal.northwind.example\"],\"tags\":[\"internal\"]}",
                "Short-lived CA" to if (isOperationsConsole) "Not configured" else "Configured",
                "Short-lived CA ID" to if (isOperationsConsole) null else "ca-app-portal",
                "Short-lived CA audience" to if (isOperationsConsole) null else "aud-portal-example",
                "Short-lived CA public key" to if (isOperationsConsole) null else "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIDemoOnly infraops-demo",
                "Sample data" to "Yes",
            ))
        }
        "mcp-servers" -> FeatureContent("MCP servers", listOf(
            FeatureItem("calendar-mcp", "Calendar tools", "https://tools.northwind.example/mcp", "healthy", mapOf(
                "Server ID" to "calendar-mcp", "Endpoint" to "https://tools.northwind.example/mcp",
                "Authentication type" to "oauth", "Authentication status" to "connected", "Authentication mode" to "client_secret_post",
                "OAuth client ID" to "demo-calendar-client", "OAuth issuer" to "https://auth.northwind.example",
                "Has client secret" to "true", "Description" to "Create and inspect calendar events",
                "Secure Web Gateway" to "true", "Shared OAuth callback" to "true", "Status" to "healthy",
                "Last synced" to "2026-12-10T08:30:00Z", "Last successful sync" to "2026-12-10T08:30:00Z",
                "Feature route" to "mcp-server:$accountId:calendar-mcp",
            )),
            FeatureItem("internal-docs", "Internal documentation", "https://docs.northwind.example/mcp", "healthy", mapOf(
                "Server ID" to "internal-docs", "Endpoint" to "https://docs.northwind.example/mcp",
                "Authentication type" to "bearer", "Authentication status" to "connected", "Authentication mode" to "bearer",
                "Has client secret" to "false", "Description" to "Search approved internal documentation",
                "Secure Web Gateway" to "false", "Shared OAuth callback" to "false", "Status" to "healthy",
                "Last synced" to "2026-12-10T08:15:00Z", "Last successful sync" to "2026-12-10T08:15:00Z",
                "Feature route" to "mcp-server:$accountId:internal-docs",
            )),
        ), mapOf("Account ID" to accountId, "Servers" to "2", "Sample data" to "Yes"))
        "mcp-server" -> {
            val serverId = routeParts.getOrNull(2) ?: "calendar-mcp"
            val isCalendar = serverId == "calendar-mcp"
            val toolsJson = if (isCalendar) "[{\"name\":\"create_event\",\"enabled\":true,\"alias\":\"schedule_event\"}]" else "[]"
            FeatureContent(
                if (isCalendar) "Calendar tools" else "Internal documentation",
                items = if (isCalendar) listOf(
                    FeatureItem("Tool:create_event", "Create event", "Create a calendar event", "enabled", mapOf("Capability" to "Tool", "Name" to "create_event", "Enabled" to "true")),
                    FeatureItem("Tool:list_events", "List events", "List upcoming calendar events", "default", mapOf("Capability" to "Tool", "Name" to "list_events")),
                    FeatureItem("Prompt:weekly_agenda", "Weekly agenda", "Summarize the upcoming week", "default", mapOf("Capability" to "Prompt", "Name" to "weekly_agenda")),
                ) else listOf(
                    FeatureItem("Tool:search_docs", "Search documents", "Search indexed documentation", "default", mapOf("Capability" to "Tool", "Name" to "search_docs")),
                    FeatureItem("Prompt:release_notes", "Release notes", "Summarize recent releases", "default", mapOf("Capability" to "Prompt", "Name" to "release_notes")),
                ),
                fields = mapOf(
                    "Server ID" to serverId,
                    "Endpoint" to if (isCalendar) "https://tools.northwind.example/mcp" else "https://docs.northwind.example/mcp",
                    "Authentication type" to if (isCalendar) "oauth" else "bearer",
                    "Authentication status" to "connected",
                    "Authentication mode" to if (isCalendar) "client_secret_post" else "bearer",
                    "OAuth client ID" to if (isCalendar) "demo-calendar-client" else null,
                    "OAuth issuer" to if (isCalendar) "https://auth.northwind.example" else null,
                    "Has client secret" to isCalendar.toString(),
                    "Description" to if (isCalendar) "Create and inspect calendar events" else "Search approved internal documentation",
                    "Secure Web Gateway" to isCalendar.toString(),
                    "Shared OAuth callback" to isCalendar.toString(),
                    "Status" to "healthy",
                    "Last synced" to "2026-12-10T08:30:00Z",
                    "Last successful sync" to "2026-12-10T08:30:00Z",
                    "Tools" to if (isCalendar) "2" else "1",
                    "Prompts" to "1",
                    "Tool overrides JSON" to toolsJson,
                    "Prompt overrides JSON" to if (isCalendar) "[]" else "[]",
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "mcp-portals" -> FeatureContent("MCP portals", listOf(
            FeatureItem("developer-portal", "Developer portal", "mcp.northwind.example", "opt_in", mapOf(
                "Portal ID" to "developer-portal", "Hostname" to "mcp.northwind.example", "Description" to "Approved tools for Northwind developers",
                "Code mode" to "opt_in", "Secure Web Gateway" to "true", "Servers" to "2",
                "Feature route" to "mcp-portal:$accountId:developer-portal",
            )),
            FeatureItem("support-portal", "Support portal", "support-mcp.northwind.example", "off", mapOf(
                "Portal ID" to "support-portal", "Hostname" to "support-mcp.northwind.example", "Description" to "Read-only support tools",
                "Code mode" to "off", "Secure Web Gateway" to "true", "Servers" to "1",
                "Feature route" to "mcp-portal:$accountId:support-portal",
            )),
        ), mapOf("Account ID" to accountId, "Portals" to "2", "Sample data" to "Yes"))
        "mcp-portal" -> {
            val portalId = routeParts.getOrNull(2) ?: "developer-portal"
            val isDeveloper = portalId == "developer-portal"
            val attachedServers = if (isDeveloper) listOf(
                Triple("calendar-mcp", "Calendar tools", "https://tools.northwind.example/mcp"),
                Triple("internal-docs", "Internal documentation", "https://docs.northwind.example/mcp"),
            ) else listOf(Triple("internal-docs", "Internal documentation", "https://docs.northwind.example/mcp"))
            FeatureContent(
                if (isDeveloper) "Developer portal" else "Support portal",
                items = attachedServers.mapIndexed { index, (serverId, name, endpoint) ->
                    FeatureItem(serverId, name, endpoint, "connected", mapOf(
                        "Server ID" to serverId,
                        "Endpoint" to endpoint,
                        "Authentication type" to if (serverId == "calendar-mcp") "oauth" else "bearer",
                        "Authentication status" to "connected",
                        "Authentication mode" to if (serverId == "calendar-mcp") "client_secret_post" else "bearer",
                        "On behalf" to (serverId == "calendar-mcp").toString(),
                        "Default disabled" to (index > 0).toString(),
                        "Tools" to if (serverId == "calendar-mcp") "2" else "1",
                        "Prompts" to "1",
                        "Portal tool overrides JSON" to if (serverId == "calendar-mcp") "[{\"name\":\"create_event\",\"enabled\":true,\"alias\":\"schedule_event\"}]" else "[]",
                        "Portal prompt overrides JSON" to "[]",
                        "Feature route" to "mcp-portal-server:$accountId:$portalId:$serverId",
                    ))
                },
                fields = mapOf(
                    "Portal ID" to portalId,
                    "Hostname" to if (isDeveloper) "mcp.northwind.example" else "support-mcp.northwind.example",
                    "Description" to if (isDeveloper) "Approved tools for Northwind developers" else "Read-only support tools",
                    "Code mode" to if (isDeveloper) "opt_in" else "off",
                    "Secure Web Gateway" to "true",
                    "Servers" to attachedServers.size.toString(),
                    "Servers JSON" to attachedServers.mapIndexed { index, (serverId, _, _) ->
                        "{\"server_id\":\"$serverId\",\"on_behalf\":${serverId == "calendar-mcp"},\"default_disabled\":${index > 0}}"
                    }.joinToString(prefix = "[", postfix = "]"),
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "mcp-portal-server" -> {
            val portalId = routeParts.getOrNull(2) ?: "developer-portal"
            val serverId = routeParts.getOrNull(3) ?: "calendar-mcp"
            val isCalendar = serverId == "calendar-mcp"
            FeatureContent(
                if (isCalendar) "Calendar tools" else "Internal documentation",
                items = if (isCalendar) listOf(
                    FeatureItem("Tool:create_event", "Create event", "Create a calendar event", "enabled", mapOf("Capability" to "Tool", "Name" to "create_event", "Enabled" to "true")),
                    FeatureItem("Tool:list_events", "List events", "List upcoming calendar events", "default", mapOf("Capability" to "Tool", "Name" to "list_events")),
                    FeatureItem("Prompt:weekly_agenda", "Weekly agenda", "Summarize the upcoming week", "default", mapOf("Capability" to "Prompt", "Name" to "weekly_agenda")),
                ) else listOf(
                    FeatureItem("Tool:search_docs", "Search documents", "Search indexed documentation", "default", mapOf("Capability" to "Tool", "Name" to "search_docs")),
                ),
                fields = mapOf(
                    "Portal ID" to portalId,
                    "Portal" to if (portalId == "developer-portal") "Developer portal" else "Support portal",
                    "Server ID" to serverId,
                    "Endpoint" to if (isCalendar) "https://tools.northwind.example/mcp" else "https://docs.northwind.example/mcp",
                    "Authentication type" to if (isCalendar) "oauth" else "bearer",
                    "Authentication status" to "connected",
                    "Authentication mode" to if (isCalendar) "client_secret_post" else "bearer",
                    "On behalf" to isCalendar.toString(),
                    "Default disabled" to (!isCalendar).toString(),
                    "Tools" to if (isCalendar) "2" else "1",
                    "Prompts" to if (isCalendar) "1" else "0",
                    "Portal tool overrides JSON" to if (isCalendar) "[{\"name\":\"create_event\",\"enabled\":true,\"alias\":\"schedule_event\"}]" else "[]",
                    "Portal prompt overrides JSON" to "[]",
                    "Effective OAuth redirect URI" to if (isCalendar) "https://mcp.northwind.example/oauth/callback" else null,
                    "Redirect URI source" to if (isCalendar) "shared" else null,
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "access-short-lived-cas" -> FeatureContent("Short-lived Access CAs", listOf(
            FeatureItem("ca-app-portal", "Certificate authority ca-app-p…", "Application · aud-portal-ex…", "configured", mapOf(
                "CA ID" to "ca-app-portal", "Application audience" to "aud-portal-example",
                "Public key" to "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIDemoOnly infraops-demo",
            )),
        ), mapOf("Account ID" to accountId, "Certificate authorities" to "1", "Sample data" to "Yes"))
        "access-policies" -> FeatureContent("Reusable Access policies", listOf(
            FeatureItem("policy-approved-devices", "Approved devices", "1 include · 0 exclude · 1 require", "allow", mapOf(
                "Policy ID" to "policy-approved-devices", "Decision" to "allow", "Precedence" to "10",
                "Include rules" to "1", "Exclude rules" to "0", "Require rules" to "1",
                "Include rules JSON" to "[{\"email_domain\":{\"domain\":\"northwind.example\"}}]", "Exclude rules JSON" to "[]",
                "Require rules JSON" to "[{\"device_posture\":{\"integration_uid\":\"posture-disk\"}}]",
                "Include rules input" to "domain:northwind.example", "Exclude rules input" to "", "Require rules input" to "device_posture:posture-disk",
                "Advanced settings JSON" to "{}",
            )),
            FeatureItem("policy-vpn-required", "VPN required", "2 include · 0 exclude · 1 require", "allow", mapOf(
                "Policy ID" to "policy-vpn-required", "Decision" to "allow", "Precedence" to "20",
                "Include rules" to "2", "Exclude rules" to "0", "Require rules" to "1",
                "Include rules JSON" to "[{\"email_domain\":{\"domain\":\"northwind.example\"}},{\"email_domain\":{\"domain\":\"contractor.example\"}}]", "Exclude rules JSON" to "[]",
                "Require rules JSON" to "[{\"auth_method\":{\"auth_method\":\"mfa\"}}]",
                "Include rules input" to "domain:northwind.example; domain:contractor.example", "Exclude rules input" to "",
                "Require rules input" to "auth_method:mfa", "Advanced settings JSON" to "{}",
            )),
        ), mapOf("Account ID" to accountId, "Policies" to "2", "Sample data" to "Yes"))
        "access-groups" -> FeatureContent("Access groups", listOf(
            FeatureItem("group-engineering", "Engineering", "2 include · 1 exclude · 1 require", "active", mapOf(
                "Group ID" to "group-engineering", "Include rules" to "2", "Exclude rules" to "1", "Require rules" to "1",
                "Include rules JSON" to "[{\"email_domain\":{\"domain\":\"northwind.example\"}},{\"email\":{\"email\":\"contractor@northwind.example\"}}]",
                "Exclude rules JSON" to "[{\"email\":{\"email\":\"former@northwind.example\"}}]", "Require rules JSON" to "[{\"geo\":{\"country_code\":\"ID\"}},{\"geo\":{\"country_code\":\"SG\"}}]",
                "Include rules input" to "domain:northwind.example; email:contractor@northwind.example", "Exclude rules input" to "email:former@northwind.example",
                "Require rules input" to "country:ID; country:SG",
            )),
        ), mapOf("Account ID" to accountId, "Groups" to "1", "Sample data" to "Yes"))
        "identity-providers" -> FeatureContent("Identity providers", listOf(
            FeatureItem("idp-google", "Google Workspace", "google", "configured", mapOf(
                "Provider ID" to "idp-google", "Type" to "google", "Read only" to "false", "SCIM enabled" to "true",
                "Feature route" to "identity-provider:$accountId:idp-google",
            )),
            FeatureItem("idp-okta", "Okta", "okta", "configured", mapOf(
                "Provider ID" to "idp-okta", "Type" to "okta", "Read only" to "false", "SCIM enabled" to "false",
                "Feature route" to "identity-provider:$accountId:idp-okta",
            )),
        ), mapOf("Account ID" to accountId, "Providers" to "2", "Sample data" to "Yes"))
        "identity-provider" -> FeatureContent("Google Workspace", fields = mapOf(
            "Provider ID" to providerId, "Type" to "google", "Read only" to "false", "SCIM enabled" to "true",
            "SCIM user endpoint" to "Connected", "SCIM group endpoint" to "Connected", "SCIM last sync" to "2026-12-09T10:42:00Z",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "access-users" -> FeatureContent("Access users", listOf(
            FeatureItem("user-ada", "Ada Lovelace", "ada@northwind.example", "active", mapOf(
                "User ID" to "user-ada", "Email" to "ada@northwind.example", "Name" to "Ada Lovelace", "Created" to "2026-10-13T04:20:00Z",
                "Seat UID" to "seat-ada", "Access seat enabled" to "true", "Gateway seat enabled" to "true", "Seats" to "Access + Gateway",
                "Feature route" to "access-user:$accountId:user-ada",
            )),
            FeatureItem("user-grace", "Grace Hopper", "grace@northwind.example", "active", mapOf(
                "User ID" to "user-grace", "Email" to "grace@northwind.example", "Name" to "Grace Hopper", "Created" to "2026-11-02T09:10:00Z",
                "Seat UID" to "seat-grace", "Access seat enabled" to "true", "Gateway seat enabled" to "false", "Seats" to "Access only",
                "Feature route" to "access-user:$accountId:user-grace",
            )),
        ), mapOf("Account ID" to accountId, "Users" to "2", "Sample data" to "Yes"))
        "access-user-session" -> {
            val nonce = routeParts.getOrNull(3).orEmpty()
            val app = if (nonce.endsWith("2")) "Operations console" else "Customer portal"
            FeatureContent("$app session", fields = mapOf(
                "Email" to accessUserEmail,
                "Status" to "Active",
                "Application" to app,
                "Application hostname" to if (app == "Customer portal") "portal.northwind.example" else "ops.northwind.example",
                "Identity provider" to "google",
                "IP address" to "203.0.113.42",
                "Authentication status" to "authenticated",
                "Device posture" to "2 checks",
                "WARP device" to "No",
                "Gateway connection" to "Yes",
                "Account ID" to accountId,
                "Sample data" to "Yes",
            ))
        }
        "access-user" -> FeatureContent(accessUserName, listOf(
            FeatureItem("session-$accessUserKey-1", "Customer portal", "Browser · expires in 2h", "active", mapOf(
                "Application" to "Customer portal", "Application hostname" to "portal.northwind.example", "Device" to "Browser",
                "Feature route" to "access-user-session:$accountId:$accessUserId:session-$accessUserKey-1",
            )),
            FeatureItem("session-$accessUserKey-2", "Operations console", "Desktop · expires in 20m", "active", mapOf(
                "Application" to "Operations console", "Application hostname" to "ops.northwind.example", "Device" to "Desktop",
                "Feature route" to "access-user-session:$accountId:$accessUserId:session-$accessUserKey-2",
            )),
            FeatureItem("failed-$accessUserKey-1", "Failed sign-in", "Operations console · 2026-12-09 12:04 UTC", "failed", mapOf(
                "Application" to "Operations console", "Attempted at" to "2026-12-09 12:04 UTC",
            )),
            FeatureItem("authenticator-$accessUserKey-macbook", "MacBook Pro", "Passkey", "passkey", mapOf(
                "Authenticator ID" to "authenticator-$accessUserKey-macbook", "Added" to "2026-11-18 09:30 UTC", "Last used" to "2026-12-09 12:19 UTC",
            )),
            FeatureItem("authenticator-$accessUserKey-iphone", "iPhone", "Passkey", "passkey", mapOf(
                "Authenticator ID" to "authenticator-$accessUserKey-iphone", "Added" to "2026-10-22 07:10 UTC", "Last used" to "2026-12-08 18:02 UTC",
            )),
        ), mapOf(
            "User ID" to accessUserId,
            "Email" to accessUserEmail,
            "Name" to accessUserName,
            "Created" to if (accessUserId == "user-grace") "2026-11-02T09:10:00Z" else "2026-10-13T04:20:00Z",
            "Seat UID" to seatUid,
            "Access seat enabled" to accessSeat.toString(),
            "Gateway seat enabled" to gatewaySeat.toString(),
            "Seats" to demoAccessSeatSummary(accessSeat, gatewaySeat),
            "Last seen identity" to accessUserEmail,
            "Identity provider" to "google",
            "Last seen IP" to "203.0.113.42",
            "Active sessions" to "2",
            "Failed sign-ins" to "1",
            "Passkeys" to "2",
            "Account ID" to accountId,
            "Sample data" to "Yes",
        ))
        "access-logs" -> FeatureContent("Access requests", listOf(
            FeatureItem("cf-ray-a1", "ada@northwind.example", "portal.northwind.example · 2026-12-09 12:19 UTC", "allowed", mapOf("Identity" to "ada@northwind.example", "Application" to "portal.northwind.example", "Decision" to "allowed", "Country" to "ID", "IP address" to "203.0.113.42", "Ray ID" to "cf-ray-a1", "Time" to "2026-12-09T12:19:00Z")),
            FeatureItem("cf-ray-b2", "grace@northwind.example", "ops.northwind.example · 2026-12-09 12:04 UTC", "denied", mapOf("Identity" to "grace@northwind.example", "Application" to "ops.northwind.example", "Decision" to "denied", "Country" to "SG", "IP address" to "198.51.100.27", "Ray ID" to "cf-ray-b2", "Time" to "2026-12-09T12:04:00Z")),
        ), mapOf("Account ID" to accountId, "Recent requests" to "2", "Window" to "Latest 100", "Sample data" to "Yes"))
        "scim-users" -> FeatureContent("SCIM users", listOf(
            FeatureItem("scim-user-ada", "Ada Lovelace", "ada@northwind.example", "true", mapOf("Email" to "ada@northwind.example", "External ID" to "ada-01", "Active" to "true", "Identity provider" to providerId, "Resource type" to "users")),
            FeatureItem("scim-user-grace", "Grace Hopper", "grace@northwind.example", "true", mapOf("Email" to "grace@northwind.example", "External ID" to "grace-02", "Active" to "true", "Identity provider" to providerId, "Resource type" to "users")),
        ), mapOf("Identity provider" to providerId, "Resources" to "2", "Account ID" to accountId, "Sample data" to "Yes"))
        "scim-groups" -> FeatureContent("SCIM groups", listOf(
            FeatureItem("scim-group-engineering", "Engineering", "engineering", "active", mapOf("External ID" to "engineering", "Identity provider" to providerId, "Resource type" to "groups")),
            FeatureItem("scim-group-support", "Support", "support", "active", mapOf("External ID" to "support", "Identity provider" to providerId, "Resource type" to "groups")),
        ), mapOf("Identity provider" to providerId, "Resources" to "2", "Account ID" to accountId, "Sample data" to "Yes"))
        "scim-logs" -> FeatureContent("SCIM sync activity", listOf(
            FeatureItem("scim-log-1", "ada@northwind.example", "PATCH · USER · SUCCESS · 2026-12-09T10:42:00Z", "SUCCESS", mapOf("Resource type" to "USER", "User" to "ada@northwind.example", "Method" to "PATCH", "Status" to "SUCCESS", "Time" to "2026-12-09T10:42:00Z")),
            FeatureItem("scim-log-2", "Engineering", "PUT · GROUP · FAILURE · 2026-12-09T10:40:00Z", "FAILURE", mapOf("Resource type" to "GROUP", "Group" to "Engineering", "Method" to "PUT", "Status" to "FAILURE", "Time" to "2026-12-09T10:40:00Z")),
        ), mapOf("Identity provider" to providerId, "Recent updates" to "2", "Window" to "Latest 100", "Sample data" to "Yes"))
        "service-tokens" -> FeatureContent("Service tokens", listOf(
            FeatureItem("token-ci", "CI deployer", "Client ID · cf-client-001", "active", mapOf("Token ID" to "token-ci", "Client ID" to "cf-client-001", "Duration" to "8760h", "Expires" to "2027-10-01T00:00:00Z", "Enabled" to "true")),
        ), mapOf("Account ID" to accountId, "Tokens" to "1", "Sample data" to "Yes"))
        "device-posture" -> FeatureContent("Device posture rules", listOf(
            FeatureItem("posture-disk", "Disk encryption", "disk encryption", "disk_encryption", mapOf("Rule ID" to "posture-disk", "Type" to "disk_encryption", "Description" to "Require full disk encryption", "Expiration" to "12h", "Input JSON" to "{\"check_disks\":true}", "Match JSON" to "[]")),
        ), mapOf("Account ID" to accountId, "Rules" to "1", "Sample data" to "Yes"))
        "posture-integrations" -> FeatureContent("Posture integrations", listOf(
            FeatureItem("posture-intune", "Microsoft Intune", "intune", "intune", mapOf("Integration ID" to "posture-intune", "Type" to "intune", "Interval" to "10m")),
        ), mapOf("Account ID" to accountId, "Integrations" to "1", "Sample data" to "Yes"))
        "organization" -> FeatureContent("Zero Trust organization", fields = mapOf(
            "Organization name" to "northwind", "Authentication domain" to "northwind.cloudflareaccess.com", "Session duration" to "24h",
            "Warp session duration" to "24h", "MFA for all apps" to "true", "Service token authentication" to "false",
            "MFA methods" to "Authenticator app, Biometrics", "MFA session" to "8h", "IdP MFA skip window" to "4h",
            "MFA requirements" to "Configured",
            "Required FIDO2 AAGUID" to "2fc0579f-8113-47ea-b116-bb5a8db9202a",
            "Supported FIDO2 AAGUID options" to "[{\"aaguid\":\"2fc0579f-8113-47ea-b116-bb5a8db9202a\",\"name\":\"YubiKey 5 NFC\"},{\"aaguid\":\"fcb1bcb4-f370-078c-6993-bc24d0ae3fbe\",\"name\":\"Ledger Nano X FIDO2 Authenticator\"}]",
            "PIV PIN policy" to "Every use", "PIV FIPS device" to "Required", "PIV SSH key types" to "RSA, ECDSA",
            "PIV SSH key sizes" to "2048, 3072", "PIV touch policy" to "Cached for 15 seconds", "PIV requirements" to "Configured",
            "End-user app creation disabled" to "true", "Deny unmatched requests" to "true", "WARP authentication allowed" to "true",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "organization-doh" -> FeatureContent("Organization DNS over HTTPS", fields = mapOf(
            "DoH JWT duration" to "800h", "Service token ID" to "demo-service-token",
            "Edit payload JSON" to "{\"doh_jwt_duration\":\"800h\",\"service_token_id\":\"demo-service-token\"}",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "organization-trust-settings" -> FeatureContent("Access trust settings", fields = mapOf(
            "Grant trust to all accounts in org" to "false", "Trusting accounts" to "acct-contoso",
            "Edit payload JSON" to "{\"grant_trust_to_all_accounts_in_org\":false,\"trusting_accounts\":[\"acct-contoso\"]}",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "gateway-policies" -> FeatureContent("Gateway policies", listOf(
            FeatureItem("gateway-block-malware", "Block malware domains", "dns · block · enabled · expires 2026-12-10 00:00 UTC", "enabled", mapOf("Rule ID" to "gateway-block-malware", "Name" to "Block malware domains", "Action" to "block", "Traffic" to "dns.fqdn in \$threat_feed", "Enabled" to "true", "Precedence" to "1", "Description" to "Block known malicious hosts", "Expires at" to "2026-12-10T00:00:00Z", "Default duration" to "24h", "Has default expiration" to "true")),
        ), mapOf("Account ID" to accountId, "Policies" to "1", "Sample data" to "Yes"))
        "gateway-lists" -> FeatureContent("Gateway lists", listOf(
            FeatureItem("gateway-threat-domains", "Threat domains", "3 entries", "DOMAIN", mapOf(
                "Description" to "Known malicious hostnames", "Feature route" to "gateway-list:$accountId:gateway-threat-domains",
            )),
            FeatureItem("gateway-office-ips", "Office IP addresses", "2 entries", "IP", mapOf(
                "Description" to "Trusted office egress addresses", "Feature route" to "gateway-list:$accountId:gateway-office-ips",
            )),
        ), mapOf("Account ID" to accountId, "Lists" to "2", "Sample data" to "Yes"))
        "gateway-list" -> {
            val listId = routeParts.getOrNull(2) ?: "gateway-threat-domains"
            val isIpList = listId == "gateway-office-ips"
            val values = if (isIpList) listOf("203.0.113.10", "198.51.100.24") else listOf("malware.northwind.example", "phishing.contoso.example", "dropper.example")
            FeatureContent(
                if (isIpList) "Office IP addresses" else "Threat domains",
                items = values.map { value -> FeatureItem(value, value) },
                fields = mapOf(
                    "List ID" to listId,
                    "Type" to if (isIpList) "IP" else "DOMAIN",
                    "Entries" to values.size.toString(),
                    "Description" to if (isIpList) "Trusted office egress addresses" else "Known malicious hostnames",
                    "Updated" to "2026-12-09T10:42:00Z",
                    "Account ID" to accountId,
                    "Sample data" to "Yes",
                ),
            )
        }
        "tunnels" -> FeatureContent("Cloudflare Tunnels", listOf(
            FeatureItem("tunnel-northwind", "northwind-private", "Healthy · 2 connectors", "healthy", mapOf("Tunnel ID" to "tunnel-northwind", "Status" to "healthy", "Feature route" to "tunnel:$accountId:tunnel-northwind")),
        ), mapOf("Account ID" to accountId, "Tunnels" to "1", "Sample data" to "Yes"))
        "tunnel" -> FeatureContent("northwind-private", listOf(
            FeatureItem("connector-1", "Connector iad01", "Healthy · 2 connections", "healthy", mapOf("Connector ID" to "connector-1", "Location" to "iad01")),
            FeatureItem("connector-2", "Connector sin01", "Healthy · 2 connections", "healthy", mapOf("Connector ID" to "connector-2", "Location" to "sin01")),
        ), mapOf("Tunnel ID" to (routeParts.getOrNull(2) ?: "tunnel-northwind"), "Status" to "healthy", "Type" to "cfd_tunnel", "Configuration source" to "cloudflare", "Ingress rules" to "2", "Configuration JSON" to "{\"ingress\":[{\"hostname\":\"private.northwind.example\",\"service\":\"http://localhost:8080\"},{\"service\":\"http_status:404\"}]}", "Account ID" to accountId, "Sample data" to "Yes"))
        "access-management" -> zeroTrustManagementDemo(accountId, gateway = false)
        "gateway-management" -> zeroTrustManagementDemo(accountId, gateway = true)
        "access-policy-tests" -> FeatureContent("Access policy tester", fields = mapOf(
            "Account ID" to accountId,
            "Reusable policies" to "1",
            "Reusable policy options" to "[{\"id\":\"policy-vpn-required\",\"name\":\"VPN required\"}]",
            "Sample data" to "Yes",
        ))
        "access-policy-test" -> FeatureContent("Policy test result", listOf(
            FeatureItem("policy-staff", "Northwind staff", "Allowed", "allow", mapOf("Decision" to "allow", "Matched rule" to "Northwind staff")),
            FeatureItem("policy-contractors", "Contractors", "Denied", "deny", mapOf("Decision" to "deny", "Matched rule" to "No matching include rule")),
        ), mapOf("Test ID" to (routeParts.getOrNull(2) ?: "demo-test"), "Status" to "complete", "Sample data" to "Yes"))
        "access-policy-test-users" -> FeatureContent("Policy test users", listOf(
            FeatureItem("ada@northwind.example", "Ada Lovelace", "Allowed", "allow"),
            FeatureItem("grace@northwind.example", "Grace Hopper", "Denied", "deny"),
        ), mapOf("Test ID" to (routeParts.getOrNull(2) ?: "demo-test"), "Users" to "2", "Sample data" to "Yes"))
        "access-population-users" -> FeatureContent("Population members", listOf(
            FeatureItem("person-ada", "Ada Lovelace", "ada@northwind.example", "true", mapOf("Population ID" to (routeParts.getOrNull(2) ?: "population-engineering"), "Edit payload JSON" to "{\"userName\":\"ada@northwind.example\",\"active\":true}", "Feature route" to "access-population-user:$accountId:${routeParts.getOrNull(2) ?: "population-engineering"}:person-ada")),
            FeatureItem("person-grace", "Grace Hopper", "grace@northwind.example", "true", mapOf("Population ID" to (routeParts.getOrNull(2) ?: "population-engineering"), "Edit payload JSON" to "{\"userName\":\"grace@northwind.example\",\"active\":true}", "Feature route" to "access-population-user:$accountId:${routeParts.getOrNull(2) ?: "population-engineering"}:person-grace")),
        ), mapOf("Account ID" to accountId, "Population ID" to (routeParts.getOrNull(2) ?: "population-engineering"), "Members" to "2", "Sample data" to "Yes"))
        "access-population-user" -> FeatureContent("Ada Lovelace", fields = mapOf("Email" to "ada@northwind.example", "Active" to "true", "Population ID" to (routeParts.getOrNull(2) ?: "population-engineering"), "Edit payload JSON" to "{\"userName\":\"ada@northwind.example\",\"active\":true}", "Sample data" to "Yes"))
        "access-keys" -> FeatureContent("Access signing keys", fields = mapOf("Key rotation interval days" to "90", "Last rotated" to "2026-11-14T10:00:00Z", "Account ID" to accountId, "Sample data" to "Yes"))
        "access-certificate-settings" -> FeatureContent(
            "mTLS hostname settings",
            items = listOf(
                FeatureItem("admin.northwind.example", "admin.northwind.example", "China network · Forwarding", fields = mapOf("China network" to "true", "Client certificate forwarding" to "true")),
                FeatureItem("partners.northwind.example", "partners.northwind.example", "Standard validation", fields = mapOf("China network" to "false", "Client certificate forwarding" to "false")),
            ),
            fields = mapOf(
                "Hostnames" to "2", "China network requests" to "1", "Client certificate forwarding" to "1",
                "Edit payload JSON" to "[{\"hostname\":\"admin.northwind.example\",\"china_network\":true,\"client_certificate_forwarding\":true},{\"hostname\":\"partners.northwind.example\",\"china_network\":false,\"client_certificate_forwarding\":false}]",
                "Account ID" to accountId, "Sample data" to "Yes",
            ),
        )
        "access-saml-certificates" -> FeatureContent("SAML certificates", listOf(FeatureItem("saml-current", "Current SAML certificate", "Expires 2027-06-01", "active", mapOf("Feature route" to "access-saml-certificate:$accountId:saml-current", "Status" to "active"))), mapOf("Account ID" to accountId, "Certificate sets" to "1", "Sample data" to "Yes"))
        "access-saml-certificate" -> FeatureContent("Current SAML certificate", fields = mapOf("Status" to "active", "Expires at" to "2027-06-01", "Certificate set ID" to (routeParts.getOrNull(2) ?: "saml-current"), "Account ID" to accountId, "Sample data" to "Yes"))
        "gateway-configuration" -> FeatureContent("Gateway account settings", fields = mapOf("Default account status" to "enabled", "Edit payload JSON" to "{\"proxy_enabled\":true}", "Account ID" to accountId, "Sample data" to "Yes"))
        "gateway-ssh-settings" -> FeatureContent("Gateway SSH audit settings", fields = mapOf(
            "Public key" to "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIDemoOnly infraops-demo",
            "Edit payload JSON" to "{\"public_key\":\"ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIDemoOnly infraops-demo\"}",
            "Account ID" to accountId, "Sample data" to "Yes",
        ))
        "gateway-logging" -> FeatureContent("Gateway logging", fields = mapOf("Log DNS queries" to "true", "Edit payload JSON" to "{\"redact_pii\":true,\"log_all\":true}", "Account ID" to accountId, "Sample data" to "Yes"))
        in setOf("access-bookmarks", "access-bookmark", "access-custom-pages", "access-custom-page", "access-certificates", "access-certificate", "access-federation-grants", "access-federation-grant", "access-tags", "access-tag", "access-populations", "access-population", "access-gateway-ca", "access-gateway-ca-certificate", "gateway-locations", "gateway-location", "gateway-profiles", "gateway-profile", "gateway-pacfiles", "gateway-pacfile", "gateway-proxy-endpoints", "gateway-proxy-endpoint", "gateway-certificates", "gateway-certificate", "gateway-operations", "gateway-operation") -> zeroTrustResourceDemo(feature, accountId, routeParts)
        "accounts" -> FeatureContent("Accounts and zones", listOf(
            FeatureItem("zone-1", "northwind.example", "Northwind Studio", "active"),
            FeatureItem("zone-2", "example.net", "Northwind Studio", "active"),
            FeatureItem("zone-3", "contoso.example", "Contoso", "active"),
        ))
        "dns" -> FeatureContent("DNS records", listOf(
            FeatureItem("dns-1", "A · @", "203.0.113.10 · proxied", "proxied"),
            FeatureItem("dns-2", "CNAME · www", "northwind.example · proxied", "proxied"),
            FeatureItem("dns-3", "MX · @", "mail.example.net · priority 10", "DNS only"),
        ))
        "security" -> FeatureContent("Security and settings", listOf(
            FeatureItem("waf-1", "Managed challenge", "Known malicious traffic", "enabled"),
            FeatureItem("ssl", "SSL mode", "Full (strict)", "active"),
            FeatureItem("dev", "Development mode", "Expires in 2 hours", "enabled"),
        ))
        "analytics" -> {
            val requests = listOf(
                31_000L, 34_000L, 36_000L, 39_000L, 42_000L, 47_000L, 51_000L, 55_000L,
                61_000L, 63_000L, 59_000L, 56_000L, 52_000L, 50_000L, 48_000L, 46_000L,
                49_000L, 54_000L, 62_000L, 70_000L, 75_000L, 68_000L, 55_000L, 77_000L,
            )
            val samples = requests.mapIndexed { index, count ->
                val timestamp = "2026-12-08T${index.toString().padStart(2, '0')}:00:00Z"
                val bandwidth = count * 35_809L
                val pageViews = (count * .74).toLong()
                val threats = 9L + index % 20 + if (index == 18) 5 else 0
                val visitors = 3_000L + index * 350L
                FeatureItem(
                    id = "analytics:period:$timestamp",
                    title = timestamp,
                    subtitle = "$count requests · ${bandwidth / 1_048_576} MiB · $pageViews page views · $threats threats · $visitors visitors",
                    fields = mapOf(
                        "Reporting interval" to "Hourly", "Traffic timestamp" to timestamp,
                        "Traffic requests" to count.toString(), "Traffic bytes" to bandwidth.toString(), "Traffic page views" to pageViews.toString(),
                        "Traffic threats" to threats.toString(), "Traffic visitors" to visitors.toString(),
                    ),
                )
            }
            FeatureContent(
                "Analytics · northwind.example",
                items = samples + listOf(
                    FeatureItem("analytics:country:US", "Country · United States", "512,000 requests", fields = mapOf("Dimension" to "Country", "Requests" to "512000", "Threats" to "201", "Bandwidth" to "18.4 GiB")),
                    FeatureItem("analytics:http-status:200", "HTTP status · 200", "1,247,000 requests", fields = mapOf("Dimension" to "HTTP status", "Requests" to "1247000")),
                    FeatureItem("analytics:browser:Chrome", "Browser · Chrome", "611,000 page views", fields = mapOf("Dimension" to "Browser", "Page views" to "611000")),
                ),
                fields = mapOf(
                    "Zone" to "northwind.example", "Period" to "Last 24 hours", "Requests" to "1.28M",
                    "Bandwidth" to "42.7 GiB", "Threats" to "417", "Page views" to "945k",
                    "Unique visitors (busiest interval)" to "11.1k", "Cached requests" to "823k", "Cache hit ratio" to "64.3%",
                ),
            )
        }
        else -> FeatureContent("Accounts and zones", fields = mapOf("Zones" to "4", "Sample data" to "Yes"))
        }
    }

    private fun zeroTrustManagementDemo(accountId: String, gateway: Boolean): FeatureContent {
        val sections = if (gateway) listOf(
            Triple("gateway-locations", "Locations", "DNS and network locations"),
            Triple("gateway-profiles", "Profiles", "Client policy profiles"),
            Triple("gateway-ssh-settings", "SSH audit settings", "Public key and audit seed"),
            Triple("gateway-logging", "Logging", "Gateway activity log settings"),
            Triple("gateway-pacfiles", "PAC files", "Proxy auto-configuration files"),
            Triple("gateway-proxy-endpoints", "Proxy endpoints", "IP and identity proxy entry points"),
            Triple("gateway-certificates", "Certificates", "Gateway TLS certificates"),
            Triple("gateway-configuration", "Account settings", "Gateway defaults and configuration"),
            Triple("gateway-operations", "Operations", "Recent asynchronous Gateway jobs"),
        ) else listOf(
            Triple("access-bookmarks", "Bookmarks", "Legacy app launcher shortcuts"),
            Triple("access-short-lived-cas", "Short-lived CAs", "SSH certificates for Access applications"),
            Triple("access-custom-pages", "Custom pages", "Access denied and login pages"),
            Triple("access-certificates", "mTLS certificates", "Client certificate authentication"),
            Triple("access-certificate-settings", "Certificate settings", "mTLS validation defaults"),
            Triple("access-federation-grants", "Federation grants", "Share identity providers across accounts"),
            Triple("organization-doh", "Organization DoH", "DNS over HTTPS authentication settings"),
            Triple("organization-trust-settings", "Trust settings", "Cross-account Access trust"),
            Triple("access-tags", "Tags", "Labels used by Access applications"),
            Triple("access-populations", "User populations", "Manage groups of end users"),
            Triple("access-policy-tests", "Policy tester", "Preview allow and deny decisions"),
            Triple("access-keys", "Signing keys", "Access JWT verification keys"),
            Triple("access-saml-certificates", "SAML certificates", "Encryption certificates for SAML apps"),
            Triple("access-gateway-ca", "SSH certificate authorities", "Manage Access SSH trust roots"),
        )
        return FeatureContent(
            title = if (gateway) "Gateway configuration" else "Access administration",
            fields = mapOf("Account ID" to accountId, "Sample data" to "Yes"),
            items = sections.map { (id, name, subtitle) -> FeatureItem(id, name, subtitle, fields = mapOf("Feature route" to "$id:$accountId")) },
        )
    }

    private fun zeroTrustResourceDemo(feature: String, accountId: String, routeParts: List<String>): FeatureContent {
        val resources = mapOf(
            "access-bookmarks" to Triple("access-bookmark", "Access bookmarks", "Admin portal"),
            "access-custom-pages" to Triple("access-custom-page", "Custom pages", "Access denied"),
            "access-certificates" to Triple("access-certificate", "mTLS certificates", "Partner client"),
            "access-federation-grants" to Triple("access-federation-grant", "Federation grants", "Google Workspace"),
            "access-tags" to Triple("access-tag", "Access tags", "Engineering"),
            "access-populations" to Triple("access-population", "User populations", "Engineering"),
            "access-gateway-ca" to Triple("access-gateway-ca-certificate", "SSH certificate authorities", "Northwind SSH CA"),
            "gateway-locations" to Triple("gateway-location", "Gateway locations", "Jakarta office"),
            "gateway-profiles" to Triple("gateway-profile", "Gateway profiles", "Managed devices"),
            "gateway-pacfiles" to Triple("gateway-pacfile", "PAC files", "Default routing"),
            "gateway-proxy-endpoints" to Triple("gateway-proxy-endpoint", "Proxy endpoints", "Primary proxy"),
            "gateway-certificates" to Triple("gateway-certificate", "Gateway certificates", "Primary TLS certificate"),
            "gateway-operations" to Triple("gateway-operation", "Gateway operations", "Refresh rules"),
        )
        val collection = resources[feature]
        val detail = resources.values.firstOrNull { it.first == feature }
        val info = collection ?: detail ?: return FeatureContent("Zero Trust resource", fields = mapOf("Sample data" to "Yes"))
        val id = when (feature) {
            "access-custom-pages" -> "page-denied"
            "access-certificates" -> "cert-client"
            "access-federation-grants" -> "grant-google"
            "access-tags" -> "Engineering"
            "access-populations" -> "population-engineering"
            "access-gateway-ca" -> "ssh-ca-northwind"
            "gateway-locations" -> "location-jakarta"
            "gateway-profiles" -> "profile-managed"
            "gateway-pacfiles" -> "pac-default"
            "gateway-proxy-endpoints" -> "proxy-primary"
            "gateway-certificates" -> "cert-gateway"
            "gateway-operations" -> "operation-refresh"
            else -> "bookmark-admin"
        }
        val json = when (feature) {
            "access-bookmarks", "access-bookmark" -> "{\"name\":\"Admin portal\",\"domain\":\"admin.northwind.example\",\"type\":\"bookmark\"}"
            "access-custom-pages", "access-custom-page" -> "{\"name\":\"Access denied\",\"type\":\"forbidden\",\"custom_html\":\"<html><body>Access denied</body></html>\"}"
            "access-certificates", "access-certificate" -> "{\"name\":\"Partner client\",\"associated_hostnames\":[\"partners.northwind.example\"]}"
            "access-federation-grants", "access-federation-grant" -> "{\"idp_id\":\"a79de439-0e7f-4ebb-8a02-222222222222\"}"
            "access-tags", "access-tag" -> "{\"name\":\"Engineering\"}"
            "access-populations", "access-population" -> "{\"name\":\"Engineering\"}"
            "gateway-locations", "gateway-location" -> "{\"name\":\"Jakarta office\",\"networks\":[]}"
            "gateway-profiles", "gateway-profile" -> "{\"name\":\"Managed devices\",\"description\":\"Company managed endpoints\"}"
            "gateway-pacfiles", "gateway-pacfile" -> "{\"name\":\"Default routing\",\"contents\":\"function FindProxyForURL(url, host) { return 'DIRECT'; }\"}"
            "gateway-proxy-endpoints", "gateway-proxy-endpoint" -> "{\"kind\":\"ip\",\"name\":\"Primary proxy\",\"ips\":[]}"
            "gateway-certificates", "gateway-certificate" -> "{\"name\":\"Primary TLS certificate\"}"
            else -> "{}"
        }
        val isDetail = detail != null
        val resourceId = routeParts.getOrNull(2) ?: id
        val itemFields = mapOf(
            "Resource ID" to resourceId,
            "Status" to if (feature == "gateway-certificates" || feature == "gateway-certificate") "active" else "configured",
            "Edit payload JSON" to json,
        ) + if (isDetail) mapOf("Account ID" to accountId) else mapOf("Feature route" to "${info.first}:$accountId:$id")
        return if (isDetail) {
            FeatureContent(info.second.removeSuffix("s"), fields = itemFields + mapOf("Sample data" to "Yes"))
        } else {
            FeatureContent(
                info.second,
                items = listOf(FeatureItem(id, info.third, "Sample configuration", if (feature == "gateway-certificates") "active" else "configured", itemFields)),
                fields = mapOf("Account ID" to accountId, "Items" to "1", "Sample data" to "Yes"),
            )
        }
    }

    private fun hostingDemo(feature: String) = when (feature) {
        "services" -> FeatureContent("Services", listOf(
            FeatureItem("nginx", "nginx", "Web server", "running"),
            FeatureItem("mariadb", "MariaDB", "Database", "stopped"),
            FeatureItem("dovecot", "Dovecot", "Mail", "running"),
        ))
        "domains" -> FeatureContent("Domains", listOf(
            FeatureItem("northwind", "northwind-studio.com", "Hosting account · 18 GB used", "active"),
            FeatureItem("kahve", "kahvezamani.example", "Hosting account · SSL missing", "active"),
            FeatureItem("suspended", "old-shop.example", "Account suspended", "suspended"),
        ))
        "users" -> FeatureContent("Users", listOf(
            FeatureItem("admin", "admin", "Administrator", "active"),
            FeatureItem("editor", "editor", "Website editor", "active"),
        ))
        "email" -> FeatureContent("Email accounts", listOf(
            FeatureItem(
                "info", "info@northwind-studio.com", "northwind-studio.com", "active",
                mapOf("Disk used bytes" to "2254857830", "Quota bytes" to "5368709120"),
            ),
            FeatureItem(
                "sales", "sales@northwind-studio.com", "northwind-studio.com", "active",
                mapOf("Disk used bytes" to "838860800", "Quota bytes" to "1073741824"),
            ),
        ))
        "files" -> FeatureContent("Files", listOf(
            FeatureItem("/httpdocs/index.html", "index.html", "12 KB · modified today", "file"),
            FeatureItem("/httpdocs/assets", "assets", "14 items", "directory"),
            FeatureItem("/backups/site.tar.gz", "site.tar.gz", "1.4 GB", "archive"),
        ))
        "backups" -> FeatureContent("Backups", listOf(
            FeatureItem("backup-1", "Full backup", "Today · 8.4 GB", "complete"),
            FeatureItem("backup-2", "Account backup", "Yesterday · 2.1 GB", "complete"),
        ))
        "tools" -> FeatureContent("Server tools", fields = mapOf("Antivirus" to "Protected", "License" to "Active · 42 days remaining"))
        "terminal" -> FeatureContent("SSH terminal", warning = "A live connection and configured SSH access are required.")
        else -> FeatureContent("Server overview", fields = mapOf("Load" to "0.74 · 0.61 · 0.55", "Memory" to "19.2 / 32 GiB", "Disk" to "213 / 480 GiB"))
    }
}
