package com.grinwich.sdk.feature.syn

import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.SyncApi
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides
import me.tatarka.inject.annotations.Component
import me.tatarka.inject.annotations.Provides
import me.tatarka.inject.annotations.Scope

/** kotlin-inject scope: makes this component's `@Provides` a scoped singleton. */
@Scope
annotation class SynKIScope

@SynKIScope
@Component
internal abstract class KISynComponent(
    @get:Provides val auth: AuthApi,
    @get:Provides val storage: StorageApi,
    @get:Provides val encryption: EncryptionApi,
    @get:Provides val logger: SdkLogger,
) {
    abstract val sync: SyncApi

    @SynKIScope @Provides fun syncApi(): SyncApi = DefaultSyncService(auth, storage, encryption, logger)
}

/** Sync provider with flavor [Flavor.KI]. Consumed by pattern J. */
class SynKIProvider : FeatureProvider() {
    override val flavor = Flavor.KI

    // Consumed only by eager pattern J (the Resolver caches), so no provider memo.
    override val services = mapOf(
        SyncApi::class.java provides { r ->
            KISynComponent::class.create(
                auth = r.get(AuthApi::class.java),
                storage = r.get(StorageApi::class.java),
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            ).sync
        },
    )
}
