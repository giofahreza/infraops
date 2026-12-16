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
import dev.infraops.shared.network.parseEndpoint
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlin.math.round
import kotlinx.serialization.json.put
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

private val PROXMOX_HISTORY_RANGES = listOf("hour", "day", "week", "month")

private data class RrdHistoryResult(
    val items: List<FeatureItem>,
    val unavailableRanges: List<String>,
)

/** Proxmox VE JSON API adapter. Authentication and optional Access headers stay scoped to this profile. */
class ProxmoxAdapter : ProductAdapter {
    override val product: ProductId = ProductId.PROXMOX
    override val features: List<FeatureDefinition> = featuresFor(product)

    override suspend fun verify(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<Verification> = apiResult {
        val client = createClient(profile, credentials)
        try {
            val version = data(client.get<JsonElement>("version")).asObject()
            Verification(
                suggestedName = version.string("version")?.let { "Proxmox $it" } ?: "Proxmox VE",
                normalizedEndpoint = normalizeProxmoxEndpoint(profile.endpoint),
                productVersion = version.string("version"),
            )
        } finally {
            client.close()
        }
    }

    override suspend fun revokeSavedCredential(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<String> = apiResult {
        require(!profile.isDemo) { "Demo credentials cannot be revoked remotely" }
        require(credentials.proxmoxAuthType == CredentialPayload.PROXMOX_AUTH_API_TOKEN) {
            "Only Proxmox API-token credentials can be revoked remotely"
        }
        val tokenId = credentials.apiToken.trim().substringBefore('=')
        val principal = tokenId.substringBefore('!')
        val tokenName = tokenId.substringAfter('!')
        val client = createClient(profile, credentials)
        try {
            client.delete("access/users/${pathSegment(principal)}/token/${pathSegment(tokenName)}")
            "Proxmox API token revoked"
        } finally {
            client.close()
        }
    }

    override suspend fun loadSummary(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<ProductSummary> = apiResult {
        val client = createClient(profile, credentials)
        try {
            val resources = data(client.get<JsonElement>("cluster/resources?type=vm"))
                .asArray().mapNotNull { it.asObjectOrNull() }
            val nodes = data(client.get<JsonElement>("cluster/resources?type=node"))
                .asArray().mapNotNull { it.asObjectOrNull() }
            val storages = data(client.get<JsonElement>("cluster/resources?type=storage"))
                .asArray().mapNotNull { it.asObjectOrNull() }
            val tasks = try {
                data(client.get<JsonElement>("cluster/tasks?limit=100")).asArray().mapNotNull { it.asObjectOrNull() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }

            val onlineNodes = nodes.filter { it.string("status") == "online" }
            val firstNode = onlineNodes.firstOrNull()
            val guests = resources.filter { it.string("type") == "qemu" || it.string("type") == "lxc" }
            val running = guests.count { it.string("status") == "running" && it.long("template") != 1L }
            val templates = resources.count { it.long("template") == 1L }
            val offline = nodes.count { it.string("status") == "offline" }
            val storageWarnings = storages.count { storage ->
                val used = storage.long("used")
                val total = storage.long("total")
                used != null && total != null && total > 0 && used.toDouble() / total >= 0.85
            }
            val runningTasks = tasks?.count { it.long("endtime") == null }
            val failedTasks = tasks?.count { it.long("endtime") != null && it.string("status") != "OK" }
            val attentionLinks = buildList {
                if (offline > 0) add(SummaryNotice("$offline node${if (offline == 1) "" else "s"} offline", "nodes"))
                if (storageWarnings > 0) add(SummaryNotice("$storageWarnings storage target${if (storageWarnings == 1) "" else "s"} ≥85% full", "storage"))
                if (runningTasks != null && runningTasks > 0) add(SummaryNotice("$runningTasks running task${if (runningTasks == 1) "" else "s"}", "tasks"))
                if (failedTasks != null && failedTasks > 0) add(SummaryNotice("$failedTasks recent task${if (failedTasks == 1) "" else "s"} failed", "tasks"))
            }
            val attention = attentionLinks.map { it.message }
            ProductSummary.Machine(
                MachineSummary(
                    cpuPercent = firstNode?.double("cpu")?.let { DataValue.Available(it * 100.0) }
                        ?: DataValue.Missing,
                    cpuLabel = firstNode?.string("node")?.let { DataValue.Available("Node $it") }
                        ?: DataValue.Missing,
                    memoryUsedBytes = firstNode?.long("mem")?.let { DataValue.Available<Long>(it) } ?: DataValue.Missing,
                    memoryTotalBytes = firstNode?.long("maxmem")?.let { DataValue.Available<Long>(it) } ?: DataValue.Missing,
                    diskUsedBytes = firstNode?.long("disk")?.let { DataValue.Available<Long>(it) } ?: DataValue.Missing,
                    diskTotalBytes = firstNode?.long("maxdisk")?.let { DataValue.Available<Long>(it) } ?: DataValue.Missing,
                    counts = listOf(
                        ResourceCount("Nodes", DataValue.Available(nodes.size)),
                        ResourceCount("Guests", DataValue.Available(guests.size - templates)),
                        ResourceCount("Running", DataValue.Available(running)),
                        ResourceCount("Templates", DataValue.Available(templates)),
                        ResourceCount("Storage", DataValue.Available(storages.size)),
                        ResourceCount("Running tasks", runningTasks?.let { DataValue.Available<Int>(it) } ?: DataValue.Missing),
                    ),
                    attention = attention,
                    attentionLinks = attentionLinks,
                ),
            )
        } finally {
            client.close()
        }
    }

    override suspend fun loadFeature(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): InfraResult<FeatureContent> = apiResult {
        val client = createClient(profile, credentials)
        try {
            when {
                featureId == "overview" -> {
                    val version = data(client.get<JsonElement>("version")).asObject()
                    val resources = data(client.get<JsonElement>("cluster/resources")).asArray()
                    val resourceRows = resources.mapNotNull { it.asObjectOrNull() }
                    val nodes = resourceRows.filter { it.string("type") == "node" }
                    val tasks = try {
                        data(client.get<JsonElement>("cluster/tasks?limit=100")).asArray().mapNotNull { it.asObjectOrNull() }
                            .sortedWith(compareBy<JsonObject> { if (it.long("endtime") == null) 0 else 1 }.thenByDescending { it.long("starttime") ?: 0L })
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    val offlineNodes = nodes.filter { it.string("status") == "offline" }
                    val activeTasks = tasks.filter { it.long("endtime") == null }
                    val failedTasks = tasks.filter { it.long("endtime") != null && it.string("status") != "OK" }
                    val nodeInventory = nodes.map { item ->
                        val name = item.string("node") ?: item.string("id") ?: "Unknown node"
                        FeatureItem(
                            id = name,
                            title = name,
                            subtitle = "${item.long("maxcpu") ?: "?"} CPU · ${formatBytes(item.long("maxmem"))} memory",
                            status = item.string("status"),
                            fields = mapOf(
                                "CPU usage" to formatCpuPercent(item.double("cpu")),
                                "CPU cores" to item.long("maxcpu")?.toString(),
                                "Memory used" to formatBytes(item.long("mem")),
                                "Memory total" to formatBytes(item.long("maxmem")),
                                "Root disk used" to formatBytes(item.long("disk")),
                                "Root disk total" to formatBytes(item.long("maxdisk")),
                                "Uptime seconds" to item.long("uptime")?.toString(),
                                "Feature route" to "node:$name",
                                "Inventory section" to "Nodes",
                                "Inventory type" to "nodes",
                            ),
                        )
                    }
                    val guestInventory = resourceRows.filter { it.string("type") in setOf("qemu", "lxc") }.mapNotNull { item ->
                        val kind = item.string("type") ?: return@mapNotNull null
                        val node = item.string("node") ?: return@mapNotNull null
                        val vmid = item.int("vmid")?.toString() ?: return@mapNotNull null
                        val template = item.long("template") == 1L
                        val name = item.string("name") ?: "Guest $vmid"
                        val status = if (template) "template" else item.string("status") ?: "unknown"
                        val running = !template && status == "running"
                        FeatureItem(
                            "$kind:$node:$vmid", name,
                            "${if (kind == "qemu") "QEMU" else "LXC"} · $node · $vmid",
                            status,
                            mapOf(
                                "Guest ID" to vmid,
                                "Kind" to if (kind == "qemu") "QEMU virtual machine" else "LXC container",
                                "Node" to node,
                                "Status" to status,
                                "CPU usage" to if (running) formatCpuPercent(item.double("cpu")) else null,
                                "CPU capacity" to item.long("maxcpu")?.toString(),
                                "Memory usage" to if (running) formatBytes(item.long("mem")) else null,
                                "Memory capacity" to formatBytes(item.long("maxmem")),
                                "Disk usage" to if (running) formatBytes(item.long("disk")) else null,
                                "Disk capacity" to formatBytes(item.long("maxdisk")),
                                "Feature route" to "guest:$node:$kind:$vmid",
                                "Inventory section" to "VMs and containers",
                                "Inventory type" to "guests",
                            ),
                        )
                    }
                    val storageInventory = resourceRows.filter { it.string("type") == "storage" }.map { item ->
                        val name = item.string("storage") ?: item.string("id") ?: "storage"
                        val node = item.string("node") ?: ""
                        val used = item.long("used")
                        val total = item.long("total")
                        FeatureItem(
                            if (node.isBlank()) name else "$node:$name",
                            name,
                            "${node.ifBlank { "cluster" }} · ${formatBytes(used)} / ${formatBytes(total)}",
                            if (used != null && total != null && total > 0 && used.toDouble() / total >= .85) "warning" else item.string("status"),
                            mapOf(
                                "Used bytes" to used?.toString(),
                                "Total bytes" to total?.toString(),
                                "Available bytes" to item.long("avail")?.toString(),
                                "Type" to item.string("plugintype"),
                                "Content" to item.string("content"),
                                "Feature route" to if (node.isBlank()) null else "storage:$node:$name",
                                "Inventory section" to "Storage",
                                "Inventory type" to "storage",
                            ),
                        )
                    }
                    val diskContent = nodeFeature(client, "Physical disks", "disks/list") { node, item ->
                        val device = item.string("devpath") ?: item.string("dev") ?: "Disk"
                        FeatureItem(
                            "$node:$device", device, "$node · ${formatBytes(item.long("size"))} · ${item.string("model") ?: ""}", item.string("health"),
                            mapOf(
                                "Node" to node,
                                "Capacity" to formatBytes(item.long("size")),
                                "Capacity bytes" to item.long("size")?.toString(),
                                "Model" to item.string("model"),
                                "Serial" to item.string("serial"),
                                "Type" to item.string("type"),
                                "Health" to item.string("health"),
                                "Wear" to item.string("wearout"),
                                "Temperature" to item.string("temperature"),
                                "Feature route" to "disk:$node:$device",
                                "Inventory section" to "Disks",
                                "Inventory type" to "disks",
                            ),
                        )
                    }
                    val inventory = guestInventory + nodeInventory + storageInventory + diskContent.items
                    val alerts = buildList {
                        offlineNodes.forEach { node ->
                            val name = node.string("node") ?: node.string("id") ?: return@forEach
                            add(FeatureItem("node:$name", "Node offline · $name", "Open node details", "offline", mapOf("Target ID" to name, "Kind" to "node", "Feature route" to "node:$name")))
                        }
                        (activeTasks + failedTasks).forEach { task ->
                            val node = task.string("node") ?: return@forEach
                            val upid = task.string("upid") ?: return@forEach
                            val failed = task.long("endtime") != null
                            add(FeatureItem("$node:$upid", task.string("type") ?: "Task", task.string("id"), if (failed) "failed" else "running", mapOf("Target ID" to "$node:$upid", "Kind" to "task", "Feature route" to "task:$node:$upid", "Node" to node, "UPID" to upid)))
                        }
                    }
                    FeatureContent(
                        "Cluster overview",
                        items = alerts + inventory,
                        warning = diskContent.warning,
                        fields = mapOf(
                            "Proxmox version" to version.string("version"),
                            "Nodes" to nodes.size.toString(),
                            "Guests and templates" to guestInventory.size.toString(),
                            "Storage targets" to storageInventory.size.toString(),
                            "Physical disks" to diskContent.items.size.toString(),
                            "Sample metrics" to "Live API data",
                            "Offline nodes" to offlineNodes.mapNotNull { it.string("node") ?: it.string("id") }.joinToString().ifBlank { "None" },
                            "Running task targets" to activeTasks.mapNotNull { task -> task.string("node")?.let { node -> task.string("upid")?.let { "$node:$it" } } }.joinToString().ifBlank { "None" },
                            "Failed task targets" to failedTasks.mapNotNull { task -> task.string("node")?.let { node -> task.string("upid")?.let { "$node:$it" } } }.joinToString().ifBlank { "None" },
                        ),
                    )
                }
                featureId == "nodes" -> listFeature(client, "Nodes", "cluster/resources?type=node") { item ->
                    val name = item.string("node") ?: item.string("id") ?: "Unknown node"
                    FeatureItem(
                        id = name,
                        title = name,
                        subtitle = "${item.long("maxcpu") ?: "?"} CPU · ${formatBytes(item.long("maxmem"))} memory",
                        status = item.string("status"),
                        fields = mapOf(
                            "CPU usage" to formatCpuPercent(item.double("cpu")),
                            "CPU cores" to item.long("maxcpu")?.toString(),
                            "Memory used" to formatBytes(item.long("mem")),
                            "Memory total" to formatBytes(item.long("maxmem")),
                            "Root disk used" to formatBytes(item.long("disk")),
                            "Root disk total" to formatBytes(item.long("maxdisk")),
                            "Uptime seconds" to item.long("uptime")?.toString(),
                            "Feature route" to "node:$name",
                        ),
                    )
                }
                featureId == "guests" -> loadGuests(client)
                featureId.startsWith("tasks:guest:") -> loadGuestTaskHistory(client, featureId)
                featureId == "storage" -> listFeature(client, "Storage", "cluster/resources?type=storage") { item ->
                    val name = item.string("storage") ?: item.string("id") ?: "storage"
                    val node = item.string("node") ?: ""
                    val used = item.long("used")
                    val total = item.long("total")
                    FeatureItem(
                        if (node.isBlank()) name else "$node:$name", name, "${node.ifBlank { "cluster" }} · ${formatBytes(used)} / ${formatBytes(total)}",
                        status = if (used != null && total != null && total > 0 && used.toDouble() / total >= .85) "warning" else item.string("status"),
                        fields = mapOf(
                            "Used bytes" to used?.toString(),
                            "Total bytes" to total?.toString(),
                            "Available bytes" to item.long("avail")?.toString(),
                            "Type" to item.string("plugintype"),
                            "Content" to item.string("content"),
                            "Available" to formatBytes(item.long("avail")),
                            "Feature route" to if (node.isBlank()) null else "storage:$node:$name",
                        ),
                    )
                }
                featureId == "tasks" -> {
                    val items = data(client.get<JsonElement>("cluster/tasks?limit=100")).asArray()
                        .mapNotNull { it.asObjectOrNull() }
                        .sortedWith(compareBy<JsonObject> { if (it.long("endtime") == null) 0 else 1 }.thenByDescending { it.long("starttime") ?: 0L })
                        .map { item ->
                    val status = when {
                        item.long("endtime") == null -> "running"
                        item.string("status") == "OK" -> "OK"
                        else -> "failed"
                    }
                    val upid = item.string("upid") ?: "unknown task"
                    val node = item.string("node") ?: ""
                    FeatureItem("$node:$upid", item.string("type") ?: "Task", "${node} · ${item.string("id") ?: ""}", status,
                        fields = mapOf("UPID" to upid, "Node" to node, "Target" to item.string("id"), "Feature route" to "task:$node:$upid", "Started" to item.long("starttime")?.toString(), "Ended" to item.long("endtime")?.toString(), "Duration seconds" to taskDuration(item)?.toString(), "Result" to item.string("status")))
                        }
                    FeatureContent("Recent tasks", items)
                }
                featureId == "disks" -> nodeFeature(client, "Physical disks", "disks/list") { node, item ->
                    val device = item.string("devpath") ?: item.string("dev") ?: "Disk"
                FeatureItem("$node:$device", device, "$node · ${formatBytes(item.long("size"))} · ${item.string("model") ?: ""}", item.string("health"),
                        fields = mapOf(
                            "Node" to node,
                            "Capacity" to formatBytes(item.long("size")),
                            "Capacity bytes" to item.long("size")?.toString(),
                            "Model" to item.string("model"),
                            "Serial" to item.string("serial"),
                            "Type" to item.string("type"),
                            "Health" to item.string("health"),
                            "Wear" to item.string("wearout"),
                            "Temperature" to item.string("temperature"),
                            "Feature route" to "disk:$node:$device",
                        ))
                }
                featureId == "updates" -> nodeFeature(client, "Package updates", "apt/update") { _, item ->
                    val name = item.string("Package") ?: item.string("package") ?: "Package"
                    FeatureItem(name, name, "${item.string("OldVersion") ?: "Unavailable"} → ${item.string("Version") ?: "Unavailable"}", item.string("Origin"),
                        fields = mapOf("Current version" to item.string("OldVersion"), "Available version" to item.string("Version"), "Origin" to item.string("Origin")))
                }
                featureId == "services" -> FeatureContent("Node services", warning = "Node service status and controls are outside the Proxmox spec scope.")
                featureId == "snapshots" -> FeatureContent("Snapshots", warning = "Select a VM or container to view its snapshots.")
                featureId == "firewall" -> FeatureContent("Guest firewall", warning = "Select a VM or container to view its firewall.")
                featureId == "backups" || featureId == "backups:jobs" -> loadBackupJobs(client)
                featureId == "backups:archives" -> loadBackupArchives(client)
                featureId.startsWith("backups:guest:") -> loadGuestBackupArchives(client, featureId)
                featureId == "backups:coverage" -> loadBackupCoverage(client)
                featureId.startsWith("backup:") -> loadBackupArchive(client, featureId)
                featureId == "replication" -> listFeature(client, "Replication", "cluster/replication") { item ->
                    val id = item.string("id") ?: "replication"
                    val running = item.long("pid")?.let { it > 0 } == true || item.string("state") == "running"
                FeatureItem(id, "Job $id", item.string("schedule"), when {
                        item.long("enabled") == 0L -> "disabled"
                        running -> "running"
                        !item.string("error").isNullOrBlank() -> "failed"
                        else -> item.string("state") ?: "enabled"
                    }, fields = mapOf(
                        "Enabled" to if (item.long("enabled") == 0L) "No" else "Yes",
                        "Source" to item.string("source"), "Target" to item.string("target"),
                        "Last result" to (item.string("state") ?: item.long("last_sync")?.let { if (it > 0) "Succeeded" else "Pending" }),
                        "Last error" to item.string("error"), "Failure count" to item.long("fail_count")?.toString(),
                        "Last attempt" to (item.long("last_try") ?: item.long("last-sync"))?.toString(),
                        "Last success" to (item.long("last_sync") ?: item.long("last-sync"))?.toString(),
                        "Next run" to item.long("next-run")?.toString(), "Duration seconds" to item.long("duration")?.toString(),
                    ))
                }
                featureId == "terminal" -> {
                    val nodes = data(client.get<JsonElement>("cluster/resources?type=node")).asArray().mapNotNull { it.asObjectOrNull() }
                    val guests = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
                    val hostItems = nodes.filter { it.string("status") == "online" }.mapNotNull { item ->
                        val node = item.string("node") ?: item.string("id") ?: return@mapNotNull null
                        FeatureItem("node:$node", "Host shell · $node", "Separate Linux login required; the API token is not a shell login", item.string("status"), mapOf("Feature route" to "terminal:node:$node"))
                    }
                    val lxcItems = guests.filter { it.string("type") == "lxc" && it.string("status") == "running" }.mapNotNull { item ->
                        val node = item.string("node") ?: return@mapNotNull null
                        val vmid = item.int("vmid")?.toString() ?: return@mapNotNull null
                        FeatureItem("lxc:$node:$vmid", "Container terminal · ${item.string("name") ?: vmid}", "$node · $vmid", item.string("status"), mapOf("Feature route" to "terminal:lxc:$node:$vmid"))
                    }
                    FeatureContent("Host and container terminals", hostItems + lxcItems)
                }
                featureId == "console" -> {
                    val guests = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
                    FeatureContent("Virtual machine consoles", guests.filter { it.string("type") == "qemu" && it.long("template") != 1L && it.string("status") in setOf("running", "paused") }.mapNotNull { item ->
                        val node = item.string("node") ?: return@mapNotNull null
                        val vmid = item.int("vmid")?.toString() ?: return@mapNotNull null
                        FeatureItem("qemu:$node:$vmid", item.string("name") ?: "VM $vmid", "$node · $vmid", item.string("status"), mapOf("Feature route" to "console:qemu:$node:$vmid"))
                    })
                }
                featureId.startsWith("terminal:") -> FeatureContent(
                    "Host and container terminal",
                    fields = mapOf("Target" to featureId.removePrefix("terminal:")),
                    warning = "This screen opens an authenticated Proxmox terminal session. Host access requires a separate Linux account; the API token is not a shell login.",
                )
                featureId.startsWith("console:") -> FeatureContent(
                    "Virtual machine console",
                    fields = mapOf("Target" to featureId.removePrefix("console:")),
                    warning = "This screen opens a short-lived authenticated VNC/RFB session for a running or paused non-template VM.",
                )
                featureId.startsWith("guest:") -> loadGuestDetails(client, featureId)
                featureId.startsWith("node:") -> loadNodeDetails(client, featureId)
                featureId.startsWith("storage:") -> loadStorageContent(client, featureId)
                featureId.startsWith("disk:") -> loadDiskDetails(client, featureId)
                featureId.startsWith("task:") -> loadTaskLog(client, featureId)
                featureId.startsWith("snapshots:") -> loadSnapshots(client, featureId)
                featureId.startsWith("firewall:") -> loadFirewall(client, featureId)
                else -> throw IllegalArgumentException("Unknown Proxmox feature: $featureId")
            }
        } finally {
            client.close()
        }
    }

    override suspend fun performAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): InfraResult<ActionReceipt> = apiResult {
        require(!(action.requiresConfirmation || action.destructive) || action.parameters["confirmed"]?.jsonPrimitive?.content == "true") {
            "Confirm this Proxmox action before continuing"
        }
        val client = createClient(profile, credentials)
        try {
            val params = action.parameters.filterKeys { it != "confirmed" }.mapValues { (_, value) ->
                value.jsonPrimitive.contentOrNull ?: value.toString()
            }
            val actionParams = when (action.id) {
                "guest.create-vm" -> normalizeVmCreateParams(params)
                "guest.create-lxc" -> normalizeLxcCreateParams(params)
                "guest.configure" -> normalizeGuestConfigParams(params)
                "guest.disk.add" -> normalizeGuestDiskAddParams(params)
                "guest.network.configure" -> prepareGuestNetworkParams(client, action, params)
                "guest.clone" -> normalizeCloneParams(params)
                "guest.migrate" -> normalizeMigrationParams(params)
                "snapshot.create" -> normalizeSnapshotParams(params)
                "firewall.options" -> normalizeFirewallOptionsParams(params)
                "backup.create" -> normalizeBackupCreateParams(params)
                else -> params
            }
            validateGuestAction(client, action, actionParams)
            validateActionEligibility(client, action, actionParams)
            if (action.id == "guest.create-vm" || action.id == "guest.create-lxc") {
                val node = actionParams["node"] ?: throw IllegalArgumentException("Select a Proxmox node")
                val vmid = actionParams["vmid"] ?: throw IllegalArgumentException("Enter a guest ID")
                require(actionParams["vmid"].orEmpty().toIntOrNull() != null && vmid.toInt() >= 100) { "Guest ID must be an integer of at least 100" }
                val nodeRows = data(client.get<JsonElement>("cluster/resources?type=node")).asArray().mapNotNull { it.asObjectOrNull() }
                require(nodeRows.any { (it.string("node") ?: it.string("id")) == node && it.string("status") == "online" }) { "Choose an online Proxmox node" }
                val exists = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
                    .any { it.int("vmid")?.toString() == vmid }
                require(!exists) { "Guest ID $vmid is already in use" }
                val storage = actionParams["storage"] ?: throw IllegalArgumentException("Choose guest storage")
                requireNodeStorageContent(client, node, storage, if (action.id == "guest.create-vm") "images" else "rootdir")
                if (action.id == "guest.create-vm") {
                    actionParams["iso"]?.let { requireNodeVolume(client, node, it, "iso") }
                    actionParams["bridge"]?.let { requireNodeBridge(client, node, it) }
                    actionParams["cpu"]?.let { requireNodeCpuType(client, node, it) }
                } else {
                    requireNodeVolume(client, node, actionParams["ostemplate"] ?: throw IllegalArgumentException("Choose a container template"), "vztmpl")
                    val bridge = actionParams["net0"]?.substringAfter("bridge=", "")?.substringBefore(',')
                    if (!bridge.isNullOrBlank()) requireNodeBridge(client, node, bridge)
                }
            }
            if (action.id in setOf("backup.archive.delete", "backup.file.delete")) {
                val archive = archiveTarget(actionParams, action.targetId)
                val metadata = data(client.get<JsonElement>("nodes/${pathSegment(archive.first)}/storage/${pathSegment(archive.second)}/content/${pathSegment(archive.third)}")).asObject()
                require(metadata.long("protected") != 1L) { "Unprotect this backup archive before deleting it" }
                val typed = actionParams["confirmArchive"] ?: actionParams["confirm"]
                require(typed == archive.third) { "Enter the exact archive identifier to delete it" }
            }
            if (action.id in setOf("backup.archive.protection", "backup.file.protection")) {
                val value = actionParams["protected"] ?: throw IllegalArgumentException("Choose whether to protect this archive")
                require(value.isBooleanSettingInput()) { "Protection must be enabled or disabled" }
            }
            if (action.id in setOf("backup.archive.restore", "backup.file.restore")) {
                val restoreKind = actionParams["kind"] ?: throw IllegalArgumentException("Select a VM or container kind")
                val restoreId = actionParams["vmid"] ?: throw IllegalArgumentException("Enter the exact guest ID")
                require((actionParams["confirmVmid"] ?: actionParams["confirmId"]) == restoreId) { "Enter the exact guest ID to confirm this restore" }
                require(restoreKind in setOf("qemu", "lxc")) { "Restore kind must be qemu or lxc" }
                val resources = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
                val target = resources.firstOrNull { it.string("type") == restoreKind && it.int("vmid")?.toString() == restoreId }
                    ?: throw IllegalArgumentException("Restore target guest $restoreId was not found")
                require(target.string("status") == "stopped") { "Restore is available only while the guest is stopped" }
            }
            if (action.id in setOf("guest.resize-disk", "disk.resize")) {
                val size = actionParams["size"] ?: throw IllegalArgumentException("Enter a disk growth amount")
                require(Regex("^\\+([1-9]\\d*)(K|M|G|T)?$").matches(size)) { "Disk resize can only grow by a positive amount such as +5G" }
            }
            if (action.id in setOf("guest.move-disk", "disk.move")) {
                val kind = actionParams["kind"] ?: guestContextFromId(action.targetId.orEmpty())["kind"]
                require(kind == "qemu") { "Disk moves are supported for QEMU virtual machines only" }
            }
            if (action.id == "firewall.create-rule") validateFirewallRule(actionParams)
            if (action.id == "firewall.options") validateFirewallOptions(actionParams)
            if (action.id == "replication.run") {
                val jobId = actionParams["id"] ?: action.targetId ?: throw IllegalArgumentException("Select a replication job")
                val jobs = data(client.get<JsonElement>("cluster/replication")).asArray().mapNotNull { it.asObjectOrNull() }
                val job = jobs.firstOrNull { it.string("id") == jobId } ?: throw IllegalArgumentException("Replication job $jobId was not found")
                val enabled = job.long("enabled") == 1L || job.string("enabled")?.equals("true", true) == true
                require(enabled) { "Only enabled replication jobs can be run manually" }
                val running = job.long("pid")?.let { it > 0L } == true || job.string("state") == "running" || !job.string("upid").isNullOrBlank()
                require(!running) { "This replication job is already running" }
            }
            if (action.id == "backup.create") {
                require(actionParams["vmid"]?.toIntOrNull() != null) { "Select a guest ID to back up" }
                require(!actionParams["storage"].isNullOrBlank()) { "Choose backup target storage" }
                val node = actionParams["node"] ?: guestContextFromId(action.targetId.orEmpty())["node"]
                    ?: throw IllegalArgumentException("Select a node for the backup")
                val resources = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
                val guest = resources.firstOrNull { it.int("vmid")?.toString() == actionParams["vmid"] }
                    ?: throw IllegalArgumentException("Guest ${actionParams["vmid"]} was not found")
                require(guest.string("node") == node && guest.string("type") in setOf("qemu", "lxc")) { "Choose the node that currently contains this guest" }
                requireNodeStorageContent(client, node, actionParams["storage"]!!, "backup")
                require(actionParams["mode"] in setOf("snapshot", "suspend", "stop")) { "Choose snapshot, suspend, or stop backup mode" }
                require(actionParams["compress"] in setOf("zstd", "lzo", "gzip", "0")) { "Choose a supported compression mode" }
            }
            val (method, path, bodyParameters) = actionRoute(action, actionParams)
            val body = if (method == "DELETE") null else encodeForm(bodyParameters)
            val queryPath = if (method == "DELETE" && bodyParameters.isNotEmpty()) "$path?${encodeForm(bodyParameters)}" else path
            val response = client.request(
                method = method,
                path = queryPath,
                body = body,
                headers = if (body != null) mapOf("Content-Type" to "application/x-www-form-urlencoded") else emptyMap(),
            )
            val taskId = runCatching { data(Json.parseToJsonElement(response)).jsonPrimitive.contentOrNull }.getOrNull()
            ActionReceipt(
                operationId = taskId,
                message = if (taskId == null) "Proxmox accepted the action" else "Proxmox task started",
                completed = taskId == null,
            )
        } finally {
            client.close()
        }
    }

    private suspend fun listFeature(
        client: JsonApiClient,
        title: String,
        path: String,
        map: (JsonObject) -> FeatureItem,
    ): FeatureContent {
        val items = data(client.get<JsonElement>(path)).asArray().mapNotNull { it.asObjectOrNull() }.map(map)
        return FeatureContent(title, items)
    }

    private suspend fun loadGuests(client: JsonApiClient, nodeFilter: String? = null): FeatureContent {
        val resources = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray()
            .mapNotNull { it.asObjectOrNull() }
        val clusterNodes = try {
            data(client.get<JsonElement>("cluster/resources?type=node")).asArray()
                .mapNotNull { it.asObjectOrNull() }
                .filter { nodeFilter == null || (it.string("node") ?: it.string("id")) == nodeFilter }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            emptyList()
        }
        val onlineNodes = clusterNodes.filter { it.string("status") == "online" }
        val onlineNodeNames = onlineNodes.mapNotNull { it.string("node") ?: it.string("id") }.distinct()
        val guests = resources.filter { it.string("type") in setOf("qemu", "lxc") }
            .filter { nodeFilter == null || it.string("node") == nodeFilter }
            .sortedWith(compareBy<JsonObject> { it.string("node") ?: "" }.thenBy { it.int("vmid") ?: Int.MAX_VALUE })
            .mapNotNull { item ->
                val kind = item.string("type") ?: return@mapNotNull null
                val node = item.string("node") ?: return@mapNotNull null
                val vmid = item.int("vmid")?.toString() ?: return@mapNotNull null
                val template = item.long("template") == 1L
                val name = item.string("name") ?: "Guest $vmid"
                val state = if (template) "template" else item.string("status") ?: "unknown"
                val liveMetricsAvailable = !template && state == "running"
                FeatureItem(
                    "$kind:$node:$vmid",
                    name,
                    "${if (kind == "qemu") "QEMU" else "LXC"} · $node · $vmid · ${formatBytes(item.long("maxmem"))}",
                    state,
                    fields = mapOf(
                        "Guest ID" to vmid,
                        "ID" to vmid,
                        "VMID" to vmid,
                        "Kind" to if (kind == "qemu") "QEMU virtual machine" else "LXC container",
                        "Node" to node,
                        "Status" to state,
                        "Pool" to item.string("pool"),
                        "CPU usage" to if (liveMetricsAvailable) formatCpuPercent(item.double("cpu")) else null,
                        "CPU capacity" to item.long("maxcpu")?.toString(),
                        "Memory usage" to if (liveMetricsAvailable) formatBytes(item.long("mem")) else null,
                        "Memory capacity" to formatBytes(item.long("maxmem")),
                        "Disk usage" to if (liveMetricsAvailable) formatBytes(item.long("disk")) else null,
                        "Disk capacity" to formatBytes(item.long("maxdisk")),
                        "Uptime seconds" to item.long("uptime")?.toString(),
                        "Uptime" to item.long("uptime")?.toString(),
                        "Eligible migration nodes" to onlineNodeNames.filterNot { it == node }.joinToString(", ").takeIf { it.isNotBlank() },
                        "Feature route" to "guest:$node:$kind:$vmid",
                    ),
                )
            }
        val nextId = try {
            data(client.get<JsonElement>("cluster/nextid")).jsonPrimitive.contentOrNull
                ?.takeIf { it.toIntOrNull()?.let { id -> id >= 100 } == true }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        val unavailable = mutableListOf<String>()
        val nodeOptions = onlineNodes.mapNotNull { row ->
            val node = row.string("node") ?: row.string("id") ?: return@mapNotNull null
            var storages: List<JsonObject> = emptyList()
            try {
                storages = data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage"))
                    .asArray().mapNotNull { it.asObjectOrNull() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailable += "$node storage"
            }

            fun storageChoices(contentName: String): List<JsonObject> = storages.filter { storage ->
                val enabled = storage.long("enabled")
                val active = storage.long("active")
                val content = storage.string("content").orEmpty().split(',').map(String::trim)
                (enabled == null || enabled != 0L) && (active == null || active != 0L) && contentName in content
            }

            suspend fun contentChoices(storage: JsonObject, contentName: String): List<String> {
                val storageId = storage.string("storage") ?: storage.string("id") ?: return emptyList()
                return try {
                    data(client.get<JsonElement>(
                        "nodes/${pathSegment(node)}/storage/${pathSegment(storageId)}/content?content=$contentName",
                    )).asArray().mapNotNull { it.asObjectOrNull()?.string("volid") }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    unavailable += "$node $contentName volumes"
                    emptyList()
                }
            }

            val vmStorage = storageChoices("images")
            val lxcStorage = storageChoices("rootdir")
            val isoStorages = storageChoices("iso")
            val templateStorages = storageChoices("vztmpl")
            val isos = isoStorages.flatMap { contentChoices(it, "iso") }.distinct().sorted()
            val templates = templateStorages.flatMap { contentChoices(it, "vztmpl") }.distinct().sorted()
            var bridges: List<String> = emptyList()
            try {
                bridges = data(client.get<JsonElement>("nodes/${pathSegment(node)}/network")).asArray()
                    .mapNotNull { it.asObjectOrNull() }
                    .filter { it.string("type") == "bridge" }
                    .mapNotNull { it.string("iface") }
                    .distinct().sorted()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailable += "$node network bridges"
            }
            var cpuTypes: List<String> = emptyList()
            try {
                cpuTypes = data(client.get<JsonElement>("nodes/${pathSegment(node)}/capabilities/qemu/cpu")).asArray()
                    .mapNotNull { cpu ->
                        val obj = cpu.asObjectOrNull()
                        obj?.string("name") ?: (cpu as? JsonPrimitive)?.contentOrNull
                    }
                    .distinct().sorted()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailable += "$node CPU types"
            }

            buildJsonObject {
                put("name", node)
                put("vmStorage", JsonArray(vmStorage.map { storage ->
                    buildJsonObject {
                        val id = storage.string("storage") ?: storage.string("id")
                        if (id != null) put("id", id)
                        storage.long("avail")?.let { put("free", it) }
                        storage.long("total")?.let { put("total", it) }
                    }
                }))
                put("lxcStorage", JsonArray(lxcStorage.map { storage ->
                    buildJsonObject {
                        val id = storage.string("storage") ?: storage.string("id")
                        if (id != null) put("id", id)
                        storage.long("avail")?.let { put("free", it) }
                        storage.long("total")?.let { put("total", it) }
                    }
                }))
                put("isos", JsonArray(isos.map(::JsonPrimitive)))
                put("templates", JsonArray(templates.map(::JsonPrimitive)))
                put("bridges", JsonArray(bridges.map(::JsonPrimitive)))
                put("cpuTypes", JsonArray(cpuTypes.map(::JsonPrimitive)))
            }
        }
        val createOptions = buildJsonObject {
            if (nextId != null) put("nextId", nextId)
            else put("nextId", JsonNull)
            put("nodes", JsonArray(nodeOptions))
        }
        val warning = when {
            onlineNodes.isEmpty() -> "No online node is available for guest creation."
            unavailable.isNotEmpty() -> "Some creation choices are unavailable: ${unavailable.distinct().joinToString()}."
            nextId == null -> "Proxmox did not return the next available guest ID."
            else -> null
        }
        return FeatureContent(
            "Virtual machines and containers",
            guests,
            fields = mapOf(
                "Guest count" to guests.count { it.status != "template" }.toString(),
                "Template count" to guests.count { it.status == "template" }.toString(),
                "Next guest ID" to nextId,
                "Guest node statuses" to clusterNodes.mapNotNull { row ->
                    val name = row.string("node") ?: row.string("id") ?: return@mapNotNull null
                    "$name=${row.string("status") ?: "unknown"}"
                }.joinToString(","),
                "Create options JSON" to createOptions.toString(),
            ),
            warning = warning,
        )
    }

    private suspend fun nodeFeature(
        client: JsonApiClient,
        title: String,
        suffix: String,
        map: (String, JsonObject) -> FeatureItem,
    ): FeatureContent {
        val nodes = data(client.get<JsonElement>("cluster/resources?type=node")).asArray()
            .mapNotNull { it.asObjectOrNull() }
        val items = mutableListOf<FeatureItem>()
        val unavailable = mutableListOf<String>()
        val onlineNodes = nodes.filter { it.string("status") == "online" }
        val notOnlineNodes = nodes.mapNotNull { row ->
            if (row.string("status") == "online") return@mapNotNull null
            val name = row.string("node") ?: row.string("id") ?: return@mapNotNull null
            "$name (${row.string("status") ?: "unknown"})"
        }
        val inventoryLabel = if (suffix == "disks/list") "Disk inventory" else title
        for (row in onlineNodes) {
            val node = row.string("node") ?: row.string("id") ?: continue
            try {
                val response = data(client.get<JsonElement>("nodes/${pathSegment(node)}/$suffix"))
                items += response.asArray().mapNotNull { it.asObjectOrNull() }.map { map(node, it) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailable += node
            }
        }
        return FeatureContent(
            title,
            items,
            warning = when {
                onlineNodes.isEmpty() && suffix == "disks/list" -> "No physical disks could be listed because no node is online."
                onlineNodes.isEmpty() -> "No online node is available; $title could not be loaded."
                notOnlineNodes.isNotEmpty() && unavailable.isNotEmpty() ->
                    "$inventoryLabel may be incomplete; not queried on: ${notOnlineNodes.joinToString()}. Also unavailable on: ${unavailable.joinToString()}."
                notOnlineNodes.isNotEmpty() && suffix == "disks/list" ->
                    "$inventoryLabel may be incomplete; not queried on: ${notOnlineNodes.joinToString()}."
                notOnlineNodes.isNotEmpty() -> "$title may be incomplete; skipped non-online nodes: ${notOnlineNodes.joinToString()}."
                unavailable.isNotEmpty() -> "Unavailable on: ${unavailable.joinToString()}"
                else -> null
            },
        )
    }

    private suspend fun loadNodeDetails(client: JsonApiClient, featureId: String): FeatureContent {
        val node = featureId.removePrefix("node:").substringBefore(':')
        if (node.isBlank()) return FeatureContent("Node details", warning = "Select a node")
        val encoded = pathSegment(node)
        val clusterNode = try {
            data(client.get<JsonElement>("cluster/resources?type=node")).asArray()
                .mapNotNull { it.asObjectOrNull() }
                .firstOrNull { (it.string("node") ?: it.string("id")) == node }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        var statusUnavailable = false
        val status = try {
            data(client.get<JsonElement>("nodes/$encoded/status")).asObjectOrNull()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            statusUnavailable = true
            null
        }
        val nodeState = status?.string("status") ?: clusterNode?.string("status") ?: "Unavailable"
        val online = nodeState == "online"
        var guestsUnavailable = false
        val guestCatalog = try {
            loadGuests(client, nodeFilter = node)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            guestsUnavailable = true
            null
        }
        val nodeGuests = guestCatalog?.items.orEmpty().filter { it.fields["Node"] == node }
        val version = if (online) {
            try {
                data(client.get<JsonElement>("nodes/$encoded/version")).asObjectOrNull()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                null
            }
        } else null
        val cpuInfo = status?.get("cpuinfo")?.asObjectOrNull()
        val rootfs = status?.get("rootfs")?.asObjectOrNull()
        val memory = status?.get("memory")?.asObjectOrNull()
        val load = (status?.get("loadavg") as? JsonArray)?.joinToString(" · ") { it.jsonPrimitive.contentOrNull ?: "?" }
        var tasksUnavailable = false
        val tasks = try {
            if (!online) emptyList() else {
                data(client.get<JsonElement>("nodes/$encoded/tasks?limit=50")).asArray().mapNotNull { it.asObjectOrNull() }
                    .sortedByDescending { it.long("starttime") ?: 0L }
                    .map { task ->
                        val upid = task.string("upid") ?: "unknown"
                        FeatureItem("task:$node:$upid", task.string("type") ?: "Task", task.string("id"), when {
                            task.long("endtime") == null -> "running"
                            task.string("status") == "OK" -> "OK"
                            else -> "failed"
                        }, mapOf("Node" to node, "UPID" to upid, "Duration seconds" to taskDuration(task)?.toString(), "Result" to task.string("status")))
                    }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            tasksUnavailable = true
            emptyList()
        }
        val fields = buildMap<String, String?> {
            put("Node", node)
            put("Status", nodeState)
            put("Uptime seconds", status?.long("uptime")?.toString())
            put("Proxmox version", version?.string("version") ?: status?.string("pveversion"))
            put("Kernel version", status?.string("kversion") ?: version?.string("release"))
            put("CPU model", cpuInfo?.string("model") ?: cpuInfo?.string("name"))
            put("CPU cores", cpuInfo?.long("cores")?.toString())
            put("CPU threads", cpuInfo?.long("cpus")?.toString())
            put("CPU frequency MHz", cpuInfo?.double("mhz")?.toString())
            put("CPU load", load)
            put("CPU utilization", formatCpuPercent(status?.double("cpu")))
            put("Memory used", formatBytes(memory?.long("used")))
            put("Memory total", formatBytes(memory?.long("total")))
            put("Root disk used", formatBytes(rootfs?.long("used")))
            put("Root disk total", formatBytes(rootfs?.long("total")))
            put("Root disk available", formatBytes(rootfs?.long("avail")))
            guestCatalog?.fields?.get("Create options JSON")?.let { put("Create options JSON", it) }
        }
        val history = if (online) {
            loadRrdHistory(client, "nodes/$encoded", PROXMOX_HISTORY_RANGES)
        } else {
            RrdHistoryResult(emptyList(), PROXMOX_HISTORY_RANGES)
        }
        val warnings = buildList {
            if (nodeState == "offline") add("Node is offline; live metrics and history are unavailable.")
            else if (!online) add("Node status is unavailable; live metrics and history may be unavailable.")
            if (statusUnavailable && online) add("Live node status details are unavailable; missing metrics are shown as unavailable.")
            if (tasksUnavailable) add("Node task history is unavailable.")
            if (guestsUnavailable) add("Virtual environments could not be loaded.")
        }
        return FeatureContent(
            "Node $node",
            tasks + history.items + nodeGuests,
            fields + mapOf("History unavailable ranges" to history.unavailableRanges.joinToString(",")),
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString(" "),
        )
    }

    private suspend fun loadGuestDetails(client: JsonApiClient, featureId: String): FeatureContent {
        val parts = featureId.removePrefix("guest:").split(':')
        if (parts.size != 3 || parts[1] !in setOf("qemu", "lxc") || parts[2].toIntOrNull() == null) {
            return FeatureContent("Guest details", warning = "Target format is guest:<node>:<qemu|lxc>:<vmid>")
        }
        val (node, kind, vmid) = parts
        val guest = "nodes/${pathSegment(node)}/$kind/$vmid"
        val config = data(client.get<JsonElement>("$guest/config")).asObject()
        val current = try {
            data(client.get<JsonElement>("$guest/status/current")).asObject()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            JsonObject(emptyMap())
        }
        val resource = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray()
            .mapNotNull { it.asObjectOrNull() }
            .firstOrNull { it.string("node") == node && it.int("vmid")?.toString() == vmid && it.string("type") == kind }
        val template = resource?.long("template") == 1L
        val status = current.string("status") ?: resource?.string("status") ?: "unknown"
        val running = !template && status == "running"
        val assignedKeys = listOf("sockets", "cores", "memory", "swap", "ostype", "bios", "machine", "scsihw", "vga", "boot", "agent", "onboot", "description")
        val fields = buildMap<String, String?> {
            put("Name", resource?.string("name") ?: config.string("name"))
            put("Guest ID", vmid)
            put("Kind", if (kind == "qemu") "QEMU virtual machine" else "LXC container")
            put("Node", node)
            put("Status", if (template) "template" else status)
            put("Assigned CPU", config.long("cores")?.let { cores ->
                val sockets = config.long("sockets") ?: 1L
                "$sockets socket${if (sockets == 1L) "" else "s"} · ${cores * sockets} cores"
            } ?: config.string("cores"))
            for (key in assignedKeys) put(key, config[key]?.let(::displayJson))
            put("CPU usage", if (running) formatCpuPercent(current.double("cpu")) else null)
            put("Memory usage", if (running) formatBytes(current.long("mem")) else null)
            put("Memory capacity", formatBytes(current.long("maxmem") ?: resource?.long("maxmem") ?: config.long("memory")?.times(1024L * 1024L)))
            put("Disk usage", if (running) formatBytes(current.long("disk")) else null)
            put("Disk capacity", formatBytes(current.long("maxdisk") ?: resource?.long("maxdisk")))
            put("Network received total", if (running) formatBytes(current.long("netin")) else null)
            put("Network sent total", if (running) formatBytes(current.long("netout")) else null)
            put("Disk read total", if (running) formatBytes(current.long("diskread")) else null)
            put("Disk write total", if (running) formatBytes(current.long("diskwrite")) else null)
            put("Uptime seconds", if (running) current.long("uptime")?.toString() else null)
            put("Guest agent", config.string("agent") ?: "Unavailable")
            put("Start at boot", config.string("onboot")?.let { if (it == "1") "Yes" else "No" } ?: "Unavailable")
            put("Attached disks", config.filterKeys { isAttachedDisk(it) }.entries.joinToString("\n") { "${it.key}: ${displayJson(it.value)}" }.ifBlank { "Unavailable" })
            put("Unused disks", config.filterKeys { it.startsWith("unused") }.entries.joinToString("\n") { "${it.key}: ${displayJson(it.value)}" }.ifBlank { "None" })
            put("Network devices", config.filterKeys { it.startsWith("net") }.entries.joinToString("\n") { "${it.key}: ${displayJson(it.value)}" }.ifBlank { "Unavailable" })
        }
        // Proxmox retains RRD data for stopped guests. Fetch it regardless of the live
        // status so a stopped VM can still show its recent usage trend.
        val history = if (template) {
            RrdHistoryResult(emptyList(), emptyList())
        } else {
            loadRrdHistory(client, guest, PROXMOX_HISTORY_RANGES)
        }
        val sectionSummary = loadGuestSectionSummary(client, node, kind, vmid)
        val (actionOptions, actionOptionsWarning) = loadGuestActionOptions(client, node, kind)
        val warnings = buildList {
            actionOptionsWarning?.let(::add)
        }
        val detailFields = fields + mapOf(
            "Guest action options JSON" to actionOptions.toString(),
            "History unavailable ranges" to history.unavailableRanges.joinToString(","),
        ) + sectionSummary
        return FeatureContent("${resource?.string("name") ?: "Guest $vmid"} details", history.items, detailFields,
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString(" "))
    }

    private suspend fun loadGuestSectionSummary(
        client: JsonApiClient,
        node: String,
        kind: String,
        vmid: String,
    ): Map<String, String?> = coroutineScope {
        val firewall = async {
            sectionContentOrNull { loadFirewall(client, "firewall:$node:$kind:$vmid") }
        }
        val backups = async {
            sectionContentOrNull { loadGuestBackupArchives(client, "backups:guest:$node:$kind:$vmid") }
        }
        val snapshots = async {
            sectionContentOrNull { loadSnapshots(client, "snapshots:$node:$kind:$vmid") }
        }
        val tasks = async {
            sectionContentOrNull { loadGuestTaskHistory(client, "tasks:guest:$node:$kind:$vmid") }
        }

        val firewallContent = firewall.await()
        val backupContent = backups.await()
        val snapshotContent = snapshots.await()
        val taskContent = tasks.await()
        buildMap {
            firewallContent?.fields?.get("Enabled")?.let { enabled ->
                put("Firewall status", if (enabled.equals("Yes", ignoreCase = true)) "On" else "Off")
            }
            backupContent?.takeIf { it.warning == null }?.let { put("Backup archive count", it.items.size.toString()) }
            snapshotContent?.let {
                put("Snapshot count", it.items.count { item -> item.fields["Snapshot"] != "current" }.toString())
            }
            taskContent?.let { put("Task count", it.items.size.toString()) }
        }
    }

    private suspend fun sectionContentOrNull(load: suspend () -> FeatureContent): FeatureContent? = try {
        load()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        null
    }

    /** Inventory options for guest detail actions. Missing permissions leave a list empty rather than
     * presenting guessed storage IDs, bridges, or ISO volumes as discovered choices. */
    private suspend fun loadGuestActionOptions(
        client: JsonApiClient,
        node: String,
        kind: String,
    ): Pair<JsonObject, String?> {
        val unavailable = mutableListOf<String>()
        var imageStorages: List<String> = emptyList()
        var isoStorages: List<String> = emptyList()
        if (kind == "qemu") {
            var storages: List<JsonObject> = emptyList()
            try {
                storages = data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage"))
                    .asArray().mapNotNull { it.asObjectOrNull() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailable += "node storage"
            }
            fun storageIds(contentName: String): List<String> = storages.asSequence()
                .filter { row ->
                    val content = row.string("content").orEmpty().split(',').map(String::trim)
                    val enabled = row.long("enabled")
                    val active = row.long("active")
                    contentName in content && (enabled == null || enabled != 0L) && (active == null || active != 0L)
                }
                .mapNotNull { it.string("storage") ?: it.string("id") }
                .distinct()
                .sorted()
                .toList()
            imageStorages = storageIds("images")
            isoStorages = storageIds("iso")
        }

        val isoVolumes = mutableListOf<String>()
        for (storage in isoStorages) {
            try {
                val volumes = data(client.get<JsonElement>(
                    "nodes/${pathSegment(node)}/storage/${pathSegment(storage)}/content?content=iso",
                )).asArray().mapNotNull { it.asObjectOrNull()?.string("volid") }
                isoVolumes += volumes
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailable += "$storage ISO volumes"
            }
        }

        val bridges = if (kind != "qemu") emptyList() else try {
            data(client.get<JsonElement>("nodes/${pathSegment(node)}/network")).asArray()
                .mapNotNull { it.asObjectOrNull() }
                .filter { it.string("type") == "bridge" }
                .mapNotNull { it.string("iface") }
                .distinct()
                .sorted()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            unavailable += "network bridges"
            emptyList()
        }

        val options = buildJsonObject {
            put("diskStorage", JsonArray(imageStorages.map(::JsonPrimitive)))
            put("moveStorage", JsonArray(imageStorages.map(::JsonPrimitive)))
            put("bridges", JsonArray(bridges.map(::JsonPrimitive)))
            put("isos", JsonArray(isoVolumes.distinct().sorted().map(::JsonPrimitive)))
        }
        val missingChoices = buildList {
            if (kind == "qemu" && imageStorages.isEmpty()) add("no active storage for VM images was discovered")
            if (kind == "qemu" && isoVolumes.isEmpty()) add("no ISO volumes were discovered")
            if (kind == "qemu" && bridges.isEmpty()) add("no network bridges were discovered")
        }
        val unavailableChoices = (unavailable + missingChoices).distinct()
        return options to unavailableChoices.takeIf { it.isNotEmpty() }?.let {
            "Some guest action choices are unavailable: ${it.joinToString()}."
        }
    }

    private suspend fun loadRrdHistory(client: JsonApiClient, endpoint: String, ranges: List<String>): RrdHistoryResult {
        val results = mutableListOf<FeatureItem>()
        val unavailableRanges = mutableListOf<String>()
        for (range in ranges) {
            val rows = try {
                val response = data(client.get<JsonElement>("$endpoint/rrddata?timeframe=$range&cf=AVERAGE"))
                val historyRows = response as? JsonArray
                    ?: throw IllegalStateException("Proxmox RRD history response was not a list")
                historyRows
                    .mapNotNull { it.asObjectOrNull() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                unavailableRanges += range
                continue
            }
            rows.forEachIndexed { index, point ->
                val time = point.long("time") ?: point.long("t")
                results += FeatureItem(
                    "$range:${time ?: index}", range,
                    "${time?.toString() ?: "Time unavailable"} · CPU ${formatCpuPercent(point.double("cpu")) ?: "unavailable"} · memory ${formatBytes(point.long("mem"))}",
                    fields = mapOf(
                        "Range" to range,
                        "Time" to time?.toString(),
                        "CPU fraction" to point.double("cpu")?.toString(),
                        "Memory bytes" to point.long("mem")?.toString(),
                        "Network in bytes/sec" to point.double("netin")?.toString(),
                        "Network out bytes/sec" to point.double("netout")?.toString(),
                        "Disk read bytes/sec" to point.double("diskread")?.toString(),
                        "Disk write bytes/sec" to point.double("diskwrite")?.toString(),
                    ),
                )
            }
        }
        return RrdHistoryResult(results, unavailableRanges)
    }

    private suspend fun loadStorageContent(client: JsonApiClient, featureId: String): FeatureContent {
        val parts = featureId.removePrefix("storage:").split(':', limit = 2)
        if (parts.size != 2 || parts.any { it.isBlank() }) return FeatureContent("Storage contents", warning = "Target format is storage:<node>:<storage>")
        val (node, storage) = parts
        val response = data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage/${pathSegment(storage)}/content"))
        val rows = response.asArray().mapNotNull { it.asObjectOrNull() }
        val total = rows.mapNotNull { it.long("size") }.sum()
        val pool = try {
            data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage")).asArray()
                .mapNotNull { it.asObjectOrNull() }
                .firstOrNull { it.string("storage") == storage || it.string("id") == storage }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        return FeatureContent("$storage on $node", rows.mapIndexed { index, item ->
            val volid = item.string("volid") ?: item.string("id") ?: "item-$index"
            FeatureItem("$node:$storage:$volid", item.string("volid") ?: volid.substringAfterLast('/'), item.string("content") ?: item.string("format"), status = item.string("content"), fields = mapOf(
                "Volume" to item.string("volid"), "Content type" to item.string("content"), "Format" to item.string("format"),
                "Size" to formatBytes(item.long("size")), "Guest ID" to item.int("vmid")?.toString(), "Date" to item.long("ctime")?.toString(),
                "Notes" to item.string("notes"), "Protected" to item.long("protected")?.let { if (it == 1L) "Yes" else "No" },
            ))
        }, fields = mapOf(
            "Item count" to rows.size.toString(),
            "Total listed size" to formatBytes(total),
            "Pool used bytes" to pool?.long("used")?.toString(),
            "Pool total bytes" to pool?.long("total")?.toString(),
            "Pool available bytes" to pool?.long("avail")?.toString(),
            "Pool type" to pool?.string("type"),
            "Pool status" to (pool?.string("status") ?: pool?.string("active")?.let { if (it == "1" || it.equals("true", true)) "online" else "offline" }),
        ))
    }

    private suspend fun loadDiskDetails(client: JsonApiClient, featureId: String): FeatureContent {
        val target = featureId.removePrefix("disk:")
        val separator = target.indexOf(':')
        if (separator <= 0 || separator == target.lastIndex) {
            return FeatureContent("Physical disk", warning = "Target format is disk:<node>:<device>")
        }
        val node = target.substring(0, separator)
        val device = target.substring(separator + 1)
        val disks = try {
            data(client.get<JsonElement>("nodes/${pathSegment(node)}/disks/list")).asArray()
                .mapNotNull { it.asObjectOrNull() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return FeatureContent("$device on $node", warning = "Disk details are unavailable on this node.")
        }
        val disk = disks.firstOrNull { (it.string("devpath") ?: it.string("dev")) == device }
            ?: return FeatureContent("$device on $node", warning = "This disk is no longer listed on the node.")
        return FeatureContent(
            "$device on $node",
            fields = mapOf(
                "Device" to device,
                "Node" to node,
                "Model" to disk.string("model"),
                "Capacity" to formatBytes(disk.long("size")),
                "Health" to disk.string("health"),
                "Wear" to disk.string("wearout"),
                "Temperature" to disk.string("temperature"),
                "Type" to disk.string("type"),
                "Serial" to disk.string("serial"),
            ),
        )
    }

    private suspend fun loadBackupJobs(client: JsonApiClient): FeatureContent {
        val jobs = data(client.get<JsonElement>("cluster/backup")).asArray().mapNotNull { it.asObjectOrNull() }
        val resources = try {
            data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            emptyList()
        }
        val nodes = resources.mapNotNull { it.string("node") }.distinct().sorted()
        val storageChoices = mutableListOf<JsonObject>()
        for (node in nodes) {
            val storages = try {
                data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage")).asArray().mapNotNull { it.asObjectOrNull() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                continue
            }
            storages.filter { storage ->
                val enabled = storage.long("enabled")
                val active = storage.long("active")
                val supportsBackup = storage.string("content").orEmpty().split(',').map(String::trim).contains("backup")
                (enabled == null || enabled != 0L) && (active == null || active != 0L) && supportsBackup
            }.forEach { storage ->
                val id = storage.string("storage") ?: storage.string("id") ?: return@forEach
                storageChoices += buildJsonObject {
                    put("id", JsonPrimitive("$node:$id"))
                    val available = storage.long("avail")
                    val total = storage.long("total")
                    put("label", JsonPrimitive(buildString {
                        append("$id on $node")
                        if (available != null) append(" · ${formatBytes(available)} free")
                        if (total != null) append(" / ${formatBytes(total)}")
                    }))
                }
            }
        }
        val storesByNode = storageChoices.mapNotNull { choice ->
            val pair = choice.string("id")?.split(':', limit = 2)?.takeIf { it.size == 2 } ?: return@mapNotNull null
            pair[0] to pair[1]
        }.groupBy({ it.first }, { it.second })
        val eligibleGuests = resources.mapNotNull { guest ->
            val kind = guest.string("type")?.takeIf { it in setOf("qemu", "lxc") } ?: return@mapNotNull null
            if (guest.long("template") == 1L) return@mapNotNull null
            val node = guest.string("node") ?: return@mapNotNull null
            val vmid = guest.int("vmid")?.toString() ?: return@mapNotNull null
            if (storesByNode[node].isNullOrEmpty()) return@mapNotNull null
            val id = "$kind:$node:$vmid"
            val name = guest.string("name") ?: "Guest $vmid"
            buildJsonObject {
                put("id", JsonPrimitive(id))
                put("label", JsonPrimitive("$name · ${kind.uppercase()} · $node · $vmid · ${guest.string("status") ?: "unknown"}"))
            }
        }
        val options = buildJsonObject {
            put("guests", JsonArray(eligibleGuests))
            put("storages", JsonArray(storageChoices))
        }
        val missingChoices = buildList {
            if (eligibleGuests.isEmpty()) add("no eligible guests with an active backup target were discovered")
            if (storageChoices.isEmpty()) add("no active storage with backup content was discovered")
        }
        val items = jobs.map { item ->
            val id = item.string("id") ?: item.string("vmid") ?: "unknown"
            val enabled = item.long("enabled") != 0L
            FeatureItem("job:$id", item.string("comment") ?: "Backup job $id", item.string("schedule"), if (enabled) "enabled" else "paused", mapOf(
                "Scope" to backupScope(item), "Guest IDs" to item.string("vmid"), "Excluded guest IDs" to item.string("exclude"),
                "Pool" to item.string("pool"), "Schedule" to item.string("schedule"), "Enabled" to if (enabled) "Yes" else "No",
                "Storage" to item.string("storage"), "Mode" to item.string("mode"), "Node" to item.string("node"),
                "Comment" to item.string("comment"), "Next run" to if (enabled) item.long("next-run")?.toString() else null,
            ))
        }
        return FeatureContent(
            "Scheduled backup jobs",
            items,
            fields = mapOf("Backup options JSON" to options.toString()),
            warning = missingChoices.takeIf { it.isNotEmpty() }?.let { "One-off backup choices are incomplete: ${it.joinToString()}." },
        )
    }

    private suspend fun loadGuestTaskHistory(client: JsonApiClient, featureId: String): FeatureContent {
        val target = parseProxmoxGuestRoute(featureId, "tasks:guest:")
            ?: return FeatureContent("Guest task history", warning = "Target format is tasks:guest:<node>:<qemu|lxc>:<vmid>")
        val (node, kind, vmid) = target
        val items = data(client.get<JsonElement>("nodes/${pathSegment(node)}/tasks?limit=100")).asArray()
            .mapNotNull { it.asObjectOrNull() }
            .filter { it.string("id") == vmid }
            .sortedWith(compareBy<JsonObject> { if (it.long("endtime") == null) 0 else 1 }.thenByDescending { it.long("starttime") ?: 0L })
            .map { item ->
                val status = when {
                    item.long("endtime") == null -> "running"
                    item.string("status") == "OK" -> "OK"
                    else -> "failed"
                }
                val upid = item.string("upid") ?: "unknown task"
                FeatureItem(
                    "$node:$upid",
                    item.string("type") ?: "Task",
                    "$node · $vmid",
                    status,
                    fields = mapOf(
                        "UPID" to upid,
                        "Node" to node,
                        "Target" to item.string("id"),
                        "Feature route" to "task:$node:$upid",
                        "Started" to item.long("starttime")?.toString(),
                        "Ended" to item.long("endtime")?.toString(),
                        "Duration seconds" to taskDuration(item)?.toString(),
                        "Result" to item.string("status"),
                    ),
                )
            }
        return FeatureContent(
            "Task history · ${if (kind == "qemu") "VM" else "container"} $vmid",
            items,
            fields = mapOf("Node" to node, "Guest ID" to vmid, "Task count" to items.size.toString()),
        )
    }

    private suspend fun loadBackupArchives(
        client: JsonApiClient,
        nodeFilter: String? = null,
        vmidFilter: String? = null,
    ): FeatureContent {
        val storageRows = data(client.get<JsonElement>("cluster/resources?type=storage")).asArray().mapNotNull { it.asObjectOrNull() }
            .filter { nodeFilter == null || it.string("node") == nodeFilter }
        val nodeCount = storageRows.mapNotNull { it.string("node") }.distinct().size
        val items = mutableListOf<FeatureItem>()
        val inaccessible = mutableListOf<String>()
        for (storageRow in storageRows) {
            val node = storageRow.string("node") ?: continue
            val storage = storageRow.string("storage") ?: storageRow.string("id") ?: continue
            val content = storageRow.string("content").orEmpty().split(',').map(String::trim)
            if (content.none { it == "backup" }) continue
            try {
                val rows = data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage/${pathSegment(storage)}/content?content=backup")).asArray()
                rows.mapNotNull { it.asObjectOrNull() }.forEach { item ->
                    if (vmidFilter != null && item.int("vmid")?.toString() != vmidFilter) return@forEach
                    val volid = item.string("volid") ?: return@forEach
                    items += archiveItem(node, storage, volid, item)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                inaccessible += "$node/$storage"
            }
        }
        return FeatureContent("Backup archives", items, fields = mapOf("Storage targets" to nodeCount.toString(), "Archive count" to items.size.toString()),
            warning = inaccessible.takeIf { it.isNotEmpty() }?.let { "Archive listing unavailable for ${it.joinToString()}" })
    }

    private suspend fun loadGuestBackupArchives(client: JsonApiClient, featureId: String): FeatureContent {
        val target = parseProxmoxGuestRoute(featureId, "backups:guest:")
            ?: return FeatureContent("Guest backups", warning = "Target format is backups:guest:<node>:<qemu|lxc>:<vmid>")
        val (node, kind, vmid) = target
        val archives = loadBackupArchives(client, nodeFilter = node, vmidFilter = vmid)
        return archives.copy(
            title = "Backups · ${if (kind == "qemu") "VM" else "container"} $vmid",
            fields = mapOf("Node" to node, "Guest ID" to vmid, "Archive count" to archives.items.size.toString()),
        )
    }

    private fun parseProxmoxGuestRoute(featureId: String, prefix: String): Triple<String, String, String>? {
        if (!featureId.startsWith(prefix)) return null
        val parts = featureId.removePrefix(prefix).split(':')
        if (parts.size != 3 || parts.any(String::isBlank) || parts[1] !in setOf("qemu", "lxc") || parts[2].toIntOrNull() == null) {
            return null
        }
        return Triple(parts[0], parts[1], parts[2])
    }

    private suspend fun loadBackupArchive(client: JsonApiClient, featureId: String): FeatureContent {
        val parts = featureId.removePrefix("backup:").split(':', limit = 3)
        if (parts.size != 3 || parts.any { it.isBlank() }) return FeatureContent("Backup archive", warning = "Target format is backup:<node>:<storage>:<volume ID>")
        val node = parts[0]
        val storage = parts[1]
        val volid = parts[2]
        val item = data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage/${pathSegment(storage)}/content/${pathSegment(volid)}")).asObject()
        return FeatureContent("Backup archive", listOf(archiveItem(node, storage, volid, item)), fields = mapOf(
            "Node" to node, "Storage" to storage, "Archive ID" to volid,
            "Saved configuration" to (item.string("config") ?: "Unavailable from the storage content API"),
        ))
    }

    private fun archiveItem(node: String, storage: String, volid: String, item: JsonObject) = FeatureItem(
        "archive:$node:$storage:$volid", volid.substringAfterLast('/'), item.string("content") ?: item.string("format"),
        if (item.long("protected") == 1L) "protected" else "available",
        mapOf("Node" to node, "Storage" to storage, "Volume" to volid, "Guest ID" to item.int("vmid")?.toString(), "Date" to item.long("ctime")?.toString(),
            "Size" to formatBytes(item.long("size")), "Notes" to item.string("notes"), "Protected" to item.long("protected")?.let { if (it == 1L) "Yes" else "No" }, "Format" to item.string("format")),
    )

    private suspend fun loadBackupCoverage(client: JsonApiClient): FeatureContent {
        val guests = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
            .filter { it.long("template") != 1L }
        val jobs = data(client.get<JsonElement>("cluster/backup")).asArray().mapNotNull { it.asObjectOrNull() }
        val items = guests.mapNotNull { guest ->
            val node = guest.string("node") ?: return@mapNotNull null
            val type = guest.string("type") ?: return@mapNotNull null
            val vmid = guest.int("vmid")?.toString() ?: return@mapNotNull null
            val related = jobs.filter { job -> jobIncludesGuest(job, vmid, guest.string("pool")) }
            val covered = related.any { it.long("enabled") != 0L }
            FeatureItem("$type:$node:$vmid", guest.string("name") ?: "Guest $vmid", "$type · $node · $vmid", when {
                covered -> "covered"
                related.isNotEmpty() -> "paused or disabled job only"
                else -> "no enabled backup job"
            }, mapOf("Guest ID" to vmid, "Matching jobs" to related.mapNotNull { it.string("id") }.joinToString().ifBlank { null }, "Coverage certainty" to if (guest.string("pool") != null && related.any { it.string("pool") != null }) "Pool scope could not be resolved" else "Guest ID scope"))
        }
        return FeatureContent("Backup coverage", items)
    }

    private suspend fun loadTaskLog(client: JsonApiClient, featureId: String): FeatureContent {
        val parts = featureId.removePrefix("task:").split(':', limit = 2)
        if (parts.size != 2) return FeatureContent("Task log", warning = "Target format is task:<node>:<UPID>")
        val (node, upid) = parts
        val status = try {
            data(client.get<JsonElement>("nodes/${pathSegment(node)}/tasks/${pathSegment(upid)}/status")).asObjectOrNull()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        val task = try {
            data(client.get<JsonElement>("nodes/${pathSegment(node)}/tasks?limit=100")).asArray()
                .mapNotNull { it.asObjectOrNull() }
                .firstOrNull { it.string("upid") == upid }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        val start = status?.long("starttime") ?: task?.long("starttime")
        val end = status?.long("endtime") ?: task?.long("endtime")
        val result = status?.string("exitstatus") ?: task?.string("status")
        val taskState = when {
            end == null || status?.string("status") == "running" -> "running"
            result == "OK" -> "succeeded"
            else -> "failed"
        }
        val rows = data(client.get<JsonElement>("nodes/${pathSegment(node)}/tasks/${pathSegment(upid)}/log?start=0&limit=1000")).asArray()
        return FeatureContent("Task log", rows.mapIndexed { index, row ->
            val item = row.asObjectOrNull()
            val line = item?.string("t") ?: item?.string("msg") ?: (row as? JsonPrimitive)?.contentOrNull ?: ""
            FeatureItem(index.toString(), "Line ${index + 1}", line)
        }, fields = mapOf(
            "Node" to node,
            "UPID" to upid,
            "State" to taskState,
            "Target" to (task?.string("id") ?: status?.string("id")),
            "Feature route" to "task:$node:$upid",
            "Task type" to (task?.string("type") ?: status?.string("type")),
            "Started" to start?.toString(),
            "Ended" to end?.toString(),
            "Duration seconds" to if (start != null && end != null) (end - start).coerceAtLeast(0L).toString() else null,
            "Result" to result,
        ))
    }

    private suspend fun loadSnapshots(client: JsonApiClient, featureId: String): FeatureContent {
        val target = featureId.removePrefix("snapshots:").split(':')
        if (target.size != 3) return FeatureContent("Snapshots", warning = "Target format is snapshots:<node>:<qemu|lxc>:<vmid>")
        val (node, kind, vmid) = target
        if (kind !in setOf("qemu", "lxc") || vmid.toIntOrNull() == null) return FeatureContent("Snapshots", warning = "Choose a valid VM or container")
        val guest = "nodes/${pathSegment(node)}/$kind/$vmid"
        val guestStatus = try {
            data(client.get<JsonElement>("$guest/status/current")).asObject().string("status")
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
        val snapshots = data(client.get<JsonElement>("$guest/snapshot")).asArray().mapNotNull { it.asObjectOrNull() }
            .sortedWith(compareBy<JsonObject> { it.string("parent") ?: "" }.thenByDescending { it.long("snaptime") ?: 0L })
        val childrenByParent = snapshots.mapNotNull { item ->
            val parent = item.string("parent") ?: return@mapNotNull null
            val child = item.string("name") ?: return@mapNotNull null
            parent to child
        }.groupBy({ it.first }, { it.second })
        return FeatureContent("Snapshots", snapshots.map { item ->
            val name = item.string("name") ?: "Unknown snapshot"
            val isCurrent = name == "current" || item.long("current") == 1L
            FeatureItem(name, if (isCurrent) "Current state" else name,
                "${item.string("description") ?: "No description"} · ${item.long("snaptime")?.toString() ?: "Date unavailable"}",
                if (isCurrent) "current" else null,
                mapOf(
                    "Snapshot" to name,
                    "Parent" to item.string("parent"),
                    "Child snapshots" to childrenByParent[name]?.sorted()?.joinToString(", ").orEmpty().ifBlank { "None" },
                    "Guest status" to guestStatus,
                    "Created" to item.long("snaptime")?.toString(),
                    "Memory state" to item.long("vmstate")?.let { if (it == 1L) "Included" else "Not included" },
                    "Description" to item.string("description"),
                ))
        }, fields = mapOf("Guest status" to guestStatus))
    }

    private suspend fun loadFirewall(client: JsonApiClient, featureId: String): FeatureContent {
        val target = featureId.removePrefix("firewall:").split(':')
        if (target.size != 3) return FeatureContent("Guest firewall", warning = "Select a guest to view its firewall rules")
        val (node, kind, vmid) = target
        val rules = data(client.get<JsonElement>("nodes/${pathSegment(node)}/$kind/$vmid/firewall/rules")).asArray()
        val options = data(client.get<JsonElement>("nodes/${pathSegment(node)}/$kind/$vmid/firewall/options")).asObjectOrNull()
        return FeatureContent(
            "Guest firewall",
            rules.mapIndexed { index, rule ->
                val item = rule.asObjectOrNull() ?: JsonObject(emptyMap())
                val position = item.int("pos")?.toString() ?: index.toString()
                FeatureItem(position, "${item.string("type") ?: "IN"} · ${item.string("action") ?: "ACCEPT"}", item.string("macro") ?: item.string("dport") ?: item.string("proto"), if (item.long("enable") == 0L) "disabled" else "enabled", mapOf(
                    "Direction" to item.string("type"), "Action" to item.string("action"), "Protocol" to item.string("proto"),
                    "Port" to item.string("dport"), "Source" to item.string("source"), "Destination" to item.string("dest"),
                    "Macro" to item.string("macro"), "Comment" to item.string("comment"), "Enabled" to if (item.long("enable") == 0L) "No" else "Yes",
                ))
            },
            fields = mapOf(
                "Enabled" to options?.long("enable")?.let { if (it == 1L) "Yes" else "No" },
                "Inbound" to options?.string("policy_in"), "Outbound" to options?.string("policy_out"),
                "Log level inbound" to options?.string("log_level_in"), "Log level outbound" to options?.string("log_level_out"),
                "DHCP" to options?.string("dhcp"), "NDP" to options?.string("ndp"), "MAC filter" to options?.string("macfilter"),
            ),
        )
    }

    private suspend fun createClient(profile: ConnectionProfile, credentials: CredentialPayload): JsonApiClient {
        require(!profile.isDemo) { "Demo profiles use the local sample adapter and cannot make Proxmox API requests" }
        val authentication = authenticateProxmox(profile, credentials)
        return JsonApiClient(
            profile,
            basePath = "api2/json",
            defaultHeaders = authentication.headers,
            secretValues = authentication.secretValues,
            csrfPreventionToken = authentication.csrfPreventionToken,
        )
    }

    private fun normalizeProxmoxEndpoint(endpoint: String): String {
        val parsed = parseEndpoint(endpoint)
        val port = parsed.port ?: 8006
        return "https://${parsed.host}:$port${parsed.basePath}"
    }

    private fun actionRoute(action: PanelAction, params: Map<String, String>): Triple<String, String, Map<String, String>> {
        val targetGuest = action.targetId?.let(::guestContextFromId).orEmpty()
        val node = params["node"] ?: targetGuest["node"]
        val kind = params["kind"] ?: targetGuest["kind"] ?: "qemu"
        val vmid = params["vmid"] ?: targetGuest["vmid"]
        require(kind in setOf("qemu", "lxc")) { "Guest kind must be qemu or lxc" }
        val guest = if (action.id.startsWith("node.") || action.id.startsWith("backup-job.") || action.id.startsWith("backup.archive.") || action.id.startsWith("backup.file.") || action.id == "replication.run") {
            ""
        } else {
            "nodes/${pathSegment(node ?: throw IllegalArgumentException("Select a Proxmox node"))}/$kind/${vmid ?: throw IllegalArgumentException("Select a guest")}"
        }
        val actionName = action.id.substringAfterLast('.')
        val route = when (action.id) {
            "node.reboot" -> Triple("POST", "nodes/${pathSegment(params["node"] ?: action.targetId ?: throw IllegalArgumentException("Select a node"))}/status", mapOf("command" to "reboot"))
            "node.shutdown" -> Triple("POST", "nodes/${pathSegment(params["node"] ?: action.targetId ?: throw IllegalArgumentException("Select a node"))}/status", mapOf("command" to "shutdown"))
            "guest.start", "vm.start", "lxc.start" -> Triple("POST", "$guest/status/start", emptyMap())
            "guest.shutdown", "vm.shutdown", "lxc.shutdown" -> Triple("POST", "$guest/status/shutdown", emptyMap())
            "guest.reboot", "vm.reboot", "lxc.reboot" -> Triple("POST", "$guest/status/reboot", emptyMap())
            "guest.stop", "vm.stop", "lxc.stop" -> Triple("POST", "$guest/status/stop", emptyMap())
            "guest.reset", "vm.reset" -> Triple("POST", "$guest/status/reset", emptyMap())
            "guest.suspend", "vm.suspend" -> Triple("POST", "$guest/status/suspend", emptyMap())
            "guest.resume", "vm.resume" -> Triple("POST", "$guest/status/resume", emptyMap())
            "guest.create-vm" -> Triple("POST", "nodes/${pathSegment(node ?: throw IllegalArgumentException("Select a node"))}/qemu", params - setOf("node", "kind", "disk", "diskSize", "storage", "diskBus", "bus", "iso", "bridge", "vlan", "nic", "trim", "ssd", "iothread"))
            "guest.create-lxc" -> Triple("POST", "nodes/${pathSegment(node ?: throw IllegalArgumentException("Select a node"))}/lxc", params - setOf("node", "kind", "storage", "disk", "diskSize", "rootfsSize", "bridge", "ip", "gateway", "gw", "vlan", "nesting"))
            "guest.configure" -> Triple("PUT", "$guest/config", params - setOf("node", "kind", "vmid"))
            "guest.delete" -> Triple("DELETE", guest, mapOf("purge" to "1"))
            "guest.convert-template", "vm.convert-template", "lxc.convert-template" -> Triple("POST", "$guest/template", emptyMap())
            "guest.clone" -> Triple("POST", "$guest/clone", params - setOf("node", "kind", "vmid"))
            "guest.migrate" -> Triple("POST", "$guest/migrate", params - setOf("node", "kind", "vmid"))
            "guest.disk.add" -> Triple("PUT", "$guest/config", params - setOf("node", "kind", "vmid", "slot", "storage", "size", "bus", "ssd", "trim", "iothread"))
            "guest.disk.detach" -> Triple("PUT", "$guest/config", mapOf("delete" to (params["disk"] ?: throw IllegalArgumentException("Select an attached disk"))))
            "guest.network.configure" -> Triple("PUT", "$guest/config", params - setOf("node", "kind", "vmid", "key", "model", "bridge", "vlan", "firewall"))
            "guest.media.mount" -> {
                val device = params["device"] ?: throw IllegalArgumentException("Select a CD/DVD device")
                val iso = params["iso"] ?: throw IllegalArgumentException("Choose an ISO image")
                Triple("PUT", "$guest/config", mapOf(device to "$iso,media=cdrom"))
            }
            "guest.media.eject" -> {
                val device = params["device"] ?: throw IllegalArgumentException("Select a CD/DVD device")
                Triple("PUT", "$guest/config", mapOf(device to "none,media=cdrom"))
            }
            "guest.resize-disk", "disk.resize" -> Triple("PUT", "$guest/resize", params - setOf("node", "kind", "vmid"))
            "guest.move-disk", "disk.move" -> Triple("POST", "$guest/move_disk", params - setOf("node", "kind", "vmid"))
            "snapshot.create" -> Triple("POST", "$guest/snapshot", params - setOf("node", "kind", "vmid"))
            "snapshot.rollback" -> Triple("POST", "$guest/snapshot/${pathSegment(params["snapshot"] ?: throw IllegalArgumentException("Select a snapshot"))}/rollback", emptyMap())
            "snapshot.delete" -> Triple("DELETE", "$guest/snapshot/${pathSegment(params["snapshot"] ?: throw IllegalArgumentException("Select a snapshot"))}", emptyMap())
            "snapshot.update" -> Triple("PUT", "$guest/snapshot/${pathSegment(params["snapshot"] ?: throw IllegalArgumentException("Select a snapshot"))}/config", params - setOf("node", "kind", "vmid", "snapshot"))
            "firewall.options" -> Triple("PUT", "$guest/firewall/options", params - setOf("node", "kind", "vmid"))
            "firewall.create-rule" -> Triple("POST", "$guest/firewall/rules", params - setOf("node", "kind", "vmid"))
            "firewall.delete-rule", "firewall.rule.delete" -> Triple("DELETE", "$guest/firewall/rules/${params["pos"] ?: throw IllegalArgumentException("Select a firewall rule")}", emptyMap())
            "firewall.rule.enable", "firewall.rule.disable" -> Triple("PUT", "$guest/firewall/rules/${params["pos"] ?: throw IllegalArgumentException("Select a firewall rule")}", mapOf("enable" to if (actionName == "enable") "1" else "0"))
            "backup.create" -> {
                val backupParams = (params - setOf("node", "kind")).toMutableMap()
                backupParams.remove("notes")?.let { backupParams["notes-template"] = it }
                Triple("POST", "nodes/${pathSegment(node ?: throw IllegalArgumentException("Select a node"))}/vzdump", backupParams)
            }
            "backup.archive.notes", "backup.archive.protection", "backup.file.update", "backup.file.notes", "backup.file.protection" -> {
                val archive = archiveTarget(params, action.targetId)
                val values = (params - setOf("node", "kind", "vmid", "storage", "volid", "archive", "confirm", "confirmArchive", "confirmId", "confirmVmid"))
                    .mapValues { (key, value) -> if (key == "protected") value.toBooleanSettingValue() else value }
                Triple("PUT", "nodes/${pathSegment(params["node"] ?: archive.first)}/storage/${pathSegment(archive.second)}/content/${pathSegment(archive.third)}", values)
            }
            "backup.archive.delete", "backup.file.delete" -> {
                val archive = archiveTarget(params, action.targetId)
                Triple("DELETE", "nodes/${pathSegment(archive.first)}/storage/${pathSegment(archive.second)}/content/${pathSegment(archive.third)}", emptyMap())
            }
            "backup.archive.restore", "backup.file.restore" -> {
                val archive = archiveTarget(params, action.targetId)
                val restoreKind = params["kind"] ?: throw IllegalArgumentException("Select a VM or container kind")
                require(restoreKind in setOf("qemu", "lxc")) { "Restore kind must be qemu or lxc" }
                val restoreId = params["vmid"] ?: throw IllegalArgumentException("Enter the exact guest ID")
                Triple("POST", "nodes/${pathSegment(params["node"] ?: archive.first)}/$restoreKind", (params - setOf("node", "kind", "storage", "volid", "archive", "confirm", "confirmArchive", "confirmId", "confirmVmid")) + mapOf("vmid" to restoreId, "archive" to archive.third))
            }
            "replication.run" -> Triple("POST", "cluster/replication/${pathSegment(params["id"] ?: action.targetId ?: throw IllegalArgumentException("Select a replication job"))}/schedule_now", emptyMap())
            "backup-job.enable", "backup-job.pause" -> Triple("PUT", "cluster/backup/${pathSegment(params["id"] ?: action.targetId?.removePrefix("job:") ?: throw IllegalArgumentException("Select a backup job"))}", mapOf("enabled" to if (actionName == "enable") "1" else "0"))
            else -> throw IllegalArgumentException("Unsupported Proxmox action: ${action.id}")
        }
        return route
    }

    private fun normalizeVmCreateParams(input: Map<String, String>): Map<String, String> {
        val params = input.filterValues { it.isNotBlank() }.toMutableMap()
        val id = params["vmid"]?.toIntOrNull() ?: throw IllegalArgumentException("Enter a numeric guest ID")
        require(id >= 100) { "Guest ID must be at least 100" }
        params["vmid"] = id.toString()
        require(params["memory"] != null) { "Enter VM memory in MiB" }
        require(params["cores"] != null) { "Enter the VM CPU core count" }
        params["memory"]?.let { requirePositiveInt(it, "Memory") }
        params["cores"]?.let { requirePositiveInt(it, "CPU cores") }
        params["sockets"]?.let { requirePositiveInt(it, "CPU sockets") }

        val diskSize = params["diskSize"] ?: params["disk"]
        val storage = params["storage"]
        require(diskSize != null) { "Enter the VM disk size" }
        require(storage != null) { "Choose storage for the VM disk" }
        val bus = params["diskBus"] ?: params["bus"] ?: "scsi"
        require(bus in setOf("ide", "sata", "scsi", "virtio")) { "Choose a supported disk bus" }
        params["bios"]?.let { require(it in setOf("seabios", "ovmf")) { "Choose SeaBIOS or OVMF" } }
        params["machine"]?.let { require(Regex("^[A-Za-z0-9._+-]{1,64}$").matches(it)) { "Enter a valid machine type" } }
        params["description"]?.let { require(it.length <= 8192) { "Description must be 8192 characters or fewer" } }
        var diskDevice: String? = null
        if (diskSize != null) {
            require(storage != null) { "Choose storage for the VM disk" }
            requirePositiveSize(diskSize, "Disk size")
            diskDevice = "${bus}0"
            val driveParts = mutableListOf("$storage:$diskSize")
            if (params["ssd"]?.toBooleanSetting() == true) driveParts += "ssd=1"
            if (params["trim"]?.toBooleanSetting() == true) driveParts += "discard=on"
            params["iothread"]?.let { require(it.isBooleanSettingInput()) { "I/O thread must be enabled or disabled" } }
            if (params["iothread"]?.toBooleanSetting() == true) {
                require(bus in setOf("scsi", "virtio")) { "I/O thread is supported only for SCSI or VirtIO disks" }
                driveParts += "iothread=1"
            }
            params[diskDevice!!] = driveParts.joinToString(",")
        }
        if (bus == "scsi") params.putIfAbsent("scsihw", "virtio-scsi-pci")
        params["cpuType"]?.let { params["cpu"] = it }
        params.remove("cpuType")
        params["iso"]?.let { iso ->
            require(iso.contains(":") && iso.contains('/')) { "Choose a valid ISO volume" }
            params["ide2"] = "$iso,media=cdrom"
            params["boot"] = if (diskDevice != null) "order=ide2;$diskDevice" else "order=ide2"
        }
        val bridge = params["bridge"]
        val vlan = params["vlan"]?.takeIf { it.isNotBlank() }
        if (vlan != null) require(vlan.toIntOrNull()?.let { it in 1..4094 } == true) { "VLAN must be between 1 and 4094" }
        if (bridge != null || params["nic"] != null || vlan != null) {
            val model = params["nic"] ?: "virtio"
            require(model in setOf("e1000", "e1000-82540em", "e1000-82544gc", "e1000-82545em", "i82551", "i82557b", "i82559er", "ne2k_isa", "ne2k_pci", "pcnet", "rtl8139", "virtio", "vmxnet3")) {
                "Choose a supported network model"
            }
            params["net0"] = buildList {
                add(model)
                bridge?.let { add("bridge=$it") }
                vlan?.let { add("tag=$it") }
            }.joinToString(",")
        }
        listOf("onboot", "agent", "start").forEach { key -> params[key]?.let {
            require(it.isBooleanSettingInput()) { "$key must be enabled or disabled" }
            params[key] = it.toBooleanSettingValue()
        } }
        return params
    }

    private fun normalizeLxcCreateParams(input: Map<String, String>): Map<String, String> {
        val params = input.filterValues { it.isNotBlank() }.toMutableMap()
        val id = params["vmid"]?.toIntOrNull() ?: throw IllegalArgumentException("Enter a numeric container ID")
        require(id >= 100) { "Container ID must be at least 100" }
        params["vmid"] = id.toString()
        val hostname = params["hostname"]?.trim().orEmpty()
        require(hostname.isNotBlank() && HOSTNAME_PATTERN.matches(hostname)) { "Enter a valid container hostname" }
        params["hostname"] = hostname
        params["memory"]?.let { requirePositiveInt(it, "Memory") }
        params["cores"]?.let { requirePositiveInt(it, "CPU cores") }
        params["swap"]?.let { require(it.toLongOrNull() != null && it.toLong() >= 0L) { "Swap must be zero or a positive integer" } }
        val password = params["password"]
        val sshKey = params["ssh-public-keys"] ?: params["sshPublicKey"]
        require(!password.isNullOrBlank() || !sshKey.isNullOrBlank()) { "Enter a root password or an SSH public key" }
        if (!password.isNullOrBlank()) require(password.length >= 5) { "Root password must contain at least five characters" }
        if (!sshKey.isNullOrBlank()) {
            require(SSH_KEY_PATTERN.matches(sshKey.trim())) { "Enter a valid SSH public key" }
            params["ssh-public-keys"] = sshKey.trim()
        }
        params.remove("sshPublicKey")
        val unprivileged = params["unprivileged"] ?: "1"
        require(unprivileged.isBooleanSettingInput()) { "Unprivileged mode must be enabled or disabled" }
        params["unprivileged"] = unprivileged.toBooleanSettingValue()

        val disk = params["rootfsSize"] ?: params["diskSize"] ?: params["disk"]
        val storage = params["storage"]
        require(disk != null) { "Enter the container root disk size" }
        require(storage != null) { "Choose storage for the container root disk" }
        require(params["ostemplate"]?.contains(":") == true && params["ostemplate"]?.contains('/') == true) { "Choose an available container template" }
        requirePositiveSize(disk, "Root disk size")
        params["rootfs"] = "$storage:$disk"
        val requestedNet = params["net0"]?.trim().orEmpty()
        val rawIp = params["ip"]?.trim()?.takeIf { it.isNotBlank() }
            ?: requestedNet.split(',').firstOrNull { it.trim().startsWith("ip=") }?.substringAfter('=')?.trim()?.takeIf { it.isNotBlank() }
            ?: "dhcp"
        val isDhcp = rawIp.equals("dhcp", ignoreCase = true)
        if (!isDhcp) require(validIpv4Cidr(rawIp)) { "Enter a valid static IPv4 address with CIDR, such as 192.0.2.10/24" }
        val gateway = params["gateway"] ?: params["gw"] ?: requestedNet.split(',').firstOrNull { it.trim().startsWith("gw=") }?.substringAfter('=')?.trim()
        if (!isDhcp && !gateway.isNullOrBlank()) require(validIpv4(gateway)) { "Enter a valid IPv4 gateway" }
        val vlan = params["vlan"]?.takeIf { it.isNotBlank() } ?: requestedNet.split(',').firstOrNull { it.trim().startsWith("tag=") }?.substringAfter('=')?.trim()
        if (vlan != null) require(vlan.toIntOrNull()?.let { it in 1..4094 } == true) { "VLAN must be between 1 and 4094" }
        val nameserver = params["nameserver"]?.trim()?.takeIf { it.isNotBlank() }
        if (nameserver != null) require(nameserver.split(',').all { validIpv4(it.trim()) || HOSTNAME_PATTERN.matches(it.trim()) }) { "Enter valid IPv4 addresses or hostnames for nameservers" }
        val bridge = params["bridge"]?.takeIf { it.isNotBlank() } ?: requestedNet.split(',').firstOrNull { it.trim().startsWith("bridge=") }?.substringAfter('=')?.trim()?.takeIf { it.isNotBlank() } ?: "vmbr0"
        val net0 = buildList {
            add("name=eth0")
            add("bridge=$bridge")
            add("ip=$rawIp")
            if (!isDhcp && !gateway.isNullOrBlank()) add("gw=$gateway")
            vlan?.let { add("tag=$it") }
        }.joinToString(",")
        params["net0"] = net0
        if (nameserver != null) params["nameserver"] = nameserver
        params["nesting"]?.let { require(it.isBooleanSettingInput()) { "Nesting must be enabled or disabled" } }
        if (params["nesting"]?.toBooleanSetting() == true) {
            val features = params["features"].orEmpty().split(',').filter { it.isNotBlank() }.toMutableSet()
            features += "nesting=1"
            params["features"] = features.joinToString(",")
        }
        params.remove("ip")
        listOf("onboot", "start").forEach { key -> params[key]?.let {
            require(it.isBooleanSettingInput()) { "$key must be enabled or disabled" }
            params[key] = it.toBooleanSettingValue()
        } }
        params.remove("disk")
        params.remove("diskSize")
        params.remove("rootfsSize")
        params.remove("bridge")
        params.remove("gateway")
        params.remove("gw")
        params.remove("vlan")
        params.remove("nesting")
        return params
    }

    private fun archiveTarget(params: Map<String, String>, targetId: String?): Triple<String, String, String> {
        val node = params["node"]
        val storage = params["storage"]
        val volid = params["volid"] ?: params["archive"]
        if (node != null && storage != null && volid != null) return Triple(node, storage, volid)
        val parts = targetId?.removePrefix("archive:")?.split(':', limit = 3)
        require(parts?.size == 3 && parts.all { it.isNotBlank() }) { "Select a backup archive" }
        return Triple(parts[0], parts[1], parts[2])
    }

    private fun guestContextFromId(id: String): Map<String, String> {
        val parts = id.split(':')
        val context = when {
            parts.size == 3 && parts[0] in setOf("qemu", "lxc") -> mapOf("kind" to parts[0], "node" to parts[1], "vmid" to parts[2])
            parts.size == 4 && parts[0] in setOf("guest", "snapshots", "firewall") -> mapOf("node" to parts[1], "kind" to parts[2], "vmid" to parts[3])
            else -> emptyMap()
        }
        return context.takeIf { it["kind"] in setOf("qemu", "lxc") && it["vmid"]?.toIntOrNull() != null } ?: emptyMap()
    }

    private suspend fun requireNodeStorageContent(client: JsonApiClient, node: String, storage: String, content: String) {
        val rows = data(client.get<JsonElement>("nodes/${pathSegment(node)}/storage")).asArray().mapNotNull { it.asObjectOrNull() }
        val row = rows.firstOrNull { (it.string("storage") ?: it.string("id")) == storage }
            ?: throw IllegalArgumentException("Storage $storage is not available on node $node")
        val supported = row.string("content").orEmpty().split(',').map(String::trim)
        require(content in supported) { "Storage $storage does not support $content content on node $node" }
        require(row.long("enabled") != 0L && row.long("active") != 0L) { "Storage $storage is not active on node $node" }
    }

    private suspend fun requireNodeVolume(client: JsonApiClient, node: String, volumeId: String, content: String) {
        val storage = volumeId.substringBefore(':', "")
        require(storage.isNotBlank() && volumeId.contains(':')) { "Choose a valid $content volume" }
        requireNodeStorageContent(client, node, storage, content)
        val rows = data(client.get<JsonElement>(
            "nodes/${pathSegment(node)}/storage/${pathSegment(storage)}/content?content=${pathSegment(content)}",
        )).asArray().mapNotNull { it.asObjectOrNull() }
        require(rows.any { it.string("volid") == volumeId }) { "Volume $volumeId is not available on node $node" }
    }

    private suspend fun requireNodeBridge(client: JsonApiClient, node: String, bridge: String) {
        val rows = data(client.get<JsonElement>("nodes/${pathSegment(node)}/network")).asArray().mapNotNull { it.asObjectOrNull() }
        require(rows.any { it.string("type") == "bridge" && it.string("iface") == bridge }) { "Bridge $bridge is not configured on node $node" }
    }

    private suspend fun requireNodeCpuType(client: JsonApiClient, node: String, cpuType: String) {
        val rows = data(client.get<JsonElement>("nodes/${pathSegment(node)}/capabilities/qemu/cpu")).asArray()
        val available = rows.mapNotNull { row -> row.asObjectOrNull()?.string("name") ?: (row as? JsonPrimitive)?.contentOrNull }
        require(cpuType in available) { "CPU type $cpuType is not available on node $node" }
    }

    private suspend fun validateActionEligibility(
        client: JsonApiClient,
        action: PanelAction,
        params: Map<String, String>,
    ) {
        val targetContext = guestContextFromId(action.targetId.orEmpty())
        val context = targetContext + params.filterKeys { it in setOf("node", "kind", "vmid") }
        if (action.id == "node.reboot" || action.id == "node.shutdown") {
            val node = params["node"] ?: action.targetId ?: throw IllegalArgumentException("Select a node")
            require(params["confirmTarget"] == node) { "Enter the exact node name to confirm this power action" }
            val nodes = data(client.get<JsonElement>("cluster/resources?type=node")).asArray().mapNotNull { it.asObjectOrNull() }
            require(nodes.any { (it.string("node") ?: it.string("id")) == node && it.string("status") == "online" }) {
                "Node power actions are available only for online nodes"
            }
            return
        }

        val guestActionIds = setOf(
            "guest.delete", "guest.configure", "guest.clone", "guest.migrate",
            "guest.disk.add", "guest.disk.detach", "guest.move-disk", "guest.resize-disk", "disk.move", "disk.resize",
            "guest.network.configure", "guest.media.mount", "guest.media.eject",
            "snapshot.create", "snapshot.update", "snapshot.delete", "snapshot.rollback",
            "firewall.rule.enable", "firewall.rule.disable", "firewall.rule.delete", "firewall.delete-rule", "firewall.create-rule", "firewall.options",
        )
        if (action.id !in guestActionIds) return
        val node = context["node"] ?: throw IllegalArgumentException("Select a Proxmox node")
        val kind = context["kind"] ?: throw IllegalArgumentException("Select a guest kind")
        val vmid = context["vmid"] ?: throw IllegalArgumentException("Select a guest")
        require(kind in setOf("qemu", "lxc") && vmid.toIntOrNull() != null) { "Select a valid VM or container" }
        val resources = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
        val resource = resources.firstOrNull { it.string("node") == node && it.string("type") == kind && it.int("vmid")?.toString() == vmid }
            ?: throw IllegalArgumentException("Guest $vmid was not found on node $node")
        val state = resource.string("status") ?: "unknown"
        val template = resource.long("template") == 1L
        val guest = "nodes/${pathSegment(node)}/$kind/$vmid"
        val config = if (action.id in setOf(
                "guest.configure", "guest.disk.add", "guest.disk.detach", "guest.move-disk", "guest.resize-disk", "disk.move", "disk.resize",
                "guest.network.configure", "guest.media.mount", "guest.media.eject",
            )) data(client.get<JsonElement>("$guest/config")).asObject() else JsonObject(emptyMap())

        when (action.id) {
            "guest.delete" -> {
                require(state == "stopped") { "Stop the guest before deleting it" }
                require(params["confirmTarget"] == vmid) { "Enter guest ID $vmid to confirm deletion" }
            }
            "guest.configure" -> {
                require(state == "stopped" && !template) { "Guest hardware settings can be changed only while a non-template guest is stopped" }
                require(kind == "qemu" || params.keys.none { it in QEMU_ONLY_GUEST_CONFIG_KEYS }) { "These hardware settings are available for QEMU guests only" }
                val memory = params["memory"]?.toLongOrNull() ?: config.long("memory")
                params["balloon"]?.toLongOrNull()?.let { balloon -> memory?.let { require(balloon <= it) { "Balloon memory cannot exceed assigned memory" } } }
            }
            "guest.disk.add" -> {
                require(kind == "qemu" && state == "stopped" && !template) { "Add a disk only to a stopped QEMU virtual machine" }
                val slot = params["slot"] ?: throw IllegalArgumentException("Choose a disk slot")
                require(config[slot] == null) { "Disk slot $slot is already in use" }
                requireNodeStorageContent(client, node, params["storage"] ?: throw IllegalArgumentException("Choose disk storage"), "images")
            }
            "guest.disk.detach" -> {
                require(kind == "qemu" && state == "stopped" && !template) { "Detach disks only from a stopped QEMU virtual machine" }
                val disk = params["disk"] ?: throw IllegalArgumentException("Select an attached disk")
                require(Regex("^(ide|sata|scsi|virtio)\\d+$").matches(disk) && config[disk] != null) { "Select an attached disk device" }
                require(!config[disk].toString().contains("media=cdrom", ignoreCase = true)) { "Use the CD/DVD eject action for optical media" }
            }
            "guest.resize-disk", "disk.resize" -> {
                require(!template && state != "unknown") { "Disk resize is unavailable for this guest" }
                val disk = params["disk"] ?: throw IllegalArgumentException("Select a disk")
                val supported = if (kind == "lxc") disk == "rootfs" && config[disk] != null else
                    Regex("^(ide|sata|scsi|virtio)\\d+$").matches(disk) && config[disk] != null && !config[disk].toString().contains("media=cdrom", ignoreCase = true)
                require(supported) { "Select an attached disk that can be resized" }
            }
            "guest.move-disk", "disk.move" -> {
                require(kind == "qemu" && state == "stopped" && !template) { "Move disks only from a stopped QEMU virtual machine" }
                val disk = params["disk"] ?: throw IllegalArgumentException("Select a disk")
                require(Regex("^(ide|sata|scsi|virtio)\\d+$").matches(disk) && config[disk] != null && !config[disk].toString().contains("media=cdrom", ignoreCase = true)) {
                    "Select an attached QEMU disk"
                }
                requireNodeStorageContent(client, node, params["storage"] ?: throw IllegalArgumentException("Choose destination storage"), "images")
            }
            "guest.network.configure" -> {
                require(kind == "qemu" && state == "stopped" && !template) { "Network settings can be changed only for a stopped QEMU virtual machine" }
                val key = params["key"] ?: throw IllegalArgumentException("Select a network device")
                require(config[key] != null) { "Select an existing network device" }
            }
            "guest.media.mount", "guest.media.eject" -> {
                require(kind == "qemu" && state == "stopped" && !template) { "Change CD/DVD media only for a stopped QEMU virtual machine" }
                val device = params["device"] ?: throw IllegalArgumentException("Select a CD/DVD device")
                require(Regex("^(ide|sata|scsi)\\d+$").matches(device)) { "Select a valid CD/DVD device" }
                val current = config[device]?.toString().orEmpty()
                if (action.id == "guest.media.eject") require(current.contains("media=cdrom", ignoreCase = true)) { "The selected device does not contain CD/DVD media" }
                else {
                    require(current.isBlank() || current.contains("media=cdrom", ignoreCase = true)) { "Choose a configured CD/DVD device" }
                    requireNodeVolume(client, node, params["iso"] ?: throw IllegalArgumentException("Choose an ISO image"), "iso")
                }
            }
            "guest.clone" -> {
                require(!template || state == "stopped") { "The source guest is not available for cloning" }
                require(state !in setOf("running", "paused", "unknown")) { "Stop the source guest before cloning it" }
                val newId = params["newid"]?.toIntOrNull() ?: throw IllegalArgumentException("Enter a numeric guest ID")
                require(newId >= 100 && resources.none { it.int("vmid") == newId }) { "Guest ID $newId is unavailable" }
                val destination = params["target"] ?: node
                val nodes = data(client.get<JsonElement>("cluster/resources?type=node")).asArray().mapNotNull { it.asObjectOrNull() }
                require(nodes.any { (it.string("node") ?: it.string("id")) == destination && it.string("status") == "online" }) { "Choose an online destination node" }
                if (params["full"] == "1") requireNodeStorageContent(client, destination, params["storage"] ?: throw IllegalArgumentException("Choose destination storage for a full clone"), "images")
                params["snapname"]?.let { snapshot ->
                    val snapshots = data(client.get<JsonElement>("$guest/snapshot")).asArray().mapNotNull { it.asObjectOrNull()?.string("name") }
                    require(snapshot in snapshots && snapshot != "current") { "Choose an available snapshot" }
                }
            }
            "guest.migrate" -> {
                require(!template && state in setOf("running", "stopped")) { "This guest cannot be migrated in its current state" }
                val destination = params["target"] ?: throw IllegalArgumentException("Choose a destination node")
                require(destination != node) { "Choose a different destination node" }
                val nodes = data(client.get<JsonElement>("cluster/resources?type=node")).asArray().mapNotNull { it.asObjectOrNull() }
                require(nodes.any { (it.string("node") ?: it.string("id")) == destination && it.string("status") == "online" }) { "Choose an online destination node" }
                if (params["online"] == "1") require(kind == "qemu" && state == "running") { "Live migration is available only for a running QEMU virtual machine" }
            }
            "snapshot.create" -> {
                require(!template && state in setOf("running", "stopped")) { "Snapshots are unavailable for this guest state" }
                val name = params["snapname"] ?: throw IllegalArgumentException("Enter a snapshot name")
                val snapshots = data(client.get<JsonElement>("$guest/snapshot")).asArray().mapNotNull { it.asObjectOrNull()?.string("name") }
                require(name !in snapshots) { "A snapshot named $name already exists" }
                if (params["vmstate"] == "1") require(kind == "qemu" && state == "running") { "Memory capture is available only for a running QEMU virtual machine" }
            }
            "snapshot.update", "snapshot.delete", "snapshot.rollback" -> {
                val name = params["snapshot"] ?: throw IllegalArgumentException("Select a snapshot")
                require(name != "current") { "The current state cannot be changed as a snapshot" }
                val snapshots = data(client.get<JsonElement>("$guest/snapshot")).asArray().mapNotNull { it.asObjectOrNull() }
                val snapshot = snapshots.firstOrNull { it.string("name") == name } ?: throw IllegalArgumentException("Snapshot $name was not found")
                if (action.id == "snapshot.rollback") require(state == "stopped") { "Stop the guest before rolling back a snapshot" }
                if (action.id == "snapshot.update") require(params.containsKey("description")) { "Enter a snapshot description" }
                require(snapshot.string("name") != "current")
            }
            "firewall.create-rule" -> Unit // Field validation is performed separately before routing.
            "firewall.options" -> Unit
            "firewall.rule.enable", "firewall.rule.disable", "firewall.rule.delete", "firewall.delete-rule" -> {
                val position = params["pos"]?.toIntOrNull() ?: throw IllegalArgumentException("Select a firewall rule")
                val rules = data(client.get<JsonElement>("$guest/firewall/rules")).asArray().mapNotNull { it.asObjectOrNull() }
                val rule = rules.firstOrNull { it.int("pos") == position } ?: throw IllegalArgumentException("Firewall rule $position was not found")
                if (action.id == "firewall.rule.enable") require(rule.long("enable") == 0L) { "This firewall rule is already enabled" }
                if (action.id == "firewall.rule.disable") require(rule.long("enable") != 0L) { "This firewall rule is already disabled" }
            }
        }
    }

    private fun normalizeGuestConfigParams(input: Map<String, String>): Map<String, String> {
        val allowed = setOf("node", "kind", "vmid", "cores", "sockets", "memory", "balloon", "bios", "machine", "description", "onboot", "agent")
        val params = input.filterKeys { it in allowed }.filterValues { it.isNotBlank() }.toMutableMap()
        val kind = params["kind"]
        require(kind == null || kind in setOf("qemu", "lxc")) { "Guest kind must be qemu or lxc" }
        if (kind == "lxc") {
            val unsupportedValues = QEMU_ONLY_GUEST_CONFIG_KEYS.mapNotNull { key ->
                val value = params[key] ?: return@mapNotNull null
                if (key == "agent" && value.isBooleanSettingInput() && !value.toBooleanSetting()) {
                    params.remove(key)
                    null
                } else "$key=$value"
            }
            require(unsupportedValues.isEmpty()) {
                "${unsupportedValues.joinToString(", ")} are QEMU-only settings and cannot be changed on an LXC container"
            }
            QEMU_ONLY_GUEST_CONFIG_KEYS.forEach(params::remove)
        }
        input["description"]?.let { params["description"] = it }
        require(params.keys.any { it !in setOf("node", "kind", "vmid") }) { "Choose at least one guest setting to update" }
        params["cores"]?.let { requirePositiveInt(it, "CPU cores") }
        params["sockets"]?.let { requirePositiveInt(it, "CPU sockets") }
        params["memory"]?.let { requirePositiveInt(it, "Memory") }
        params["balloon"]?.let { value ->
            require(value.toLongOrNull()?.let { it >= 0L } == true) { "Balloon memory must be zero or a positive whole number" }
            params["memory"]?.toLongOrNull()?.let { memory -> require(value.toLong() <= memory) { "Balloon memory cannot exceed assigned memory" } }
        }
        params["bios"]?.let { require(it in setOf("seabios", "ovmf")) { "Choose SeaBIOS or OVMF" } }
        params["machine"]?.let { require(Regex("^[A-Za-z0-9._+-]{1,64}$").matches(it)) { "Enter a valid machine type" } }
        params["description"]?.let { require(it.length <= 8192) { "Description must be 8192 characters or fewer" } }
        listOf("onboot", "agent").forEach { key -> params[key]?.let {
            require(it.isBooleanSettingInput()) { "$key must be enabled or disabled" }
            params[key] = it.toBooleanSettingValue()
        } }
        return params
    }

    private fun normalizeGuestDiskAddParams(input: Map<String, String>): Map<String, String> {
        val params = input.filterValues { it.isNotBlank() }.toMutableMap()
        val slot = params["slot"]?.trim() ?: throw IllegalArgumentException("Choose a disk slot")
        val storage = params["storage"]?.trim() ?: throw IllegalArgumentException("Choose disk storage")
        val size = params["size"]?.trim() ?: throw IllegalArgumentException("Enter a disk size")
        val bus = params["bus"]?.trim() ?: slot.takeWhile(Char::isLetter)
        require(bus in setOf("ide", "sata", "scsi", "virtio")) { "Choose a supported disk bus" }
        require(Regex("^(ide|sata|scsi|virtio)\\d+$").matches(slot) && slot.startsWith(bus)) { "Choose a disk slot that matches the selected bus" }
        val numericSize = size.replace(Regex("[KMGT]$", RegexOption.IGNORE_CASE), "").toDoubleOrNull()
        require(Regex("^\\d+(?:\\.\\d+)?(?:K|M|G|T)?$", RegexOption.IGNORE_CASE).matches(size) && numericSize?.let { it > 0.0 } == true) { "Enter a positive disk size such as 20G" }
        val options = mutableListOf("$storage:$size")
        listOf("ssd", "trim", "iothread").forEach { option -> params[option]?.let { require(it.isBooleanSettingInput()) { "$option must be enabled or disabled" } } }
        if (params["ssd"]?.toBooleanSetting() == true) options += "ssd=1"
        if (params["trim"]?.toBooleanSetting() == true) options += "discard=on"
        if (params["iothread"]?.toBooleanSetting() == true) {
            require(bus in setOf("scsi", "virtio")) { "I/O thread is supported only for SCSI or VirtIO disks" }
            options += "iothread=1"
        }
        params[slot] = options.joinToString(",")
        params["slot"] = slot
        params["bus"] = bus
        return params
    }

    private suspend fun prepareGuestNetworkParams(
        client: JsonApiClient,
        action: PanelAction,
        input: Map<String, String>,
    ): Map<String, String> {
        val context = guestContextFromId(action.targetId.orEmpty()) + input.filterKeys { it in setOf("node", "kind", "vmid") }
        val kind = input["kind"] ?: context["kind"] ?: throw IllegalArgumentException("Select a guest kind")
        require(kind == "qemu") { "Network model changes are supported for QEMU guests only" }
        val node = input["node"] ?: context["node"] ?: throw IllegalArgumentException("Select a Proxmox node")
        val key = input["key"]?.trim() ?: throw IllegalArgumentException("Select a network device")
        require(Regex("^net\\d+$").matches(key)) { "Choose a valid network device" }
        val model = input["model"]?.trim() ?: throw IllegalArgumentException("Choose a network model")
        require(model in setOf("e1000", "e1000-82540em", "e1000-82544gc", "e1000-82545em", "i82551", "i82557b", "i82559er", "ne2k_isa", "ne2k_pci", "pcnet", "rtl8139", "virtio")) {
            "Choose a supported network model"
        }
        val bridge = input["bridge"]?.trim() ?: throw IllegalArgumentException("Choose a network bridge")
        require(bridge.isNotBlank()) { "Choose a network bridge" }
        val vlan = input["vlan"]?.takeIf { it.isNotBlank() }
        if (vlan != null) require(vlan.toIntOrNull()?.let { it in 1..4094 } == true) { "VLAN must be between 1 and 4094" }
        val bridges = data(client.get<JsonElement>("nodes/${pathSegment(node)}/network")).asArray()
            .mapNotNull { it.asObjectOrNull() }
            .filter { it.string("type") == "bridge" }
            .mapNotNull { it.string("iface") }
        require(bridge in bridges) { "Choose a bridge configured on node $node" }
        val value = buildList {
            add(model)
            add("bridge=$bridge")
            vlan?.let { add("tag=$it") }
            input["firewall"]?.let {
                require(it.isBooleanSettingInput()) { "Firewall must be enabled or disabled" }
                if (it.toBooleanSetting()) add("firewall=1")
            }
        }.joinToString(",")
        return input + mapOf(key to value)
    }

    private fun normalizeCloneParams(input: Map<String, String>): Map<String, String> {
        val params = input.filterValues { it.isNotBlank() }.toMutableMap()
        val id = params["newid"]?.toIntOrNull() ?: throw IllegalArgumentException("Enter a numeric guest ID")
        require(id >= 100) { "Guest ID must be at least 100" }
        params["newid"] = id.toString()
        val full = params["full"] ?: "1"
        require(full.isBooleanSettingInput()) { "Choose linked or full clone" }
        params["full"] = full.toBooleanSettingValue()
        params["name"]?.let { name -> require(name.length <= 255) { "Guest name must be 255 characters or fewer" } }
        params["format"]?.let { require(it in setOf("raw", "qcow2", "vmdk")) { "Choose a supported disk format" } }
        return params
    }

    private fun normalizeMigrationParams(input: Map<String, String>): Map<String, String> {
        val target = input["target"]?.trim() ?: throw IllegalArgumentException("Choose a destination node")
        require(target.isNotBlank()) { "Choose a destination node" }
        val online = input["online"] ?: "0"
        require(online.isBooleanSettingInput()) { "Choose offline or live migration" }
        return input + ("target" to target) + ("online" to online.toBooleanSettingValue())
    }

    private fun normalizeSnapshotParams(input: Map<String, String>): Map<String, String> {
        val params = input.filterValues { it.isNotBlank() }.toMutableMap()
        val name = params["snapname"] ?: throw IllegalArgumentException("Enter a snapshot name")
        require(Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,39}$").matches(name) && name != "current") { "Enter a valid snapshot name" }
        val vmstate = params["vmstate"] ?: "0"
        require(vmstate.isBooleanSettingInput()) { "Memory capture must be enabled or disabled" }
        params["vmstate"] = vmstate.toBooleanSettingValue()
        params["description"]?.let { require(it.length <= 4096) { "Snapshot description must be 4096 characters or fewer" } }
        return params
    }

    private fun normalizeFirewallOptionsParams(input: Map<String, String>): Map<String, String> {
        val params = input.filterValues { it.isNotBlank() }.toMutableMap()
        listOf("enable", "dhcp", "ndp", "macfilter").forEach { key ->
            params[key]?.let {
                require(it.isBooleanSettingInput()) { "$key must be enabled or disabled" }
                params[key] = it.toBooleanSettingValue()
            }
        }
        listOf("policy_in", "policy_out").forEach { key -> params[key]?.let { params[key] = it.uppercase() } }
        listOf("log_level_in", "log_level_out").forEach { key -> params[key]?.let { params[key] = it.lowercase() } }
        return params
    }

    private fun normalizeBackupCreateParams(input: Map<String, String>): Map<String, String> {
        val allowed = setOf("node", "kind", "vmid", "storage", "mode", "compress", "notes", "notes-template", "protected")
        val params = input.filterKeys { it in allowed }.filterValues { it.isNotBlank() }.toMutableMap()
        if (params["notes"].isNullOrBlank()) {
            params["notes-template"]?.let { params["notes"] = it }
        }
        params.remove("notes-template")
        params["protected"]?.let {
            require(it.isBooleanSettingInput()) { "Protection must be enabled or disabled" }
            params["protected"] = it.toBooleanSettingValue()
        }
        return params
    }

    private suspend fun validateGuestAction(client: JsonApiClient, action: PanelAction, params: Map<String, String>) {
        val target = action.targetId?.let(::guestContextFromId).orEmpty()
        val kind = params["kind"] ?: target["kind"] ?: return
        val node = params["node"] ?: target["node"] ?: return
        val vmid = params["vmid"] ?: target["vmid"] ?: return
        val statusAction = action.id in setOf(
            "guest.start", "vm.start", "lxc.start", "guest.shutdown", "vm.shutdown", "lxc.shutdown",
            "guest.reboot", "vm.reboot", "lxc.reboot", "guest.stop", "vm.stop", "lxc.stop",
            "guest.reset", "vm.reset", "guest.suspend", "vm.suspend", "guest.resume", "vm.resume",
            "guest.delete", "guest.convert-template", "vm.convert-template", "lxc.convert-template",
        )
        if (!statusAction) return
        val rows = data(client.get<JsonElement>("cluster/resources?type=vm")).asArray().mapNotNull { it.asObjectOrNull() }
        val guest = rows.firstOrNull { it.string("node") == node && it.string("type") == kind && it.int("vmid")?.toString() == vmid }
            ?: throw IllegalArgumentException("Guest $vmid was not found on node $node")
        val state = guest.string("status")
        val template = guest.long("template") == 1L
        val eligible = when (action.id) {
            "guest.start", "vm.start", "lxc.start" -> kind in setOf("qemu", "lxc") && state == "stopped" && !template
            "guest.shutdown", "vm.shutdown", "lxc.shutdown", "guest.reboot", "vm.reboot", "lxc.reboot" -> state == "running" && !template
            "guest.stop", "vm.stop", "lxc.stop" -> state == "running" && !template || kind == "qemu" && state == "paused" && !template
            "guest.reset", "vm.reset", "guest.suspend", "vm.suspend" -> kind == "qemu" && state == "running" && !template
            "guest.resume", "vm.resume" -> kind == "qemu" && state == "paused" && !template
            "guest.delete" -> state == "stopped"
            "guest.convert-template", "vm.convert-template", "lxc.convert-template" -> state == "stopped" && !template
            else -> false
        }
        require(eligible) { "${action.id} is not available for this guest kind or status" }
    }

    private fun backupScope(item: JsonObject): String {
        if (item.long("all") == 1L) return "All guests"
        item.string("pool")?.let { return "Pool $it" }
        val ids = item.string("vmid")
        if (ids != null) {
            val parsed = ids.split(',').map(String::trim).filter(String::isNotBlank)
            return if (parsed.isNotEmpty() && parsed.all { it.toIntOrNull() != null }) "Guest IDs ${parsed.joinToString()}" else "Guest scope unavailable (malformed IDs)"
        }
        return "Scope unavailable"
    }

    private fun jobIncludesGuest(job: JsonObject, vmid: String, pool: String?): Boolean {
        val exclusions = job.string("exclude")?.split(',')?.map(String::trim).orEmpty()
        if (vmid in exclusions) return false
        if (job.long("all") == 1L) return true
        val poolScope = job.string("pool")
        if (poolScope != null) return pool != null && pool == poolScope
        val ids = job.string("vmid") ?: return false
        val parsed = ids.split(',').map(String::trim)
        if (parsed.any { it.toIntOrNull() == null }) return false
        return vmid in parsed
    }

    private fun taskDuration(item: JsonObject): Long? {
        val start = item.long("starttime") ?: return null
        val end = item.long("endtime") ?: return null
        return (end - start).coerceAtLeast(0L)
    }

    private fun isAttachedDisk(key: String): Boolean = Regex("^(ide|sata|scsi|virtio|efidisk|tpmstate)\\d+$").matches(key)

    private fun displayJson(value: JsonElement): String = when (value) {
        is JsonPrimitive -> value.contentOrNull ?: value.toString()
        else -> value.toString()
    }

    private fun pathSegment(value: String): String = formEncode(value)

    private fun validIpv4(value: String): Boolean {
        val octets = value.split('.')
        return octets.size == 4 && octets.all { part ->
            part.isNotBlank() && part.all(Char::isDigit) && part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    private fun validIpv4Cidr(value: String): Boolean {
        val parts = value.split('/', limit = 2)
        return parts.size == 2 && validIpv4(parts[0]) && parts[1].toIntOrNull()?.let { it in 0..32 } == true
    }

    private fun validateFirewallRule(params: Map<String, String>) {
        require(params["type"] in setOf("IN", "OUT")) { "Rule direction must be IN or OUT" }
        require(params["action"] in setOf("ACCEPT", "DROP", "REJECT")) { "Rule action must be ACCEPT, DROP, or REJECT" }
        val macro = params["macro"]?.takeIf { it.isNotBlank() }
        val protocol = params["proto"]?.lowercase()?.takeIf { it.isNotBlank() }
        val port = params["dport"]?.takeIf { it.isNotBlank() }
        require(macro != null || protocol != null) { "Choose a service macro or protocol" }
        if (protocol != null) require(protocol in setOf("tcp", "udp", "icmp", "icmpv6", "sctp")) { "Choose a supported firewall protocol" }
        if (port != null) {
            require(protocol in setOf("tcp", "udp", "sctp")) { "A destination port requires TCP, UDP, or SCTP" }
            val bounds = port.split('-', limit = 2)
            require(bounds.size in 1..2 && bounds.all { it.toIntOrNull()?.let { value -> value in 1..65535 } == true } &&
                (bounds.size == 1 || bounds[0].toInt() <= bounds[1].toInt())) { "Enter a valid destination port or port range" }
        }
        params["source"]?.takeIf { it.isNotBlank() }?.let { source ->
            require(validIpv4Cidr(source) || validIpv4(source) || validIpv6Cidr(source) || validIpv6(source)) { "Enter a valid source IP address or CIDR" }
        }
    }

    private fun validateFirewallOptions(params: Map<String, String>) {
        listOf("policy_in", "policy_out").forEach { key ->
            params[key]?.takeIf { it.isNotBlank() }?.let { require(it in setOf("ACCEPT", "DROP")) { "$key must be ACCEPT or DROP" } }
        }
        listOf("enable", "dhcp", "ndp", "macfilter").forEach { key ->
            params[key]?.takeIf { it.isNotBlank() }?.let { require(it in setOf("0", "1", "true", "false")) { "$key must be enabled or disabled" } }
        }
        listOf("log_level_in", "log_level_out").forEach { key ->
            params[key]?.takeIf { it.isNotBlank() }?.let { require(it in setOf("emergency", "alert", "critical", "error", "warning", "notice", "info", "debug")) { "Choose a supported firewall log level" } }
        }
    }

    private fun validIpv6(value: String): Boolean = value.contains(':') &&
        value.none { !(it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':') } &&
        !value.contains(":::") && value.length <= 39

    private fun validIpv6Cidr(value: String): Boolean {
        val parts = value.split('/', limit = 2)
        return parts.size == 2 && validIpv6(parts[0]) && parts[1].toIntOrNull()?.let { it in 0..128 } == true
    }

    private fun requirePositiveInt(value: String, label: String) {
        require(value.toLongOrNull()?.let { it > 0L } == true) { "$label must be a positive whole number" }
    }

    private fun requirePositiveSize(value: String, label: String) {
        val normalized = value.trim().replace(Regex("[KMGT]$", RegexOption.IGNORE_CASE), "")
        require(normalized.toDoubleOrNull()?.let { it > 0.0 } == true) { "$label must be greater than zero" }
    }

    private fun String.toBooleanSetting(): Boolean = equals("true", true) || this == "1" || equals("yes", true)
    private fun String.isBooleanSettingInput(): Boolean = lowercase() in setOf("true", "false", "yes", "no", "1", "0")
    private fun String.toBooleanSettingValue(): String = if (toBooleanSetting()) "1" else "0"

    private fun encodeForm(values: Map<String, String>): String = values.entries.joinToString("&") { (key, value) ->
        "${formEncode(key)}=${formEncode(value)}"
    }

    private fun formEncode(value: String): String = buildString {
        value.encodeToByteArray().forEach { byte ->
            val number = byte.toInt() and 0xff
            val char = number.toChar()
            if (number in 0x41..0x5a || number in 0x61..0x7a || number in 0x30..0x39 || char in "-_.~") append(char)
            else append("%${number.toString(16).uppercase().padStart(2, '0')}")
        }
    }

    private fun formatCpuPercent(value: Double?): String? = value
        ?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { fraction ->
            val tenths = round(fraction * 1000.0).toLong()
            "${tenths / 10}.${tenths % 10}%"
        }

    private fun formatBytes(bytes: Long?): String = bytes?.let {
        when {
            it >= 1024L * 1024L * 1024L -> "${round(it / (1024.0 * 1024.0 * 1024.0) * 10) / 10} GiB"
            it >= 1024L * 1024L -> "${round(it / (1024.0 * 1024.0) * 10) / 10} MiB"
            else -> "$it B"
        }
    } ?: "Unavailable"

    private fun data(root: JsonElement): JsonElement = root.asObjectOrNull()?.get("data") ?: root
    private fun JsonElement.asArray(): JsonArray = (this as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonElement.asObject(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.long(key: String): Long? = this[key]?.jsonPrimitive?.longOrNull
        ?: this[key]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toLong()
    private fun JsonObject.int(key: String): Int? = this[key]?.jsonPrimitive?.intOrNull
        ?: this[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
    private fun JsonObject.double(key: String): Double? = this[key]?.jsonPrimitive?.doubleOrNull
        ?: this[key]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()

    private companion object {
        val QEMU_ONLY_GUEST_CONFIG_KEYS = setOf("sockets", "balloon", "bios", "machine", "agent")
        val HOSTNAME_PATTERN = Regex("^(?=.{1,253}$)([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)(\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)*$")
        val SSH_KEY_PATTERN = Regex("^(ssh-rsa|ssh-ed25519|ecdsa-sha2-nistp256|ecdsa-sha2-nistp384|ecdsa-sha2-nistp521)\\s+[A-Za-z0-9+/]+={0,3}(\\s+.*)?$")
    }
}
