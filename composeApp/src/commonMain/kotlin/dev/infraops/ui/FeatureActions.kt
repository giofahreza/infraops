package dev.infraops.ui

import dev.infraops.shared.integration.FeatureContent
import dev.infraops.shared.integration.FeatureItem
import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.ProductId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal enum class InputKind { TEXT, SECRET, MULTILINE, SECRET_MULTILINE, BOOLEAN, OPTIONAL_BOOLEAN, MULTI_SELECT }

internal data class ActionInput(
    val key: String,
    val label: String,
    val required: Boolean = true,
    val initialValue: String = "",
    val kind: InputKind = InputKind.TEXT,
    val hint: String? = null,
    val options: List<String> = emptyList(),
    val optionLabels: Map<String, String> = emptyMap(),
)

internal data class ActionSpec(
    val id: String,
    val label: String,
    val inputs: List<ActionInput> = emptyList(),
    val confirmation: Boolean = false,
    val destructive: Boolean = false,
    val exactTarget: Boolean = false,
    val fixedParameters: Map<String, String> = emptyMap(),
    val warning: String? = null,
    val confirmationValue: String? = null,
)

private const val CLOUDFLARE_POLICY_RULE_HINT =
    "Use selector:value rules separated by semicolons. Cloudflare JSON arrays also work."

internal data class PendingActionUi(
    val profile: ConnectionProfile,
    val featureId: String,
    val item: FeatureItem?,
    val spec: ActionSpec,
    val content: FeatureContent? = null,
)

