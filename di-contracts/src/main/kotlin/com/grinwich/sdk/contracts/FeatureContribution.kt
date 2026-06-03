package com.grinwich.sdk.contracts

/**
 * Common header for feature contributions to the SDK.
 *
 * Implemented by:
 * - [FeatureProvider] (Resolver axis: patterns H, I, J, K, H2)
 * - [com.grinwich.sdk.contracts.koin.KoinFeatureProvider] (Koin axis: patterns L, M, N, O, P, Q)
 *
 * The two axes diverge in BOTH what they publish and how they build it: the
 * Resolver axis exposes a `Map<ServiceKey, (Resolver) -> Any>` of imperative
 * per-service constructors, the Koin axis a declarative `Module` plus its own
 * `Set<Class<*>>` of keys. Forcing a shared `services` shape would either couple
 * this neutral header to the Resolver type or yield an ugly `error("unsupported")`
 * contract, so only the genuinely common denominator lives here: the
 * contribution's lifecycle relative to the SDK.
 */
interface FeatureContribution {
    /**
     * If `true`, the contribution survives `shutdown()` and persists across
     * init/shutdown cycles (e.g. logger, applicationContext).
     */
    val persistent: Boolean
}
