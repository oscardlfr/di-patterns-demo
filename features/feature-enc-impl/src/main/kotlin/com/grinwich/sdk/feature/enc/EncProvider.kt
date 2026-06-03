package com.grinwich.sdk.feature.enc

import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.HashApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.SharedComponent
import com.grinwich.sdk.contracts.provides

/**
 * Encryption feature provider with flavor [Flavor.DAGGER].
 * Consumed by pattern H (eager) and pattern H2 (lazy-factory).
 */
class EncProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // Both services come from ONE @EncScope DaggerEncComponent. The memo builds
    // that component once per provider instance and shares it across the two
    // factories, so asking for one service never rebuilds the component (which
    // would break scope sharing). @EncScope owns each service's identity; the
    // Resolver never memoizes. In H2 the sibling stays deferred until its own
    // get() — only the first-accessed service triggers the component build.
    private val bundle = SharedComponent<EncBundle>()
    override val services = mapOf(
        EncryptionApi::class.java provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption() },
        HashApi::class.java provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash() },
    )
}
