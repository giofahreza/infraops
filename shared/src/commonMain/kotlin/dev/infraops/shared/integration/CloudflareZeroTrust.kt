package dev.infraops.shared.integration

import dev.infraops.shared.network.ApiCallException
import dev.infraops.shared.network.NetworkException
import dev.infraops.shared.platform.currentEpochMillis
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Account-scoped Cloudflare Zero Trust API flows. The adapter supplies the authenticated request boundary. */
internal class CloudflareZeroTrust(
    private val request: suspend (method: String, path: String, body: JsonElement?) -> JsonObject,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private data class ManagedResource(
        val route: String,
        val detailRoute: String,
        val title: String,
        val endpoint: String,
        val createEndpoint: String = endpoint,
        val detailEndpoint: String = endpoint,
        val updateEndpoint: String = endpoint,
        val deleteEndpoint: String = endpoint,
        val idKeys: List<String> = listOf("id"),
        val nameKeys: List<String> = listOf("name", "id"),
        val displayKeys: List<String> = listOf("type", "status", "enabled", "description", "updated_at"),
        val paginated: Boolean = true,
        val listType: String? = null,
        val excludedEditPayloadKeys: Set<String> = emptySet(),
        val create: Boolean = true,
        val update: Boolean = true,
        val delete: Boolean = true,
        val updateMethod: String = "PUT",
    )

    private val managedResources = listOf(
        ManagedResource("access-bookmarks", "access-bookmark", "Access bookmarks", "access/bookmarks", nameKeys = listOf("name", "domain", "id"), displayKeys = listOf("domain", "type", "app_launcher_visible", "updated_at")),
        ManagedResource("access-custom-pages", "access-custom-page", "Custom pages", "access/custom_pages", idKeys = listOf("uid", "id"), displayKeys = listOf("type", "app_count", "updated_at")),
        ManagedResource("access-certificates", "access-certificate", "mTLS certificates", "access/certificates", idKeys = listOf("id", "certificate_id"), displayKeys = listOf("associated_hostnames", "expires_on", "created_at")),
        ManagedResource("access-federation-grants", "access-federation-grant", "Federation grants", "access/idp_federation_grants", nameKeys = listOf("idp_name", "name", "idp_id", "id"), displayKeys = listOf("idp_id", "created_at"), update = false),
        ManagedResource("access-tags", "access-tag", "Access tags", "access/tags", idKeys = listOf("name", "tag_name"), nameKeys = listOf("name", "tag_name"), displayKeys = listOf("app_count", "updated_at")),
        ManagedResource("access-populations", "access-population", "User populations", "access/user_populations", idKeys = listOf("id", "user_population_id"), displayKeys = listOf("user_count", "created_at", "updated_at")),
        ManagedResource("access-gateway-ca", "access-gateway-ca-certificate", "SSH certificate authorities", "access/gateway_ca", idKeys = listOf("id", "certificate_id"), nameKeys = listOf("name", "id"), displayKeys = listOf("public_key", "created_at"), update = false),
        ManagedResource("gateway-locations", "gateway-location", "Gateway locations", "gateway/locations", idKeys = listOf("id", "location_id"), displayKeys = listOf("networks", "client_default", "updated_at")),
        ManagedResource("gateway-profiles", "gateway-profile", "Gateway profiles", "gateway/profiles", idKeys = listOf("id", "profile_id"), displayKeys = listOf("description", "enabled", "updated_at")),
        ManagedResource("gateway-pacfiles", "gateway-pacfile", "PAC files", "gateway/pacfiles", idKeys = listOf("id", "pacfile_id"), displayKeys = listOf("slug", "description", "updated_at")),
        ManagedResource("gateway-proxy-endpoints", "gateway-proxy-endpoint", "Proxy endpoints", "gateway/proxy_endpoints", idKeys = listOf("id", "proxy_endpoint_id"), displayKeys = listOf("kind", "ips", "updated_at"), updateMethod = "PATCH"),
        ManagedResource("gateway-certificates", "gateway-certificate", "Gateway certificates", "gateway/certificates", idKeys = listOf("id", "certificate_id"), displayKeys = listOf("status", "expires_on", "activated_at"), update = false),
        ManagedResource("gateway-operations", "gateway-operation", "Gateway operations", "gateway/operations", idKeys = listOf("id", "operation_id"), displayKeys = listOf("status", "type", "created_at", "updated_at"), create = false, update = false, delete = false),
        ManagedResource(
            "dlp-profiles", "dlp-profile", "DLP profiles", "dlp/profiles",
            createEndpoint = "dlp/profiles/custom", detailEndpoint = "dlp/profiles", updateEndpoint = "dlp/profiles/custom", deleteEndpoint = "dlp/profiles/custom",
            idKeys = listOf("id", "profile_id"), displayKeys = listOf("type", "description", "allowed_match_count", "confidence_threshold", "updated_at"),
            paginated = false, excludedEditPayloadKeys = setOf("type", "entries", "shared_entries"),
        ),
        ManagedResource(
            "dlp-custom-entries", "dlp-entry", "Custom DLP detections", "dlp/entries",
            detailEndpoint = "dlp/entries", updateEndpoint = "dlp/entries/custom", deleteEndpoint = "dlp/entries",
            idKeys = listOf("id", "entry_id"), displayKeys = listOf("type", "description", "enabled", "updated_at"),
            paginated = false, listType = "custom", excludedEditPayloadKeys = setOf("type"),
        ),
        ManagedResource(
            "dlp-data-classes", "dlp-data-class", "DLP data classes", "dlp/data_classes",
            idKeys = listOf("id", "data_class_id"), displayKeys = listOf("description", "updated_at"), paginated = false,
        ),
    )

    suspend fun load(featureId: String): FeatureContent {
        val parts = featureId.split(':')
        val base = parts.firstOrNull().orEmpty()
        val accountId = parts.getOrNull(1).orEmpty()
        return when (base) {
            "zero-trust" -> if (accountId.isBlank()) loadAccountPicker() else loadAccountHub(accountId)
            "access-management" -> loadManagementHub(accountId, gateway = false)
            "gateway-management" -> loadManagementHub(accountId, gateway = true)
            "dlp-management" -> loadDlpManagementHub(accountId)
            "device-management" -> loadDeviceManagementHub(accountId)
            "access-policy-test" -> loadPolicyTest(accountId, parts.getOrNull(2).orEmpty())
            "access-policy-test-users" -> loadPolicyTestUsers(accountId, parts.getOrNull(2).orEmpty())
            "access-apps" -> loadApplications(accountId)
            "access-application" -> loadApplication(accountId, parts.getOrNull(2).orEmpty())
            "access-short-lived-cas" -> loadShortLivedCas(accountId)
            "access-policies" -> loadReusablePolicies(accountId)
            "access-groups" -> loadGroups(accountId)
            "identity-providers" -> loadIdentityProviders(accountId)
            "identity-provider" -> loadIdentityProvider(accountId, parts.getOrNull(2).orEmpty())
            "access-users" -> loadAccessUsers(accountId)
            "access-user" -> loadAccessUser(accountId, parts.getOrNull(2).orEmpty())
            "access-user-session" -> loadAccessUserSession(accountId, parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
            "access-logs" -> loadAccessLogs(accountId)
            "access-jit-requests" -> loadJitRequests(accountId)
            "access-jit-request" -> loadJitRequest(accountId, parts.getOrNull(2).orEmpty())
            "scim-users" -> loadScimResources(accountId, parts.getOrNull(2).orEmpty(), "users")
            "scim-groups" -> loadScimResources(accountId, parts.getOrNull(2).orEmpty(), "groups")
            "scim-logs" -> loadScimLogs(accountId, parts.getOrNull(2).orEmpty())
            "service-tokens" -> loadServiceTokens(accountId)
            "device-posture" -> loadPostureRules(accountId)
            "posture-integrations" -> loadPostureIntegrations(accountId)
            "warp-devices" -> loadWarpDevices(accountId)
            "warp-device" -> loadWarpDevice(accountId, parts.getOrNull(2).orEmpty())
            "warp-registrations" -> loadWarpRegistrations(accountId)
            "warp-registration" -> loadWarpRegistration(accountId, parts.getOrNull(2).orEmpty())
            "warp-device-profiles" -> loadWarpDeviceProfiles(accountId)
            "warp-device-profile" -> loadWarpDeviceProfile(accountId, parts.getOrNull(2).orEmpty())
            "warp-split-tunnel" -> loadWarpSplitTunnel(accountId, parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
            "warp-fallback-domains" -> loadWarpFallbackDomains(accountId, parts.getOrNull(2).orEmpty())
            "organization" -> loadOrganization(accountId)
            "organization-doh" -> loadOrganizationDoh(accountId)
            "organization-trust-settings" -> loadOrganizationTrustSettings(accountId)
            "gateway-ssh-settings" -> loadGatewaySshSettings(accountId)
            "gateway-policies" -> loadGatewayRules(accountId)
            "gateway-lists" -> loadGatewayLists(accountId)
            "gateway-list" -> loadGatewayList(accountId, parts.getOrNull(2).orEmpty())
            "tunnels" -> loadTunnels(accountId)
            "tunnel" -> loadTunnel(accountId, parts.getOrNull(2).orEmpty())
            "access-population-users" -> loadPopulationUsers(accountId, parts.getOrNull(2).orEmpty())
            "access-population-user" -> loadPopulationUser(accountId, parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
            "access-policy-tests" -> loadPolicyTestSetup(accountId)
            "access-keys" -> loadAccessKeys(accountId)
            "access-certificate-settings" -> loadAccessCertificateSettings(accountId)
            "access-saml-certificates" -> loadSamlCertificates(accountId)
            "access-saml-certificate" -> loadSamlCertificate(accountId, parts.getOrNull(2).orEmpty())
            "mcp-servers" -> loadMcpServers(accountId)
            "mcp-server" -> loadMcpServer(accountId, parts.getOrNull(2).orEmpty())
            "mcp-portals" -> loadMcpPortals(accountId)
            "mcp-portal" -> loadMcpPortal(accountId, parts.getOrNull(2).orEmpty())
            "mcp-portal-server" -> loadMcpPortalServer(accountId, parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
            "gateway-configuration" -> loadGatewayConfiguration(accountId)
            "gateway-logging" -> loadGatewayLogging(accountId)
            "dlp-limits" -> loadDlpLimits(accountId)
            "dlp-settings" -> loadDlpSettings(accountId)
            in managedResources.map { it.route } -> loadManagedCollection(accountId, managedResources.first { it.route == base })
            in managedResources.map { it.detailRoute } -> loadManagedDetail(accountId, managedResources.first { it.detailRoute == base }, parts.getOrNull(2).orEmpty())
            else -> throw IllegalArgumentException("Unsupported Cloudflare Zero Trust screen")
        }
    }

    suspend fun performAction(action: PanelAction): ActionReceipt {
        val accountId = requireId(action.parameters.string("accountId"), "Select a Cloudflare account")
        val account = "accounts/$accountId"
        return when (action.id) {
            "access.app.create" -> createApplication(account, action)
            "access.app.update" -> updateApplication(account, action)
            "access.app.delete" -> deleteApplication(account, action)
            "access.app.revoke" -> revokeApplicationTokens(account, action)
            "access.app.settings.patch" -> updateApplicationSettings(account, action, replace = false)
            "access.app.settings.replace" -> updateApplicationSettings(account, action, replace = true)
            "access.app.policy.attach-reusable" -> attachReusablePolicy(account, action)
            "access.app.policy.detach-reusable" -> detachReusablePolicy(account, action)
            "access.app.policy-check" -> testApplicationPolicy(account, action)
            "access.app.ca.create" -> createApplicationCa(account, action)
            "access.app.ca.delete" -> deleteApplicationCa(account, action)
            "access.policy.create" -> createApplicationPolicy(account, action)
            "access.policy.update" -> updateApplicationPolicy(account, action)
            "access.policy.delete" -> deleteApplicationPolicy(account, action)
            "access.policy.make-reusable" -> makePolicyReusable(account, action)
            "access.reusable-policy.create" -> createReusablePolicy(account, action)
            "access.reusable-policy.update" -> updateReusablePolicy(account, action)
            "access.reusable-policy.delete" -> deleteReusablePolicy(account, action)
            "access.group.create" -> createGroup(account, action)
            "access.group.update" -> updateGroup(account, action)
            "access.group.delete" -> deleteGroup(account, action)
            "access.identity-provider.create" -> createIdentityProvider(account, action)
            "access.identity-provider.update" -> updateIdentityProvider(account, action)
            "access.identity-provider.delete" -> deleteIdentityProvider(account, action)
            "access.user.create" -> createAccessUser(account, action)
            "access.user.update" -> updateAccessUser(account, action)
            "access.user.seats.update" -> updateAccessUserSeats(account, action)
            "access.user.delete" -> deleteAccessUser(account, action)
            "access.user.passkey.delete" -> deleteAccessUserPasskey(account, action)
            "access.scim-user.delete" -> deleteScimResource(account, action, "users")
            "access.scim-group.delete" -> deleteScimResource(account, action, "groups")
            "access.service-token.create" -> createServiceToken(account, action)
            "access.service-token.update" -> updateServiceToken(account, action)
            "access.service-token.delete" -> deleteServiceToken(account, action)
            "access.service-token.refresh" -> rotateServiceToken(account, action, refresh = true)
            "access.service-token.rotate" -> rotateServiceToken(account, action, refresh = false)
            "access.posture.create" -> createPostureRule(account, action)
            "access.posture.update" -> updatePostureRule(account, action)
            "access.posture.delete" -> deletePostureRule(account, action)
            "access.posture-integration.create" -> createPostureIntegration(account, action)
            "access.posture-integration.update" -> updatePostureIntegration(account, action)
            "access.posture-integration.delete" -> deletePostureIntegration(account, action)
            "warp-device.tags.update" -> updateWarpDeviceTags(account, action)
            "warp-device.delete" -> deleteWarpDevice(account, action)
            "warp-registration.delete" -> deleteWarpRegistration(account, action)
            "warp-device-profile.create" -> createWarpDeviceProfile(account, action)
            "warp-device-profile.update" -> updateWarpDeviceProfile(account, action)
            "warp-device-profile.delete" -> deleteWarpDeviceProfile(account, action)
            "warp-split-tunnel.replace" -> replaceWarpSplitTunnel(account, action)
            "warp-split-tunnel.exclude.reset" -> resetWarpSplitTunnelExclude(account, action)
            "warp-fallback-domains.replace" -> replaceWarpFallbackDomains(account, action)
            "warp-fallback-domains.reset" -> resetWarpFallbackDomains(account, action)
            "access.organization.create" -> createOrganization(account, action)
            "access.organization.update" -> updateOrganization(account, action)
            "access.organization.mfa.update" -> updateOrganizationMfa(account, action)
            "access.organization.mfa.reset" -> resetOrganizationMfa(account)
            "access.organization.piv.update" -> updateOrganizationPivRequirements(account, action)
            "access.organization.piv.reset" -> resetOrganizationPivRequirements(account)
            "access.organization.doh.update" -> updateOrganizationDoh(account, action)
            "access.organization.trust-settings.patch" -> updateOrganizationTrustSettings(account, action, replace = false)
            "access.organization.trust-settings.replace" -> updateOrganizationTrustSettings(account, action, replace = true)
            "access.organization.trust-settings.delete" -> deleteOrganizationTrustSettings(account)
            "access.user.revoke" -> revokeUser(account, action)
            "gateway.rule.create" -> createGatewayRule(account, action)
            "gateway.rule.update" -> updateGatewayRule(account, action)
            "gateway.rule.enable", "gateway.rule.disable" -> setGatewayRuleEnabled(account, action)
            "gateway.rule.reset-expiration" -> resetGatewayRuleExpiration(account, action)
            "gateway.rule.delete" -> deleteGatewayRule(account, action)
            "gateway.list.create" -> createGatewayList(account, action)
            "gateway.list.update" -> updateGatewayList(account, action)
            "gateway.list.items.add" -> appendGatewayListItems(account, action)
            "gateway.list.items.remove" -> removeGatewayListItems(account, action)
            "gateway.list.delete" -> deleteGatewayList(account, action)
            "tunnel.create" -> createTunnel(account, action)
            "tunnel.update" -> updateTunnel(account, action)
            "tunnel.delete" -> deleteTunnel(account, action)
            "tunnel.config.update" -> updateTunnelConfiguration(account, action)
            "tunnel.token.get" -> getTunnelToken(account, action)
            "access.resource.create", "gateway.resource.create" -> createManagedResource(account, action)
            "access.resource.update", "gateway.resource.update" -> updateManagedResource(account, action)
            "access.resource.delete", "gateway.resource.delete" -> deleteManagedResource(account, action)
            "access.population.user.create" -> createPopulationUser(account, action)
            "access.population.user.update" -> updatePopulationUser(account, action)
            "access.population.user.delete" -> deletePopulationUser(account, action)
            "access.policy-test.run" -> runPolicyTest(account, action)
            "access.policy-test.run-reusable" -> runReusablePolicyTest(account, action)
            "access.custom-page.validate" -> validateCustomPage(account, action)
            "access.keys.update" -> updateAccessKeys(account, action)
            "access.keys.rotate" -> rotateAccessKeys(account)
            "access.certificate-settings.update" -> updateAccessCertificateSettings(account, action)
            "access.saml-certificate.rotate" -> rotateSamlCertificate(account, action)
            "access.saml-certificate.pem" -> getSamlCertificatePem(account, action)
            "access.gateway-ca.create" -> createGatewayCa(account)
            "mcp.server.create" -> createMcpServer(account, action)
            "mcp.server.update" -> updateMcpServer(account, action)
            "mcp.server.delete" -> deleteMcpServer(account, action)
            "mcp.server.sync" -> syncMcpServer(account, action)
            "mcp.portal.create" -> createMcpPortal(account, action)
            "mcp.portal.update" -> updateMcpPortal(account, action)
            "mcp.portal.delete" -> deleteMcpPortal(account, action)
            "mcp.portal.server.update" -> updateMcpPortalServer(account, action)
            "mcp.portal.server.delete" -> deleteMcpPortalServer(account, action)
            "gateway.configuration.update" -> updateGatewayConfiguration(account, action)
            "gateway.logging.update" -> updateGatewayLogging(account, action)
            "dlp.entry.create" -> createDlpEntry(account, action)
            "dlp.entry.update" -> updateDlpEntry(account, action)
            "dlp.entry.delete" -> deleteDlpEntry(account, action)
            "dlp.settings.patch" -> updateDlpSettings(account, action)
            "gateway.ssh-settings.update" -> updateGatewaySshSettings(account, action)
            "gateway.ssh-settings.rotate-seed" -> rotateGatewaySshSeed(account)
            "gateway.certificate.activate", "gateway.certificate.deactivate" -> setGatewayCertificateActive(account, action)
            else -> throw IllegalArgumentException("Unsupported Cloudflare Zero Trust action: ${action.id}")
        }
    }

    private suspend fun loadAccountPicker(): FeatureContent {
        val accounts = listAll("accounts")
        val items = accounts.mapNotNull { account ->
            val id = account.string("id") ?: return@mapNotNull null
            val name = account.string("name") ?: "Unnamed account"
            FeatureItem(
                id = id,
                title = name,
                subtitle = "Account · $id",
                status = "available",
                fields = mapOf("Account ID" to id, "Feature route" to "zero-trust:$id"),
            )
        }
        return FeatureContent(
            title = "Zero Trust",
            items = items,
            fields = mapOf("Accounts" to items.size.toString()),
        )
    }

    private fun loadAccountHub(accountId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val sections = listOf(
            Triple("access-apps", "Applications", "Protect public and private apps"),
            Triple("access-policies", "Reusable policies", "Share access rules across apps"),
            Triple("access-groups", "Groups", "Combine identity and device rules"),
            Triple("identity-providers", "Identity providers", "Connect login providers"),
            Triple("access-users", "Access users", "Review identities and active sessions"),
            Triple("access-logs", "Access requests", "Review recent authentication decisions"),
            Triple("access-jit-requests", "JIT requests", "Review time-bound access approvals"),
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
        val items = sections.map { (route, title, detail) ->
            FeatureItem(
                id = route,
                title = title,
                subtitle = detail,
                fields = mapOf("Feature route" to "$route:$accountId"),
            )
        }
        return FeatureContent(
            title = "Zero Trust",
            items = items,
            fields = mapOf("Account ID" to accountId),
        )
    }

    private fun loadDeviceManagementHub(accountId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val sections = listOf(
            Triple("warp-devices", "WARP devices", "Review client devices and manage tags"),
            Triple("warp-registrations", "WARP registrations", "Review users and remove client registrations"),
            Triple("warp-device-profiles", "Device settings profiles", "Control WARP behavior and tunnel routing"),
            Triple("device-posture", "Device posture", "Require trusted device state"),
            Triple("posture-integrations", "Posture integrations", "Connect endpoint security tools"),
        )
        return FeatureContent(
            title = "Devices & WARP",
            fields = mapOf("Account ID" to accountId),
            items = sections.map { (route, title, detail) ->
                FeatureItem(route, title, detail, fields = mapOf("Feature route" to "$route:$accountId"))
            },
        )
    }

    private fun loadManagementHub(accountId: String, gateway: Boolean): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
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
            fields = mapOf("Account ID" to accountId),
            items = sections.map { (route, title, detail) ->
                FeatureItem(route, title, detail, fields = mapOf("Feature route" to "$route:$accountId"))
            },
        )
    }

    private suspend fun loadManagedCollection(accountId: String, spec: ManagedResource): FeatureContent {
        val path = "${accountPath(accountId)}/${spec.endpoint}"
        val items = (if (spec.paginated) listAll(path) else request("GET", path, null).resultArray().mapNotNull { it as? JsonObject })
            .filter { spec.listType == null || it.string("type") == spec.listType }
        return FeatureContent(
            title = spec.title,
            fields = mapOf("Account ID" to accountId, "Items" to items.size.toString()),
            items = items.mapNotNull { value ->
                val id = value.firstString(spec.idKeys) ?: return@mapNotNull null
                val title = value.firstString(spec.nameKeys) ?: id
                FeatureItem(
                    id = id,
                    title = title,
                    subtitle = value.firstString(spec.displayKeys.take(3))?.take(100),
                    status = if (spec.route == "dlp-custom-entries") {
                        value.boolean("enabled")?.let { if (it) "Enabled" else "Disabled" }
                    } else value.string("status") ?: value.string("enabled"),
                    fields = managedFields(value, spec, id, accountId, includeRoute = true),
                )
            },
        )
    }

    private suspend fun loadManagedDetail(accountId: String, spec: ManagedResource, resourceId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        requireId(resourceId, "Select a ${spec.title.lowercase()} item")
        val value = if (spec.route == "access-gateway-ca") {
            listAll("${accountPath(accountId)}/${spec.endpoint}").firstOrNull { it.firstString(spec.idKeys) == resourceId }
                ?: throw IllegalArgumentException("SSH certificate authority was not found")
        } else request("GET", "${accountPath(accountId)}/${spec.detailEndpoint}/$resourceId", null).resultObject()
        val title = value.firstString(spec.nameKeys) ?: spec.title.removeSuffix("s")
        return FeatureContent(
            title = title,
            fields = managedFields(value, spec, resourceId, accountId, includeRoute = false),
        )
    }

    private fun managedFields(
        value: JsonObject,
        spec: ManagedResource,
        resourceId: String,
        accountId: String,
        includeRoute: Boolean,
    ): Map<String, String?> {
        val display = (spec.displayKeys + spec.nameKeys + spec.idKeys).distinct()
            .mapNotNull { key -> value[key]?.takeUnless { key.isSensitiveKey() }?.let { key.toDisplayLabel() to it.displayText() } }
            .toMap()
        val dlpRegex = if (spec.route == "dlp-custom-entries") {
            (value["pattern"] as? JsonObject)?.string("regex")?.let { mapOf("Regex" to it) }.orEmpty()
        } else emptyMap()
        val fields = display + dlpRegex + mapOf(
            "Resource ID" to resourceId,
            "Edit payload JSON" to value.editablePayload(spec.excludedEditPayloadKeys).toString(),
        )
        return if (includeRoute) fields + ("Feature route" to "${spec.detailRoute}:$accountId:$resourceId") else fields + ("Account ID" to accountId)
    }

    private suspend fun loadPopulationUsers(accountId: String, populationId: String): FeatureContent {
        requireId(populationId, "Select a user population")
        val members = listAllScim("${accountPath(accountId)}/access/user_populations/$populationId/users")
        return FeatureContent(
            title = "Population members",
            fields = mapOf("Account ID" to accountId, "Population ID" to populationId, "Members" to members.size.toString()),
            items = members.mapNotNull { user ->
                val id = user.firstString(listOf("id", "user_id")) ?: return@mapNotNull null
                val title = user.firstString(listOf("name", "email", "user_name")) ?: id
                FeatureItem(
                    id = id,
                    title = title,
                    subtitle = user.string("email")?.takeIf { it != title },
                    status = user.string("active"),
                    fields = managedFields(user, managedResources.first { it.route == "access-populations" }, id, accountId, false) +
                        ("Population ID" to populationId) + ("Feature route" to "access-population-user:$accountId:$populationId:$id"),
                )
            },
        )
    }

    private suspend fun loadPopulationUser(accountId: String, populationId: String, userId: String): FeatureContent {
        requireId(populationId, "Select a user population")
        requireId(userId, "Select a population user")
        val user = request("GET", "${accountPath(accountId)}/access/user_populations/$populationId/users/$userId", null).resultObject()
        return FeatureContent(
            title = user.firstString(listOf("name", "email", "user_name")) ?: "Population user",
            fields = managedFields(user, managedResources.first { it.route == "access-populations" }, userId, accountId, false) + ("Population ID" to populationId),
        )
    }

    private suspend fun loadAccessKeys(accountId: String): FeatureContent {
        val config = request("GET", "${accountPath(accountId)}/access/keys", null).resultObject()
        return FeatureContent(
            title = "Access signing keys",
            fields = config.fieldsForDisplay() + ("Account ID" to accountId),
        )
    }

    private suspend fun loadPolicyTest(accountId: String, testId: String): FeatureContent {
        requireId(testId, "Select an Access policy test")
        val result = request("GET", "${accountPath(accountId)}/access/policy-tests/$testId", null).resultObject()
        return FeatureContent(
            title = "Policy test result",
            fields = result.fieldsForDisplay() + mapOf("Test ID" to testId, "Account ID" to accountId),
            items = result.array("policies").mapIndexedNotNull { index, policy ->
                val value = policy as? JsonObject ?: return@mapIndexedNotNull null
                val id = value.firstString(listOf("id", "policy_id")) ?: "policy-${index + 1}"
                FeatureItem(id, value.firstString(listOf("name", "decision", "result")) ?: "Policy ${index + 1}", value.firstString(listOf("decision", "result", "status")), value.string("decision"), value.fieldsForDisplay())
            },
        )
    }

    private suspend fun loadPolicyTestUsers(accountId: String, testId: String): FeatureContent {
        requireId(testId, "Select an Access policy test")
        val users = listAll("${accountPath(accountId)}/access/policy-tests/$testId/users")
        return FeatureContent(
            title = "Policy test users",
            fields = mapOf("Test ID" to testId, "Users" to users.size.toString(), "Account ID" to accountId),
            items = users.mapIndexed { index, user ->
                val id = user.firstString(listOf("id", "email")) ?: "test-user-${index + 1}"
                FeatureItem(id, user.firstString(listOf("email", "name", "id")) ?: id, user.string("decision") ?: user.string("status"), user.string("decision"), user.fieldsForDisplay())
            },
        )
    }

    private suspend fun loadPolicyTestSetup(accountId: String): FeatureContent {
        val reusablePolicies = runCatching { listAll("${accountPath(accountId)}/access/policies") }
        val options = reusablePolicies.getOrNull().orEmpty().mapNotNull { policy ->
            val id = policy.string("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            buildJsonObject {
                put("id", id)
                put("name", policy.string("name")?.takeIf(String::isNotBlank) ?: "Reusable policy")
            }
        }
        return FeatureContent(
            title = "Access policy tester",
            fields = mapOf(
                "Account ID" to accountId,
                "Reusable policies" to (reusablePolicies.exceptionOrNull()?.let { "Unavailable" } ?: options.size.toString()),
                "Reusable policy options" to JsonArray(options).toString(),
            ),
            warning = if (reusablePolicies.isFailure) {
                "Reusable choices unavailable. Inline testing still works."
            } else null,
        )
    }

    private suspend fun loadAccessCertificateSettings(accountId: String): FeatureContent {
        val response = request("GET", "${accountPath(accountId)}/access/certificates/settings", null)
        val settings = response["result"] as? JsonArray
            ?: throw IllegalArgumentException("Cloudflare returned invalid mTLS hostname settings")
        val hostSettings = settings.mapNotNull { it as? JsonObject }
        val hosts = hostSettings.mapNotNull { it.string("hostname") }
        return FeatureContent(
            title = "mTLS hostname settings",
            fields = mapOf(
                "Hostnames" to hosts.size.toString(),
                "China network requests" to hostSettings.count { it.boolean("china_network") == true }.toString(),
                "Client certificate forwarding" to hostSettings.count { it.boolean("client_certificate_forwarding") == true }.toString(),
                "Edit payload JSON" to settings.toString(),
                "Account ID" to accountId,
            ),
            items = hostSettings.mapNotNull { setting ->
                val hostname = setting.string("hostname") ?: return@mapNotNull null
                val status = listOfNotNull(
                    "China network".takeIf { setting.boolean("china_network") == true },
                    "Forwarding".takeIf { setting.boolean("client_certificate_forwarding") == true },
                ).joinToString(" · ").ifBlank { "Default settings" }
                FeatureItem(
                    id = hostname,
                    title = hostname,
                    subtitle = status,
                    fields = mapOf(
                        "China network" to setting.boolean("china_network")?.toString(),
                        "Client certificate forwarding" to setting.boolean("client_certificate_forwarding")?.toString(),
                    ),
                )
            },
        )
    }

    private suspend fun loadSamlCertificates(accountId: String): FeatureContent {
        val certificates = listAll("${accountPath(accountId)}/access/saml_certificates")
        return FeatureContent(
            title = "SAML certificates",
            fields = mapOf("Account ID" to accountId, "Certificate sets" to certificates.size.toString()),
            items = certificates.mapNotNull { value ->
                val id = value.firstString(listOf("id", "saml_cert_set_id")) ?: return@mapNotNull null
                FeatureItem(
                    id = id,
                    title = value.firstString(listOf("name", "id")) ?: id,
                    subtitle = value.string("expires_at") ?: value.string("not_after"),
                    status = value.string("status"),
                    fields = value.fieldsForDisplay() + ("Feature route" to "access-saml-certificate:$accountId:$id"),
                )
            },
        )
    }

    private suspend fun loadSamlCertificate(accountId: String, certificateId: String): FeatureContent {
        requireId(certificateId, "Select a SAML certificate")
        val certificate = request("GET", "${accountPath(accountId)}/access/saml_certificates/$certificateId", null).resultObject()
        return FeatureContent(
            title = certificate.string("name") ?: "SAML certificate",
            fields = certificate.fieldsForDisplay() + mapOf("Certificate set ID" to certificateId, "Account ID" to accountId),
        )
    }

    private suspend fun loadMcpServers(accountId: String): FeatureContent {
        val servers = request("GET", "${mcpPath(accountId)}/servers", null).resultArray()
            .mapNotNull { it as? JsonObject }
        return FeatureContent(
            title = "MCP servers",
            fields = mapOf("Account ID" to accountId, "Servers" to servers.size.toString()),
            items = servers.mapNotNull { server ->
                val id = server.string("id") ?: return@mapNotNull null
                FeatureItem(
                    id = id,
                    title = server.string("name") ?: id,
                    subtitle = server.string("hostname"),
                    status = server.string("status"),
                    fields = mcpServerFields(server) + ("Feature route" to "mcp-server:$accountId:$id"),
                )
            },
        )
    }

    private suspend fun loadMcpServer(accountId: String, serverId: String): FeatureContent {
        requireMcpServerId(serverId, "Select an MCP server")
        val server = request("GET", "${mcpPath(accountId)}/servers/$serverId", null).resultObject()
        val tools = server.array("tools")
        val prompts = server.array("prompts")
        return FeatureContent(
            title = server.string("name") ?: "MCP server",
            fields = mcpServerFields(server) + mapOf(
                "Server ID" to serverId,
                "Tools" to tools.size.toString(),
                "Prompts" to prompts.size.toString(),
                "Tool overrides JSON" to serverCapabilityOverrides(server.array("updated_tools")).toString(),
                "Prompt overrides JSON" to serverCapabilityOverrides(server.array("updated_prompts")).toString(),
                "Account ID" to accountId,
            ),
            items = mcpCapabilityItems(tools, server.array("updated_tools"), "Tool") +
                mcpCapabilityItems(prompts, server.array("updated_prompts"), "Prompt"),
        )
    }

    private suspend fun loadMcpPortals(accountId: String): FeatureContent {
        val portals = request("GET", "${mcpPath(accountId)}/portals", null).resultArray()
            .mapNotNull { it as? JsonObject }
        return FeatureContent(
            title = "MCP portals",
            fields = mapOf("Account ID" to accountId, "Portals" to portals.size.toString()),
            items = portals.mapNotNull { portal ->
                val id = portal.string("id") ?: return@mapNotNull null
                val servers = portal.array("servers")
                FeatureItem(
                    id = id,
                    title = portal.string("name") ?: id,
                    subtitle = portal.string("hostname"),
                    status = portal.string("code_mode"),
                    fields = mcpPortalFields(portal) + mapOf(
                        "Portal ID" to id,
                        "Servers" to servers.size.toString(),
                        "Feature route" to "mcp-portal:$accountId:$id",
                    ),
                )
            },
        )
    }

    private suspend fun loadMcpPortal(accountId: String, portalId: String): FeatureContent {
        requireMcpPortalId(portalId, "Select an MCP portal")
        val portal = request("GET", "${mcpPath(accountId)}/portals/$portalId", null).resultObject()
        val servers = portal.array("servers").mapNotNull { it as? JsonObject }
        return FeatureContent(
            title = portal.string("name") ?: "MCP portal",
            fields = mcpPortalFields(portal) + mapOf(
                "Portal ID" to portalId,
                "Servers" to servers.size.toString(),
                "Servers JSON" to mcpPortalServersPayload(servers).toString(),
                "Account ID" to accountId,
            ),
            items = servers.mapNotNull { server ->
                val serverId = server.firstString(listOf("server_id", "id")) ?: return@mapNotNull null
                val serverName = server.string("name") ?: serverId
                FeatureItem(
                    id = serverId,
                    title = serverName,
                    subtitle = server.string("hostname"),
                    status = server.string("status") ?: server.string("authentication_status"),
                    fields = mcpPortalServerFields(server) + mapOf(
                        "Server ID" to serverId,
                        "Edit payload JSON" to mcpPortalServerPayload(server).toString(),
                        "Feature route" to "mcp-portal-server:$accountId:$portalId:$serverId",
                    ),
                )
            },
        )
    }

    private suspend fun loadMcpPortalServer(accountId: String, portalId: String, serverId: String): FeatureContent {
        requireMcpPortalId(portalId, "Select an MCP portal")
        requireMcpServerId(serverId, "Select an MCP server")
        val base = mcpPath(accountId)
        val portal = request("GET", "$base/portals/$portalId", null).resultObject()
        val server = portal.array("servers").mapNotNull { it as? JsonObject }
            .firstOrNull { it.firstString(listOf("server_id", "id")) == serverId }
            ?: throw IllegalArgumentException("This MCP server is not attached to the selected portal")

        var redirectInfo: JsonObject? = null
        var redirectWarning: String? = null
        if (server.string("auth_type") == "oauth" || server.boolean("on_behalf") == true) {
            try {
                redirectInfo = request(
                    "GET",
                    "$base/portals/$portalId/servers/$serverId/effective-redirect-uri",
                    null,
                ).resultObject()
            } catch (_: ApiCallException) {
                redirectWarning = "Cloudflare could not provide an effective OAuth redirect URI for this portal and server."
            } catch (_: NetworkException) {
                redirectWarning = "The effective OAuth redirect URI is temporarily unavailable. Refresh to try again."
            }
        }

        val fields = mcpPortalServerFields(server) + mapOfNotNull(
            "Portal ID" to portalId,
            "Portal" to portal.string("name"),
            "Server ID" to serverId,
            "Effective OAuth redirect URI" to redirectInfo?.string("redirect_uri"),
            "Redirect URI source" to redirectInfo?.string("source"),
            "Account ID" to accountId,
        )
        return FeatureContent(
            title = server.string("name") ?: "MCP portal server",
            fields = fields,
            items = mcpCapabilityItems(server.array("tools"), server.array("updated_tools"), "Tool") +
                mcpCapabilityItems(server.array("prompts"), server.array("updated_prompts"), "Prompt"),
            warning = redirectWarning,
        )
    }

    private fun mcpServerFields(server: JsonObject): Map<String, String?> {
        val auth = server.objectAt("auth_config_summary")
        val registration = auth?.objectAt("registration_info")
        val config = auth?.objectAt("config")
        return mapOfNotNull(
            "Server ID" to server.string("id"),
            "Endpoint" to server.string("hostname"),
            "Authentication type" to server.string("auth_type"),
            "Authentication status" to server.string("authentication_status"),
            "Authentication mode" to auth?.string("auth_mode"),
            "OAuth client ID" to registration?.string("client_id"),
            "OAuth issuer" to config?.string("issuer"),
            "Has client secret" to auth?.boolean("has_client_secret")?.toString(),
            "Description" to server.string("description"),
            "Secure Web Gateway" to server.boolean("secure_web_gateway")?.toString(),
            "Shared OAuth callback" to server.boolean("is_shared_oauth_callback_enabled")?.toString(),
            "Status" to server.string("status"),
            "Last synced" to server.string("last_synced"),
            "Last successful sync" to server.string("last_successful_sync"),
        )
    }

    private fun mcpPortalFields(portal: JsonObject): Map<String, String?> = mapOfNotNull(
        "Portal ID" to portal.string("id"),
        "Hostname" to portal.string("hostname"),
        "Description" to portal.string("description"),
        "Code mode" to portal.string("code_mode"),
        "Secure Web Gateway" to portal.boolean("secure_web_gateway")?.toString(),
    )

    private fun mcpPortalServerFields(server: JsonObject): Map<String, String?> {
        val auth = server.objectAt("auth_config_summary")
        return mapOfNotNull(
            "Endpoint" to server.string("hostname"),
            "Authentication type" to server.string("auth_type"),
            "Authentication status" to server.string("authentication_status"),
            "Authentication mode" to auth?.string("auth_mode"),
            "On behalf" to server.boolean("on_behalf")?.toString(),
            "Default disabled" to server.boolean("default_disabled")?.toString(),
            "Status" to server.string("status"),
            "Tools" to server.array("tools").size.takeIf { server["tools"] is JsonArray }?.toString(),
            "Prompts" to server.array("prompts").size.takeIf { server["prompts"] is JsonArray }?.toString(),
            "Portal tool overrides JSON" to portalCapabilityOverrides(server.array("updated_tools")).toString(),
            "Portal prompt overrides JSON" to portalCapabilityOverrides(server.array("updated_prompts")).toString(),
        )
    }

    private fun mcpCapabilityItems(
        capabilities: List<JsonElement>,
        overrides: List<JsonElement>,
        kind: String,
    ): List<FeatureItem> {
        val overrideByName = overrides.mapNotNull { it as? JsonObject }.associateBy { it.string("name").orEmpty() }
        return capabilities.mapNotNull { element ->
            val capability = element as? JsonObject ?: return@mapNotNull null
            val name = capability.string("name") ?: return@mapNotNull null
            val override = overrideByName[name]
            val enabled = override?.boolean("portal_enabled") ?: override?.boolean("enabled")
            FeatureItem(
                id = "$kind:$name",
                title = capability.string("title")?.takeIf(String::isNotBlank) ?: name,
                subtitle = capability.string("description"),
                status = enabled?.let { if (it) "enabled" else "disabled" } ?: "default",
                fields = mapOfNotNull(
                    "Capability" to kind,
                    "Name" to name,
                    "Description" to capability.string("description"),
                    "Enabled" to enabled?.toString(),
                ),
            )
        }
    }

    private fun serverCapabilityOverrides(values: List<JsonElement>): JsonArray = JsonArray(
        values.mapNotNull { it as? JsonObject }.mapNotNull { value ->
            val name = value.string("name") ?: return@mapNotNull null
            buildJsonObject {
                put("name", name)
                value.boolean("enabled")?.let { put("enabled", it) }
                value.string("alias")?.let { put("alias", it) }
                value.string("description")?.let { put("description", it) }
            }
        },
    )

    private fun portalCapabilityOverrides(values: List<JsonElement>): JsonArray = JsonArray(
        values.mapNotNull { it as? JsonObject }.mapNotNull { value ->
            val name = value.string("name") ?: return@mapNotNull null
            val hasPortalFields = "portal_enabled" in value || "portal_alias" in value || "portal_description" in value
            if (!hasPortalFields && "enabled" !in value && "alias" !in value && "description" !in value) return@mapNotNull null
            buildJsonObject {
                put("name", name)
                if ("portal_enabled" in value) value.boolean("portal_enabled")?.let { put("enabled", it) }
                else value.boolean("enabled")?.let { put("enabled", it) }
                (value.string("portal_alias") ?: value.string("alias"))?.let { put("alias", it) }
                (value.string("portal_description") ?: value.string("description"))?.let { put("description", it) }
            }
        },
    )

    private fun mcpPortalServerPayload(server: JsonObject): JsonObject = buildJsonObject {
        server.firstString(listOf("server_id", "id"))?.let { put("server_id", it) }
        server.boolean("on_behalf")?.let { put("on_behalf", it) }
        server.boolean("default_disabled")?.let { put("default_disabled", it) }
        val tools = portalCapabilityOverrides(server.array("updated_tools"))
        val prompts = portalCapabilityOverrides(server.array("updated_prompts"))
        if (tools.isNotEmpty()) put("updated_tools", tools)
        if (prompts.isNotEmpty()) put("updated_prompts", prompts)
    }

    private fun mcpPortalServersPayload(servers: List<JsonObject>): JsonArray = JsonArray(
        servers.mapNotNull { server ->
            mcpPortalServerPayload(server).takeIf { it.string("server_id").isNullOrBlank().not() }
        },
    )

    private fun mcpPath(accountId: String): String = "${accountPath(accountId)}/access/ai-controls/mcp"

    private suspend fun loadGatewayConfiguration(accountId: String): FeatureContent {
        val config = request("GET", "${accountPath(accountId)}/gateway/configuration", null).resultObject()
        val customCertificateResult = runCatching { request("GET", "${accountPath(accountId)}/gateway/configuration/custom_certificate", null).resultObject() }
        val customCertificate = customCertificateResult.getOrNull()
        return FeatureContent(
            title = "Gateway account settings",
            fields = config.fieldsForDisplay() + mapOf("Edit payload JSON" to config.editablePayload().toString()) + mapOfNotNull("Custom certificate" to customCertificate?.fieldsForDisplay()?.values?.joinToString(" · ")) + ("Account ID" to accountId),
            warning = customCertificateResult.exceptionOrNull()?.let { "Custom certificate unavailable: ${it.message ?: "Cloudflare did not return this setting"}" },
        )
    }

    private suspend fun loadGatewayLogging(accountId: String): FeatureContent {
        val config = request("GET", "${accountPath(accountId)}/gateway/logging", null).resultObject()
        return FeatureContent(title = "Gateway logging", fields = config.fieldsForDisplay() + mapOf("Edit payload JSON" to config.editablePayload().toString(), "Account ID" to accountId))
    }

    private fun loadDlpManagementHub(accountId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val sections = listOf(
            Triple("dlp-profiles", "Profiles", "Combine detections into policies"),
            Triple("dlp-custom-entries", "Custom detections", "Match content with regular expressions"),
            Triple("dlp-data-classes", "Data classes", "Define reusable sensitive data types"),
            Triple("dlp-limits", "Usage limits", "See current DLP capacity"),
            Triple("dlp-settings", "Account settings", "OCR, AI context, and payload logging"),
        )
        return FeatureContent(
            title = "Data protection",
            fields = mapOf("Account ID" to accountId),
            items = sections.map { (route, title, detail) ->
                FeatureItem(route, title, detail, fields = mapOf("Feature route" to "$route:$accountId"))
            },
        )
    }

    private suspend fun loadDlpLimits(accountId: String): FeatureContent {
        val limits = request("GET", "${accountPath(accountId)}/dlp/limits", null).resultObject()
        val quotaDefinitions = listOf(
            Triple("Custom regex entries", "used_custom_regex_entries", "max_custom_regex_entries"),
            Triple("Dataset cells", "used_dataset_cells", "max_dataset_cells"),
            Triple("Document fingerprints", "used_document_fingerprints", "max_document_fingerprints"),
        )
        val items = quotaDefinitions.mapNotNull { (title, usedKey, maxKey) ->
            val used = limits.long(usedKey) ?: return@mapNotNull null
            val maximum = limits.long(maxKey) ?: return@mapNotNull null
            val progress = if (maximum > 0) (used.toDouble() / maximum.toDouble()).coerceIn(0.0, 1.0) else null
            FeatureItem(
                id = usedKey,
                title = title,
                subtitle = "$used of $maximum used",
                fields = mapOf("Used" to used.toString(), "Maximum" to maximum.toString()),
                progressPercent = progress,
            )
        }
        return FeatureContent(
            title = "DLP usage limits",
            fields = mapOf("Account ID" to accountId, "Quotas" to items.size.toString()),
            items = items,
            warning = if (items.isEmpty()) "Cloudflare did not return DLP usage limits for this account." else null,
        )
    }

    private suspend fun loadDlpSettings(accountId: String): FeatureContent {
        val settings = request("GET", "${accountPath(accountId)}/dlp/settings", null).resultObject()
        return FeatureContent(
            title = "DLP account settings",
            fields = settings.fieldsForDisplay() + mapOf(
                "Edit payload JSON" to dlpSettingsEditablePayload(settings).toString(),
                "Account ID" to accountId,
            ),
            warning = "Payload logging can retain matched content. Review encryption and masking settings before enabling it.",
        )
    }

    private suspend fun createDlpEntry(account: String, action: PanelAction): ActionReceipt {
        val body = dlpEntryBody(action)
        validateDlpRegex(account, action.parameters.string("regex").orEmpty())
        val result = request("POST", "$account/dlp/entries", body).resultObject()
        return receipt("DLP detection created", result.firstString(listOf("id", "entry_id")))
    }

    private suspend fun updateDlpEntry(account: String, action: PanelAction): ActionReceipt {
        val entryId = actionId(action, "entryId", "Select a custom DLP detection")
        val body = dlpEntryBody(action)
        validateDlpRegex(account, action.parameters.string("regex").orEmpty())
        request("PUT", "$account/dlp/entries/custom/$entryId", body)
        return receipt("DLP detection updated", entryId)
    }

    private suspend fun deleteDlpEntry(account: String, action: PanelAction): ActionReceipt {
        val entryId = actionId(action, "entryId", "Select a custom DLP detection")
        request("DELETE", "$account/dlp/entries/$entryId", null)
        return receipt("DLP detection deleted", entryId)
    }

    private suspend fun validateDlpRegex(account: String, regex: String) {
        val validation = request(
            "POST",
            "$account/dlp/patterns/validate",
            buildJsonObject { put("regex", regex) },
        ).resultObject()
        require(validation.boolean("valid") == true) { "Cloudflare rejected this regular expression" }
    }

    private fun dlpEntryBody(action: PanelAction): JsonObject {
        val name = action.parameters.string("name")?.trim().orEmpty()
        require(name.isNotEmpty()) { "Enter a detection name" }
        val regex = action.parameters.string("regex")?.trim().orEmpty()
        require(regex.isNotEmpty()) { "Enter a regular expression" }
        val enabled = action.parameters.boolean("enabled") ?: true
        return buildJsonObject {
            put("name", name)
            put("enabled", enabled)
            put("pattern", buildJsonObject { put("regex", regex) })
            put("description", action.parameters.string("description")?.trim().orEmpty())
        }
    }

    private suspend fun updateDlpSettings(account: String, action: PanelAction): ActionReceipt {
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter DLP settings as a JSON object")
        request("PATCH", "$account/dlp/settings", body)
        return receipt("DLP account settings updated", null)
    }

    private fun dlpSettingsEditablePayload(settings: JsonObject): JsonObject {
        val payload = settings.editablePayload()
        val logging = payload["payload_logging"] as? JsonObject ?: return payload
        return JsonObject(payload + ("payload_logging" to JsonObject(logging.filterKeys { it != "updated_at" })))
    }

    private suspend fun createManagedResource(account: String, action: PanelAction): ActionReceipt {
        val spec = managedResourceForAction(action)
        require(spec.create) { "This Cloudflare resource cannot be created here" }
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter the resource settings as a JSON object")
        val path = if (spec.route == "access-bookmarks") {
            "$account/${spec.endpoint}/${requireId(action.parameters.string("bookmarkId"), "Enter a valid bookmark UUID")}" 
        } else "$account/${spec.createEndpoint}"
        val result = request("POST", path, body).resultObject()
        return receipt("${spec.title.removeSuffix("s")} created", result.firstString(spec.idKeys))
    }

    private suspend fun updateManagedResource(account: String, action: PanelAction): ActionReceipt {
        val spec = managedResourceForAction(action)
        require(spec.update) { "This Cloudflare resource cannot be edited" }
        val resourceId = actionId(action, "resourceId", "Select a ${spec.title.lowercase()} item")
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter the resource settings as a JSON object")
        val result = request(spec.updateMethod, "$account/${spec.updateEndpoint}/$resourceId", body).resultObject()
        return receipt("${spec.title.removeSuffix("s")} updated", result.firstString(spec.idKeys) ?: resourceId)
    }

    private suspend fun deleteManagedResource(account: String, action: PanelAction): ActionReceipt {
        val spec = managedResourceForAction(action)
        require(spec.delete) { "This Cloudflare resource cannot be deleted here" }
        val resourceId = actionId(action, "resourceId", "Select a ${spec.title.lowercase()} item")
        request("DELETE", "$account/${spec.deleteEndpoint}/$resourceId", null)
        return receipt("${spec.title.removeSuffix("s")} deleted", resourceId)
    }

    private fun managedResourceForAction(action: PanelAction): ManagedResource {
        val route = action.parameters.string("resourceRoute")
            ?: throw IllegalArgumentException("Select a Cloudflare resource")
        return managedResources.firstOrNull { it.route == route }
            ?: throw IllegalArgumentException("Unsupported Cloudflare resource")
    }

    private suspend fun createPopulationUser(account: String, action: PanelAction): ActionReceipt {
        val populationId = actionId(action, "populationId", "Select a user population")
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter the user as a JSON object")
        val result = request("POST", "$account/access/user_populations/$populationId/users", body).resultObject()
        return receipt("Population user added", result.firstString(listOf("id", "user_id")))
    }

    private suspend fun updatePopulationUser(account: String, action: PanelAction): ActionReceipt {
        val populationId = actionId(action, "populationId", "Select a user population")
        val userId = actionId(action, "userId", "Select a population user")
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter the user as a JSON object")
        val result = request("PUT", "$account/access/user_populations/$populationId/users/$userId", body).resultObject()
        return receipt("Population user updated", result.firstString(listOf("id", "user_id")) ?: userId)
    }

    private suspend fun deletePopulationUser(account: String, action: PanelAction): ActionReceipt {
        val populationId = actionId(action, "populationId", "Select a user population")
        val userId = actionId(action, "userId", "Select a population user")
        request("DELETE", "$account/access/user_populations/$populationId/users/$userId", null)
        return receipt("Population user removed", userId)
    }

    private suspend fun runPolicyTest(account: String, action: PanelAction): ActionReceipt {
        val policy = accessPolicyPayload(action.parameters)
        return submitPolicyTest(account, JsonArray(listOf(policy)))
    }

    private suspend fun runReusablePolicyTest(account: String, action: PanelAction): ActionReceipt {
        val policyId = actionId(action, "policyId", "Select a reusable policy")
        val accountPolicies = listAll("$account/access/policies")
        require(accountPolicies.any { it.string("id") == policyId }) {
            "The selected reusable policy is not available in this Cloudflare account"
        }
        return submitPolicyTest(account, JsonArray(listOf(JsonPrimitive(policyId))))
    }

    private suspend fun submitPolicyTest(account: String, policies: JsonArray): ActionReceipt {
        val body = buildJsonObject { put("policies", policies) }
        val result = request("POST", "$account/access/policy-tests", body).resultObject()
        val testId = result.firstString(listOf("id", "policy_test_id", "test_id"))
        val state = result.firstString(listOf("status", "state"))
        return receipt("Policy test ${state ?: "submitted"}", testId)
    }

    private suspend fun validateCustomPage(account: String, action: PanelAction): ActionReceipt {
        val type = action.parameters.string("pageType")?.trim().orEmpty()
        require(type in setOf("identity_denied", "forbidden", "login", "interstitial")) {
            "Choose a supported custom page type"
        }
        val template = action.parameters.string("template")
            ?: throw IllegalArgumentException("Enter the custom page template")
        val versionText = action.parameters.string("version")?.trim().orEmpty()
        val version = if (versionText.isEmpty()) null else versionText.toIntOrNull()
            ?: throw IllegalArgumentException("Contract version must be a whole number")
        val body = buildJsonObject {
            put("type", type)
            put("template", template)
            version?.let { put("version", it) }
        }
        val result = request("POST", "$account/access/custom_pages/validate", body).resultObject()
        val errors = result.array("errors").mapNotNull { (it as? JsonObject)?.string("message") }
        val warnings = result.array("warnings").mapNotNull { (it as? JsonObject)?.string("message") }
        val contract = result.int("version")?.let { " · contract v$it" }.orEmpty()
        return when {
            errors.isNotEmpty() -> ActionReceipt(
                message = "Validation blocked · ${errors.size} issue${if (errors.size == 1) "" else "s"} · ${errors.first().take(150)}$contract",
                completed = true,
            )
            warnings.isNotEmpty() -> ActionReceipt(
                message = "Template passed with ${warnings.size} warning${if (warnings.size == 1) "" else "s"}$contract · ${warnings.first().take(120)}",
                completed = true,
            )
            else -> ActionReceipt(message = "Template passed validation$contract", completed = true)
        }
    }

    private suspend fun updateAccessKeys(account: String, action: PanelAction): ActionReceipt {
        val days = action.parameters.string("days")?.toIntOrNull()
            ?: throw IllegalArgumentException("Enter the key rotation interval in days")
        require(days in 1..365) { "Key rotation interval must be from 1 to 365 days" }
        val result = request("PUT", "$account/access/keys", buildJsonObject { put("key_rotation_interval_days", days) }).resultObject()
        return receipt("Access key settings updated", result.string("key_rotation_interval_days") ?: days.toString())
    }

    private suspend fun rotateAccessKeys(account: String): ActionReceipt {
        request("POST", "$account/access/keys/rotate", null)
        return receipt("Access signing keys rotated", null)
    }

    private suspend fun updateAccessCertificateSettings(account: String, action: PanelAction): ActionReceipt {
        val settings = action.parameters.jsonArray("settingsJson")
            ?: throw IllegalArgumentException("Enter hostname settings as a JSON array")
        val hosts = mutableSetOf<String>()
        val normalized = settings.map { element ->
            val setting = element as? JsonObject
                ?: throw IllegalArgumentException("Each hostname setting must be a JSON object")
            require(setting.keys.all { it in setOf("hostname", "china_network", "client_certificate_forwarding") }) {
                "Use only hostname, china_network, and client_certificate_forwarding in each setting"
            }
            val hostname = setting.string("hostname")?.trim().orEmpty()
            require(hostname.isNotEmpty()) { "Each setting needs a hostname" }
            require(hosts.add(hostname)) { "Each hostname can appear only once" }
            val chinaNetwork = setting.boolean("china_network")
                ?: throw IllegalArgumentException("Set china_network to true or false for $hostname")
            val forwarding = setting.boolean("client_certificate_forwarding")
                ?: throw IllegalArgumentException("Set client_certificate_forwarding to true or false for $hostname")
            buildJsonObject {
                put("hostname", hostname)
                put("china_network", chinaNetwork)
                put("client_certificate_forwarding", forwarding)
            }
        }
        val body = buildJsonObject { put("settings", JsonArray(normalized)) }
        request("PUT", "$account/access/certificates/settings", body)
        return receipt("mTLS hostname settings updated", normalized.size.toString() + " hostnames")
    }

    private suspend fun rotateSamlCertificate(account: String, action: PanelAction): ActionReceipt {
        val id = actionId(action, "resourceId", "Select a SAML certificate")
        val result = request("POST", "$account/access/saml_certificates/$id/rotate", null).resultObject()
        return receipt("SAML certificate rotated", result.firstString(listOf("id", "saml_cert_set_id")) ?: id)
    }

    private suspend fun getSamlCertificatePem(account: String, action: PanelAction): ActionReceipt {
        val id = actionId(action, "resourceId", "Select a SAML certificate")
        val result = request("GET", "$account/access/saml_certificates/$id/pem", null).resultObject()
        val pem = result.firstString(listOf("pem", "certificate", "public_key"))
            ?: throw IllegalArgumentException("Cloudflare did not return a certificate")
        return ActionReceipt(id, "SAML certificate retrieved. Copy it now and keep it in your certificate store.", completed = true, oneTimeSecret = pem)
    }

    private suspend fun createGatewayCa(account: String): ActionReceipt {
        val result = request("POST", "$account/access/gateway_ca", null).resultObject()
        val certificate = result.firstString(listOf("public_key", "certificate", "ca"))
        return ActionReceipt(
            operationId = result.firstString(listOf("id", "certificate_id")),
            message = "SSH certificate authority created",
            completed = true,
            oneTimeSecret = certificate,
        )
    }

    private suspend fun updateGatewayConfiguration(account: String, action: PanelAction): ActionReceipt {
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter Gateway settings as a JSON object")
        request("PATCH", "$account/gateway/configuration", body)
        return receipt("Gateway account settings updated", null)
    }

    private suspend fun updateGatewayLogging(account: String, action: PanelAction): ActionReceipt {
        val body = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter logging settings as a JSON object")
        request("PUT", "$account/gateway/logging", body)
        return receipt("Gateway logging settings updated", null)
    }

    private suspend fun setGatewayCertificateActive(account: String, action: PanelAction): ActionReceipt {
        val id = actionId(action, "resourceId", "Select a Gateway certificate")
        val active = action.id == "gateway.certificate.activate"
        request("POST", "$account/gateway/certificates/$id/${if (active) "activate" else "deactivate"}", null)
        return receipt(if (active) "Gateway certificate activated" else "Gateway certificate deactivated", id)
    }

    private suspend fun createMcpServer(account: String, action: PanelAction): ActionReceipt {
        val body = mcpServerPayload(action.parameters, includeId = true)
        val result = request("POST", "$account/access/ai-controls/mcp/servers", body).resultObject()
        return receipt("MCP server created", result.string("id") ?: body.string("id"))
    }

    private suspend fun updateMcpServer(account: String, action: PanelAction): ActionReceipt {
        val serverId = requireMcpServerId(action.parameters.string("serverId"), "Select an MCP server")
        val body = mcpServerPayload(action.parameters, includeId = false)
        val result = request("PUT", "$account/access/ai-controls/mcp/servers/$serverId", body).resultObject()
        return receipt("MCP server updated", result.string("id") ?: serverId)
    }

    private suspend fun deleteMcpServer(account: String, action: PanelAction): ActionReceipt {
        val serverId = requireMcpServerId(action.parameters.string("serverId"), "Select an MCP server")
        request("DELETE", "$account/access/ai-controls/mcp/servers/$serverId", null)
        return receipt("MCP server deleted", serverId)
    }

    private suspend fun syncMcpServer(account: String, action: PanelAction): ActionReceipt {
        val serverId = requireMcpServerId(action.parameters.string("serverId"), "Select an MCP server")
        val result = request("POST", "$account/access/ai-controls/mcp/servers/$serverId/sync", null).resultObject()
        val status = result.string("status")
        return receipt("MCP server capability sync ${status?.let { "· $it" } ?: "started"}", serverId)
    }

    private fun mcpServerPayload(parameters: JsonObject, includeId: Boolean): JsonObject = buildJsonObject {
        if (includeId) {
            put("id", requireMcpServerId(parameters.string("id"), "Enter a lowercase MCP server ID without underscores"))
        }
        val name = parameters.string("name")?.trim().orEmpty()
        val hostname = parameters.string("hostname")?.trim().orEmpty()
        val authType = parameters.string("authType")?.trim().orEmpty()
        require(name.isNotBlank()) { "Enter an MCP server name" }
        require(hostname.isNotBlank()) { "Enter the upstream MCP endpoint URL" }
        require(authType in MCP_AUTH_TYPES) { "Choose OAuth, bearer token, or unauthenticated access" }
        put("name", name)
        put("hostname", hostname)
        put("auth_type", authType)
        parameters.string("description")?.trim()?.takeIf(String::isNotBlank)?.let { put("description", it) }
        parameters.string("authCredentials")?.takeIf(String::isNotBlank)?.let { put("auth_credentials", it) }
        parameters.string("clientSecret")?.takeIf(String::isNotBlank)?.let { put("client_secret", it) }
        parameters.boolean("secureWebGateway")?.let { put("secure_web_gateway", it) }
        parameters.boolean("sharedOAuthCallback")?.let { put("is_shared_oauth_callback_enabled", it) }
        parameters.jsonArray("updatedToolsJson")?.let { put("updated_tools", it) }
        parameters.jsonArray("updatedPromptsJson")?.let { put("updated_prompts", it) }
    }

    private suspend fun createMcpPortal(account: String, action: PanelAction): ActionReceipt {
        val body = mcpPortalPayload(action.parameters, includeId = true)
        val result = request("POST", "$account/access/ai-controls/mcp/portals", body).resultObject()
        return receipt("MCP portal created", result.string("id") ?: body.string("id"))
    }

    private suspend fun updateMcpPortal(account: String, action: PanelAction): ActionReceipt {
        val portalId = requireMcpPortalId(action.parameters.string("portalId"), "Select an MCP portal")
        val body = mcpPortalPayload(action.parameters, includeId = false)
        val result = request("PUT", "$account/access/ai-controls/mcp/portals/$portalId", body).resultObject()
        return receipt("MCP portal updated", result.string("id") ?: portalId)
    }

    private suspend fun deleteMcpPortal(account: String, action: PanelAction): ActionReceipt {
        val portalId = requireMcpPortalId(action.parameters.string("portalId"), "Select an MCP portal")
        request("DELETE", "$account/access/ai-controls/mcp/portals/$portalId", null)
        return receipt("MCP portal deleted", portalId)
    }

    private fun mcpPortalPayload(parameters: JsonObject, includeId: Boolean): JsonObject = buildJsonObject {
        if (includeId) {
            put("id", requireMcpPortalId(parameters.string("id"), "Enter a lowercase MCP portal ID"))
        }
        val name = parameters.string("name")?.trim().orEmpty()
        val hostname = parameters.string("hostname")?.trim().orEmpty()
        require(name.isNotBlank()) { "Enter an MCP portal name" }
        require(hostname.isNotBlank()) { "Enter the portal hostname" }
        put("name", name)
        put("hostname", hostname)
        parameters.string("description")?.trim()?.takeIf(String::isNotBlank)?.let { put("description", it) }
        parameters.string("codeMode")?.trim()?.takeIf(String::isNotBlank)?.let { codeMode ->
            require(codeMode in MCP_PORTAL_CODE_MODES) { "Choose a supported MCP portal code mode" }
            put("code_mode", codeMode)
        }
        parameters.boolean("secureWebGateway")?.let { put("secure_web_gateway", it) }
        parameters.jsonArray("serversJson")?.let { put("servers", it) }
    }

    private suspend fun updateMcpPortalServer(account: String, action: PanelAction): ActionReceipt {
        val portalId = requireMcpPortalId(action.parameters.string("portalId"), "Select an MCP portal")
        val serverId = requireMcpServerId(action.parameters.string("serverId"), "Select an MCP server")
        val path = "$account/access/ai-controls/mcp/portals/$portalId"
        val portal = request("GET", path, null).resultObject()
        val servers = portal.array("servers").mapNotNull { it as? JsonObject }
        require(servers.any { it.firstString(listOf("server_id", "id")) == serverId }) {
            "This MCP server is not attached to the selected portal"
        }
        val payload = servers.map { server ->
            val currentId = server.firstString(listOf("server_id", "id"))
            val body = mcpPortalServerPayload(server).toMutableMap()
            if (currentId == serverId) {
                action.parameters.boolean("onBehalf")?.let { body["on_behalf"] = JsonPrimitive(it) }
                action.parameters.boolean("defaultDisabled")?.let { body["default_disabled"] = JsonPrimitive(it) }
                action.parameters.jsonArray("updatedToolsJson")?.let { body["updated_tools"] = it }
                action.parameters.jsonArray("updatedPromptsJson")?.let { body["updated_prompts"] = it }
            }
            JsonObject(body)
        }
        request("PUT", path, buildJsonObject { put("servers", JsonArray(payload)) })
        return receipt("MCP portal server access updated", serverId)
    }

    private suspend fun deleteMcpPortalServer(account: String, action: PanelAction): ActionReceipt {
        val portalId = requireMcpPortalId(action.parameters.string("portalId"), "Select an MCP portal")
        val serverId = requireMcpServerId(action.parameters.string("serverId"), "Select an MCP server")
        val path = "$account/access/ai-controls/mcp/portals/$portalId"
        val portal = request("GET", path, null).resultObject()
        val servers = portal.array("servers").mapNotNull { it as? JsonObject }
        require(servers.any { it.firstString(listOf("server_id", "id")) == serverId }) {
            "This MCP server is not attached to the selected portal"
        }
        val remaining = servers.filterNot { it.firstString(listOf("server_id", "id")) == serverId }
        request("PUT", path, buildJsonObject { put("servers", mcpPortalServersPayload(remaining)) })
        return receipt("MCP server removed from portal", serverId)
    }

    private fun JsonObject.firstString(keys: List<String>): String? = keys.firstNotNullOfOrNull { key ->
        string(key)?.takeIf(String::isNotBlank)
    }

    private fun JsonObject.editablePayload(excludedKeys: Set<String> = emptySet()): JsonObject = JsonObject(
        filterKeys { key ->
            key !in setOf("id", "uid", "created_at", "updated_at", "app_count", "user_count") &&
                key !in excludedKeys && !key.isSensitiveKey()
        },
    )

    private fun JsonObject.fieldsForDisplay(): Map<String, String?> = entries.asSequence()
        .filterNot { (key, _) -> key.isSensitiveKey() || key in setOf("id", "uid", "created_at", "updated_at") }
        .take(14)
        .associate { (key, value) ->
            val display = value.displayText()
            key.toDisplayLabel() to display.take(110).let { if (display.length > 110) "$it…" else it }
        }

    private fun String.isSensitiveKey(): Boolean {
        val key = lowercase()
        return listOf("secret", "password", "private", "token", "pem", "certificate", "api_key", "client_secret").any(key::contains)
    }

    private fun String.toDisplayLabel(): String = split('_').joinToString(" ") { word ->
        word.replaceFirstChar { it.uppercase() }
    }

    private fun mapOfNotNull(vararg values: Pair<String, String?>): Map<String, String?> =
        values.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()

    private suspend fun loadApplications(accountId: String): FeatureContent {
        val account = accountPath(accountId)
        val apps = listAll("$account/access/apps")
        return FeatureContent(
            title = "Access applications",
            fields = mapOf("Account ID" to accountId, "Applications" to apps.size.toString()),
            items = apps.mapNotNull { app ->
                val id = app.string("id") ?: return@mapNotNull null
                val name = app.string("name") ?: app.string("domain") ?: "Unnamed application"
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = app.string("domain") ?: app.string("type") ?: "Access application",
                    status = app.string("type"),
                    fields = mapOf(
                        "Application ID" to id,
                        "Domain" to app.string("domain"),
                        "Type" to app.string("type"),
                        "Session duration" to app.string("session_duration"),
                        "Launcher visible" to app.boolean("app_launcher_visible")?.toString(),
                        "Identity provider IDs" to app.array("allowed_idps").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ").ifBlank { null },
                        "Logo URL" to app.string("logo_url"),
                        "Tags" to app.array("tags").joinToString { it.displayText() }.ifBlank { null },
                        "Feature route" to "access-application:$accountId:$id",
                    ),
                )
            },
        )
    }

    private suspend fun loadApplication(accountId: String, appId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        requireId(appId, "Select an Access application")
        val path = "${accountPath(accountId)}/access/apps/$appId"
        val app = request("GET", path, null).resultObject()
        val (reusablePolicies, reusablePolicyWarning) = try {
            listAll("${accountPath(accountId)}/access/policies") to null
        } catch (_: ApiCallException) {
            emptyList<JsonObject>() to "Reusable policy choices are unavailable. Check Access policy permissions and refresh."
        } catch (_: NetworkException) {
            emptyList<JsonObject>() to "Reusable policy choices are temporarily unavailable. Refresh to try again."
        }
        val reusablePolicyIds = reusablePolicies.mapNotNull { it.string("id") }.toSet()
        fun isReusablePolicy(policy: JsonObject): Boolean =
            policy.boolean("reusable") == true || policy.string("id") in reusablePolicyIds
        val policies = listAll("$path/policies").sortedWith(
            compareBy<JsonObject> { it.int("precedence") ?: Int.MAX_VALUE }
                .thenBy { it.string("name").orEmpty().lowercase() },
        )
        val attachedReusableIds = policies.mapNotNull { policy ->
            policy.string("id")?.takeIf { isReusablePolicy(policy) }
        }.toSet()
        val availableReusablePolicies = reusablePolicies.filterNot { it.string("id") in attachedReusableIds }
        val inlinePolicies = policies.filterNot(::isReusablePolicy)
        val (ca, caWarning) = try {
            request("GET", "$path/ca", null).resultObject() to null
        } catch (error: ApiCallException) {
            if (error.error.statusCode == 404) null to null
            else null to "Short-lived certificate authority details are unavailable. Check your account permissions and refresh."
        } catch (_: NetworkException) {
            null to "Short-lived certificate authority details are temporarily unavailable. Refresh to try again."
        }
        val appSettings = buildJsonObject {
            app.boolean("allow_iframe")?.let { put("allow_iframe", it) }
            app.boolean("skip_interstitial")?.let { put("skip_interstitial", it) }
        }
        val advancedSettings = buildJsonObject {
            listOf(
                "destinations",
                "oauth_configuration",
                "self_hosted_domains",
                "tags",
                "cors_headers",
                "custom_deny_message",
                "custom_deny_url",
                "custom_non_identity_deny_url",
            ).forEach { key -> app[key]?.let { put(key, it) } }
        }
        return FeatureContent(
            title = app.string("name") ?: "Access application",
            fields = mapOf(
                "Application ID" to appId,
                "Domain" to app.string("domain"),
                "Type" to app.string("type"),
                "Session duration" to app.string("session_duration"),
                "Launcher visible" to app.boolean("app_launcher_visible")?.toString(),
                "Auto redirect" to app.boolean("auto_redirect_to_identity")?.toString(),
                "Allowed identity providers" to app.array("allowed_idps").size.takeIf { app["allowed_idps"] is JsonArray }?.toString(),
                "Identity provider IDs" to app.array("allowed_idps").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(", ").ifBlank { null },
                "Logo URL" to app.string("logo_url"),
                "Application settings JSON" to appSettings.toString(),
                "Advanced settings JSON" to advancedSettings.toString(),
                "Short-lived CA" to when {
                    ca != null -> "Configured"
                    caWarning != null -> "Unavailable"
                    else -> "Not configured"
                },
                "Short-lived CA ID" to ca?.string("id"),
                "Short-lived CA audience" to ca?.string("aud"),
                "Short-lived CA public key" to ca?.string("public_key"),
                "Policy mode" to when {
                    policies.isEmpty() -> "None"
                    reusablePolicyWarning != null && policies.any { it.boolean("reusable") == null } -> "Unverified"
                    inlinePolicies.isNotEmpty() -> "Application specific"
                    else -> "Reusable"
                },
                "Next policy precedence" to ((policies.mapNotNull { it.int("precedence") }.maxOrNull() ?: 0) + 1).toString(),
                "Reusable policy options" to JsonArray(availableReusablePolicies.mapNotNull { policy ->
                    val id = policy.string("id") ?: return@mapNotNull null
                    buildJsonObject {
                        put("id", id)
                        put("name", policy.string("name") ?: "Reusable policy")
                    }
                }).toString(),
                "Account ID" to accountId,
            ),
            items = policies.mapNotNull { policy ->
                policyItem(policy, accountId, parentAppId = appId, reusable = isReusablePolicy(policy))
            },
            warning = listOfNotNull(caWarning, reusablePolicyWarning).joinToString(" ").ifBlank { null },
        )
    }

    private suspend fun loadShortLivedCas(accountId: String): FeatureContent {
        val cas = listAll("${accountPath(accountId)}/access/apps/ca")
        return FeatureContent(
            title = "Short-lived Access CAs",
            fields = mapOf("Account ID" to accountId, "Certificate authorities" to cas.size.toString()),
            items = cas.mapNotNull { ca ->
                val id = ca.string("id") ?: return@mapNotNull null
                val publicKey = ca.string("public_key")
                FeatureItem(
                    id = id,
                    title = "Certificate authority ${id.take(10)}",
                    subtitle = ca.string("aud")?.let { "Application · ${it.take(14)}" },
                    status = "configured",
                    fields = mapOf(
                        "CA ID" to id,
                        "Application audience" to ca.string("aud"),
                        "Public key" to publicKey?.take(72)?.let { if (publicKey.length > 72) "$it…" else it },
                    ),
                )
            },
        )
    }

    private suspend fun loadReusablePolicies(accountId: String): FeatureContent {
        val policies = listAll("${accountPath(accountId)}/access/policies")
        return FeatureContent(
            title = "Reusable Access policies",
            fields = mapOf("Account ID" to accountId, "Policies" to policies.size.toString()),
            items = policies.mapNotNull { policy -> policyItem(policy, accountId, reusable = true) },
        )
    }

    private suspend fun loadGroups(accountId: String): FeatureContent {
        val groups = listAll("${accountPath(accountId)}/access/groups")
        return FeatureContent(
            title = "Access groups",
            fields = mapOf("Account ID" to accountId, "Groups" to groups.size.toString()),
            items = groups.mapNotNull { group ->
                val id = group.string("id") ?: return@mapNotNull null
                val name = group.string("name") ?: "Unnamed group"
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = "${group.array("include").size} include · ${group.array("exclude").size} exclude · ${group.array("require").size} require",
                    status = if (group.boolean("is_default") == true) "default" else null,
                    fields = mapOf(
                        "Group ID" to id,
                        "Include rules" to group.array("include").size.toString(),
                        "Exclude rules" to group.array("exclude").size.toString(),
                        "Require rules" to group.array("require").size.toString(),
                        "Include rules JSON" to group["include"]?.toString(),
                        "Exclude rules JSON" to group["exclude"]?.toString(),
                        "Require rules JSON" to group["require"]?.toString(),
                        "Include rules input" to policyRuleEditor(group.array("include")),
                        "Exclude rules input" to policyRuleEditor(group.array("exclude")),
                        "Require rules input" to policyRuleEditor(group.array("require")),
                    ),
                )
            },
        )
    }

    private suspend fun loadIdentityProviders(accountId: String): FeatureContent {
        val providers = listAll("${accountPath(accountId)}/access/identity_providers")
        return FeatureContent(
            title = "Identity providers",
            fields = mapOf("Account ID" to accountId, "Providers" to providers.size.toString()),
            items = providers.mapNotNull { provider ->
                val id = provider.string("id") ?: return@mapNotNull null
                val name = provider.string("name") ?: provider.string("type") ?: "Identity provider"
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = provider.string("type")?.replace('_', ' ') ?: "Provider",
                    status = if (provider.boolean("read_only") == true) "read only" else "configured",
                fields = mapOf(
                    "Provider ID" to id,
                    "Type" to provider.string("type"),
                    "Read only" to provider.boolean("read_only")?.toString(),
                    "SCIM enabled" to provider.objectAt("scim_config")?.boolean("enabled")?.toString(),
                    "Feature route" to "identity-provider:$accountId:$id",
                ),
            )
        },
    )
}

private suspend fun loadIdentityProvider(accountId: String, providerId: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    requireId(providerId, "Select an identity provider")
    val provider = request("GET", "${accountPath(accountId)}/access/identity_providers/$providerId", null).resultObject()
    val scim = provider.objectAt("scim_config")
    return FeatureContent(
        title = provider.string("name") ?: "Identity provider",
        fields = mapOf(
            "Provider ID" to providerId,
            "Type" to provider.string("type")?.replace('_', ' '),
            "Read only" to provider.boolean("read_only")?.toString(),
            "SCIM enabled" to scim?.boolean("enabled")?.toString(),
            "SCIM user endpoint" to scim?.string("user_endpoint"),
            "SCIM group endpoint" to scim?.string("group_endpoint"),
            "SCIM last sync" to scim?.string("last_sync_at"),
            "Account ID" to accountId,
        ),
    )
}

private suspend fun loadAccessUsers(accountId: String): FeatureContent {
    val users = listAll("${accountPath(accountId)}/access/users")
    return FeatureContent(
        title = "Access users",
        fields = mapOf("Account ID" to accountId, "Users" to users.size.toString()),
        items = users.mapIndexedNotNull { index, user ->
            val id = user.string("id") ?: return@mapIndexedNotNull null
            val email = user.string("email") ?: "Unknown email"
            val accessSeat = user.boolean("access_seat")
            val gatewaySeat = user.boolean("gateway_seat")
            FeatureItem(
                id = id,
                title = user.string("name")?.takeIf(String::isNotBlank) ?: email,
                subtitle = email,
                status = user.string("status"),
                fields = mapOf(
                    "User ID" to id,
                    "Email" to email,
                    "Name" to user.string("name"),
                    "Seat UID" to user.string("seat_uid"),
                    "Access seat enabled" to accessSeat?.toString(),
                    "Gateway seat enabled" to gatewaySeat?.toString(),
                    "Seats" to accessSeatSummary(accessSeat, gatewaySeat),
                    "Created" to user.string("created_at"),
                    "Feature route" to "access-user:$accountId:$id",
                ),
            )
        },
    )
}

private suspend fun loadAccessUser(accountId: String, userId: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    requireId(userId, "Select an Access user")
    val path = "${accountPath(accountId)}/access/users/$userId"
    val user = request("GET", path, null).resultObject()
    val sessionResult = optionalSection { request("GET", "$path/active_sessions", null).resultArray() }
    val lastSeen = optionalSection { request("GET", "$path/last_seen_identity", null).resultObject() }
    val failedResult = optionalSection { request("GET", "$path/failed_logins", null).resultArray() }
    val sessions = sessionResult.orEmpty().mapIndexedNotNull { index, element ->
        val session = element as? JsonObject ?: return@mapIndexedNotNull null
        val metadata = session.objectAt("metadata")
        val nonce = metadata?.string("nonce") ?: session.string("id") ?: "session-$index"
        val app = metadata?.objectAt("apps")?.values?.firstOrNull() as? JsonObject
        val expiresAt = metadata?.long("expires") ?: session.long("expiration")
        val secondsUntilExpiry = expiresAt?.let { it - currentEpochMillis() / 1000L }
        val timing = when {
            secondsUntilExpiry != null && secondsUntilExpiry <= 0L -> "expired"
            secondsUntilExpiry != null -> formatDurationSeconds(secondsUntilExpiry.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                ?.let { "expires in $it" }
            metadata?.int("ttl") != null -> formatDurationSeconds(metadata.int("ttl"))?.let { "session duration $it" }
            else -> null
        }
        FeatureItem(
            id = nonce,
            title = app?.string("name") ?: session.string("name") ?: "Active session",
            subtitle = listOfNotNull(
                session.string("name"),
                timing,
            )
                .joinToString(" · ").ifBlank { null },
            status = "active",
            fields = mapOf(
                "Application hostname" to app?.string("hostname"),
                "Feature route" to "access-user-session:$accountId:$userId:$nonce",
            ),
        )
    }
    val failed = failedResult.orEmpty().mapIndexedNotNull { index, element ->
        val metadata = (element as? JsonObject)?.objectAt("metadata") ?: return@mapIndexedNotNull null
        val time = metadata.string("datetime")
        val application = metadata.string("app_name")
        FeatureItem(
            id = metadata.string("ray_id") ?: time?.let { "failed-$index-$it" } ?: "failed-login-$index",
            title = "Failed sign-in",
            subtitle = listOfNotNull(
                application,
                time?.let(::accessRequestTimeLabel),
            ).joinToString(" · ").ifBlank { null },
            status = "failed",
            fields = mapOf("Application" to application, "Attempted at" to time?.let(::accessRequestTimeLabel)),
        )
    }.sortedByDescending { it.fields["Attempted at"].orEmpty() }
    val passkeys = lastSeen?.array("passkeys").orEmpty().mapNotNull { element ->
        val passkey = element as? JsonObject ?: return@mapNotNull null
        val authenticatorId = passkey.string("id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        val lastUsed = passkey.string("last_used_at")
        FeatureItem(
            id = authenticatorId,
            title = passkey.string("name")?.takeIf(String::isNotBlank) ?: "Passkey",
            status = "passkey",
            fields = mapOf(
                "Authenticator ID" to authenticatorId,
                "Added" to passkey.string("created_at")?.let(::accessRequestTimeLabel),
                "Last used" to lastUsed?.let(::accessRequestTimeLabel),
            ),
        )
    }
    val unavailableSections = buildList {
        if (sessionResult == null) add("active sessions")
        if (failedResult == null) add("failed sign-ins")
        if (lastSeen == null) add("sign-in identity and passkeys")
    }
    val accessSeat = user.boolean("access_seat")
    val gatewaySeat = user.boolean("gateway_seat")
    return FeatureContent(
        title = user.string("name")?.takeIf(String::isNotBlank) ?: user.string("email") ?: "Access user",
        fields = mapOf(
            "User ID" to userId,
            "Email" to user.string("email"),
            "Name" to user.string("name"),
            "Created" to user.string("created_at"),
            "Seat UID" to user.string("seat_uid"),
            "Access seat enabled" to accessSeat?.toString(),
            "Gateway seat enabled" to gatewaySeat?.toString(),
            "Seats" to accessSeatSummary(accessSeat, gatewaySeat),
            "Last seen identity" to lastSeen?.string("email"),
            "Identity provider" to lastSeen?.objectAt("idp")?.string("type"),
            "Last seen IP" to lastSeen?.string("ip"),
            "Active sessions" to sessions.size.takeIf { sessionResult != null }?.toString(),
            "Failed sign-ins" to failed.size.takeIf { failedResult != null }?.toString(),
            "Passkeys" to passkeys.size.takeIf { lastSeen != null }?.toString(),
            "Account ID" to accountId,
        ),
        items = sessions + failed + passkeys,
        warning = unavailableSections.takeIf { it.isNotEmpty() }?.let {
            "Could not load ${it.joinToString()}. Check Cloudflare Access read permissions or refresh."
        },
    )
}

private suspend fun loadAccessUserSession(accountId: String, userId: String, sessionNonce: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    requireId(userId, "Select an Access user")
    requireId(sessionNonce, "Select an active session")
    val session = request(
        "GET",
        "${accountPath(accountId)}/access/users/$userId/active_sessions/${sessionNonce.encodeURLParameter()}",
        null,
    ).resultObject()
    val active = session.boolean("isActive")
    val identityProvider = session.objectAt("idp")
    return FeatureContent(
        title = session.string("email") ?: "Access session",
        fields = mapOf(
            "Status" to active?.let { if (it) "Active" else "Inactive" },
            "Identity provider" to identityProvider?.string("type"),
            "IP address" to session.string("ip"),
            "Authentication status" to session.string("auth_status"),
            "Device posture" to session.objectAt("devicePosture")?.size?.let { "$it checks" },
            "WARP device" to session.boolean("is_warp")?.let { if (it) "Yes" else "No" },
            "Gateway connection" to session.boolean("is_gateway")?.let { if (it) "Yes" else "No" },
            "Account ID" to accountId,
        ),
    )
}

private suspend fun <T> optionalSection(load: suspend () -> T): T? = try {
    load()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    null
}

private suspend fun loadAccessLogs(accountId: String): FeatureContent {
    val response = request("GET", "${accountPath(accountId)}/access/logs/access_requests?limit=100&direction=desc", null)
    val logs = response.resultArray()
    return FeatureContent(
        title = "Access requests",
        fields = mapOf("Account ID" to accountId, "Recent requests" to logs.size.toString(), "Window" to "Latest 100"),
        items = logs.mapIndexedNotNull { index, element ->
            val log = element as? JsonObject ?: return@mapIndexedNotNull null
            val email = log.string("user_email") ?: log.string("email") ?: log.objectAt("user")?.string("email") ?: "Unknown identity"
            val app = log.string("app_name") ?: log.string("app_domain") ?: log.string("app_uid")
            val time = log.string("created_at") ?: log.string("timestamp") ?: log.string("time")
            val id = log.string("ray_id") ?: log.string("id") ?: "request-$index-${time.orEmpty()}"
            val decision = log.boolean("allowed")?.let { if (it) "allowed" else "denied" } ?: log.string("action")
            FeatureItem(
                id = id,
                title = email,
                subtitle = listOfNotNull(app, time?.let(::accessRequestTimeLabel)).joinToString(" · "),
                status = decision,
                fields = mapOf(
                    "Identity" to email,
                    "Application" to app,
                    "Decision" to decision,
                    "Action" to log.string("action"),
                    "Identity provider" to log.objectAt("connection")?.string("idp"),
                    "Country" to log.string("country"),
                    "IP address" to log.string("ip_address"),
                    "Ray ID" to log.string("ray_id"),
                    "Time" to time,
                ),
            )
        },
    )
}

private suspend fun loadJitRequests(accountId: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    val entries = listAll("${accountPath(accountId)}/access/logs/jit_requests")
    val items = entries.mapIndexedNotNull { index, element ->
        val jitRequest = element as? JsonObject ?: return@mapIndexedNotNull null
        val requestId = jitRequest.string("knock_request_id")?.takeIf(String::isNotBlank)
        val requester = jitRequest.string("requester_email")?.takeIf(String::isNotBlank)
        val hostname = jitRequest.string("app_hostname")?.takeIf(String::isNotBlank)
        val status = normalizedJitStatus(jitRequest.string("status"))
        val createdAt = jitRequest.string("created_at")
        val approvers = jitRequest.array("approver_emails").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val id = requestId ?: "jit-request-${index + 1}"
        FeatureItem(
            id = id,
            title = requester ?: hostname ?: "Access request",
            subtitle = listOfNotNull(
                hostname,
                status?.lowercase()?.replaceFirstChar(Char::uppercase),
                createdAt?.let(::accessRequestTimeLabel),
            ).joinToString(" · ").ifBlank { null },
            status = status,
            fields = mapOf(
                "Request ID" to requestId,
                "Requester" to requester,
                "Application" to hostname,
                "Application audience" to jitRequest.string("app_aud"),
                "Status" to status,
                "Created" to createdAt,
                "Expires" to jitRequest.string("expires_at"),
                "Approvals received" to jitRequest.int("approvals_received")?.toString(),
                "Approvers" to approvers.joinToString(", ").takeIf(String::isNotBlank),
                "Purpose" to jitRequest.string("purpose_justification"),
                "Feature route" to requestId?.let { "access-jit-request:$accountId:$it" },
            ),
        )
    }.sortedByDescending { it.fields["Created"].orEmpty() }
    return FeatureContent(
        title = "JIT requests",
        fields = mapOf(
            "Window" to "Past 366 days",
            "Showing" to items.size.toString(),
            "Total requests" to items.size.toString(),
            "Account ID" to accountId,
        ),
        items = items,
    )
}

private suspend fun loadJitRequest(accountId: String, requestId: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    requireId(requestId, "Select an Access JIT request")
    val result = request(
        "GET",
        "${accountPath(accountId)}/access/logs/jit_requests/${requestId.encodeURLParameter()}",
        null,
    ).resultObject()
    val status = normalizedJitStatus(result.string("status"))
    val approvers = result.array("approver_emails").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    val eventEntries = result.array("events")
        .mapNotNull { it as? JsonObject }
        .sortedWith(
            compareBy<JsonObject> { it.string("timestamp").isNullOrBlank() }
                .thenBy { it.string("timestamp").orEmpty() },
        )
    val events = eventEntries.mapIndexed { index, event ->
        val eventType = event.string("type")?.replace('_', ' ')?.lowercase()
            ?.replaceFirstChar(Char::uppercase) ?: "Request event"
        val timestamp = event.string("timestamp")
        val outcome = event.string("decision_outcome")
        val succeeded = event.boolean("success")
        FeatureItem(
            id = "${timestamp ?: "event"}-$index",
            title = eventType,
            subtitle = listOfNotNull(
                event.string("actor_email"),
                outcome,
                timestamp?.let(::accessRequestTimeLabel),
            ).joinToString(" · ").ifBlank { null },
            status = outcome ?: succeeded?.let { if (it) "Success" else "Failed" },
            fields = mapOf(
                "Actor" to event.string("actor_email"),
                "Identity provider" to event.string("actor_idp"),
                "Actor ID" to event.string("actor_uuid"),
                "Outcome" to outcome,
                "Success" to succeeded?.toString(),
                "Session duration" to formatDurationSeconds(event.int("session_duration_seconds")),
                "Ray ID" to event.string("ray_id"),
                "Time" to timestamp,
            ),
        )
    }
    return FeatureContent(
        title = "JIT request",
        fields = mapOf(
            "Request ID" to (result.string("knock_request_id") ?: requestId),
            "Requester" to result.string("requester_email"),
            "Application" to result.string("app_hostname"),
            "Application audience" to result.string("app_aud"),
            "Status" to status,
            "Created" to result.string("created_at"),
            "Expires" to result.string("expires_at"),
            "Approvals received" to result.int("approvals_received")?.toString(),
            "Approvers" to approvers.joinToString(", ").takeIf(String::isNotBlank),
            "Purpose" to result.string("purpose_justification"),
            "Events" to events.size.toString(),
            "Account ID" to accountId,
        ),
        items = events,
    )
}

private fun normalizedJitStatus(value: String?): String? = when (value?.uppercase()) {
    "SPENT" -> "APPROVED"
    null -> null
    else -> value.uppercase()
}

private fun accessRequestTimeLabel(value: String): String {
    val separator = value.indexOf('T')
    if (separator != 10 || value.length < separator + 6) return value

    val offsetStart = maxOf(value.lastIndexOf('+'), value.lastIndexOf('-')).takeIf { it > separator }
    val zone = when {
        value.endsWith('Z', ignoreCase = true) -> " UTC"
        offsetStart != null -> " ${value.substring(offsetStart)}"
        else -> ""
    }
    return "${value.substring(0, separator)} ${value.substring(separator + 1, separator + 6)}$zone"
}

private suspend fun loadScimResources(accountId: String, providerId: String, resource: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    requireId(providerId, "Select an identity provider")
    require(resource in setOf("users", "groups")) { "Unsupported SCIM resource" }
    val resources = listAll("${accountPath(accountId)}/access/identity_providers/$providerId/scim/$resource")
    return FeatureContent(
        title = "SCIM ${resource.replaceFirstChar { it.uppercase() }}",
        fields = mapOf("Identity provider" to providerId, "Resources" to resources.size.toString(), "Account ID" to accountId),
        items = resources.mapNotNull { entry ->
            val id = entry.string("id") ?: return@mapNotNull null
            val displayName = entry.string("displayName") ?: entry.string("name")
                ?: entry.objectAt("name")?.string("formatted") ?: entry.string("userName")
                ?: entry.string("externalId") ?: id
            val email = entry.array("emails").firstOrNull().let { (it as? JsonObject)?.string("value") }
                ?: entry.string("userName")
            FeatureItem(
                id = id,
                title = displayName,
                subtitle = email?.takeIf { it != displayName } ?: entry.string("externalId"),
                status = entry.string("active") ?: entry.string("type"),
                fields = mapOf(
                    "SCIM resource ID" to id,
                    "Email" to email,
                    "External ID" to entry.string("externalId"),
                    "Active" to entry.string("active"),
                    "Identity provider" to providerId,
                    "Resource type" to resource,
                ),
            )
        },
    )
}

private suspend fun loadScimLogs(accountId: String, providerId: String): FeatureContent {
    requireId(accountId, "Select a valid Cloudflare account")
    requireId(providerId, "Select an identity provider")
    val logs = request(
        "GET",
        "${accountPath(accountId)}/access/logs/scim/updates?limit=100&direction=desc&idp_id=$providerId",
        null,
    ).resultArray()
    return FeatureContent(
        title = "SCIM sync activity",
        fields = mapOf("Identity provider" to providerId, "Recent updates" to logs.size.toString(), "Window" to "Latest 100"),
        items = logs.mapIndexedNotNull { index, element ->
            val log = element as? JsonObject ?: return@mapIndexedNotNull null
            val id = log.string("id") ?: "scim-update-$index-${log.string("logged_at").orEmpty()}"
            val resourceType = log.string("resource_type") ?: "SCIM update"
            val user = log.string("resource_user_email")
            val group = log.string("resource_group_name")
            val resourceName = user ?: group ?: log.string("idp_resource_id")
            FeatureItem(
                id = id,
                title = resourceName ?: resourceType,
                subtitle = listOfNotNull(log.string("request_method"), resourceType, log.string("status"), log.string("logged_at"))
                    .joinToString(" · "),
                status = log.string("status"),
                fields = mapOf(
                    "Resource type" to resourceType,
                    "User" to user,
                    "Group" to group,
                    "Method" to log.string("request_method"),
                    "Status" to log.string("status"),
                    "Cloudflare resource ID" to log.string("cf_resource_id"),
                    "Identity provider resource ID" to log.string("idp_resource_id"),
                    "Time" to log.string("logged_at"),
                ),
            )
        },
    )
}

    private suspend fun loadServiceTokens(accountId: String): FeatureContent {
        val tokens = listAll("${accountPath(accountId)}/access/service_tokens")
        return FeatureContent(
            title = "Service tokens",
            fields = mapOf(
                "Account ID" to accountId,
                "Tokens" to tokens.size.toString(),
            ),
            items = tokens.mapNotNull { token ->
                val id = token.string("id") ?: return@mapNotNull null
                val name = token.string("name") ?: "Service token"
                val enabled = token.boolean("enabled")
                val leakReportedAt = token.string("leak_reported_at")
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = token.string("expires_at")?.let { "Expires · $it" }
                        ?: token.string("duration")?.let { "Lifetime · $it" },
                    status = when {
                        !leakReportedAt.isNullOrBlank() -> "leaked"
                        enabled == false -> "disabled"
                        enabled == true -> "active"
                        else -> "unknown"
                    },
                    fields = mapOf(
                        "Token ID" to id,
                        "Client ID" to token.string("client_id"),
                        "Duration" to token.string("duration"),
                        "Expires" to token.string("expires_at"),
                        "Last seen" to token.string("last_seen_at"),
                        "Enabled" to enabled?.toString(),
                        "Leak reported" to leakReportedAt,
                        "Leak reporter" to token.string("leak_reporter"),
                        "Leak report" to token.string("leak_report_url"),
                    ),
                )
            },
        )
    }

    private suspend fun loadPostureRules(accountId: String): FeatureContent {
        val rules = listAll("${accountPath(accountId)}/devices/posture")
        return FeatureContent(
            title = "Device posture rules",
            fields = mapOf("Account ID" to accountId, "Rules" to rules.size.toString()),
            items = rules.mapNotNull { rule ->
                val id = rule.string("id") ?: return@mapNotNull null
                val name = rule.string("name") ?: "Posture rule"
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = rule.string("type")?.replace('_', ' ') ?: "Device check",
                    status = rule.string("type"),
                    fields = mapOf(
                        "Rule ID" to id,
                        "Type" to rule.string("type"),
                        "Description" to rule.string("description"),
                    "Expiration" to rule.string("expiration"),
                    "Input JSON" to rule["input"]?.toString(),
                    "Match JSON" to rule["match"]?.toString(),
                    ),
                )
            },
        )
    }

    private suspend fun loadPostureIntegrations(accountId: String): FeatureContent {
        val integrations = listAll("${accountPath(accountId)}/devices/posture/integration")
        return FeatureContent(
            title = "Posture integrations",
            fields = mapOf("Account ID" to accountId, "Integrations" to integrations.size.toString()),
            items = integrations.mapNotNull { integration ->
                val id = integration.string("id") ?: return@mapNotNull null
                val name = integration.string("name") ?: "Posture integration"
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = integration.string("type")?.replace('_', ' ') ?: "Endpoint provider",
                    status = integration.string("type"),
                    fields = mapOf(
                        "Integration ID" to id,
                        "Type" to integration.string("type"),
                        "Interval" to integration.string("interval"),
                    ),
                )
            },
        )
    }

    private suspend fun loadWarpDevices(accountId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val devices = listAllCursor("${accountPath(accountId)}/devices/physical-devices")
        val activeRegistrations = devices.sumOf { it.int("active_registrations") ?: 0 }
        return FeatureContent(
            title = "WARP devices",
            fields = mapOf(
                "Account ID" to accountId,
                "Devices" to devices.size.toString(),
                "Active registrations" to activeRegistrations.toString(),
            ),
            items = devices.mapNotNull { device -> warpDeviceItem(device, accountId, includeRoute = true) },
        )
    }

    private suspend fun loadWarpDevice(accountId: String, deviceId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        requireId(deviceId, "Select a WARP device")
        val device = request(
            "GET",
            "${accountPath(accountId)}/devices/physical-devices/${deviceId.encodeURLParameter()}",
            null,
        ).resultObject()
        return FeatureContent(
            title = device.string("name") ?: "WARP device",
            fields = warpDeviceFields(device, includeRoute = false) + ("Account ID" to accountId),
        )
    }

    private suspend fun loadWarpRegistrations(accountId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val registrations = listAllCursor("${accountPath(accountId)}/devices/registrations")
        val active = registrations.count { warpRegistrationStatus(it) == "active" }
        return FeatureContent(
            title = "WARP registrations",
            fields = mapOf(
                "Account ID" to accountId,
                "Registrations" to registrations.size.toString(),
                "Active" to active.toString(),
                "Inactive" to (registrations.size - active).toString(),
            ),
            items = registrations.mapNotNull { registration -> warpRegistrationItem(registration, accountId) },
        )
    }

    private suspend fun loadWarpRegistration(accountId: String, registrationId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        requireId(registrationId, "Select a WARP registration")
        val registration = request(
            "GET",
            "${accountPath(accountId)}/devices/registrations/${registrationId.encodeURLParameter()}",
            null,
        ).resultObject()
        val device = registration.objectAt("device")
        val user = registration.objectAt("user")
        val deviceName = device?.string("name")
        return FeatureContent(
            title = deviceName ?: user?.string("email") ?: "WARP registration",
            fields = warpRegistrationFields(registration) + ("Account ID" to accountId),
        )
    }

    private suspend fun loadWarpDeviceProfiles(accountId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val account = accountPath(accountId)
        val profiles = request("GET", "$account/devices/policies?profile_type=warp", null).resultArray()
            .mapNotNull { it as? JsonObject }
        val defaultProfile = request("GET", "$account/devices/policy", null).resultObject()
        val items = listOfNotNull(warpDeviceProfileItem(defaultProfile, accountId, isDefault = true)) +
            profiles.mapNotNull { warpDeviceProfileItem(it, accountId, isDefault = false) }
        return FeatureContent(
            title = "Device settings profiles",
            fields = mapOf(
                "Account ID" to accountId,
                "Profiles" to items.size.toString(),
                "Custom profiles" to profiles.size.toString(),
                "Default profile" to (if (defaultProfile.boolean("default") == true) "Enabled" else "Available"),
            ),
            items = items,
        )
    }

    private suspend fun loadWarpDeviceProfile(accountId: String, profileId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val id = requireWarpProfileId(profileId)
        val account = accountPath(accountId)
        val isDefault = id == DEFAULT_WARP_PROFILE_ID
        val profile = request(
            "GET",
            if (isDefault) "$account/devices/policy" else "$account/devices/policy/${id.encodeURLParameter()}",
            null,
        ).resultObject()
        val exclude = request("GET", warpSplitTunnelPath(account, id, "exclude"), null).resultArray()
            .mapNotNull { it as? JsonObject }.map(::warpSplitTunnelEntry)
        val include = request("GET", warpSplitTunnelPath(account, id, "include"), null).resultArray()
            .mapNotNull { it as? JsonObject }.map(::warpSplitTunnelEntry)
        val fallbackDomains = request("GET", warpFallbackDomainsPath(account, id), null).resultArray()
            .mapNotNull { it as? JsonObject }.map(::warpFallbackDomainEntry)
        val fields = warpDeviceProfileFields(profile, id, isDefault) + mapOf(
            "Account ID" to accountId,
            "Split tunnel mode" to if (include.isNotEmpty()) "Include selected routes" else "Exclude selected routes",
            "Excluded routes" to exclude.size.toString(),
            "Included routes" to include.size.toString(),
            "Fallback domains" to fallbackDomains.size.toString(),
        )
        val splitTunnelItems = listOf(
            FeatureItem(
                "exclude",
                "Split tunnel exclusions",
                "${exclude.size} route${if (exclude.size == 1) "" else "s"} excluded from WARP",
                fields = mapOf("Feature route" to "warp-split-tunnel:$accountId:$id:exclude"),
            ),
            FeatureItem(
                "include",
                "Split tunnel inclusions",
                "${include.size} route${if (include.size == 1) "" else "s"} sent through WARP",
                fields = mapOf("Feature route" to "warp-split-tunnel:$accountId:$id:include"),
            ),
            FeatureItem(
                "fallback-domains",
                "Local domain fallback",
                "${fallbackDomains.size} domain${if (fallbackDomains.size == 1) "" else "s"} resolved locally",
                fields = mapOf("Feature route" to "warp-fallback-domains:$accountId:$id"),
            ),
        )
        return FeatureContent(
            title = profile.string("name") ?: "Default WARP profile",
            fields = fields,
            items = splitTunnelItems,
        )
    }

    private suspend fun loadWarpSplitTunnel(accountId: String, profileId: String, routeType: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val id = requireWarpProfileId(profileId)
        require(routeType in WARP_SPLIT_TUNNEL_TYPES) { "Select split tunnel inclusions or exclusions" }
        val account = accountPath(accountId)
        val entries = request("GET", warpSplitTunnelPath(account, id, routeType), null).resultArray()
            .mapNotNull { it as? JsonObject }.map(::warpSplitTunnelEntry)
        val isInclude = routeType == "include"
        val routeLabel = if (isInclude) "inclusions" else "exclusions"
        return FeatureContent(
            title = "Split tunnel $routeLabel",
            fields = mapOf(
                "Account ID" to accountId,
                "Profile ID" to id,
                "Routes" to entries.size.toString(),
                "Routing behavior" to if (isInclude) "Only listed routes use WARP" else "Listed routes bypass WARP",
                "Edit payload JSON" to JsonArray(entries).toString(),
            ),
            items = entries.mapIndexed { index, entry ->
                val host = entry.string("host")
                val address = entry.string("address")
                val description = entry.string("description")
                FeatureItem(
                    id = host ?: address ?: "route-${index + 1}",
                    title = host ?: address ?: "Split tunnel route ${index + 1}",
                    subtitle = description ?: if (host != null) "Domain route" else "IP range",
                    status = if (isInclude) "included" else "excluded",
                    fields = mapOfNotNull(
                        "Host" to host,
                        "Address" to address,
                        "Description" to description,
                    ),
                )
            },
        )
    }

    private suspend fun loadWarpFallbackDomains(accountId: String, profileId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        val id = requireWarpProfileId(profileId)
        val entries = request("GET", warpFallbackDomainsPath(accountPath(accountId), id), null).resultArray()
            .mapNotNull { it as? JsonObject }.map(::warpFallbackDomainEntry)
        return FeatureContent(
            title = "Local domain fallback",
            fields = mapOf(
                "Account ID" to accountId,
                "Profile ID" to id,
                "Domains" to entries.size.toString(),
                "Behavior" to "Matching domains bypass Gateway DNS and use the listed local DNS servers.",
                "Edit payload JSON" to JsonArray(entries).toString(),
            ),
            items = entries.mapIndexed { index, entry ->
                val suffix = entry.string("suffix") ?: "Fallback domain ${index + 1}"
                val dnsServers = entry.array("dns_server").mapNotNull { it.stringValue() }
                FeatureItem(
                    id = "$suffix-$index",
                    title = suffix,
                    subtitle = entry.string("description") ?: if (dnsServers.isEmpty()) "Use the device's default local DNS" else "${dnsServers.size} local DNS server${if (dnsServers.size == 1) "" else "s"}",
                    fields = mapOfNotNull(
                        "Suffix" to entry.string("suffix"),
                        "DNS servers" to dnsServers.takeIf { it.isNotEmpty() }?.joinToString(),
                        "Description" to entry.string("description"),
                    ),
                )
            },
        )
    }

    private fun warpDeviceProfileItem(profile: JsonObject, accountId: String, isDefault: Boolean): FeatureItem? {
        val id = if (isDefault) DEFAULT_WARP_PROFILE_ID else profile.firstString(listOf("policy_id", "id")) ?: return null
        val title = profile.string("name") ?: "Default WARP profile"
        val profileType = profile.string("profile_type") ?: "warp"
        val precedence = profile["precedence"]?.displayText()
        val subtitle = if (isDefault) "Default WARP client settings" else listOfNotNull(
            profileType,
            precedence?.let { "precedence $it" },
            profile.boolean("enabled")?.let { if (it) "enabled" else "disabled" },
        ).joinToString(" · ")
        return FeatureItem(
            id = id,
            title = title,
            subtitle = subtitle,
            status = if (isDefault) "default" else if (profile.boolean("enabled") == false) "disabled" else "enabled",
            fields = warpDeviceProfileFields(profile, id, isDefault) + mapOf(
                "Feature route" to "warp-device-profile:$accountId:$id",
            ),
        )
    }

    private fun warpDeviceProfileFields(profile: JsonObject, profileId: String, isDefault: Boolean): Map<String, String?> =
        mapOfNotNull(
            "Profile ID" to profileId,
            "Name" to (profile.string("name") ?: if (isDefault) "Default WARP profile" else null),
            "Profile type" to (profile.string("profile_type") ?: "warp"),
            "Default" to (if (isDefault) "true" else profile.boolean("default")?.toString()),
            "Enabled" to profile.boolean("enabled")?.toString(),
            "Precedence" to profile["precedence"]?.displayText(),
            "Match expression" to profile.string("match"),
            "Description" to profile.string("description"),
            "Tunnel protocol" to profile.string("tunnel_protocol"),
            "Auto connect" to profile.boolean("auto_connect")?.toString(),
            "Allow mode switch" to profile.boolean("allow_mode_switch")?.toString(),
            "Allow updates" to profile.boolean("allow_updates")?.toString(),
            "Allowed to leave" to profile.boolean("allowed_to_leave")?.toString(),
            "Switch locked" to profile.boolean("switch_locked")?.toString(),
            "Disable auto fallback" to profile.boolean("disable_auto_fallback")?.toString(),
            "Exclude office IPs" to profile.boolean("exclude_office_ips")?.toString(),
            "DNS search suffixes" to profile["dns_search_suffixes"]?.displayText(),
            "Support URL" to profile.string("support_url"),
            "Edit payload JSON" to warpDeviceProfileEditablePayload(profile, isDefault).toString(),
        )

    private fun warpDeviceProfileEditablePayload(profile: JsonObject, isDefault: Boolean): JsonObject {
        val fields = if (isDefault) DEFAULT_WARP_PROFILE_UPDATE_FIELDS else CUSTOM_WARP_PROFILE_UPDATE_FIELDS
        return JsonObject(profile.filterKeys { it in fields })
    }

    private fun warpSplitTunnelPath(account: String, profileId: String, routeType: String): String {
        val suffix = if (profileId == DEFAULT_WARP_PROFILE_ID) {
            "$account/devices/policy/$routeType"
        } else {
            "$account/devices/policy/${profileId.encodeURLParameter()}/$routeType"
        }
        return suffix
    }

    private fun warpFallbackDomainsPath(account: String, profileId: String): String = if (profileId == DEFAULT_WARP_PROFILE_ID) {
        "$account/devices/policy/fallback_domains"
    } else {
        "$account/devices/policy/${profileId.encodeURLParameter()}/fallback_domains"
    }

    private fun warpSplitTunnelEntry(entry: JsonObject): JsonObject = JsonObject(
        entry.filterKeys { it in WARP_SPLIT_TUNNEL_ENTRY_FIELDS },
    )

    private fun warpFallbackDomainEntry(entry: JsonObject): JsonObject = JsonObject(
        entry.filterKeys { it in WARP_FALLBACK_DOMAIN_FIELDS },
    )

    private fun requireWarpProfileId(value: String?): String {
        require(!value.isNullOrBlank()) { "Select a WARP device settings profile" }
        if (value == DEFAULT_WARP_PROFILE_ID) return value
        return requireId(value, "Select a valid WARP device settings profile")
    }

    private fun warpDeviceItem(device: JsonObject, accountId: String, includeRoute: Boolean): FeatureItem? {
        val id = device.string("id") ?: return null
        val fields = warpDeviceFields(device, includeRoute = includeRoute, accountId = accountId, deviceId = id)
        val platform = device.string("device_type")?.replaceFirstChar { it.uppercase() }
        val model = device.string("model")
        val version = device.string("client_version")?.let { "WARP $it" }
        return FeatureItem(
            id = id,
            title = device.string("name") ?: "WARP device",
            subtitle = listOfNotNull(platform, model, version).joinToString(" · ").ifBlank { "Cloudflare WARP device" },
            status = if ((device.int("active_registrations") ?: 0) > 0) "active" else "inactive",
            fields = fields,
        )
    }

    private fun warpDeviceFields(
        device: JsonObject,
        includeRoute: Boolean,
        accountId: String? = null,
        deviceId: String? = device.string("id"),
    ): Map<String, String?> {
        val tags = device.objectAt("tags") ?: JsonObject(emptyMap())
        val user = device.objectAt("last_seen_user")
        val registration = device.objectAt("last_seen_registration")
        val profile = registration?.objectAt("policy")
        val tagSummary = tags.entries.sortedBy { it.key.lowercase() }.joinToString(" · ") { (key, value) ->
            "$key=${(value as? JsonPrimitive)?.contentOrNull ?: value.toString()}"
        }.ifBlank { "None" }
        val osVersion = listOfNotNull(
            device.string("os_version"),
            device.string("os_version_extra")?.takeIf(String::isNotBlank),
        ).joinToString(" · ").ifBlank { null }
        val fields = mapOf(
            "Device ID" to deviceId,
            "Platform" to device.string("device_type"),
            "Client version" to device.string("client_version"),
            "OS version" to osVersion,
            "Manufacturer" to device.string("manufacturer"),
            "Model" to device.string("model"),
            "Serial number" to device.string("serial_number"),
            "MAC address" to device.string("mac_address"),
            "Hardware ID" to device.string("hardware_id"),
            "Last seen" to device.string("last_seen_at"),
            "Last seen user" to (user?.string("email") ?: user?.string("name")),
            "Last used profile" to profile?.string("name"),
            "Active registrations" to device.int("active_registrations")?.toString(),
            "Tags" to tagSummary,
            "Created" to device.string("created_at"),
            "Updated" to device.string("updated_at"),
            "Edit payload JSON" to tags.toString(),
        )
        return if (includeRoute && !accountId.isNullOrBlank() && !deviceId.isNullOrBlank()) {
            fields + ("Feature route" to "warp-device:$accountId:$deviceId")
        } else fields
    }

    private fun warpRegistrationItem(registration: JsonObject, accountId: String): FeatureItem? {
        val id = registration.string("id") ?: return null
        val device = registration.objectAt("device")
        val user = registration.objectAt("user")
        val deviceName = device?.string("name")
        val email = user?.string("email")
        val registrationType = registration.string("registration_type")?.replace('_', ' ')
        return FeatureItem(
            id = id,
            title = deviceName ?: email ?: "WARP registration",
            subtitle = listOfNotNull(email, registrationType).joinToString(" · ").ifBlank { registrationType ?: "WARP client" },
            status = warpRegistrationStatus(registration),
            fields = warpRegistrationFields(registration) + mapOf("Feature route" to "warp-registration:$accountId:$id"),
        )
    }

    private fun warpRegistrationFields(registration: JsonObject): Map<String, String?> {
        val device = registration.objectAt("device")
        val user = registration.objectAt("user")
        val policy = registration.objectAt("policy")
        return mapOf(
            "Registration ID" to registration.string("id"),
            "Status" to warpRegistrationStatus(registration),
            "Registration type" to registration.string("registration_type")?.replace('_', ' '),
            "Device" to device?.string("name"),
            "Device ID" to device?.string("id"),
            "Client version" to device?.string("client_version"),
            "User" to (user?.string("email") ?: user?.string("name")),
            "Profile" to policy?.string("name"),
            "Tunnel type" to registration.string("tunnel_type"),
            "Key type" to registration.string("key_type"),
            "Virtual IPv4" to registration.string("virtual_ipv4"),
            "Virtual IPv6" to registration.string("virtual_ipv6"),
            "Last seen" to registration.string("last_seen_at"),
            "Created" to registration.string("created_at"),
            "Updated" to registration.string("updated_at"),
            "Revoked at" to registration.string("revoked_at"),
            "Deleted at" to registration.string("deleted_at"),
        )
    }

    private fun warpRegistrationStatus(registration: JsonObject): String = when {
        !registration.string("deleted_at").isNullOrBlank() -> "deleted"
        !registration.string("revoked_at").isNullOrBlank() -> "revoked"
        else -> "active"
    }

    private suspend fun loadOrganization(accountId: String): FeatureContent {
        val organization = request("GET", "${accountPath(accountId)}/access/organizations", null).resultObject()
        var aaguidWarning: String? = null
        val aaguids = try {
            val response = request("GET", "${accountPath(accountId)}/access/authenticator_device_aaguids", null)
            val result = response["result"] as? JsonArray
                ?: throw IllegalArgumentException("Cloudflare returned invalid authenticator choices")
            result.mapNotNull { element ->
                val device = element as? JsonObject ?: return@mapNotNull null
                val id = device.string("aaguid")?.trim()?.lowercase()?.takeIf(String::isNotEmpty)
                    ?: return@mapNotNull null
                try {
                    CloudflareOrganizationSettingsValidation.validateAaguid(id)
                } catch (_: IllegalArgumentException) {
                    return@mapNotNull null
                }
                buildJsonObject {
                    put("aaguid", id)
                    put("name", device.string("name")?.takeIf(String::isNotBlank) ?: "Security key")
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            aaguidWarning = "Supported FIDO2 devices could not be loaded. You can enter an AAGUID manually."
            emptyList()
        }
        return FeatureContent(
            title = "Zero Trust organization",
            fields = organizationFields(organization) + mapOf(
                "Account ID" to accountId,
                "Supported FIDO2 AAGUID options" to JsonArray(aaguids).toString(),
            ),
            warning = aaguidWarning,
        )
    }

    private suspend fun loadOrganizationDoh(accountId: String): FeatureContent {
        val settings = request("GET", "${accountPath(accountId)}/access/organizations/doh", null).resultObject()
        val editable = settings.filterKeys { it in setOf("doh_jwt_duration", "service_token_id") }
        return FeatureContent(
            title = "Organization DNS over HTTPS",
            fields = settings.fieldsForDisplay() + mapOf(
                "Edit payload JSON" to JsonObject(editable).toString(),
                "Account ID" to accountId,
            ),
        )
    }

    private suspend fun loadOrganizationTrustSettings(accountId: String): FeatureContent {
        val settings = request("GET", "${accountPath(accountId)}/access/organizations/trust_settings", null).resultObject()
        return FeatureContent(
            title = "Access trust settings",
            fields = settings.fieldsForDisplay() + mapOf(
                "Edit payload JSON" to settings.editablePayload().toString(),
                "Account ID" to accountId,
            ),
        )
    }

    private suspend fun loadGatewaySshSettings(accountId: String): FeatureContent {
        val settings = request("GET", "${accountPath(accountId)}/gateway/audit_ssh_settings", null).resultObject()
        return FeatureContent(
            title = "Gateway SSH audit settings",
            fields = settings.fieldsForDisplay() + mapOf(
                "Edit payload JSON" to settings.editablePayload().toString(),
                "Account ID" to accountId,
            ),
        )
    }

    private suspend fun loadGatewayRules(accountId: String): FeatureContent {
        val rules = listAll("${accountPath(accountId)}/gateway/rules")
        return FeatureContent(
            title = "Gateway policies",
            fields = mapOf("Account ID" to accountId, "Policies" to rules.size.toString()),
            items = rules.mapNotNull { rule ->
                val id = rule.string("id") ?: return@mapNotNull null
                val name = rule.string("name") ?: "Gateway rule"
                val expiration = rule["expiration"] as? JsonObject
                val expiresAt = expiration?.string("expires_at")
                val defaultDuration = expiration?.string("duration")
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = listOfNotNull(
                        rule.string("filters")?.let { "$it traffic" },
                        rule.string("action"),
                        expiresAt?.let { "expires ${accessRequestTimeLabel(it)}" },
                    )
                        .joinToString(" · ").ifBlank { rule.string("traffic") ?: "Gateway rule" },
                    status = if (rule.boolean("enabled") == false) "disabled" else rule.string("action"),
                    fields = mapOf(
                        "Rule ID" to id,
                        "Action" to rule.string("action"),
                        "Traffic" to rule.string("traffic"),
                        "Enabled" to rule.boolean("enabled")?.toString(),
                        "Precedence" to rule.int("precedence")?.toString(),
                        "Expires at" to expiresAt,
                        "Default duration" to defaultDuration,
                        "Has default expiration" to (expiresAt?.isNotBlank() == true && defaultDuration?.isNotBlank() == true).toString(),
                    ),
                )
            },
        )
    }

    private suspend fun loadGatewayLists(accountId: String): FeatureContent {
        val lists = listAll("${accountPath(accountId)}/gateway/lists")
        return FeatureContent(
            title = "Gateway lists",
            fields = mapOf("Account ID" to accountId, "Lists" to lists.size.toString()),
            items = lists.mapNotNull { list ->
                val id = list.string("id") ?: return@mapNotNull null
                val name = list.string("name") ?: "Gateway list"
                val type = list.string("type")
                val count = list.int("count") ?: list.array("items").size
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = "$count entries",
                    status = type,
                    fields = mapOf(
                        "Description" to list.string("description"),
                        "Feature route" to "gateway-list:$accountId:$id",
                    ),
                )
            },
        )
    }

    private suspend fun loadGatewayList(accountId: String, listId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        requireId(listId, "Select a Gateway list")
        val path = "${accountPath(accountId)}/gateway/lists/$listId"
        val list = request("GET", path, null).resultObject()
        val entries = listAll("$path/items")
        val name = list.string("name") ?: "Gateway list"
        val type = list.string("type")
        return FeatureContent(
            title = name,
            fields = mapOf(
                "List ID" to listId,
                "Type" to type,
                "Entries" to (list.int("count") ?: entries.size).toString(),
                "Description" to list.string("description"),
                "Updated" to list.string("updated_at"),
                "Account ID" to accountId,
            ),
            items = entries.mapNotNull { entry ->
                val value = entry.string("value") ?: return@mapNotNull null
                FeatureItem(
                    id = value,
                    title = value,
                    subtitle = entry.string("description"),
                    fields = emptyMap(),
                )
            },
        )
    }

    private suspend fun loadTunnels(accountId: String): FeatureContent {
        val tunnels = listAll("${accountPath(accountId)}/cfd_tunnel")
        return FeatureContent(
            title = "Cloudflare Tunnels",
            fields = mapOf("Account ID" to accountId, "Tunnels" to tunnels.size.toString()),
            items = tunnels.mapNotNull { tunnel ->
                val id = tunnel.string("id") ?: return@mapNotNull null
                val name = tunnel.string("name") ?: "Cloudflare Tunnel"
                FeatureItem(
                    id = id,
                    title = name,
                    subtitle = tunnel.string("tun_type")?.replace('_', ' ') ?: tunnel.string("remote_config")?.let { "Remote config · $it" },
                    status = tunnel.string("status"),
                    fields = mapOf(
                        "Tunnel ID" to id,
                        "Status" to tunnel.string("status"),
                        "Connections" to tunnel.array("connections").size.takeIf { tunnel["connections"] is JsonArray }?.toString(),
                        "Feature route" to "tunnel:$accountId:$id",
                    ),
                )
            },
        )
    }

    private suspend fun loadTunnel(accountId: String, tunnelId: String): FeatureContent {
        requireId(accountId, "Select a valid Cloudflare account")
        requireId(tunnelId, "Select a Cloudflare Tunnel")
        val path = "${accountPath(accountId)}/cfd_tunnel/$tunnelId"
        val tunnel = request("GET", path, null).resultObject()
        val configResponse = request("GET", "$path/configurations", null).resultObject()
        val config = configResponse.objectAt("config") ?: configResponse
        val connectionsEnvelope = request("GET", "$path/connections", null)
        val connections = connectionsEnvelope.resultArray().mapNotNull { connection ->
            val objectValue = connection as? JsonObject ?: return@mapNotNull null
            val id = objectValue.string("id") ?: objectValue.string("colo_name") ?: "connection-${objectValue.hashCode()}"
            FeatureItem(
                id = id,
                title = objectValue.string("colo_name") ?: objectValue.string("client_id") ?: "Connector",
                subtitle = listOfNotNull(objectValue.string("origin_ip"), objectValue.string("opened_at"))
                    .joinToString(" · ").ifBlank { objectValue.string("is_pending_reconnect")?.let { "Pending reconnect · $it" } },
                status = objectValue.string("client_version") ?: "connected",
                fields = mapOf("Connector ID" to objectValue.string("id"), "Client version" to objectValue.string("client_version")),
            )
        }
        val ingress = config.array("ingress")
        return FeatureContent(
            title = tunnel.string("name") ?: "Cloudflare Tunnel",
            fields = mapOf(
                "Tunnel ID" to tunnelId,
                "Status" to tunnel.string("status"),
                "Type" to tunnel.string("tun_type"),
                "Configuration source" to tunnel.string("config_src"),
                "Ingress rules" to ingress.size.takeIf { config["ingress"] is JsonArray }?.toString(),
                "Configuration JSON" to config.toString(),
                "Account ID" to accountId,
            ),
            items = connections,
        )
    }

    private fun policyItem(policy: JsonObject, accountId: String, parentAppId: String? = null, reusable: Boolean = false): FeatureItem? {
        val id = policy.string("id") ?: return null
        val name = policy.string("name") ?: "Access policy"
        val includeCount = policy.array("include").size
        val excludeCount = policy.array("exclude").size
        val requireCount = policy.array("require").size
        val isReusable = reusable || policy.boolean("reusable") == true
        val advanced = JsonObject(policy.filterKeys { it in ACCESS_POLICY_ADVANCED_FIELDS })
        val routeType = if (reusable) "access-policies" else "access-application:$accountId:$parentAppId"
        return FeatureItem(
            id = id,
            title = name,
            subtitle = "$includeCount include · $excludeCount exclude · $requireCount require",
            status = policy.string("decision"),
            fields = mapOf(
                "Policy ID" to id,
                "Decision" to policy.string("decision"),
                "Precedence" to policy.int("precedence")?.toString(),
                "Include rules" to includeCount.toString(),
                "Exclude rules" to excludeCount.toString(),
                "Require rules" to requireCount.toString(),
                "Include rules JSON" to policy["include"]?.toString(),
                "Exclude rules JSON" to policy["exclude"]?.toString(),
                "Require rules JSON" to policy["require"]?.toString(),
                "Include rules input" to policyRuleEditor(policy.array("include")),
                "Exclude rules input" to policyRuleEditor(policy.array("exclude")),
                "Require rules input" to policyRuleEditor(policy.array("require")),
                "Advanced settings JSON" to advanced.takeUnless { it.isEmpty() }?.toString(),
                "Account ID" to accountId,
                "Parent app ID" to parentAppId,
                "Reusable" to isReusable.toString(),
                "Applications" to policy.int("app_count")?.toString(),
                "Feature route" to routeType,
            ),
        )
    }

    private fun organizationFields(value: JsonObject): Map<String, String?> {
        val mfa = value.objectAt("mfa_config")
        val piv = value.objectAt("mfa_piv_key_requirements")
        return mapOf(
            "Organization name" to value.string("name"),
            "Authentication domain" to value.string("auth_domain"),
            "Session duration" to value.string("session_duration"),
            "Warp session duration" to value.string("warp_auth_session_duration"),
            "MFA for all apps" to value.boolean("mfa_required_for_all_apps")?.toString(),
            "MFA methods" to mfa?.array("allowed_authenticators")
                ?.mapNotNull { it.stringValue() }
                ?.joinToString(", ") { organizationAuthenticatorLabel(it) }
                ?.ifBlank { "None configured" },
            "MFA requirements" to mfa?.takeIf { it.isNotEmpty() }?.let { "Configured" },
            "MFA session" to mfa?.string("session_duration"),
            "IdP MFA skip window" to mfa?.string("amr_matching_session_duration"),
            "Required FIDO2 AAGUID" to mfa?.string("required_aaguids"),
            "PIV PIN policy" to piv?.string("pin_policy")?.let(::pivPinPolicyLabel),
            "PIV FIPS device" to piv?.boolean("require_fips_device")?.let { if (it) "Required" else "Not required" },
            "PIV SSH key types" to piv?.array("ssh_key_type")
                ?.mapNotNull { it.stringValue() }
                ?.joinToString(", ") { pivSshKeyTypeLabel(it) }
                ?.ifBlank { "None configured" },
            "PIV SSH key sizes" to piv?.array("ssh_key_size")
                ?.mapNotNull { it.stringValue() }
                ?.joinToString(", "),
            "PIV touch policy" to piv?.string("touch_policy")?.let(::pivTouchPolicyLabel),
            "PIV requirements" to piv?.takeIf { it.isNotEmpty() }?.let { "Configured" },
            "Service token authentication" to value.boolean("strict_service_token_auth")?.toString(),
            "End-user app creation disabled" to value.boolean("disable_end_user_app_creation")?.toString(),
            "Unmatched requests denied" to value.boolean("deny_unmatched_requests")?.toString(),
            "UI read-only" to value.boolean("is_ui_read_only")?.toString(),
        ).filterValues { it != null }
    }

    private suspend fun createApplication(account: String, action: PanelAction): ActionReceipt {
        val payload = applicationPayload(action.parameters)
        require(payload.string("name")?.isNotBlank() == true) { "Enter an application name" }
        require(payload.string("type") in ACCESS_APP_TYPES) { "Choose a supported Access application type" }
        val result = request("POST", "$account/access/apps", payload).resultObject()
        return receipt("Access application created", result.string("id"))
    }

    private suspend fun updateApplication(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val path = "$account/access/apps/$appId"
        val current = request("GET", path, null).resultObject()
        val body = applicationPayload(action.parameters, current)
        val result = request("PUT", path, body).resultObject()
        return receipt("Access application updated", result.string("id") ?: appId)
    }

    private suspend fun updateApplicationSettings(
        account: String,
        action: PanelAction,
        replace: Boolean,
    ): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val body = settingsPayload(action)
        val supportedFields = setOf("allow_iframe", "skip_interstitial")
        require(body.isNotEmpty()) { "Enter at least one application setting" }
        require(body.keys.all { it in supportedFields }) {
            "Only allow_iframe and skip_interstitial are supported by this settings endpoint"
        }
        request(
            if (replace) "PUT" else "PATCH",
            "$account/access/apps/$appId/settings",
            body,
        )
        return receipt(if (replace) "Access application settings replaced" else "Access application settings updated", appId)
    }

    private suspend fun testApplicationPolicy(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val result = request("GET", "$account/access/apps/$appId/user_policy_checks", null).resultObject()
        val appState = result.objectAt("app_state")
        val decisions = appState?.array("policies").orEmpty().mapNotNull { element ->
            val policy = element as? JsonObject ?: return@mapNotNull null
            policy.string("decision") ?: policy.string("status")
        }.distinct()
        val status = appState?.string("status") ?: decisions.joinToString(", ").ifBlank { "complete" }
        val appName = appState?.string("name") ?: "application"
        return receipt("User policy check · $appName · $status", appId)
    }

    private suspend fun createApplicationCa(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val result = request("POST", "$account/access/apps/$appId/ca", null).resultObject()
        return receipt("Short-lived certificate authority created", result.string("id") ?: appId)
    }

    private suspend fun deleteApplicationCa(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        request("DELETE", "$account/access/apps/$appId/ca", null)
        return receipt("Short-lived certificate authority deleted", appId)
    }

    private suspend fun deleteApplication(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        request("DELETE", "$account/access/apps/$appId", null)
        return receipt("Access application deleted", appId)
    }

    private suspend fun revokeApplicationTokens(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        request("POST", "$account/access/apps/$appId/revoke_tokens", buildJsonObject {})
        return receipt("Application access tokens revoked", appId)
    }

    private suspend fun attachReusablePolicy(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val policyId = actionId(action, "policyId", "Select a reusable policy")
        val appPath = "$account/access/apps/$appId"
        val reusablePolicies = listAll("$account/access/policies")
        val reusablePolicy = reusablePolicies.firstOrNull { it.string("id") == policyId }
            ?: throw IllegalArgumentException("Select a reusable policy from this Cloudflare account")
        val reusableIds = reusablePolicies.mapNotNull { it.string("id") }.toSet()
        val existingPolicies = listAll("$appPath/policies")
        val existingIds = existingPolicies.mapNotNull { it.string("id") }
        require(existingPolicies.all { it.string("id") in reusableIds }) {
            "Reusable and application-specific policies cannot be mixed. Make each application policy reusable first."
        }
        require(policyId !in existingIds) { "This reusable policy is already attached to the application" }

        val nextPrecedence = (existingPolicies.mapNotNull { it.int("precedence") }.maxOrNull() ?: 0) + 1
        val precedence = action.parameters.string("precedence")?.trim()?.takeIf(String::isNotBlank)?.let { raw ->
            raw.toIntOrNull() ?: throw IllegalArgumentException("Precedence must be a whole number")
        } ?: nextPrecedence
        require(existingPolicies.none { it.int("precedence") == precedence }) {
            "Choose an unused precedence value for this application"
        }

        val current = request("GET", appPath, null).resultObject()
        val appAccountId = account.removePrefix("accounts/")
        val links = existingPolicies.mapIndexed { index, policy ->
            val id = policy.string("id") ?: throw IllegalArgumentException("Cloudflare returned a policy without an ID")
            val source = reusablePolicies.firstOrNull { it.string("id") == id }
            buildJsonObject {
                put("account_id", policy.string("account_id") ?: source?.string("account_id") ?: appAccountId)
                put("id", id)
                put("precedence", policy.int("precedence") ?: index + 1)
            }
        } + buildJsonObject {
            put("account_id", reusablePolicy.string("account_id") ?: appAccountId)
            put("id", policyId)
            put("precedence", precedence)
        }
        val payload = applicationPayload(action.parameters, current).toMutableMap()
        payload["policies"] = JsonArray(links.sortedBy { (it as JsonObject).int("precedence") ?: Int.MAX_VALUE })
        request("PUT", appPath, JsonObject(payload))
        return receipt("Reusable policy attached to application", policyId)
    }

    private suspend fun detachReusablePolicy(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val policyId = actionId(action, "policyId", "Select a reusable policy")
        val appPath = "$account/access/apps/$appId"
        val reusablePolicies = listAll("$account/access/policies")
        val reusableIds = reusablePolicies.mapNotNull { it.string("id") }.toSet()
        require(policyId in reusableIds) { "Select a reusable policy from this Cloudflare account" }
        val existingPolicies = listAll("$appPath/policies")
        require(existingPolicies.all { it.string("id") in reusableIds }) {
            "Reusable and application-specific policies cannot be mixed. Review the application's policy mode first."
        }
        require(existingPolicies.any { it.string("id") == policyId }) {
            "This reusable policy is not attached to the application"
        }

        val current = request("GET", appPath, null).resultObject()
        val appAccountId = account.removePrefix("accounts/")
        val links = existingPolicies.filterNot { it.string("id") == policyId }.mapIndexed { index, policy ->
            val id = policy.string("id") ?: throw IllegalArgumentException("Cloudflare returned a policy without an ID")
            val source = reusablePolicies.firstOrNull { it.string("id") == id }
            buildJsonObject {
                put("account_id", policy.string("account_id") ?: source?.string("account_id") ?: appAccountId)
                put("id", id)
                put("precedence", policy.int("precedence") ?: index + 1)
            }
        }
        val payload = applicationPayload(action.parameters, current).toMutableMap()
        payload["policies"] = JsonArray(links)
        request("PUT", appPath, JsonObject(payload))
        return receipt("Reusable policy detached from application", policyId)
    }

    private fun applicationPayload(parameters: JsonObject, current: JsonObject? = null): JsonObject {
        val base = current.orEmptyObject().toMutableMap()
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { base["name"] = JsonPrimitive(it) }
        parameters.string("domain")?.trim()?.takeIf(String::isNotBlank)?.let { base["domain"] = JsonPrimitive(it) }
        parameters.string("type")?.takeIf(String::isNotBlank)?.let { base["type"] = JsonPrimitive(it) }
        parameters.string("sessionDuration")?.trim()?.takeIf(String::isNotBlank)?.let { base["session_duration"] = JsonPrimitive(it) }
        parameters.string("allowedIdps")?.let { raw ->
            val ids = raw.split(',', '\n').map(String::trim).filter(String::isNotBlank).distinct()
            if (ids.isNotEmpty()) base["allowed_idps"] = JsonArray(ids.map(::JsonPrimitive))
        }
        listOf("appLauncherVisible" to "app_launcher_visible", "autoRedirect" to "auto_redirect_to_identity", "skipInterstitial" to "skip_interstitial").forEach { (input, field) ->
            parameters.boolean(input)?.let { base[field] = JsonPrimitive(it) }
        }
        parameters.string("logoUrl")?.trim()?.takeIf(String::isNotBlank)?.let { base["logo_url"] = JsonPrimitive(it) }
        parameters.jsonObject("advancedJson")?.forEach { (key, value) ->
            require(key in setOf("self_hosted_domains", "destinations", "oauth_configuration", "policies", "tags", "allowed_idps", "cors_headers", "custom_deny_message", "custom_deny_url", "custom_non_identity_deny_url")) {
                "Unsupported advanced application field: $key"
            }
            base[key] = value
        }
        return JsonObject(base.filterKeys { it !in setOf("id", "created_at", "updated_at", "uid", "aud") })
    }

    private suspend fun createApplicationPolicy(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val appPath = "$account/access/apps/$appId"
        val existingPolicies = listAll("$appPath/policies")
        if (existingPolicies.isNotEmpty()) {
            val reusablePolicyIds = if (existingPolicies.any { it.boolean("reusable") == null }) {
                try {
                    listAll("$account/access/policies").mapNotNull { it.string("id") }.toSet()
                } catch (_: ApiCallException) {
                    throw IllegalArgumentException("Could not verify this application's policy mode. Check Access policy permissions and refresh.")
                } catch (_: NetworkException) {
                    throw IllegalArgumentException("Could not verify this application's policy mode. Check the connection and refresh.")
                }
            } else emptySet()
            require(existingPolicies.none { it.boolean("reusable") == true || it.string("id") in reusablePolicyIds }) {
                "Reusable and application-specific policies cannot be mixed. Detach reusable policies first."
            }
        }
        val body = accessPolicyPayload(action.parameters)
        val result = request("POST", "$appPath/policies", body).resultObject()
        return receipt("Access policy created", result.string("id"))
    }

    private suspend fun updateApplicationPolicy(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val policyId = actionId(action, "policyId", "Select an Access policy")
        val path = "$account/access/apps/$appId/policies/$policyId"
        val current = request("GET", path, null).resultObject()
        val body = accessPolicyPayload(action.parameters, current)
        val result = request("PUT", path, body).resultObject()
        return receipt("Access policy updated", result.string("id") ?: policyId)
    }

    private suspend fun deleteApplicationPolicy(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val policyId = actionId(action, "policyId", "Select an Access policy")
        request("DELETE", "$account/access/apps/$appId/policies/$policyId", null)
        return receipt("Access policy deleted", policyId)
    }

    private suspend fun makePolicyReusable(account: String, action: PanelAction): ActionReceipt {
        val appId = actionId(action, "appId", "Select an Access application")
        val policyId = actionId(action, "policyId", "Select an Access policy")
        val result = request("PUT", "$account/access/apps/$appId/policies/$policyId/make_reusable", null).resultObject()
        return receipt("Access policy made reusable", result.string("id") ?: policyId)
    }

    private suspend fun createReusablePolicy(account: String, action: PanelAction): ActionReceipt {
        val body = accessPolicyPayload(action.parameters)
        val result = request("POST", "$account/access/policies", body).resultObject()
        return receipt("Reusable policy created", result.string("id"))
    }

    private suspend fun updateReusablePolicy(account: String, action: PanelAction): ActionReceipt {
        val policyId = actionId(action, "policyId", "Select a reusable policy")
        val path = "$account/access/policies/$policyId"
        val current = request("GET", path, null).resultObject()
        val result = request("PUT", path, accessPolicyPayload(action.parameters, current)).resultObject()
        return receipt("Reusable policy updated", result.string("id") ?: policyId)
    }

    private suspend fun deleteReusablePolicy(account: String, action: PanelAction): ActionReceipt {
        val policyId = actionId(action, "policyId", "Select a reusable policy")
        request("DELETE", "$account/access/policies/$policyId", null)
        return receipt("Reusable policy deleted", policyId)
    }

    private fun accessPolicyPayload(parameters: JsonObject, current: JsonObject? = null): JsonObject {
        val body = current.orEmptyObject().toMutableMap()
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { body["name"] = JsonPrimitive(it) }
        parameters.string("decision")?.takeIf(String::isNotBlank)?.let { decision ->
            require(decision in ACCESS_POLICY_DECISIONS) { "Choose a supported Access policy decision" }
            body["decision"] = JsonPrimitive(decision)
        }
        parameters.string("precedence")?.trim()?.takeIf(String::isNotBlank)?.let { value ->
            body["precedence"] = JsonPrimitive(value.toIntOrNull() ?: throw IllegalArgumentException("Precedence must be a whole number"))
        }
        parameters.string("sessionDuration")?.trim()?.takeIf(String::isNotBlank)?.let { body["session_duration"] = JsonPrimitive(it) }
        listOf(
            "includeJson" to ("include" to "Include"),
            "excludeJson" to ("exclude" to "Exclude"),
            "requireJson" to ("require" to "Require"),
        ).forEach { (input, target) ->
            val (field, label) = target
            parameters.string(input)?.let { body[field] = parsePolicyRules(it, label) }
                ?: parameters.jsonArray(input)?.let { body[field] = it }
        }
        require((body["include"] as? JsonArray)?.isNotEmpty() == true) {
            "Add at least one Include rule so Cloudflare can evaluate who matches this policy"
        }
        parameters.jsonObject("advancedJson")?.forEach { (key, value) ->
            require(key in ACCESS_POLICY_ADVANCED_FIELDS) { "Unsupported advanced policy field: $key" }
            body[key] = value
        }
        return JsonObject(body.filterKeys { it !in setOf("id", "created_at", "updated_at", "app_count", "reusable") })
    }

    private fun parsePolicyRules(raw: String, label: String): JsonArray {
        val input = raw.trim()
        if (input.isEmpty()) return JsonArray(emptyList())
        if (input.startsWith("[")) {
            val rules = try {
                json.parseToJsonElement(input) as? JsonArray
            } catch (error: SerializationException) {
                throw IllegalArgumentException("$label rules contain invalid JSON: ${error.message}")
            } ?: throw IllegalArgumentException("$label rules must be a JSON array")
            require(rules.all { element ->
                val rule = element as? JsonObject
                rule != null && rule.size == 1 && rule.values.singleOrNull() is JsonObject
            }) {
                "$label rules JSON must contain one selector object per rule, for example [{\"email\":{\"email\":\"you@example.com\"}}]"
            }
            return rules
        }

        val ruleLines = input.lineSequence().flatMap { it.split(';').asSequence() }.toList()
        val rules = ruleLines.mapIndexedNotNull { index, rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@mapIndexedNotNull null
            val separator = line.indexOf(':')
            val selector = (if (separator < 0) line else line.substring(0, separator)).trim().lowercase()
            val value = if (separator < 0) "" else line.substring(separator + 1).trim()
            fun requireValue() = require(value.isNotBlank()) {
                "$label rule on line ${index + 1} needs a value after '$selector:'"
            }
            fun requireNoValue() = require(value.isBlank()) {
                "$label rule '$selector' does not take a value"
            }
            fun nested(selectorKey: String, valueKey: String, rawValue: String) = buildJsonObject {
                put(selectorKey, buildJsonObject { put(valueKey, rawValue) })
            }

            when (selector) {
                "email" -> { requireValue(); nested("email", "email", value) }
                "domain", "email_domain" -> { requireValue(); nested("email_domain", "domain", value) }
                "group", "access_group" -> { requireValue(); nested("group", "id", value) }
                "country" -> { requireValue(); nested("geo", "country_code", value.uppercase()) }
                "ip" -> { requireValue(); nested("ip", "ip", value) }
                "email_list" -> { requireValue(); nested("email_list", "id", value) }
                "service_token" -> { requireValue(); nested("service_token", "token_id", value) }
                "device_posture" -> { requireValue(); nested("device_posture", "integration_uid", value) }
                "auth_method" -> { requireValue(); nested("auth_method", "auth_method", value) }
                "everyone" -> { requireNoValue(); buildJsonObject { put("everyone", buildJsonObject {}) } }
                "any_valid_service_token" -> { requireNoValue(); buildJsonObject { put("any_valid_service_token", buildJsonObject {}) } }
                else -> throw IllegalArgumentException(
                    "$label rule on line ${index + 1} uses unsupported selector '$selector'. Use email, domain, group, country, ip, email_list, service_token, device_posture, auth_method, everyone, or any_valid_service_token.",
                )
            }
        }.toList()
        return JsonArray(rules)
    }

    private fun policyRuleEditor(rules: List<JsonElement>): String {
        if (rules.isEmpty()) return ""
        val lines = rules.mapNotNull { element ->
            val rule = element as? JsonObject ?: return@mapNotNull null
            val selector = rule.entries.singleOrNull() ?: return@mapNotNull null
            val nested = selector.value as? JsonObject ?: return@mapNotNull null
            fun value(key: String) = nested.string(key)?.takeIf(String::isNotBlank)
            when (selector.key) {
                "email" -> value("email")?.let { "email:$it" }
                "email_domain" -> value("domain")?.let { "domain:$it" }
                "group" -> value("id")?.let { "group:$it" }
                "geo" -> value("country_code")?.let { "country:$it" }
                "ip" -> value("ip")?.let { "ip:$it" }
                "email_list" -> value("id")?.let { "email_list:$it" }
                "service_token" -> value("token_id")?.let { "service_token:$it" }
                "device_posture" -> value("integration_uid")?.let { "device_posture:$it" }
                "auth_method" -> value("auth_method")?.let { "auth_method:$it" }
                "everyone" -> if (nested.isEmpty()) "everyone" else null
                "any_valid_service_token" -> if (nested.isEmpty()) "any_valid_service_token" else null
                else -> null
            }
        }
        return if (lines.size == rules.size) lines.joinToString("; ") else JsonArray(rules).toString()
    }

    private suspend fun createGroup(account: String, action: PanelAction): ActionReceipt {
        val body = groupPayload(action.parameters)
        require(body.array("include").isNotEmpty()) { "Add at least one include rule" }
        val result = request("POST", "$account/access/groups", body).resultObject()
        return receipt("Access group created", result.string("id"))
    }

    private suspend fun updateGroup(account: String, action: PanelAction): ActionReceipt {
        val groupId = actionId(action, "groupId", "Select an Access group")
        val path = "$account/access/groups/$groupId"
        val current = request("GET", path, null).resultObject()
        val result = request("PUT", path, groupPayload(action.parameters, current)).resultObject()
        return receipt("Access group updated", result.string("id") ?: groupId)
    }

    private suspend fun deleteGroup(account: String, action: PanelAction): ActionReceipt {
        val groupId = actionId(action, "groupId", "Select an Access group")
        request("DELETE", "$account/access/groups/$groupId", null)
        return receipt("Access group deleted", groupId)
    }

    private fun groupPayload(parameters: JsonObject, current: JsonObject? = null): JsonObject {
        val body = current.orEmptyObject().toMutableMap()
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { body["name"] = JsonPrimitive(it) }
        listOf(
            Triple("includeJson", "include", "Include"),
            Triple("excludeJson", "exclude", "Exclude"),
            Triple("requireJson", "require", "Require"),
        ).forEach { (input, field, label) ->
            val rules = parameters.string(input)?.takeIf(String::isNotBlank)?.let { parsePolicyRules(it, label) }
                ?: parameters.jsonArray(input)
            rules?.let { body[field] = it }
        }
        parameters.boolean("isDefault")?.let { body["is_default"] = JsonPrimitive(it) }
        return JsonObject(body.filterKeys { it !in setOf("id", "created_at", "updated_at", "uid") })
    }

    private suspend fun createIdentityProvider(account: String, action: PanelAction): ActionReceipt {
        val body = identityProviderPayload(action.parameters)
        require(body.string("name")?.isNotBlank() == true) { "Enter an identity provider name" }
        require(body.string("type")?.isNotBlank() == true) { "Choose an identity provider type" }
        require(body.objectAt("config") != null) { "Enter the provider configuration as a JSON object" }
        val result = request("POST", "$account/access/identity_providers", body).resultObject()
        return receipt("Identity provider created", result.string("id"))
    }

    private suspend fun updateIdentityProvider(account: String, action: PanelAction): ActionReceipt {
        val providerId = actionId(action, "providerId", "Select an identity provider")
        val path = "$account/access/identity_providers/$providerId"
        val current = request("GET", path, null).resultObject()
        require(current.boolean("read_only") != true) { "This identity provider is read-only" }
        val result = request("PUT", path, identityProviderPayload(action.parameters, current)).resultObject()
        return receipt("Identity provider updated", result.string("id") ?: providerId)
    }

    private suspend fun deleteIdentityProvider(account: String, action: PanelAction): ActionReceipt {
        val providerId = actionId(action, "providerId", "Select an identity provider")
        request("DELETE", "$account/access/identity_providers/$providerId", null)
        return receipt("Identity provider deleted", providerId)
    }

    private fun identityProviderPayload(parameters: JsonObject, current: JsonObject? = null): JsonObject {
        val body = current.orEmptyObject().filterKeys { it in setOf("name", "type", "config", "scim_config") }.toMutableMap()
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { body["name"] = JsonPrimitive(it) }
        parameters.string("type")?.takeIf(String::isNotBlank)?.let { body["type"] = JsonPrimitive(it) }
        parameters.jsonObject("configJson")?.let { body["config"] = it }
        parameters.jsonObject("scimConfigJson")?.let { body["scim_config"] = it }
        return JsonObject(body)
    }

    private suspend fun createAccessUser(account: String, action: PanelAction): ActionReceipt {
        val email = action.parameters.string("email")?.trim().orEmpty()
        require(email.contains('@') && email.length <= 254) { "Enter a valid user email" }
        val body = buildJsonObject {
            put("email", email)
            action.parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { put("name", it) }
        }
        val result = request("POST", "$account/access/users", body).resultObject()
        return receipt("Access user created", result.string("id") ?: email)
    }

    private suspend fun updateAccessUser(account: String, action: PanelAction): ActionReceipt {
        val userId = actionId(action, "userId", "Select an Access user")
        val path = "$account/access/users/$userId"
        val current = request("GET", path, null).resultObject()
        val email = action.parameters.string("email")?.trim()?.takeIf(String::isNotBlank) ?: current.string("email").orEmpty()
        val name = action.parameters.string("name")?.trim()?.takeIf(String::isNotBlank) ?: current.string("name").orEmpty()
        require(email.contains('@') && email.length <= 254) { "Enter a valid user email" }
        require(name.isNotBlank()) { "Enter a user name" }
        val result = request("PUT", path, buildJsonObject {
            put("email", email)
            put("name", name)
        }).resultObject()
        return receipt("Access user updated", result.string("id") ?: userId)
    }

    private suspend fun updateAccessUserSeats(account: String, action: PanelAction): ActionReceipt {
        val seatUid = action.parameters.string("seatUid")?.trim().orEmpty()
        require(seatUid.isNotBlank() && seatUid.length <= 36) { "Select a valid Zero Trust seat" }
        val accessSeat = action.parameters.string("accessSeat")
            ?.takeIf { it == "true" || it == "false" }
            ?.toBooleanStrictOrNull()
            ?: throw IllegalArgumentException("Choose whether the Access seat is enabled")
        val gatewaySeat = action.parameters.string("gatewaySeat")
            ?.takeIf { it == "true" || it == "false" }
            ?.toBooleanStrictOrNull()
            ?: throw IllegalArgumentException("Choose whether the Gateway seat is enabled")
        request(
            "PATCH",
            "$account/access/seats",
            JsonArray(listOf(buildJsonObject {
                put("seat_uid", seatUid)
                put("access_seat", accessSeat)
                put("gateway_seat", gatewaySeat)
            })),
        )
        return receipt("Seat assignments updated", null)
    }

    private suspend fun deleteAccessUser(account: String, action: PanelAction): ActionReceipt {
        val userId = actionId(action, "userId", "Select an Access user")
        request("DELETE", "$account/access/users/$userId", null)
        return receipt("Access user deleted", userId)
    }

    private suspend fun deleteAccessUserPasskey(account: String, action: PanelAction): ActionReceipt {
        val userId = actionId(action, "userId", "Select an Access user")
        val authenticatorId = actionId(action, "authenticatorId", "Select a passkey")
        require(action.parameters.string("confirmTarget") == authenticatorId) {
            "Enter the exact passkey ID to confirm removal"
        }
        request(
            "DELETE",
            "$account/access/users/$userId/passkeys/${authenticatorId.encodeURLParameter()}",
            null,
        )
        return receipt("Passkey removed", null)
    }

    private suspend fun deleteScimResource(account: String, action: PanelAction, resource: String): ActionReceipt {
        require(resource in setOf("users", "groups")) { "Unsupported SCIM resource" }
        val providerId = actionId(action, "identityProviderId", "Select an identity provider")
        val resourceId = actionId(action, "resourceId", "Select a SCIM resource")
        request("DELETE", "$account/access/identity_providers/$providerId/scim/$resource/$resourceId", null)
        return receipt("SCIM ${resource.removeSuffix("s")} removed", resourceId)
    }

    private suspend fun createServiceToken(account: String, action: PanelAction): ActionReceipt {
        val name = action.parameters.string("name")?.trim().orEmpty()
        require(name.isNotBlank()) { "Enter a service token name" }
        val body = buildJsonObject {
            put("name", name)
            action.parameters.string("duration")?.trim()?.takeIf(String::isNotBlank)?.let { put("duration", it) }
            action.parameters.string("tags")?.let { raw ->
                val tags = raw.split(',', '\n').map(String::trim).filter(String::isNotBlank).distinct()
                if (tags.isNotEmpty()) put("tags", JsonArray(tags.map(::JsonPrimitive)))
            }
        }
        val result = request("POST", "$account/access/service_tokens", body).resultObject()
        val secret = result.string("client_secret") ?: result.string("clientSecret")
            ?: throw IllegalArgumentException("Cloudflare created the token but did not return its one-time client secret")
        return ActionReceipt(
            operationId = result.string("id"),
            message = "Service token created. Copy and store the client secret now; it will not be shown again.",
            completed = true,
            oneTimeSecret = secret,
        )
    }

    private suspend fun updateServiceToken(account: String, action: PanelAction): ActionReceipt {
        val tokenId = actionId(action, "serviceTokenId", "Select a service token")
        val current = request("GET", "$account/access/service_tokens/$tokenId", null).resultObject()
        require(current.string("leak_reported_at").isNullOrBlank() || action.parameters.boolean("enabled") != true) {
            "Rotate this leaked service token before enabling it"
        }
        val body = buildJsonObject {
            put("name", action.parameters.string("name")?.trim()?.takeIf(String::isNotBlank) ?: current.string("name").orEmpty())
            action.parameters.string("duration")?.trim()?.takeIf(String::isNotBlank)?.let { put("duration", it) }
                ?: current.string("duration")?.let { put("duration", it) }
            action.parameters.boolean("enabled")?.let { put("enabled", it) }
                ?: current.boolean("enabled")?.let { put("enabled", it) }
        }
        val result = request("PUT", "$account/access/service_tokens/$tokenId", body).resultObject()
        return receipt("Service token updated", result.string("id") ?: tokenId)
    }

    private suspend fun deleteServiceToken(account: String, action: PanelAction): ActionReceipt {
        val tokenId = actionId(action, "serviceTokenId", "Select a service token")
        request("DELETE", "$account/access/service_tokens/$tokenId", null)
        return receipt("Service token deleted", tokenId)
    }

    private suspend fun rotateServiceToken(account: String, action: PanelAction, refresh: Boolean): ActionReceipt {
        val tokenId = actionId(action, "serviceTokenId", "Select a service token")
        val path = "$account/access/service_tokens/$tokenId/${if (refresh) "refresh" else "rotate"}"
        val body = if (refresh) null else buildJsonObject {
            action.parameters.string("previousClientSecretExpiresAt")?.trim()?.takeIf(String::isNotBlank)?.let {
                require(it.matches(Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$"))) {
                    "Enter a UTC expiration such as 2026-12-09T15:00:00Z"
                }
                put("previous_client_secret_expires_at", it)
            }
        }
        val result = request("POST", path, body).resultObject()
        if (refresh) {
            return ActionReceipt(
                operationId = result.string("id") ?: tokenId,
                message = "Service token expiration extended",
                completed = true,
            )
        }
        val secret = result.string("client_secret") ?: result.string("clientSecret")
            ?: throw IllegalArgumentException("Cloudflare did not return the new one-time client secret")
        return ActionReceipt(
            operationId = result.string("id") ?: tokenId,
            message = "Service token secret rotated. Replace it in dependent clients; Cloudflare shows it once below.",
            completed = true,
            oneTimeSecret = secret,
        )
    }

    private suspend fun createPostureRule(account: String, action: PanelAction): ActionReceipt {
        val body = postureRulePayload(action.parameters)
        require(body.string("name")?.isNotBlank() == true) { "Enter a posture rule name" }
        require(body.string("type")?.isNotBlank() == true) { "Choose a posture rule type" }
        require(body.objectAt("input") != null) { "Enter the posture input as a JSON object" }
        val result = request("POST", "$account/devices/posture", body).resultObject()
        return receipt("Device posture rule created", result.string("id"))
    }

    private suspend fun updatePostureRule(account: String, action: PanelAction): ActionReceipt {
        val ruleId = actionId(action, "ruleId", "Select a posture rule")
        val path = "$account/devices/posture/$ruleId"
        val current = request("GET", path, null).resultObject()
        val result = request("PUT", path, postureRulePayload(action.parameters, current)).resultObject()
        return receipt("Device posture rule updated", result.string("id") ?: ruleId)
    }

    private suspend fun deletePostureRule(account: String, action: PanelAction): ActionReceipt {
        val ruleId = actionId(action, "ruleId", "Select a posture rule")
        request("DELETE", "$account/devices/posture/$ruleId", null)
        return receipt("Device posture rule deleted", ruleId)
    }

    private fun postureRulePayload(parameters: JsonObject, current: JsonObject? = null): JsonObject {
        val body = current.orEmptyObject().toMutableMap()
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { body["name"] = JsonPrimitive(it) }
        parameters.string("type")?.takeIf(String::isNotBlank)?.let { body["type"] = JsonPrimitive(it) }
        parameters.string("description")?.trim()?.takeIf(String::isNotBlank)?.let { body["description"] = JsonPrimitive(it) }
        parameters.jsonObject("inputJson")?.let { body["input"] = it }
        parameters.jsonArray("matchJson")?.let { body["match"] = it }
        parameters.string("expiration")?.trim()?.takeIf(String::isNotBlank)?.let { body["expiration"] = JsonPrimitive(it) }
        parameters.string("schedule")?.trim()?.takeIf(String::isNotBlank)?.let { body["schedule"] = JsonPrimitive(it) }
        return JsonObject(body.filterKeys { it !in setOf("id", "created_at", "updated_at") })
    }

    private suspend fun createPostureIntegration(account: String, action: PanelAction): ActionReceipt {
        val body = postureIntegrationPayload(action.parameters)
        require(body.string("name")?.isNotBlank() == true) { "Enter an integration name" }
        require(body.string("type")?.isNotBlank() == true) { "Choose an integration type" }
        require(body.string("interval")?.isNotBlank() == true) { "Enter an integration polling interval" }
        require(body.objectAt("config") != null) { "Enter the integration configuration as a JSON object" }
        val result = request("POST", "$account/devices/posture/integration", body).resultObject()
        return receipt("Posture integration created", result.string("id"))
    }

    private suspend fun updatePostureIntegration(account: String, action: PanelAction): ActionReceipt {
        val integrationId = actionId(action, "integrationId", "Select a posture integration")
        val path = "$account/devices/posture/integration/$integrationId"
        val current = request("GET", path, null).resultObject()
        val result = request("PATCH", path, postureIntegrationPayload(action.parameters, current)).resultObject()
        return receipt("Posture integration updated", result.string("id") ?: integrationId)
    }

    private suspend fun deletePostureIntegration(account: String, action: PanelAction): ActionReceipt {
        val integrationId = actionId(action, "integrationId", "Select a posture integration")
        request("DELETE", "$account/devices/posture/integration/$integrationId", null)
        return receipt("Posture integration deleted", integrationId)
    }

    private suspend fun updateWarpDeviceTags(account: String, action: PanelAction): ActionReceipt {
        val deviceId = actionId(action, "deviceId", "Select a WARP device")
        val rawTags = action.parameters.string("tags") ?: action.parameters.string("tagsJson")
            ?: throw IllegalArgumentException("Enter device tags, one name=value pair per line")
        val tags = parseCloudflareWarpDeviceTags(rawTags)
        val body = buildJsonObject { put("tags", tags) }
        request(
            "PATCH",
            "$account/devices/physical-devices/${deviceId.encodeURLParameter()}",
            body,
        )
        return receipt("WARP device tags updated", deviceId)
    }

    private suspend fun createWarpDeviceProfile(account: String, action: PanelAction): ActionReceipt {
        val payload = warpDeviceProfilePayload(action, creating = true, isDefault = false)
        val result = request("POST", "$account/devices/policy", payload).resultObject()
        return receipt("WARP device settings profile created", result.firstString(listOf("policy_id", "id")))
    }

    private suspend fun updateWarpDeviceProfile(account: String, action: PanelAction): ActionReceipt {
        val profileId = requireWarpProfileId(action.parameters.string("profileId"))
        val isDefault = profileId == DEFAULT_WARP_PROFILE_ID
        val path = if (isDefault) "$account/devices/policy" else "$account/devices/policy/${profileId.encodeURLParameter()}"
        val result = request("PATCH", path, warpDeviceProfilePayload(action, creating = false, isDefault = isDefault)).resultObject()
        return receipt(
            if (isDefault) "Default WARP device settings updated" else "WARP device settings profile updated",
            if (isDefault) profileId else result.firstString(listOf("policy_id", "id")) ?: profileId,
        )
    }

    private suspend fun deleteWarpDeviceProfile(account: String, action: PanelAction): ActionReceipt {
        val profileId = requireWarpProfileId(action.parameters.string("profileId"))
        require(profileId != DEFAULT_WARP_PROFILE_ID) { "The default WARP profile cannot be deleted" }
        request("DELETE", "$account/devices/policy/${profileId.encodeURLParameter()}", null)
        return receipt("WARP device settings profile deleted", profileId)
    }

    private suspend fun replaceWarpSplitTunnel(account: String, action: PanelAction): ActionReceipt {
        val profileId = requireWarpProfileId(action.parameters.string("profileId"))
        val routeType = action.parameters.string("routeType")
            ?.takeIf { it in WARP_SPLIT_TUNNEL_TYPES }
            ?: throw IllegalArgumentException("Select split tunnel inclusions or exclusions")
        val routes = action.parameters.jsonArray("routesJson")
            ?: throw IllegalArgumentException("Enter split tunnel routes as a JSON array")
        val path = warpSplitTunnelPath(account, profileId, routeType)
        request("PUT", path, warpSplitTunnelPayload(routes))
        return receipt("WARP split tunnel $routeType list replaced", profileId)
    }

    private suspend fun resetWarpSplitTunnelExclude(account: String, action: PanelAction): ActionReceipt {
        val profileId = requireWarpProfileId(action.parameters.string("profileId"))
        request("DELETE", warpSplitTunnelPath(account, profileId, "exclude"), null)
        return receipt("WARP split tunnel exclusions reset", profileId)
    }

    private suspend fun replaceWarpFallbackDomains(account: String, action: PanelAction): ActionReceipt {
        val profileId = requireWarpProfileId(action.parameters.string("profileId"))
        val domains = action.parameters.jsonArray("domainsJson")
            ?: throw IllegalArgumentException("Enter local domain fallback entries as a JSON array")
        request("PUT", warpFallbackDomainsPath(account, profileId), warpFallbackDomainsPayload(domains))
        return receipt("Local domain fallback list replaced", profileId)
    }

    private suspend fun resetWarpFallbackDomains(account: String, action: PanelAction): ActionReceipt {
        val profileId = requireWarpProfileId(action.parameters.string("profileId"))
        request("DELETE", warpFallbackDomainsPath(account, profileId), null)
        return receipt("Local domain fallback list reset to Cloudflare defaults", profileId)
    }

    private fun warpDeviceProfilePayload(action: PanelAction, creating: Boolean, isDefault: Boolean): JsonObject {
        val payload = action.parameters.jsonObject("settingsJson")
            ?: throw IllegalArgumentException("Enter device settings as a JSON object")
        val allowedFields = when {
            creating -> CREATE_WARP_PROFILE_FIELDS
            isDefault -> DEFAULT_WARP_PROFILE_UPDATE_FIELDS
            else -> CUSTOM_WARP_PROFILE_UPDATE_FIELDS
        }
        val unsupportedFields = payload.keys - allowedFields
        require(unsupportedFields.isEmpty()) {
            "Unsupported profile fields: ${unsupportedFields.sorted().joinToString() }"
        }
        val name = payload["name"] as? JsonPrimitive
        if (creating) {
            require(name?.isString == true && !name.contentOrNull.isNullOrBlank()) { "Enter a profile name" }
            require((name.contentOrNull?.length ?: 0) <= 100) { "Profile names cannot exceed 100 characters" }
        } else {
            name?.let {
                require(it.isString && !it.contentOrNull.isNullOrBlank()) { "Profile names cannot be blank" }
                require((it.contentOrNull?.length ?: 0) <= 100) { "Profile names cannot exceed 100 characters" }
            }
        }
        payload["description"]?.let {
            require((it as? JsonPrimitive)?.isString == true) { "Profile description must be text" }
            require((it as JsonPrimitive).contentOrNull.orEmpty().length <= 500) { "Profile descriptions cannot exceed 500 characters" }
        }
        payload["match"]?.let {
            require((it as? JsonPrimitive)?.isString == true) { "Profile match must be a wirefilter expression" }
            require((it as JsonPrimitive).contentOrNull.orEmpty().length <= 10_000) { "Profile match expression cannot exceed 10000 characters" }
        }
        payload["precedence"]?.let {
            val primitive = it as? JsonPrimitive
            require(primitive != null && !primitive.isString && primitive.contentOrNull?.toDoubleOrNull() != null) {
                "Profile precedence must be a number"
            }
        }
        WARP_PROFILE_BOOLEAN_FIELDS.forEach { key ->
            payload[key]?.let { require((it as? JsonPrimitive)?.booleanOrNull != null) { "$key must be true or false" } }
        }
        if (creating) {
            payload["profile_type"]?.let {
                require((it as? JsonPrimitive)?.contentOrNull == "warp") { "Only WARP device profiles are supported here" }
            }
        }
        val values = payload.toMutableMap()
        if (creating) values["profile_type"] = JsonPrimitive("warp")
        return JsonObject(values)
    }

    private fun warpSplitTunnelPayload(routes: JsonArray): JsonArray {
        require(routes.size <= 1000) { "Split tunnel lists cannot exceed 1000 entries per update" }
        return JsonArray(routes.mapIndexed { index, value ->
            val entry = value as? JsonObject ?: throw IllegalArgumentException("Route ${index + 1} must be a JSON object")
            require(entry.keys.all { it in WARP_SPLIT_TUNNEL_ENTRY_FIELDS }) { "Route ${index + 1} has an unsupported field" }
            val routeField = setOf("host", "address").singleOrNull { it in entry }
                ?: throw IllegalArgumentException("Route ${index + 1} must contain exactly one host or address")
            val routePrimitive = entry[routeField] as? JsonPrimitive
            require(routePrimitive?.isString == true) { "Route ${index + 1} $routeField must be text" }
            val routeValue = routePrimitive.contentOrNull?.trim().orEmpty()
            require(routeValue.isNotBlank()) { "Route ${index + 1} $routeField cannot be blank" }
            val host = routeValue.takeIf { routeField == "host" }
            val address = routeValue.takeIf { routeField == "address" }
            val descriptionValue = entry["description"]
            val description = when {
                descriptionValue == null || descriptionValue === JsonNull -> null
                (descriptionValue as? JsonPrimitive)?.isString == true -> (descriptionValue as JsonPrimitive).contentOrNull
                else -> throw IllegalArgumentException("Route ${index + 1} description must be text")
            }
            require(description == null || description.length <= 100) { "Route descriptions cannot exceed 100 characters" }
            buildJsonObject {
                host?.let { put("host", it) }
                address?.let { put("address", it) }
                description?.let { put("description", it) }
            }
        })
    }

    private fun warpFallbackDomainsPayload(domains: JsonArray): JsonArray {
        require(domains.size <= 1000) { "Local domain fallback lists cannot exceed 1000 entries per update" }
        return JsonArray(domains.mapIndexed { index, value ->
            val entry = value as? JsonObject ?: throw IllegalArgumentException("Fallback domain ${index + 1} must be a JSON object")
            require(entry.keys.all { it in WARP_FALLBACK_DOMAIN_FIELDS }) {
                "Fallback domain ${index + 1} has an unsupported field"
            }
            val suffixPrimitive = entry["suffix"] as? JsonPrimitive
            require(suffixPrimitive?.isString == true) { "Fallback domain ${index + 1} needs a text suffix" }
            val suffix = suffixPrimitive?.contentOrNull?.trim().orEmpty()
            require(isDnsSuffix(suffix)) {
                "Fallback domain ${index + 1} needs a valid, nonblank domain suffix"
            }
            val dnsServers = when (val valueForServers = entry["dns_server"]) {
                null -> null
                JsonNull -> JsonArray(emptyList())
                is JsonArray -> JsonArray(valueForServers.mapIndexed { serverIndex, server ->
                    val primitive = server as? JsonPrimitive
                    require(primitive?.isString == true) {
                        "Fallback domain ${index + 1} DNS server ${serverIndex + 1} must be text"
                    }
                    val address = primitive?.contentOrNull?.trim().orEmpty()
                    require(isIpAddressLiteral(address)) {
                        "Fallback domain ${index + 1} DNS server ${serverIndex + 1} must be an IPv4 or IPv6 address"
                    }
                    JsonPrimitive(address)
                })
                else -> throw IllegalArgumentException("Fallback domain ${index + 1} DNS servers must be a JSON array")
            }
            val descriptionElement = entry["description"]
            val description = when {
                descriptionElement == null -> null
                descriptionElement === JsonNull -> null
                (descriptionElement as? JsonPrimitive)?.isString == true -> (descriptionElement as JsonPrimitive).contentOrNull
                else -> throw IllegalArgumentException("Fallback domain ${index + 1} description must be text")
            }
            require(description == null || description.length <= 100) {
                "Fallback domain ${index + 1} descriptions cannot exceed 100 characters"
            }
            buildJsonObject {
                put("suffix", suffix)
                dnsServers?.let { put("dns_server", it) }
                when {
                    descriptionElement === JsonNull -> put("description", JsonNull)
                    description != null -> put("description", description)
                }
            }
        })
    }

    private fun isIpAddressLiteral(value: String): Boolean = isIpv4Literal(value) || isIpv6Literal(value)

    private fun isDnsSuffix(value: String): Boolean {
        if (value.isBlank() || value.length > 253 || value.startsWith('.') || value.endsWith('.')) return false
        return value.split('.').all { label ->
            label.isNotEmpty() && label.length <= 63 &&
                isAsciiAlphaNumeric(label.first()) && isAsciiAlphaNumeric(label.last()) &&
                label.all { isAsciiAlphaNumeric(it) || it == '-' }
        }
    }

    private fun isAsciiAlphaNumeric(value: Char): Boolean =
        value in 'a'..'z' || value in 'A'..'Z' || value in '0'..'9'

    private fun isIpv4Literal(value: String): Boolean {
        val octets = value.split('.')
        return octets.size == 4 && octets.all { octet ->
            val number = octet.toIntOrNull()
            octet.length in 1..3 && octet.all { it in '0'..'9' } &&
                (octet.length == 1 || octet.first() != '0') && number != null && number in 0..255
        }
    }

    private fun isIpv6Literal(value: String): Boolean {
        if (':' !in value || ":::" in value) return false
        val compressionIndex = value.indexOf("::")
        val isCompressed = compressionIndex >= 0
        if (isCompressed && compressionIndex != value.lastIndexOf("::")) return false
        if ((value.startsWith(':') && !value.startsWith("::")) ||
            (value.endsWith(':') && !value.endsWith("::"))
        ) return false
        val groups = value.split(':').filter(String::isNotEmpty)
        if (groups.isEmpty() && value != "::") return false
        val hasIpv4Tail = groups.lastOrNull()?.contains('.') == true
        if (hasIpv4Tail && !isIpv4Literal(groups.last())) return false
        val hextets = if (hasIpv4Tail) groups.dropLast(1) else groups
        if (hextets.any { group -> group.length !in 1..4 || group.any { it.digitToIntOrNull(16) == null } }) return false
        val groupCount = hextets.size + if (hasIpv4Tail) 2 else 0
        return if (isCompressed) groupCount < 8 else groupCount == 8
    }

    private suspend fun deleteWarpDevice(account: String, action: PanelAction): ActionReceipt {
        val deviceId = actionId(action, "deviceId", "Select a WARP device")
        request("DELETE", "$account/devices/physical-devices/${deviceId.encodeURLParameter()}", null)
        return receipt("WARP device deleted", deviceId)
    }

    private suspend fun deleteWarpRegistration(account: String, action: PanelAction): ActionReceipt {
        val registrationId = actionId(action, "registrationId", "Select a WARP registration")
        request("DELETE", "$account/devices/registrations/${registrationId.encodeURLParameter()}", null)
        return receipt("WARP registration deleted", registrationId)
    }

    private fun postureIntegrationPayload(parameters: JsonObject, current: JsonObject? = null): JsonObject {
        val body = current.orEmptyObject().filterKeys { it in setOf("name", "type", "interval", "config") }.toMutableMap()
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { body["name"] = JsonPrimitive(it) }
        parameters.string("type")?.takeIf(String::isNotBlank)?.let { body["type"] = JsonPrimitive(it) }
        parameters.string("interval")?.trim()?.takeIf(String::isNotBlank)?.let { body["interval"] = JsonPrimitive(it) }
        parameters.jsonObject("configJson")?.let { body["config"] = it }
        return JsonObject(body)
    }

    private suspend fun createOrganization(account: String, action: PanelAction): ActionReceipt {
        val body = organizationPayload(action.parameters)
        val result = request("POST", "$account/access/organizations", body).resultObject()
        return receipt("Zero Trust organization created", result.string("name"))
    }

    private suspend fun updateOrganization(account: String, action: PanelAction): ActionReceipt {
        val result = request("PATCH", "$account/access/organizations", organizationPayload(action.parameters)).resultObject()
        return receipt("Zero Trust organization updated", result.string("name"))
    }

    private suspend fun updateOrganizationMfa(account: String, action: PanelAction): ActionReceipt {
        val endpoint = "$account/access/organizations"
        val current = request("GET", endpoint, null).resultObject().objectAt("mfa_config").orEmptyObject()
        val updated = current.toMutableMap()
        val authenticators = action.parameters.array("allowedAuthenticators")
            .mapNotNull { it.stringValue()?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
        if ("allowedAuthenticators" in action.parameters) {
            val currentValues = current.array("allowed_authenticators").mapNotNull { it.stringValue() }.toSet()
            CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
                authenticators, currentValues, CloudflareOrganizationSettingsValidation.authenticators, "MFA methods",
            )
            if (authenticators.isEmpty()) updated.remove("allowed_authenticators")
            else updated["allowed_authenticators"] = JsonArray(authenticators.map(::JsonPrimitive))
        }

        action.parameters.string("sessionDuration")?.trim()?.takeIf(String::isNotEmpty)?.let {
            CloudflareOrganizationSettingsValidation.validateDuration(it, "MFA session duration")
            updated["session_duration"] = JsonPrimitive(it)
        }
        action.parameters.string("amrMatchingSessionDuration")?.trim()?.takeIf(String::isNotEmpty)?.let {
            CloudflareOrganizationSettingsValidation.validateDuration(it, "IdP MFA matching duration")
            updated["amr_matching_session_duration"] = JsonPrimitive(it)
        }
        val customAaguid = action.parameters.string("requiredAaguids")?.trim()?.takeIf(String::isNotEmpty)
        val selectedAaguid = action.parameters.string("requiredAaguidOption")?.trim()?.takeIf(String::isNotEmpty)
        (customAaguid ?: selectedAaguid)?.let {
            CloudflareOrganizationSettingsValidation.validateAaguid(it)
            updated["required_aaguids"] = JsonPrimitive(it.lowercase())
        }
        require(updated.isNotEmpty() || current.isEmpty()) {
            "Use Reset MFA settings and type RESET MFA to clear the organization MFA configuration"
        }
        if (updated == current) return receipt("No MFA settings changed", null)

        request("PATCH", endpoint, buildJsonObject {
            put("mfa_config", JsonObject(updated))
        })
        return receipt("Organization MFA settings updated", null)
    }

    private suspend fun resetOrganizationMfa(account: String): ActionReceipt {
        request("PATCH", "$account/access/organizations", buildJsonObject {
            put("mfa_config", JsonObject(emptyMap()))
        })
        return receipt("Organization MFA settings reset", null)
    }

    private suspend fun updateOrganizationPivRequirements(account: String, action: PanelAction): ActionReceipt {
        val endpoint = "$account/access/organizations"
        val current = request("GET", endpoint, null).resultObject()
            .objectAt("mfa_piv_key_requirements").orEmptyObject()
        val updated = current.toMutableMap()

        action.parameters.string("pinPolicy")?.trim()?.takeIf(String::isNotEmpty)?.let { value ->
            updateKnownOrCurrentEnum(
                updated, current, "pin_policy", value, setOf("never", "once", "always"), "PIV PIN policy",
            )
        }
        action.parameters.boolean("requireFipsDevice")?.let {
            updated["require_fips_device"] = JsonPrimitive(it)
        }
        val sshKeyTypes = action.parameters.array("sshKeyTypes")
            .mapNotNull { it.stringValue()?.trim()?.takeIf(String::isNotEmpty) }.distinct()
        if ("sshKeyTypes" in action.parameters) {
            val currentValues = current.array("ssh_key_type").mapNotNull { it.stringValue() }.toSet()
            CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
                sshKeyTypes, currentValues, CloudflareOrganizationSettingsValidation.pivKeyTypes, "PIV SSH key types",
            )
            if (sshKeyTypes.isEmpty()) updated.remove("ssh_key_type")
            else updated["ssh_key_type"] = JsonArray(sshKeyTypes.map(::JsonPrimitive))
        }
        val sshKeySizes = action.parameters.array("sshKeySizes")
            .mapNotNull { it.stringValue()?.trim()?.takeIf(String::isNotEmpty) }.distinct()
        if ("sshKeySizes" in action.parameters) {
            val currentValues = current.array("ssh_key_size").mapNotNull { it.stringValue() }.toSet()
            val effectiveTypes = if ("sshKeyTypes" in action.parameters) sshKeyTypes
            else current.array("ssh_key_type").mapNotNull { it.stringValue() }
            CloudflareOrganizationSettingsValidation.validatePivKeySizeCombination(
                sshKeySizes, effectiveTypes, currentValues,
            )
            if (sshKeySizes.isEmpty()) updated.remove("ssh_key_size")
            else updated["ssh_key_size"] = JsonArray(sshKeySizes.map { raw -> JsonPrimitive(raw.toInt()) })
        }
        action.parameters.string("touchPolicy")?.trim()?.takeIf(String::isNotEmpty)?.let { value ->
            updateKnownOrCurrentEnum(
                updated, current, "touch_policy", value, setOf("never", "always", "cached"), "PIV touch policy",
            )
        }
        require(updated.isNotEmpty() || current.isEmpty()) {
            "Use Reset PIV requirements and type RESET PIV to clear the organization PIV configuration"
        }
        require(updated != current) { "Choose a PIV requirement to update, or use Reset PIV requirements to clear them" }

        request("PATCH", endpoint, buildJsonObject {
            put("mfa_piv_key_requirements", JsonObject(updated))
        })
        return receipt("PIV key requirements updated", null)
    }

    private suspend fun resetOrganizationPivRequirements(account: String): ActionReceipt {
        request("PATCH", "$account/access/organizations", buildJsonObject {
            put("mfa_piv_key_requirements", JsonObject(emptyMap()))
        })
        return receipt("PIV key requirements reset", null)
    }

    private fun updateKnownOrCurrentEnum(
        updated: MutableMap<String, JsonElement>,
        current: JsonObject,
        field: String,
        value: String,
        supported: Set<String>,
        label: String,
    ) {
        CloudflareOrganizationSettingsValidation.validateKnownOrCurrent(
            listOf(value), setOfNotNull(current.string(field)), supported, label,
        )
        if (value !in supported) return
        updated[field] = JsonPrimitive(value)
    }

    private fun organizationAuthenticatorLabel(value: String): String = when (value) {
        "totp" -> "Authenticator app"
        "biometrics" -> "Biometrics"
        "security_key" -> "Security key"
        "piv_key" -> "PIV key (infrastructure)"
        "ssh_fido2_key" -> "SSH FIDO2 key (infrastructure)"
        else -> "Other: $value"
    }

    private fun pivPinPolicyLabel(value: String): String = when (value) {
        "never" -> "Never"
        "once" -> "Once per session"
        "always" -> "Every use"
        else -> "Other: $value"
    }

    private fun pivTouchPolicyLabel(value: String): String = when (value) {
        "never" -> "Never"
        "always" -> "Every use"
        "cached" -> "Cached for 15 seconds"
        else -> "Other: $value"
    }

    private fun pivSshKeyTypeLabel(value: String): String = when (value) {
        "ecdsa" -> "ECDSA"
        "ed25519" -> "Ed25519"
        "rsa" -> "RSA"
        else -> "Other: $value"
    }

    private suspend fun updateOrganizationDoh(account: String, action: PanelAction): ActionReceipt {
        val body = settingsPayload(action)
        require(body.isNotEmpty()) { "Enter at least one DoH setting" }
        request("PUT", "$account/access/organizations/doh", body)
        return receipt("Organization DoH settings updated", null)
    }

    private suspend fun updateOrganizationTrustSettings(
        account: String,
        action: PanelAction,
        replace: Boolean,
    ): ActionReceipt {
        val body = settingsPayload(action)
        require(body.isNotEmpty()) { "Enter at least one trust setting" }
        if (replace) {
            require("grant_trust_to_all_accounts_in_org" in body) {
                "Include grant_trust_to_all_accounts_in_org when replacing trust settings"
            }
        }
        request(
            if (replace) "PUT" else "PATCH",
            "$account/access/organizations/trust_settings",
            body,
        )
        return receipt(if (replace) "Access trust settings replaced" else "Access trust settings updated", null)
    }

    private suspend fun deleteOrganizationTrustSettings(account: String): ActionReceipt {
        request("DELETE", "$account/access/organizations/trust_settings", null)
        return receipt("Access trust settings deleted", null)
    }

    private suspend fun updateGatewaySshSettings(account: String, action: PanelAction): ActionReceipt {
        val body = settingsPayload(action)
        require(body.string("public_key")?.isNotBlank() == true) { "Enter the SSH audit public key" }
        request("PUT", "$account/gateway/audit_ssh_settings", body)
        return receipt("Gateway SSH audit settings updated", null)
    }

    private suspend fun rotateGatewaySshSeed(account: String): ActionReceipt {
        request("POST", "$account/gateway/audit_ssh_settings/rotate_seed", null)
        return receipt("Gateway SSH audit seed rotated", null)
    }

    private fun settingsPayload(action: PanelAction): JsonObject = action.parameters.jsonObject("settingsJson")
        ?: throw IllegalArgumentException("Enter settings as a JSON object")

    private fun organizationPayload(parameters: JsonObject): JsonObject = buildJsonObject {
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { put("name", it) }
        parameters.string("authDomain")?.trim()?.takeIf(String::isNotBlank)?.let { put("auth_domain", it) }
        parameters.string("sessionDuration")?.trim()?.takeIf(String::isNotBlank)?.let { put("session_duration", it) }
        parameters.string("warpSessionDuration")?.trim()?.takeIf(String::isNotBlank)?.let { put("warp_auth_session_duration", it) }
        listOf(
            "mfaRequiredForAllApps" to "mfa_required_for_all_apps",
            "strictServiceTokenAuth" to "strict_service_token_auth",
            "disableEndUserAppCreation" to "disable_end_user_app_creation",
            "denyUnmatchedRequests" to "deny_unmatched_requests",
            "allowAuthenticateViaWarp" to "allow_authenticate_via_warp",
        ).forEach { (input, field) -> parameters.boolean(input)?.let { put(field, it) } }
        parameters.jsonObject("loginDesignJson")?.let { put("login_design", it) }
    }

    private suspend fun revokeUser(account: String, action: PanelAction): ActionReceipt {
        val email = action.parameters.string("email")?.trim().orEmpty()
        require(email.contains('@') && email.length <= 254) { "Enter a valid user email" }
        val body = buildJsonObject {
            put("email", email)
            parametersBoolean(action, "devices")?.let { put("devices", it) }
            parametersBoolean(action, "warpSessionReauth")?.let { put("warp_session_reauth", it) }
        }
        request("POST", "$account/access/organizations/revoke_user", body)
        return receipt("Access sessions revoked for $email", null)
    }

    private suspend fun createGatewayRule(account: String, action: PanelAction): ActionReceipt {
        val body = gatewayRulePayload(action.parameters)
        require(body.string("name")?.isNotBlank() == true) { "Enter a Gateway policy name" }
        require(body.string("action")?.isNotBlank() == true) { "Choose a Gateway policy action" }
        val result = request("POST", "$account/gateway/rules", body).resultObject()
        return receipt("Gateway policy created", result.string("id"))
    }

    private suspend fun updateGatewayRule(account: String, action: PanelAction): ActionReceipt {
        val ruleId = actionId(action, "ruleId", "Select a Gateway policy")
        val result = request("PATCH", "$account/gateway/rules/$ruleId", gatewayRulePayload(action.parameters)).resultObject()
        return receipt("Gateway policy updated", result.string("id") ?: ruleId)
    }

    private suspend fun setGatewayRuleEnabled(account: String, action: PanelAction): ActionReceipt {
        val ruleId = actionId(action, "ruleId", "Select a Gateway policy")
        val enabled = action.id == "gateway.rule.enable"
        val result = request("PATCH", "$account/gateway/rules/$ruleId", buildJsonObject { put("enabled", enabled) }).resultObject()
        return receipt(if (enabled) "Gateway policy enabled" else "Gateway policy disabled", result.string("id") ?: ruleId)
    }

    private suspend fun resetGatewayRuleExpiration(account: String, action: PanelAction): ActionReceipt {
        val ruleId = actionId(action, "ruleId", "Select a Gateway policy")
        val result = request("POST", "$account/gateway/rules/$ruleId/reset_expiration", null).resultObject()
        return receipt("Gateway policy expiration reset", result.string("id") ?: ruleId)
    }

    private suspend fun deleteGatewayRule(account: String, action: PanelAction): ActionReceipt {
        val ruleId = actionId(action, "ruleId", "Select a Gateway policy")
        request("DELETE", "$account/gateway/rules/$ruleId", null)
        return receipt("Gateway policy deleted", ruleId)
    }

    private suspend fun createGatewayList(account: String, action: PanelAction): ActionReceipt {
        val name = action.parameters.string("name")?.trim().orEmpty()
        val type = action.parameters.string("type")?.trim()?.uppercase().orEmpty()
        require(name.isNotBlank()) { "Enter a Gateway list name" }
        require(type in GATEWAY_LIST_TYPES) { "Choose a supported Gateway list type" }
        val values = gatewayListValues(action.parameters.string("values").orEmpty())
        val body = buildJsonObject {
            put("name", name)
            put("type", type)
            action.parameters.string("description")?.trim()?.takeIf(String::isNotBlank)?.let { put("description", it) }
            if (values.isNotEmpty()) put("items", JsonArray(values.map(::gatewayListItem)))
        }
        val result = request("POST", "$account/gateway/lists", body).resultObject()
        return receipt("Gateway list created", result.string("id"))
    }

    private suspend fun updateGatewayList(account: String, action: PanelAction): ActionReceipt {
        val listId = actionId(action, "listId", "Select a Gateway list")
        val name = action.parameters.string("name")?.trim().orEmpty()
        require(name.isNotBlank()) { "Enter a Gateway list name" }
        val body = buildJsonObject {
            put("name", name)
            action.parameters.string("description")?.trim()?.takeIf(String::isNotBlank)?.let { put("description", it) }
        }
        val result = request("PUT", "$account/gateway/lists/$listId", body).resultObject()
        return receipt("Gateway list updated", result.string("id") ?: listId)
    }

    private suspend fun appendGatewayListItems(account: String, action: PanelAction): ActionReceipt {
        val listId = actionId(action, "listId", "Select a Gateway list")
        val values = gatewayListValues(action.parameters.string("values").orEmpty())
        require(values.isNotEmpty()) { "Enter at least one value, one per line" }
        val body = buildJsonObject { put("append", JsonArray(values.map(::gatewayListItem))) }
        val result = request("PATCH", "$account/gateway/lists/$listId", body).resultObject()
        return receipt("Gateway list entries added", result.string("id") ?: listId)
    }

    private suspend fun removeGatewayListItems(account: String, action: PanelAction): ActionReceipt {
        val listId = actionId(action, "listId", "Select a Gateway list")
        val values = gatewayListValues(action.parameters.string("values").orEmpty())
        require(values.isNotEmpty()) { "Select or enter at least one value to remove" }
        val body = buildJsonObject { put("remove", JsonArray(values.map { JsonPrimitive(it) })) }
        val result = request("PATCH", "$account/gateway/lists/$listId", body).resultObject()
        return receipt("Gateway list entries removed", result.string("id") ?: listId)
    }

    private suspend fun deleteGatewayList(account: String, action: PanelAction): ActionReceipt {
        val listId = actionId(action, "listId", "Select a Gateway list")
        request("DELETE", "$account/gateway/lists/$listId", null)
        return receipt("Gateway list deleted", listId)
    }

    private fun gatewayListValues(raw: String): List<String> = raw.lineSequence()
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinct()
        .toList()
        .also { require(it.size <= 1000) { "Enter no more than 1000 list values at once" } }

    private fun gatewayListItem(value: String): JsonObject = buildJsonObject { put("value", value) }

    private fun gatewayRulePayload(parameters: JsonObject): JsonObject = buildJsonObject {
        parameters.string("name")?.trim()?.takeIf(String::isNotBlank)?.let { put("name", it) }
        parameters.string("action")?.takeIf(String::isNotBlank)?.let { put("action", it) }
        parameters.string("traffic")?.trim()?.takeIf(String::isNotBlank)?.let { put("traffic", it) }
        parameters.string("description")?.trim()?.takeIf(String::isNotBlank)?.let { put("description", it) }
        parameters.string("precedence")?.trim()?.takeIf(String::isNotBlank)?.let { raw ->
            put("precedence", raw.toIntOrNull() ?: throw IllegalArgumentException("Precedence must be a whole number"))
        }
        parameters.boolean("enabled")?.let { put("enabled", it) }
        parameters.jsonArray("filtersJson")?.let { put("filters", it) }
        parameters.jsonObject("ruleSettingsJson")?.let { put("rule_settings", it) }
        parameters.jsonObject("identityJson")?.let { put("identity", it) }
        parameters.jsonObject("devicePostureJson")?.let { put("device_posture", it) }
        parameters.jsonObject("scheduleJson")?.let { put("schedule", it) }
    }

    private suspend fun createTunnel(account: String, action: PanelAction): ActionReceipt {
        val name = action.parameters.string("name")?.trim().orEmpty()
        val secret = action.parameters.string("tunnelSecret")?.trim().orEmpty()
        require(name.isNotBlank()) { "Enter a tunnel name" }
        require(secret.length >= 44 && secret.matches(Regex("^[A-Za-z0-9+/]+={0,2}$"))) {
            "Enter a base64-encoded tunnel secret of at least 32 bytes"
        }
        val body = buildJsonObject {
            put("name", name)
            put("tunnel_secret", secret)
            action.parameters.string("configSource")?.takeIf(String::isNotBlank)?.let { put("config_src", it) }
        }
        val result = request("POST", "$account/cfd_tunnel", body).resultObject()
        return receipt("Cloudflare Tunnel created", result.string("id"))
    }

    private suspend fun updateTunnel(account: String, action: PanelAction): ActionReceipt {
        val tunnelId = actionId(action, "tunnelId", "Select a Cloudflare Tunnel")
        val name = action.parameters.string("name")?.trim().orEmpty()
        require(name.isNotBlank()) { "Enter a tunnel name" }
        val result = request("PATCH", "$account/cfd_tunnel/$tunnelId", buildJsonObject { put("name", name) }).resultObject()
        return receipt("Cloudflare Tunnel updated", result.string("id") ?: tunnelId)
    }

    private suspend fun deleteTunnel(account: String, action: PanelAction): ActionReceipt {
        val tunnelId = actionId(action, "tunnelId", "Select a Cloudflare Tunnel")
        request("DELETE", "$account/cfd_tunnel/$tunnelId", null)
        return receipt("Cloudflare Tunnel deleted", tunnelId)
    }

    private suspend fun updateTunnelConfiguration(account: String, action: PanelAction): ActionReceipt {
        val tunnelId = actionId(action, "tunnelId", "Select a Cloudflare Tunnel")
        val config = action.parameters.jsonObject("configJson") ?: throw IllegalArgumentException("Enter the tunnel configuration as a JSON object")
        val result = request(
            "PUT",
            "$account/cfd_tunnel/$tunnelId/configurations",
            buildJsonObject { put("config", config) },
        ).resultObject()
        return receipt("Tunnel configuration updated", result.objectAt("tunnel_id")?.string("id") ?: tunnelId)
    }

    private suspend fun getTunnelToken(account: String, action: PanelAction): ActionReceipt {
        val tunnelId = actionId(action, "tunnelId", "Select a Cloudflare Tunnel")
        val result = request("GET", "$account/cfd_tunnel/$tunnelId/token", null).resultObject()
        val token = result.string("token") ?: throw IllegalArgumentException("Cloudflare did not return a connector token")
        return ActionReceipt(
            operationId = tunnelId,
            message = "Tunnel connector token retrieved. Copy it to the connector now and keep it private.",
            completed = true,
            oneTimeSecret = token,
        )
    }

    private fun accountPath(accountId: String): String = "accounts/${requireId(accountId, "Select a valid Cloudflare account") }"

    private fun formatDurationSeconds(seconds: Int?): String? {
        if (seconds == null || seconds < 0) return null
        return when {
            seconds >= 3600 -> "${seconds / 3600}h${if (seconds % 3600 == 0) "" else " ${seconds % 3600 / 60}m"}"
            seconds >= 60 -> "${seconds / 60}m${if (seconds % 60 == 0) "" else " ${seconds % 60}s"}"
            else -> "${seconds}s"
        }
    }

    private suspend fun listAll(path: String): List<JsonObject> {
        val output = mutableListOf<JsonObject>()
        var page = 1
        var totalPages = 1
        do {
            val response = request("GET", "$path?per_page=100&page=$page", null)
            val result = response.resultArray()
            output += result.mapNotNull { it as? JsonObject }
            totalPages = response.objectAt("result_info")?.int("total_pages")
                ?: if (result.size >= 100) page + 1 else page
            page += 1
            require(page <= 1002) { "Cloudflare pagination exceeded 1000 pages" }
        } while (page <= totalPages)
        return output
    }

    private suspend fun listAllCursor(path: String): List<JsonObject> {
        val output = mutableListOf<JsonObject>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        repeat(1000) {
            val query = buildString {
                append("$path?per_page=100")
                cursor?.let { append("&cursor=${it.encodeURLParameter()}") }
            }
            val response = request("GET", query, null)
            val page = response.resultArray().mapNotNull { it as? JsonObject }
            output += page
            val nextCursor = response.objectAt("result_info")?.string("cursor")
                ?.takeIf(String::isNotBlank)
                ?: return output
            if (page.isEmpty()) return output
            require(seenCursors.add(nextCursor)) { "Cloudflare repeated a device pagination cursor" }
            cursor = nextCursor
        }
        throw IllegalArgumentException("Cloudflare pagination exceeded 1000 device pages")
    }

    private suspend fun listAllScim(path: String): List<JsonObject> {
        val output = mutableListOf<JsonObject>()
        var startIndex = 1
        var totalResults = Int.MAX_VALUE
        do {
            val response = request("GET", "$path?startIndex=$startIndex&count=100", null)
            val result = response.objectAt("result") ?: throw IllegalArgumentException("Cloudflare returned an invalid SCIM list")
            val page = result.array("Resources").mapNotNull { it as? JsonObject }
            output += page
            val pageSize = result.int("itemsPerPage") ?: page.size
            totalResults = result.int("totalResults") ?: output.size
            if (pageSize <= 0 || page.isEmpty()) break
            startIndex += pageSize
            require(startIndex <= 100_001) { "SCIM pagination exceeded 100000 users" }
        } while (startIndex <= totalResults)
        return output
    }

    private fun actionId(action: PanelAction, parameter: String, message: String): String = requireId(
        action.parameters.string(parameter) ?: action.targetId,
        message,
    )

    private fun requireId(value: String?, message: String): String {
        require(!value.isNullOrBlank() && ID_PATTERN.matches(value)) { message }
        return value
    }

    private fun requireMcpServerId(value: String?, message: String): String {
        require(!value.isNullOrBlank() && value.length <= 32 && MCP_SERVER_ID_PATTERN.matches(value)) { message }
        return value
    }

    private fun requireMcpPortalId(value: String?, message: String): String {
        require(!value.isNullOrBlank() && value.length <= 32 && MCP_PORTAL_ID_PATTERN.matches(value)) { message }
        return value
    }

    private fun receipt(message: String, id: String?): ActionReceipt = ActionReceipt(
        operationId = id,
        message = if (id.isNullOrBlank()) message else "$message · $id",
        completed = true,
    )

    private fun JsonObject.resultObject(): JsonObject = objectAt("result")
        ?: throw IllegalArgumentException("Cloudflare returned an invalid Zero Trust response")

    private fun JsonObject.resultArray(): List<JsonElement> = (this["result"] as? JsonArray)?.toList().orEmpty()

    private fun JsonObject.objectAt(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray)?.toList().orEmpty()
    private fun JsonObject.string(key: String): String? = this[key].stringValue()
    private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement.displayText(): String = when (this) {
        is JsonPrimitive -> contentOrNull.orEmpty()
        is JsonObject -> "Object"
        is JsonArray -> "${size} items"
        JsonNull -> ""
    }

    private fun JsonObject.jsonArray(key: String): JsonArray? {
        val raw = string(key)?.trim().orEmpty()
        if (raw.isBlank()) return null
        val parsed = parseJson(raw, key)
        return parsed as? JsonArray ?: throw IllegalArgumentException("$key must be a JSON array")
    }

    private fun JsonObject.jsonObject(key: String): JsonObject? {
        val raw = string(key)?.trim().orEmpty()
        if (raw.isBlank()) return null
        val parsed = parseJson(raw, key)
        return parsed as? JsonObject ?: throw IllegalArgumentException("$key must be a JSON object")
    }

    private fun parseJson(raw: String, field: String): JsonElement = try {
        json.parseToJsonElement(raw)
    } catch (_: SerializationException) {
        throw IllegalArgumentException("$field must contain valid JSON")
    }

    private fun JsonObject?.orEmptyObject(): JsonObject = this ?: JsonObject(emptyMap())

    private fun accessSeatSummary(accessSeat: Boolean?, gatewaySeat: Boolean?): String = when {
        accessSeat == null || gatewaySeat == null -> "Unavailable"
        accessSeat && gatewaySeat -> "Access + Gateway"
        accessSeat -> "Access only"
        gatewaySeat -> "Gateway only"
        else -> "No seats"
    }

    private fun parametersBoolean(action: PanelAction, key: String): Boolean? = action.parameters.boolean(key)

    private companion object {
        val ID_PATTERN = Regex("^[A-Za-z0-9_-]{1,128}$")
        val MCP_SERVER_ID_PATTERN = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
        val MCP_PORTAL_ID_PATTERN = Regex("^[a-z0-9_]+(?:-[a-z0-9_]+)*$")
        val MCP_AUTH_TYPES = setOf("oauth", "bearer", "unauthenticated")
        val MCP_PORTAL_CODE_MODES = setOf("off", "opt_in", "default_on", "enforced")
        val GATEWAY_LIST_TYPES = setOf("SERIAL", "URL", "DOMAIN", "EMAIL", "IP", "CATEGORY", "LOCATION", "DEVICE", "AAGUID")
        val ACCESS_APP_TYPES = setOf("self_hosted", "ssh", "vnc", "app_launcher", "warp", "biso", "proxy_endpoint", "saas", "bookmark", "infrastructure", "rdp", "mcp", "mcp_portal")
        val ACCESS_POLICY_DECISIONS = setOf("allow", "deny", "non_identity", "bypass")
        val ACCESS_POLICY_ADVANCED_FIELDS = setOf(
            "approval_groups", "approval_required", "connection_rules", "isolation_required", "mfa_config",
            "purpose_justification_prompt", "purpose_justification_required", "session_duration",
        )
        const val DEFAULT_WARP_PROFILE_ID = "default"
        val WARP_SPLIT_TUNNEL_TYPES = setOf("exclude", "include")
        val WARP_SPLIT_TUNNEL_ENTRY_FIELDS = setOf("address", "host", "description")
        val WARP_FALLBACK_DOMAIN_FIELDS = setOf("suffix", "description", "dns_server")
        val WARP_PROFILE_BOOLEAN_FIELDS = setOf(
            "allow_mode_switch", "allow_updates", "allowed_to_leave", "auto_connect", "captive_portal",
            "disable_auto_fallback", "enable_device_credential_authentication", "enable_netbt", "enabled",
            "exclude_office_ips", "global_acceleration", "register_interface_ip_with_dns",
            "sccm_vpn_boundary_support", "switch_locked", "uninstall_protection",
        )
        val CREATE_WARP_PROFILE_FIELDS = setOf(
            "name", "description", "enabled", "precedence", "profile_type", "match", "allow_mode_switch",
            "allow_updates", "allowed_to_leave", "always_exclude", "always_include", "auto_connect",
            "browser_extension_config", "captive_portal", "disable_auto_fallback", "dns_search_suffixes",
            "enable_device_credential_authentication", "enable_netbt", "exclude_office_ips", "global_acceleration",
            "lan_allow_minutes", "lan_allow_subnet_size", "register_interface_ip_with_dns",
            "sccm_vpn_boundary_support", "service_mode_v2", "speed_test_settings", "support_url",
            "switch_locked", "tunnel_protocol", "uninstall_protection", "virtual_networks",
        )
        val CUSTOM_WARP_PROFILE_UPDATE_FIELDS = CREATE_WARP_PROFILE_FIELDS - "profile_type"
        val DEFAULT_WARP_PROFILE_UPDATE_FIELDS = setOf(
            "allow_mode_switch", "allow_updates", "allowed_to_leave", "always_exclude", "always_include",
            "auto_connect", "captive_portal", "description", "disable_auto_fallback", "dns_search_suffixes",
            "enable_device_credential_authentication", "enable_netbt", "exclude_office_ips", "global_acceleration",
            "register_interface_ip_with_dns", "sccm_vpn_boundary_support", "service_mode_v2",
            "speed_test_settings", "support_url", "switch_locked", "tunnel_protocol", "uninstall_protection",
            "virtual_networks",
        )
    }
}

