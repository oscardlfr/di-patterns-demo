package com.grinwich.sdk.feature.auth

import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/** Auth provider with flavor [Flavor.PURE]. Consumed by pattern I (eager). */
class AuthPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE
    override val services = mapOf(
        AuthApi::class.java provides { r ->
            DefaultAuthService(
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            )
        },
    )
}
