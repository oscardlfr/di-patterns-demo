package com.grinwich.sdk.wiring.h2

import com.grinwich.sdk.api.MultiModuleSdkApi
import com.grinwich.sdk.api.SdkConfig
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.ProviderAllowlist
import com.grinwich.sdk.contracts.Resolver
import com.grinwich.sdk.contracts.SyntheticFeatureProvider
import com.grinwich.sdk.contracts.error.DependencyResolutionException
import java.util.ServiceLoader

/**
 * Pattern H2: Auto-Discovery with ServiceLoader + **per-service lazy factories**.
 *
 * The lazy-factory sibling of Pattern H. Discovery, allowlist and the consumed
 * providers are identical to H — the only difference is that the [Resolver]
 * runs in `lazyServices = true` mode: every provider contributes a map of
 * per-service factories via [FeatureProvider.buildLazy] instead of a
 * fully-materialized service map, and each service is instantiated only on its
 * own first `get()`.
 *
 * Where this matters: a provider that publishes **several** services from one
 * Dagger `@Scope` component (e.g. `EncProvider` → `EncryptionApi` + `HashApi`).
 * In H, asking for `EncryptionApi` materializes `HashApi` too (the whole map is
 * built at once). In H2, `HashApi` stays deferred until requested — the Dagger
 * `@EncScope` owns each singleton's lifecycle, so the factory only **defers**
 * construction; Dagger still guarantees identity. This delegates the real
 * singleton responsibility to Dagger scopes via factory lambdas at the resolver
 * boundary (vs O2/P2/Q2, which use framework `Lazy<T>` at the injection site).
 *
 * Logger is resolved lazily from ObservabilityProvider on first access and
 * persists across init/shutdown cycles (resolver caches it).
 */
object MultiModuleSdkH2 : MultiModuleSdkApi {

    /** Serializes [init] and [shutdown]; [get] runs lock-free. */
    private val lifecycleLock = Any()

    /**
     * Resolver in **lazy-services** mode with a strict allowlist of approved
     * provider FQNs. Any provider discovered via ServiceLoader whose class is
     * not in [H2ApprovedProviders.FQNS] is rejected at [Resolver.register] time
     * with `UnapprovedProviderException` — supply-chain compile-time defence.
     */
    private val resolver = Resolver(
        allowlist = ProviderAllowlist.strict(H2ApprovedProviders.FQNS),
        lazyServices = true,
    )
    private var _initialized = false

    override val isInitialized: Boolean get() = _initialized

    override val builtFeatureCount: Int get() = resolver.builtFeatureCount

    override fun init(context: android.content.Context, config: SdkConfig) {
        synchronized(lifecycleLock) {
            check(!_initialized) { "MultiModuleSdkH2 already initialized. Call shutdown() first." }
            resolver.register(SyntheticFeatureProvider(mapOf(
                SdkConfig::class.java to config,
                android.content.Context::class.java to context.applicationContext,
            )))

            // H2 filters by DAGGER: only consumes providers with the Dagger flavor.
            ServiceLoader.load(FeatureProvider::class.java)
                .filter { it.flavor == Flavor.DAGGER }
                .forEach { resolver.register(it) }

            _initialized = true
        }
    }

    override fun <T : Any> get(clazz: Class<T>): T {
        check(_initialized) { "MultiModuleSdkH2 not initialized." }
        return try {
            resolver.get(clazz)
        } catch (e: DependencyResolutionException) {
            // Concurrent shutdown can drain the resolver between the
            // initialization check above and the resolution below. Surface
            // that race as a lifecycle error so callers only see two
            // contracts: either the SDK returns a service, or it reports
            // "not initialized".
            if (!_initialized) throw IllegalStateException("MultiModuleSdkH2 not initialized.", e)
            throw e
        }
    }

    inline fun <reified T : Any> get(): T = get(T::class.java)

    override fun shutdown() {
        synchronized(lifecycleLock) {
            if (!_initialized) return
            resolver.clear()
            _initialized = false
        }
    }
}
