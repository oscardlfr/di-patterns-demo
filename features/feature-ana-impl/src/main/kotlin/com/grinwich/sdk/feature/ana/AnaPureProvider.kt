package com.grinwich.sdk.feature.ana

import com.grinwich.sdk.api.AnalyticsApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/** Analytics provider with flavor [Flavor.PURE]. Consumed by pattern I. */
class AnaPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE
    override val services = mapOf(
        AnalyticsApi::class.java provides { r -> DefaultAnalyticsService(r.get(SdkLogger::class.java)) },
    )
}
