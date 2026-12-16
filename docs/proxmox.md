# InfraOps Proxmox VE specification

## Connection

- **PMX-000 — Add and manage a Proxmox connection**
  - Set a display name, HTTPS address, and API token created in Proxmox.
  - Normalize an omitted scheme to HTTPS and an omitted port to Proxmox's default port `8006`; preserve an explicit port and remove trailing slashes. Reject explicit HTTP.
  - Check token format (`user@realm!token-name=secret`) before making a network request. Do not retry authentication failures.
  - Verify the token before saving or replacing it.
  - Allow verified edits to the name, address, TLS setting, and token.
  - Allow removing a saved connection.
  - Support self-signed certificates per connection. Never fall back to HTTP.
  - Explain that token permissions control which data and actions are available.
  - Allow switching between saved Proxmox connections from the overview.
  - Invalidate open write forms when the active connection changes; never retarget a pending write to another connection.
- **PMX-009 — Read-only lock**
  - Disable every action that changes Proxmox when the app-level lock is on.
  - Treat node terminals, LXC terminals, and interactive VM consoles as write-capable; disable them while locked and close active sessions when the lock is enabled.
  - UniPanel has a general read-only setting, but Proxmox actions do not enforce it. InfraOps must enforce it for every write action.
- **PMX-005–008 — Cloudflare Access headers (InfraOps addition)**
  - UniPanel does not provide this feature.
  - Support `CF-Access-Client-Id` and `CF-Access-Client-Secret` for protected Proxmox endpoints.
  - Require both values together; reject a partial pair before sending a request.
  - Store the secret in platform secure storage. Do not display or log it after entry.
  - Send headers only to the matching Proxmox endpoint and supported WebSocket connections.
  - Report when a connection cannot send the headers. Never retry without them.

## Overview

- **PMX-001 — Cluster summary**
  - Show nodes, guests, templates, storage, and running tasks.
- **PMX-002 — Attention items**
  - Show offline nodes, storage at the warning level, and failed or running tasks.
  - Link each alert to its detail page when available.
- **PMX-003 — Storage warning**
  - Warn at 85% used.
  - UniPanel uses a fixed threshold. A configurable threshold is an InfraOps addition.
- **PMX-004 — Accurate status and metrics**
  - Refresh cluster data.
  - Distinguish missing, stale, unavailable, and zero values.
  - UniPanel does not show aggregate network traffic. Do not show missing data as zero traffic.

## Nodes and storage

- **PMX-010 — Node list**
  - Show node status and available resource summaries.
- **PMX-011–012 — Node details and charts**
  - Show uptime, Proxmox and kernel versions, CPU model, root disk, load, and node tasks.
  - Show live CPU and memory charts, plus history for 1 hour, 24 hours, 7 days, and 30 days.
- **PMX-013, PMX-017 — Storage and disks**
  - Show storage usage and browse storage contents by type.
  - Show item count, total size, and available item details such as size, guest, date, and notes.
  - Keep storage browsing read-only. Do not imply upload or delete support.
  - Show physical disks and available health or wear data.
  - Bridges and CPU types are VM creation choices, not node inventory pages.
- **PMX-014 — Package updates**
  - Show package names and current/available versions when returned.
  - Allow searching the list. Installing updates is out of scope.
- **PMX-015 — Node services**
  - UniPanel does not show service status or service controls.
  - Any InfraOps service controls are a separate, privileged addition with safeguards.
- **PMX-016 — Node power**
  - Allow reboot and shutdown with confirmation that all guests on the node are affected.
  - Verify these actions against a live server before calling them verified.

## Guests: virtual machines, containers, and templates

- **PMX-020–021 — Guest list**
  - List VMs, LXC containers, and templates across nodes.
  - Show name, ID, node, kind, status, and available metrics.
  - Mark templates separately and exclude them from running/stopped counts.
  - Search by name or ID and filter by status.
  - Sort by name (A–Z), numeric ID (lowest first), status (running first, then name), or uptime (longest first; missing uptime last).
  - Keep search available for short lists too.
