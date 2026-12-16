package dev.infraops.shared.integration

import dev.infraops.shared.model.ProductId

fun featuresFor(product: ProductId): List<FeatureDefinition> = when (product) {
    ProductId.PROXMOX -> listOf(
        FeatureDefinition("overview", "Cluster overview"),
        FeatureDefinition("nodes", "Nodes"),
        FeatureDefinition("guests", "VMs and containers"),
        FeatureDefinition("storage", "Storage"),
        FeatureDefinition("disks", "Disks"),
        FeatureDefinition("updates", "Updates"),
        FeatureDefinition("snapshots", "Snapshots"),
        FeatureDefinition("firewall", "Firewall"),
        FeatureDefinition("backups", "Backups"),
        FeatureDefinition("replication", "Replication"),
        FeatureDefinition("tasks", "Tasks"),
        FeatureDefinition("terminal", "Terminals"),
        FeatureDefinition("console", "VM console"),
    )
    ProductId.KUBERNETES -> listOf(
        FeatureDefinition("overview", "Cluster overview"),
        FeatureDefinition("nodes", "Nodes"),
        FeatureDefinition("workloads", "Workloads"),
        FeatureDefinition("resources", "Resource explorer"),
        FeatureDefinition("manifests", "Manifests"),
        FeatureDefinition("helm", "Helm releases"),
    )
    ProductId.CLOUDFLARE -> listOf(
        FeatureDefinition("accounts", "Accounts and zones"),
        FeatureDefinition("zero-trust", "Zero Trust"),
        FeatureDefinition("dns", "DNS records"),
        FeatureDefinition("security", "Security and settings"),
        FeatureDefinition("analytics", "Analytics"),
    )
    ProductId.PANELICA -> listOf(
        FeatureDefinition("overview", "Server overview"), FeatureDefinition("services", "Services"),
        FeatureDefinition("domains", "Domains and SSL"), FeatureDefinition("users", "Users"),
        FeatureDefinition("email", "Email"), FeatureDefinition("files", "Files"),
        FeatureDefinition("backups", "Backups"), FeatureDefinition("snapshots", "Domain snapshots"),
        FeatureDefinition("tools", "Antivirus and license"),
        FeatureDefinition("terminal", "SSH terminal"),
    )
    ProductId.PLESK -> listOf(
        FeatureDefinition("overview", "Server overview"), FeatureDefinition("services", "Services"),
        FeatureDefinition("domains", "Domains and subscriptions"), FeatureDefinition("users", "Users"),
        FeatureDefinition("email", "Email"), FeatureDefinition("files", "Files"),
        FeatureDefinition("backups", "Backups"), FeatureDefinition("terminal", "SSH terminal"),
    )
    ProductId.CPANEL -> listOf(
        FeatureDefinition("overview", "Server overview"), FeatureDefinition("services", "Services"),
        FeatureDefinition("domains", "Domains and accounts"), FeatureDefinition("users", "Users"),
        FeatureDefinition("email", "Email"), FeatureDefinition("files", "Files"),
        FeatureDefinition("backups", "Backups"), FeatureDefinition("terminal", "SSH terminal"),
    )
}
