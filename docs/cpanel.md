# InfraOps cPanel / WHM integration specification

## Scope and connection

InfraOps shall connect to cPanel/WHM through a WHM server address and administrator credentials. The connection workflow shall obtain and use an API token for subsequent API calls, avoiding repeated use of the administrator password where the panel permits it.

## Dashboard and server control

- **CP-001:** Show available server metrics, including load, memory, and disk. Do not invent CPU or network values if the cPanel API does not provide them.
- **CP-002:** List and filter available services and support service restart.
- **CP-003:** Do not show service stop unless the connected API integration gains a supported stop operation.
- **CP-004:** Offer graceful server reboot with a clear warning that the server will be temporarily unreachable.

## Domains, accounts, users, and email

- **CP-010:** List domains and hosting accounts and show useful account/domain details.
- **CP-011:** Create a hosting account using a primary domain. The create flow may create the associated user as part of the account operation.
- **CP-012:** Do not require a separate plan selection when the cPanel server uses its default package behavior.
- **CP-013:** List and create user/account records supported by the WHM API.
- **CP-014:** List and manage email accounts and provide an email account creation flow.
- **CP-015:** Report name conflicts, quota limits, and API errors without implying the account was created.

## Files and terminal

- **CP-020:** Browse account home directories within the authenticated account scope.
- **CP-021:** Support file upload, download, and editing where the cPanel API allows it.
- **CP-022:** Support compression and extraction only for archive formats exposed by the integration.
- **CP-023:** Provide an in-app SSH terminal when SSH access and the required native transport are configured.

## Backups

- **CP-030:** Create account-scoped backups and list available server/account backup artifacts.
- **CP-031:** Restore a full backup or a selected account/domain when the backup type supports that scope.
- **CP-032:** Offer deletion only for backup types the API can delete; explain retention limitations for dated backups.
- **CP-033:** Display and configure server-wide scheduled backup policy, including incremental behavior when exposed by WHM.
- **CP-034:** Identify account backups as account-scoped; do not present incremental mode as a per-backup option when it is a server-wide setting.
- **CP-035:** Require confirmation before restore or deletion and show asynchronous task status where available.

## Acceptance criteria

1. A valid WHM connection can be verified and saved without repeatedly exposing the administrator password in normal API calls.
2. The dashboard renders only metrics returned by the server.
3. Account creation uses a valid primary domain and reports server-side rejection.
4. Backup actions reflect the selected backup type's real restore/delete capabilities.

## Constraints and exclusions

- The initial integration does not include Cloudflare, antivirus, snapshots, or license management.
- Although cPanel has DNS, SSL, and database APIs, those workflows are outside this integration's initial scope unless separately specified and implemented.
- All account and service actions are bounded by WHM API permissions and configured packages/quotas.