internal fun globalActions(profile: ConnectionProfile, featureId: String, content: FeatureContent? = null): List<ActionSpec> {
    val base = featureId.substringBefore(':').substringBefore('?')
    return when (profile.product) {
        ProductId.PROXMOX -> when (base) {
            "guests" -> listOf(
                ActionSpec("guest.create-vm", "Create virtual machine", listOf(
                    ActionInput("node", "Node", initialValue = proxmoxCreateOptions(content).nodes.firstOrNull().orEmpty(), options = proxmoxCreateOptions(content).nodes),
                    ActionInput("vmid", "Guest ID", initialValue = proxmoxCreateOptions(content).nextId), ActionInput("name", "Name", required = false),
                    ActionInput("memory", "Memory (MiB)", initialValue = "2048"), ActionInput("cores", "CPU cores", initialValue = "2"),
                    ActionInput("sockets", "CPU sockets", required = false, initialValue = "1"),
                    ActionInput("diskSize", "Disk size (GiB)", initialValue = "32"),
                    ActionInput("storage", "Disk storage", options = proxmoxCreateOptions(content).vmStorage),
                    ActionInput("iso", "ISO volume (optional)", required = false, initialValue = "", hint = proxmoxCreateOptions(content).isos.joinToString().ifBlank { "No ISO volumes discovered" }, options = listOf("") + proxmoxCreateOptions(content).isos),
                    ActionInput("bridge", "Network bridge (optional)", required = false, initialValue = proxmoxCreateOptions(content).bridges.firstOrNull().orEmpty(), options = proxmoxCreateOptions(content).bridges),
                    ActionInput("cpu", "CPU type (optional)", required = false, options = proxmoxCreateOptions(content).cpuTypes),
                    ActionInput("diskBus", "Disk bus", initialValue = "scsi", options = listOf("scsi", "sata", "virtio", "ide")),
                    ActionInput("ssd", "SSD emulation", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("trim", "TRIM / discard", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("iothread", "I/O thread", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("bios", "BIOS (optional)", required = false, options = listOf("seabios", "ovmf")),
                    ActionInput("machine", "Machine type (optional)", required = false, hint = "Use a value supported by the selected Proxmox node"),
                    ActionInput("nic", "Network model", required = false, initialValue = "virtio", options = listOf("virtio", "e1000", "rtl8139", "vmxnet3")),
                    ActionInput("vlan", "VLAN ID (optional)", required = false),
                    ActionInput("agent", "Enable guest agent", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("onboot", "Start at boot", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("start", "Start after creation", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("description", "Description (optional)", required = false, kind = InputKind.MULTILINE),
                )),
                ActionSpec("guest.create-lxc", "Create container", listOf(
                    ActionInput("node", "Node", initialValue = proxmoxCreateOptions(content).nodes.firstOrNull().orEmpty(), options = proxmoxCreateOptions(content).nodes),
                    ActionInput("vmid", "Guest ID", initialValue = proxmoxCreateOptions(content).nextId), ActionInput("hostname", "Hostname"),
                    ActionInput("ostemplate", "Container template", options = proxmoxCreateOptions(content).templates), ActionInput("password", "Root password", required = false, kind = InputKind.SECRET),
                    ActionInput("memory", "Memory (MiB)", initialValue = "512"), ActionInput("cores", "CPU cores", initialValue = "1"),
                    ActionInput("rootfsSize", "Root disk size (GiB)", initialValue = "8"), ActionInput("storage", "Root disk storage", options = proxmoxCreateOptions(content).lxcStorage),
                    ActionInput("ssh-public-keys", "SSH public key", required = false, kind = InputKind.MULTILINE),
                    ActionInput("swap", "Swap (MiB)", required = false, initialValue = "512"),
                    ActionInput("unprivileged", "Unprivileged container", required = false, initialValue = "true", kind = InputKind.BOOLEAN),
                    ActionInput("nesting", "Enable nesting", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("bridge", "Network bridge", required = false, initialValue = proxmoxCreateOptions(content).bridges.firstOrNull() ?: "vmbr0", options = proxmoxCreateOptions(content).bridges),
                    ActionInput("ip", "IPv4 address/CIDR or dhcp", required = false, initialValue = "dhcp"),
                    ActionInput("gateway", "IPv4 gateway (static IP only)", required = false),
                    ActionInput("vlan", "VLAN ID (optional)", required = false),
                    ActionInput("nameserver", "Nameserver (optional)", required = false),
                    ActionInput("onboot", "Start at boot", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("start", "Start after creation", required = false, kind = InputKind.BOOLEAN),
                    ActionInput("description", "Description (optional)", required = false, kind = InputKind.MULTILINE),
                )),
            )
            "backups" -> {
                val options = proxmoxBackupOptions(content)
                (if (options.targets.isNotEmpty()) listOf(ActionSpec("backup.create", "Start one-off backup", listOf(
                    ActionInput("backup_target", "Guest and target storage", initialValue = options.targets.firstOrNull().orEmpty(), options = options.targets, optionLabels = options.targetLabels),
                    ActionInput("mode", "Backup mode", initialValue = "snapshot", options = listOf("snapshot", "suspend", "stop")),
                    ActionInput("compress", "Compression", initialValue = "zstd", options = listOf("zstd", "lzo", "gzip", "0")),
                    ActionInput("notes-template", "Notes template", required = false),
                    ActionInput("protected", "Protect the resulting archive", required = false, kind = InputKind.BOOLEAN),
                ), confirmation = true, warning = "Suspend and stop backup modes interrupt the selected guest.")) else emptyList()) + listOf(
                ActionSpec("nav.backup-archives", "Browse backup archives"),
                ActionSpec("nav.backup-jobs", "Scheduled jobs"),
                ActionSpec("nav.backup-coverage", "Backup coverage"),
            )
            }
            "snapshots" -> guestContext(featureId)?.let { context -> listOf(
                ActionSpec("snapshot.create", "Create snapshot", listOf(ActionInput("snapname", "Snapshot name"), ActionInput("description", "Description", required = false)), confirmation = true, fixedParameters = context, warning = "Creating a snapshot consumes storage and records the guest's current state."),
            ) }.orEmpty()
            "guest" -> guestContext(featureId)?.let { context -> buildList {
                add(ActionSpec("nav.snapshots", "Snapshots", fixedParameters = context))
                add(ActionSpec("nav.firewall", "Firewall", fixedParameters = context))
                val qemu = context["kind"] == "qemu"
                add(ActionSpec("guest.configure", "Edit guest configuration", listOf(
                    ActionInput("cores", "CPU cores", required = false, initialValue = content?.fields?.get("cores").orEmpty()),
                    ActionInput("sockets", "CPU sockets", required = false, initialValue = content?.fields?.get("sockets").orEmpty()),
                    ActionInput("memory", "Memory (MiB)", required = false, initialValue = content?.fields?.get("memory").orEmpty()),
                    ActionInput("balloon", "Balloon memory (MiB)", required = false, initialValue = content?.fields?.get("balloon").orEmpty()),
                    ActionInput("bios", "BIOS", required = false, initialValue = content?.fields?.get("bios").orEmpty(), options = if (qemu) listOf("seabios", "ovmf") else emptyList()),
                    ActionInput("machine", "Machine type", required = false, initialValue = content?.fields?.get("machine").orEmpty()),
                    ActionInput("description", "Description", required = false, initialValue = content?.fields?.get("description").orEmpty(), kind = InputKind.MULTILINE),
                    ActionInput("onboot", "Start at boot", required = false, kind = InputKind.OPTIONAL_BOOLEAN),
                    ActionInput("agent", "Guest agent", required = false, kind = InputKind.OPTIONAL_BOOLEAN),
                ), confirmation = true, fixedParameters = context))
                when {
                    context["kind"] == "lxc" && content?.fields?.get("Status") == "running" -> add(ActionSpec("nav.terminal", "Container terminal", fixedParameters = context))
                    qemu && content?.fields?.get("Status") in setOf("running", "paused") -> add(ActionSpec("nav.terminal", "VM console", fixedParameters = context))
                }
            } }.orEmpty()
            "node" -> {
                val node = featureId.removePrefix("node:")
                buildList {
                    if (content?.fields?.get("Status") == "online") {
                        add(ActionSpec("nav.terminal", "Open host terminal", fixedParameters = mapOf("node" to node)))
                    }
                    if (node.isNotBlank()) {
                        add(ActionSpec(
                            "node.reboot",
                            "Reboot node",
                            confirmation = true,
                            exactTarget = true,
                            fixedParameters = mapOf("node" to node),
                            confirmationValue = node,
                            warning = "All guests on this node are affected.",
                        ))
                        add(ActionSpec(
                            "node.shutdown",
                            "Shut down node",
                            confirmation = true,
                            destructive = true,
                            exactTarget = true,
                            fixedParameters = mapOf("node" to node),
                            confirmationValue = node,
                            warning = "All guests on this node are affected.",
                        ))
                    }
                }
            }
            "storage" -> listOf(ActionSpec("nav.backup-archives", "Browse backup archives"))
            "firewall" -> guestContext(featureId)?.let { context -> listOf(
                ActionSpec("firewall.options", "Update firewall policy", listOf(
                    ActionInput("enable", "Enable firewall", initialValue = "true", kind = InputKind.BOOLEAN),
                    ActionInput("policy_in", "Inbound policy", initialValue = "DROP", options = listOf("ACCEPT", "DROP")),
                    ActionInput("policy_out", "Outbound policy", initialValue = "ACCEPT", options = listOf("ACCEPT", "DROP")),
                    ActionInput("log_level_in", "Inbound log level (optional)", required = false),
                    ActionInput("log_level_out", "Outbound log level (optional)", required = false),
                    ActionInput("dhcp", "DHCP", required = false, kind = InputKind.OPTIONAL_BOOLEAN),
                    ActionInput("ndp", "NDP", required = false, kind = InputKind.OPTIONAL_BOOLEAN),
                    ActionInput("macfilter", "MAC filtering", required = false, kind = InputKind.OPTIONAL_BOOLEAN),
                ), confirmation = true, fixedParameters = context, warning = "Restrictive firewall policies or rules can block remote access to this guest."),
                ActionSpec("firewall.create-rule", "Add firewall rule", listOf(
                    ActionInput("type", "Direction", initialValue = "IN", options = listOf("IN", "OUT")), ActionInput("action", "Rule action", initialValue = "ACCEPT", options = listOf("ACCEPT", "DROP", "REJECT")),
                    ActionInput("macro", "Service macro (optional)", required = false),
                    ActionInput("proto", "Protocol (tcp or udp)", required = false, options = listOf("tcp", "udp")), ActionInput("dport", "Destination port", required = false),
                    ActionInput("source", "Source CIDR", required = false), ActionInput("comment", "Comment", required = false),
                ), fixedParameters = context, warning = "Check this rule carefully; it can block remote access."),
            ) }.orEmpty()
            "backup" -> backupContext(featureId)?.let { archive -> listOf(
                ActionSpec("backup.archive.notes", "Edit backup notes", listOf(ActionInput("notes", "Notes", required = false)), fixedParameters = archive),
                ActionSpec("backup.archive.protection", "Change backup protection", listOf(ActionInput("protected", "Protect archive", kind = InputKind.BOOLEAN)), fixedParameters = archive),
                ActionSpec("backup.archive.restore", "Restore backup", listOf(
                    ActionInput("kind", "Guest kind", initialValue = "qemu", options = listOf("qemu", "lxc")),
                    ActionInput("vmid", "Target guest ID"), ActionInput("confirmVmid", "Type the guest ID again"),
                ), confirmation = true, destructive = true, fixedParameters = archive, warning = "Restoring replaces the current disks of the selected stopped guest."),
                ActionSpec("backup.archive.delete", "Delete backup archive", listOf(
                    ActionInput("confirmArchive", "Type the full archive volume ID", hint = archive["volid"]),
                ), confirmation = true, destructive = true, fixedParameters = archive, warning = if (archive["protected"] == "true") "This archive is protected. Remove protection before deleting it." else "Deleting this archive permanently removes its backup file."),
            ) }.orEmpty()
            "terminal", "console" -> emptyList()
            else -> emptyList()
        }
        ProductId.KUBERNETES -> when (base) {
            "manifests" -> listOf(ActionSpec("k8s.manifest.apply", "Review and apply manifests", listOf(
                ActionInput("manifest", "YAML or JSON documents", kind = InputKind.MULTILINE),
                ActionInput("namespace", "Default namespace", required = false, initialValue = "default"),
            ), confirmation = true))
            "object" -> {
                val patchAllowed = content?.fields?.get("RBAC patch permission") == "Allowed"
                val deleteAllowed = content?.fields?.get("RBAC delete permission") == "Allowed"
                val isSecret = content?.fields?.get("Kind")?.equals("Secret", ignoreCase = true) == true
                buildList {
                    if (patchAllowed && !isSecret) {
                        add(ActionSpec(
                            "k8s.resource.edit", "Edit object",
                            inputs = listOf(ActionInput(
                                "manifest", "YAML or JSON object",
                                initialValue = content?.fields?.get("YAML (JSON syntax)").orEmpty(),
                                kind = InputKind.MULTILINE,
                                hint = "Keep apiVersion, kind, name, and namespace unchanged. Secret editing is disabled.",
                            )),
                            confirmation = true,
                            warning = "This applies a merge patch to the selected object. Kubernetes identity fields must remain unchanged.",
                        ))
                    }
                    if (deleteAllowed) {
                        add(ActionSpec("k8s.resource.delete", "Delete resource", confirmation = true, destructive = true))
                    }
                }
            }
            else -> emptyList()
        }
        ProductId.CLOUDFLARE -> when (base) {
            "accounts", "overview" -> {
                val accountIds = content?.items.orEmpty()
                    .filter { it.id.startsWith("account:") }
                    .mapNotNull { it.fields["Account ID"] }
                    .distinct()
                listOf(ActionSpec("zone.create", "Add zone", listOf(
                ActionInput("name", "Domain name"), ActionInput(
                    "accountId", "Cloudflare account ID", required = true,
                    initialValue = accountIds.firstOrNull().orEmpty(), options = accountIds,
                ),
                ActionInput("type", "Zone type (full or partial)", required = false, initialValue = "full"),
            )))
            }
            "dns" -> zoneId(featureId)?.let { zone -> listOf(
                ActionSpec("dns.create", "Add DNS record", listOf(
                    ActionInput("type", "Record type (A, AAAA, CNAME, MX, TXT)"), ActionInput("name", "Name"),
                    ActionInput("content", "Content"), ActionInput("ttl", "TTL (1 is automatic)", required = false, initialValue = "1"),
                    ActionInput("priority", "MX priority (required for MX)", required = false),
                    ActionInput("comment", "Comment", required = false),
                ), fixedParameters = mapOf("zoneId" to zone)),
                ActionSpec("cache.purge", "Purge zone cache", listOf(
                    ActionInput("purge_everything", "Purge all cached content", initialValue = "false", kind = InputKind.BOOLEAN),
                    ActionInput("files", "File URLs (optional)", required = false, kind = InputKind.MULTILINE, hint = "One URL per line; commas are also accepted."),
                    ActionInput("tags", "Cache tags (optional)", required = false, kind = InputKind.MULTILINE, hint = "One tag per line; commas are also accepted."),
                    ActionInput("hosts", "Hosts (optional)", required = false, kind = InputKind.MULTILINE, hint = "One hostname per line; commas are also accepted."),
                    ActionInput("prefixes", "URL prefixes (optional)", required = false, kind = InputKind.MULTILINE, hint = "One URL prefix per line; commas are also accepted."),
                ), confirmation = true, fixedParameters = mapOf("zoneId" to zone), warning = "Purge only the selected URLs, tags, hosts, or prefixes unless you explicitly choose to purge everything."),
            ) }.orEmpty()
            "security" -> zoneId(featureId)?.let { zone -> listOf(
                ActionSpec("zone.development.enable", "Enable development mode", fixedParameters = mapOf("zoneId" to zone)),
                ActionSpec("zone.development.disable", "Disable development mode", fixedParameters = mapOf("zoneId" to zone)),
                ActionSpec("firewall.create", "Add firewall rule", listOf(
                    ActionInput("description", "Description", required = false), ActionInput("expression", "Rule expression"), ActionInput("action", "Action (block, challenge, skip)", initialValue = "challenge"),
                ), confirmation = true, fixedParameters = mapOf("zoneId" to zone)),
                ActionSpec("pagerule.create", "Add page rule", listOf(ActionInput(
                    "rule", "Page rule JSON", kind = InputKind.MULTILINE,
                    hint = "Include targets, actions, and priority. Example: {\"targets\":[{\"target\":\"url\",\"constraint\":{\"operator\":\"matches\",\"value\":\"*example.com/*\"}}],\"actions\":[{\"id\":\"always_use_https\",\"value\":\"on\"}],\"priority\":1}",
                )), confirmation = true, fixedParameters = mapOf("zoneId" to zone)),
                ActionSpec("ruleset.create", "Add WAF ruleset", listOf(ActionInput(
                    "ruleset", "WAF ruleset JSON", kind = InputKind.MULTILINE,
                    hint = "Include kind, phase, and rules. Each rule needs an action and expression.",
                )), confirmation = true, fixedParameters = mapOf("zoneId" to zone)),
            ) }.orEmpty()
            "analytics" -> zoneId(featureId)?.let { zone -> listOf(
                ActionSpec("nav.analytics.1h", "Last hour"), ActionSpec("nav.analytics.24h", "Last 24 hours"),
                ActionSpec("nav.analytics.7d", "Last 7 days"), ActionSpec("nav.analytics.30d", "Last 30 days"),
            ) }.orEmpty()
            else -> cloudflareZeroTrustGlobalActions(base, featureId, content)
        }
        ProductId.PANELICA -> when (base) {
            "domains" -> listOf(ActionSpec("domain.create", "Create domain", listOf(
                ActionInput("domain_name", "Domain name"), ActionInput("user_id", "Hosting user ID"), ActionInput("plan_id", "Hosting plan ID"),
                ActionInput("php_version", "PHP version", required = false), ActionInput("web_server", "Web server", required = false),
            )))
            "snapshots" -> listOf(ActionSpec("snapshot.create", "Create domain snapshot", listOf(
                ActionInput("domain_id", "Hosted domain ID", hint = "Enter a domain ID from the Domains feature."),
                ActionInput("description", "Description (optional)", required = false),
            )))
            "tools" -> listOf(ActionSpec(
                "tools.antivirus.scan", "Start quick antivirus scan", confirmation = true, destructive = true,
                warning = "The scan covers /home and quarantines detected threats.",
            ))
            "users" -> listOf(ActionSpec("user.create", "Create user", listOf(
                ActionInput("username", "Username"), ActionInput("email", "Email address"), ActionInput("password", "Password", kind = InputKind.SECRET), ActionInput("plan_id", "Hosting plan ID"),
            )))
            "email" -> listOf(ActionSpec("email.create", "Create mailbox", listOf(
                ActionInput("email", "Email address"), ActionInput("password", "Password", kind = InputKind.SECRET), ActionInput("quota", "Quota (MB)", required = false),
            )))
            "files" -> {
                val scope = hostingFileScope(profile.product, featureId, content)
                if (scope == null) emptyList() else {
                    val rootParameters = if (featureId.startsWith("files:")) emptyMap() else mapOf(
                        (if (profile.product == ProductId.PLESK) "domain_id" else "user_id") to scope,
                        "path" to if (profile.product == ProductId.PANELICA) "/" else "httpdocs",
                    )
                    fileCreateAction(featureId, rootParameters) + listOf(
                        textFileUploadAction(profile.product, featureId, null, rootParameters),
                    )
                }
            }
            "backups" -> listOf(ActionSpec("backup.create", "Create backup", listOf(
                ActionInput("scope", "Scope (server, domain, or user ID)", required = false, initialValue = "server"),
                ActionInput("name", "Backup name (optional)", required = false),
            )))
            else -> emptyList()
        }
        ProductId.PLESK -> when (base) {
            "domains" -> listOf(ActionSpec("domain.create", "Create domain", listOf(
                ActionInput("domain", "Domain name"), ActionInput("owner_login", "Customer login", required = false),
                ActionInput("ftp_login", "FTP login"), ActionInput("ftp_password", "FTP password", kind = InputKind.SECRET),
            )))
            "users" -> listOf(ActionSpec("user.create", "Create user", listOf(ActionInput("login", "Login"), ActionInput("email", "Email address"), ActionInput("password", "Password", kind = InputKind.SECRET))))
            "email" -> listOf(ActionSpec("email.create", "Create mailbox", listOf(
                ActionInput("email", "Email address"), ActionInput("password", "Password", kind = InputKind.SECRET),
                ActionInput("quota_mb", "Mailbox quota (MB)", required = false, hint = "Leave blank to use the Plesk mailbox default."),
            )))
            "files" -> hostingFileScope(profile.product, featureId, content)?.let { scope ->
                val rootParameters = if (featureId.startsWith("files:")) emptyMap() else mapOf(
                    "domain_id" to scope,
                    "path" to "httpdocs",
                )
                fileCreateAction(featureId, rootParameters) + listOf(
                    textFileUploadAction(profile.product, featureId, null, rootParameters),
                )
            }.orEmpty()
            "backups" -> listOf(ActionSpec("backup.create", "Create backup", listOf(
                ActionInput("scope", "Server or domain"), ActionInput("incremental", "Incremental mode", required = false, initialValue = "false", kind = InputKind.BOOLEAN),
            )))
            else -> emptyList()
        }
        ProductId.CPANEL -> when (base) {
            "domains", "users" -> listOf(ActionSpec("domain.create", "Create account", listOf(
                ActionInput("primary_domain", "Primary domain"), ActionInput("username", "cPanel username"), ActionInput("password", "Password", kind = InputKind.SECRET),
                ActionInput("email", "Contact email", required = false), ActionInput("plan", "Package", required = false),
            ), confirmation = true))
            "email" -> listOf(ActionSpec("email.create", "Create mailbox", listOf(
                ActionInput("email", "Email address"), ActionInput("password", "Password", kind = InputKind.SECRET),
                ActionInput("quota_mb", "Mailbox quota (MB)", required = false, initialValue = "0", hint = "Use 0 for an unlimited mailbox."),
            )))
            "files" -> hostingFileScope(profile.product, featureId, content)?.let { scope ->
                val rootParameters = if (featureId.startsWith("files:")) emptyMap() else mapOf(
                    "user_id" to scope,
                    "path" to "",
                )
                fileCreateAction(featureId, rootParameters) + listOf(
                    textFileUploadAction(profile.product, featureId, null, rootParameters),
                ) + if (profile.product == ProductId.CPANEL) listOf(cpanelArchiveAction(featureId)) else emptyList()
            }.orEmpty()
            "backups" -> listOf(ActionSpec("backup.create", "Create account backup", listOf(ActionInput("user", "cPanel username"), ActionInput("destination", "Destination", required = false, initialValue = "homedir")))) +
                listOfNotNull(cpanelBackupPolicyAction(content))
            "overview" -> listOf(ActionSpec("server.reboot", "Graceful server reboot", confirmation = true))
            else -> emptyList()
        }
    }
}

private fun cloudflareZeroTrustGlobalActions(
    base: String,
    featureId: String,
    content: FeatureContent?,
): List<ActionSpec> {
    val accountId = cloudflareAccountId(featureId)
    val appId = cloudflareRoutePart(featureId, 2)
    val tunnelId = cloudflareRoutePart(featureId, 2)
    val mcpResourceId = cloudflareRoutePart(featureId, 2)
    return when (base) {
        "mcp-servers" -> listOf(ActionSpec(
            "mcp.server.create", "Add MCP server",
            inputs = cloudflareMcpServerInputs(),
            warning = "Credentials are sent to Cloudflare and are never shown again after saving.",
        ))
        "mcp-server" -> buildList {
            add(ActionSpec(
                "mcp.server.update", "Edit MCP server",
                inputs = cloudflareMcpServerInputs(content, includeId = false),
                fixedParameters = mapOfNotNull("serverId" to mcpResourceId),
                warning = "Leave credential fields blank to keep the current authentication credentials.",
            ))
            add(ActionSpec(
                "mcp.server.sync", "Sync capabilities",
                confirmation = true,
                fixedParameters = mapOfNotNull("serverId" to mcpResourceId),
                warning = "Cloudflare will contact the upstream MCP endpoint and refresh its available tools and prompts.",
            ))
            add(ActionSpec(
                "mcp.server.delete", "Delete MCP server",
                confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = mcpResourceId,
                fixedParameters = mapOfNotNull("serverId" to mcpResourceId),
            ))
        }
        "mcp-portals" -> listOf(ActionSpec(
            "mcp.portal.create", "Create MCP portal",
            inputs = cloudflareMcpPortalInputs(),
        ))
        "mcp-portal" -> buildList {
            add(ActionSpec(
                "mcp.portal.update", "Edit MCP portal",
                inputs = cloudflareMcpPortalInputs(content, includeId = false),
                fixedParameters = mapOfNotNull("portalId" to mcpResourceId),
            ))
            add(ActionSpec(
                "mcp.portal.delete", "Delete MCP portal",
                confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = mcpResourceId,
                fixedParameters = mapOfNotNull("portalId" to mcpResourceId),
                warning = "Deleting this portal removes its shared MCP endpoint and user-facing configuration.",
            ))
        }
        "mcp-portal-server" -> buildList {
            val portalId = cloudflareRoutePart(featureId, 2)
            val serverId = cloudflareRoutePart(featureId, 3)
            add(ActionSpec(
                "mcp.portal.server.update", "Edit server access",
                inputs = cloudflareMcpPortalServerInputs(content?.fields.orEmpty()),
                fixedParameters = mapOfNotNull("portalId" to portalId, "serverId" to serverId),
            ))
            add(ActionSpec(
                "mcp.portal.server.delete", "Remove server from portal",
                confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = serverId,
                fixedParameters = mapOfNotNull("portalId" to portalId, "serverId" to serverId),
                warning = "Users will no longer be able to access this MCP server through the selected portal.",
            ))
        }
        "warp-device" -> buildList {
            val deviceId = cloudflareRoutePart(featureId, 2)
            add(ActionSpec(
                "warp-device.tags.update", "Replace device tags",
                inputs = listOf(cloudflareWarpTagsInput(content?.fields?.get("Edit payload JSON"))),
                fixedParameters = mapOfNotNull("deviceId" to deviceId),
                warning = "Use one name=value pair per line. Saving replaces all tags; maximum 25.",
            ))
            add(ActionSpec(
                "warp-device.delete", "Delete WARP device",
                confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = deviceId,
                fixedParameters = mapOfNotNull("deviceId" to deviceId),
                warning = "This permanently deletes the selected WARP device from the account.",
            ))
        }
        "warp-registration" -> listOf(ActionSpec(
            "warp-registration.delete", "Delete WARP registration",
            confirmation = true, destructive = true, exactTarget = true,
            confirmationValue = cloudflareRoutePart(featureId, 2),
            fixedParameters = mapOfNotNull("registrationId" to cloudflareRoutePart(featureId, 2)),
            warning = "This permanently deletes the selected WARP registration.",
        ))
        "warp-device-profiles" -> listOf(ActionSpec(
            "warp-device-profile.create", "Add device settings profile",
            inputs = listOf(ActionInput(
                "settingsJson", "WARP profile settings JSON", kind = InputKind.MULTILINE,
                initialValue = "{\"name\":\"Engineering WARP\",\"description\":\"WARP settings for the Engineering group\",\"enabled\":true,\"precedence\":100,\"match\":\"identity.groups.name == \\\"Engineering\\\"\",\"tunnel_protocol\":\"wireguard\",\"auto_connect\":true,\"allow_mode_switch\":false,\"switch_locked\":true}",
                hint = "Use Cloudflare device setting field names. Include name, precedence, and a match expression. Split tunnel lists are configured on the profile after creation.",
            )),
            warning = "Cloudflare evaluates enabled profiles in precedence order, with lower numbers first. Review the match expression before creating the profile.",
        ))
        "warp-device-profile" -> buildList {
            val profileId = cloudflareRoutePart(featureId, 2)
            add(ActionSpec(
                "warp-device-profile.update", "Edit profile settings",
                inputs = listOf(ActionInput(
                    "settingsJson", "Device settings JSON", kind = InputKind.MULTILINE,
                    initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                    hint = "Edit the supported device settings. Configure tunnel include/exclude routes using the Split tunnel sections below.",
                )),
                fixedParameters = mapOfNotNull("profileId" to profileId),
                warning = "This changes the settings applied to devices matched by this profile.",
            ))
            if (profileId != "default") add(ActionSpec(
                "warp-device-profile.delete", "Delete device settings profile",
                confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = profileId,
                fixedParameters = mapOfNotNull("profileId" to profileId),
                warning = "This permanently removes the profile and its device match rule.",
            ))
        }
        "warp-split-tunnel" -> buildList {
            val profileId = cloudflareRoutePart(featureId, 2)
            val routeType = cloudflareRoutePart(featureId, 3)
            val routeName = if (routeType == "include") "inclusions" else "exclusions"
            add(ActionSpec(
                "warp-split-tunnel.replace", "Replace split tunnel $routeName",
                inputs = listOf(ActionInput(
                    "routesJson", "Full route list (JSON array)", kind = InputKind.MULTILINE,
                    initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                    hint = "Each route needs exactly one host or address, plus an optional description. Saving replaces the full list; use [] to clear it.",
                )),
                fixedParameters = mapOfNotNull("profileId" to profileId, "routeType" to routeType),
                warning = "This replaces all split tunnel $routeName for the selected profile. Check every route before saving.",
            ))
            if (routeType == "exclude") add(ActionSpec(
                "warp-split-tunnel.exclude.reset", "Reset exclusions to Cloudflare defaults",
                confirmation = true, destructive = true,
                fixedParameters = mapOfNotNull("profileId" to profileId),
                warning = "This removes the custom exclusions and restores Cloudflare's default exclude list.",
            ))
        }
        "warp-fallback-domains" -> buildList {
            val profileId = cloudflareRoutePart(featureId, 2)
            add(ActionSpec(
                "warp-fallback-domains.replace", "Replace local domain fallback list",
                inputs = listOf(ActionInput(
                    "domainsJson", "Full fallback domain list (JSON array)", kind = InputKind.MULTILINE,
                    initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                    hint = "Each object needs a suffix and can include a description and a dns_server array of IPv4 or IPv6 addresses. Saving replaces the full list; use [] to clear it.",
                )),
                fixedParameters = mapOfNotNull("profileId" to profileId),
                warning = "This replaces every local domain fallback entry for the selected profile. Review suffixes and DNS server addresses before saving.",
            ))
            add(ActionSpec(
                "warp-fallback-domains.reset", "Reset local domain fallback to Cloudflare defaults",
                confirmation = true, destructive = true,
                fixedParameters = mapOfNotNull("profileId" to profileId),
                warning = "This restores Cloudflare's default Local Domain Fallback entries for the selected profile.",
            ))
        }
        "access-apps" -> listOf(
            ActionSpec(
                "access.app.create", "Add application",
                inputs = cloudflareApplicationInputs(),
            ),
        )
        "access-application" -> buildList {
            add(ActionSpec(
                "access.app.update", "Edit application",
                inputs = cloudflareApplicationInputs(content),
            ))
            val reusableOptions = cloudflareReusablePolicyOptions(content)
            if (content?.fields?.get("Policy mode") in setOf("None", "Reusable") && reusableOptions.isNotEmpty()) {
                val options = reusableOptions.map { it.first }
                add(ActionSpec(
                    "access.app.policy.attach-reusable", "Attach reusable policy",
                    inputs = listOf(
                        ActionInput(
                            "policyId", "Reusable policy",
                            initialValue = options.first(),
                            options = options,
                            optionLabels = reusableOptions.associate { (id, name) -> id to "$name · ${id.take(8)}" },
                        ),
                        ActionInput(
                            "precedence", "Precedence", required = false,
                            initialValue = content?.fields?.get("Next policy precedence").orEmpty(),
                            hint = "Unique in this app; lower numbers run first within each action group.",
                        ),
                    ),
                    fixedParameters = mapOfNotNull("appId" to appId),
                    warning = "Reusable and application-specific policies cannot be mixed in one application.",
                ))
            }
            val settingsInput = listOf(ActionInput(
                "settingsJson", "Application settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Application settings JSON").orEmpty(),
                hint = "Supported fields: allow_iframe and skip_interstitial.",
            ))
            add(ActionSpec(
                "access.app.settings.patch", "Edit app settings", inputs = settingsInput,
                warning = "This changes how the Access interstitial and embedded application behave.",
            ))
            add(ActionSpec(
                "access.app.settings.replace", "Replace app settings", inputs = settingsInput,
                warning = "This replaces the supported application settings. Include every value you want to keep.",
            ))
            add(ActionSpec(
                "access.app.policy-check", "Test current user policy",
                warning = "Cloudflare evaluates the current user against this application's policies. This does not change the policies.",
            ))
            when (content?.fields?.get("Short-lived CA")) {
                "Not configured" -> add(ActionSpec(
                    "access.app.ca.create", "Create short-lived CA", confirmation = true,
                    fixedParameters = mapOfNotNull("appId" to appId),
                    warning = "Cloudflare will create a certificate authority for short-lived SSH certificates on this application.",
                ))
                "Configured" -> add(ActionSpec(
                    "access.app.ca.delete", "Delete short-lived CA", confirmation = true,
                    destructive = true, exactTarget = true, confirmationValue = appId,
                    fixedParameters = mapOfNotNull("appId" to appId),
                    warning = "Deleting this authority can stop clients from trusting SSH certificates issued for this application.",
                ))
            }
            if (content?.fields?.get("Policy mode") in setOf("None", "Application specific")) add(ActionSpec(
                "access.policy.create", "Add access policy",
                inputs = cloudflarePolicyInputs(),
                fixedParameters = mapOfNotNull("appId" to appId),
                warning = CLOUDFLARE_POLICY_RULE_HINT,
            ))
            add(ActionSpec(
                "access.app.revoke", "Revoke app sessions",
                confirmation = true,
                fixedParameters = mapOfNotNull("appId" to appId),
                warning = "Users will need to authenticate again to this application.",
            ))
        }
        "access-policies" -> listOf(ActionSpec(
            "access.reusable-policy.create", "Add reusable policy",
            inputs = cloudflarePolicyInputs(),
            warning = CLOUDFLARE_POLICY_RULE_HINT,
        ))
        "access-users" -> listOf(ActionSpec(
            "access.user.create", "Add Access user",
            inputs = listOf(
                ActionInput("email", "Email address"),
                ActionInput("name", "Name", required = false),
            ),
        ))
        "access-user" -> buildList {
            val userId = content?.fields?.get("User ID")
            val email = content?.fields?.get("Email")
            add(ActionSpec("access.user.update", "Edit user", inputs = listOf(
                ActionInput("name", "Name", required = false, initialValue = content?.fields?.get("Name").orEmpty()),
                ActionInput("email", "Email address", initialValue = email.orEmpty()),
            ), fixedParameters = mapOfNotNull("userId" to userId)))
            accessSeatAction(userId, content?.fields.orEmpty())?.let(::add)
            add(ActionSpec("access.user.revoke", "Revoke sessions", confirmation = true,
                fixedParameters = mapOfNotNull("email" to email), warning = "This signs the user out of Access applications."))
            add(ActionSpec("access.user.delete", "Delete user", confirmation = true, destructive = true,
                confirmationValue = userId, fixedParameters = mapOfNotNull("userId" to userId)))
        }
        "identity-provider" -> buildList {
            add(ActionSpec("nav.scim-users", "SCIM users"))
            add(ActionSpec("nav.scim-groups", "SCIM groups"))
            add(ActionSpec("nav.scim-logs", "Sync activity"))
        }
        "access-groups" -> listOf(ActionSpec(
            "access.group.create", "Add group",
            inputs = cloudflareGroupInputs(),
            warning = "Include rules accept any match. Exclusions always block a match; every Require rule must match. Use selector:value lines for common rules or JSON for advanced selectors.",
        ))
        "identity-providers" -> listOf(ActionSpec(
            "access.identity-provider.create", "Add identity provider",
            inputs = cloudflareIdentityProviderInputs(),
            warning = "May contain secrets. Sent to Cloudflare; hidden after saving.",
        ))
        "service-tokens" -> listOf(ActionSpec(
            "access.service-token.create", "Create service token",
            inputs = listOf(
                ActionInput("name", "Token name"),
                ActionInput("duration", "Lifetime", required = false, initialValue = "8760h", hint = "Use a duration such as 720h or forever."),
                ActionInput("tags", "Tags", required = false, hint = "Comma-separated, optional."),
            ),
            warning = "The client secret is shown once after creation. Store it in your secret manager before closing the notice.",
        ))
        "device-posture" -> listOf(ActionSpec(
            "access.posture.create", "Add posture rule",
            inputs = cloudflarePostureRuleInputs(),
        ))
        "posture-integrations" -> listOf(ActionSpec(
            "access.posture-integration.create", "Add integration",
            inputs = cloudflarePostureIntegrationInputs(),
            warning = "Integration configuration may contain credentials. It is sent to Cloudflare and omitted from list details.",
        ))
        "organization" -> if (content?.fields?.get("Organization name").isNullOrBlank()) {
            listOf(ActionSpec("access.organization.create", "Set up organization", inputs = cloudflareOrganizationInputs(content)))
        } else buildList {
            add(ActionSpec("access.organization.update", "Edit organization", inputs = cloudflareOrganizationInputs(content)))
            add(ActionSpec(
                "access.organization.mfa.update", "Manage MFA",
                inputs = cloudflareOrganizationMfaInputs(content),
                warning = "PIV and SSH FIDO2 are for infrastructure apps. Blank fields stay unchanged; use Reset MFA settings to clear all MFA options.",
            ))
            add(ActionSpec(
                "access.organization.piv.update", "PIV key requirements",
                inputs = cloudflareOrganizationPivInputs(content),
                warning = "Ed25519 has a fixed key size. Use ECDSA or RSA for size limits; reset restores Cloudflare defaults.",
            ))
            add(ActionSpec(
                "access.organization.mfa.reset", "Reset MFA settings",
                confirmation = true,
                confirmationValue = "RESET MFA",
                warning = "This clears custom MFA methods, session rules, and AAGUID settings. The separate Require MFA for all apps switch stays unchanged.",
            ))
            add(ActionSpec(
                "access.organization.piv.reset", "Reset PIV requirements",
                confirmation = true,
                confirmationValue = "RESET PIV",
                warning = "This clears all custom PIV key restrictions and restores Cloudflare defaults.",
            ))
            add(ActionSpec(
                "access.user.revoke", "Revoke user sessions",
                inputs = listOf(
                    ActionInput("email", "User email"),
                    ActionInput("devices", "Revoke associated devices", required = false, initialValue = "false", kind = InputKind.BOOLEAN),
                    ActionInput("warpSessionReauth", "Require WARP sign-in again", required = false, initialValue = "false", kind = InputKind.BOOLEAN),
                ),
                confirmation = true,
                warning = "This revokes Access sessions for the email address. Device revocation is optional.",
            ))
        }
        "gateway-policies" -> listOf(ActionSpec(
            "gateway.rule.create", "Add Gateway policy",
            inputs = cloudflareGatewayRuleInputs(),
        ))
        "gateway-lists" -> listOf(ActionSpec(
            "gateway.list.create", "Create list",
            inputs = listOf(
                ActionInput("name", "List name"),
                ActionInput("type", "List type", options = listOf("DOMAIN", "IP", "EMAIL", "URL", "SERIAL", "CATEGORY", "LOCATION", "DEVICE", "AAGUID")),
                ActionInput("description", "Description", required = false),
                ActionInput("values", "Values (one per line)", required = false, kind = InputKind.MULTILINE, hint = "You can add more values after creating the list."),
            ),
            warning = "Gateway rules may rely on these values. Choose the type that matches the values you enter.",
        ))
        "gateway-list" -> buildList {
            add(ActionSpec(
                "gateway.list.update", "Edit list",
                inputs = listOf(
                    ActionInput("name", "List name", initialValue = content?.title.orEmpty()),
                    ActionInput("description", "Description", required = false, initialValue = content?.fields?.get("Description").orEmpty()),
                ),
                fixedParameters = mapOfNotNull("listId" to cloudflareRoutePart(featureId, 2)),
            ))
            add(ActionSpec(
                "gateway.list.items.add", "Add entries",
                inputs = listOf(ActionInput("values", "Values (one per line)", kind = InputKind.MULTILINE, hint = "Enter one value per line.")),
                fixedParameters = mapOfNotNull("listId" to cloudflareRoutePart(featureId, 2)),
            ))
            add(ActionSpec(
                "gateway.list.items.remove", "Remove entries",
                inputs = listOf(ActionInput("values", "Values (one per line)", kind = InputKind.MULTILINE, hint = "Enter the exact values to remove, one per line.")),
                confirmation = true,
                destructive = true,
                fixedParameters = mapOfNotNull("listId" to cloudflareRoutePart(featureId, 2)),
                warning = "Removing values can change which traffic matches Gateway rules.",
            ))
            add(ActionSpec(
                "gateway.list.delete", "Delete list",
                confirmation = true,
                destructive = true,
                exactTarget = true,
                confirmationValue = content?.title,
                fixedParameters = mapOfNotNull("listId" to cloudflareRoutePart(featureId, 2)),
                warning = "Rules that use this list may stop matching as intended.",
            ))
        }
        "tunnels" -> listOf(ActionSpec(
            "tunnel.create", "Add Tunnel",
            inputs = listOf(
                ActionInput("name", "Tunnel name"),
                ActionInput("tunnelSecret", "Tunnel secret (base64)", kind = InputKind.SECRET, hint = "Use a random base64 secret containing at least 32 bytes."),
                ActionInput("configSource", "Configuration source", required = false, initialValue = "cloudflare", options = listOf("cloudflare", "local")),
            ),
            warning = "Keep the tunnel secret private. A connector needs this secret to authenticate.",
        ))
        "tunnel" -> buildList {
            add(ActionSpec(
                "tunnel.update", "Rename Tunnel",
                inputs = listOf(ActionInput("name", "Tunnel name", initialValue = content?.title.orEmpty())),
                fixedParameters = mapOfNotNull("tunnelId" to tunnelId),
            ))
            add(ActionSpec(
                "tunnel.config.update", "Edit ingress configuration",
                inputs = listOf(ActionInput(
                    "configJson", "Tunnel configuration (JSON)", kind = InputKind.MULTILINE,
                    initialValue = content?.fields?.get("Configuration JSON").orEmpty(),
                    hint = "Edit the full config object. Keep ingress rules and catch-all behavior valid.",
                )),
                confirmation = true,
                fixedParameters = mapOfNotNull("tunnelId" to tunnelId),
                warning = "Invalid ingress rules can interrupt every route through this Tunnel.",
            ))
            add(ActionSpec(
                "tunnel.token.get", "Show connector token",
                confirmation = true,
                fixedParameters = mapOfNotNull("tunnelId" to tunnelId),
            ))
        }
        "access-policy-tests" -> buildList {
            add(ActionSpec(
                "access.policy-test.run", "Test inline policy",
                inputs = cloudflarePolicyInputs(),
                warning = "Test this proposal without saving it.",
            ))
            val reusablePolicies = cloudflareReusablePolicyOptions(content)
            if (reusablePolicies.isNotEmpty()) {
                add(ActionSpec(
                    "access.policy-test.run-reusable", "Test reusable policy",
                    inputs = listOf(ActionInput(
                        "policyId", "Reusable policy",
                        initialValue = reusablePolicies.first().first,
                        options = reusablePolicies.map { it.first },
                        optionLabels = reusablePolicies.toMap(),
                    )),
                    warning = "Test the selected policy without editing it.",
                ))
            }
        }
        "access-policy-test" -> listOf(ActionSpec("nav.access-policy-test-users", "View matching users", fixedParameters = mapOfNotNull("testId" to cloudflareRoutePart(featureId, 2))))
        "access-custom-page" -> listOf(ActionSpec(
            "access.custom-page.validate", "Validate page", inputs = cloudflareCustomPageInputs(content),
        ))
        "access-population" -> buildList {
            add(ActionSpec("nav.access-population-users", "View members", fixedParameters = mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2))))
            add(ActionSpec("access.resource.update", "Edit population", inputs = listOf(ActionInput("settingsJson", "Population JSON", kind = InputKind.MULTILINE, initialValue = content?.fields?.get("Edit payload JSON").orEmpty())), fixedParameters = mapOf("resourceRoute" to "access-populations", "resourceId" to cloudflareRoutePart(featureId, 2).orEmpty())))
            add(ActionSpec("access.resource.delete", "Delete population", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("resourceRoute" to "access-populations", "resourceId" to cloudflareRoutePart(featureId, 2).orEmpty()), warning = cloudflareManagedWarning("access-populations")))
        }
        "access-population-users" -> listOf(ActionSpec(
            "access.population.user.create", "Add user",
            inputs = listOf(ActionInput(
                "settingsJson", "User JSON", kind = InputKind.MULTILINE,
                hint = "Enter a SCIM user object, for example {\"userName\":\"person@example.com\",\"active\":true}.",
            )),
            fixedParameters = mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2)),
        ))
        "access-population-user" -> buildList {
            val populationId = cloudflareRoutePart(featureId, 2)
            val userId = cloudflareRoutePart(featureId, 3)
            add(ActionSpec(
                "access.population.user.update", "Edit user",
                inputs = listOf(ActionInput("settingsJson", "User JSON", kind = InputKind.MULTILINE, initialValue = content?.fields?.get("Edit payload JSON").orEmpty())),
                fixedParameters = mapOfNotNull("populationId" to populationId, "userId" to userId),
            ))
            add(ActionSpec(
                "access.population.user.delete", "Remove user", confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = userId,
                fixedParameters = mapOfNotNull("populationId" to populationId, "userId" to userId),
            ))
        }
        "access-keys" -> listOf(
            ActionSpec("access.keys.update", "Set rotation interval", inputs = listOf(
                ActionInput("days", "Rotate every (days)", initialValue = content?.fields?.get("Key rotation interval days").orEmpty()),
            )),
            ActionSpec("access.keys.rotate", "Rotate keys", confirmation = true, warning = "Rotating signing keys can briefly affect applications that cache the current key."),
        )
        "access-certificate-settings" -> listOf(ActionSpec(
            "access.certificate-settings.update", "Edit settings", inputs = listOf(ActionInput(
                "settingsJson", "Hostname settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                hint = "Use an array of hostname objects with hostname, china_network, and client_certificate_forwarding.",
            )),
            warning = "This replaces the mTLS hostname settings for the account.",
        ))
        "organization-doh" -> listOf(ActionSpec(
            "access.organization.doh.update", "Edit DoH settings", inputs = listOf(ActionInput(
                "settingsJson", "DoH settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                hint = "Set doh_jwt_duration (for example 800h) and optionally service_token_id. Duration cannot exceed key rotation interval.",
            )),
            warning = "Changing DoH authentication settings can affect clients that use Cloudflare Gateway DNS over HTTPS.",
        ))
        "organization-trust-settings" -> buildList {
            val settingsInput = listOf(ActionInput(
                "settingsJson", "Trust settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                hint = "Use grant_trust_to_all_accounts_in_org and/or trusting_accounts.",
            ))
            add(ActionSpec(
                "access.organization.trust-settings.patch", "Update trust settings", inputs = settingsInput,
                warning = "This changes which Cloudflare accounts can trust this account's Access identity.",
            ))
            add(ActionSpec(
                "access.organization.trust-settings.replace", "Replace trust settings", inputs = settingsInput,
                warning = "This replaces the complete trust configuration. Include grant_trust_to_all_accounts_in_org.",
            ))
            add(ActionSpec(
                "access.organization.trust-settings.delete", "Delete trust settings", confirmation = true,
                destructive = true, exactTarget = true, confirmationValue = cloudflareAccountId(featureId),
                warning = "Deleting trust settings removes the account's cross-account Access trust configuration.",
            ))
        }
        "gateway-ssh-settings" -> listOf(
            ActionSpec(
                "gateway.ssh-settings.update", "Edit SSH audit key", inputs = listOf(ActionInput(
                    "settingsJson", "SSH settings JSON", kind = InputKind.MULTILINE,
                    initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                    hint = "Set public_key to the SSH public key Cloudflare should use for session auditing.",
                )),
            ),
            ActionSpec(
                "gateway.ssh-settings.rotate-seed", "Rotate audit seed", confirmation = true,
                warning = "This rotates the account seed used for SSH session auditing. Existing audit sessions may no longer be verifiable.",
            ),
        )
        "access-saml-certificate" -> buildList {
            add(ActionSpec(
                "access.saml-certificate.pem", "Copy certificate PEM", confirmation = true,
                fixedParameters = mapOfNotNull("resourceId" to cloudflareRoutePart(featureId, 2)),
            ))
            add(ActionSpec(
                "access.saml-certificate.rotate", "Rotate certificate", confirmation = true,
                fixedParameters = mapOfNotNull("resourceId" to cloudflareRoutePart(featureId, 2)),
                warning = "Update applications that trust this certificate after rotation.",
            ))
        }
        "gateway-configuration" -> listOf(ActionSpec(
            "gateway.configuration.update", "Edit settings", inputs = listOf(ActionInput(
                "settingsJson", "Gateway settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                hint = "Edit the supported account-level Gateway settings.",
            )),
        ))
        "gateway-logging" -> listOf(ActionSpec(
            "gateway.logging.update", "Edit logging", inputs = listOf(ActionInput(
                "settingsJson", "Logging settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
            )),
        ))
        "dlp-settings" -> listOf(ActionSpec(
            "dlp.settings.patch", "Edit settings", inputs = listOf(ActionInput(
                "settingsJson", "Settings JSON", kind = InputKind.MULTILINE,
                initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                hint = "Send only the fields you want to change. Payload logging accepts masking_level and an encryption public_key.",
            )),
            warning = "Payload logging can retain matched content. Review encryption and masking settings before enabling it.",
        ))
        in cloudflareManagedDetailRoutes -> buildList {
            val resourceRoute = cloudflareManagedDetailToCollection.getValue(base)
            val resourceId = cloudflareRoutePart(featureId, 2)
            val isCustomDlpResource = resourceRoute !in setOf("dlp-profiles", "dlp-custom-entries") ||
                content?.fields?.get("Type") == "custom"
            val capabilities = cloudflareManagedCapabilities[resourceRoute]
                ?.takeIf { isCustomDlpResource } ?: Triple(false, false, false)
            if (resourceRoute == "dlp-custom-entries" && capabilities.second) add(ActionSpec(
                "dlp.entry.update", "Edit detection",
                inputs = cloudflareDlpEntryInputs(content),
                fixedParameters = mapOfNotNull("entryId" to resourceId),
            ))
            if (base == "gateway-certificate") add(ActionSpec(
                if (content?.fields?.get("Status") == "active") "gateway.certificate.deactivate" else "gateway.certificate.activate",
                if (content?.fields?.get("Status") == "active") "Deactivate" else "Activate",
                confirmation = true,
                fixedParameters = mapOfNotNull("resourceId" to resourceId),
            ))
            if (capabilities.second && resourceRoute != "dlp-custom-entries") add(ActionSpec(
                if (resourceRoute.startsWith("gateway-")) "gateway.resource.update" else "access.resource.update",
                "Edit",
                inputs = listOf(ActionInput(
                    "settingsJson", "Settings JSON", kind = InputKind.MULTILINE,
                    initialValue = content?.fields?.get("Edit payload JSON").orEmpty(),
                    hint = cloudflareManagedEditHint(resourceRoute),
                )),
                fixedParameters = mapOf("resourceRoute" to resourceRoute) + mapOfNotNull("resourceId" to resourceId),
            ))
            if (capabilities.third && resourceRoute == "dlp-custom-entries") add(ActionSpec(
                "dlp.entry.delete", "Delete detection",
                confirmation = true,
                destructive = true,
                exactTarget = true,
                confirmationValue = resourceId,
                fixedParameters = mapOfNotNull("entryId" to resourceId),
                warning = cloudflareManagedWarning(resourceRoute),
            ))
            if (capabilities.third && resourceRoute != "dlp-custom-entries") add(ActionSpec(
                if (resourceRoute.startsWith("gateway-")) "gateway.resource.delete" else "access.resource.delete",
                "Delete",
                confirmation = true,
                destructive = true,
                exactTarget = true,
                confirmationValue = resourceId,
                fixedParameters = mapOf("resourceRoute" to resourceRoute) + mapOfNotNull("resourceId" to resourceId),
                warning = cloudflareManagedWarning(resourceRoute),
            ))
        }
        "access-gateway-ca" -> listOf(ActionSpec(
            "access.gateway-ca.create", "Create SSH authority", confirmation = true,
            warning = "Cloudflare returns the generated certificate once. Copy and store it securely.",
        ))
        in cloudflareManagedCollectionRoutes -> if (cloudflareManagedCapabilities[base]?.first != true) emptyList() else listOf(
            ActionSpec(
                when {
                    base.startsWith("gateway-") -> "gateway.resource.create"
                    base == "dlp-custom-entries" -> "dlp.entry.create"
                    else -> "access.resource.create"
                },
                "Add ${cloudflareManagedLabel(base)}",
                inputs = buildList {
                    if (base == "access-bookmarks") add(ActionInput("bookmarkId", "Bookmark ID (UUID)", hint = "Choose a new UUID. Cloudflare's deprecated endpoint requires the ID in its path."))
                    if (base == "dlp-custom-entries") addAll(cloudflareDlpEntryInputs())
                    else add(ActionInput("settingsJson", "Settings JSON", kind = InputKind.MULTILINE, hint = cloudflareManagedCreateHint(base)))
                },
                fixedParameters = mapOf("resourceRoute" to base),
                warning = cloudflareManagedWarning(base),
            ),
        )
        else -> emptyList()
    }
}

private fun cloudflareApplicationInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Application name", initialValue = content?.title.orEmpty()),
    ActionInput("domain", "Hostname or application domain", required = false, initialValue = content?.fields?.get("Domain").orEmpty(), hint = "For MCP server applications, configure destinations in advanced settings."),
    ActionInput("type", "Application type", initialValue = content?.fields?.get("Type") ?: "self_hosted", options = listOf("self_hosted", "saas", "ssh", "vnc", "app_launcher", "warp", "biso", "proxy_endpoint", "bookmark", "infrastructure", "rdp", "mcp", "mcp_portal")),
    ActionInput("sessionDuration", "Session duration", required = false, initialValue = content?.fields?.get("Session duration") ?: "24h", hint = "Examples: 15m, 8h, 24h."),
    ActionInput("allowedIdps", "Identity provider IDs", required = false, initialValue = content?.fields?.get("Identity provider IDs").orEmpty(), hint = "Comma-separated provider IDs. Blank uses the account default."),
    ActionInput("appLauncherVisible", "Show in app launcher", required = false, initialValue = content?.fields?.get("Launcher visible") ?: "true", kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("autoRedirect", "Redirect to the default identity provider", required = false, initialValue = content?.fields?.get("Auto redirect").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("skipInterstitial", "Skip the Access interstitial", required = false, kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("logoUrl", "Logo URL", required = false, initialValue = content?.fields?.get("Logo URL").orEmpty(), hint = "Optional HTTPS image URL."),
    ActionInput("advancedJson", "Advanced settings (JSON)", required = false, initialValue = content?.fields?.get("Advanced settings JSON").orEmpty(), kind = InputKind.SECRET_MULTILINE, hint = "Optional destinations, MCP OAuth configuration, self-hosted domains, or tags."),
)

private fun cloudflareMcpServerInputs(
    content: FeatureContent? = null,
    includeId: Boolean = true,
): List<ActionInput> = buildList {
    if (includeId) add(ActionInput("id", "Server ID", hint = "Lowercase letters, numbers, and hyphens; up to 32 characters."))
    add(ActionInput("name", "Server name", initialValue = content?.title.orEmpty()))
    add(ActionInput("hostname", "Upstream MCP endpoint URL", initialValue = content?.fields?.get("Endpoint").orEmpty(), hint = "For example, https://tools.example.com/mcp."))
    add(ActionInput(
        "authType", "Authentication type",
        initialValue = content?.fields?.get("Authentication type") ?: "unauthenticated",
        options = listOf("oauth", "bearer", "unauthenticated"),
    ))
    add(ActionInput(
        "authCredentials", "Authentication credentials",
        required = false, kind = InputKind.SECRET,
        hint = """Bearer token, JSON headers (for example {"headers":{"Header-Name":"value"}}), or OAuth manual config JSON. OAuth config needs auth_mode, authorization_endpoint, token_endpoint, and registration_info.client_id. Include redirect_uris unless the shared OAuth callback is enabled. Leave blank when editing to keep saved credentials.""",
    ))
    add(ActionInput(
        "clientSecret", "OAuth client secret",
        required = false, kind = InputKind.SECRET,
        hint = "Used for manual OAuth registration. Leave blank to keep the saved secret.",
    ))
    add(ActionInput("description", "Description", required = false, initialValue = content?.fields?.get("Description").orEmpty()))
    add(ActionInput("secureWebGateway", "Route through Secure Web Gateway", required = false, initialValue = content?.fields?.get("Secure Web Gateway").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN))
    add(ActionInput("sharedOAuthCallback", "Use shared OAuth callback", required = false, initialValue = content?.fields?.get("Shared OAuth callback").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN))
    add(ActionInput("updatedToolsJson", "Tool overrides (JSON)", required = false, initialValue = content?.fields?.get("Tool overrides JSON").orEmpty(), kind = InputKind.MULTILINE, hint = """Array of {"name":"tool_name","enabled":false,"alias":"optional-alias"}."""))
    add(ActionInput("updatedPromptsJson", "Prompt overrides (JSON)", required = false, initialValue = content?.fields?.get("Prompt overrides JSON").orEmpty(), kind = InputKind.MULTILINE, hint = """Array of {"name":"prompt_name","enabled":false,"alias":"optional-alias"}."""))
}

private fun cloudflareMcpPortalInputs(
    content: FeatureContent? = null,
    includeId: Boolean = true,
): List<ActionInput> = buildList {
    if (includeId) add(ActionInput("id", "Portal ID", hint = "Lowercase letters, numbers, underscores, and hyphens; up to 32 characters."))
    add(ActionInput("name", "Portal name", initialValue = content?.title.orEmpty()))
    add(ActionInput("hostname", "Portal hostname", initialValue = content?.fields?.get("Hostname").orEmpty(), hint = "Hostname where users connect to the portal."))
    add(ActionInput("description", "Description", required = false, initialValue = content?.fields?.get("Description").orEmpty()))
    add(ActionInput(
        "codeMode", "Code Mode",
        required = false, initialValue = content?.fields?.get("Code mode") ?: "opt_in",
        options = listOf("off", "opt_in", "default_on", "enforced"),
    ))
    add(ActionInput("secureWebGateway", "Route through Secure Web Gateway", required = false, initialValue = content?.fields?.get("Secure Web Gateway").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN))
    add(ActionInput(
        "serversJson", "Attached servers (JSON)",
        required = false, initialValue = content?.fields?.get("Servers JSON").orEmpty(), kind = InputKind.MULTILINE,
        hint = """Array of {"server_id":"my-server","on_behalf":true,"default_disabled":true}.""",
    ))
}

private fun cloudflareMcpPortalServerInputs(fields: Map<String, String?>): List<ActionInput> = listOf(
    ActionInput("onBehalf", "Use end-user OAuth credentials", required = false, initialValue = fields["On behalf"].orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("defaultDisabled", "Disable tools and prompts by default", required = false, initialValue = fields["Default disabled"].orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("updatedToolsJson", "Portal tool overrides (JSON)", required = false, initialValue = fields["Portal tool overrides JSON"].orEmpty(), kind = InputKind.MULTILINE, hint = "Optional per-tool enabled, alias, and description values."),
    ActionInput("updatedPromptsJson", "Portal prompt overrides (JSON)", required = false, initialValue = fields["Portal prompt overrides JSON"].orEmpty(), kind = InputKind.MULTILINE, hint = "Optional per-prompt enabled, alias, and description values."),
)

private fun cloudflarePolicyInputs(content: FeatureContent? = null): List<ActionInput> {
    fun rulesInput(key: String) = content?.fields?.get(key).orEmpty()
    fun rulesKind(key: String) = if (rulesInput(key).trimStart().startsWith("[")) InputKind.MULTILINE else InputKind.TEXT
    val includeRules = rulesInput("Include rules input")
    val excludeRules = rulesInput("Exclude rules input")
    val requireRules = rulesInput("Require rules input")
    return listOf(
        ActionInput("name", "Policy name", initialValue = content?.title.orEmpty()),
        ActionInput(
            "decision",
            "Decision",
            initialValue = content?.fields?.get("Decision") ?: "allow",
            options = listOf("allow", "deny", "bypass", "non_identity"),
            optionLabels = mapOf(
                "allow" to "Allow",
                "deny" to "Block",
                "bypass" to "Bypass",
                "non_identity" to "Service Auth",
            ),
        ),
        ActionInput("precedence", "Precedence", required = false, initialValue = content?.fields?.get("Precedence").orEmpty(), hint = "Unique in this app; lower numbers run first within each action group."),
        ActionInput("sessionDuration", "Session duration", required = false, hint = "Example: 24h."),
        ActionInput("includeJson", "Include rules · any match", required = content == null, initialValue = includeRules, kind = rulesKind("Include rules input"), hint = "email:you@example.com; domain:example.com"),
        ActionInput("excludeJson", "Exclude rules · block matches", required = false, initialValue = excludeRules, kind = rulesKind("Exclude rules input"), hint = "email:former@example.com"),
        ActionInput("requireJson", "Require rules · all must match", required = false, initialValue = requireRules, kind = rulesKind("Require rules input"), hint = "auth_method:mfa"),
        ActionInput("advancedJson", "Advanced policy settings (JSON)", required = false, initialValue = content?.fields?.get("Advanced settings JSON").orEmpty(), kind = InputKind.MULTILINE, hint = "Optional MFA, approval, isolation, or connection rules."),
    )
}

private fun cloudflareGroupInputs(content: FeatureContent? = null): List<ActionInput> {
    fun input(key: String) = content?.fields?.get(key).orEmpty()
    fun kind(key: String) = if (input(key).trimStart().startsWith("[")) InputKind.MULTILINE else InputKind.TEXT
    val commonRules = "email:you@example.com; domain:example.com; country:US; ip:203.0.113.8"
    return listOf(
        ActionInput("name", "Group name", initialValue = content?.title.orEmpty()),
        ActionInput(
            "includeJson", "Include rules · any match",
            required = content == null,
            initialValue = input("Include rules input"),
            kind = kind("Include rules input"),
            hint = "Common: $commonRules. Advanced rules can be entered as a JSON array.",
        ),
        ActionInput(
            "excludeJson", "Exclude rules · always block",
            required = false,
            initialValue = input("Exclude rules input"),
            kind = kind("Exclude rules input"),
            hint = "Optional. Use selector:value lines or a JSON array.",
        ),
        ActionInput(
            "requireJson", "Require rules · all must match",
            required = false,
            initialValue = input("Require rules input"),
            kind = kind("Require rules input"),
            hint = "Optional. Use selector:value lines or a JSON array.",
        ),
    )
}

private fun cloudflareReusablePolicyOptions(content: FeatureContent?): List<Pair<String, String>> = runCatching {
    Json.parseToJsonElement(content?.fields?.get("Reusable policy options") ?: "[]").jsonArray.mapNotNull { element ->
        val policy = element.jsonObject
        val id = policy["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
            ?: return@mapNotNull null
        id to (policy["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: "Reusable policy")
    }
}.getOrDefault(emptyList())

private fun cloudflareIdentityProviderInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Provider name", initialValue = content?.title.orEmpty()),
    ActionInput("type", "Provider type", initialValue = content?.fields?.get("Type") ?: "google", options = listOf("onetimepin", "azureAD", "saml", "centrify", "facebook", "github", "google-apps", "google", "linkedin", "oidc", "duo", "okta", "onelogin", "pingone", "yandex", "cloudflare", "passkeys")),
    ActionInput("configJson", "Provider configuration (JSON)", required = content == null, kind = InputKind.SECRET_MULTILINE, hint = "Use the config schema for the selected provider. Include required OAuth or SAML settings."),
    ActionInput("scimConfigJson", "SCIM configuration (JSON)", required = false, kind = InputKind.MULTILINE, hint = "Optional SCIM provisioning settings."),
)

private fun cloudflarePostureRuleInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Rule name", initialValue = content?.title.orEmpty()),
    ActionInput("type", "Check type", initialValue = content?.fields?.get("Type") ?: "os_version", options = listOf("file", "application", "tanium", "gateway", "warp", "disk_encryption", "serial_number", "sentinelone", "carbonblack", "firewall", "os_version", "domain_joined", "client_certificate", "client_certificate_v2", "antivirus", "unique_client_id", "kolide", "tanium_s2s", "crowdstrike_s2s", "intune", "workspace_one", "sentinelone_s2s", "custom_s2s")),
    ActionInput("description", "Description", required = false, initialValue = content?.fields?.get("Description").orEmpty()),
    ActionInput("inputJson", "Check input (JSON)", required = content == null, initialValue = content?.fields?.get("Input JSON").orEmpty(), kind = InputKind.MULTILINE, hint = "Required by the selected check type. Example: {\"operating_system\":\"windows\"}"),
    ActionInput("matchJson", "Device match rules (JSON)", required = false, initialValue = content?.fields?.get("Match JSON").orEmpty(), kind = InputKind.MULTILINE, hint = "Optional JSON array of client match conditions."),
    ActionInput("expiration", "Result expiration", required = false, initialValue = content?.fields?.get("Expiration").orEmpty(), hint = "Example: 1h. Blank keeps the provider default."),
    ActionInput("schedule", "Evaluation schedule", required = false, hint = "Optional schedule supported by the selected check."),
)

private fun cloudflarePostureIntegrationInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Integration name", initialValue = content?.title.orEmpty()),
    ActionInput("type", "Provider", initialValue = content?.fields?.get("Type") ?: "crowdstrike_s2s", options = listOf("workspace_one", "crowdstrike_s2s", "uptycs", "intune", "kolide", "tanium_s2s", "sentinelone_s2s", "custom_s2s")),
    ActionInput("interval", "Polling interval", initialValue = content?.fields?.get("Interval") ?: "10m", hint = "Examples: 5m or 12h."),
    ActionInput("configJson", "Provider configuration (JSON)", required = content == null, kind = InputKind.SECRET_MULTILINE, hint = "Configuration varies by endpoint security provider. Credentials are not shown after saving."),
)

private fun cloudflareOrganizationInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Organization name", initialValue = content?.fields?.get("Organization name").orEmpty()),
    ActionInput("authDomain", "Access login domain", initialValue = content?.fields?.get("Authentication domain").orEmpty(), hint = "For example, team.cloudflareaccess.com."),
    ActionInput("sessionDuration", "Default session duration", required = false, initialValue = content?.fields?.get("Session duration").orEmpty()),
    ActionInput("warpSessionDuration", "WARP session duration", required = false, initialValue = content?.fields?.get("Warp session duration").orEmpty()),
    ActionInput("mfaRequiredForAllApps", "Require MFA for all apps", required = false, initialValue = content?.fields?.get("MFA for all apps").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("strictServiceTokenAuth", "Require strict service token auth", required = false, initialValue = content?.fields?.get("Service token authentication").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("disableEndUserAppCreation", "Disable end-user app creation", required = false, initialValue = content?.fields?.get("End-user app creation disabled").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("denyUnmatchedRequests", "Deny unmatched requests", required = false, initialValue = content?.fields?.get("Unmatched requests denied").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("allowAuthenticateViaWarp", "Allow authentication through WARP", required = false, initialValue = content?.fields?.get("Allow WARP authentication").orEmpty(), kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("loginDesignJson", "Login page design (JSON)", required = false, kind = InputKind.MULTILINE, hint = "Optional Cloudflare login design fields."),
)

private val cloudflareAuthenticatorLabels = linkedMapOf(
    "totp" to "Authenticator app",
    "biometrics" to "Biometrics",
    "security_key" to "Security key",
    "piv_key" to "PIV key (infrastructure)",
    "ssh_fido2_key" to "SSH FIDO2 key (infrastructure)",
)

private val cloudflarePivPinPolicyLabels = linkedMapOf(
    "never" to "Never",
    "once" to "Once per session",
    "always" to "Every use",
)

private val cloudflarePivTouchPolicyLabels = linkedMapOf(
    "never" to "Never",
    "always" to "Every use",
    "cached" to "Cached for 15 seconds",
)

private val cloudflarePivKeyTypeLabels = linkedMapOf(
    "ecdsa" to "ECDSA",
    "ed25519" to "Ed25519",
    "rsa" to "RSA",
)

private fun cloudflareSelectedValues(summary: String?, labels: Map<String, String>): List<String> {
    if (summary.isNullOrBlank() || summary == "None configured") return emptyList()
    return summary.split(',').map(String::trim).filter(String::isNotEmpty).map { label ->
        labels.entries.firstOrNull { it.value == label }?.key
            ?: label.removePrefix("Other: ")
    }
}

private fun cloudflareWarpTagsInput(rawTagsJson: String?): ActionInput {
    val raw = rawTagsJson.orEmpty().ifBlank { "{}" }
    val tags = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
    val canUseLines = tags?.entries?.all { (name, value) ->
        val text = runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()
        text != null && name.none { it == '\n' || it == '\r' || it == '=' } &&
            text.none { it == '\n' || it == '\r' }
    } == true
    val initialValue = when {
        tags == null -> rawTagsJson.orEmpty()
        canUseLines -> tags.entries
            .sortedBy { it.key.lowercase() }
            .joinToString("\n") { (name, value) -> "$name=${value.jsonPrimitive.contentOrNull.orEmpty()}" }
        else -> raw
    }
    return ActionInput(
        key = "tags",
        label = "Device tags",
        required = false,
        initialValue = initialValue,
        kind = InputKind.MULTILINE,
        hint = "One tag per line as name=value. A JSON object works for special characters. Blank clears all tags; max 25.",
    )
}

private fun cloudflareMultiSelectInput(
    key: String,
    label: String,
    summary: String?,
    knownLabels: Map<String, String>,
    hint: String,
): ActionInput {
    val selected = cloudflareSelectedValues(summary, knownLabels)
    val options = knownLabels.keys.toList() + selected.filterNot(knownLabels::containsKey)
    val optionLabels = knownLabels + options.associateWith { value ->
        knownLabels[value] ?: "Other: $value"
    }
    return ActionInput(
        key = key,
        label = label,
        required = false,
        initialValue = selected.joinToString("\n"),
        kind = InputKind.MULTI_SELECT,
        options = options,
        optionLabels = optionLabels,
        hint = hint,
    )
}

private fun cloudflareOrganizationMfaInputs(content: FeatureContent?): List<ActionInput> {
    val current = content?.fields?.get("Required FIDO2 AAGUID")?.trim()?.lowercase().orEmpty()
    val supported = runCatching {
        val raw = content?.fields?.get("Supported FIDO2 AAGUID options") ?: return@runCatching emptyList()
        Json.parseToJsonElement(raw).jsonArray.mapNotNull { element ->
            val item = element.jsonObject
            val id = item["aaguid"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
                ?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
            val name = item["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
                ?: "Security key"
            id to "$name · ${id.take(8)}"
        }
    }.getOrDefault(emptyList())
    val options = linkedMapOf<String, String>()
    supported.forEach { (id, label) -> options[id] = label }
    if (current.isNotEmpty() && current !in options) options[current] = "Current · ${current.take(8)}…"

    return listOf(
        cloudflareMultiSelectInput(
            "allowedAuthenticators", "Allowed methods", content?.fields?.get("MFA methods"),
            cloudflareAuthenticatorLabels, "Choose one or more methods.",
        ),
        ActionInput("sessionDuration", "MFA session", required = false, initialValue = content?.fields?.get("MFA session").orEmpty(), hint = "0m to 720h, such as 30m or 8h."),
        ActionInput("amrMatchingSessionDuration", "Trust IdP MFA for", required = false, initialValue = content?.fields?.get("IdP MFA skip window").orEmpty(), hint = "Leave blank to keep unchanged; maximum 720h."),
        ActionInput(
            key = "requiredAaguidOption",
            label = "Known FIDO2 device",
            required = false,
            initialValue = current,
            options = listOf("") + options.keys,
            optionLabels = mapOf("" to "Leave unchanged") + options,
            hint = if (supported.isEmpty()) "Device list unavailable; enter a UUID below." else "Choose a device or enter a custom UUID below.",
        ),
        ActionInput(
            "requiredAaguids", "Custom AAGUID", required = false,
            hint = "Use only if the device is not listed.",
        ),
    )
}

private val cloudflareCustomPageTypeLabels = linkedMapOf(
    "identity_denied" to "Identity denied",
    "forbidden" to "Forbidden",
    "login" to "Login",
    "interstitial" to "Interstitial",
)

private fun cloudflareCustomPageInputs(content: FeatureContent?): List<ActionInput> {
    val page = content?.fields?.get("Edit payload JSON")?.let { raw ->
        runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
    }
    val pageType = page?.get("type")?.jsonPrimitive?.contentOrNull
        ?.takeIf(cloudflareCustomPageTypeLabels::containsKey) ?: "forbidden"
    return listOf(
        ActionInput(
            "pageType", "Page type", initialValue = pageType,
            options = cloudflareCustomPageTypeLabels.keys.toList(),
            optionLabels = cloudflareCustomPageTypeLabels,
        ),
        ActionInput(
            "template", "HTML / Liquid template", kind = InputKind.MULTILINE,
            initialValue = page?.get("custom_html")?.jsonPrimitive?.contentOrNull.orEmpty(),
            hint = "Only the template is checked. Validation does not save the page.",
        ),
        ActionInput(
            "version", "Contract version (optional)", required = false,
            initialValue = page?.get("contract_version")?.jsonPrimitive?.contentOrNull.orEmpty(),
        ),
    )
}

private fun cloudflareOrganizationPivInputs(content: FeatureContent?): List<ActionInput> {
    val keyTypeSummary = content?.fields?.get("PIV SSH key types")
    val keyTypeValues = cloudflareSelectedValues(keyTypeSummary, cloudflarePivKeyTypeLabels)
    val keyTypeOptions = cloudflarePivKeyTypeLabels.keys.toList() + keyTypeValues.filterNot(cloudflarePivKeyTypeLabels::containsKey)
    val keyTypeLabels = cloudflarePivKeyTypeLabels + keyTypeOptions.associateWith { value ->
        cloudflarePivKeyTypeLabels[value] ?: "Other: $value"
    }
    val pinPolicy = cloudflareValueFromSummary(content?.fields?.get("PIV PIN policy"), cloudflarePivPinPolicyLabels)
    val touchPolicy = cloudflareValueFromSummary(content?.fields?.get("PIV touch policy"), cloudflarePivTouchPolicyLabels)
    val pinPolicyOptions = cloudflareEnumOptions(cloudflarePivPinPolicyLabels, pinPolicy)
    val pinPolicyLabels = cloudflarePivPinPolicyLabels + pinPolicyOptions.associateWith { value ->
        cloudflarePivPinPolicyLabels[value] ?: "Other: $value"
    }
    val touchPolicyOptions = cloudflareEnumOptions(cloudflarePivTouchPolicyLabels, touchPolicy)
    val touchPolicyLabels = cloudflarePivTouchPolicyLabels + touchPolicyOptions.associateWith { value ->
        cloudflarePivTouchPolicyLabels[value] ?: "Other: $value"
    }
    val fipsDevice = when (content?.fields?.get("PIV FIPS device")) {
        "Required" -> "true"
        "Not required" -> "false"
        else -> ""
    }
    val knownSizes = listOf("256", "384", "521", "2048", "3072", "4096")
    val selectedSizes = cloudflareSelectedValues(content?.fields?.get("PIV SSH key sizes"), emptyMap())
    val sizeOptions = knownSizes + selectedSizes.filterNot(knownSizes::contains)
    val sizeLabels = sizeOptions.associateWith { value -> if (value in knownSizes) "$value bit" else "Other: $value" }

    return listOf(
        ActionInput("pinPolicy", "PIN required", required = false, initialValue = pinPolicy, options = pinPolicyOptions, optionLabels = pinPolicyLabels),
        ActionInput("requireFipsDevice", "Require a FIPS validated device", required = false, initialValue = fipsDevice, kind = InputKind.OPTIONAL_BOOLEAN),
        ActionInput(
            key = "sshKeyTypes", label = "Allowed SSH key types", required = false,
            initialValue = keyTypeValues.joinToString("\n"), kind = InputKind.MULTI_SELECT,
            options = keyTypeOptions, optionLabels = keyTypeLabels,
            hint = "Choose ECDSA, RSA, Ed25519, or a supported combination.",
        ),
        ActionInput(
            key = "sshKeySizes", label = "Allowed SSH key sizes", required = false,
            initialValue = selectedSizes.joinToString("\n"), kind = InputKind.MULTI_SELECT,
            options = sizeOptions, optionLabels = sizeLabels,
            hint = "ECDSA: 256/384/521. RSA: 2048/3072/4096. Ed25519 has a fixed size.",
        ),
        ActionInput("touchPolicy", "Physical touch", required = false, initialValue = touchPolicy, options = touchPolicyOptions, optionLabels = touchPolicyLabels),
    )
}

private fun cloudflareValueFromSummary(summary: String?, labels: Map<String, String>): String {
    val value = summary.orEmpty()
    return labels.entries.firstOrNull { it.value == value }?.key ?: value.removePrefix("Other: ")
}

private fun cloudflareEnumOptions(labels: Map<String, String>, selected: String): List<String> =
    labels.keys.toList() + selected.takeIf { it.isNotBlank() && it !in labels }?.let(::listOf).orEmpty()

private fun cloudflareGatewayRuleInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Policy name", initialValue = content?.title.orEmpty()),
    ActionInput("action", "Action", initialValue = content?.fields?.get("Action") ?: "block", options = listOf("on", "off", "allow", "block", "scan", "noscan", "safesearch", "ytrestricted", "isolate", "noisolate", "override", "l4_override", "egress", "resolve", "quarantine", "redirect", "forward")),
    ActionInput("traffic", "Traffic expression", initialValue = content?.fields?.get("Traffic").orEmpty(), hint = "Cloudflare Gateway wirefilter expression."),
    ActionInput("description", "Description", required = false),
    ActionInput("precedence", "Precedence", required = false, initialValue = content?.fields?.get("Precedence").orEmpty()),
    ActionInput("enabled", "Enabled", required = false, initialValue = content?.fields?.get("Enabled") ?: "true", kind = InputKind.OPTIONAL_BOOLEAN),
    ActionInput("filtersJson", "Traffic filters (JSON array)", required = false, kind = InputKind.MULTILINE, hint = "For example: [\"dns\"] or [\"http\"]."),
    ActionInput("identityJson", "Identity conditions (JSON)", required = false, kind = InputKind.MULTILINE),
    ActionInput("devicePostureJson", "Device posture conditions (JSON)", required = false, kind = InputKind.MULTILINE),
    ActionInput("ruleSettingsJson", "Rule settings (JSON)", required = false, kind = InputKind.MULTILINE),
    ActionInput("scheduleJson", "Schedule (JSON)", required = false, kind = InputKind.MULTILINE),
)

private fun cpanelBackupPolicyAction(content: FeatureContent?): ActionSpec? {
    val fields = content?.fields ?: return null
    val requiredFields = setOf(
        "Scheduled backups", "Backup type", "Backup directory", "Daily schedule", "Daily days", "Daily retention",
        "Weekly schedule", "Weekly day", "Weekly retention", "Monthly schedule", "Monthly dates", "Monthly retention",
    )
    if (!fields.keys.containsAll(requiredFields)) return null
    return ActionSpec("backup.policy.update", "Edit scheduled backup policy", listOf(
        ActionInput("backupenable", "Enable scheduled backups", initialValue = (fields["Scheduled backups"] == "Enabled").toString(), kind = InputKind.BOOLEAN),
        ActionInput("backuptype", "Backup type", initialValue = fields["Backup type"] ?: "compressed", options = listOf("compressed", "uncompressed", "incremental")),
        ActionInput("backupdir", "Backup directory", initialValue = fields["Backup directory"] ?: "/backup"),
        ActionInput("backup_daily_enable", "Enable daily backups", initialValue = (fields["Daily schedule"] == "Enabled").toString(), kind = InputKind.BOOLEAN),
        ActionInput("backupdays", "Daily backup days (0=Sun … 6=Sat)", initialValue = fields["Daily days"] ?: "0,2,4,6"),
        ActionInput("backup_daily_retention", "Daily retention", initialValue = fields["Daily retention"] ?: "5"),
        ActionInput("backup_weekly_enable", "Enable weekly backups", initialValue = (fields["Weekly schedule"] == "Enabled").toString(), kind = InputKind.BOOLEAN),
        ActionInput("backup_weekly_day", "Weekly backup day (0=Sun … 6=Sat)", initialValue = fields["Weekly day"] ?: "0", options = (0..6).map { it.toString() }),
        ActionInput("backup_weekly_retention", "Weekly retention", initialValue = fields["Weekly retention"] ?: "4"),
        ActionInput("backup_monthly_enable", "Enable monthly backups", initialValue = (fields["Monthly schedule"] == "Enabled").toString(), kind = InputKind.BOOLEAN),
        ActionInput("backup_monthly_dates", "Monthly backup dates (comma-separated)", initialValue = fields["Monthly dates"] ?: "1"),
        ActionInput("backup_monthly_retention", "Monthly retention", initialValue = fields["Monthly retention"] ?: "1"),
    ), confirmation = true, warning = "This changes the server-wide WHM backup schedule for every account.")
}

internal fun itemActions(
    profile: ConnectionProfile,
    featureId: String,
    item: FeatureItem,
    content: FeatureContent? = null,
): List<ActionSpec> {
    val base = featureId.substringBefore(':').substringBefore('?')
    return when (profile.product) {
        ProductId.PROXMOX -> when (base) {
            "guests" -> {
                val context = guestIdContext(item.id)
                if (context.isEmpty()) emptyList() else {
                    val kind = context["kind"] ?: "qemu"
                    val qemu = kind == "qemu"
                    val stopped = item.status == "stopped"
                    val running = item.status == "running"
                    val paused = item.status == "paused" && qemu
                    val template = item.status == "template"
                    buildList {
                    when {
                        stopped -> add(ActionSpec("guest.start", "Start", confirmation = true, fixedParameters = context))
                        running -> {
                            add(ActionSpec("guest.shutdown", "Graceful shutdown", confirmation = true, fixedParameters = context))
                            add(ActionSpec("guest.reboot", "Reboot", confirmation = true, fixedParameters = context))
                            add(ActionSpec("guest.stop", "Force stop", confirmation = true, destructive = true, fixedParameters = context, warning = "Force stop can lose unsaved guest data."))
                            if (qemu) {
                                add(ActionSpec("guest.suspend", "Suspend", confirmation = true, fixedParameters = context))
                                add(ActionSpec("guest.reset", "Reset", confirmation = true, destructive = true, fixedParameters = context, warning = "A reset interrupts the guest immediately."))
                            }
                        }
                        paused -> {
                            add(ActionSpec("guest.resume", "Resume", confirmation = true, fixedParameters = context))
                            add(ActionSpec("guest.stop", "Force stop", confirmation = true, destructive = true, fixedParameters = context, warning = "Force stop can lose unsaved guest data."))
                        }
                    }
                    if (stopped || template) {
                        add(ActionSpec("guest.delete", "Delete guest", confirmation = true, destructive = true, exactTarget = true, fixedParameters = context, warning = "Deleting removes the guest and its disks. Related job references are purged; external backup archive files are not deleted."))
                        if (!template) add(ActionSpec("guest.convert-template", "Convert to template", confirmation = true, fixedParameters = context, warning = "A template cannot be started again, but it can be cloned."))
                    }
                    if (stopped || template) add(ActionSpec("guest.clone", "Clone guest", listOf(
                        ActionInput("newid", "New guest ID"), ActionInput("name", "Name (optional)", required = false),
                        ActionInput("full", "Full clone", initialValue = "true", kind = InputKind.BOOLEAN),
                        ActionInput("target", "Destination node (optional)", required = false), ActionInput("storage", "Target storage (full clone)", required = false),
                        ActionInput("format", "Disk format (optional)", required = false, options = listOf("raw", "qcow2", "vmdk")),
                        ActionInput("snapname", "Source snapshot (optional)", required = false),
                    ), confirmation = true, fixedParameters = context, warning = "Linked clones share source disks and cannot be moved; full clones are independent and use more storage."))
                    if (!template && item.fields["Eligible migration nodes"].orEmpty().isNotBlank()) add(ActionSpec("guest.migrate", "Migrate guest", listOf(
                        ActionInput("target", "Destination node", hint = item.fields["Eligible migration nodes"], options = item.fields["Eligible migration nodes"].orEmpty().split(",").map(String::trim).filter(String::isNotBlank)),
                        ActionInput("online", "Live migration", required = false, initialValue = running.toString(), kind = InputKind.BOOLEAN),
                    ), confirmation = true, fixedParameters = context))
                    if (!template) {
                        add(ActionSpec("nav.snapshots", "Snapshots"))
                        add(ActionSpec("nav.firewall", "Firewall"))
                        if (kind == "lxc" && running) add(ActionSpec("nav.terminal", "Container terminal"))
                        if (qemu && (running || paused)) add(ActionSpec("nav.terminal", "VM console"))
                    }
                    }
                }
            }
            "nodes" -> listOf(
                ActionSpec("node.reboot", "Reboot node", confirmation = true, exactTarget = true, fixedParameters = mapOf("node" to item.id), warning = "All guests on this node are affected."),
                ActionSpec("node.shutdown", "Shut down node", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("node" to item.id), warning = "All guests on this node are affected."),
            )
            "snapshots" -> guestContext(featureId)?.let { context -> buildList {
                if (item.status != "current") add(ActionSpec("snapshot.rollback", "Rollback", confirmation = true, destructive = true, fixedParameters = context + ("snapshot" to item.id)))
                add(ActionSpec("snapshot.delete", "Delete snapshot", confirmation = true, destructive = true, fixedParameters = context + ("snapshot" to item.id)))
            } }.orEmpty()
            "firewall" -> guestContext(featureId)?.let { context -> buildList {
                add(ActionSpec(if (item.status == "disabled") "firewall.rule.enable" else "firewall.rule.disable", if (item.status == "disabled") "Enable rule" else "Disable rule", confirmation = true, fixedParameters = context + ("pos" to item.id)))
                add(ActionSpec("firewall.delete-rule", "Delete rule", confirmation = true, destructive = true, fixedParameters = context + ("pos" to item.id)))
            } }.orEmpty()
            "backups" -> if (item.id.startsWith("job:")) listOf(
                if (item.status == "paused") ActionSpec("backup-job.enable", "Enable backup job", confirmation = true, fixedParameters = mapOf("id" to item.id.removePrefix("job:")))
                else ActionSpec("backup-job.pause", "Pause backup job", confirmation = true, fixedParameters = mapOf("id" to item.id.removePrefix("job:"))),
            ) else emptyList()
            "replication" -> if (item.status !in setOf("disabled", "running")) listOf(ActionSpec("replication.run", "Run now", confirmation = true, fixedParameters = mapOf("id" to item.id))) else emptyList()
            "terminal" -> listOf(ActionSpec("nav.terminal", "Open session"))
            "console" -> if (item.status in setOf("running", "paused")) listOf(ActionSpec("nav.console", "Open console")) else emptyList()
            else -> emptyList()
        }
        ProductId.KUBERNETES -> when (base) {
            "nodes" -> listOf(
                ActionSpec("k8s.node.drain.preflight", "Preview drain"),
            ) + if (item.fields["RBAC drain permission"] == "Allowed") listOf(ActionSpec("k8s.node.drain", "Drain node", listOf(
                    ActionInput("gracePeriodSeconds", "Grace period seconds", initialValue = "30"),
                    ActionInput("deleteEmptyDirData", "Allow deleting pods with emptyDir data", required = false, initialValue = "false", kind = InputKind.BOOLEAN),
                ), confirmation = true, destructive = true,
                    warning = "Preview the drain first to inspect eviction behavior. Draining cordons the node and evicts eligible pods.",
                )) else emptyList()
            "workloads" -> when {
                item.id.startsWith("deployments/") -> buildList {
                    add(ActionSpec("nav.rollout", "Rollout history"))
                    if (item.fields["RBAC patch permission"] == "Allowed") {
                        add(ActionSpec("k8s.workload.restart", "Rolling restart", confirmation = true))
                        add(ActionSpec("k8s.workload.scale", "Scale replicas", listOf(ActionInput("replicas", "Replica count", initialValue = "1")), confirmation = true))
                        add(ActionSpec("k8s.rollout.rollback", "Roll back", confirmation = true, inputs = listOf(ActionInput("revision", "Target revision (blank for previous)", required = false))))
                    }
                } + deleteActionIfAllowed(item, "Delete workload")
                item.id.startsWith("statefulsets/") -> buildList {
                    if (item.fields["RBAC patch permission"] == "Allowed") {
                        add(ActionSpec("k8s.workload.restart", "Rolling restart", confirmation = true))
                        add(ActionSpec("k8s.workload.scale", "Scale replicas", listOf(ActionInput("replicas", "Replica count", initialValue = "1")), confirmation = true))
                    }
                } + deleteActionIfAllowed(item, "Delete workload")
                item.id.startsWith("daemonsets/") -> buildList {
                    if (item.fields["RBAC patch permission"] == "Allowed") {
                        add(ActionSpec("k8s.workload.restart", "Rolling restart", confirmation = true))
                    }
                } + deleteActionIfAllowed(item, "Delete workload")
                item.id.startsWith("pods/") -> listOf(
                    ActionSpec("nav.logs", "Recent pod logs"),
                ) + deleteActionIfAllowed(item, "Delete pod")
                else -> deleteActionIfAllowed(item, "Delete workload")
            }
            "rollout" -> if (item.status == "Current" || item.fields["RBAC patch permission"] != "Allowed") emptyList() else listOf(
                ActionSpec(
                    "k8s.rollout.rollback",
                    "Roll back to revision",
                    inputs = listOf(ActionInput("revision", "Target revision", initialValue = item.fields["Revision"].orEmpty())),
                    confirmation = true,
                    fixedParameters = mapOfNotNull(
                        "kind" to "Deployment",
                        "apiVersion" to "apps/v1",
                        "namespace" to item.fields["Namespace"],
                        "name" to item.fields["Deployment"],
                    ),
                ),
            )
            "resources" -> emptyList()
            "resource" -> deleteActionIfAllowed(item, "Delete resource")
            "object" -> emptyList()
            else -> emptyList()
        }
        ProductId.CLOUDFLARE -> when (base) {
            "mcp-portal" -> buildList {
                val portalId = cloudflareRoutePart(featureId, 2)
                add(ActionSpec(
                    "mcp.portal.server.update", "Edit server access",
                    inputs = cloudflareMcpPortalServerInputs(item.fields),
                    fixedParameters = mapOfNotNull("portalId" to portalId, "serverId" to item.id),
                ))
                add(ActionSpec(
                    "mcp.portal.server.delete", "Remove server from portal",
                    confirmation = true, destructive = true, exactTarget = true,
                    confirmationValue = item.id,
                    fixedParameters = mapOfNotNull("portalId" to portalId, "serverId" to item.id),
                    warning = "Users will no longer be able to access this MCP server through the selected portal.",
                ))
            }
            "access-apps" -> listOf(
                ActionSpec("access.app.update", "Edit application", inputs = cloudflareApplicationInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("appId" to item.id)),
                ActionSpec("access.app.revoke", "Revoke app sessions", confirmation = true, fixedParameters = mapOf("appId" to item.id), warning = "Users will need to authenticate again to this application."),
                ActionSpec("access.app.delete", "Delete application", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("appId" to item.id)),
            )
            "access-application" -> buildList {
                val appId = cloudflareRoutePart(featureId, 2)
                if (item.fields["Reusable"] == "true") {
                    add(ActionSpec(
                        "access.reusable-policy.update", "Edit reusable policy",
                        inputs = cloudflarePolicyInputs(FeatureContent(item.title, fields = item.fields)),
                        fixedParameters = mapOf("policyId" to item.id),
                        warning = CLOUDFLARE_POLICY_RULE_HINT,
                    ))
                    add(ActionSpec(
                        "access.app.policy.detach-reusable", "Detach reusable policy",
                        confirmation = true, destructive = true, exactTarget = true,
                        confirmationValue = item.id,
                        fixedParameters = mapOfNotNull("appId" to appId, "policyId" to item.id),
                        warning = "This removes the selected policy from this application. The reusable policy stays in the account library.",
                    ))
                } else {
                    add(ActionSpec("access.policy.update", "Edit policy", inputs = cloudflarePolicyInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOfNotNull("appId" to appId, "policyId" to item.id), warning = CLOUDFLARE_POLICY_RULE_HINT))
                    add(ActionSpec("access.policy.make-reusable", "Make reusable", confirmation = true, fixedParameters = mapOfNotNull("appId" to appId, "policyId" to item.id), warning = "This changes the selected policy into an account-level reusable policy."))
                    add(ActionSpec("access.policy.delete", "Delete policy", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOfNotNull("appId" to appId, "policyId" to item.id)))
                }
            }
            "access-policies" -> listOf(
                ActionSpec("access.reusable-policy.update", "Edit reusable policy", inputs = cloudflarePolicyInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("policyId" to item.id), warning = CLOUDFLARE_POLICY_RULE_HINT),
                ActionSpec("access.reusable-policy.delete", "Delete reusable policy", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("policyId" to item.id)),
            )
            "access-users" -> buildList {
                add(ActionSpec("access.user.update", "Edit user", inputs = listOf(
                    ActionInput("name", "Name", required = false, initialValue = item.fields["Name"].orEmpty()),
                    ActionInput("email", "Email address", initialValue = item.fields["Email"].orEmpty()),
                ), fixedParameters = mapOf("userId" to item.id)))
                accessSeatAction(item.id, item.fields)?.let(::add)
                add(ActionSpec("access.user.revoke", "Revoke sessions", confirmation = true, fixedParameters = mapOf(
                    "email" to item.fields["Email"].orEmpty(),
                ), warning = "This signs the user out of Access applications."))
                add(ActionSpec("access.user.delete", "Delete user", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("userId" to item.id)))
            }
            "access-user" -> if (item.fields["Authenticator ID"] != null) {
                val userId = content?.fields?.get("User ID") ?: cloudflareRoutePart(featureId, 2)
                listOf(ActionSpec(
                    "access.user.passkey.delete", "Remove passkey",
                    confirmation = true, destructive = true, exactTarget = true,
                    confirmationValue = item.id,
                    fixedParameters = mapOfNotNull("userId" to userId, "authenticatorId" to item.id),
                    warning = "Removing this enrollment revokes the passkey. The user must register it again to use it for sign-in.",
                ))
            } else emptyList()
            "scim-users" -> listOf(ActionSpec(
                "access.scim-user.delete", "Remove SCIM user", confirmation = true, destructive = true, exactTarget = true,
                fixedParameters = mapOf("resourceId" to item.id),
                warning = "This removes the SCIM managed user from Cloudflare Access. The identity provider may recreate it during its next sync.",
            ))
            "scim-groups" -> listOf(ActionSpec(
                "access.scim-group.delete", "Remove SCIM group", confirmation = true, destructive = true, exactTarget = true,
                fixedParameters = mapOf("resourceId" to item.id),
                warning = "This removes the SCIM managed group from Cloudflare Access. The identity provider may recreate it during its next sync.",
            ))
            "access-groups" -> listOf(
                ActionSpec("access.group.update", "Edit group", inputs = cloudflareGroupInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("groupId" to item.id), warning = "Leave a rules field unchanged to keep it. Use [] to clear a full rule list."),
                ActionSpec("access.group.delete", "Delete group", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("groupId" to item.id)),
            )
            "identity-providers" -> if (item.fields["Read only"] == "true") emptyList() else listOf(
                ActionSpec("access.identity-provider.update", "Edit provider", inputs = cloudflareIdentityProviderInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("providerId" to item.id)),
                ActionSpec("access.identity-provider.delete", "Delete provider", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("providerId" to item.id)),
            )
            "service-tokens" -> buildList {
                val leaked = item.status.equals("leaked", ignoreCase = true)
                val editInputs = buildList {
                    add(ActionInput("name", "Token name", initialValue = item.title))
                    add(ActionInput("duration", "Lifetime", required = false, initialValue = item.fields["Duration"].orEmpty()))
                    if (!leaked) add(ActionInput("enabled", "Enabled", required = false, initialValue = (item.fields["Enabled"] ?: "true"), kind = InputKind.OPTIONAL_BOOLEAN))
                }
                add(ActionSpec(
                    "access.service-token.update", "Edit token", inputs = editInputs,
                    fixedParameters = mapOf("serviceTokenId" to item.id),
                    warning = if (leaked) "A reported leaked token stays disabled until its secret is rotated." else null,
                ))
                add(ActionSpec(
                    "access.service-token.rotate", "Rotate secret",
                    inputs = if (leaked) emptyList() else listOf(ActionInput(
                        "previousClientSecretExpiresAt",
                        "Old secret valid until (UTC)",
                        required = false,
                        hint = "Blank ends it immediately; set a UTC time only when clients need a short overlap.",
                    )),
                    confirmation = true,
                    fixedParameters = mapOf("serviceTokenId" to item.id),
                    warning = if (leaked) {
                        "This token was reported leaked. Cloudflare will invalidate the old secret immediately and show the new secret once."
                    } else {
                        "A new secret is issued. Update dependent clients; the old secret ends at the selected time."
                    },
                ))
                if (!leaked) add(ActionSpec(
                    "access.service-token.refresh", "Extend expiry", confirmation = true,
                    fixedParameters = mapOf("serviceTokenId" to item.id),
                    warning = "Extends token expiration without changing the client secret.",
                ))
                add(ActionSpec(
                    "access.service-token.delete", "Delete token", confirmation = true, destructive = true,
                    exactTarget = true, fixedParameters = mapOf("serviceTokenId" to item.id),
                ))
            }
            "device-posture" -> listOf(
                ActionSpec("access.posture.update", "Edit rule", inputs = cloudflarePostureRuleInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("ruleId" to item.id)),
                ActionSpec("access.posture.delete", "Delete rule", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("ruleId" to item.id)),
            )
            "posture-integrations" -> listOf(
                ActionSpec("access.posture-integration.update", "Edit integration", inputs = cloudflarePostureIntegrationInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("integrationId" to item.id)),
                ActionSpec("access.posture-integration.delete", "Delete integration", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("integrationId" to item.id)),
            )
            "warp-devices" -> listOf(
                ActionSpec(
                    "warp-device.tags.update", "Replace device tags",
                    inputs = listOf(cloudflareWarpTagsInput(item.fields["Edit payload JSON"])),
                    fixedParameters = mapOf("deviceId" to item.id),
                    warning = "Use one name=value pair per line. Saving replaces all tags; maximum 25.",
                ),
                ActionSpec(
                    "warp-device.delete", "Delete WARP device",
                    confirmation = true, destructive = true, exactTarget = true,
                    confirmationValue = item.id,
                    fixedParameters = mapOf("deviceId" to item.id),
                    warning = "This permanently deletes the selected WARP device from the account.",
                ),
            )
            "warp-registrations" -> listOf(ActionSpec(
                "warp-registration.delete", "Delete WARP registration",
                confirmation = true, destructive = true, exactTarget = true,
                confirmationValue = item.id,
                fixedParameters = mapOf("registrationId" to item.id),
                warning = "This permanently deletes the selected WARP registration.",
            ))
            "gateway-policies" -> buildList {
                if (item.fields["Has default expiration"] == "true") add(ActionSpec(
                    "gateway.rule.reset-expiration", "Reset policy expiration",
                    confirmation = true,
                    fixedParameters = mapOf("ruleId" to item.id),
                    warning = "This restarts the rule's configured default duration and can keep this temporary policy active longer.",
                ))
                add(ActionSpec(
                    if (item.fields["Enabled"] == "false") "gateway.rule.enable" else "gateway.rule.disable",
                    if (item.fields["Enabled"] == "false") "Enable policy" else "Disable policy",
                    confirmation = true,
                    fixedParameters = mapOf("ruleId" to item.id),
                ))
                add(ActionSpec("gateway.rule.update", "Edit policy", inputs = cloudflareGatewayRuleInputs(FeatureContent(item.title, fields = item.fields)), fixedParameters = mapOf("ruleId" to item.id)))
                add(ActionSpec("gateway.rule.delete", "Delete policy", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("ruleId" to item.id)))
            }
            "gateway-list" -> listOf(ActionSpec(
                "gateway.list.items.remove", "Remove entry",
                confirmation = true,
                destructive = true,
                fixedParameters = mapOfNotNull(
                    "listId" to cloudflareRoutePart(featureId, 2),
                    "values" to item.id,
                ),
                warning = "Removing this value can change which traffic matches Gateway rules.",
            ))
            in cloudflareManagedCollectionRoutes -> buildList {
                val route = base
                val detailRoute = cloudflareManagedCollectionToDetail.getValue(route)
                if (detailRoute == "gateway-certificate") {
                    add(ActionSpec(
                        if (item.fields["Status"] == "active") "gateway.certificate.deactivate" else "gateway.certificate.activate",
                        if (item.fields["Status"] == "active") "Deactivate" else "Activate",
                        confirmation = true,
                        fixedParameters = mapOfNotNull("resourceId" to item.id),
                    ))
                }
                if (route == "access-populations") {
                    add(ActionSpec("nav.access-population-users", "View members", fixedParameters = mapOf("populationId" to item.id)))
                }
                val spec = cloudflareManagedCapabilities[route] ?: Triple(true, true, true)
                val canManageItem = route !in setOf("dlp-profiles", "dlp-custom-entries") || item.fields["Type"] == "custom"
                if (canManageItem && route == "dlp-custom-entries" && spec.second) add(ActionSpec(
                    "dlp.entry.update", "Edit detection",
                    inputs = cloudflareDlpEntryInputs(FeatureContent(item.title, fields = item.fields)),
                    fixedParameters = mapOf("entryId" to item.id),
                ))
                if (canManageItem && spec.second && route != "dlp-custom-entries") add(ActionSpec(
                    if (route.startsWith("gateway-")) "gateway.resource.update" else "access.resource.update",
                    "Edit",
                    inputs = listOf(ActionInput(
                        "settingsJson", "Settings JSON", kind = InputKind.MULTILINE,
                        initialValue = item.fields["Edit payload JSON"].orEmpty(),
                        hint = cloudflareManagedEditHint(route),
                    )),
                    fixedParameters = mapOf("resourceRoute" to route, "resourceId" to item.id),
                ))
                if (canManageItem && route == "dlp-custom-entries" && spec.third) add(ActionSpec(
                    "dlp.entry.delete", "Delete detection",
                    confirmation = true,
                    destructive = true,
                    exactTarget = true,
                    confirmationValue = item.id,
                    fixedParameters = mapOf("entryId" to item.id),
                    warning = cloudflareManagedWarning(route),
                ))
                if (canManageItem && spec.third && route != "dlp-custom-entries") add(ActionSpec(
                    if (route.startsWith("gateway-")) "gateway.resource.delete" else "access.resource.delete",
                    "Delete",
                    confirmation = true,
                    destructive = true,
                    exactTarget = true,
                    fixedParameters = mapOf("resourceRoute" to route, "resourceId" to item.id),
                    warning = cloudflareManagedWarning(route),
                ))
            }
            "access-population-users" -> listOf(
                ActionSpec("access.population.user.update", "Edit user", inputs = listOf(ActionInput("settingsJson", "User JSON", kind = InputKind.MULTILINE, initialValue = item.fields["Edit payload JSON"].orEmpty())), fixedParameters = mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2), "userId" to item.id)),
                ActionSpec("access.population.user.delete", "Remove user", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2), "userId" to item.id)),
            )
            "tunnels" -> listOf(
                ActionSpec("tunnel.update", "Rename Tunnel", inputs = listOf(ActionInput("name", "Tunnel name", initialValue = item.title)), fixedParameters = mapOf("tunnelId" to item.id)),
                ActionSpec("tunnel.token.get", "Show connector token", confirmation = true, fixedParameters = mapOf("tunnelId" to item.id)),
                ActionSpec("tunnel.delete", "Delete Tunnel", confirmation = true, destructive = true, exactTarget = true, fixedParameters = mapOf("tunnelId" to item.id), warning = "Delete the Tunnel only after its ingress routes and connectors are no longer in use."),
            )
            "dns" -> zoneId(featureId)?.let { zone -> buildList {
                if (item.fields["Type"] in setOf("A", "AAAA", "CNAME", "MX", "TXT")) add(ActionSpec("dns.update", "Edit record", listOf(
                    ActionInput("type", "Record type", initialValue = item.fields["Type"].orEmpty()),
                    ActionInput("name", "Name", initialValue = item.fields["Name"].orEmpty()),
                    ActionInput("content", "Content", initialValue = item.fields["Content"].orEmpty()),
                    ActionInput("ttl", "TTL", required = false, initialValue = item.fields["TTL"] ?: "1"),
                    ActionInput("priority", "MX priority", required = false, initialValue = item.fields["Priority"].orEmpty()),
                    ActionInput("comment", "Comment", required = false, initialValue = item.fields["Comment"].orEmpty()),
                ), fixedParameters = mapOf("zoneId" to zone)))
                if (item.fields["Proxy eligible"] == "Yes") add(ActionSpec("dns.proxy", if (item.status == "proxied") "Disable proxy" else "Enable proxy", listOf(ActionInput("proxied", "Proxy enabled", initialValue = (item.status != "proxied").toString(), kind = InputKind.BOOLEAN)), fixedParameters = mapOf("zoneId" to zone)))
                add(ActionSpec("dns.delete", "Delete record", confirmation = true, destructive = true, fixedParameters = mapOf("zoneId" to zone)))
            } }.orEmpty()
            "accounts", "overview" -> if (item.id.startsWith("account:")) emptyList() else listOf(
                ActionSpec("nav.dns", "DNS records"), ActionSpec("nav.security", "Security and settings"), ActionSpec("nav.analytics", "Analytics"),
                if (item.fields["Paused"] == "true") ActionSpec("zone.unpause", "Unpause zone", fixedParameters = mapOf("zoneId" to item.id))
                else ActionSpec("zone.pause", "Pause zone", confirmation = true, fixedParameters = mapOf("zoneId" to item.id)),
                ActionSpec(
                    "zone.delete", "Remove zone", confirmation = true, destructive = true,
                    fixedParameters = mapOf("zoneId" to item.id), confirmationValue = item.title,
                    warning = "Removing this zone deletes its DNS and Cloudflare configuration. Type the domain name to confirm.",
                ),
            )
            "security" -> when {
                item.id.startsWith("setting:") -> {
                    val setting = item.id.removePrefix("setting:")
                    if (item.fields["Editable"] == "true" && setting in setOf("ssl", "security_level", "always_use_https", "min_tls_version", "automatic_https_rewrites", "browser_cache_ttl", "browser_check", "development_mode")) {
                        listOf(ActionSpec("zone.setting.update", "Update setting", listOf(ActionInput(
                            "value", "Setting value (JSON)", initialValue = item.fields["JSON value"].orEmpty(),
                            hint = "Use JSON values such as true, false, 300, or \"full\".",
                        )), confirmation = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty(), "settingId" to setting)))
                    } else emptyList()
                }
                item.id.startsWith("firewall:") -> listOf(
                    ActionSpec("firewall.update", "Edit firewall rule", listOf(
                        ActionInput("description", "Description", required = false, initialValue = item.fields["Description"].orEmpty()),
                        ActionInput("expression", "Rule expression", initialValue = item.fields["Expression"].orEmpty()),
                        ActionInput("action", "Action", initialValue = item.fields["Action"].orEmpty()),
                    ), confirmation = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty())),
                    ActionSpec("firewall.delete", "Delete firewall rule", confirmation = true, destructive = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty())),
                )
                item.id.startsWith("page-rule:") -> listOf(
                    ActionSpec("pagerule.update", "Edit page rule", listOf(ActionInput(
                        "rule", "Page rule JSON", kind = InputKind.MULTILINE,
                        initialValue = item.fields["Rule JSON"].orEmpty(),
                        hint = "Edit targets, actions, priority, or status as JSON.",
                    )), confirmation = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty())),
                    ActionSpec("pagerule.delete", "Delete page rule", confirmation = true, destructive = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty())),
                )
                item.id.startsWith("ruleset:") && item.fields["Kind"] == "managed" -> {
                    if (item.fields["Phase"] != "http_request_firewall_managed") emptyList()
                    else when (item.fields["Managed enabled"]) {
                        "true" -> listOf(ActionSpec(
                            "ruleset.managed.disable", "Disable managed WAF",
                            fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty()),
                        ))
                        "false" -> listOf(ActionSpec(
                            "ruleset.managed.enable", "Enable managed WAF",
                            fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty()),
                        ))
                        else -> emptyList()
                    }
                }
                item.id.startsWith("ruleset:") &&
                    (item.fields["Kind"] == "zone" || item.fields["Kind"] == "custom") -> {
                    val rulesetId = item.id.removePrefix("ruleset:")
                    listOf(
                        ActionSpec("ruleset.update", "Edit WAF ruleset", listOf(ActionInput(
                            "ruleset", "WAF ruleset JSON", kind = InputKind.MULTILINE,
                            initialValue = item.fields["Ruleset JSON"].orEmpty(),
                            hint = "Preserve kind, phase, and existing rules while editing.",
                        )), confirmation = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty())),
                        ActionSpec("ruleset.rule.create", "Add WAF rule", listOf(ActionInput(
                            "rule", "WAF rule JSON", kind = InputKind.MULTILINE,
                            hint = "Example: {\"action\":\"block\",\"expression\":\"ip.src eq 192.0.2.1\"}",
                        )), confirmation = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty(), "rulesetId" to rulesetId)),
                        ActionSpec("ruleset.delete", "Delete WAF ruleset", confirmation = true, destructive = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty())),
                    )
                }
                item.id.startsWith("waf-rule:") &&
                    (item.fields["Ruleset kind"] == "zone" || item.fields["Ruleset kind"] == "custom") -> {
                    val parts = item.id.removePrefix("waf-rule:").split(':', limit = 2)
                    if (parts.size == 2) listOf(
                        ActionSpec("ruleset.rule.update", "Edit WAF rule", listOf(ActionInput(
                            "rule", "WAF rule JSON", kind = InputKind.MULTILINE,
                            initialValue = item.fields["Rule JSON"].orEmpty(),
                            hint = "Edit the rule as JSON; preserve action parameters you still need.",
                        )), confirmation = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty(), "rulesetId" to parts[0])),
                        ActionSpec("ruleset.rule.delete", "Delete WAF rule", confirmation = true, destructive = true, fixedParameters = mapOf("zoneId" to zoneId(featureId).orEmpty(), "rulesetId" to parts[0])),
                    ) else emptyList()
                }
                else -> emptyList()
            }
            else -> emptyList()
        }
        ProductId.PANELICA, ProductId.PLESK, ProductId.CPANEL -> when (base) {
            "snapshots" -> if (profile.product == ProductId.PANELICA) listOf(
                ActionSpec(
                    "snapshot.restore", "Restore snapshot", confirmation = true, destructive = true,
                    exactTarget = true,
                    warning = "Restoring replaces the selected hosted domain with this snapshot.",
                ),
                ActionSpec(
                    "snapshot.delete", "Delete snapshot", confirmation = true, destructive = true,
                    exactTarget = true,
                    warning = "This permanently removes the selected snapshot.",
                ),
            ) else emptyList()
            "services" -> if (profile.product == ProductId.CPANEL) listOf(ActionSpec("service.restart", "Restart service")) else {
                val running = hostingServiceRunningState(item)
                buildList {
                    if (running != true) add(ActionSpec("service.start", "Start"))
                    if (running != false) {
                        add(ActionSpec("service.stop", "Stop", confirmation = true))
                        add(ActionSpec("service.restart", "Restart", confirmation = true))
                    }
                }
            }
            "backups" -> when (profile.product) {
                ProductId.PANELICA -> buildList {
                    if (item.fields["Can restore"] != "No") add(ActionSpec(
                        "backup.restore",
                        "Restore backup",
                        confirmation = true,
                        destructive = true,
                        exactTarget = true,
                        warning = "Restoring replaces files and data included in this backup. Verify the backup and account scope first.",
                    ))
                    if (item.fields["Can delete"] != "No") add(ActionSpec(
                        "backup.delete",
                        "Delete backup",
                        confirmation = true,
                        destructive = true,
                        exactTarget = true,
                        confirmationValue = item.id,
                        warning = "This permanently removes the selected backup record.",
                    ))
                }
                ProductId.PLESK -> listOf(ActionSpec(
                    "backup.restore", "Restore backup", inputs = listOf(ActionInput(
                        "domain_names", "Domains to restore (comma-separated)", required = false, kind = InputKind.MULTILINE,
                        hint = "Leave blank to restore the full server backup. Enter domain names to restore only those domains.",
                    )), confirmation = true, destructive = true, exactTarget = true,
                    warning = "Restoring can replace server or domain data. Confirm the selected backup and scope before continuing.",
                ))
                ProductId.CPANEL -> buildList {
                    if (item.id.startsWith("full:") || item.id.startsWith("full-run:") || item.id.startsWith("srv:") || item.id.startsWith("date:")) {
                        add(ActionSpec(
                            "backup.restore", "Restore backup", confirmation = true, destructive = true, exactTarget = true,
                            warning = "Restoring overwrites account data. Check the selected backup and account before continuing.",
                        ))
                    }
                    if (item.id.startsWith("full:") || item.id.startsWith("full-run:") || item.id.startsWith("srv:")) {
                        add(ActionSpec(
                            "backup.delete", "Delete backup archive", confirmation = true, destructive = true, exactTarget = true,
                            warning = "This permanently removes the selected backup archive.",
                        ))
                    }
                }
                else -> emptyList()
            }
            "domains" -> buildList {
                addAll(hostingSuspensionActions(item, "domain"))
                add(ActionSpec(
                    "domain.delete", "Delete domain", confirmation = true, destructive = true, exactTarget = true,
                    warning = if (profile.product == ProductId.CPANEL) {
                        "Deleting a primary domain removes its owning cPanel account and account data."
                    } else "This permanently removes the selected hosted domain.",
                ))
            }
            "users" -> buildList {
                addAll(hostingSuspensionActions(item, "user"))
                add(ActionSpec(
                    "user.delete", "Delete user", confirmation = true, destructive = true, exactTarget = true,
                    warning = "This permanently removes the selected hosting account and may remove its hosted data.",
                ))
            }
            "email" -> buildList {
                addAll(hostingSuspensionActions(item, "email"))
                add(ActionSpec("email.password", "Change password", listOf(ActionInput("password", "New password", kind = InputKind.SECRET))))
                add(ActionSpec("email.delete", "Delete mailbox", confirmation = true, destructive = true, exactTarget = true,
                    warning = "This permanently removes the selected mailbox and its stored mail."))
            }
            "files" -> {
                if (item.status.equals("account root", ignoreCase = true) || item.status.equals("domain root", ignoreCase = true)) {
                    listOf(ActionSpec("nav.file", "Open files"))
                } else {
                    val isDirectory = item.status.equals("directory", ignoreCase = true) || item.status.equals("folder", ignoreCase = true) || item.status.equals("dir", ignoreCase = true)
                    if (isDirectory) buildList {
                        add(ActionSpec("nav.file", "Open directory"))
                        add(textFileUploadAction(profile.product, featureId, item))
                        add(ActionSpec("file.rename", "Rename directory", listOf(ActionInput("new_name", "New name"))))
                        add(filePermissionsAction(profile.product, item, isDirectory = true))
                    } else buildList {
                        add(ActionSpec(
                            "file.read", "View file text", confirmation = true,
                            warning = "Text is shown in the action result. Binary file export is not available in this build.",
                        ))
                        add(ActionSpec(
                            "file.write", "Overwrite text file",
                            listOf(
                                ActionInput("path", "File path", initialValue = fileContext(profile.product, featureId, item, content)["path"].orEmpty()),
                                ActionInput("content", "Complete file content", kind = InputKind.MULTILINE, hint = "Existing content is not loaded. Enter the full text to replace the file."),
                            ),
                            confirmation = true,
                            warning = "This replaces the selected file contents. Binary editing is not supported.",
                        ))
                        add(ActionSpec("file.rename", "Rename file", listOf(ActionInput("new_name", "New name"))))
                        add(filePermissionsAction(profile.product, item, isDirectory = false))
                        if (profile.product != ProductId.PLESK && isArchiveFile(item)) {
                            val filePath = fileContext(profile.product, featureId, item, content)["path"].orEmpty()
                            val parentPath = filePath.substringBeforeLast('/', "")
                            add(ActionSpec(
                                "file.extract", "Extract archive",
                                listOf(
                                    ActionInput("archive_path", "Archive path", initialValue = filePath),
                                    ActionInput("destination_path", "Destination directory", initialValue = parentPath),
                                    ActionInput("remove_archive", "Remove archive after extraction", required = false, initialValue = "false", kind = InputKind.BOOLEAN),
                                ),
                                confirmation = true,
                                warning = "Extraction may overwrite files in the destination directory.",
                            ))
                        }
                        add(ActionSpec("file.delete", "Delete file", confirmation = true, destructive = true))
                    }
                }
            }
            else -> emptyList()
        }
    }
}

