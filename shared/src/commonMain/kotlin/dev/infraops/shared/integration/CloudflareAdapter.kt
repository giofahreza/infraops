package dev.infraops.shared.integration

import dev.infraops.shared.model.AccountSummary
import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.DataValue
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.ProductSummary
import dev.infraops.shared.network.ApiCallException
import dev.infraops.shared.network.JsonApiClient
import dev.infraops.shared.network.NetworkException
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.platform.currentEpochMillis
import kotlinx.coroutines.CancellationException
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
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.encodeToString

/** Cloudflare's public v4 API adapter. Demo profiles are deliberately rejected here. */
class CloudflareAdapter : ProductAdapter {
    override val product: ProductId = ProductId.CLOUDFLARE
    override val features: List<FeatureDefinition> = featuresFor(product)

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun verify(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<Verification> {
        if (profile.isDemo) return demoRejected()
        return guarded(credentials) {
            validateCredentials(credentials)
            val response = call(profile, credentials, "GET", "user/tokens/verify")
            val tokenStatus = response.resultObject()["status"].stringValue()
            if (!tokenStatus.equals("active", ignoreCase = true)) {
                throw ApiCallException(InfraError(ErrorKind.AUTHENTICATION, "The Cloudflare API token is not active"))
            }
            Verification(
                suggestedName = profile.displayName.ifBlank { "Cloudflare" },
                normalizedEndpoint = profile.endpoint,
                productVersion = "Cloudflare API v4 · token active",
            )
        }
    }

    override suspend fun revokeSavedCredential(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<String> = guarded(credentials) {
        validateCredentials(credentials)
        val token = call(profile, credentials, "GET", "user/tokens/verify").resultObject()
        val tokenId = token.stringValue("id")
            ?: throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare did not return this token's ID; it was not revoked"))
        require(Regex("^[A-Za-z0-9_-]{1,128}$").matches(tokenId)) {
            "Cloudflare returned an invalid token ID; it was not revoked"
        }
        call(profile, credentials, "DELETE", "user/tokens/$tokenId")
        "Cloudflare API token revoked"
    }

    override suspend fun loadSummary(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<ProductSummary> {
        if (profile.isDemo) return demoRejected()
        return guarded(credentials) {
            validateCredentials(credentials)
            val accounts = section(credentials) { listAll(profile, credentials, "accounts") }
            val zones = section(credentials) { listAll(profile, credentials, "zones") }
            if (accounts.value == null && zones.value == null) {
                throw accounts.error ?: zones.error ?: ApiCallException(
                    InfraError(ErrorKind.UNKNOWN, "Cloudflare account data could not be loaded"),
                )
            }
            ProductSummary.Account(
                AccountSummary(
                    accounts = accounts.value?.let { DataValue.Available(it.size) }
                        ?: DataValue.Unavailable(accounts.error?.let { safeError(it, credentials) } ?: "Accounts are unavailable"),
                    zones = zones.value?.let { DataValue.Available(it.size) }
                        ?: DataValue.Unavailable(zones.error?.let { safeError(it, credentials) } ?: "Zones are unavailable"),
                    attention = buildList {
                        accounts.error?.let { add("Accounts could not be loaded: ${safeError(it, credentials)}") }
                        zones.error?.let { add("Zones could not be loaded: ${safeError(it, credentials)}") }
                    },
                ),
            )
        }
    }

    override suspend fun loadFeature(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): InfraResult<FeatureContent> {
        if (profile.isDemo) return demoRejected()
        return guarded(credentials) {
            validateCredentials(credentials)
            val feature = featureId.substringBefore(':').substringBefore('?')
            val requestedZoneId = featureId.substringAfter(':', "").substringBefore('?')
                .ifBlank { featureId.substringAfter("zone=", "").substringBefore('&') }
            val requestedPeriod = featureId.substringAfter("period=", "24h").substringBefore('&')
            when (feature) {
                "accounts", "overview" -> loadAccounts(profile, credentials)
                "dns" -> loadDns(profile, credentials, requestedZoneId)
                "security" -> loadSecurity(profile, credentials, requestedZoneId)
                "analytics" -> loadAnalytics(profile, credentials, requestedZoneId, requestedPeriod)
                in ZERO_TRUST_FEATURES -> zeroTrust(profile, credentials).load(featureId)
                else -> throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "Unsupported Cloudflare screen: $feature"))
            }
        }
    }

    override suspend fun performAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): InfraResult<ActionReceipt> {
        if (profile.isDemo) return demoRejected()
        return guarded(credentials) {
            validateCredentials(credentials)
            if (action.requiresConfirmation || action.destructive) requireConfirmation(action)
            val parameters = action.parameters
            if (action.id.startsWith("access.") || action.id.startsWith("gateway.") ||
                action.id.startsWith("tunnel.") || action.id.startsWith("warp-") || action.id.startsWith("mcp.") ||
                action.id.startsWith("dlp.")
            ) {
                zeroTrust(profile, credentials).performAction(action)
            } else when (action.id) {
                "zone.create" -> createZone(profile, credentials, parameters)
                "zone.delete" -> deleteZone(profile, credentials, action)
                "zone.pause", "zone.unpause" -> setZonePaused(profile, credentials, action)
                "dns.create", "dns.record.create" -> writeDnsRecord(profile, credentials, action, update = false)
                "dns.update", "dns.record.update" -> writeDnsRecord(profile, credentials, action, update = true)
                "dns.delete", "dns.record.delete" -> deleteDnsRecord(profile, credentials, action)
                "dns.proxy", "dns.setProxy" -> setDnsProxy(profile, credentials, action)
                "zone.setting.update" -> updateZoneSetting(profile, credentials, action)
                "zone.development.enable", "zone.development.disable" -> setDevelopmentMode(profile, credentials, action)
                "cache.purge" -> purgeCache(profile, credentials, action)
                "firewall.create", "firewall.update", "firewall.delete" -> firewallAction(profile, credentials, action)
                "pagerule.create", "pagerule.update", "pagerule.delete" -> pageRuleAction(profile, credentials, action)
                "ruleset.managed.enable", "ruleset.managed.disable" -> setManagedRulesetEnabled(profile, credentials, action)
                "ruleset.create", "ruleset.update", "ruleset.delete" -> rulesetAction(profile, credentials, action)
                "ruleset.rule.create", "ruleset.rule.update", "ruleset.rule.delete" -> rulesetRuleAction(profile, credentials, action)
                else -> throw ApiCallException(InfraError(ErrorKind.UNSUPPORTED, "Unsupported Cloudflare action: ${action.id}"))
            }
        }
    }

    private suspend fun loadAccounts(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): FeatureContent {
        val accounts = section(credentials) { listAll(profile, credentials, "accounts") }
        val zones = section(credentials) { listAll(profile, credentials, "zones") }
        if (accounts.value == null && zones.value == null) {
            throw accounts.error ?: zones.error ?: ApiCallException(InfraError(ErrorKind.UNKNOWN, "Account data is unavailable"))
        }
        val items = buildList {
            accounts.value.orEmpty().forEach { account ->
                val id = account.stringValue("id") ?: return@forEach
                add(
                    FeatureItem(
                        id = "account:$id",
                        title = account.stringValue("name") ?: "Unnamed account",
                        subtitle = "Account · $id",
                        status = "accessible",
                        fields = mapOf("Account ID" to id),
                    ),
                )
            }
            zones.value.orEmpty().forEach { zone ->
                val id = zone.stringValue("id") ?: return@forEach
                val accountName = zone["account"].asObject()?.stringValue("name")
                add(
                    FeatureItem(
                        id = id,
                        title = zone.stringValue("name") ?: "Unnamed zone",
                        subtitle = listOfNotNull(accountName, zone.stringValue("plan") ?: zone["plan"].asObject()?.stringValue("name"))
                            .joinToString(" · ").ifBlank { id },
                        status = if (zone.booleanValue("paused") == true) "paused" else zone.stringValue("status"),
                        fields = mapOf(
                            "Zone ID" to id,
                            "Account" to accountName,
                            "Status" to zone.stringValue("status"),
                            "Paused" to zone.booleanValue("paused")?.toString(),
                            "Type" to zone.stringValue("type"),
                        ),
                    ),
                )
            }
        }
        val warnings = listOfNotNull(
            accounts.error?.let { "Accounts unavailable: ${safeError(it, credentials)}" },
            zones.error?.let { "Zones unavailable: ${safeError(it, credentials)}" },
        )
        return FeatureContent(
            title = "Accounts and zones",
            items = items,
            fields = mapOf(
                "Accessible accounts" to accounts.value?.size?.toString(),
                "Accessible zones" to zones.value?.size?.toString(),
            ),
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        )
    }

    private suspend fun loadDns(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        requestedZoneId: String,
    ): FeatureContent {
        val zone = chooseZone(profile, credentials, requestedZoneId)
        val records = listAll(profile, credentials, "zones/${zone.id}/dns_records")
        return FeatureContent(
            title = "DNS records · ${zone.name}",
            fields = mapOf("Zone" to zone.name, "Zone ID" to zone.id),
            items = records.mapNotNull { record ->
                val id = record.stringValue("id") ?: return@mapNotNull null
                val type = record.stringValue("type") ?: "Record"
                val name = record.stringValue("name") ?: "(unnamed)"
                val content = record.stringValue("content")
                val proxied = record.booleanValue("proxied")
                FeatureItem(
                    id = id,
                    title = "$type · $name",
                    subtitle = listOfNotNull(
                        content,
                        record.stringValue("ttl")?.let { "TTL $it" },
                        record.stringValue("priority")?.let { "priority $it" },
                    ).joinToString(" · "),
                    status = proxied?.let { if (it) "proxied" else "DNS only" },
                    fields = mapOf(
                        "Type" to type,
                        "Name" to name,
                        "Content" to content,
                        "TTL" to record.stringValue("ttl"),
                        "Priority" to record.stringValue("priority"),
                        "Comment" to record.stringValue("comment"),
                        "Proxy" to proxied?.let { if (it) "Proxied" else "DNS only" },
                        "Proxy eligible" to if (type.uppercase() in PROXY_TYPES) "Yes" else "No",
                    ),
                )
            },
        )
    }

