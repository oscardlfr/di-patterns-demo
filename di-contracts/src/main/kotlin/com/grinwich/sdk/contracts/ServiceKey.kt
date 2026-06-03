package com.grinwich.sdk.contracts

/**
 * Service identity with an optional qualifier tag — the key type of the
 * **qualifier variant** (`QualifierResolver`).
 *
 * The mainline [Resolver] keys services by plain `Class<*>`: one provider per
 * type, identity-hash lookup, zero per-resolve allocation. `ServiceKey` only
 * comes into play in the qualifier variant, where a provider may publish the
 * SAME type under several tags, disambiguated at `get(type, qualifier)`.
 *
 * The qualifier is [Any]? to stay neutral: `di-contracts` imposes no qualifier
 * type, so callers use whatever tag fits (an enum, a String, a marker object).
 * Equality is structural (data class), so tags compare by value.
 */
data class ServiceKey(val type: Class<*>, val qualifier: Any? = null)