- **PMX-022 — Create a VM**
  - Choose an online node; prefill the next free ID and allow editing it.
  - Set an optional name, CPU, memory, disk, storage, optional ISO, bridge, and CPU type.
  - Advanced options: sockets, disk bus, SSD/TRIM where supported, BIOS, machine type, NIC model, VLAN, guest agent, start at boot, start after creation, and description. Default to the SCSI bus/controller and keep disk slots consistent with the selected bus.
  - Without an ISO, create an empty-disk VM. With an ISO, put it first in boot order.
  - Cloud-init and configurable guest OS type are not in the UniPanel form.
- **PMX-023 — Create an LXC container**
  - Choose an available container template, node, and storage.
  - Set ID, hostname, CPU, memory, root disk, and a root password or SSH public key.
  - Require an ID of at least 100 and a password of at least five characters when password authentication is selected.
  - Advanced options: swap, unprivileged mode, nesting, bridge, DHCP or static IPv4, gateway, VLAN, nameserver, start at boot, start after creation, and description.
  - Default to an unprivileged container, `vmbr0`, and DHCP when those options are not supplied. Preserve an explicit swap value of zero; send root disk size only with its storage and let the template determine guest OS type.
  - Validate credentials and network values, including static IPv4/CIDR, gateway, nameserver, and VLAN, before creating the container.
  - IPv6 configuration is not in the UniPanel form.
- **PMX-024, PMX-024a — Guest details and metrics**
  - Show status, hardware, network, storage, and available configuration.
  - Show available CPU/socket, memory/swap, OS type, BIOS, machine, controller, display, boot order, disk options, network bridge/model/MAC/firewall, guest-agent state, and start-at-boot state.
  - Show unused disks separately from attached disks.
  - For running guests, show live and historical CPU/memory charts for the same ranges as node charts.
  - Show available current CPU, memory, disk capacity, and uptime.
  - For stopped guests and templates, show assigned resources and explain that live usage is unavailable.
- **PMX-025 — Guest power actions**
  - Show actions that match guest kind and status:
    - Stopped: start.
    - Running: graceful shutdown, reboot, force stop; QEMU also supports suspend and reset.
    - Paused QEMU: resume or force stop.
  - Hide power actions for templates and unknown status.
  - Explain data-loss risk for force stop/reset and confirm power actions.
- **PMX-026 — Guest hardware changes**
  - Add, detach, move, or resize supported disks; manage supported network devices; change or eject CD/DVD media.
  - Change supported CPU, memory, BIOS, and machine settings.
  - Show only actions valid for the guest and device. Disk storage moves are QEMU-only in UniPanel.
  - Disk resize can only grow. The guest filesystem must be expanded separately.
  - A disk move copies to eligible image storage and removes the source after success.
  - Detaching a disk preserves its data as an unused disk. The UniPanel UI does not reattach or permanently remove unused disks.
  - Disk options include bus, TRIM, I/O thread, and supported SSD emulation.
- **PMX-027 — Clone guests**
  - Prefill the next free ID and allow an optional name.
  - Offer linked and full clones, with target storage and disk format for full clones.
  - Explain that linked clones share disks and cannot be moved; full clones are independent and use more storage.
  - Allow cloning from a snapshot when available.
- **PMX-028 — Convert and delete**
  - Convert eligible stopped guests to templates.
  - Explain that a template cannot be started again, but can be cloned.
  - Delete stopped guests, including stopped templates, only after the user confirms the guest ID.
  - Explain that deletion removes the guest and disks and purges related backup-job and replication references.
  - Do not claim that external backup archive files are deleted unless verified.
- **PMX-029 — Migrate guests**
  - Offer eligible online destination nodes.
  - Offer live migration only for running guests when supported.
  - Hide migration when no eligible destination exists.

## Snapshots, firewall, and remote access

- **PMX-030 — Snapshots**
  - Show snapshots as a parent/child tree and identify the current state.
  - Keep every snapshot visible if parent data is missing or cyclic; order siblings newest first.
  - Create, roll back, delete, and edit descriptions where allowed.
  - Disable rollback for the snapshot representing the current state.
  - When deleting a snapshot with children, explain that the children are kept; warn that deleting a leaf snapshot is permanent.
  - For running QEMU VMs, offer optional memory capture and explain its storage cost.
- **PMX-031, PMX-031a — Guest firewall**
  - Show firewall status, options, and rules.
  - Change inbound/outbound policy, log level, DHCP, NDP, and MAC filtering.
  - Warn that restrictive policies can block remote access.
  - Add rules with direction, ACCEPT/DROP/REJECT, service macro or protocol/port, optional source, and comment.
  - Enable, disable, or delete existing rules. Editing existing rule fields is not UniPanel parity.