private fun hostingSuspensionActions(item: FeatureItem, entity: String): List<ActionSpec> {
    val rawStatus = item.fields["Status"] ?: item.status
    val suspended = when (rawStatus?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')) {
        "suspended", "disabled", "inactive", "locked" -> true
        "active", "enabled", "running", "online", "healthy" -> false
        else -> null
    }
    return buildList {
        if (suspended != true) add(ActionSpec("${entity}.suspend", "Suspend", confirmation = true))
        if (suspended != false) add(ActionSpec("${entity}.resume", "Resume"))
    }
}

private fun hostingServiceRunningState(item: FeatureItem): Boolean? = when (
    (item.fields["Status"] ?: item.status)?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')
) {
    "running", "active", "enabled", "online", "healthy", "up" -> true
    "stopped", "inactive", "disabled", "down" -> false
    else -> null
}

private fun deleteActionIfAllowed(item: FeatureItem, label: String): List<ActionSpec> {
    return if (item.fields["RBAC delete permission"] == "Allowed") {
        listOf(ActionSpec("k8s.resource.delete", label, confirmation = true, destructive = true))
    } else emptyList()
}

internal fun openFeatureForItem(
    profile: ConnectionProfile,
    featureId: String,
    item: FeatureItem,
    content: FeatureContent? = null,
): String? {
    val base = featureId.substringBefore(':').substringBefore('?')
    return when (profile.product) {
        ProductId.PROXMOX -> when (base) {
            "overview" -> item.fields["Feature route"]?.takeIf { route ->
                route.startsWith("node:") || route.startsWith("task:") || route.startsWith("guest:") ||
                    route.startsWith("storage:") || route.startsWith("disk:") || route in setOf("nodes", "tasks", "storage")
            }
            "guests" -> guestIdContext(item.id).takeIf { it.size == 3 }?.let { "guest:${it.getValue("node")}:${it.getValue("kind")}:${it.getValue("vmid")}" }
            "nodes" -> "node:${item.id}"
            "storage" -> item.id.split(':', limit = 2).takeIf { it.size == 2 }?.let { "storage:${it[0]}:${it[1]}" }
            "disks" -> item.fields["Feature route"]?.takeIf { it.startsWith("disk:") }
            "tasks" -> item.id.split(':', limit = 2).takeIf { it.size == 2 }?.let { "task:${it[0]}:${it[1]}" }
            "backups" -> if (item.id.startsWith("archive:")) item.id.removePrefix("archive:").let { "backup:$it" } else null
            "terminal" -> if (item.id.startsWith("node:") || item.id.startsWith("lxc:")) "terminal:${item.id}" else null
            "console" -> if (item.id.startsWith("qemu:") && item.status in setOf("running", "paused")) "console:${item.id}" else null
            else -> null
        }
        ProductId.KUBERNETES -> when (base) {
            "resources" -> {
                val resourcePath = item.fields["Resource path"]
                val version = item.fields["Version"]
                val group = item.fields["API group"]?.takeUnless { it == "core" }.orEmpty()
                if (!resourcePath.isNullOrBlank() && !version.isNullOrBlank()) {
                    "resource:${if (group.isBlank()) "core" else group}/$version/$resourcePath"
                } else null
            }
            "resource" -> {
                val resourceKey = featureId.substringAfter(':').substringBefore('?')
                val name = item.fields["Name"]
                val namespace = item.fields["Namespace"].orEmpty()
                when {
                    resourceKey.isBlank() || name.isNullOrBlank() -> null
                    profile.isDemo && resourceKey == "core/v1/pods" && namespace.isNotBlank() -> "pod:$namespace:$name"
                    else -> "object:$resourceKey:$namespace:$name"
                }
            }
            "workloads" -> if (profile.isDemo && item.id.startsWith("pods/")) {
                item.id.split('/', limit = 3).takeIf { it.size == 3 }?.let { "pod:${it[1]}:${it[2]}" }
                    ?: resourceObjectRoute(item)
            } else resourceObjectRoute(item)
            "helm" -> {
                val parts = item.id.split('/', limit = 2)
                val namespace = item.fields["Namespace"]?.takeIf { it.isNotBlank() } ?: parts.getOrNull(0)
                val release = item.title.takeIf { it.isNotBlank() } ?: parts.getOrNull(1)
                if (namespace.isNullOrBlank() || release.isNullOrBlank()) null else "helm:$namespace:$release"
            }
            else -> null
        }
        ProductId.CLOUDFLARE -> when (base) {
            "zero-trust", "device-management", "warp-devices", "warp-registrations", "access-management", "gateway-management", "dlp-management", "access-apps", "access-users", "access-user", "access-jit-requests", "access-jit-request", "identity-providers", "gateway-lists", "tunnels",
            "warp-device-profiles", "warp-device-profile", "warp-split-tunnel", "warp-fallback-domains",
            "mcp-servers", "mcp-portals", "mcp-portal" -> item.fields["Feature route"]
            "identity-provider" -> item.fields["Feature route"]
            in cloudflareManagedCollectionRoutes, "access-saml-certificates", "access-population-users" -> item.fields["Feature route"]
            "accounts", "overview" -> if (!item.id.startsWith("account:")) "dns:${item.id}" else null
            else -> null
        }
        ProductId.PANELICA -> if (base == "files") fileFeaturePath(profile.product, featureId, item, content) else null
        ProductId.PLESK, ProductId.CPANEL -> if (base == "files") fileFeaturePath(profile.product, featureId, item, content) else null
    }
}

