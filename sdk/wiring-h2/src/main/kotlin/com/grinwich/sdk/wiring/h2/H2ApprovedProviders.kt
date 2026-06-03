package com.grinwich.sdk.wiring.h2

/**
 * Closed allowlist of FeatureProvider FQNs that Pattern H2 will register
 * during init.
 *
 * Identical set to Pattern H's `HApprovedProviders` — H2 consumes the very
 * same Dagger-flavor providers discovered via ServiceLoader. The only
 * difference between H and H2 is the **consumption strategy**: H2 drives the
 * [com.grinwich.sdk.contracts.Resolver] in `lazyServices = true` mode, so each
 * provider contributes per-service factories (built on first `get()`) instead
 * of a fully-materialized service map. The supply-chain defence is unchanged.
 *
 * Every entry is a class authored, audited and shipped by the SDK team.
 * Adding a new feature module requires a coordinated PR touching this set —
 * that PR is the formal record that the feature passed governance review.
 *
 * **Defends against compile-time supply-chain injection.** A malicious
 * dependency that ships a `META-INF/services/...FeatureProvider` descriptor
 * pointing to its own class is rejected by
 * [com.grinwich.sdk.contracts.Resolver.register] with
 * [com.grinwich.sdk.contracts.error.UnapprovedProviderException] because its
 * FQN is not on this list.
 */
internal object H2ApprovedProviders {
    val FQNS: Set<String> = setOf(
        // Synthetic — wiring constructs this directly with the caller's
        // Context + SdkConfig. Class is part of :di-contracts and just
        // republishes its constructor map; it cannot misbehave.
        "com.grinwich.sdk.contracts.SyntheticFeatureProvider",

        // Approved Dagger-flavor providers shipped by the SDK.
        "com.grinwich.sdk.feature.observability.ObservabilityProvider",
        "com.grinwich.sdk.feature.core.CoreProvider",
        "com.grinwich.sdk.feature.enc.EncProvider",
        "com.grinwich.sdk.feature.auth.AuthProvider",
        "com.grinwich.sdk.feature.stor.StorProvider",
        "com.grinwich.sdk.feature.ana.AnaProvider",
        "com.grinwich.sdk.feature.syn.SynProvider",
    )
}
