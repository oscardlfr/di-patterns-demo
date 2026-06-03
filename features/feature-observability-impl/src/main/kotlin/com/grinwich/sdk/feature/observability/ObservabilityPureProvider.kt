package com.grinwich.sdk.feature.observability

import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/** Observability provider with flavor [Flavor.PURE]. */
class ObservabilityPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE

    /** Logger survives shutdown — tied to the app lifecycle, not the SDK lifecycle. */
    override val persistent = true

    // buildLogger() returns a process singleton — already identity-stable, no memo.
    override val services = mapOf(
        SdkLogger::class.java provides { buildLogger() },
    )
}
