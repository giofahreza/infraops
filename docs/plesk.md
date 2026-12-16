# InfraOps Plesk integration specification

## Scope and connection

InfraOps shall connect to a Plesk server using its address and administrator credentials, then use an API key for subsequent requests where the Plesk API supports key creation. Connection verification shall report API, authentication, and TLS errors distinctly.

## Dashboard and services

- **PL-001:** Show available load, memory, disk, and service-health data. Do not fabricate instantaneous CPU or network metrics when unavailable from the integration.
- **PL-002:** List and filter services and support start, stop, and restart where the Plesk server permits those actions.
- **PL-003:** Show service-action progress and refresh the reported state after completion.

## Domains, subscriptions, and users

- **PL-010:** List and inspect hosted domains/subscriptions.
- **PL-011:** Create a domain using supported Plesk fields and report validation or quota failures.
- **PL-012:** List and manage customer/user accounts independently of domains.
- **PL-013:** Allow user creation without requiring a primary domain; expose plan selection only if the Plesk configuration requires it.

## Email

- **PL-020:** List and manage email accounts and create mailboxes with supported domain, password, and quota settings.

## Files and terminal

- **PL-030:** Browse files rooted within the selected domain's permitted web space, normally beginning at `httpdocs`.
- **PL-031:** Upload, download, and edit files where the Plesk API permits the operation.
- **PL-032:** Do not expose archive creation or extraction unless a supported Plesk endpoint is added.
- **PL-033:** Provide an in-app SSH terminal when configured and available on the target platform.

## Backups

- **PL-040:** Create server-level and domain-level backups.
- **PL-041:** List backups and restore a full backup or selected domain from a server backup where supported.
- **PL-042:** Allow incremental mode to be selected for each backup where supported by Plesk.
- **PL-043:** Do not expose backup deletion unless a supported Plesk API operation becomes available.
- **PL-044:** Show asynchronous backup/restore progress and clearly report completion or failure.

## Acceptance criteria

1. A valid Plesk administrator connection can be verified and stored with its API key.
2. Domain and user workflows remain separate and do not impose an unnecessary primary-domain requirement on user creation.
3. File navigation cannot escape the selected domain root through path traversal.
4. Backup creation and restore show the selected scope and incremental option; deletion is absent unless the API contract changes.

## Constraints and exclusions

- The initial integration does not include Cloudflare, antivirus, snapshots, or license management.
- Plesk's filesystem API does not provide archive operations in the reference capability set.
- Capabilities depend on Plesk version, enabled components, permissions, and subscription configuration.

