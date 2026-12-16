package dev.infraops.shared.model

import kotlinx.serialization.Serializable

@Serializable
enum class ProductId(val label: String, val category: ProductCategory) {
    PANELICA("Panelica", ProductCategory.HOSTING),
    PLESK("Plesk", ProductCategory.HOSTING),
    CPANEL("cPanel / WHM", ProductCategory.HOSTING),
    PROXMOX("Proxmox VE", ProductCategory.VIRTUALIZATION),
    KUBERNETES("Kubernetes", ProductCategory.CONTAINER_PLATFORM),
    CLOUDFLARE("Cloudflare", ProductCategory.ACCOUNT_SERVICE),
}

@Serializable
enum class ProductCategory {
    HOSTING,
    VIRTUALIZATION,
    CONTAINER_PLATFORM,
    ACCOUNT_SERVICE,
}
