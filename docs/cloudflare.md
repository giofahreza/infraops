# InfraOps Cloudflare integration specification

## Scope

InfraOps shall manage Cloudflare accounts and zones using a user-provided API token. Cloudflare is an account and edge-service integration; it shall not be represented as a server with CPU, memory, or host uptime metrics.

## Connection and account access

- **CF-001:** Accept an API token and verify it before saving the connection.
- **CF-002:** Explain that the token must grant access to the intended accounts, zones, and operations.
- **CF-003:** List accessible accounts and zones and show a useful account/zone summary.
- **CF-004:** Support adding and removing zones only when the token and account permit those operations.

## DNS management

- **CF-010:** List DNS records for a selected zone, with record type, name, content, TTL, and proxy state when returned by the API.
- **CF-011:** Create, edit, and delete record types supported by the integration.
- **CF-012:** Allow proxy status changes only for record types Cloudflare can proxy.
- **CF-013:** Validate required fields and type-specific values before submitting changes; show API validation errors in context.
- **CF-014:** Refresh the zone's record list after a successful change and clearly report failed changes.

## Security and zone controls

- **CF-020:** Display supported firewall/WAF rules and permit supported rule management operations.
- **CF-021:** Display supported zone security settings and certificates/SSL information.
- **CF-022:** Display and manage page rules where available to the account and API.
- **CF-023:** Display supported zone settings, including SSL mode, and allow changes supported by the API.
- **CF-024:** Allow a zone to be paused/unpaused and development mode to be enabled/disabled where available.
- **CF-025:** Allow cache purging for a selected zone and clearly confirm completion or failure.

## Analytics

- **CF-030:** Show zone traffic analytics and supported breakdowns for available traffic or security dimensions.
- **CF-031:** Identify the selected zone and reporting period on analytics views.
- **CF-032:** Distinguish an empty result from an unavailable analytics API, missing permission, or plan limitation.

## Zero Trust Access and Gateway

