package com.grinwich.sdk.feature.syn

import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.SyncApi
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/** Sync provider with flavor [Flavor.PURE]. Consumed by pattern I. */
class SynPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE
    override val services = mapOf(
        SyncApi::class.java provides { r ->
            DefaultSyncService(
                auth = r.get(AuthApi::class.java),
                storage = r.get(StorageApi::class.java),
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            )
        },
    )
}