private val cloudflareWarpTagParser = Json { ignoreUnknownKeys = true }

internal fun parseCloudflareWarpDeviceTags(raw: String): JsonObject {
    if (raw.isBlank()) return JsonObject(emptyMap())
    val parsedJson = runCatching { cloudflareWarpTagParser.parseToJsonElement(raw.trim()) }.getOrNull()
    val tags = when {
        parsedJson is JsonObject -> parsedJson
        parsedJson != null || raw.trimStart().startsWith('{') ->
            throw IllegalArgumentException("Enter tags as name=value lines or a valid JSON object")
        else -> {
            val entries = linkedMapOf<String, JsonElement>()
            raw.lineSequence().forEachIndexed { index, line ->
                if (line.isBlank()) return@forEachIndexed
                val separator = line.indexOf('=')
                require(separator >= 0) { "Line ${index + 1}: use name=value for each tag" }
                val name = line.substring(0, separator).trim()
                require(name.isNotBlank()) { "Line ${index + 1}: tag name cannot be blank" }
                require(name !in entries) { "Line ${index + 1}: tag name '$name' is repeated" }
                entries[name] = JsonPrimitive(line.substring(separator + 1))
            }
            JsonObject(entries)
        }
    }
    require(tags.size <= 25) { "WARP device tags support at most 25 entries" }
    require(tags.keys.all(String::isNotBlank)) { "Tag names cannot be blank" }
    require(tags.values.all { value -> (value as? JsonPrimitive)?.isString == true }) {
        "Each WARP device tag value must be text"
    }
    require(tags.values.all { value -> ((value as JsonPrimitive).contentOrNull?.length ?: 0) <= 1024 }) {
        "WARP device tag values cannot exceed 1024 characters"
    }
    return tags
}

