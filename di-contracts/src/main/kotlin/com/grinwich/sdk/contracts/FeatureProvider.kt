package com.grinwich.sdk.contracts

import com.grinwich.sdk.contracts.error.CircularDependencyException
import com.grinwich.sdk.contracts.error.NoProviderFoundException
import com.grinwich.sdk.contracts.error.ProviderAlreadyFailedException
import com.grinwich.sdk.contracts.error.ProviderBuildException
import com.grinwich.sdk.contracts.error.ServiceCastException
import com.grinwich.sdk.contracts.error.ServiceNotAvailableException
import com.grinwich.sdk.contracts.error.ServiceOverrideException
import com.grinwich.sdk.contracts.error.UnapprovedProviderException
import java.util.concurrent.ConcurrentHashMap

/**
 * Provider implementation flavor.
 *
 * - [DAGGER]: feature-impl builds with Dagger (@Component + KSP).
 * - [PURE]: feature-impl builds by invoking constructors manually.
 * - [KI]: feature-impl builds with kotlin-inject (@Component + KSP).
 * - [SYNTHETIC]: provider injected by the wiring (e.g. Context, SdkConfig).
 *   Not discovered via ServiceLoader — the wiring constructs and registers it.
 *
 * H filters by [DAGGER], I by [PURE], J by [KI]. Wirings ignore [SYNTHETIC] in
 * ServiceLoader filters (they are never there). Synthetics are always
 * registered manually.
 */
enum class Flavor { DAGGER, PURE, KI, SYNTHETIC }

/**
 * Feature contribution to the SDK, resolved by [Resolver] (imperative axis).
 *
 * The provider publishes a map of constructed services directly (not an
 * intermediate typed "provision"), and wirings filter by [flavor] when
 * discovering them via ServiceLoader.
 *
 * Discovery via `ServiceLoader.load(FeatureProvider::class.java)` — requires a
 * no-arg constructor on every concrete implementation. Synthetics do not
 * require a no-arg ctor — the wiring constructs them directly.
 */
abstract class FeatureProvider : FeatureContribution {

    /** Implementation flavor. */
    abstract val flavor: Flavor

    /**
     * If `true`, this contribution survives `shutdown()`/`clear()`.
     * Persistent contributions are tied to the app lifecycle, not the SDK's.
     * Example: the logger holds file handles, buffers, correlation IDs.
     */
    override val persistent: Boolean = false

    /**
     * The single source of truth for what this feature contributes: a map from
     * service type (a `Class<*>` key, known at registration WITHOUT building
     * anything) to a **per-service constructor** invoked on demand with the
     * [Resolver].
     *
     * One declaration replaces the former `services: Set` (keys) +
     * `build(resolver)` (eager) + `buildLazy(resolver)` (lazy) triplet:
     *  - **Registration** indexes [services]`.keys` — cheap, builds nothing.
     *  - **Eager wirings (H/I/J/K):** the Resolver invokes every constructor once
     *    at first touch and caches the result (byte-equivalent to the old
     *    `build()`).
     *  - **Lazy wiring (H2):** the Resolver registers the constructors and
     *    dispatches each on its own first `get()` WITHOUT memoizing — singleton
     *    identity is owned by the constructor's scope (a framework `@Scope`, or a
     *    provider-level [SharedComponent]).
     *
     * Cross-feature dependencies are requested inside a constructor via
     * `resolver.get(OtherApi::class.java)`. A multi-service provider whose
     * services come from one `@Scope` component memoizes that component with a
     * [SharedComponent] so it is built once and shared by the siblings.
     *
     * Keys are plain `Class<*>` — one provider per type, identity-hash lookup,
     * zero per-resolve allocation. Publishing the SAME type under several tags
     * (qualifiers) is the qualifier variant's job, not this mainline contract —
     * see `QualifierResolver` / [ServiceKey]. Use the [provides] helper:
     * `mapOf(AuthApi::class.java provides { r -> ... })`.
     */
    abstract val services: Map<Class<*>, (Resolver) -> Any>
}

/**
 * Terse authoring helper for [FeatureProvider.services]: pairs a service type
 * with its constructor, widening `Class<T>` to the contract's `Class<*>` key so
 * `mapOf(...)` infers `Map<Class<*>, (Resolver) -> Any>`:
 *
 * ```kotlin
 * override val services = mapOf(
 *     AuthApi::class.java provides { r -> DefaultAuthService(r.get(SdkLogger::class.java)) },
 * )
 * ```
 */