- **PMX-032–033 — Remote access by target**
  - **Proxmox host (node) terminal:** Open a text shell on the selected Proxmox node. The user must sign in with a separate Linux account; the Proxmox API token does not log in to Linux.
  - **LXC container terminal:** Open the selected container's text console where supported. UniPanel does not provide VNC/RFB for LXC containers.
  - **QEMU virtual machine remote console:** Open a graphical VNC/RFB console for running or paused non-template VMs using a short-lived ticket and secure WebSocket. Do not offer it for stopped, template, or unknown-status VMs. Fit the remote view to the device and request guest display resizing when supported.
  - Treat console tickets as secrets; do not persist or log them.
  - Provide mobile accessory keys for text terminals; provide an on-screen keyboard and “Send Ctrl+Alt+Del” for the VM console.
  - Identify the target, close sessions on exit, and allow reconnect. Retry VM consoles with a fresh ticket.
  - If the platform cannot send authenticated WebSocket connections, explain that a supported native client is required.

## Backups, replication, and tasks

- **PMX-040, PMX-040a — One-off backups**
  - Choose target storage, backup mode (snapshot, suspend, or stop), compression, notes, and protection.
  - Show available target storage space when returned and explain downtime for suspend/stop.
  - Never prune older backups as a side effect of starting a one-off backup. Retention stays in Proxmox.
  - UniPanel does not expose per-backup email settings.
- **PMX-040b — Optional email (InfraOps addition)**
  - UniPanel’s API helper accepts email settings, but its backup form does not.
  - Add email notification only if InfraOps explicitly chooses to support it.
- **PMX-041 — Guest backup files**
  - Show available storage, date, size, notes, and protection state.
  - Inspect saved configuration; edit notes/protection; restore or delete where permitted.
  - Restore only to a stopped guest. Explain that restore replaces the current guest disk.
  - Require the exact guest ID for restore and the exact archive identifier for deletion. A protected backup must be unprotected before deletion.
- **PMX-042–043 — Scheduled backup jobs and coverage**
  - Show scope, schedule, enabled/paused state, storage, mode, node, comment, and next run when available.
  - Treat a job with no `enabled` field as enabled. Parse comma-separated guest IDs and exclusions without inventing scope from malformed entries.
  - Allow pausing or enabling jobs. Creating/editing schedules stays in Proxmox.
  - Do not show a next run for a paused job.
  - Warn about guests without an enabled backup job, including guests covered only by paused jobs.
- **PMX-044 — Replication**
  - Show health, last result/error, schedule, next run, and duration when available.
  - Allow an enabled, non-running job to run manually.
- **PMX-045–046 — Tasks and action tracking**
  - List cluster and guest tasks with state, target, node, and duration.
  - Treat a task without an end time as running. A completed task with status `OK` succeeded; a completed task with an error, missing, or unknown status failed.
  - Put running tasks first, then newest completed tasks. Search task history and show task logs when available.
  - Highlight running and failed tasks on the overview.
  - Track asynchronous actions by task ID. A timeout does not prove that an action failed.

## Demo and onboarding

- **PMX-047 — Proxmox demo profile**
  - Offer **Explore the Proxmox demo** from the Proxmox add-connection flow. It requires no real endpoint, API token, or credential verification, and opens the Proxmox home screen with synthetic sample data.
  - Label the profile and its data as **Demo** / **Sample data** wherever they appear. Keep it distinguishable from live connections and let the user remove it.
  - Use representative fixtures for cluster and guest states, metrics, storage, tasks and logs, snapshots, firewall, backups, replication, disks, and updates so users can preview the supported screens.
  - Isolate every demo path, including API reads, background metrics polling, writes, task polling, and WebSocket setup. Do not send requests to Proxmox, use saved live credentials, or send configured Cloudflare Access headers. A reserved `.invalid` address and placeholder token may identify the profile but must never be treated as credentials.
  - Make demo writes visibly simulated and confined to disposable demo state. Never imply that a real Proxmox resource changed; discard demo state when the profile is removed. The app-level read-only lock still disables simulated write actions.
  - Do not attempt a real host terminal, LXC terminal, or QEMU VNC connection from the demo. Explain that remote sessions require a live connection; a local, non-executing console preview may be provided for UI exploration.
  - **UniPanel reference limitation:** its Proxmox writes return success-shaped fake task IDs and immediate success status, but do not update the sample inventory. It returns fake terminal/VNC tickets, but the reserved demo host cannot establish their WebSocket sessions. InfraOps should not present either path as a working remote action.

