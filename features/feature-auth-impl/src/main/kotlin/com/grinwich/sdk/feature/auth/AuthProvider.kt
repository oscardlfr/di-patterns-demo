package com.grinwich.sdk.feature.auth

import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.SharedComponent
import com.grinwich.sdk.contracts.provides

/** Auth provider with flavor [Flavor.DAGGER]. Consumed by patterns H and H2. */
class AuthProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // @AuthScope lives inside one DaggerAuthComponent, but buildAuthService()
    // builds a fresh component per call. The memo builds it once per provider
    // instance so the scoped singleton survives lazy-mode (H2) re-dispatch;
    // eager wirings (H) cache it anyway. Identity stays owned by @AuthScope.
    private val auth = SharedComponent<AuthApi>()
    override val services = mapOf(
        AuthApi::class.java provides { r ->
            auth { buildAuthService(r.get(EncryptionApi::class.java), r.get(SdkLogger::class.java)) }
        },
    )
}
