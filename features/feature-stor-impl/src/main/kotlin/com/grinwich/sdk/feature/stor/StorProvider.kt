package com.grinwich.sdk.feature.stor

import android.content.Context
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.HashApi
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.api.SdkConfig
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.SharedComponent
import com.grinwich.sdk.contracts.provides

/** Storage provider with flavor [Flavor.DAGGER]. Consumed by patterns H and H2. */
class StorProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // @StorScope lives inside one DaggerStorComponent built fresh per call; the
    // memo builds it once per provider instance so the scoped singleton survives
    // lazy-mode (H2) re-dispatch. Eager (H) caches it anyway.
    private val storage = SharedComponent<StorageApi>()
    override val services = mapOf(
        StorageApi::class.java provides { r ->
            storage {
                buildStorageService(
                    context = r.get(Context::class.java),
                    config = r.get(SdkConfig::class.java),
                    encryption = r.get(EncryptionApi::class.java),
                    hash = r.get(HashApi::class.java),
                    logger = r.get(SdkLogger::class.java),
                )
            }
        },
    )
}