internal object CloudflareOrganizationSettingsValidation {
    val authenticators = setOf("totp", "biometrics", "security_key", "piv_key", "ssh_fido2_key")
    val pivKeyTypes = setOf("ecdsa", "ed25519", "rsa")
    private val pivKeySizes = setOf(256, 384, 521, 2048, 3072, 4096)
    private val durationPattern = Regex("^(\\d+)(m|h)$")
    private val aaguidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun validateDuration(value: String, label: String) {
        val match = durationPattern.matchEntire(value)
            ?: throw IllegalArgumentException("$label must use minutes (m) or hours (h), such as 30m or 8h")
        val amount = match.groupValues[1].toLongOrNull()
            ?: throw IllegalArgumentException("$label is outside Cloudflare's supported range")
        val maximum = if (match.groupValues[2] == "h") 720L else 43_200L
        require(amount <= maximum) { "$label cannot exceed 720h (30 days)" }
    }

    fun validateAaguid(value: String) {
        require(aaguidPattern.matches(value)) { "Enter a valid FIDO2 AAGUID in UUID format" }
    }

    fun validateKnownOrCurrent(
        values: Collection<String>,
        currentValues: Set<String>,
        supportedValues: Set<String>,
        label: String,
    ) {
        require(values.all { it in supportedValues || it in currentValues }) { "Choose supported $label" }
    }

    fun validatePivKeySizeCombination(
        sizes: List<String>,
        types: List<String>,
        currentSizes: Set<String>,
    ) {
        require(sizes.all { raw -> raw.toIntOrNull()?.let { it in pivKeySizes } == true || raw in currentSizes }) {
            "Choose supported PIV SSH key sizes"
        }
        if (sizes.isEmpty()) return

        val supportedSizes = buildSet {
            if ("ecdsa" in types) addAll(setOf(256, 384, 521))
            if ("rsa" in types) addAll(setOf(2048, 3072, 4096))
        }
        require(!("ed25519" in types && supportedSizes.isEmpty())) {
            "Ed25519 uses a fixed key size. Clear SSH key sizes or choose ECDSA/RSA."
        }
        require(sizes.all { raw ->
            val size = raw.toIntOrNull()
            when {
                size == null -> false
                size !in pivKeySizes -> raw in currentSizes && types.none { it in pivKeyTypes }
                supportedSizes.isNotEmpty() -> size in supportedSizes
                else -> raw in currentSizes && types.none { it in pivKeyTypes }
            }
        }) {
            "Choose sizes supported by the selected PIV SSH key types."
        }
    }
}
