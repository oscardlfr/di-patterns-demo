package com.grinwich.sdk.feature.observability

import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/** Observability provider with flavor [Flavor.DAGGER]. */
class ObservabilityProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    /** Logger survives shutdown — tied to the app lifecycle, not the SDK lifecycle. */
    override val persistent = true

    // buildLogger() returns a process singleton (SharedLogger.instance), so the
    // factory is already identity-stable under lazy dispatch — no memo needed.
    override val services = mapOf(
        SdkLogger::class.java provides { buildLogger() },
    )
}
