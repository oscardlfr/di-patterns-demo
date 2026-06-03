package com.grinwich.sdk.feature.syn

import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.SyncApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.SharedComponent
import com.grinwich.sdk.contracts.provides

/** Sync provider with flavor [Flavor.DAGGER]. Consumed by patterns H and H2. */
class SynProvider : FeatureProvider() {
    override val flavor = Flavor.DAGGER

    // @SynScope lives inside one DaggerSynComponent built fresh per call; the memo
    // builds it once per provider instance so the scoped singleton survives lazy-
    // mode (H2) re-dispatch. Eager (H) caches it anyway.
    private val sync = SharedComponent<SyncApi>()
    override val services = mapOf(
        SyncApi::class.java provides { r ->
            sync {
                buildSyncService(
                    auth = r.get(AuthApi::class.java),
                    storage = r.get(StorageApi::class.java),
                    encryption = r.get(EncryptionApi::class.java),
                    logger = r.get(SdkLogger::class.java),
                )
            }
        },
    )
}