    private suspend fun loadSecurity(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        requestedZoneId: String,
    ): FeatureContent {
        val zone = chooseZone(profile, credentials, requestedZoneId)
        val warnings = mutableListOf<String>()
        val items = mutableListOf<FeatureItem>()

        val settings = collectSection(credentials, warnings, "Zone settings") {
            val envelope = call(profile, credentials, "GET", "zones/${zone.id}/settings")
            envelope.resultArray().mapNotNull { it.asObject() }
        }
        settings.forEach { setting ->
            val id = setting.stringValue("id") ?: return@forEach
            items += FeatureItem(
                id = "setting:$id",
                title = id.replace('_', ' ').replaceFirstChar { it.uppercase() },
                subtitle = setting["value"].displayValue(),
                status = setting["editable"].displayValue(),
                fields = mapOf(
                    "Setting" to id,
                    "Value" to setting["value"].displayValue(),
                    "JSON value" to setting["value"]?.toString(),
                    "Editable" to setting["editable"].displayValue(),
                ),
            )
        }

        val firewall = collectSection(credentials, warnings, "Firewall rules") {
            listAll(profile, credentials, "zones/${zone.id}/firewall/rules")
        }
        firewall.forEach { rule ->
            val id = rule.stringValue("id") ?: return@forEach
            items += FeatureItem(
                id = "firewall:$id",
                title = rule.stringValue("description")?.ifBlank { "Firewall rule" } ?: "Firewall rule",
                subtitle = rule.stringValue("expression") ?: rule["filter"].asObject()?.stringValue("expression") ?: "",
                status = rule.stringValue("action"),
                fields = mapOf(
                    "Description" to rule.stringValue("description"),
                    "Action" to rule.stringValue("action"),
                    "Expression" to (rule.stringValue("expression") ?: rule["filter"].asObject()?.stringValue("expression")),
                    "Filter ID" to (rule.stringValue("filter_id") ?: rule["filter"].asObject()?.stringValue("id")),
                    "Rule JSON" to rule.toString(),
                ),
            )
        }

        val rulesets = collectSection(credentials, warnings, "WAF rulesets") {
            listAll(profile, credentials, "zones/${zone.id}/rulesets")
        }
        val hasManagedWaf = rulesets.any {
            it.stringValue("kind") == "managed" && it.stringValue("phase") == MANAGED_WAF_PHASE
        }
        val managedEntrypoint = if (hasManagedWaf) {
            section(credentials) { managedEntrypointRules(profile, credentials, zone.id) }
        } else {
            Section<List<JsonElement>>(value = emptyList())
        }
        managedEntrypoint.error?.let {
            warnings += "Managed WAF deployment state unavailable: ${safeError(it, credentials)}"
        }
        rulesets.forEach rulesetLoop@ { ruleset ->
            val id = ruleset.stringValue("id") ?: return@rulesetLoop
            val detail = section(credentials) { call(profile, credentials, "GET", "zones/${zone.id}/rulesets/$id").resultObject() }
            val isManagedWaf = ruleset.stringValue("kind") == "managed" &&
                ruleset.stringValue("phase") == MANAGED_WAF_PHASE
            val managedEnabled = if (isManagedWaf && managedEntrypoint.error == null) {
                val executeRule = managedEntrypoint.value.orEmpty().firstOrNull { it.isExecuteFor(id) }
                executeRule?.asObject()?.booleanValue("enabled") ?: (executeRule != null)
            } else null
            items += FeatureItem(
                id = "ruleset:$id",
                title = ruleset.stringValue("name") ?: ruleset.stringValue("phase") ?: "WAF ruleset",
                subtitle = listOfNotNull(ruleset.stringValue("kind"), ruleset.stringValue("phase")).joinToString(" · "),
                status = if (isManagedWaf) managedEnabled?.let { if (it) "enabled" else "disabled" }
                    ?: "unavailable" else ruleset.stringValue("version"),
                fields = mapOf(
                    "Ruleset ID" to id,
                    "Description" to ruleset.stringValue("description"),
                    "Kind" to ruleset.stringValue("kind"),
                    "Phase" to ruleset.stringValue("phase"),
                    "Managed enabled" to managedEnabled?.toString(),
                    "Ruleset JSON" to detail.value?.toString(),
                ),
            )
            detail.error?.let { warnings += "Rules in ${ruleset.stringValue("name") ?: id} unavailable: ${safeError(it, credentials)}" }
            detail.value?.get("rules").asArray().forEach ruleLoop@ { ruleElement ->
                val rule = ruleElement.asObject() ?: return@ruleLoop
                val ruleId = rule.stringValue("id") ?: return@ruleLoop
                items += FeatureItem(
                    id = "waf-rule:$id:$ruleId",
                    title = rule.stringValue("description")?.ifBlank { "WAF rule" } ?: "WAF rule",
                    subtitle = rule.stringValue("expression") ?: "",
                    status = rule.stringValue("action") ?: rule.booleanValue("enabled")?.let { if (it) "enabled" else "disabled" },
                    fields = mapOf(
                        "Ruleset ID" to id,
                        "Ruleset kind" to ruleset.stringValue("kind"),
                        "Rule ID" to ruleId,
                        "Action" to rule.stringValue("action"),
                        "Enabled" to rule.booleanValue("enabled")?.toString(),
                        "Expression" to rule.stringValue("expression"),
                        "Rule JSON" to rule.toString(),
                    ),
                )
            }
        }

        val pageRules = collectSection(credentials, warnings, "Page rules") {
            listAll(profile, credentials, "zones/${zone.id}/pagerules")
        }
        pageRules.forEach { rule ->
            val id = rule.stringValue("id") ?: return@forEach
            items += FeatureItem(
                id = "page-rule:$id",
                title = rule["targets"].displayValue().ifBlank { "Page rule" },
                subtitle = rule["actions"].displayValue(),
                status = rule.stringValue("status"),
                fields = mapOf(
                    "Priority" to rule.stringValue("priority"),
                    "Status" to rule.stringValue("status"),
                    "Rule JSON" to rule.toString(),
                ),
            )
        }

        val certificates = collectSection(credentials, warnings, "Certificates") {
            listAll(profile, credentials, "zones/${zone.id}/ssl/certificate_packs")
        }
        certificates.forEachIndexed { index, certificate ->
            val id = certificate.stringValue("id") ?: "certificate-$index"
            items += FeatureItem(
                id = "certificate:$id",
                title = certificate.stringValue("type") ?: "SSL certificate",
                subtitle = listOfNotNull(certificate.stringValue("status"), certificate.stringValue("hosts") ?: certificate["hosts"].displayValue())
                    .joinToString(" · "),
                status = certificate.stringValue("status"),
                fields = mapOf("Expires" to certificate.stringValue("expires_on"), "Validation" to certificate.stringValue("validation_method")),
            )
        }

        return FeatureContent(
            title = "Security and settings · ${zone.name}",
            items = items,
            fields = mapOf("Zone" to zone.name, "Zone ID" to zone.id),
            warning = warnings.takeIf { it.isNotEmpty() }?.joinToString("\n"),
        )
    }