internal fun navigationActions(
    profile: ConnectionProfile,
    featureId: String,
    item: FeatureItem,
    content: FeatureContent? = null,
): List<ActionSpec> = itemActions(profile, featureId, item, content).filter { it.id.startsWith("nav.") }

internal fun actionTarget(profile: ConnectionProfile, featureId: String, item: FeatureItem?): String? = when {
    profile.product == ProductId.KUBERNETES && featureId.startsWith("object:") -> featureId
    item == null -> null
    profile.product == ProductId.PROXMOX && featureId.startsWith("guests") -> item.id
    profile.product == ProductId.KUBERNETES && featureId.startsWith("workloads") -> item.id
    profile.product == ProductId.CLOUDFLARE && featureId.substringBefore(':').substringBefore('?') == "security" -> when {
        item.id.startsWith("firewall:") -> item.id.removePrefix("firewall:")
        item.id.startsWith("page-rule:") -> item.id.removePrefix("page-rule:")
        item.id.startsWith("ruleset:") -> item.id.removePrefix("ruleset:")
        item.id.startsWith("waf-rule:") -> item.id.substringAfterLast(':')
        else -> item.id
    }
    profile.product == ProductId.CPANEL && featureId.substringBefore(':').substringBefore('?') == "domains" -> item.fields["Domain"] ?: item.id
    profile.product == ProductId.CPANEL && featureId.substringBefore(':').substringBefore('?') == "users" -> item.fields["User"] ?: item.id
    else -> item.id
}