## Test cases

These are required acceptance scenarios for an InfraOps implementation, not evidence that executable InfraOps tests already exist or pass. UniPanel's Proxmox tests are reference coverage only. Run API and UI behavior against controlled fixtures; use a supported live Proxmox version for cases marked **live**. For every write case, verify both the visible result and the request sent to Proxmox. A rejected or cancelled action must not send a write request.

### Connection and access

- **TC-PMX-001 (PMX-000) — Add a connection:** A display name, endpoint, and valid token verify and save. Normalize a missing scheme to HTTPS, a missing port to `8006`, preserve a custom port, and remove trailing slashes; reject explicit `http://`. Accept a full `user@realm!token-name=secret` token; reject a bare token name, missing realm, plain password, or missing secret without making a network request. A rejected token is attempted once (no auth retry), shows a useful error, and does not save; an unreachable endpoint also fails without saving. Explain that token ACLs determine visible data and available actions.
- **TC-PMX-002 (PMX-000) — Edit, remove, and switch connections:** Verify each editable field (name, address, TLS setting, and token). A successful verified edit replaces the saved values; a failed verification preserves the old connection. Removing one connection leaves others intact. Switching connections never shows cached data from the previously selected server as current data.
- **TC-PMX-003 (PMX-000) — TLS choices:** A valid certificate connects with normal verification. A self-signed certificate works only when that connection explicitly allows it; with the setting off it fails clearly. Enabling this setting for one connection does not weaken verification for another. No failure path retries over HTTP.
- **TC-PMX-004 (PMX-005–008) — Cloudflare Access headers:** Store the pair in platform secure storage, never plaintext preferences. With neither header configured, send neither; with only one configured, reject the incomplete configuration without sending a partial pair. Correct headers reach only the configured Proxmox HTTPS endpoint and the supported node-terminal, LXC-terminal, and QEMU-console WebSockets. The secret is not displayed again, echoed in an error, or written to logs. A different host, redirect target, or unrelated request receives no secret. Unsupported authenticated WebSocket transport or rejected/expired credentials produce an explicit failure and never retry without headers.
- **TC-PMX-005 (PMX-009) — App read-only lock:** With the lock enabled, attempt every exposed action that changes Proxmox (node power, guest create/configure/power/delete/migrate, snapshots, firewall, one-off backups, backup-file notes/protection/restore/delete, job toggles, replication run, and opening interactive consoles). Each control is unavailable or rejected before a write request is sent. Enable the lock after opening a write form, then submit it; the stale form must not send a request. Enable it during active host-terminal, LXC-terminal, and VM-console sessions; those sessions close and cannot reconnect until unlocked. Reads remain available. Unlocking restores only actions allowed by the token.
- **TC-PMX-006 (cross-cutting) — Token ACLs:** A read-only token can view permitted data. A token denied a specific read shows a permission error or unavailable state without inventing data; a token denied a write cannot complete the write and the error identifies permission denial.

### Overview, nodes, and storage

