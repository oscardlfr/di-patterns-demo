package com.grinwich.benchmark

import androidx.benchmark.junit4.BenchmarkRule
import androidx.benchmark.junit4.measureRepeated
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.grinwich.sdk.api.EncryptionApi
import com.grinwich.sdk.api.SdkConfig
import com.grinwich.sdk.contracts.FeatureProvider
import com.grinwich.sdk.contracts.Flavor
import com.grinwich.sdk.contracts.Resolver
import com.grinwich.sdk.wiring.h.MultiModuleSdkH
import com.grinwich.sdk.wiring.h2.MultiModuleSdkH2
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * H vs H2 timing comparison — isolates the one place the lazy-factory variant
 * pays off: a **multi-service provider that is only partially consumed**.
 *
 * The deterministic proof that H2 defers a sibling service (and H does not)
 * lives in `ResolverTest` ("lazy mode defers sibling services..."), which counts
 * actual constructions via a test-local provider — no production probe needed.
 * This class quantifies the cost difference:
 *
 *  - `realEncResolve_*`: real graph. H builds Encryption + Hash on first access;
 *    H2 builds Encryption only. Hash is cheap here, so the delta is small — the
 *    honest real-world number.
 *  - `heavyPartial_*` / `heavyFull_*`: a synthetic provider exposing 6 services
 *    with real construction cost. `heavyPartial` (get 1 of 6) shows the ceiling
 *    of the advantage (lazy skips 5 constructions); `heavyFull` (get all 6)
 *    shows the flip side — when everything is used, lazy only adds per-factory
 *    overhead and eager wins.
 *
 * Run: `:benchmark:connectedReleaseAndroidTest -Pandroid.testInstrumentationRunnerArguments.patterns=H,H2`
 */
@RunWith(AndroidJUnit4::class)
class H2ComparisonBenchmark {

    @get:Rule
    val benchmarkRule = BenchmarkRule()

    @get:Rule
    val patternFilter = PatternFilterRule()

    private val config = SdkConfig(debug = false)

    @After
    fun tearDown() {
        // Idempotent — leaves no SDK initialized even if an assertion above threw.
        MultiModuleSdkH.shutdown()
        MultiModuleSdkH2.shutdown()
    }

    // ════════════════════════════════════════════════════════
    // 1. REAL GRAPH — resolve Encryption only (never Hash)
    //    H builds Encryption + Hash; H2 builds Encryption only.
    //    Measures just the resolution (init/shutdown excluded).
    // ════════════════════════════════════════════════════════

    @Test fun realEncResolve_H() = realEncResolve(MultiModuleSdkH)
    @Test fun realEncResolve_H2() = realEncResolve(MultiModuleSdkH2)

    private fun realEncResolve(sdk: com.grinwich.sdk.api.MultiModuleSdkApi) =
        benchmarkRule.measureRepeated {
            runWithMeasurementDisabled { sdk.init(testContext, config) }
            sdk.get(EncryptionApi::class.java) // H also builds Hash here; H2 does not
            runWithMeasurementDisabled { sdk.shutdown() }
        }

    // ════════════════════════════════════════════════════════
    // 2. SYNTHETIC HEAVY PROVIDER — 6 services, real build cost
    //    Registered directly on eager vs lazy Resolver (no ServiceLoader,
    //    no SDK) so the only variable is the build strategy.
    // ════════════════════════════════════════════════════════

    // -- Partial consumption: get 1 of 6. Lazy skips 5 constructions. --
    @Test fun heavyPartial_eager_H() = heavyPartial(lazy = false)
    @Test fun heavyPartial_lazy_H2() = heavyPartial(lazy = true)

    // -- Full consumption: get all 6. Lazy has no edge — eager should win. --
    @Test fun heavyFull_eager_H() = heavyFull(lazy = false)
    @Test fun heavyFull_lazy_H2() = heavyFull(lazy = true)

    private fun heavyPartial(lazy: Boolean) = benchmarkRule.measureRepeated {
        val resolver = runWithMeasurementDisabled { freshHeavyResolver(lazy) }
        resolver.get(HeavySvc0::class.java) // eager builds 6, lazy builds 1
    }

    private fun heavyFull(lazy: Boolean) = benchmarkRule.measureRepeated {
        val resolver = runWithMeasurementDisabled { freshHeavyResolver(lazy) }
        resolver.get(HeavySvc0::class.java)
        resolver.get(HeavySvc1::class.java)
        resolver.get(HeavySvc2::class.java)
        resolver.get(HeavySvc3::class.java)
        resolver.get(HeavySvc4::class.java)
        resolver.get(HeavySvc5::class.java)
    }

    private fun freshHeavyResolver(lazy: Boolean): Resolver =
        Resolver(lazyServices = lazy).apply { register(HeavyMultiProvider()) }

    // ════════════════════════════════════════════════════════
    // Heavy provider fixtures — fixed marker classes (Android cannot mint
    // unique Class<*> at runtime; see ScaleBenchmark). Each construction does
    // real CPU work funnelled through a volatile sink so R8 cannot elide it.
    // ════════════════════════════════════════════════════════

    private interface HeavySvc0
    private interface HeavySvc1
    private interface HeavySvc2
    private interface HeavySvc3
    private interface HeavySvc4
    private interface HeavySvc5

    private class HeavyImpl0 : HeavySvc0 { init { CostSink.spend(0) } }
    private class HeavyImpl1 : HeavySvc1 { init { CostSink.spend(1) } }
    private class HeavyImpl2 : HeavySvc2 { init { CostSink.spend(2) } }
    private class HeavyImpl3 : HeavySvc3 { init { CostSink.spend(3) } }
    private class HeavyImpl4 : HeavySvc4 { init { CostSink.spend(4) } }
    private class HeavyImpl5 : HeavySvc5 { init { CostSink.spend(5) } }

    private class HeavyMultiProvider : FeatureProvider() {
        override val flavor = Flavor.PURE // registered directly; flavor unused
        override val services = setOf(
            HeavySvc0::class.java, HeavySvc1::class.java, HeavySvc2::class.java,
            HeavySvc3::class.java, HeavySvc4::class.java, HeavySvc5::class.java,
        )

        override fun build(resolver: Resolver): Map<Class<*>, Any> = mapOf(
            HeavySvc0::class.java to HeavyImpl0(),
            HeavySvc1::class.java to HeavyImpl1(),
            HeavySvc2::class.java to HeavyImpl2(),
            HeavySvc3::class.java to HeavyImpl3(),
            HeavySvc4::class.java to HeavyImpl4(),
            HeavySvc5::class.java to HeavyImpl5(),
        )

        override fun buildLazy(resolver: Resolver): Map<Class<*>, () -> Any> = mapOf(
            HeavySvc0::class.java to { HeavyImpl0() },
            HeavySvc1::class.java to { HeavyImpl1() },
            HeavySvc2::class.java to { HeavyImpl2() },
            HeavySvc3::class.java to { HeavyImpl3() },
            HeavySvc4::class.java to { HeavyImpl4() },
            HeavySvc5::class.java to { HeavyImpl5() },
        )
    }

    /** Volatile sink so construction cost survives R8 dead-code elimination. */
    private object CostSink {
        @Volatile
        @JvmStatic
        var v: Int = 0

        fun spend(seed: Int) {
            var acc = seed
            repeat(2_000) { acc = (acc * 31 + it) xor (acc ushr 3) }
            v = v xor acc
        }
    }
}