- **CF-040:** List the Zero Trust accounts available to the API token and provide separate entry points for Access administration and Gateway configuration.
- **CF-041:** Create, edit, inspect, and delete supported Access applications, including their application settings, identity-provider selection, tags, and advanced options.
- **CF-042:** Create, edit, delete, test, and convert application policies to reusable policies. Show application policies in Cloudflare's execution groups: Service Auth and Bypass first, then Block and Allow; order by precedence within each group. Provide concise inputs for common selectors and accept validated Cloudflare JSON arrays for advanced selectors.
- **CF-043:** Let an application attach and detach account-level reusable policies. Keep reusable policy references separate from application-specific policies, since Cloudflare does not allow both modes on one application.
- **CF-044:** Collapse raw application and policy JSON by default while keeping it available on demand for inspection and copying.
- **CF-045:** Provide supported Access user, group, identity-provider, service-token, device-posture, organization, session, SCIM, and request-log management flows.
- **CF-046:** Provide supported Gateway policy, list, configuration, logging, certificate, location, profile, PAC file, and tunnel management flows.
- **CF-047:** List WARP physical devices and registrations with cursor pagination, expose supported device and registration details, replace a device's full tag set with validated text values, and delete selected devices or registrations with exact-ID confirmation.
- **CF-048:** List the default and custom WARP device settings profiles, edit supported profile settings, and replace profile split tunnel inclusion or exclusion lists with validated route entries. Allow custom profile deletion with exact-ID confirmation and provide Cloudflare's exclusion reset operation.
- **CF-049:** Show each profile's Local Domain Fallback entries, replace the complete list with validated suffixes and DNS server addresses, and reset default or custom profile lists to Cloudflare's defaults.
- **CF-050:** Test proposed inline Access policies with the common policy editor, or select an account-level reusable policy. Validate reusable policy membership against the selected account before submitting, and keep inline testing available when reusable choices cannot be loaded.
- **CF-051:** Review account-wide Just-in-Time Access request history with request status, requester, application, purpose, approvals, expiration, and a chronological lifecycle timeline. Treat the documented log endpoints as read-only.
- **CF-052:** Manage service-token expiry and client-secret rotation as separate operations. Show rotated secrets once, flag leak-reported tokens prominently, prevent re-enabling them before rotation, and keep token identifiers and leak details collapsed until requested.
- **CF-053:** Explain Access policy execution in plain language. Application policy lists show Service Auth and Bypass before Block and Allow, with precedence ordering inside each group; summarize the stages visually, translate API decision values into readable labels in policy cards and editors while preserving the original values on submission, explain default deny when no policies exist, and clarify that the first matching Allow or Block ends evaluation.
- **CF-054:** Provide account-level DLP management for profiles, custom regex detections, data classes, usage limits, and DLP settings. Keep predefined profiles read only, validate custom regexes with Cloudflare before saving, show configured quota use as accessible progress bars, and warn that payload logging can retain matched content. Update account settings with PATCH so omitted fields remain unchanged.
- **CF-055:** Show Access users' active sessions, failed sign-ins, and enrolled passkeys with independent permission-aware loading. Let users open session details and remove a selected passkey only after confirming its exact authenticator ID.
- **CF-056:** Group Zero Trust destinations by the task area on a compact, searchable account home while retaining direct access to every supported destination.
- **CF-057:** Edit common Access group selectors as readable `selector:value` rules and accept Cloudflare JSON arrays for advanced selectors. Preserve advanced rules during edits; leave unchanged fields intact and allow `[]` to clear a rule list.
- **CF-058:** Filter Access request rows by Allow, Deny, or other decisions and show counts for each choice without changing the source request data.
- **CF-059:** Show Gateway rule expiration details and expose Cloudflare's expiration reset only when the rule has both an expiry and a default duration. Confirm the action and explain that it restarts the default duration.
- **CF-060:** Show Access and Gateway seat assignments on Access users. Let users with a Cloudflare seat ID update both assignments through the seats API, prefill current values, confirm changes, and clearly explain that turning both seats off removes the user from the Zero Trust seat.
- **CF-061:** Show and manage organization MFA methods, MFA and IdP matching session durations, required FIDO2 AAGUIDs, and PIV key requirements. Preserve unedited nested settings and unknown values when patching the organization; validate Cloudflare-supported durations, UUIDs, key policies, and key-size/type combinations. Require typed confirmation before clearing either nested configuration, and summarize active settings in readable labels.

## Acceptance criteria

