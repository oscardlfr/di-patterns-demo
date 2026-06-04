package com.grinwich.sdk.feature.enc

import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.HashApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/**
 * Encryption feature provider with flavor [Flavor.PURE].
 * Builds directly with constructors — no DI framework.
 * Consumed by pattern I when filtering by PURE.
 */
class EncPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE

    // Two independent services (no shared component), so each factory builds its
    // own. Consumed only by eager pattern I (the Resolver caches), so no memo.
    override val services = mapOf(
        EncryptionApi::class.java provides { r -> DefaultEncryptionService(r.get(SdkLogger::class.java)) },
        HashApi::class.java provides { DefaultHashService() },
    )
}