- **TC-PMX-007 (PMX-001) — Cluster summary:** Fixture data with multiple nodes, guests, templates, storage items, and tasks produces the correct category totals. Empty and partial responses render safely; templates are not counted as running/stopped guests.
- **TC-PMX-008 (PMX-002–003) — Attention and storage warning:** Independently trigger offline-node, failed-task, running-task, and storage alerts; each links to its matching detail when available and is not clickable otherwise. Storage at or above 85% warns; a value below 85% does not. Missing capacity/usage is shown as unknown, not as healthy or zero. Verify the fixed threshold; if InfraOps implements a configurable threshold, verify saved value, isolation between connections, and warning behavior at/below/above that threshold.
- **TC-PMX-009 (PMX-004) — Metric state and refresh:** Exercise a real zero, missing field, stale sample, unavailable endpoint, and successful refresh. Each state is distinguishable; absent aggregate network data is omitted rather than displayed as zero traffic. Refreshing one connection does not mix in another connection's data. UniPanel's current CPU unit test accepts a missing CPU field as zero; InfraOps must follow this spec and test missing separately from a real zero.
- **TC-PMX-010 (PMX-010) — Node list:** Online, offline, and unknown-status nodes display correct states and available summaries. Missing optional metrics do not crash the list or appear as valid zero readings.
- **TC-PMX-011 (PMX-011–012) — Node details and charts:** Check uptime, versions, CPU model, root disk, load, and tasks. Verify live and 1-hour, 24-hour, 7-day, and 30-day charts, including empty history, missing samples, and a node that becomes unavailable during refresh. Missing samples remain gaps, not zeroes.
- **TC-PMX-012 (PMX-013) — Storage inventory and browsing:** Verify used, available, and total capacity where returned. Browse representative returned types (such as backup archives, ISO/container templates, and VM disk images) and verify item count, total size, item size, guest, date, and notes where returned. Empty storage and missing optional fields render safely. Upload and delete controls are absent; browsing never sends a write request.
- **TC-PMX-013 (PMX-017) — Physical disks:** Show returned disk identity and health/wear data. Missing or unsupported health data is labeled unavailable, not healthy; an empty disk response is safe.
- **TC-PMX-014 (PMX-014) — Package updates:** Show package names and current/available versions when returned. Search a list containing multiple packages, including no matches and missing version fields. Installation controls are absent and no package write request is sent.
- **TC-PMX-015 (PMX-015) — Node services scope:** In the UniPanel-parity scope, service status and service controls are absent. If InfraOps separately approves service controls, require a separate specification and tests for privilege checks, protected services, confirmation, and failure handling before exposing them.
- **TC-PMX-016 (PMX-016) — Node power:** Test reboot and shutdown separately. Canceling either sends no request; confirming each names the node and warns that all its guests are affected, sends the correct action once, and tracks its task. Verify permission denial, task progress, API failure, and timeout without claiming that a timed-out action failed or submitting twice. **Live:** confirm supported reboot/shutdown task behavior and response fields.

### Guests

