package com.grinwich.sdk.feature.ana

import com.grinwich.sdk.api.AnalyticsApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.SharedComponent
import com.grinwich.sdk.contracts.provides

/** Analytics provider with flavor [Flavor.DAGGER]. Consumed by patterns H and H2. */
class AnaProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // @AnaScope lives inside one DaggerAnaComponent built fresh per call; the memo
    // builds it once per provider instance so the scoped singleton survives lazy-
    // mode (H2) re-dispatch. Eager (H) caches it anyway.
    private val analytics = SharedComponent<AnalyticsApi>()
    override val services = mapOf(
        AnalyticsApi::class.java provides { r -> analytics { buildAnalyticsService(r.get(SdkLogger::class.java)) } },
    )
}
