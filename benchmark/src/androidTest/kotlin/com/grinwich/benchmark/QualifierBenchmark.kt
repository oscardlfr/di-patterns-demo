package com.grinwich.benchmark

import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.QualifiedFeatureProvider
import com.grinwich.sdk.contracts.QualifierResolver
import com.grinwich.sdk.contracts.Resolver
import com.grinwich.sdk.contracts.ServiceKey
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Isolates the cost of the qualifier variant's richer key. The mainline
 * [Resolver] keys warm resolves by identity-hash `Class<*>`; [QualifierResolver]
 * keys by `ServiceKey` (type + qualifier), allocating + structurally hashing a
 * key on every `get()`. Same trivial cached service in both, so the only
 * variable is the key strategy — this is the "what qualifiers cost on warm
 * resolve" number, and the reason qualifiers live in their own variant rather
 * than on the hot path of the common patterns (H/I/J/K/H2/E2).
 *
 * Run: `:benchmark:connectedReleaseAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.grinwich.benchmark.QualifierBenchmark`
 */
@RunWith(AndroidJUnit4::class)
class QualifierBenchmark {

    @get:Rule
    val benchmarkRule = BenchmarkRule()

    private interface Svc
    private class Impl : Svc

    private class ClassProvider : FeatureProvider() {
        override val flavor = Flavor.PURE
        override val services = mapOf<Class<*>, (Resolver) -> Any>(Svc::class.java to { Impl() })
    }

    private class QualProvider : QualifiedFeatureProvider() {
        override val services = mapOf<ServiceKey, (QualifierResolver) -> Any>(
            ServiceKey(Svc::class.java, "variant") to { Impl() },
        )
    }

    // -- Mainline: Class<*> key (identity hash, zero per-resolve allocation). --
    @Test
    fun resolveWarm_mainline_Class() {
        val resolver = Resolver().apply { register(ClassProvider()) }
        resolver.get(Svc::class.java) // build + warm the cache
        benchmarkRule.measureRepeated {
            Sink.v = resolver.get(Svc::class.java)
        }
    }

    // -- Qualifier variant: ServiceKey key (alloc + structural hash per get). --
    @Test
    fun resolveWarm_qualifier_ServiceKey() {
        val resolver = QualifierResolver().apply { register(QualProvider()) }
        resolver.get(Svc::class.java, "variant") // build + warm the cache
        benchmarkRule.measureRepeated {
            Sink.v = resolver.get(Svc::class.java, "variant")
        }
    }

    /** Volatile sink so the resolved value survives R8 dead-code elimination. */
    private object Sink {
        @JvmStatic
        @Volatile
        var v: Any? = null
    }
}