- **TC-PMX-017 (PMX-020–021) — Guest list:** Mix VMs, LXC containers, templates, duplicate names, unknown status, and missing metrics. Verify displayed name, ID, node, kind, status, and available metrics. Search by name and ID (including on a short list); filter status; sort by name A–Z, numeric ID ascending (for example 3, 20, 100), running-first status with name tie-break (unknown/non-running statuses sort by name after running guests), and uptime descending with missing uptime last. Unknown status remains visible and does not crash filtering/sorting. Templates are labeled separately and excluded from running/stopped counts.
- **TC-PMX-018 (PMX-022) — VM creation fields and eligibility:** Verify online-node selection, next-free ID prefill, editable ID, optional name, CPU, memory, disk, storage, ISO, bridge, CPU type, and advanced fields. A valid submission starts creation and the resulting guest/task is shown. No online node, unavailable storage, invalid or concurrently claimed ID, or server-side validation failure produces no false success and reports the cause. Cloud-init and configurable guest OS type are not offered as UniPanel-parity fields.
- **TC-PMX-019 (PMX-022) — VM boot and optional hardware settings:** With no ISO, create an empty-disk VM. With an ISO, it is first in boot order and the following disk entry matches the selected bus. Verify the default SCSI bus/controller and that selecting another bus changes the device slot consistently. Check sockets, SSD/TRIM support by bus, BIOS, machine, NIC model, VLAN, guest agent, start-at-boot, start-after-create, and description; omitted options are not accidentally sent. Unsupported options are not offered or sent for that server/device. Bridges and CPU types appear in VM creation choices, not node inventory.
- **TC-PMX-020 (PMX-023) — LXC creation:** Verify template, eligible node/storage, ID, hostname, CPU, memory, root disk, and either password or SSH key. Accept ID 100 and reject 99; accept a five-character password and reject a shorter one. Accept valid password-only and valid SSH-key-only setups; reject neither credential, malformed SSH key, invalid static IPv4/CIDR, invalid gateway, malformed nameserver, and invalid VLAN before sending a request. Accept valid static IPv4 with gateway and DHCP setups; default missing IP to DHCP and missing bridge to `vmbr0`; do not send a gateway with DHCP. Accept valid nameserver/VLAN values. Verify unprivileged defaults on, swap `0` is preserved, empty optional values are omitted, root disk size is sent only with selected storage, and OS type is derived from the template. Exercise nesting, start-at-boot, start-after-create, and description. A valid submission starts creation and shows the resulting guest/task; API failure does not show success. IPv6 configuration is absent. No template or eligible storage produces a clear empty state.
- **TC-PMX-021 (PMX-024–024a) — Guest details and metrics:** Verify available CPU/socket, memory/swap, OS type, BIOS, machine, controller, display, boot order, disk options, network bridge/model/MAC/firewall, guest-agent state, and start-at-boot fields, plus network/storage details. Show unused disks separately from attached disks, current CPU/memory/disk capacity/uptime, and live plus historical charts for running guests at 1 hour, 24 hours, 7 days, and 30 days. For stopped guests and templates, show assigned resources, state that live usage is unavailable, and omit live charts. Missing guest-agent or optional fields remain unknown/unavailable rather than fabricated.
- **TC-PMX-022 (PMX-025) — Power action eligibility:** Table-test stopped (start only), running QEMU (graceful shutdown, reboot, force stop, suspend, reset), running LXC (graceful shutdown, reboot, force stop), paused QEMU (resume, force stop), template, unknown status, and unsupported kind/status combinations. Only the documented actions appear. For every offered action, confirm sends one correct request and cancel sends none; force stop/reset warns of data loss. A permission error, task failure, or timeout leaves status truthful and does not silently repeat the action.
- **TC-PMX-023 (PMX-026) — Hardware action eligibility:** For supported and unsupported guest/device combinations, show only valid disk, network, CPU, memory, BIOS, machine, and CD/DVD actions. Successfully change CPU, memory, BIOS, and machine settings and verify submitted values and refreshed configuration. Verify add/detach/move/resize, network changes, media mount/eject, and API validation errors; disk moves are offered only for QEMU. Unsupported hardware is not offered.
- **TC-PMX-024 (PMX-026) — Disk safety and limits:** Verify supported bus, TRIM, I/O-thread, and SSD-emulation choices for each disk type. Reject zero, negative, malformed, or shrinking resize values; accept growth only and explain that filesystem expansion is separate. Detach leaves an unused disk with its data. A move offers only eligible image storage, preserves the source on failure, and removes it only after successful copy. Unused disks have no reattach or permanent-delete action in UniPanel parity.
- **TC-PMX-025 (PMX-027) — Clone:** Verify next-free editable ID and optional name; linked clone sharing/move limitation; full clone independence, higher storage use, target storage, and disk format; and snapshot source when available. A valid clone submits once and appears with expected ID, type, and disk relationship. Reject or hide ineligible source/destination choices. A failed clone does not appear as completed.
- **TC-PMX-026 (PMX-028) — Convert and delete:** Only eligible stopped guests can be converted; successful conversion shows a template that cannot be started but can be cloned. A stopped template can be deleted after confirmation. Delete requires entering the exact guest ID; a mismatch and cancellation send no request. On successful deletion, verify guest/disk removal and related backup-job/replication reference cleanup; UI does not claim external backup archives were deleted. Permission/API failure does not show success.
- **TC-PMX-027 (PMX-029) — Migration:** Offer only eligible online destinations; live migration appears only for running guests when supported. With no destination, hide the action. A valid migration submits once and the resulting node/location is refreshed. Verify source/destination identity, permission/capability rejection, task failure, and timeout without falsely claiming completion.

### Snapshots, firewall, and remote access

