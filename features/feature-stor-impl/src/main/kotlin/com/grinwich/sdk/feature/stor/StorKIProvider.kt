package com.grinwich.sdk.feature.stor

import android.content.Context
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.HashApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.StorageBackend
import com.grinwich.sdk.api.SdkConfig
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides
import me.tatarka.inject.annotations.Component
import me.tatarka.inject.annotations.Provides
import me.tatarka.inject.annotations.Scope

/** kotlin-inject scope: makes this component's `@Provides` a scoped singleton. */
@Scope
annotation class StorKIScope

/**
 * kotlin-inject Component for Storage. Internal — only [StorKIProvider]
 * instantiates it, and only for the DATA_STORE backend (the other backends
 * are constructed directly to match the structure of other flavors).
 */
@StorKIScope
@Component
internal abstract class KIStorComponent(
    @get:Provides val context: Context,
    @get:Provides val encryption: EncryptionApi,
    @get:Provides val hash: HashApi,
    @get:Provides val logger: SdkLogger,
) {
    abstract val storage: StorageApi

    @StorKIScope @Provides fun storageApi(): StorageApi = DataStoreStorageService(context, encryption, hash, logger)
}

/** Storage provider with flavor [Flavor.KI]. Consumed by pattern J. */
class StorKIProvider : FeatureProvider() {
    override val flavor = Flavor.KI

    // Consumed only by eager pattern J (the Resolver caches), so no provider memo.
    override val services = mapOf(
        StorageApi::class.java provides { r ->
            val context = r.get(Context::class.java)
            val encryption = r.get(EncryptionApi::class.java)
            val hash = r.get(HashApi::class.java)
            val logger = r.get(SdkLogger::class.java)
            when (r.get(SdkConfig::class.java).storageBackend) {
                StorageBackend.FAKE -> FakeStorageService(encryption, hash, logger)
                StorageBackend.SHARED_PREFS -> SharedPrefsStorageService(context, encryption, hash, logger)
                StorageBackend.DATA_STORE -> KIStorComponent::class.create(
                    context = context,
                    encryption = encryption,
                    hash = hash,
                    logger = logger,
                ).storage
            }
        },
    )
}
