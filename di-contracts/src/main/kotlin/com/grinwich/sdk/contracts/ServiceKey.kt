package com.grinwich.sdk.contracts

/**
 * Identity of a published service on the Resolver axis: its [type] plus an
 * optional neutral [qualifier] tag.
 *
 * A `null` qualifier is the common case — one provider per service type. A
 * non-null qualifier lets several providers publish the **same** type side by
 * side (e.g. two `StorageApi` backends), disambiguated at
 * `Resolver.get(type, qualifier)`.
 *
 * The qualifier is [Any]? to keep `di-contracts` neutral: the contract imposes
 * no qualifier type, so callers use whatever tag fits (an enum, a String, a
 * marker object). Equality is structural (data class), so tags compare by value.
 */
data class ServiceKey(val type: Class<*>, val qualifier: Any? = null)

/**
 * Terse authoring helper for [FeatureProvider.services]: pairs a service [type]
 * (no qualifier) with its constructor, so the common case reads almost like a
 * plain class key:
 *
 * ```kotlin
 * override val services = mapOf(
 *     AuthApi::class.java provides { r -> DefaultAuthService(r.get(SdkLogger::class.java)) },
 * )
 * ```
 *
 * For a qualified service, build the key explicitly:
 * `ServiceKey(StorageApi::class.java, "fake") to { r -> ... }`.
 */
infix fun Class<*>.provides(factory: (Resolver) -> Any): Pair<ServiceKey, (Resolver) -> Any> =
    ServiceKey(this) to factory

/** Human-readable rendering for diagnostics: `ServiceA`, or `ServiceA@tag` when qualified. */
internal fun ServiceKey.describe(): String =
    if (qualifier == null) type.simpleName else "${type.simpleName}@$qualifier"
