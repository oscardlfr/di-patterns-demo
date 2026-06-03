package com.grinwich.sdk.contracts

/**
 * Per-provider-instance, thread-safe, lock-free-on-hit memo of a single built
 * value — a scoped DI **component** shared by the sibling services of a
 * multi-service provider, or the single scoped instance of a provider whose
 * factory builds a fresh component per call.
 *
 * Why it exists: under the unified [FeatureProvider.services] contract the
 * [Resolver] is a **pure dispatcher** in lazy mode (pattern H2) — it never
 * memoizes a service. Identity of a singleton must therefore be owned at the
 * provider boundary, exactly as the old `buildLazy` default did implicitly by
 * building once and capturing the instance. [SharedComponent] makes that
 * explicit:
 *
 * ```kotlin
 * private val bundle = SharedComponent<EncBundle>()
 * override val services = mapOf(
 *     EncryptionApi::class.java provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.encryption() },
 *     HashApi::class.java        provides { r -> bundle { buildEncBundle(r.get(SdkLogger::class.java)) }.hash() },
 * )
 * ```
 *
 * The component builds **once** (the first sibling to dispatch wins); the
 * framework `@Scope` inside it still owns each service's identity. The holder
 * lives on the provider **instance**, and `ServiceLoader` returns a fresh
 * provider per `init()`, so each SDK lifecycle gets a fresh component
 * (instance-freshness) while every `get()` within one lifecycle returns the same
 * singleton (scope-identity). This is provider-level memoization, **not** a
 * Resolver cache — invariant the H2 design depends on.
 */
class SharedComponent<T : Any> {
    @Volatile
    private var value: T? = null
    private val lock = Any()

    /** Returns the memoized value, building it via [build] on the first call only. */
    operator fun invoke(build: () -> T): T =
        value ?: synchronized(lock) { value ?: build().also { value = it } }
}
