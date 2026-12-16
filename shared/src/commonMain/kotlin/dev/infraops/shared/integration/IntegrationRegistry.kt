package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.ProductId

class IntegrationRegistry(adapters: Collection<ProductAdapter>) {
    private val byProduct = adapters.associateBy { it.product }
    private val demos = ProductId.entries.associateWith(::DemoAdapter)

    init {
        require(byProduct.size == adapters.size) { "Only one adapter may be registered for each product" }
    }

    fun adapter(product: ProductId): ProductAdapter = byProduct[product]
        ?: error("No ${product.label} integration has been registered")

    fun adapter(profile: ConnectionProfile): ProductAdapter =
        if (profile.isDemo) demos.getValue(profile.product) else adapter(profile.product)

    fun discardDemoState(profile: ConnectionProfile) {
        if (profile.isDemo) demos.getValue(profile.product).discardProfileState(profile.id)
    }

    fun products(): List<ProductId> = ProductId.entries
}
