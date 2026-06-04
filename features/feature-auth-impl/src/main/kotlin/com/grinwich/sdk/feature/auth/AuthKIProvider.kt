package com.grinwich.sdk.feature.auth

import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides
import me.tatarka.inject.annotations.Component
import me.tatarka.inject.annotations.Provides
import me.tatarka.inject.annotations.Scope

/** kotlin-inject scope: makes this component's `@Provides` a scoped singleton. */
@Scope
annotation class AuthKIScope

@AuthKIScope
@Component
internal abstract class KIAuthComponent(
    @get:Provides val encryption: EncryptionApi,
    @get:Provides val logger: SdkLogger,
) {
    abstract val auth: AuthApi

    @AuthKIScope @Provides fun authApi(): AuthApi = DefaultAuthService(encryption, logger)
}

/** Auth provider with flavor [Flavor.KI]. Consumed by pattern J. */
class AuthKIProvider : FeatureProvider() {
    override val flavor = Flavor.KI

    // Consumed only by pattern J (eager): the Resolver invokes this once and
    // caches, so the @AuthKIScope component is built once — no provider-level
    // memo needed. (A future lazy J2 would add one, as H2 does for Dagger.)
    override val services = mapOf(
        AuthApi::class.java provides { r ->
            KIAuthComponent::class.create(
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            ).auth
        },
    )
}
