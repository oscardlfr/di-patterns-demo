package com.grinwich.sdk.contracts

import com.grinwich.sdk.contracts.error.NoProviderFoundException
import com.grinwich.sdk.contracts.error.ServiceCastException
import com.grinwich.sdk.contracts.error.ServiceNotAvailableException
import com.grinwich.sdk.contracts.error.ServiceOverrideException
import java.util.concurrent.ConcurrentHashMap

/**
 * Qualifier-axis sibling of [FeatureProvider]: publishes services keyed by
 * [ServiceKey] (type + qualifier) instead of plain `Class<*>`, so several
 * providers can expose the **same** type under different tags.
 *
 * This is the **qualifier variant** — a deliberate counterpart to the mainline
 * Resolver axis, kept separate so the common patterns (H/I/J/K/H2/E2) pay no
 * `ServiceKey` cost. Consumed by [QualifierResolver].
 */
abstract class QualifiedFeatureProvider {
    /** Service key (type + optional qualifier) → per-service constructor. */
    abstract val services: Map<ServiceKey, (QualifierResolver) -> Any>
}

/**
 * Qualifier-aware sibling of [Resolver]. Where the mainline [Resolver] keys
 * services by plain `Class<*>` — one provider per type, identity-hash lookup,
 * zero per-resolve allocation — this variant keys by [ServiceKey] = (type,
 * qualifier), letting several providers publish the same type side by side:
 * `get(StorageApi, "fake")` vs `get(StorageApi, "real")`.
 *
 * Eager + cached, mirroring the mainline eager path: each provider builds its
 * services on first touch and the results are cached. The override gate is
 * per-`ServiceKey`, so `(Storage, "a")` and `(Storage, "b")` coexist but the
 * same `(Storage, "a")` from two providers is rejected.
 *
 * **The trade-off it exists to demonstrate:** the richer key costs a `ServiceKey`
 * allocation + structural hash on every `get()`, versus the mainline's
 * identity-hash `Class` lookup. `QualifierBenchmark` quantifies it — which is
 * exactly why qualifiers live here, off the hot path of the common patterns.
 */
class QualifierResolver {
    private val lock = Any()
    private val serviceIndex = HashMap<ServiceKey, QualifiedFeatureProvider>()
    private val built = java.util.Collections.newSetFromMap(
        ConcurrentHashMap<QualifiedFeatureProvider, Boolean>()
    )
    private val resolvedServices = ConcurrentHashMap<ServiceKey, Any>()

    fun register(provider: QualifiedFeatureProvider) {
        for (key in provider.services.keys) {
            val existing = serviceIndex[key]
            if (existing != null && existing != provider) {
                throw ServiceOverrideException(
                    serviceName = key.describe(),
                    existingProviderName = existing::class.java.simpleName,
                    attemptedProviderName = provider::class.java.simpleName,
                )
            }
            serviceIndex[key] = provider
        }
    }

    /** Resolves [clazz] published under [qualifier] (`null` = the unqualified tag). */
    fun <T : Any> get(clazz: Class<T>, qualifier: Any? = null): T {
        val key = ServiceKey(clazz, qualifier)
        resolvedServices[key]?.let { return castOrThrow(clazz, it) }
        val provider = serviceIndex[key] ?: throw NoProviderFoundException(key.describe())
        ensureBuilt(provider)
        val resolved = resolvedServices[key]
            ?: throw ServiceNotAvailableException(key.describe(), provider::class.java.simpleName)
        return castOrThrow(clazz, resolved)
    }

    private fun ensureBuilt(provider: QualifiedFeatureProvider) {
        if (provider in built) return
        synchronized(lock) {
            if (provider in built) return
            for ((key, factory) in provider.services) resolvedServices[key] = factory(this)
            built.add(provider) // LAST — gate for other threads
        }
    }

    private fun <T : Any> castOrThrow(clazz: Class<T>, instance: Any): T = try {
        clazz.cast(instance)
    } catch (e: ClassCastException) {
        throw ServiceCastException(clazz.simpleName, e)
    }
}

/** Human-readable rendering for diagnostics: `StorageApi`, or `StorageApi@tag` when qualified. */
internal fun ServiceKey.describe(): String =
    if (qualifier == null) type.simpleName else "${type.simpleName}@$qualifier"