internal fun actionFixedParameters(
    profile: ConnectionProfile,
    featureId: String,
    item: FeatureItem?,
    spec: ActionSpec,
    content: FeatureContent? = null,
): Map<String, String> {
    val fromItem = item?.let { current ->
        when (profile.product) {
            ProductId.PROXMOX -> guestIdContext(current.id)
            ProductId.KUBERNETES -> {
                if (featureId.substringBefore(':').substringBefore('?') !in setOf("resources", "resource", "workloads")) emptyMap()
                else mapOfNotNull(
                    "kind" to current.fields["Kind"],
                    "apiVersion" to current.fields["API version"],
                    "namespace" to current.fields["Namespace"],
                    "name" to current.fields["Name"],
                )
            }
            ProductId.CLOUDFLARE -> emptyMap()
            else -> emptyMap()
        }
    }.orEmpty()
        val cloudflareRouteParams = if (profile.product == ProductId.CLOUDFLARE) {
        mapOfNotNull("accountId" to cloudflareAccountId(featureId)) + when (featureId.substringBefore(':')) {
            "access-application" -> mapOfNotNull("appId" to cloudflareRoutePart(featureId, 2))
            "warp-device-profile" -> mapOfNotNull("profileId" to cloudflareRoutePart(featureId, 2))
            "warp-split-tunnel" -> mapOfNotNull(
                "profileId" to cloudflareRoutePart(featureId, 2),
                "routeType" to cloudflareRoutePart(featureId, 3),
            )
            "warp-fallback-domains" -> mapOfNotNull("profileId" to cloudflareRoutePart(featureId, 2))
            "mcp-server" -> mapOfNotNull("serverId" to cloudflareRoutePart(featureId, 2))
            "mcp-portal" -> mapOfNotNull("portalId" to cloudflareRoutePart(featureId, 2))
            "mcp-portal-server" -> mapOfNotNull(
                "portalId" to cloudflareRoutePart(featureId, 2),
                "serverId" to cloudflareRoutePart(featureId, 3),
            )
            "tunnel" -> mapOfNotNull("tunnelId" to cloudflareRoutePart(featureId, 2))
            "gateway-list" -> mapOfNotNull("listId" to cloudflareRoutePart(featureId, 2))
            "access-population" -> mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2), "resourceId" to cloudflareRoutePart(featureId, 2))
            "access-population-users" -> mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2))
            "access-population-user" -> mapOfNotNull("populationId" to cloudflareRoutePart(featureId, 2), "userId" to cloudflareRoutePart(featureId, 3))
            "access-saml-certificate" -> mapOfNotNull("resourceId" to cloudflareRoutePart(featureId, 2))
            in cloudflareManagedDetailRoutes -> mapOfNotNull("resourceId" to cloudflareRoutePart(featureId, 2))
            "scim-users", "scim-groups", "scim-logs" -> mapOfNotNull("identityProviderId" to cloudflareRoutePart(featureId, 2))
            else -> emptyMap()
        }
    } else emptyMap()
    val zone = if (profile.product == ProductId.CLOUDFLARE && featureId.substringBefore(':') in setOf("dns", "security", "analytics")) {
        zoneId(featureId)?.let { mapOf("zoneId" to it) }.orEmpty()
    } else emptyMap()
    val file = if (featureId == "files" || featureId.startsWith("files:")) fileContext(profile.product, featureId, item, content) else emptyMap()
    return fromItem + cloudflareRouteParams + zone + file + spec.fixedParameters
}