    private suspend fun loadAnalytics(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        requestedZoneId: String,
        requestedPeriod: String,
    ): FeatureContent {
        val zone = chooseZone(profile, credentials, requestedZoneId)
        val days = when (requestedPeriod) {
            "1h", "24h" -> null
            "7d" -> 7
            "30d" -> 30
            else -> throw ApiCallException(InfraError(ErrorKind.VALIDATION, "Choose an analytics period of 1h, 24h, 7d, or 30d"))
        }
        val hourlyPeriod = requestedPeriod == "1h" || requestedPeriod == "24h"
        val now = currentEpochMillis()
        val summary = section(credentials) {
            cloudflareGraphql(profile, credentials, analyticsSummaryQuery(zone.id, requestedPeriod, days, now))
        }
        val breakdowns = if (requestedPeriod == "1h") null else section(credentials) {
            cloudflareGraphql(profile, credentials, analyticsBreakdownQuery(zone.id, requestedPeriod, days, now))
        }
        val warnings = mutableListOf<String>()
        summary.error?.let { warnings += analyticsSectionFailure("Traffic totals", it, credentials) }
        breakdowns?.error?.let { warnings += analyticsSectionFailure("Traffic breakdowns", it, credentials) }

        val summaryResponse = summary.value
        val summaryMessages = summaryResponse?.let(::graphqlErrors).orEmpty()
        if (summaryMessages.isNotEmpty()) {
            warnings += analyticsGraphqlWarning("Traffic totals", summaryMessages, credentials)
        }
        val breakdownResponse = breakdowns?.value
        val breakdownMessages = breakdownResponse?.let(::graphqlErrors).orEmpty()
        if (breakdownMessages.isNotEmpty()) {
            warnings += analyticsGraphqlWarning("Traffic breakdowns", breakdownMessages, credentials)
        }

        val summaryZone = summaryResponse?.graphqlZone(zone.id)
        val summaryGroups = if (hourlyPeriod) {
            summaryZone?.get("httpRequests1hGroups").asArray().mapNotNull { it.asObject() }
        } else {
            summaryZone?.get("httpRequests1dGroups").asArray().mapNotNull { it.asObject() }
        }
        val requests = summaryGroups.sumMetric("requests")
        val bandwidth = summaryGroups.sumMetric("bytes")
        val threats = summaryGroups.sumMetric("threats")
        val pageViews = summaryGroups.sumMetric("pageViews")
        val cachedRequests = summaryGroups.sumMetric("cachedRequests")
        val visitorSamples = summaryGroups.map { it["uniq"].asObject()?.longValue("uniques") }
        val visitors = visitorSamples.takeIf { it.isNotEmpty() && it.all { sample -> sample != null } }
            ?.mapNotNull { it }
            ?.maxOrNull()
        val cachedPercent = if (requests != null && requests > 0 && cachedRequests != null) {
            cachedRequests.toDouble() / requests.toDouble() * 100.0
        } else null

        if (summaryGroups.isNotEmpty() && listOf(requests, bandwidth, threats, pageViews, cachedRequests).any { it == null }) {
            warnings += "Some traffic totals are unavailable because Cloudflare returned incomplete metric samples; incomplete totals are omitted."
        }
        if (summaryGroups.isNotEmpty() && visitors == null) {
            warnings += "Unique visitors are unavailable because Cloudflare returned incomplete visitor samples."
        }

        if (summaryResponse != null && summaryMessages.isEmpty() && summaryZone == null) {
            warnings += "Traffic totals unavailable: Cloudflare did not return analytics for the selected zone. Check token permissions and account plan access."
        } else if (summaryGroups.isEmpty() && summary.error == null && summaryMessages.isEmpty()) {
            warnings += "No traffic totals were returned for the selected period. This may mean there is no traffic data yet."
        }
        val breakdownGroupKey = if (requestedPeriod == "24h") "httpRequests1hGroups" else "httpRequests1dGroups"
        if (breakdownResponse != null && breakdownMessages.isEmpty()) {
            val breakdownZone = breakdownResponse.graphqlZone(zone.id)
            if (breakdownZone == null) {
                warnings += "Traffic breakdowns unavailable: Cloudflare did not return analytics for the selected zone. Check token permissions and account plan access."
            } else if (breakdownZone[breakdownGroupKey].asArray().isEmpty()) {
                warnings += "No traffic breakdown data was returned for the selected period. This may mean there is no traffic data yet."
            }
        }
        if (requestedPeriod == "1h") {
            warnings += "Country, status, browser, and content-type breakdowns are available for daily reporting periods."
        }

        val items = mutableListOf<FeatureItem>()
        summaryGroups.forEach { group ->
            val dimension = group["dimensions"].asObject()
            val timestamp = dimension?.stringValue(if (hourlyPeriod) "datetime" else "date") ?: return@forEach
            val sum = group["sum"].asObject()
            val unique = group["uniq"].asObject()?.longValue("uniques")
            items += FeatureItem(
                id = "analytics:period:$timestamp",
                title = timestamp,
                subtitle = listOfNotNull(
                    sum?.longValue("requests")?.let { "$it requests" },
                    sum?.longValue("bytes")?.let { "${formatAnalyticsBytes(it)}" },
                    sum?.longValue("pageViews")?.let { "$it page views" },
                    sum?.longValue("threats")?.let { "$it threats" },
                    unique?.let { "$it visitors" },
                ).joinToString(" · ").ifBlank { "Traffic metrics unavailable for this interval" },
                fields = mapOf(
                    "Reporting interval" to if (hourlyPeriod) "Hourly" else "Daily",
                    "Traffic timestamp" to timestamp,
                    "Traffic requests" to sum?.longValue("requests")?.toString(),
                    "Traffic bytes" to sum?.longValue("bytes")?.toString(),
                    "Traffic page views" to sum?.longValue("pageViews")?.toString(),
                    "Traffic threats" to sum?.longValue("threats")?.toString(),
                    "Traffic visitors" to unique?.toString(),
                ),
            )
        }

        breakdownResponse?.graphqlZone(zone.id)?.get(breakdownGroupKey).asArray()
            .mapNotNull { it.asObject() }
            .let { groups -> items += analyticsDimensionItems(groups) }
        if (requestedPeriod in setOf("7d", "30d")) {
            breakdownResponse?.graphqlZone(zone.id)?.get("httpRequests1hGroups").asArray()
                .mapNotNull { it.asObject() }
                .sortedBy { it["dimensions"].asObject()?.stringValue("datetime") }
                .forEach { group ->
                    val timestamp = group["dimensions"].asObject()?.stringValue("datetime") ?: return@forEach
                    items += FeatureItem(
                        id = "analytics:hour:$timestamp",
                        title = "Recent hourly requests · $timestamp",
                        subtitle = group["sum"].asObject()?.longValue("requests")?.let { "$it requests" },
                    )
                }
        }

        return FeatureContent(
            title = "Analytics · ${zone.name}",
            fields = mapOf(
                "Zone" to zone.name,
                "Zone ID" to zone.id,
                "Period" to "Last $requestedPeriod",
                "Requests" to requests?.toString(),
                "Bandwidth" to bandwidth?.let(::formatAnalyticsBytes),
                "Threats" to threats?.toString(),
                "Page views" to pageViews?.toString(),
                "Unique visitors (busiest interval)" to visitors?.toString(),
                "Cached requests" to cachedRequests?.toString(),
                "Cache hit ratio" to cachedPercent?.let { "${(it * 10).toLong() / 10.0}%" },
            ),
            items = items,
            warning = warnings.distinct().takeIf { it.isNotEmpty() }?.joinToString("\n"),
        )
    }

    private fun analyticsSummaryQuery(zoneId: String, period: String, days: Int?, now: Long): String {
        if (period == "1h" || period == "24h") {
            val hours = if (period == "1h") 1 else 24
            val limit = if (period == "1h") 4 else 24
            val since = isoTimestamp(now - hours * HOUR_MILLIS)
            return "{viewer{zones(filter:{zoneTag:\"$zoneId\"}){" +
                "httpRequests1hGroups(limit:$limit,filter:{datetime_geq:\"$since\"}){" +
                "dimensions{datetime} sum{requests bytes threats pageViews cachedRequests} uniq{uniques}}}}}"
        }
        val dayCount = requireNotNull(days)
        val since = isoTimestamp(now - dayCount * DAY_MILLIS).substringBefore('T')
        return "{viewer{zones(filter:{zoneTag:\"$zoneId\"}){" +
            "httpRequests1dGroups(limit:$dayCount,filter:{date_geq:\"$since\"}){" +
            "dimensions{date} sum{requests bytes threats pageViews cachedRequests} uniq{uniques}}}}}"
    }

    private fun analyticsBreakdownQuery(zoneId: String, period: String, days: Int?, now: Long): String {
        if (period == "24h") {
            val since = isoTimestamp(now - DAY_MILLIS)
            return "{viewer{zones(filter:{zoneTag:\"$zoneId\"}){" +
                "httpRequests1hGroups(limit:24,filter:{datetime_geq:\"$since\"}){" +
                "dimensions{datetime} sum{" +
                "countryMap{clientCountryName requests threats bytes}" +
                "responseStatusMap{edgeResponseStatus requests}" +
                "browserMap{uaBrowserFamily pageViews}" +
                "contentTypeMap{edgeResponseContentTypeName requests bytes}" +
                "}}}}}"
        }
        val dayCount = requireNotNull(days)
        val since = isoTimestamp(now - dayCount * DAY_MILLIS).substringBefore('T')
        val hourSince = isoTimestamp(now - DAY_MILLIS).substringBefore('T') + "T00:00:00Z"
        return "{viewer{zones(filter:{zoneTag:\"$zoneId\"}){" +
            "httpRequests1dGroups(limit:$dayCount,filter:{date_geq:\"$since\"}){" +
            "sum{" +
            "countryMap{clientCountryName requests threats bytes}" +
            "responseStatusMap{edgeResponseStatus requests}" +
            "browserMap{uaBrowserFamily pageViews}" +
            "contentTypeMap{edgeResponseContentTypeName requests bytes}" +
            "}}" +
            "httpRequests1hGroups(limit:48,filter:{datetime_geq:\"$hourSince\"}){" +
            "dimensions{datetime} sum{requests}}" +
            "}}}"
    }

    private suspend fun cloudflareGraphql(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        query: String,
    ): JsonObject {
        val body = json.encodeToString(
            JsonElement.serializer(),
            buildJsonObject { put("query", query) },
        )
        val client = apiClient(profile, credentials)
        val response = try {
            client.request("POST", "graphql", body = body)
        } finally {
            client.close()
        }
        return try {
            json.parseToJsonElement(response).asObject()
                ?: throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare returned an invalid analytics response"))
        } catch (error: ApiCallException) {
            throw error
        } catch (_: Throwable) {
            throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare returned an invalid analytics response"))
        }
    }

    private fun graphqlErrors(response: JsonObject): List<GraphqlError> = response["errors"].asArray()
        .mapNotNull { element ->
            val error = element.asObject() ?: return@mapNotNull null
            val message = error.stringValue("message")
            val code = error["extensions"].asObject()?.stringValue("code") ?: error.stringValue("code")
            if (message.isNullOrBlank() && code.isNullOrBlank()) null else GraphqlError(message, code)
        }
        .take(3)