infix fun Class<*>.provides(factory: (Resolver) -> Any): Pair<Class<*>, (Resolver) -> Any> =
    this to factory

/**
 * "Synthetic" provider injected by the wiring during init() — wraps
 * dependencies supplied by the SDK caller (`Context`, `SdkConfig`) and
 * publishes them as regular services.
 *
 * Not discovered via ServiceLoader. Typical usage in the wiring:
 *
 * ```kotlin
 * resolver.register(SyntheticFeatureProvider(mapOf(
 *     SdkConfig::class.java to config,
 *     Context::class.java to context.applicationContext,
 * )))
 * ```
 *
 * Replaces the former `Resolver.bootstrap()` method, unifying the mechanism:
 * **every service comes from a `FeatureProvider`**, with no special paths in
 * the Resolver.
 */
class SyntheticFeatureProvider(
    private val provided: Map<Class<*>, Any>,
    override val persistent: Boolean = false,
) : FeatureProvider() {
    override val flavor: Flavor = Flavor.SYNTHETIC

    // Each pre-built value becomes a constant factory: eager caches it once;
    // lazy dispatch returns the same captured instance every time (identity is
    // the captured value — the old default-buildLazy semantics for synthetics).
    override val services: Map<Class<*>, (Resolver) -> Any> =
        provided.mapValues { (_, instance) -> { _: Resolver -> instance } }
}

/**
 * Runtime resolver — builds contributions on demand via implicit DFS.
 *
 * **100% neutral**: does not know any type from `:sdk:api`. Every service is
 * published as a `FeatureProvider` (including infra — Context, SdkConfig —
 * via [SyntheticFeatureProvider]). Single mechanism, single path.
 *
 * Thread-safe: `ensureBuilt()` uses a reentrant lock; concurrent access from
 * multiple threads never causes double construction or partial state. After
 * the first build, `get()` takes a fast path without contention.
 */
