package com.grinwich.sdk.feature.stor

import android.content.Context
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.HashApi
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.StorageBackend
import com.grinwich.sdk.api.SdkLogger
import com.grinwich.sdk.api.SdkConfig
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.provides

/** Storage provider with flavor [Flavor.PURE]. Consumed by pattern I. */
class StorPureProvider : FeatureProvider() {
    override val flavor = Flavor.PURE
    override val services = mapOf(
        StorageApi::class.java provides { r ->
            val context = r.get(Context::class.java)
            val encryption = r.get(EncryptionApi::class.java)
            val hash = r.get(HashApi::class.java)
            val logger = r.get(SdkLogger::class.java)
            when (r.get(SdkConfig::class.java).storageBackend) {
                StorageBackend.FAKE -> FakeStorageService(encryption, hash, logger)
                StorageBackend.SHARED_PREFS -> SharedPrefsStorageService(context, encryption, hash, logger)
                StorageBackend.DATA_STORE -> DataStoreStorageService(context, encryption, hash, logger)
            }
        },
    )
}