- **TC-PMX-028 (PMX-030) — Snapshot tree and actions:** Verify empty tree, current-state marker, parent/child order, branching, newest-first siblings, missing parents, self-parenting, and cycles; malformed trees do not crash or lose records. Successful create adds a snapshot; description edit appears after refresh; rollback updates the current-state marker; delete removes the selected snapshot. The current snapshot cannot be rolled back. Deleting a snapshot with children explains that children are kept; deleting a leaf warns that deletion is permanent. For create, edit, rollback, and delete, canceling confirmation sends no request. Memory capture is available only for a running QEMU VM, remains optional, and explains its storage cost; it is absent for stopped QEMU VMs and all LXC states.
- **TC-PMX-029 (PMX-031–031a) — Guest firewall:** Render enabled/disabled status, policies, log level, DHCP, NDP, MAC filtering, and rules; change each supported policy/option to valid values and verify the submitted values. Verify permission/API failures do not show success. Create rules for inbound/outbound, ACCEPT/DROP/REJECT, service macro or protocol/port, optional source, and comment; validate malformed ports/sources before submission. Enable, disable, and delete rules. Warn when policies/rules can block remote access. Editing existing rule fields is not offered as UniPanel parity.
- **TC-PMX-030 (PMX-032–033) — Host and LXC terminals:** Open the selected node shell and LXC text console where supported; verify node and container identity in the session. Explain that host login needs a separate Linux account and the API token is not that login. Mobile accessory keys work. Unsupported targets, ticket/API denial, and WebSocket failure show actionable errors; leaving closes the session and reconnect opens a usable session. Tickets are not displayed or logged. If authenticated WebSockets are unavailable, explain that a supported native client is required instead of showing a blank terminal.
- **TC-PMX-031 (PMX-032–033) — QEMU VNC/RFB console:** Running and paused non-template VMs open a graphical console with a short-lived ticket over secure WebSocket; stopped, template, and unknown-status targets cannot open it. Verify display fit, guest resize when supported, on-screen keyboard, and Ctrl+Alt+Del. Expired/failed tickets are refreshed before retry; authentication is never silently dropped. Tickets are not persisted or logged. Closing the screen closes the session. If the platform cannot send authenticated WebSockets, explain that a supported native client is required; do not show a blank console or silently fall back without authentication. LXC never displays a VNC/RFB option.

### Backups, replication, and tasks

- **TC-PMX-032 (PMX-040–040a) — One-off backup:** Verify target storage, snapshot/suspend/stop mode, compression, notes, and protection. Show available target-space data and keep it unavailable when the API omits it. Suspend/stop explains downtime; cancel sends no request. A successful backup task appears in the archive list. Starting a backup never prunes older archives. Verify permission denial, API failure, and task failure. **Live:** verify task/response behavior for each supported mode.
- **TC-PMX-033 (PMX-040b) — Optional backup email:** If InfraOps has not explicitly chosen this addition, no email control or email parameters are sent. If chosen, test valid/invalid email settings and notification behavior in its separate acceptance scope.
- **TC-PMX-034 (PMX-041) — Backup files and restore/delete:** Verify storage/date/size/notes/protection and saved configuration. Successful note/protection edits appear after refresh. Restore is available only for a stopped guest, warns that current guest disks are replaced, and requires exact guest-ID confirmation; mismatch or cancellation sends no request. A successful restore shows task/result state. A protected archive cannot be deleted until unprotected. Deletion requires the exact archive identifier; mismatch or cancellation sends no request, and successful deletion removes the archive from the list. Verify permission denial and task failure without false success.
- **TC-PMX-035 (PMX-042–043) — Scheduled jobs:** Verify all/pool/guest-ID scope and exclusions, including comma-separated IDs with whitespace and malformed entries; malformed IDs do not create false scope. A missing `enabled` field counts as enabled. Verify schedule, enabled/paused state, storage, mode, node, comment, and available next run. Preserve an unknown schedule format without inventing an interpretation. Paused jobs have no next run. Successfully enable and pause jobs, verify the submitted state value and refreshed status; denial/API failure leaves the prior status truthful. Creating/editing schedules is absent. **Live:** confirm supported API fields and paused-job response behavior.
- **TC-PMX-036 (PMX-042–043) — Backup coverage:** A guest with an enabled applicable job is covered; a guest covered only by paused/disabled jobs is warned. Check exclusions, empty guest list, deleted/out-of-scope guest, and pool scope with incomplete information; do not claim certainty where scope cannot be resolved.
- **TC-PMX-037 (PMX-044) — Replication:** Exercise disabled, running, never-run, successful, and failed jobs, including error text and inconsistent last-attempt/last-success timestamps. Display health, last result/error, schedule, next run, and duration when supplied; missing data is pending or unavailable, not a false failure or epoch date. Manual run is available only for an enabled, non-running job and is absent for disabled or already-running jobs. Verify API denial, failed task, timeout, and refreshed result.
- **TC-PMX-038 (PMX-045–046) — Tasks and action tracking:** Mix cluster and guest tasks. Verify the documented state mapping: no end time is running; end time with `OK` succeeds; end time with error, missing, or unknown result fails. Show target, node, duration, and logs when available; missing/denied logs are handled. Running tasks precede completed tasks; completed tasks are newest-first. Search history; overview highlights running/failed tasks. Track asynchronous actions by task ID; after a timeout, a later success is reflected without claiming early failure or automatically duplicating a destructive request. Handle partial task polling failure.

