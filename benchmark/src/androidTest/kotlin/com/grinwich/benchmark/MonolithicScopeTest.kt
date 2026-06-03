package com.grinwich.benchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grinwich.sdk.api.AnalyticsApi
import com.grinwich.sdk.api.AuthApi
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.HashApi
import com.grinwich.sdk.api.SdkConfig
import com.grinwich.sdk.api.StorageApi
import com.grinwich.sdk.api.SyncApi
import com.grinwich.sdk.daggerb.DaggerBSdk
import com.grinwich.sdk.daggerc.DaggerCSdk
import com.grinwich.sdk.impl.KoinSdk
import com.grinwich.sdk.impl.SdkModule
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scope-identity guard for the MONOLITHIC patterns (B, C, Koin) — counterpart of
 * `StressTortureTest.scopeIdentity_*` for the multi-module patterns.
 *
 * The classic DI scoping bug this guards against: a Dagger `@Provides`/`@Binds`
 * (or a Koin binding) that should be a singleton but is missing its `@Scope` /
 * declared as `factory {}`, so each accessor call returns a FRESH instance. Here, unlike the
 * multi-module patterns (where the Resolver caches), `get()` resolves straight
 * from the Dagger `@Singleton` component / Koin container — so a missing scope
 * surfaces directly: resolving a service repeatedly must return the SAME instance.
 */
@RunWith(AndroidJUnit4::class)
class MonolithicScopeTest {

    private val config = SdkConfig(debug = false)

    @After
    fun tearDown() {
        runCatching { DaggerBSdk.shutdown() }
        runCatching { DaggerCSdk.shutdown() }
        runCatching { KoinSdk.shutdown() }
    }

    @Test
    fun scopeIdentity_daggerB() {
        DaggerBSdk.init(testContext, config, DaggerBSdk.Feature.entries.toSet())
        assertStableSingletons("daggerB") { DaggerBSdk.get(it) }
        DaggerBSdk.shutdown()
    }

    @Test
    fun scopeIdentity_daggerC() {
        DaggerCSdk.init(testContext, config, setOf("encryption", "auth", "storage", "analytics", "sync"))
        assertStableSingletons("daggerC") { DaggerCSdk.get(it) }
        DaggerCSdk.shutdown()
    }

    @Test
    fun scopeIdentity_koinSdk() {
        KoinSdk.init(
            testContext,
            setOf(
                SdkModule.Encryption.Default,
                SdkModule.Auth.Default,
                SdkModule.Storage.Secure,
                SdkModule.Analytics.Default,
                SdkModule.Sync.Default,
            ),
            config,
        )
        // Koin has no Class<*>-based get() on the facade — assert per reified type.
        assertStable("koinSdk: EncryptionApi") { KoinSdk.get<EncryptionApi>() }
        assertStable("koinSdk: HashApi") { KoinSdk.get<HashApi>() }
        assertStable("koinSdk: AuthApi") { KoinSdk.get<AuthApi>() }
        assertStable("koinSdk: StorageApi") { KoinSdk.get<StorageApi>() }
        assertStable("koinSdk: AnalyticsApi") { KoinSdk.get<AnalyticsApi>() }
        assertStable("koinSdk: SyncApi") { KoinSdk.get<SyncApi>() }
        KoinSdk.shutdown()
    }

    private fun assertStableSingletons(name: String, get: (Class<*>) -> Any) {
        val services = listOf(
            EncryptionApi::class.java,
            HashApi::class.java,
            AuthApi::class.java,
            StorageApi::class.java,
            AnalyticsApi::class.java,
            SyncApi::class.java,
        )
        for (svc in services) {
            val first = get(svc)
            repeat(5) { i ->
                assertSame(
                    "$name: ${svc.simpleName} must be a stable singleton (get #${i + 2} differed)",
                    first,
                    get(svc),
                )
            }
        }
    }

    private inline fun assertStable(label: String, crossinline get: () -> Any) {
        val first = get()
        repeat(5) { i ->
            assertSame("$label must be a stable singleton (get #${i + 2} differed)", first, get())
        }
    }
}