private val cloudflareManagedDetailToCollection = mapOf(
    "access-bookmark" to "access-bookmarks",
    "access-custom-page" to "access-custom-pages",
    "access-certificate" to "access-certificates",
    "access-federation-grant" to "access-federation-grants",
    "access-tag" to "access-tags",
    "access-population" to "access-populations",
    "access-gateway-ca-certificate" to "access-gateway-ca",
    "gateway-location" to "gateway-locations",
    "gateway-profile" to "gateway-profiles",
    "gateway-pacfile" to "gateway-pacfiles",
    "gateway-proxy-endpoint" to "gateway-proxy-endpoints",
    "gateway-certificate" to "gateway-certificates",
    "gateway-operation" to "gateway-operations",
    "dlp-profile" to "dlp-profiles",
    "dlp-entry" to "dlp-custom-entries",
    "dlp-data-class" to "dlp-data-classes",
)
private val cloudflareManagedDetailRoutes = cloudflareManagedDetailToCollection.keys
private val cloudflareManagedCollectionRoutes = cloudflareManagedDetailToCollection.values.toSet()
private val cloudflareManagedCollectionToDetail = cloudflareManagedDetailToCollection.entries.associate { (detail, collection) -> collection to detail }
private val cloudflareManagedCapabilities = mapOf(
    "access-bookmarks" to Triple(true, true, true),
    "access-custom-pages" to Triple(true, true, true),
    "access-certificates" to Triple(true, true, true),
    "access-federation-grants" to Triple(true, false, true),
    "access-tags" to Triple(true, true, true),
    "access-populations" to Triple(true, true, true),
    "access-gateway-ca" to Triple(false, false, true),
    "gateway-locations" to Triple(true, true, true),
    "gateway-profiles" to Triple(true, true, true),
    "gateway-pacfiles" to Triple(true, true, true),
    "gateway-proxy-endpoints" to Triple(true, true, true),
    "gateway-certificates" to Triple(true, false, true),
    "gateway-operations" to Triple(false, false, false),
    "dlp-profiles" to Triple(true, true, true),
    "dlp-custom-entries" to Triple(true, true, true),
    "dlp-data-classes" to Triple(true, true, true),
)

