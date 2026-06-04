package com.grinwich.sdk.feature.ana

import com.grinwich.sdk.api.AnalyticsApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides
import me.tatarka.inject.annotations.Component
import me.tatarka.inject.annotations.Provides
import me.tatarka.inject.annotations.Scope

/** kotlin-inject scope: makes this component's `@Provides` a scoped singleton. */
@Scope
annotation class AnaKIScope

@AnaKIScope
@Component
internal abstract class KIAnaComponent(
    @get:Provides val logger: SdkLogger,
) {
    abstract val analytics: AnalyticsApi

    @AnaKIScope @Provides fun analyticsApi(): AnalyticsApi = DefaultAnalyticsService(logger)
}

/** Analytics provider with flavor [Flavor.KI]. Consumed by pattern J. */
class AnaKIProvider : FeatureProvider() {
    override val flavor = Flavor.KI

    // Consumed only by eager pattern J (the Resolver caches), so no provider memo.
    override val services = mapOf(
        AnalyticsApi::class.java provides { r ->
            KIAnaComponent::class.create(logger = r.get(SdkLogger::class.java)).analytics
        },
    )
}