### Cross-feature failure and regression checks

- **TC-PMX-039 — Partial and malformed API data:** For every list/detail screen, test empty lists, missing optional fields, unexpected response shapes, and an endpoint unavailable on a configured cluster/version. The app remains usable, marks unavailable values honestly, and does not expose an action whose required capability/data is unknown.
- **TC-PMX-040 — Errors and retries:** Exercise authentication expiry, permission denial, validation error, network loss, server error, and task timeout for reads and writes. Preserve user input where safe, show a specific error, and never retry a destructive action in a way that could execute it twice.
- **TC-PMX-041 — Connection isolation and cleanup:** While switching servers, leaving console screens, and reopening failed sessions, verify data, Cloudflare credentials, task tracking, and terminal/VNC sessions remain scoped to the selected connection and are cleaned up when closed. Open a write form on server A, switch to server B, then submit; the stale form must not write to either server without explicit reconfirmation on B.
- **TC-PMX-042 — Out-of-scope feature guard:** Verify no initial-scope screens or controls are exposed for cluster users/roles/ACL management, resource pools, SDN, datacenter/cluster/node firewall management, HA, Ceph, Cloud-init, complete VM hardware parity, unused-disk reattach/permanent deletion, node service controls, or editing existing guest firewall rule fields.
- **TC-PMX-043 (PMX-032–033) — Console transport edge cases:** HTTPS uses WSS. Terminal/VNC paths encode node names and tickets containing reserved characters; trailing slashes do not corrupt URLs. Missing VNC ticket/password reports a specific error before handshake. Terminal input counts UTF-8 bytes (including empty input and multibyte characters), resize updates rows/columns, and the authentication handshake is never shown as guest output. VNC/RFB sends and receives exact binary frames; an early WebSocket open starts the handshake once, close propagates, and zero-sized/late-layout states do not crash or leave stale resize listeners. Verify the supported native WebSocket path sends required authorization and Cloudflare headers.
- **TC-PMX-044 (PMX-047) — Proxmox demo:** From the add-connection flow, open the demo without an endpoint or real token; verify it skips credential verification, adds a clearly labeled profile, and opens the Proxmox home screen. Check representative sample states across cluster, guest, storage, metrics, tasks/logs, snapshots, firewall, backups, replication, disks, and updates. Instrument HTTP, fetch, metrics polling, task polling, and WebSocket creation: reads and simulated writes must not contact a Proxmox server, use live credentials, or send Cloudflare Access headers. Demo actions change only disposable demo state, are clearly identified as simulated, respect the app-level read-only lock, and never report a real resource change. Removing the profile discards its state. Opening a host/LXC terminal or VM console must show the live-connection limitation or a local non-executing preview; it must not attempt a WebSocket connection. Verify a real Proxmox profile is not routed to demo data.

## Acceptance checks

- Every test above passes for the supported guest kind, status, permission, and capability combinations.
- Read-only API permissions and the independent app-level lock both prevent unauthorized writes.
- Missing, stale, unavailable, and zero data remain distinguishable.
- Destructive actions require explicit confirmation; canceling them sends no request.
- Async timeouts remain indeterminate until task state is known.
- Console tickets are short-lived, sessions close on exit, and host shell access explains the separate Linux login and platform requirements.

## Out of scope and verification risks

- Not included in initial scope:
  - Cluster user, role, or ACL management.
  - Resource pools, SDN, datacenter/cluster/node firewall management, HA, and Ceph.
  - Cloud-init and complete Proxmox VM hardware parity.
  - Reattaching or permanently deleting unused disks.
  - Node service controls and editing existing guest firewall rule fields.
- Token ACLs, Proxmox version, storage configuration, and cluster topology affect availability.
- Verify node power actions, scheduled backup job handling, and node response fields against supported live Proxmox versions before release.
- UniPanel uses a fixed 85% storage warning and has no node service controls or backup email fields. These are not existing UniPanel features.