private fun cloudflareManagedLabel(route: String): String = when (route) {
    "access-bookmarks" -> "bookmark"
    "access-custom-pages" -> "custom page"
    "access-certificates" -> "mTLS certificate"
    "access-federation-grants" -> "federation grant"
    "access-tags" -> "tag"
    "access-populations" -> "user population"
    "access-gateway-ca" -> "SSH authority"
    "gateway-locations" -> "location"
    "gateway-profiles" -> "profile"
    "gateway-pacfiles" -> "PAC file"
    "gateway-proxy-endpoints" -> "proxy endpoint"
    "gateway-certificates" -> "certificate"
    "gateway-operations" -> "operation"
    "dlp-profiles" -> "profile"
    "dlp-custom-entries" -> "detection"
    "dlp-data-classes" -> "data class"
    else -> "resource"
}

private fun cloudflareManagedCreateHint(route: String): String = when (route) {
    "access-bookmarks" -> "Example: {\"name\":\"Admin portal\",\"domain\":\"admin.example.com\",\"type\":\"bookmark\"}"
    "access-custom-pages" -> "Include name, type, and custom_html."
    "access-certificates" -> "Include name, certificate PEM, and associated_hostnames."
    "access-federation-grants" -> "Include the identity provider UUID as idp_id."
    "access-tags" -> "Include a name, for example {\"name\":\"Engineering\"}."
    "access-populations" -> "Include a population name, for example {\"name\":\"Contractors\"}."
    "gateway-locations" -> "Include a name and any supported endpoints or networks."
    "gateway-profiles" -> "Include name, description, and supported profile settings."
    "gateway-pacfiles" -> "Include name and the PAC script in contents."
    "gateway-proxy-endpoints" -> "Include kind and the IP or identity endpoint settings."
    "gateway-certificates" -> "Include the certificate generation options supported by Cloudflare."
    "dlp-profiles" -> "Example: {\"name\":\"Employee IDs\",\"entries\":[{\"name\":\"Employee ID\",\"enabled\":true,\"pattern\":{\"regex\":\"EMP-[0-9]{6}\"}}]}. Add data class IDs as needed."
    "dlp-data-classes" -> "Include name, expression, sensitivity_levels, and data_tags as required by Cloudflare."
    else -> "Enter the JSON object Cloudflare expects for this resource."
}

private fun cloudflareManagedEditHint(route: String): String = when (route) {
    "dlp-profiles" -> "Omitted detections stay attached. Edit custom detections in the Custom detections section."
    else -> "Replace editable fields only. Cloudflare returns validation errors if a value is unsupported."
}

private fun cloudflareManagedWarning(route: String): String = when (route) {
    "access-bookmarks" -> "Bookmarks are deprecated by Cloudflare."
    "access-custom-pages" -> "A custom page can change what users see when Access blocks or challenges a request. Validate the HTML before saving."
    "access-certificates" -> "This certificate may be used for client authentication. Check all associated hostnames before changing it."
    "access-federation-grants" -> "Removing a federation grant can break access for users in the linked account."
    "access-tags" -> "Removing a tag may affect applications that reference it."
    "access-populations" -> "Deleting a population affects its users and any policies that depend on it."
    "access-gateway-ca" -> "Removing an SSH authority can invalidate trust for connected clients."
    "gateway-locations" -> "Changing a location can alter where Gateway applies DNS and network controls."
    "gateway-profiles" -> "Changing a profile can affect devices assigned to it."
    "gateway-pacfiles" -> "A PAC file controls proxy routing for its users. Validate the script before publishing it."
    "gateway-proxy-endpoints" -> "Deleting a proxy endpoint can interrupt traffic using that endpoint."
    "gateway-certificates" -> "A certificate may be used by Gateway traffic. Confirm its deployment before deletion."
    "dlp-profiles" -> "Profiles can change which DLP policies match."
    "dlp-custom-entries" -> "Changing or removing a detection can alter which sensitive content DLP policies match."
    "dlp-data-classes" -> "Data classes can be referenced by DLP profiles and policies."
    else -> "This action changes Cloudflare Zero Trust configuration."
}