1. A user can verify a token and see only accounts/zones available to it.
2. A supported DNS record can be created, updated, and deleted, with form validation and a visible result.
3. Proxy controls are unavailable for unsupported DNS record types.
4. Zone settings, firewall, page-rule, certificate, or analytics failures do not fabricate data or hide unrelated loaded sections.
5. Cloudflare does not appear in machine metric summaries.
6. Reusable Access policies can be assigned to an application with a unique precedence and removed from that application without deleting the account-level policy.
7. An application with inline policies cannot be given reusable policy references until the inline policies have been converted.
8. Access decision summaries expose both the sample counts and their share of the displayed decisions.
9. WARP device and registration lists handle cursor pagination, show an empty result clearly, and provide details and exact-ID confirmation before deletion. Device tag editing makes the full-replacement behavior clear and accepts at most 25 string values.
10. WARP device settings show the default and custom profiles, prefill editable settings and split tunnel routes, replace full include/exclude lists, reset exclusions to Cloudflare defaults, and prevent deletion of the default profile.
11. WARP profile Local Domain Fallback pages show the current entries, prefill a full replacement form, validate suffixes and IPv4/IPv6 DNS server addresses, distinguish empty and no-match results, and restore Cloudflare's defaults on request.
12. Access policy forms accept common rules in selector:value lines, preserve those rules when editing, and accept schema-shaped JSON arrays for other Cloudflare selectors.
13. The policy tester can submit an inline policy or a selected reusable policy, validates reusable policy membership in the selected account, and still offers inline testing if reusable policy choices are unavailable.
14. Access administration lists JIT requests from the supported history window, summarizes pending/approved/denied outcomes visually, and shows request lifecycle events and approval details without offering mutation actions.
15. Service-token expiry refresh extends expiration without claiming to change the client secret. Secret rotation clearly communicates the previous secret's expiry, shows the new secret once, highlights leak-reported tokens and keeps them disabled until rotation, and summarizes active, disabled, leaked, and unknown token states without showing technical identifiers by default. The list is searchable and has a clear empty state.
16. Access application policy cards use Cloudflare's action-group execution order, show readable decision labels, and include an accessible visual summary that reports configured policy counts without presenting them as request outcomes. An application with no policies explains that unmatched requests are denied by default.
17. Access policy create and edit forms show Allow, Block, Bypass, and Service Auth choices while submitting Cloudflare's `allow`, `deny`, `bypass`, and `non_identity` values.
18. DLP management lists custom and predefined profiles but only permits changes to custom profiles; custom detections use Cloudflare regex validation and support create, edit, and exact-ID deletion; data classes support CRUD; DLP limits show used/maximum counts and accessible progress bars; account settings use PATCH and explain payload logging retention.
19. Access user details show separate counts for active sessions, failed sign-ins, and passkeys; an unavailable endpoint is not reported as zero. Session cards open their detail route, failed sign-ins show their app and timestamp, and passkey removal requires the exact authenticator ID.
20. The account-level Zero Trust home groups applications/policies, people/sign-in, devices, network, and data/tool controls; search filters its shortcuts and each shortcut opens the existing destination.
21. Access group create/edit accepts common selector lines and schema-shaped JSON arrays. Editing preserves untouched advanced rules, and `[]` clears the selected rule list.
22. Access request filters show decision counts from the loaded window and filter the visible rows; the decision chart continues to identify the complete loaded window.
23. A Gateway rule with both `expiration.expires_at` and `expiration.duration` offers a confirmation-gated reset action; rules without both fields do not offer it.
24. Access user lists and details show a concise seat summary. Users with a seat ID can prefill, confirm, and update Access and Gateway seat assignments; turning both off warns that Cloudflare removes the user's Zero Trust seat.

## Constraints and exclusions

- Actions and data depend on token permissions and Cloudflare account plan/features.
- InfraOps shall not claim to manage Cloudflare functions that are not implemented or unavailable through the granted API.

## Cloudflare references

- [Access policy actions and order of execution](https://developers.cloudflare.com/cloudflare-one/access-controls/policies/#cloudflare-access-policy-order-of-execution)
- [List Access application policies](https://developers.cloudflare.com/api/zero-trust/access/applications/policies/methods/list/)
- [List DLP profiles](https://developers.cloudflare.com/api/zero-trust/dlp/profiles/methods/list/)
- [List DLP entries](https://developers.cloudflare.com/api/zero-trust/dlp/entries/methods/list/)
- [Validate a DLP regex](https://developers.cloudflare.com/api/zero-trust/dlp/patterns/methods/validate/)
- [List DLP data classes](https://developers.cloudflare.com/api/zero-trust/dlp/data-classes/methods/list/)
- [Read DLP limits](https://developers.cloudflare.com/api/zero-trust/dlp/limits/methods/list/)
- [Read DLP account settings](https://developers.cloudflare.com/api/zero-trust/dlp/settings/methods/get/)
- [List Access user active sessions](https://developers.cloudflare.com/api/zero-trust/access/users/methods/list-active-sessions/)
- [Read Access user session details](https://developers.cloudflare.com/api/zero-trust/access/users/methods/get-active-session/)
- [List Access user failed logins](https://developers.cloudflare.com/api/zero-trust/access/users/methods/list-failed-logins/)
- [Read the last-seen Access user identity](https://developers.cloudflare.com/api/zero-trust/access/users/methods/get-last-seen-identity/)
- [Delete an Access user passkey](https://developers.cloudflare.com/api/zero-trust/access/users/methods/delete-passkey/)
- [Reset the expiration of a Gateway rule](https://developers.cloudflare.com/api/operations/zero-trust-gateway-rules-reset-expiration-zero-trust-gateway-rule/)
- [Update an Access or Gateway seat](https://developers.cloudflare.com/api/operations/zero-trust-seats-update-a-user-seat/)
