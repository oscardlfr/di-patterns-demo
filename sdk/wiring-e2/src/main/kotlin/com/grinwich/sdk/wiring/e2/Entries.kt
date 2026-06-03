package com.grinwich.sdk.wiring.e2

import com.grinwich.sdk.api.*
import com.grinwich.sdk.contracts.AutoServiceEntry
import com.grinwich.sdk.contracts.ServiceKey
import com.grinwich.sdk.contracts.SharedComponent
import com.grinwich.sdk.feature.ana.AnaFeatureId
import com.grinwich.sdk.feature.ana.buildAnalyticsService
import com.grinwich.sdk.feature.auth.AuthFeatureId
import com.grinwich.sdk.feature.auth.buildAuthService
import com.grinwich.sdk.feature.core.CoreFeatureId
import com.grinwich.sdk.feature.enc.EncBundle
import com.grinwich.sdk.feature.enc.EncFeatureId
import com.grinwich.sdk.feature.enc.buildEncBundle
import com.grinwich.sdk.feature.observability.ObservabilityFeatureId
import com.grinwich.sdk.feature.observability.buildLogger
import com.grinwich.sdk.feature.stor.StorFeatureId
import com.grinwich.sdk.feature.stor.buildStorageService
import com.grinwich.sdk.feature.syn.SynFeatureId
import com.grinwich.sdk.feature.syn.buildSyncService

/**
 * AutoServiceEntry definitions for Pattern E2 (lazy, DFS).
 *
 * Same entries as E, but using `AutoServiceEntry`, whose
 * [AutoServiceEntry.services] map declares the keys up front for indexing.
 * Entries are installed at `init` but BUILT only when the first `get<T>()`
 * requires them; then every service factory of that feature runs once and the
 * results are cached.
 */

internal fun observabilityAutoEntry() = AutoServiceEntry(
    featureId = ObservabilityFeatureId::class.java,
    persistent = true,
    services = mapOf(ServiceKey(SdkLogger::class.java) to { buildLogger() }),
)

internal fun coreAutoEntry(config: SdkConfig, context: android.content.Context) = AutoServiceEntry(
    featureId = CoreFeatureId::class.java,
    services = mapOf(
        ServiceKey(SdkConfig::class.java) to { config },
        ServiceKey(android.content.Context::class.java) to { context.applicationContext },
    ),
)

internal fun encAutoEntry(): AutoServiceEntry {
    // Both services come from ONE @EncScope component; the memo builds it once and
    // shares it across the two factories. E2 builds every factory of a feature
    // when that feature is first required, so without the memo the bundle would
    // build twice and break scope sharing.
    val bundle = SharedComponent<EncBundle>()
    return AutoServiceEntry(
        featureId = EncFeatureId::class.java,
        dependencies = setOf(ObservabilityFeatureId::class.java),
        services = mapOf(
            ServiceKey(EncryptionApi::class.java) to { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption() },
            ServiceKey(HashApi::class.java) to { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash() },
        ),
    )
}

internal fun authAutoEntry() = AutoServiceEntry(
    featureId = AuthFeatureId::class.java,
    dependencies = setOf(ObservabilityFeatureId::class.java, EncFeatureId::class.java),
    services = mapOf(
        ServiceKey(AuthApi::class.java) to { r ->
            buildAuthService(
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            )
        },
    ),
)

internal fun storAutoEntry() = AutoServiceEntry(
    featureId = StorFeatureId::class.java,
    dependencies = setOf(
        ObservabilityFeatureId::class.java,
        CoreFeatureId::class.java,
        EncFeatureId::class.java,
    ),
    services = mapOf(
        ServiceKey(StorageApi::class.java) to { r ->
            buildStorageService(
                context = r.get(android.content.Context::class.java),
                config = r.get(SdkConfig::class.java),
                encryption = r.get(EncryptionApi::class.java),
                hash = r.get(HashApi::class.java),
                logger = r.get(SdkLogger::class.java),
            )
        },
    ),
)

internal fun anaAutoEntry() = AutoServiceEntry(
    featureId = AnaFeatureId::class.java,
    dependencies = setOf(ObservabilityFeatureId::class.java),
    services = mapOf(
        ServiceKey(AnalyticsApi::class.java) to { r -> buildAnalyticsService(r.get(SdkLogger::class.java)) },
    ),
)

internal fun synAutoEntry() = AutoServiceEntry(
    featureId = SynFeatureId::class.java,
    dependencies = setOf(
        ObservabilityFeatureId::class.java,
        EncFeatureId::class.java,
        AuthFeatureId::class.java,
        StorFeatureId::class.java,
    ),
    services = mapOf(
        ServiceKey(SyncApi::class.java) to { r ->
            buildSyncService(
                auth = r.get(AuthApi::class.java),
                storage = r.get(StorageApi::class.java),
                encryption = r.get(EncryptionApi::class.java),
                logger = r.get(SdkLogger::class.java),
            )
        },
    ),
)

internal fun allAutoEntries(context: android.content.Context, config: SdkConfig) = listOf(
    observabilityAutoEntry(),
    coreAutoEntry(config, context),
    encAutoEntry(),
    authAutoEntry(),
    storAutoEntry(),
    anaAutoEntry(),
    synAutoEntry(),
)
