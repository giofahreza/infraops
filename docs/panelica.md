# InfraOps Panelica integration specification

## Scope and connection

InfraOps shall connect to a Panelica server by scanning its pairing QR code. The pairing workflow shall show the server identity and connection result before saving the profile. A self-signed certificate option, if required, shall be scoped to this connection and explicitly disclosed.

## Dashboard and services

- **PAN-001:** Show available CPU, memory, disk, network traffic, and load metrics on the server dashboard and connection summary.
- **PAN-002:** List service health and expose start, stop, and restart actions only for services and actions the server supports.
- **PAN-003:** Refresh service state after an operation and distinguish request acceptance from completed state when operations are asynchronous.

## Domains and SSL

- **PAN-010:** List domains and show supported domain details and SSL status.
- **PAN-011:** Create domains with a required hosting plan selection.
- **PAN-012:** Provide the configured Cloudflare-related domain workflow when that integration is available; do not confuse it with the standalone Cloudflare account integration.

## Users and email

- **PAN-020:** List and manage hosting users.
- **PAN-021:** Create users with a required plan selection.
- **PAN-022:** List and manage email accounts and create mailboxes using supported server options.

## Files and terminal

- **PAN-030:** Browse files within directories accessible to the authenticated user.
- **PAN-031:** Upload, download, and edit files; extract supported archive formats.
- **PAN-032:** Provide an in-app SSH terminal when SSH access is configured and the platform transport is available.

## Backup, snapshots, and server tools

- **PAN-040:** Create and list backups, restore supported backups, and delete only backup records the server permits deleting.
- **PAN-041:** List snapshots, create a snapshot for a domain, restore a snapshot, and delete a snapshot. Show snapshot progress/status and confirm restore or deletion.
- **PAN-042:** Do not offer incremental backup mode unless the server API supports it.
- **PAN-043:** Display antivirus status and controls supported by the server.
- **PAN-044:** Display license information returned by the server.

## Acceptance criteria

1. QR pairing verifies the expected server before saving a connection.
2. The dashboard shows only metrics actually returned by Panelica.
3. Domain and user creation require a plan selection and report invalid or unavailable plans.
4. File operations stay within directories the authenticated user can access.
5. Backup, snapshot, antivirus, and license screens clearly handle unsupported endpoints and permission errors.

## Constraints

- Feature availability depends on the Panelica server version, installed modules, API permissions, and accessible filesystem roots.
- InfraOps shall not create a server-wide backup-policy feature unless the Panelica API exposes that policy.