private val cloudflareZeroTrustRouteBases = setOf(
    "zero-trust", "access-apps", "access-application", "access-policies", "access-groups",
    "identity-providers", "identity-provider", "access-users", "access-user", "access-user-session", "access-logs", "access-jit-requests", "access-jit-request",
    "scim-users", "scim-groups", "scim-logs", "service-tokens", "device-posture", "posture-integrations",
    "organization", "access-management", "access-policy-tests", "access-policy-test", "access-policy-test-users", "access-bookmarks", "access-bookmark",
    "organization-doh", "organization-trust-settings", "gateway-ssh-settings",
    "access-custom-pages", "access-custom-page", "access-certificates", "access-certificate", "access-certificate-settings",
    "access-federation-grants", "access-federation-grant", "access-short-lived-cas", "access-tags", "access-tag", "access-populations", "access-population",
    "access-population-users", "access-population-user", "access-gateway-ca", "access-gateway-ca-certificate", "access-keys",
    "access-saml-certificates", "access-saml-certificate", "gateway-management", "gateway-locations", "gateway-location",
    "gateway-profiles", "gateway-profile", "gateway-logging", "gateway-pacfiles", "gateway-pacfile", "gateway-proxy-endpoints",
    "gateway-proxy-endpoint", "gateway-certificates", "gateway-certificate", "gateway-configuration", "gateway-operations", "gateway-operation",
    "organization", "gateway-policies", "gateway-lists", "gateway-list", "tunnels", "tunnel",
    "warp-devices", "warp-device", "warp-registrations", "warp-registration", "warp-device-profiles", "warp-device-profile",
    "warp-split-tunnel", "warp-fallback-domains",
    "mcp-servers", "mcp-server", "mcp-portals", "mcp-portal", "mcp-portal-server",
    "dlp-management", "dlp-profiles", "dlp-profile", "dlp-custom-entries", "dlp-entry",
    "dlp-data-classes", "dlp-data-class", "dlp-limits", "dlp-settings",
)

private fun cloudflareDlpEntryInputs(content: FeatureContent? = null): List<ActionInput> = listOf(
    ActionInput("name", "Detection name", initialValue = content?.title.orEmpty()),
    ActionInput("description", "Description", required = false, initialValue = content?.fields?.get("Description").orEmpty()),
    ActionInput(
        "regex", "Regular expression", initialValue = content?.fields?.get("Regex").orEmpty(),
        hint = "Cloudflare checks the expression before it is saved.",
    ),
    ActionInput("enabled", "Enabled", required = false, initialValue = content?.fields?.get("Enabled") ?: "true", kind = InputKind.OPTIONAL_BOOLEAN),
)

private fun accessSeatAction(userId: String?, fields: Map<String, String?>): ActionSpec? {
    val seatUid = fields["Seat UID"]?.takeIf(String::isNotBlank) ?: return null
    val accessSeat = fields["Access seat enabled"]?.takeIf { it == "true" || it == "false" } ?: return null
    val gatewaySeat = fields["Gateway seat enabled"]?.takeIf { it == "true" || it == "false" } ?: return null
    return ActionSpec(
        id = "access.user.seats.update",
        label = "Manage seats",
        inputs = listOf(
            ActionInput("accessSeat", "Access seat", initialValue = accessSeat, kind = InputKind.BOOLEAN),
            ActionInput("gatewaySeat", "Gateway seat", initialValue = gatewaySeat, kind = InputKind.BOOLEAN),
        ),
        confirmation = true,
        fixedParameters = mapOfNotNull("userId" to userId, "seatUid" to seatUid),
        warning = "Turning off both seats removes this user from the Zero Trust seat entirely.",
    )
}

private fun cloudflareAccountId(featureId: String): String? {
    val parts = featureId.substringBefore('?').split(':')
    return parts.getOrNull(1)?.takeIf { parts.firstOrNull() in cloudflareZeroTrustRouteBases && it.isNotBlank() }
}

private fun cloudflareRoutePart(featureId: String, index: Int): String? =
    featureId.substringBefore('?').split(':').getOrNull(index)?.takeIf(String::isNotBlank)

private fun mapOfNotNull(vararg values: Pair<String, String?>): Map<String, String> =
    values.mapNotNull { (key, value) -> value?.takeIf { it.isNotBlank() }?.let { key to it } }.toMap()

private fun resourceObjectRoute(item: FeatureItem): String? {
    val resourceKey = item.fields["Resource key"]
    val namespace = item.fields["Namespace"].orEmpty()
    val name = item.fields["Name"]
    if (resourceKey.isNullOrBlank() || name.isNullOrBlank()) return null
    return "object:$resourceKey:$namespace:$name"
}

internal fun zoneId(featureId: String): String? = featureId.substringAfter(':', "").substringBefore('?').takeIf { it.isNotBlank() }

private data class ProxmoxCreateOptions(
    val nextId: String = "",
    val nodes: List<String> = emptyList(),
    val vmStorage: List<String> = emptyList(),
    val lxcStorage: List<String> = emptyList(),
    val isos: List<String> = emptyList(),
    val templates: List<String> = emptyList(),
    val bridges: List<String> = emptyList(),
    val cpuTypes: List<String> = emptyList(),
)

private data class ProxmoxBackupOptions(
    val targets: List<String> = emptyList(),
    val targetLabels: Map<String, String> = emptyMap(),
)

private fun proxmoxBackupOptions(content: FeatureContent?): ProxmoxBackupOptions = runCatching {
    val root = Json.parseToJsonElement(content?.fields?.get("Backup options JSON") ?: "{}").jsonObject
    val guests = root["guests"]?.jsonArray.orEmpty().mapNotNull { element ->
        runCatching {
            val row = element.jsonObject
            val id = row["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@runCatching null
            id to (row["label"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: id)
        }.getOrNull()
    }.distinctBy { it.first }
    val storages = root["storages"]?.jsonArray.orEmpty().mapNotNull { element ->
        runCatching {
            val row = element.jsonObject
            val id = row["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@runCatching null
            id to (row["label"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: id)
        }.getOrNull()
    }.distinctBy { it.first }
    val targetChoices = guests.flatMap { (guestId, guestLabel) ->
        val guestParts = guestId.split(':', limit = 3)
        if (guestParts.size != 3 || guestParts.any(String::isBlank)) return@flatMap emptyList()
        storages.mapNotNull { (storageId, storageLabel) ->
            val storageParts = storageId.split(':', limit = 2)
            if (storageParts.size != 2 || storageParts[0] != guestParts[1] || storageParts[1].isBlank()) return@mapNotNull null
            JsonArray(guestParts.map(::JsonPrimitive) + JsonPrimitive(storageParts[1])).toString() to "$guestLabel · $storageLabel"
        }
    }.distinctBy { it.first }
    ProxmoxBackupOptions(
        targets = targetChoices.map { it.first },
        targetLabels = targetChoices.toMap(),
    )
}.getOrDefault(ProxmoxBackupOptions())

private fun proxmoxCreateOptions(content: FeatureContent?): ProxmoxCreateOptions = runCatching {
    val root = Json.parseToJsonElement(content?.fields?.get("Create options JSON") ?: "{}").jsonObject
    val rows = root["nodes"]?.jsonArray.orEmpty().map { it.jsonObject }
    fun strings(key: String) = rows.flatMap { row -> row[key]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull } }.distinct().sorted()
    fun storages(key: String) = rows.flatMap { row ->
        row[key]?.jsonArray.orEmpty().mapNotNull { value ->
            runCatching { value.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.getOrNull()
        }
    }.distinct().sorted()
    ProxmoxCreateOptions(
        nextId = root["nextId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        nodes = rows.mapNotNull { it["name"]?.jsonPrimitive?.contentOrNull }.distinct().sorted(),
        vmStorage = storages("vmStorage"),
        lxcStorage = storages("lxcStorage"),
        isos = strings("isos"),
        templates = strings("templates"),
        bridges = strings("bridges"),
        cpuTypes = strings("cpuTypes"),
    )
}.getOrDefault(ProxmoxCreateOptions())

private fun backupContext(featureId: String): Map<String, String>? {
    val parts = featureId.removePrefix("backup:").split(':', limit = 3)
    if (parts.size != 3 || parts.any { it.isBlank() }) return null
    return mapOf("node" to parts[0], "storage" to parts[1], "volid" to parts[2])
}

private fun guestIdContext(id: String): Map<String, String> {
    val parts = id.split(':')
    if (parts.size != 3 || parts[0] !in setOf("qemu", "lxc")) return emptyMap()
    return mapOf("kind" to parts[0], "node" to parts[1], "vmid" to parts[2])
}

private fun guestContext(featureId: String): Map<String, String>? {
    val parts = featureId.substringAfter(':', "").split(':')
    if (parts.size != 3) return null
    val (node, kind, vmid) = parts
    return mapOf("node" to node, "kind" to kind, "vmid" to vmid)
}

private fun fileCreateAction(featureId: String, extraParameters: Map<String, String> = emptyMap()): List<ActionSpec> {
    val (user, currentPath) = fileRouteParts(featureId)
    val path = currentPath.takeIf { it.isNotBlank() }
    return listOf(ActionSpec("file.create", "Create file or folder", listOf(
        ActionInput("name", "Name"), ActionInput("type", "Type (file or folder)", initialValue = "file", options = listOf("file", "folder")), ActionInput("content", "Content", required = false, kind = InputKind.MULTILINE),
    ), fixedParameters = buildMap {
        user?.let { put("user_id", it) }
        path?.let { put("path", it) }
        putAll(extraParameters)
    }))
}

private fun hostingFileScope(product: ProductId, featureId: String, content: FeatureContent?): String? {
    val routeScope = fileRouteParts(featureId).first.takeIf { it.isNotBlank() }
    if (routeScope != null) return routeScope
    if (product != ProductId.PANELICA) return null
    return content?.title?.takeIf { it.startsWith("Files · ") }
        ?.substringAfter("Files · ")?.takeIf { it.isNotBlank() }
}

private fun textFileUploadAction(
    product: ProductId,
    featureId: String,
    item: FeatureItem?,
    extraParameters: Map<String, String> = emptyMap(),
): ActionSpec {
    val directory = fileContext(product, featureId, item)["path"].orEmpty().trimEnd('/')
    val initialPath = if (directory.isBlank()) "upload.txt" else "$directory/upload.txt"
    val scopeDescription = when (product) {
        ProductId.PANELICA -> "Panelica account root"
        ProductId.PLESK -> "selected domain web space"
        else -> "cPanel account home directory"
    }
    return ActionSpec(
        "file.upload", "Upload text file",
        listOf(
            ActionInput(
                "path", "Destination file path", initialValue = initialPath,
                hint = "Text only · destination stays within the $scopeDescription. Binary file picker is not available.",
            ),
            ActionInput("content", "File content (text)", kind = InputKind.MULTILINE),
        ),
        confirmation = true,
        warning = "If the destination already exists, its text content will be overwritten.",
        fixedParameters = extraParameters,
    )
}

private fun cpanelArchiveAction(featureId: String): ActionSpec {
    val currentPath = fileRouteParts(featureId).second.trimEnd('/')
    val destination = if (currentPath.isBlank()) "archive.zip" else "$currentPath/archive.zip"
    return ActionSpec(
        id = "file.archive",
        label = "Create archive",
        inputs = listOf(
            ActionInput(
                "source_paths",
                "Paths to include (one per line)",
                kind = InputKind.MULTILINE,
                hint = "Enter file or directory paths relative to this cPanel account home. Example: public_html/index.html",
            ),
            ActionInput(
                "archive_path",
                "Archive destination path",
                initialValue = destination,
                hint = "The archive is saved inside this cPanel account home directory.",
            ),
            ActionInput(
                "format",
                "Archive format",
                initialValue = "zip",
                options = listOf("zip", "tar.gz"),
            ),
        ),
        confirmation = true,
        warning = "The server creates an archive in the selected format from these account paths.",
    )
}

private fun filePermissionsAction(product: ProductId, item: FeatureItem, isDirectory: Boolean): ActionSpec = ActionSpec(
    "file.permissions", "Change permissions",
    inputs = buildList {
        add(ActionInput(
            "permissions", "Unix mode", initialValue = item.fields["Permissions"] ?: if (isDirectory) "0755" else "0644",
            hint = "Enter an octal mode such as 0644 or 0755.",
        ))
        if (product == ProductId.PANELICA) {
            add(ActionInput("recursive", "Apply recursively", required = false, initialValue = "false", kind = InputKind.BOOLEAN))
        }
    },
    confirmation = true,
    warning = "Changing permissions can affect website or account access.",
)

private fun isArchiveFile(item: FeatureItem): Boolean {
    if (item.status.equals("archive", ignoreCase = true) || item.fields["Type"]?.contains("archive", ignoreCase = true) == true) return true
    val name = item.title.lowercase()
    return listOf(".zip", ".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz", ".tar.zst", ".tar.zstd", ".gz", ".bz2", ".xz", ".zst").any(name::endsWith)
}

private fun fileContext(
    product: ProductId,
    featureId: String,
    item: FeatureItem?,
    content: FeatureContent? = null,
): Map<String, String> {
    val (routeScope, routePath) = fileRouteParts(featureId)
    val scope = routeScope.ifBlank {
        if (product == ProductId.PANELICA) {
            hostingFileScope(product, featureId, content)
                ?: item?.fields?.get("User")?.takeIf { it.isNotBlank() }
                ?: item?.fields?.get("Owner")?.takeIf { it.isNotBlank() }
                ?: ""
        } else ""
    }
    val current = routePath.takeIf { it.isNotBlank() } ?: when (product) {
        ProductId.PANELICA -> "/"
        ProductId.PLESK -> "httpdocs"
        ProductId.CPANEL -> ""
        else -> ""
    }
    val itemPath = item?.id?.takeIf { it.isNotBlank() }
    val path = when {
        itemPath == null -> current
        itemPath.startsWith('/') -> itemPath
        current.isBlank() -> itemPath
        else -> current.trimEnd('/') + "/" + itemPath.trimStart('/')
    }
    return buildMap {
        if (scope.isNotBlank()) {
            put("user_id", scope)
            put("account", scope)
            put("scope", scope)
            if (product == ProductId.PLESK) put("domain_id", scope)
        }
        put("path", path)
    }
}

private fun fileFeaturePath(product: ProductId, featureId: String, item: FeatureItem, content: FeatureContent? = null): String? {
    val (configuredScope, current) = fileRouteParts(featureId)
    if (product == ProductId.PANELICA) {
        val scope = configuredScope.ifBlank {
            hostingFileScope(product, featureId, content)
                ?: item.fields["User"]?.takeIf { it.isNotBlank() }
                ?: item.fields["Owner"]?.takeIf { it.isNotBlank() }
                ?: return null
        }
        val path = if (item.id.startsWith('/')) item.id else listOf(current.takeIf { it.isNotBlank() }, item.id).filterNotNull().joinToString("/")
        return "files:$scope:$path"
    }
    if (product == ProductId.PLESK) {
        val domain = configuredScope.ifBlank { item.id.removePrefix("/").substringBefore('/') }
        if (configuredScope.isBlank() && item.status.equals("domain root", ignoreCase = true)) return "files:$domain"
        val directory = current.ifBlank { "httpdocs" }
        val path = if (item.id.startsWith('/')) item.id.removePrefix("/") else listOf(directory, item.id).filterNotNull().joinToString("/")
        return "files:$domain:$path"
    }
    if (product == ProductId.CPANEL) {
        val user = configuredScope.ifBlank { item.id.removePrefix("/").substringBefore('/') }.ifBlank { return null }
        val path = if (configuredScope.isBlank()) "" else listOf(current.takeIf { it.isNotBlank() }, item.id).filterNotNull().joinToString("/")
        return "files:$user:$path"
    }
    return null
}

private fun fileRouteParts(featureId: String): Pair<String, String> {
    val route = featureId.removePrefix("files:").takeUnless { it == featureId }.orEmpty()
    val separator = route.indexOf(':')
    return if (separator < 0) route to "" else route.substring(0, separator) to route.substring(separator + 1)
}

internal fun featureForNavigationAction(
    profile: ConnectionProfile,
    featureId: String,
    actionId: String,
    item: FeatureItem?,
    content: FeatureContent? = null,
): String? = when (actionId) {
    "nav.snapshots" -> (item?.let { guestIdContext(it.id) } ?: guestContext(featureId))?.let { context -> "snapshots:${context["node"]}:${context["kind"]}:${context["vmid"]}" }
    "nav.firewall" -> (item?.let { guestIdContext(it.id) } ?: guestContext(featureId))?.let { context -> "firewall:${context["node"]}:${context["kind"]}:${context["vmid"]}" }
    "nav.terminal" -> when {
        item?.id?.startsWith("node:") == true || item?.id?.startsWith("lxc:") == true -> "terminal:${item.id}"
        item?.id?.startsWith("qemu:") == true && item.status in setOf("running", "paused") -> "console:${item.id}"
        item != null -> "console:${item.id}"
        featureId.startsWith("node:") -> "terminal:node:${featureId.removePrefix("node:")}"
        guestContext(featureId) != null -> guestContext(featureId)!!.let { context ->
            if (context["kind"] == "lxc") "terminal:lxc:${context["node"]}:${context["vmid"]}"
            else "console:qemu:${context["node"]}:${context["vmid"]}"
        }
        else -> null
    }
    "nav.console" -> item?.let { "console:${it.id}" }
    "nav.backup-archives" -> "backups:archives"
    "nav.backup-jobs" -> "backups:jobs"
    "nav.backup-coverage" -> "backups:coverage"
    "nav.dns" -> zoneId(featureId)?.let { "dns:$it" } ?: item?.let { "dns:${it.id}" }
    "nav.security" -> zoneId(featureId)?.let { "security:$it" } ?: item?.let { "security:${it.id}" }
    "nav.analytics" -> zoneId(featureId)?.let { "analytics:$it?period=24h" } ?: item?.let { "analytics:${it.id}?period=24h" }
    "nav.analytics.1h" -> zoneId(featureId)?.let { "analytics:$it?period=1h" } ?: item?.let { "analytics:${it.id}?period=1h" }
    "nav.analytics.24h" -> zoneId(featureId)?.let { "analytics:$it?period=24h" } ?: item?.let { "analytics:${it.id}?period=24h" }
    "nav.analytics.7d" -> zoneId(featureId)?.let { "analytics:$it?period=7d" } ?: item?.let { "analytics:${it.id}?period=7d" }
    "nav.analytics.30d" -> zoneId(featureId)?.let { "analytics:$it?period=30d" } ?: item?.let { "analytics:${it.id}?period=30d" }
    "nav.scim-users" -> cloudflareRoutePart(featureId, 1)?.let { account -> cloudflareRoutePart(featureId, 2)?.let { provider -> "scim-users:$account:$provider" } }
    "nav.scim-groups" -> cloudflareRoutePart(featureId, 1)?.let { account -> cloudflareRoutePart(featureId, 2)?.let { provider -> "scim-groups:$account:$provider" } }
    "nav.scim-logs" -> cloudflareRoutePart(featureId, 1)?.let { account -> cloudflareRoutePart(featureId, 2)?.let { provider -> "scim-logs:$account:$provider" } }
    "nav.access-population-users" -> cloudflareRoutePart(featureId, 1)?.let { account ->
        (item?.id ?: cloudflareRoutePart(featureId, 2))?.let { population -> "access-population-users:$account:$population" }
    }
    "nav.access-policy-test-users" -> cloudflareRoutePart(featureId, 1)?.let { account ->
        cloudflareRoutePart(featureId, 2)?.let { testId -> "access-policy-test-users:$account:$testId" }
    }
    "nav.file" -> item?.let { openFeatureForItem(profile, featureId, it, content) }
    "nav.logs" -> item?.let { parts ->
        parts.id.split('/').takeIf { it.size == 3 && it[0] == "pods" }?.let { "pod:${it[1]}:${it[2]}" }
    }
    "nav.rollout" -> item?.let { parts ->
        parts.id.split('/').takeIf { it.size == 3 && it[0] == "deployments" }?.let { "rollout:${it[1]}:${it[2]}" }
    }
    else -> null
}
