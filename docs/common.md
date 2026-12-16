# InfraOps application specification

## Purpose

InfraOps is a Kotlin application for securely managing infrastructure from one client. It shall provide a unified connection hub and product-specific workflows for hosting panels, virtualization, Kubernetes, and Cloudflare. The product capability documents are [Panelica](panelica.md), [cPanel / WHM](cpanel.md), [Plesk](plesk.md), [Proxmox VE](proxmox.md), [Kubernetes](kubernetes.md), and [Cloudflare](cloudflare.md).

This specification defines behavior shared across integrations. Product-specific requirements extend it. A feature is supported only when its product adapter and the user's remote permissions support it.

## Product and implementation constraints

- **COM-001 — Kotlin Multiplatform implementation:** InfraOps shall use Kotlin Multiplatform for Android and iOS. Shared Kotlin code owns product integrations, domain logic, secure connection workflows, and shared Compose UI; platform-specific code supplies secure credential storage, TLS configuration, and native transports where required.
- **COM-002 — Direct connections:** The client shall connect directly to user-configured infrastructure APIs. It shall not require an InfraOps-hosted relay or credential-processing backend.
- **COM-003 — Least necessary access:** Connection setup shall explain the permissions needed by the requested features. The app shall not imply that an API token can perform actions excluded by its remote ACLs.
- **COM-004 — Product separation:** Each product integration shall expose only capabilities applicable to that product. Shared UI concepts may be reused, but product-specific resources shall not be represented as if they were interchangeable.
- **COM-005 — Honest status:** Missing, stale, unavailable, and zero-valued data shall be distinguishable. The app shall not display missing metrics as zero.
- **COM-006 — Async operations:** Long-running remote operations shall expose progress or a pending state, completion/failure, and a way to inspect operation details when the API provides them.

## Connection management

- **COM-010 — Multiple connections:** Users shall be able to save multiple infrastructure connections and switch the active connection.
- **COM-011 — Add connection:** The app shall provide a product-specific connection flow, validate required fields, verify connectivity and credentials, and report actionable failures.
- **COM-012 — Edit and remove:** Users shall be able to update connection details and remove saved connections. Destructive removal shall be confirmed.
- **COM-013 — TLS choice:** Where a remote system uses a self-signed certificate, the connection flow may allow the user to opt into accepting it. The choice shall be scoped to that connection and clearly identified as reducing certificate verification.
- **COM-014 — Credential storage:** Secrets shall be stored using platform-provided secure storage. They shall not be written to ordinary logs, analytics, crash reports, or plaintext preferences.
- **COM-015 — Credential lifecycle:** Users shall be able to replace stored credentials, and deleting a connection shall remove its local secrets. Where the remote provider supports token revocation, the app should offer that operation and report its result.

## Connection hub and monitoring

- **COM-020 — Hub:** The home screen shall list machine and cluster connections with their product identity, display name, connection state, and available summary data.
- **COM-021 — Per-product summaries:** Summary fields shall reflect the data the connected product actually provides. Examples include CPU, memory, disk, load, node count, guest count, pod count, and service health.
- **COM-022 — Account services:** Cloudflare and other non-machine services shall have a suitable account-oriented entry point rather than being presented as a machine with fabricated hardware metrics.
- **COM-023 — Attention indicators:** The app shall surface meaningful unhealthy states where supported, and allow navigation to relevant details.
- **COM-024 — Search and ordering:** Users shall be able to find and organize saved connections when the list is large.
- **COM-025 — Refresh and staleness:** Users shall be able to refresh data. The UI shall indicate when displayed data is stale or a refresh failed.

## Demo and onboarding

- **COM-030 — Demo mode:** Users shall be able to explore representative sample data without configuring infrastructure.
- **COM-031 — Network isolation:** Demo mode shall not send requests to real infrastructure or use saved production credentials.
- **COM-032 — Clear labeling:** Demo profiles and demo data shall be visibly distinguished from live connections.

## Notifications and preferences

- **COM-040 — Operation notifications:** Where supported by a product integration, users shall be able to receive notifications for relevant completed or failed jobs and tasks.
- **COM-041 — Notification settings:** Users shall be able to configure notification behavior and understand which products or event types are covered.
- **COM-042 — Preferences:** The app shall expose app-level preferences and connection-specific options in an identifiable settings area.

## Reliability and usability

- **COM-050 — Partial failure:** A failed API section shall not erase unrelated information that loaded successfully.
- **COM-051 — Recoverable errors:** Error states shall explain the likely issue and provide a retry or corrective path where possible.
- **COM-052 — Safe changes:** Destructive and high-impact operations shall identify their target and effect, require confirmation, and show operation results.
- **COM-053 — Native tools:** Interactive SSH and remote console features shall use secure platform-compatible transports and clearly identify the host/guest being accessed.
- **COM-054 — Responsive operation:** Screens shall handle narrow mobile viewports, keyboard/display resizing, interrupted connectivity, and app background/foreground transitions.

## Acceptance criteria

1. A user can configure and switch between connections from more than one supported product.
2. Credentials remain in secure platform storage and are not sent to an InfraOps backend.
3. Hub summaries never substitute a fake zero for missing data.
4. Demo mode is visibly separate and makes no live infrastructure requests.
5. Product pages expose only applicable features and report permission or availability failures without hiding unrelated successfully loaded sections.