    private fun JsonObject.graphqlZone(zoneId: String): JsonObject? {
        val zones = this["data"].asObject()?.get("viewer").asObject()?.get("zones").asArray()
            .mapNotNull { it.asObject() }
        return zones.firstOrNull { zone -> zone["zoneTag"].stringValue() == zoneId }
            ?: zones.firstOrNull()?.takeIf { it.stringValue("zoneTag").isNullOrBlank() }
    }

    private fun analyticsSectionFailure(
        sectionName: String,
        error: ApiCallException,
        credentials: CredentialPayload,
    ): String {
        val detail = when {
            error.error.kind == ErrorKind.PERMISSION -> "the API token lacks analytics permission"
            error.error.statusCode == 429 -> "Cloudflare rate-limited this analytics request"
            error.error.kind == ErrorKind.NETWORK -> "the analytics API could not be reached"
            error.error.kind == ErrorKind.SERVER -> "the analytics API is unavailable"
            else -> safeError(error, credentials)
        }
        return "$sectionName unavailable: $detail. Other loaded analytics sections are still shown."
    }

    private fun analyticsGraphqlWarning(
        sectionName: String,
        errors: List<GraphqlError>,
        credentials: CredentialPayload,
    ): String {
        val message = errors.mapNotNull { it.message?.takeIf(String::isNotBlank) }
            .joinToString("; ").let { redact(it, credentials) }
        val codes = errors.mapNotNull { it.code?.takeIf(String::isNotBlank) }
        val codeDetail = analyticsGraphqlCodeDetail(codes)
        val lower = message.lowercase()
        val detail = codeDetail ?: when {
            "permission" in lower || "not authorized" in lower || "unauthorized" in lower ->
                "the API token may lack the Cloudflare analytics permission"
            "plan" in lower || "does not have access to the path" in lower || "not available for this account" in lower ->
                "this analytics dimension may not be available on the Cloudflare account plan"
            "rate limit" in lower || "too many requests" in lower || "throttl" in lower ->
                "Cloudflare rate-limited this analytics request"
            else -> "Cloudflare reported an analytics API error: ${message.ifBlank { codes.joinToString(", ").ifBlank { "unknown error" } }}"
        }
        return "$sectionName partially unavailable: $detail. Other loaded analytics sections are still shown."
    }

    private fun analyticsGraphqlCodeDetail(codes: List<String>): String? {
        val normalized = codes.map { code -> code.lowercase().filter { it.isLetterOrDigit() } }
        val numeric = normalized.mapNotNull { it.toIntOrNull() }.toSet()
        return when {
            numeric.any { it in setOf(9109, 1002, 1003) } || normalized.any { code ->
                code.contains("permission") || code.contains("accessdenied") || code.contains("forbidden") ||
                    code.contains("unauthorized") || code.contains("authorization") || code == "authz"
            } -> "the API token may lack the Cloudflare analytics permission"
            normalized.any { code ->
                code.contains("plan") || code.contains("entitlement") || code.contains("subscription") || code.contains("notentitled")
            } -> "this analytics dimension may not be available on the Cloudflare account plan"
            429 in numeric || 1015 in numeric || normalized.any { code ->
                code.contains("ratelimit") || code.contains("toomanyrequests") || code.contains("throttl")
            } -> "Cloudflare rate-limited this analytics request"
            else -> null
        }
    }

    private fun analyticsDimensionItems(groups: List<JsonObject>): List<FeatureItem> = buildList {
        addAll(aggregateAnalyticsDimension(groups, "countryMap", "clientCountryName", "Country", "requests", "threats", "bytes"))
        addAll(aggregateAnalyticsDimension(groups, "responseStatusMap", "edgeResponseStatus", "HTTP status", "requests"))
        addAll(aggregateAnalyticsDimension(groups, "browserMap", "uaBrowserFamily", "Browser", "pageViews"))
        addAll(aggregateAnalyticsDimension(groups, "contentTypeMap", "edgeResponseContentTypeName", "Content type", "requests", bytesKey = "bytes"))
    }

    private fun aggregateAnalyticsDimension(
        groups: List<JsonObject>,
        mapKey: String,
        labelKey: String,
        dimension: String,
        valueKey: String,
        threatsKey: String? = null,
        bytesKey: String? = null,
    ): List<FeatureItem> {
        data class Metric(val value: Long?, val threats: Long?, val bytes: Long?)
        val aggregated = linkedMapOf<String, Metric>()
        groups.forEach { group ->
            group["sum"].asObject()?.get(mapKey).asArray().forEach rowLoop@ { element ->
                val row = element.asObject() ?: return@rowLoop
                val label = row[labelKey].displayValue().trim()
                if (label.isBlank()) return@rowLoop
                val previous = aggregated[label]
                val value = row.longValue(valueKey)
                val threats = threatsKey?.let { row.longValue(it) }
                val bytes = bytesKey?.let { row.longValue(it) }
                aggregated[label] = Metric(
                    value = if (previous == null) value else previous.value?.let { previousValue -> value?.let { previousValue + it } },
                    threats = if (threatsKey == null) null else if (previous == null) threats
                        else previous.threats?.let { previousValue -> threats?.let { previousValue + it } },
                    bytes = if (bytesKey == null) null else if (previous == null) bytes
                        else previous.bytes?.let { previousValue -> bytes?.let { previousValue + it } },
                )
            }
        }
        return aggregated.entries.sortedByDescending { it.value.value }.map { (label, metric) ->
            FeatureItem(
                id = "analytics:${dimension.lowercase().replace(' ', '-')}:$label",
                title = "$dimension · $label",
                subtitle = metric.value?.let { "$it ${if (valueKey == "pageViews") "page views" else "requests"}" }
                    ?: "$dimension metrics unavailable",
                fields = buildMap {
                    put("Dimension", dimension)
                    put("Value", label)
                    put(if (valueKey == "pageViews") "Page views" else "Requests", metric.value?.toString())
                    if (threatsKey != null) put("Threats", metric.threats?.toString())
                    if (bytesKey != null) put("Bandwidth", metric.bytes?.let(::formatAnalyticsBytes))
                },
            )
        }
    }

    private fun List<JsonObject>.sumMetric(key: String): Long? {
        if (isEmpty()) return null
        val values = map { group -> group["sum"].asObject()?.longValue(key) ?: return null }
        return values.sum()
    }

    private fun JsonObject.longValue(key: String): Long? = this[key]?.let { value ->
        (value as? JsonPrimitive)?.let { primitive -> primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull() }
    }

    private fun formatAnalyticsBytes(bytes: Long): String {
        val units = listOf("B", "KiB", "MiB", "GiB", "TiB")
        var amount = bytes.toDouble()
        var unit = 0
        while (amount >= 1024.0 && unit < units.lastIndex) {
            amount /= 1024.0
            unit += 1
        }
        return "${(amount * 10).toLong() / 10.0} ${units[unit]}"
    }

    private suspend fun createZone(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        parameters: JsonObject,
    ): ActionReceipt {
        val name = parameters.stringValue("name")?.trim().orEmpty()
        val accountId = parameters.stringValue("accountId")?.trim().orEmpty()
        require(name != "@" && isDnsName(name)) { "Enter a valid domain name for the zone" }
        require(accountId.matches(ID_PATTERN)) { "Choose a valid Cloudflare account" }
        val type = parameters.stringValue("type")?.trim()?.lowercase().orEmpty().ifBlank { "full" }
        require(type in setOf("full", "partial")) { "Choose a zone type of full or partial" }
        val body = buildJsonObject {
            put("name", name)
            put("account", buildJsonObject { put("id", accountId) })
            put("type", type)
        }
        val result = call(profile, credentials, "POST", "zones", body).resultObject()
        return receipt("Zone creation requested", result.stringValue("id"))
    }

    private suspend fun deleteZone(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        requireConfirmation(action)
        val zoneId = action.parameters.stringValue("zoneId") ?: action.targetId
        requireId(zoneId, "Select a zone")
        val result = call(profile, credentials, "DELETE", "zones/$zoneId").resultObject()
        return receipt("Zone removed", result.stringValue("id") ?: zoneId)
    }

