# InfraOps Kubernetes integration specification

## Scope and connection

InfraOps shall connect directly to a Kubernetes API server using a service-account token. The app shall use API discovery and RBAC outcomes to determine which resource types and actions are available. No action shall be presented as guaranteed when the token lacks permission.

## Cluster overview and metrics

- **K8S-001:** Show cluster health, node readiness/capacity, node and pod counts, and workload attention indicators.
- **K8S-002:** Show CPU/memory metrics only when a metrics provider such as `metrics-server` returns data. Missing metrics shall be represented as unavailable, not zero.
- **K8S-003:** List nodes and show supported conditions, capacity, and allocatable resources.
- **K8S-004:** Provide a node drain workflow with a clear summary of the affected node and confirmation before eviction operations.

## Workloads

- **K8S-010:** Browse pods and deployments across namespaces; allow filtering and sorting and surface failing, restarting, or unschedulable workloads.
- **K8S-011:** Show supported object details and associated events.
- **K8S-012:** Stream pod logs and display deployment rollout history.
- **K8S-013:** Support rolling restart and rollback for supported workload kinds when RBAC permits.
- **K8S-014:** Provide an interactive pod terminal when the API and platform transport support it.
- **K8S-015:** Show pod ports and support port-forwarding where supported by the app and cluster.

## Resource explorer

- **K8S-020:** Discover listable API resource types from the connected cluster, including API groups and namespaced versus cluster-scoped resources.
- **K8S-021:** Organize discovered resources into Workloads, Network, Config, Storage, Cluster, Access Control, and Custom Resources.
- **K8S-022:** Keep core resource types discoverable even when their current object count is zero; avoid cluttering the UI with internal or non-listable API endpoints.
- **K8S-023:** Support common resources such as Pods, Deployments, StatefulSets, DaemonSets, Jobs, CronJobs, Services, Ingresses, NetworkPolicies, ConfigMaps, Secrets, PersistentVolumes/Claims, StorageClasses, Nodes, Namespaces, Events, ServiceAccounts, Roles, and Bindings.
- **K8S-024:** Discover CustomResourceDefinitions and list custom resources when the API and token allow it.
- **K8S-025:** Show resource details, YAML, and related events.
- **K8S-026:** Offer edit or delete only for resource types and operations the app supports and the token is authorized to perform. Display a meaningful permission error when a request is denied.

## Manifests and Helm

- **K8S-030:** Allow the user to enter or paste YAML, parse multi-document manifests, and preview the resources before applying them.
- **K8S-031:** Apply manifests with per-object success/failure reporting. Do not report the entire apply as successful if one document failed.
- **K8S-032:** List Helm releases and show release details where the connected cluster exposes the required information.

## Acceptance criteria

1. Resource navigation is generated from API discovery and handles custom resources without hard-coded screens for each CRD.
2. Missing metrics and permission-denied requests are represented accurately.
3. Manifest preview identifies parse errors before any apply request is sent.
4. Destructive operations identify their namespace and resource and require confirmation.
5. Node drain and workload changes report partial failures and operation completion where the API exposes it.

## Constraints and exclusions

- Resource visibility and write actions depend on Kubernetes RBAC.
- CPU/memory availability depends on cluster metrics components; pod network visibility depends on the cluster networking implementation.
- The initial specification does not claim to provide a complete `kubectl` or cluster-administration replacement.