class Resolver(
    /**
     * Allowlist applied to every [register] call. Production wirings
     * pass [ProviderAllowlist.strict] enumerating every approved
     * provider FQN (defends against compile-time supply-chain
     * injection). Tests and demo wirings use [ProviderAllowlist.OPEN]
     * (the default) to register fakes without enumeration.
     */
    private val allowlist: ProviderAllowlist = ProviderAllowlist.OPEN,
    /**
     * When `true`, the Resolver becomes a **pure lazy dispatcher** (pattern H2):
     * it registers each provider's [FeatureProvider.services] constructors and
     * calls through one on every `get()` WITHOUT memoizing the result. Singleton
     * identity is delegated to the constructor's scope (a framework `@Scope`, a
     * provider-level [SharedComponent], or a captured value).
     *
     * When `false` (default), this is the eager engine used by patterns
     * H/I/J/K: each provider's constructors are invoked once at first touch and
     * the results cached in [resolvedServices], the Resolver owning the
     * singleton.
     */
    private val lazyServices: Boolean = false,
) {

    private val lock = Any()
    private val serviceIndex = HashMap<Class<*>, FeatureProvider>()
    private val built = java.util.Collections.newSetFromMap(ConcurrentHashMap<FeatureProvider, Boolean>())
    private val resolvedServices = ConcurrentHashMap<Class<*>, Any>()

    /**
     * Per-service factories registered in lazy mode ([lazyServices] = true).
     * Populated by [ensureBuilt] directly from [FeatureProvider.services] — the
     * provider's `(Resolver) -> Any` constructors stored as-is (no per-service
     * wrapper closure); dispatched by [get] as `factory(this)`, never memoized.
     * Singleton identity is owned by the factory's scope. Empty on the eager path.
     */
    private val serviceFactories = ConcurrentHashMap<Class<*>, (Resolver) -> Any>()

    /**
     * Providers whose construction is in progress on some thread. Populated when
     * entering [ensureBuilt] under [lock] and drained in the `finally` block.
     * Membership in this set signals a cycle: the provider was reached again
     * before it finished building, so resolving any of its services would
     * recurse back into itself.
     */
    private val buildingProviders = java.util.Collections.newSetFromMap(
        ConcurrentHashMap<FeatureProvider, Boolean>()
    )

    /**
     * Providers whose last construction attempt threw. A registry never retries
     * a failed provider: [clear] must run first, which also re-registers the
     * wiring-supplied synthetics with fresh state.
     */
    private val failedProviders = java.util.Collections.newSetFromMap(
        ConcurrentHashMap<FeatureProvider, Boolean>()
    )

    /**
     * Persistent providers keyed by class — O(1) dedup in [register].
     * `ServiceLoader.load()` returns a fresh instance on every init, but the
     * provider class is stable, so using the class as the key keeps the map
     * bounded to the number of distinct persistent contributions (~1-3).
     */
    private val persistentByClass = ConcurrentHashMap<kotlin.reflect.KClass<out FeatureProvider>, FeatureProvider>()

    /**
     * O(1) read of [builtFeatureCount]. Maintained by [ensureBuilt]/[clear]
     * instead of `built.count { ... }`, which was O(B×P).
     */
    private val nonPersistentBuiltCount = java.util.concurrent.atomic.AtomicInteger(0)

    fun register(provider: FeatureProvider) {
        // (1) Allowlist gate — rejects anything not on the approved list.
        // OPEN allowlist accepts everything, used by tests and demos.
        if (!allowlist.isApproved(provider)) {
            throw UnapprovedProviderException(provider::class.java.name)
        }

        // (2) Persistent dedup — same class re-registered (e.g. ServiceLoader
        // returning a fresh instance on every init) reuses the original
        // instance and re-points serviceIndex to it.
        if (provider.persistent) {
            val existing = persistentByClass.putIfAbsent(provider::class, provider)
            if (existing != null) {
                for (svc in existing.services.keys) serviceIndex[svc] = existing
                return
            }
        }

        // (3) Service override gate — two distinct providers cannot publish
        // the same service class. First-wins; subsequent attempts throw a
        // typed exception so accidental collisions and hijack attempts are
        // both surfaced loudly. To swap a provider explicitly, call clear()
        // first.
        for (svc in provider.services.keys) {
            val existing = serviceIndex[svc]
            if (existing != null && existing != provider) {
                throw ServiceOverrideException(
                    serviceName = svc.simpleName,
                    existingProviderName = existing::class.java.simpleName,
                    attemptedProviderName = provider::class.java.simpleName,
                )
            }
            serviceIndex[svc] = provider
        }
    }

    fun <T : Any> get(clazz: Class<T>): T {
        resolvedServices[clazz]?.let { return castOrThrow(clazz, it) }
        val provider = serviceIndex[clazz] ?: throw NoProviderFoundException(clazz.simpleName)
        ensureBuilt(provider)
        if (lazyServices) {
            // Pure dispatch: ensureBuilt registered the provider's factories.
            // Call through — the Resolver does NOT memoize; identity is owned by
            // the factory's scope (a framework @Scope or a provider-level
            // SharedComponent). Siblings of a multi-service provider stay deferred
            // because their factory is simply never invoked.
            val factory = serviceFactories[clazz]
                ?: throw ServiceNotAvailableException(
                    serviceName = clazz.simpleName,
                    providerName = provider::class.java.simpleName,
                )
            return try {
                castOrThrow(clazz, factory(this))
            } catch (e: StackOverflowError) {
                // Lock-free dispatch resolves cross-dependencies at first access,
                // not under the build lock, so a pathological cross-provider cycle
                // reachable only through a deferred factory recurses here instead
                // of being caught in ensureBuilt (eager wirings still catch it
                // natively, under the lock). Convert the structural overflow into
                // the domain's typed exception at the dispatch boundary — the real
                // graph is shallow, so no legitimate resolution overflows.
                throw CircularDependencyException(clazz.simpleName)
            }
        }
        val resolved = resolvedServices[clazz]
            ?: throw ServiceNotAvailableException(
                serviceName = clazz.simpleName,
                providerName = provider::class.java.simpleName,
            )
        return castOrThrow(clazz, resolved)
    }

    private fun <T : Any> castOrThrow(clazz: Class<T>, instance: Any): T = try {
        // `Class.cast` arrives as a Java platform type; assigning it to a
        // non-nullable T variable lets the compiler coerce without `!!`.
        val cast: T = clazz.cast(instance)
        cast
    } catch (e: ClassCastException) {
        throw ServiceCastException(clazz.simpleName, e)
    }

    private fun ensureBuilt(provider: FeatureProvider) {
        if (provider in built) return
        // Fast-fail for already-failed providers avoids a lock round-trip on
        // repeated resolutions. `failedProviders` only grows outside [clear],
        // so a stale read is harmless — the in-lock check catches it either
        // way.
        if (provider in failedProviders) {
            throw ProviderAlreadyFailedException(provider::class.java.simpleName)
        }
        synchronized(lock) {
            if (provider in built) return
            if (provider in failedProviders) {
                throw ProviderAlreadyFailedException(provider::class.java.simpleName)
            }
            // A second thread blocks at [synchronized] and cannot observe this
            // set mid-build; the only way to reach a provider that is already
            // here is a reentrant call on the same thread that put it there,
            // i.e. a cycle.
            if (provider in buildingProviders) {
                throw CircularDependencyException(provider::class.java.simpleName)
            }
            buildingProviders.add(provider)
            try {
                if (lazyServices) {
                    // Lazy (H2): register each per-service constructor as-is WITHOUT
                    // invoking it (stored directly — get() calls factory(this), no
                    // wrapper closure). Nothing is built here: siblings stay deferred
                    // until their own get(), a factory's cross-deps resolve at first
                    // dispatch, identity is owned by the factory's scope, the
                    // Resolver never memoizes.
                    for ((key, factory) in provider.services) {
                        serviceFactories[key] = factory
                    }
                } else {
                    // Eager (H/I/J/K): invoke every factory ONCE and cache. Every
                    // cross-get() runs here under the lock with the provider in
                    // buildingProviders, so cross-cycles are caught — byte-
                    // equivalent to the old build().
                    for ((key, factory) in provider.services) {
                        resolvedServices[key] = factory(this)
                    }
                }
                built.add(provider) // LAST — gate for other threads
                if (!provider.persistent) nonPersistentBuiltCount.incrementAndGet()
            } catch (e: com.grinwich.sdk.contracts.error.DependencyResolutionException) {
                // Propagate domain failures untouched: wrapping them would
                // obscure the original cause (cycles, missing providers in
                // upstream dependencies, ...).
                throw e
            } catch (t: Throwable) {
                failedProviders.add(provider)
                throw ProviderBuildException(provider::class.java.simpleName, t)
            } finally {
                buildingProviders.remove(provider)
            }
        }
    }

    /**
     * Number of non-persistent contributions built. **O(1)**.
     *
     * Excludes persistent ones (logger) because they survive shutdown and are
     * tied to the app lifecycle, not the SDK's.
     */
    val builtFeatureCount: Int get() = nonPersistentBuiltCount.get()

    /**
     * Clears the built graph, preserving only persistent providers.
     *
     * Synthetics (Context, SdkConfig) are NOT persistent by default — the
     * wiring re-registers them on the next init() with fresh values.
     * Observability (logger) IS persistent and survives.
     */
    fun clear() {
        synchronized(lock) {
            val persistent = persistentByClass.values
            // Services to preserve: those from persistent providers already built.
            val toKeep = persistent
                .filter { it in built }
                .flatMap { p -> p.services.keys.mapNotNull { svc ->
                    resolvedServices[svc]?.let { svc to it }
                } }
                .toMap()

            // Reset index — the wiring re-registers fresh synthetics on next init.
            serviceIndex.clear()
            for (p in persistent) {
                if (p in built) {
                    for (svc in p.services.keys) serviceIndex[svc] = p
                }
            }

            // Convert to HashSet for O(1) contains in retainAll (the Map's
            // `values` view uses O(N) linear scan for contains).
            built.retainAll(persistent.toHashSet())
            resolvedServices.clear()
            resolvedServices.putAll(toKeep)
            // Lazy mode: persistent providers keep their per-service factories
            // (parallel to toKeep above); everything else is dropped. No-op on
            // the eager path, where serviceFactories is always empty.
            if (serviceFactories.isNotEmpty()) {
                val keptServices = persistent
                    .filter { it in built }
                    .flatMap { it.services.keys }
                    .toHashSet()
                val factoriesToKeep = serviceFactories.filterKeys { it in keptServices }
                serviceFactories.clear()
                serviceFactories.putAll(factoriesToKeep)
            }
            // Reset transient build state. `buildingProviders` only holds
            // entries while a thread is inside `ensureBuilt`; if `clear()` is
            // called concurrently with a build, the losing thread will drain
            // its own entry in `finally`. `failedProviders` is reset so the
            // next init starts from a clean slate.
            failedProviders.clear()
            nonPersistentBuiltCount.set(0)
        }
    }
}