    private suspend fun setZonePaused(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action, allowTargetId = true)
        val paused = action.id == "zone.pause"
        if (paused) requireConfirmation(action)
        val result = call(profile, credentials, "PATCH", "zones/$zoneId", buildJsonObject { put("paused", paused) }).resultObject()
        return receipt(if (paused) "Zone paused" else "Zone resumed", result.stringValue("id") ?: zoneId)
    }

    private suspend fun writeDnsRecord(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
        update: Boolean,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val recordId = action.targetId ?: action.parameters.stringValue("recordId")
        if (update) requireId(recordId, "Select a DNS record")
        var body = normalizeDnsPayload(action.parameters)
        if (update) {
            val current = call(profile, credentials, "GET", "zones/$zoneId/dns_records/$recordId").resultObject()
            val type = body.stringValue("type")?.uppercase().orEmpty()
            if ("proxied" !in body && type in PROXY_TYPES) {
                current["proxied"]?.let { body = JsonObject(body + ("proxied" to it)) }
            }
        }
        validateDnsRecord(body)
        val method = if (update) "PUT" else "POST"
        val path = "zones/$zoneId/dns_records" + if (update) "/$recordId" else ""
        val result = call(profile, credentials, method, path, body).resultObject()
        return dnsReceipt(
            profile,
            credentials,
            zoneId,
            if (update) "DNS record updated" else "DNS record created",
            result.stringValue("id") ?: recordId,
        )
    }

    private suspend fun deleteDnsRecord(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        requireConfirmation(action)
        val zoneId = actionZoneId(action)
        val recordId = action.targetId ?: action.parameters.stringValue("recordId")
        requireId(recordId, "Select a DNS record")
        val result = call(profile, credentials, "DELETE", "zones/$zoneId/dns_records/$recordId").resultObject()
        return dnsReceipt(profile, credentials, zoneId, "DNS record deleted", result.stringValue("id") ?: recordId)
    }

    private suspend fun setDnsProxy(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val recordId = action.targetId ?: action.parameters.stringValue("recordId")
        requireId(recordId, "Select a DNS record")
        val enabled = action.parameters.booleanValue("proxied")
            ?: action.parameters.booleanValue("enabled")
            ?: throw ApiCallException(InfraError(ErrorKind.VALIDATION, "Choose whether Cloudflare proxy should be enabled"))
        val current = call(profile, credentials, "GET", "zones/$zoneId/dns_records/$recordId").resultObject()
        val type = current.stringValue("type")?.uppercase().orEmpty()
        require(type in PROXY_TYPES) { "Cloudflare proxy controls are available only for A, AAAA, and CNAME records" }
        val update = buildJsonObject {
            setOf("type", "name", "content", "ttl", "comment", "tags", "priority", "data", "settings")
                .forEach { key -> current[key]?.let { put(key, it) } }
            put("proxied", enabled)
        }
        val result = call(profile, credentials, "PUT", "zones/$zoneId/dns_records/$recordId", update).resultObject()
        return dnsReceipt(
            profile,
            credentials,
            zoneId,
            if (enabled) "Proxy enabled" else "Proxy disabled",
            result.stringValue("id") ?: recordId,
        )
    }

    private suspend fun updateZoneSetting(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val settingId = action.parameters.stringValue("settingId")?.trim().orEmpty()
        require(settingId in EDITABLE_SETTINGS) { "This Cloudflare setting is not supported for editing" }
        val rawValue = action.parameters["value"]
        require(rawValue != null && rawValue != JsonNull) { "Enter a setting value" }
        val value = if ((rawValue as? JsonPrimitive)?.isString == true) {
            val text = rawValue.contentOrNull.orEmpty().trim()
            require(text.isNotEmpty()) { "Enter a setting value" }
            runCatching { json.parseToJsonElement(text) }.getOrElse { JsonPrimitive(text) }
        } else rawValue
        val result = call(
            profile,
            credentials,
            "PATCH",
            "zones/$zoneId/settings/$settingId",
            buildJsonObject { put("value", value) },
        ).resultObject()
        return receipt("${settingId.replace('_', ' ')} updated", result.stringValue("id") ?: settingId)
    }

    private suspend fun setDevelopmentMode(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val enabled = action.id == "zone.development.enable"
        val result = call(
            profile,
            credentials,
            "PATCH",
            "zones/$zoneId/settings/development_mode",
            buildJsonObject { put("value", if (enabled) "on" else "off") },
        ).resultObject()
        return receipt(if (enabled) "Development mode enabled" else "Development mode disabled", result.stringValue("id"))
    }

    private suspend fun purgeCache(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        requireConfirmation(action)
        val zoneId = actionZoneId(action)
        val allowed = setOf("purge_everything", "files", "tags", "hosts", "prefixes")
        val payload = JsonObject(action.parameters.filterKeys { it in allowed })
        val everything = payload.booleanValue("purge_everything") == true
        require(everything || payload.keys.any { it in setOf("files", "tags", "hosts", "prefixes") }) {
            "Choose cache files, tags, hosts, prefixes, or purge everything"
        }
        require(!(everything && payload.keys.any { it != "purge_everything" })) {
            "Purge everything cannot be combined with a selective cache purge"
        }
        val result = call(profile, credentials, "POST", "zones/$zoneId/purge_cache", payload).resultObject()
        return receipt("Cache purge accepted", result.stringValue("id") ?: result.stringValue("status"))
    }

    private suspend fun firewallAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val ruleId = action.targetId ?: action.parameters.stringValue("ruleId")
        val path = "zones/$zoneId/firewall/rules" + if (action.id == "firewall.create") "" else "/${requireId(ruleId, "Select a firewall rule")}"
        if (action.id == "firewall.delete") {
            requireConfirmation(action)
            val current = call(profile, credentials, "GET", path).resultObject()
            val filterId = current.stringValue("filter_id") ?: current["filter"].asObject()?.stringValue("id")
            val result = call(profile, credentials, "DELETE", path).resultArray().firstOrNull()?.asObject()
            val cleanup = filterId?.let { id ->
                val remaining = section(credentials) { listAll(profile, credentials, "zones/$zoneId/firewall/rules") }
                when {
                    remaining.error != null -> " The firewall rule was deleted, but its filter could not be checked for safe cleanup."
                    remaining.value.orEmpty().none { rule ->
                        (rule.stringValue("filter_id") ?: rule["filter"].asObject()?.stringValue("id")) == id
                    } -> {
                        val deletedFilter = section(credentials) {
                            call(profile, credentials, "DELETE", "zones/$zoneId/firewall/filters/$id")
                        }
                        if (deletedFilter.error == null) " Its unused filter was also removed."
                        else " The rule was deleted, but the unused filter could not be removed: ${safeError(deletedFilter.error, credentials)}"
                    }
                    else -> " Its filter was retained because another firewall rule uses it."
                }
            }.orEmpty()
            return receipt("Firewall rule deleted.${cleanup}", result?.stringValue("id") ?: ruleId)
        }
        val body = objectPayload(action.parameters, "rule")
        validateFirewallRule(body)
        if (action.id == "firewall.create") {
            val filter = buildJsonObject {
                put("expression", body.stringValue("expression") ?: body["filter"].asObject()?.stringValue("expression").orEmpty())
                put("paused", false)
                body.stringValue("description")?.takeIf { it.isNotBlank() }?.let { put("description", it) }
            }
            val filterResult = call(profile, credentials, "POST", "zones/$zoneId/firewall/filters", JsonArray(listOf(filter)))
                .resultArray().firstOrNull()?.asObject()
                ?: throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare did not return the created firewall filter"))
            val filterId = requireId(filterResult.stringValue("id"), "Cloudflare returned a firewall filter without an ID")
            val firewallRule = buildJsonObject {
                put("filter", buildJsonObject { put("id", filterId) })
                put("action", body.stringValue("action").orEmpty())
                body.stringValue("description")?.takeIf { it.isNotBlank() }?.let { put("description", it) }
                put("paused", body.booleanValue("paused") ?: false)
            }
            val result = try {
                call(profile, credentials, "POST", path, JsonArray(listOf(firewallRule))).resultArray().firstOrNull()?.asObject()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                runCatching { call(profile, credentials, "DELETE", "zones/$zoneId/firewall/filters/$filterId") }
                throw error
            }
            return receipt("Firewall rule created", result?.stringValue("id"))
        }

        val current = call(profile, credentials, "GET", path).resultObject()
        val currentFilter = current["filter"].asObject()
        val filterId = requireId(
            current.stringValue("filter_id") ?: currentFilter?.stringValue("id"),
            "Cloudflare did not return the filter for this firewall rule",
        )
        val expression = body.stringValue("expression") ?: currentFilter?.stringValue("expression")
        val oldExpression = current.stringValue("expression") ?: currentFilter?.stringValue("expression")
        if (!expression.isNullOrBlank() && expression != oldExpression) {
            val filterUpdate = buildJsonObject {
                put("expression", expression)
                currentFilter?.stringValue("description")?.let { put("description", it) }
                put("paused", currentFilter?.booleanValue("paused") ?: false)
            }
            call(profile, credentials, "PUT", "zones/$zoneId/firewall/filters/$filterId", filterUpdate)
        }
        val update = buildJsonObject {
            put("filter", buildJsonObject { put("id", filterId) })
            put("action", body.stringValue("action") ?: current.stringValue("action").orEmpty())
            (body.stringValue("description")?.takeIf { it.isNotBlank() } ?: current.stringValue("description"))?.let { put("description", it) }
            current.booleanValue("paused")?.let { put("paused", it) }
        }
        val result = call(profile, credentials, "PUT", path, update).resultObject()
        return receipt("Firewall rule updated", result.stringValue("id") ?: ruleId)
    }

    private suspend fun pageRuleAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val ruleId = action.targetId ?: action.parameters.stringValue("ruleId")
        val path = "zones/$zoneId/pagerules" + if (action.id == "pagerule.create") "" else "/${requireId(ruleId, "Select a page rule")}"
        if (action.id == "pagerule.delete") {
            requireConfirmation(action)
            val result = call(profile, credentials, "DELETE", path).resultObject()
            return receipt("Page rule deleted", result.stringValue("id") ?: ruleId)
        }
        val body = objectPayload(action.parameters, "rule")
        validatePageRule(body)
        val result = call(
            profile,
            credentials,
            if (action.id == "pagerule.create") "POST" else "PUT",
            path,
            pageRulePayload(body),
        ).resultObject()
        return receipt(if (action.id == "pagerule.create") "Page rule created" else "Page rule updated", result.stringValue("id") ?: ruleId)
    }

    private suspend fun rulesetAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val rulesetId = action.targetId ?: action.parameters.stringValue("rulesetId")
        val creating = action.id == "ruleset.create"
        val validRulesetId = if (creating) null else requireId(rulesetId, "Select a WAF ruleset")
        val path = "zones/$zoneId/rulesets" + if (creating) "" else "/$validRulesetId"
        if (action.id == "ruleset.delete") {
            requireConfirmation(action)
            requireCustomerOwnedRuleset(profile, credentials, zoneId, validRulesetId!!)
            val result = call(profile, credentials, "DELETE", path).resultObject()
            return receipt("WAF ruleset deleted", result.stringValue("id") ?: validRulesetId)
        }
        val body = objectPayload(action.parameters, "ruleset")
        val current = if (creating) null else requireCustomerOwnedRuleset(profile, credentials, zoneId, validRulesetId!!)
        val kind = body.stringValue("kind") ?: current?.stringValue("kind")
        val phase = body.stringValue("phase") ?: current?.stringValue("phase")
        require(kind != null && kind in CUSTOMER_RULESET_KINDS) {
            "Only customer-owned zone or custom rulesets can be created or edited"
        }
        require(!phase.isNullOrBlank()) { "Choose a WAF ruleset phase" }
        if (current != null) {
            require(kind == current.stringValue("kind") && phase == current.stringValue("phase")) {
                "A customer ruleset's kind and phase cannot be changed"
            }
        }
        val rules = body["rules"] ?: current?.get("rules")
        if (creating || body["rules"] != null) {
            require(rules is JsonArray) { "Provide the WAF rules as a JSON array" }
        }
        rules.asArray().forEach { rule ->
            require(rule.asObject() != null) { "Each WAF rule must be a JSON object" }
            validateWafRule(rule.asObject()!!)
        }
        val payload = if (current == null) {
            rulesetPayload(JsonObject(body + mapOf("kind" to JsonPrimitive(kind!!), "phase" to JsonPrimitive(phase!!))))
        } else {
            buildJsonObject {
                listOf("name", "description", "kind", "phase", "rules").forEach { key ->
                    val value = body[key] ?: current[key]
                    if (value != null) put(key, value)
                }
            }
        }
        val result = call(profile, credentials, if (creating) "POST" else "PUT", path, payload).resultObject()
        return receipt(if (creating) "WAF ruleset created" else "WAF ruleset updated", result.stringValue("id") ?: validRulesetId)
    }

    private suspend fun rulesetRuleAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val rulesetId = requireId(action.parameters.stringValue("rulesetId"), "Select a WAF ruleset")
        requireCustomerOwnedRuleset(profile, credentials, zoneId, rulesetId)
        val ruleId = action.targetId ?: action.parameters.stringValue("ruleId")
        val path = "zones/$zoneId/rulesets/$rulesetId/rules" +
            if (action.id == "ruleset.rule.create") "" else "/${requireId(ruleId, "Select a WAF rule")}"
        if (action.id == "ruleset.rule.delete") {
            requireConfirmation(action)
            val result = call(profile, credentials, "DELETE", path).resultObject()
            return receipt("WAF rule deleted", result.stringValue("id") ?: ruleId)
        }
        val body = objectPayload(action.parameters, "rule")
        validateWafRule(body)
        val creating = action.id == "ruleset.rule.create"
        val result = call(profile, credentials, if (creating) "POST" else "PUT", path, wafRulePayload(body)).resultObject()
        return receipt(if (creating) "WAF rule created" else "WAF rule updated", result.stringValue("id") ?: ruleId)
    }

    private suspend fun setManagedRulesetEnabled(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): ActionReceipt {
        val zoneId = actionZoneId(action)
        val rulesetId = requireId(
            action.parameters.stringValue("rulesetId") ?: action.targetId,
            "Select a managed WAF ruleset",
        )
        val ruleset = call(profile, credentials, "GET", "zones/$zoneId/rulesets/$rulesetId").resultObject()
        require(ruleset.stringValue("kind") == "managed") {
            "Managed WAF enable and disable actions apply only to Cloudflare-managed rulesets"
        }
        val phase = ruleset.stringValue("phase")
        require(phase == MANAGED_WAF_PHASE) {
            "This managed ruleset does not use the supported WAF phase entrypoint"
        }

        val existingRules = managedEntrypointRules(profile, credentials, zoneId)
        val enabled = action.id == "ruleset.managed.enable"
        val hasMatchingExecute = existingRules.any { it.isExecuteFor(rulesetId) }
        val nextRules = if (hasMatchingExecute) {
            existingRules.map { rule ->
                if (rule.isExecuteFor(rulesetId)) {
                    val current = rule.asObject() ?: return@map rule
                    JsonObject(current + ("enabled" to JsonPrimitive(enabled)))
                } else rule
            }
        } else {
            existingRules + buildJsonObject {
                put("action", "execute")
                put("action_parameters", buildJsonObject { put("id", rulesetId) })
                put("expression", "true")
                put("description", "Managed WAF ruleset")
                put("enabled", enabled)
            }
        }
        val entrypoint = call(
            profile,
            credentials,
            "PUT",
            "zones/$zoneId/rulesets/phases/$MANAGED_WAF_PHASE/entrypoint",
            buildJsonObject { put("rules", JsonArray(nextRules)) },
        ).resultObject()
        return receipt(
            if (enabled) "Managed WAF ruleset enabled" else "Managed WAF ruleset disabled",
            entrypoint.stringValue("id") ?: rulesetId,
        )
    }

    private suspend fun requireCustomerOwnedRuleset(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        zoneId: String,
        rulesetId: String,
    ): JsonObject {
        val ruleset = call(profile, credentials, "GET", "zones/$zoneId/rulesets/$rulesetId").resultObject()
        val kind = ruleset.stringValue("kind")?.lowercase()
        require(kind != null && kind in CUSTOMER_RULESET_KINDS) {
            if (kind == "managed") {
                "Cloudflare-managed rulesets cannot be edited or deleted directly; use the managed WAF enable or disable action"
            } else {
                "This ruleset is provider-owned or its ownership could not be verified"
            }
        }
        return ruleset
    }

    private suspend fun managedEntrypointRules(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        zoneId: String,
    ): List<JsonElement> = try {
        call(
            profile,
            credentials,
            "GET",
            "zones/$zoneId/rulesets/phases/$MANAGED_WAF_PHASE/entrypoint",
        ).resultObject()["rules"].asArray()
    } catch (error: ApiCallException) {
        if (isMissingEntrypoint(error)) emptyList() else throw error
    }

    private fun isMissingEntrypoint(error: ApiCallException): Boolean {
        val message = error.error.message.lowercase()
        return "10003" in message || "could not find entrypoint" in message
    }

    private fun JsonElement.isExecuteFor(rulesetId: String): Boolean {
        val rule = asObject() ?: return false
        return rule.stringValue("action") == "execute" &&
            rule["action_parameters"].asObject()?.stringValue("id") == rulesetId
    }

    private suspend fun chooseZone(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        requestedId: String,
    ): ZoneRef {
        val zones = listAll(profile, credentials, "zones")
        val zone = if (requestedId.isNotBlank()) {
            requireId(requestedId, "Select a valid Cloudflare zone")
            zones.firstOrNull { it.stringValue("id") == requestedId }
        } else zones.firstOrNull()
        if (zone == null) {
            throw ApiCallException(
                InfraError(
                    ErrorKind.VALIDATION,
                    if (requestedId.isNotBlank()) "The selected zone is not available to this token" else "No accessible Cloudflare zone was found",
                ),
            )
        }
        val id = zone.stringValue("id") ?: throw ApiCallException(InfraError(ErrorKind.VALIDATION, "Cloudflare returned a zone without an ID"))
        return ZoneRef(id, zone.stringValue("name") ?: id)
    }

    private suspend fun listAll(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        path: String,
    ): List<JsonObject> {
        val items = mutableListOf<JsonObject>()
        var page = 1
        var totalPages = 1
        do {
            val envelope = call(profile, credentials, "GET", "$path?per_page=100&page=$page")
            items += envelope.resultArray().mapNotNull { it.asObject() }
            val info = envelope["result_info"].asObject()
            totalPages = info?.intValue("total_pages") ?: if (envelope.resultArray().size >= 100) page + 1 else page
            page += 1
            if (page > 1001) throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare pagination exceeded 1000 pages"))
        } while (page <= totalPages)
        return items
    }

    private suspend fun call(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        method: String,
        path: String,
        body: JsonElement? = null,
    ): JsonObject {
        val client = apiClient(profile, credentials)
        val response = try {
            client.request(
                method = method,
                path = path,
                body = body?.let { json.encodeToString(JsonElement.serializer(), it) },
            )
        } finally {
            client.close()
        }
        // The SAML certificate download endpoint returns application/x-pem-file
        // instead of the usual JSON envelope. Wrap it for the Zero Trust action
        // layer while preserving the normal Cloudflare error handling below.
        if (method == "GET" && path.contains("/access/saml_certificates/") && path.endsWith("/pem") &&
            response.contains("-----BEGIN CERTIFICATE-----")
        ) {
            return buildJsonObject {
                put("success", true)
                put("result", buildJsonObject { put("pem", response) })
            }
        }
        val envelope = try {
            json.parseToJsonElement(response).asObject()
                ?: throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare returned an invalid response"))
        } catch (error: ApiCallException) {
            throw error
        } catch (_: Throwable) {
            throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare returned an invalid response"))
        }
        if (envelope["success"].booleanValue() == false) {
            val errors = envelope["errors"].asArray().mapNotNull { it.asObject() }
            val message = errors.mapNotNull { it.stringValue("message") }.take(3)
                .joinToString("; ").ifBlank { "Cloudflare rejected the request" }
            val codes = errors.mapNotNull { it.intValue("code") }
            val kind = when {
                codes.any { it == 10000 || it == 10001 } -> ErrorKind.AUTHENTICATION
                codes.any { it == 9109 || it == 1002 || it == 1003 } -> ErrorKind.PERMISSION
                else -> ErrorKind.VALIDATION
            }
            throw ApiCallException(InfraError(kind, message, retryable = false))
        }
        return envelope
    }

    private fun apiClient(profile: ConnectionProfile, credentials: CredentialPayload): JsonApiClient {
        val endpoint = parseEndpoint(profile.endpoint)
        require(endpoint.host.equals(CLOUDFLARE_API_HOST, ignoreCase = true) && endpoint.basePath.trimEnd('/') == "/client/v4") {
            "Cloudflare connections must use the official Cloudflare API v4 endpoint"
        }
        val accessId = credentials.cloudflareAccessClientId.trim()
        val accessSecret = credentials.cloudflareAccessClientSecret.trim()
        require(accessId.isEmpty() == accessSecret.isEmpty()) {
            "Provide both Cloudflare Access client ID and client secret, or leave both empty"
        }
        require(accessId.none { it == '\r' || it == '\n' } && accessSecret.none { it == '\r' || it == '\n' }) {
            "Cloudflare Access credentials contain invalid characters"
        }
        return JsonApiClient(
            profile = profile,
            defaultHeaders = buildMap {
                put("Authorization", "Bearer ${credentials.apiToken.trim()}")
                if (accessId.isNotEmpty()) {
                    put("CF-Access-Client-Id", accessId)
                    put("CF-Access-Client-Secret", accessSecret)
                }
            },
        )
    }

    private fun zeroTrust(profile: ConnectionProfile, credentials: CredentialPayload): CloudflareZeroTrust =
        CloudflareZeroTrust { method, path, body -> call(profile, credentials, method, path, body) }

    private fun validateCredentials(credentials: CredentialPayload) {
        require(credentials.apiToken.isNotBlank()) { "Enter a Cloudflare API token" }
        require(credentials.apiToken.none { it == '\r' || it == '\n' }) { "The Cloudflare API token contains invalid characters" }
        require(credentials.cloudflareAccessClientId.isBlank() == credentials.cloudflareAccessClientSecret.isBlank()) {
            "Provide both Cloudflare Access client ID and client secret, or leave both empty"
        }
    }

    private suspend fun <T> guarded(credentials: CredentialPayload, block: suspend () -> T): InfraResult<T> = try {
        InfraResult.Success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: ApiCallException) {
        InfraResult.Failure(error.error.copy(message = redact(error.error.message, credentials)))
    } catch (error: NetworkException) {
        InfraResult.Failure(InfraError(ErrorKind.NETWORK, redact(error.message ?: "Cloudflare request failed", credentials), retryable = true))
    } catch (error: IllegalArgumentException) {
        InfraResult.Failure(InfraError(ErrorKind.VALIDATION, redact(error.message ?: "Invalid Cloudflare request", credentials)))
    } catch (error: Throwable) {
        InfraResult.Failure(InfraError(ErrorKind.UNKNOWN, redact(error.message ?: "Cloudflare request failed", credentials)))
    }

    private suspend fun <T> section(credentials: CredentialPayload, block: suspend () -> T): Section<T> = try {
        Section(value = block())
    } catch (error: Throwable) {
        if (error is CancellationException) throw error
        Section(error = when (error) {
            is ApiCallException -> error
            is NetworkException -> ApiCallException(InfraError(ErrorKind.NETWORK, redact(error.message ?: "Network request failed", credentials), retryable = true))
            is IllegalArgumentException -> ApiCallException(InfraError(ErrorKind.VALIDATION, redact(error.message ?: "Invalid request", credentials)))
            else -> ApiCallException(InfraError(ErrorKind.UNKNOWN, redact(error.message ?: "Request failed", credentials)))
        })
    }

    private suspend fun <T> collectSection(
        credentials: CredentialPayload,
        warnings: MutableList<String>,
        title: String,
        block: suspend () -> List<T>,
    ): List<T> {
        val result = section(credentials, block)
        result.error?.let { warnings += "$title unavailable: ${safeError(it, credentials)}" }
        return result.value.orEmpty()
    }

    private fun safeError(error: ApiCallException, credentials: CredentialPayload): String = redact(error.error.message, credentials)

    private fun redact(message: String, credentials: CredentialPayload): String = listOf(
        credentials.apiToken,
        credentials.apiToken.trim(),
        credentials.apiSecret,
        credentials.password,
        credentials.cloudflareAccessClientId,
        credentials.cloudflareAccessClientSecret,
    ).filter { it.isNotBlank() }.fold(message) { result, secret -> result.replace(secret, "[redacted]") }

    private fun actionZoneId(action: PanelAction, allowTargetId: Boolean = false): String = requireId(
        action.parameters.stringValue("zoneId") ?: action.parameters.stringValue("zone_id")
            ?: if (allowTargetId) action.targetId else null,
        "Select a Cloudflare zone",
    )

    private fun requireConfirmation(action: PanelAction) {
        if (action.parameters.booleanValue("confirmed") != true) {
            throw ApiCallException(InfraError(ErrorKind.VALIDATION, "Confirm this Cloudflare action before continuing"))
        }
    }

    private fun requireId(value: String?, message: String): String {
        require(!value.isNullOrBlank() && value.matches(ID_PATTERN)) { message }
        return value
    }

    private fun normalizeDnsPayload(parameters: JsonObject): JsonObject {
        val nested = parameters["record"].asObject()
        val source = nested ?: parameters
        val allowed = setOf("type", "name", "content", "ttl", "proxied", "priority", "comment", "tags", "data", "settings", "meta")
        val values = source.filterKeys { it in allowed }.toMutableMap()
        source.stringValue("type")?.let { values["type"] = JsonPrimitive(it.trim().uppercase()) }
        source.stringValue("name")?.let { values["name"] = JsonPrimitive(it.trim()) }
        source.stringValue("content")?.let { values["content"] = JsonPrimitive(it.trim()) }
        listOf("ttl", "priority").forEach { key ->
            source[key]?.let { value ->
                val raw = value.stringValue()?.trim().orEmpty()
                if (raw.isBlank()) return@forEach
                val parsed = raw.toIntOrNull()
                    ?: throw ApiCallException(InfraError(ErrorKind.VALIDATION, "$key must be a whole number"))
                values[key] = JsonPrimitive(parsed)
            }
        }
        source["proxied"]?.let { value ->
            value.booleanValue()?.let { values["proxied"] = JsonPrimitive(it) }
                ?: throw ApiCallException(InfraError(ErrorKind.VALIDATION, "Proxy status must be true or false"))
        }
        val type = values["type"].stringValue()?.uppercase()
        if (type !in PROXY_TYPES && values["proxied"].booleanValue() == false) values.remove("proxied")
        if (values["comment"].stringValue().isNullOrBlank()) values.remove("comment")
        return JsonObject(values)
    }

    private fun validateDnsRecord(body: JsonObject) {
        val type = body.stringValue("type")?.uppercase().orEmpty()
        require(type in DNS_TYPES) { "Choose a supported DNS record type" }
        val name = body.stringValue("name")?.trim().orEmpty()
        require(isDnsName(name)) { "Enter a valid DNS record name" }
        val content = body.stringValue("content")?.trim().orEmpty()
        require(content.isNotEmpty()) { "Enter the DNS record content" }
        when (type) {
            "A" -> require(isIpv4(content)) { "Enter a valid IPv4 address for an A record" }
            "AAAA" -> require(isIpv6(content)) { "Enter a valid IPv6 address for an AAAA record" }
            "CNAME" -> require(isDnsName(content)) { "Enter a valid CNAME target" }
            "MX" -> {
                require(isDnsName(content)) { "Enter a valid mail server hostname for an MX record" }
                val priority = body.intValue("priority")
                require(priority != null && priority in 0..65535) { "Enter an MX priority from 0 to 65535" }
            }
        }
        body.intValue("ttl")?.let { require(it == 1 || it in 60..86400) { "TTL must be automatic (1) or between 60 and 86400 seconds" } }
        val proxy = body.booleanValue("proxied")
        require(proxy != true || type in PROXY_TYPES) {
            "Cloudflare proxy controls are available only for A, AAAA, and CNAME records"
        }
    }

    private fun validateFirewallRule(body: JsonObject) {
        val expression = body.stringValue("expression") ?: body["filter"].asObject()?.stringValue("expression")
        require(!expression.isNullOrBlank()) { "Enter a firewall expression" }
        val action = body.stringValue("action")
        require(!action.isNullOrBlank() && action in FIREWALL_ACTIONS) { "Choose a supported firewall action" }
    }

    private fun validatePageRule(body: JsonObject) {
        require(body["targets"].asArray().isNotEmpty()) { "Add at least one page rule target" }
        require(body["actions"].asArray().isNotEmpty()) { "Add at least one page rule action" }
        require(body["targets"].asArray().all { it.asObject() != null }) { "Each page rule target must be a JSON object" }
        require(body["actions"].asArray().all { it.asObject()?.stringValue("id").isNullOrBlank().not() }) {
            "Each page rule action must be an object with an action ID"
        }
        val priority = body.intValue("priority")
        require(priority != null && priority > 0) { "Enter a page rule priority greater than zero" }
        body.stringValue("status")?.let { require(it in setOf("active", "disabled")) { "Choose active or disabled page rule status" } }
    }

    private fun pageRulePayload(body: JsonObject): JsonObject = JsonObject(
        body.filterKeys { it in setOf("targets", "actions", "status") } +
            body.intValue("priority")?.let { mapOf("priority" to JsonPrimitive(it)) }.orEmpty(),
    )

    private fun rulesetPayload(body: JsonObject): JsonObject = JsonObject(
        body.filterKeys { it in setOf("name", "description", "kind", "phase", "rules") },
    )

    private fun wafRulePayload(body: JsonObject): JsonObject = JsonObject(
        body.filterKeys { it !in setOf("id", "version", "last_updated", "created_on", "modified_on") },
    )

    private fun objectPayload(parameters: JsonObject, nestedKey: String): JsonObject {
        val raw = parameters[nestedKey]
        val nested = raw.asObject() ?: raw.stringValue()?.let { text ->
            val parsed = try {
                json.parseToJsonElement(text)
            } catch (_: Throwable) {
                throw ApiCallException(InfraError(ErrorKind.VALIDATION, "$nestedKey must contain a valid JSON object"))
            }
            parsed.asObject()
                ?: throw ApiCallException(InfraError(ErrorKind.VALIDATION, "$nestedKey must contain a JSON object"))
        }
        return nested ?: JsonObject(
            parameters.filterKeys {
                it !in setOf("zoneId", "zone_id", "ruleId", "rulesetId", "confirmed", nestedKey)
            },
        )
    }

    private fun validateWafRule(rule: JsonObject) {
        require(!rule.stringValue("expression").isNullOrBlank()) { "Enter a WAF rule expression" }
        require(!rule.stringValue("action").isNullOrBlank()) { "Choose a WAF rule action" }
        rule["enabled"]?.let { require(it.booleanValue() != null) { "WAF rule enabled must be true or false" } }
    }

    private fun receipt(message: String, operationId: String?): ActionReceipt = ActionReceipt(
        operationId = operationId,
        message = message,
        completed = true,
    )

    private suspend fun dnsReceipt(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        zoneId: String,
        message: String,
        operationId: String?,
    ): ActionReceipt {
        val refreshed = section(credentials) { listAll(profile, credentials, "zones/$zoneId/dns_records") }
        val suffix = refreshed.error?.let { "The change succeeded, but the record list could not be refreshed: ${safeError(it, credentials)}" }
            ?: "The DNS record list was refreshed."
        return receipt("$message. $suffix", operationId)
    }

    private fun demoRejected(): InfraResult.Failure = InfraResult.Failure(
        InfraError(ErrorKind.VALIDATION, "Demo profiles use the local demo adapter and cannot make Cloudflare API requests"),
    )

    private data class ZoneRef(val id: String, val name: String)

    private data class GraphqlError(val message: String?, val code: String?)

    private data class Section<T>(val value: T? = null, val error: ApiCallException? = null)

    private fun JsonObject.resultObject(): JsonObject = this["result"].asObject()
        ?: throw ApiCallException(InfraError(ErrorKind.SERVER, "Cloudflare returned an unexpected response"))

    private fun JsonObject.resultArray(): List<JsonElement> = this["result"].asArray()

    private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

    private fun JsonElement?.asArray(): List<JsonElement> = (this as? JsonArray)?.toList().orEmpty()

    private fun JsonElement?.stringValue(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.stringValue(key: String): String? = this[key].stringValue()

    private fun JsonObject.booleanValue(key: String): Boolean? = this[key].booleanValue()

    private fun JsonElement?.booleanValue(): Boolean? = (this as? JsonPrimitive)?.let { primitive ->
        primitive.booleanOrNull ?: primitive.contentOrNull?.toBooleanStrictOrNull()
    }

    private fun JsonObject.intValue(key: String): Int? = (this[key] as? JsonPrimitive)?.let { primitive ->
        primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
    }

    private fun JsonElement?.displayValue(): String = when (this) {
        null, JsonNull -> ""
        is JsonPrimitive -> contentOrNull.orEmpty()
        is JsonObject, is JsonArray -> toString()
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                !(part.length > 1 && part.startsWith('0')) && part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    private fun isIpv6(value: String): Boolean {
        if (!value.contains(':') || value.contains(":::")) return false
        var address = value
        if ('.' in address) {
            val separator = address.lastIndexOf(':')
            if (separator < 0) return false
            val ipv4 = address.substring(separator + 1)
            if (!isIpv4(ipv4)) return false
            val octets = ipv4.split('.').map { it.toInt() }
            val high = ((octets[0] shl 8) or octets[1]).toString(16)
            val low = ((octets[2] shl 8) or octets[3]).toString(16)
            address = address.substring(0, separator + 1) + high + ":" + low
        }
        if (!address.all { it in "0123456789abcdefABCDEF:" }) return false
        val compressed = "::" in address
        if (compressed && address.indexOf("::") != address.lastIndexOf("::")) return false
        val groups = address.split(':').filter { it.isNotEmpty() }
        if (groups.any { it.length !in 1..4 }) return false
        return if (compressed) groups.size < 8 else groups.size == 8
    }

    private fun isDnsName(value: String): Boolean {
        if (value == "@") return true
        if (value.isBlank() || value.any { it.isWhitespace() || it == '/' }) return false
        val name = value.removeSuffix(".")
        if (name.length > 253 || name.isBlank()) return false
        return name.split('.').withIndex().all { (index, label) ->
            label == "*" && index == 0 ||
                label.length in 1..63 &&
                label.first() != '-' && label.last() != '-' &&
                label.all { it.isLetterOrDigit() || it == '-' || it == '_' }
        }
    }

    private fun isoTimestamp(epochMillis: Long): String {
        val epochDay = floorDiv(epochMillis, DAY_MILLIS)
        var remaining = epochMillis - epochDay * DAY_MILLIS
        val hour = (remaining / 3_600_000L).toInt()
        remaining %= 3_600_000L
        val minute = (remaining / 60_000L).toInt()
        remaining %= 60_000L
        val second = (remaining / 1_000L).toInt()
        val millis = (remaining % 1_000L).toInt()

        // Gregorian civil-date conversion, independent of JVM-only date APIs.
        val z = epochDay + 719468L
        val era = if (z >= 0) z / 146097L else (z - 146096L) / 146097L
        val dayOfEra = (z - era * 146097L).toInt()
        val yearOfEra = (dayOfEra - dayOfEra / 1460 + dayOfEra / 36524 - dayOfEra / 146096) / 365
        var year = yearOfEra + era.toInt() * 400
        val dayOfYear = dayOfEra - (365 * yearOfEra + yearOfEra / 4 - yearOfEra / 100)
        val monthPrime = (5 * dayOfYear + 2) / 153
        val day = dayOfYear - (153 * monthPrime + 2) / 5 + 1
        val month = monthPrime + if (monthPrime < 10) 3 else -9
        if (month <= 2) year += 1
        return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}T" +
            "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}:${second.toString().padStart(2, '0')}." +
            "${millis.toString().padStart(3, '0')}Z"
    }

    private fun floorDiv(value: Long, divisor: Long): Long {
        val quotient = value / divisor
        val remainder = value % divisor
        return if (remainder != 0L && (value xor divisor) < 0) quotient - 1 else quotient
    }

    private companion object {
        const val CLOUDFLARE_API_HOST = "api.cloudflare.com"
        val ZERO_TRUST_FEATURES = setOf(
            "zero-trust", "access-apps", "access-application", "access-policies", "access-groups",
            "identity-providers", "identity-provider", "access-users", "access-user", "access-logs",
            "access-jit-requests", "access-jit-request",
            "scim-users", "scim-groups", "scim-logs", "service-tokens", "device-posture", "posture-integrations",
            "organization", "organization-doh", "organization-trust-settings", "gateway-ssh-settings",
            "device-management", "warp-devices", "warp-device", "warp-registrations", "warp-registration",
            "warp-device-profiles", "warp-device-profile", "warp-split-tunnel", "warp-fallback-domains",
            "mcp-servers", "mcp-server", "mcp-portals", "mcp-portal", "mcp-portal-server",
            "dlp-management", "dlp-profiles", "dlp-profile", "dlp-custom-entries", "dlp-entry",
            "dlp-data-classes", "dlp-data-class", "dlp-limits", "dlp-settings",
            "access-management", "access-policy-tests", "access-policy-test", "access-policy-test-users", "access-bookmarks", "access-bookmark",
            "access-custom-pages", "access-custom-page", "access-certificates", "access-certificate", "access-certificate-settings", "access-short-lived-cas",
            "access-federation-grants", "access-federation-grant", "access-tags", "access-tag", "access-populations", "access-population",
            "access-population-users", "access-population-user", "access-gateway-ca", "access-gateway-ca-certificate", "access-keys",
            "access-saml-certificates", "access-saml-certificate", "gateway-management", "gateway-locations", "gateway-location",
            "gateway-profiles", "gateway-profile", "gateway-logging", "gateway-pacfiles", "gateway-pacfile", "gateway-proxy-endpoints",
            "gateway-proxy-endpoint", "gateway-certificates", "gateway-certificate", "gateway-configuration", "gateway-operations", "gateway-operation",
            "gateway-policies", "gateway-lists", "gateway-list", "tunnels", "tunnel",
        )
        const val MANAGED_WAF_PHASE = "http_request_firewall_managed"
        const val HOUR_MILLIS = 3_600_000L
        const val DAY_MILLIS = 86_400_000L
        val ID_PATTERN = Regex("[A-Za-z0-9_-]{1,128}")
        val CUSTOMER_RULESET_KINDS = setOf("zone", "custom")
        val PROXY_TYPES = setOf("A", "AAAA", "CNAME")
        val DNS_TYPES = setOf("A", "AAAA", "CNAME", "MX", "TXT")
        val EDITABLE_SETTINGS = setOf(
            "ssl", "security_level", "always_use_https", "min_tls_version", "automatic_https_rewrites",
            "browser_cache_ttl", "browser_check", "development_mode",
        )
        val FIREWALL_ACTIONS = setOf("block", "challenge", "js_challenge", "managed_challenge", "allow", "log", "skip")
    }
}
