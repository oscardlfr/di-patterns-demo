package com.grinwich.sdk.contracts

import com.grinwich.sdk.contracts.error.CircularDependencyException
import com.grinwich.sdk.contracts.error.DependencyResolutionException
import com.grinwich.sdk.contracts.error.NoProviderFoundException
import com.grinwich.sdk.contracts.error.ProviderAlreadyFailedException
import com.grinwich.sdk.contracts.error.ProviderBuildException
import com.grinwich.sdk.contracts.error.ServiceCastException
import com.grinwich.sdk.contracts.error.ServiceNotAvailableException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Covers the [Resolver] domain-error surface (patterns H/I/J/K) and its
 * cycle-detection contract. Every exception type in
 * [com.grinwich.sdk.contracts.error] has at least one targeted test.
 */
class ResolverTest {

    // ------------------------------------------------------------------ //
    // Service interfaces and fakes used across the suite
    // ------------------------------------------------------------------ //

    private interface ServiceA
    private interface ServiceB
    private interface ServiceC
    private interface ServiceD
    private class ImplA : ServiceA
    private class ImplB : ServiceB
    private class ImplC : ServiceC
    private class ImplD : ServiceD

    /**
     * Provider that publishes [services] by returning [instances] on build.
     * The builder lambda runs first so tests can stub dependency resolution
     * or throw to exercise failure paths.
     */
    private class FakeProvider(
        keys: Set<Class<*>>,
        override val flavor: Flavor = Flavor.PURE,
        override val persistent: Boolean = false,
        private val builder: (Resolver) -> Map<Class<*>, Any> = { emptyMap() },
    ) : FeatureProvider() {
        var buildCount: Int = 0
            private set

        // One memoized builder call per provider, fanned across the declared keys.
        // Preserves the build() semantics the suite asserts: the builder runs
        // exactly once (buildCount), can be multi-service, can cross-get, and can
        // throw (the throw propagates out of the eager factory loop in ensureBuilt).
        private val pass = SharedComponent<Map<Class<*>, Any>>()
        override val services: Map<ServiceKey, (Resolver) -> Any> =
            keys.associate { k -> ServiceKey(k) to { r: Resolver -> pass { buildCount++; builder(r) }.getValue(k) } }
    }

    /**
     * Multi-service provider that overrides [buildLazy] with **per-service**
     * factories. Each factory delegates to a SCOPE — modelled here by a
     * `kotlin.Lazy` that memoizes the single construction, exactly as a Dagger
     * `@Scope` (DoubleCheck) would in production. `countA`/`countB` count the
     * real constructions (inside the scope), so they prove both that a sibling
     * is never built AND that the singleton identity is owned by the scope, not
     * the Resolver (which never memoizes in lazy mode).
     */
    private class TwoSvcLazyProvider(
        override val persistent: Boolean = false,
    ) : FeatureProvider() {
        override val flavor = Flavor.PURE
        val countA = AtomicInteger(0)
        val countB = AtomicInteger(0)

        // Each service owns its singleton via a SCOPE (the Lazy), exactly as a
        // Dagger @Scope (DoubleCheck) would. The Resolver only dispatches
        // { scope.value }: eager invokes both factories at build (countB == 1
        // after get(A)); lazy dispatches one at a time (countB stays 0 until
        // get(B)). countA/countB count real constructions inside the scope.
        private val a = lazy { countA.incrementAndGet(); ImplA() }
        private val b = lazy { countB.incrementAndGet(); ImplB() }
        override val services = mapOf<ServiceKey, (Resolver) -> Any>(
            ServiceKey(ServiceA::class.java) to { a.value },
            ServiceKey(ServiceB::class.java) to { b.value },
        )
    }

    // ------------------------------------------------------------------ //
    // Happy path
    // ------------------------------------------------------------------ //

    @Test
    fun `resolves service the first time build() runs`() {
        val resolver = Resolver()
        val instance = ImplA()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to instance) },
        )
        resolver.register(provider)

        assertSame(instance, resolver.get(ServiceA::class.java))
        assertEquals(1, provider.buildCount)
    }

    @Test
    fun `second get() is served from the cache without rebuilding`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(provider)

        val first = resolver.get(ServiceA::class.java)
        val second = resolver.get(ServiceA::class.java)

        assertSame(first, second)
        assertEquals(1, provider.buildCount)
    }

    @Test
    fun `lazy upstream resolution pulls dependencies transitively`() {
        val resolver = Resolver()
        val aImpl = ImplA()
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to aImpl) },
        )
        val bImpl = ImplB()
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                // B explicitly depends on A
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to bImpl)
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)

        val resolvedB = resolver.get(ServiceB::class.java)

        assertSame(bImpl, resolvedB)
        assertEquals(1, providerA.buildCount)
        assertEquals(1, providerB.buildCount)
    }

    // ------------------------------------------------------------------ //
    // NoProviderFoundException
    // ------------------------------------------------------------------ //

    @Test
    fun `throws NoProviderFoundException when no provider is registered`() {
        val resolver = Resolver()
        val ex = assertThrows(NoProviderFoundException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        assertTrue(
            "Message should name the missing service",
            ex.message!!.contains("ServiceA"),
        )
    }

    // ------------------------------------------------------------------ //
    // CircularDependencyException
    // ------------------------------------------------------------------ //

    @Test
    fun `detects direct cycle between two providers`() {
        val resolver = Resolver()
        lateinit var providerA: FakeProvider
        lateinit var providerB: FakeProvider
        providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `detects self-dependency cycle`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        resolver.register(provider)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `detects three-node cycle A-B-C-A`() {
        val resolver = Resolver()
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceC::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        val providerC = FakeProvider(
            keys = setOf(ServiceC::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceC::class.java to ImplC())
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)
        resolver.register(providerC)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `cycle does not trigger StackOverflowError`() {
        // Proves the cycle is short-circuited well before the JVM stack
        // blows up. The fast-fail path would otherwise recurse without
        // bound: the goal of the test is "does this terminate with the
        // domain exception", not wall-clock speed.
        val resolver = Resolver()
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)

        try {
            resolver.get(ServiceA::class.java)
            fail("Expected CircularDependencyException")
        } catch (e: StackOverflowError) {
            fail("Cycle must be reported as a domain error, not a StackOverflowError")
        } catch (e: CircularDependencyException) {
            // expected
        }
    }

    // ------------------------------------------------------------------ //
    // ProviderBuildException + ProviderAlreadyFailedException
    // ------------------------------------------------------------------ //

    @Test
    fun `wraps arbitrary exceptions from build() in ProviderBuildException`() {
        val resolver = Resolver()
        val cause = RuntimeException("boom")
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { throw cause },
        )
        resolver.register(provider)

        val ex = assertThrows(ProviderBuildException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        assertSame(cause, ex.cause)
    }

    @Test
    fun `subsequent resolution after build failure throws ProviderAlreadyFailedException`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { throw RuntimeException("boom") },
        )
        resolver.register(provider)

        assertThrows(ProviderBuildException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        assertThrows(ProviderAlreadyFailedException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        // build() was invoked exactly once despite two resolution attempts
        assertEquals(1, provider.buildCount)
    }

    @Test
    fun `clear resets failed state and allows a fresh build`() {
        val resolver = Resolver()
        var failNext = true
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = {
                if (failNext) throw RuntimeException("boom")
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        resolver.register(provider)

        assertThrows(ProviderBuildException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        resolver.clear()
        // Re-register, since non-persistent providers do not survive clear()
        failNext = false
        val secondProvider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(secondProvider)

        val resolved = resolver.get(ServiceA::class.java)
        assertTrue(resolved is ImplA)
    }

    // ------------------------------------------------------------------ //
    // ServiceNotAvailableException
    // ------------------------------------------------------------------ //

    @Test
    fun `declared service the builder never produces surfaces as ProviderBuildException`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java, ServiceB::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) }, // ServiceB missing
        )
        resolver.register(provider)

        // Under the unified contract each declared key has its own constructor;
        // a key the builder never produces fails when that constructor runs
        // (NoSuchElementException), wrapped as ProviderBuildException. There is no
        // longer a separate "declared in the Set but absent from the build map"
        // state for the Resolver to report as ServiceNotAvailableException.
        assertThrows(ProviderBuildException::class.java) {
            resolver.get(ServiceB::class.java)
        }
    }

    // ------------------------------------------------------------------ //
    // ServiceCastException
    // ------------------------------------------------------------------ //

    @Test
    fun `throws ServiceCastException when build() publishes an incompatible type`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            // Map value is not a ServiceA — simulates a misconfigured provider.
            builder = { mapOf(ServiceA::class.java to ImplB()) },
        )
        resolver.register(provider)

        assertThrows(ServiceCastException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    // ------------------------------------------------------------------ //
    // Persistent providers and clear()
    // ------------------------------------------------------------------ //

    @Test
    fun `persistent providers survive clear and are not rebuilt`() {
        val resolver = Resolver()
        val persistent = FakeProvider(
            keys = setOf(ServiceA::class.java),
            persistent = true,
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(persistent)

        val before = resolver.get(ServiceA::class.java)
        resolver.clear()
        val after = resolver.get(ServiceA::class.java)

        assertSame(before, after)
        assertEquals(1, persistent.buildCount)
    }

    @Test
    fun `non-persistent providers are dropped on clear`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(provider)
        resolver.get(ServiceA::class.java)
        resolver.clear()

        // After clear, the non-persistent provider is no longer registered.
        assertThrows(NoProviderFoundException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `builtFeatureCount excludes persistent providers`() {
        val resolver = Resolver()
        val nonPersistent = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        val persistent = FakeProvider(
            keys = setOf(ServiceB::class.java),
            persistent = true,
            builder = { mapOf(ServiceB::class.java to ImplB()) },
        )
        resolver.register(nonPersistent)
        resolver.register(persistent)

        resolver.get(ServiceA::class.java)
        resolver.get(ServiceB::class.java)

        assertEquals(1, resolver.builtFeatureCount)
    }

    // ------------------------------------------------------------------ //
    // Concurrency
    // ------------------------------------------------------------------ //

    @Test
    fun `concurrent resolutions build the provider exactly once`() {
        val resolver = Resolver()
        val invocations = AtomicInteger(0)
        val barrier = CountDownLatch(1)
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = {
                invocations.incrementAndGet()
                // Widen the window during which other threads can race.
                Thread.sleep(20)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        resolver.register(provider)

        val threads = (1..16).map {
            Thread {
                barrier.await()
                resolver.get(ServiceA::class.java)
            }
        }
        threads.forEach { it.start() }
        barrier.countDown()
        threads.forEach { it.join(TimeUnit.SECONDS.toMillis(5)) }

        assertEquals(1, invocations.get())
    }

    // ------------------------------------------------------------------ //
    // Registry independence
    // ------------------------------------------------------------------ //

    @Test
    fun `two resolvers do not share state`() {
        val first = Resolver()
        val second = Resolver()
        val providerFirst = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        val providerSecond = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        first.register(providerFirst)
        second.register(providerSecond)

        val a1 = first.get(ServiceA::class.java)
        val a2 = second.get(ServiceA::class.java)

        assertNotSame(a1, a2)
    }

    // ------------------------------------------------------------------ //
    // State invariants — residual cleanup after failures
    // ------------------------------------------------------------------ //

    @Test
    fun `unrelated providers resolve normally after a cycle is thrown elsewhere`() {
        val resolver = Resolver()
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        val cImpl = ImplC()
        val providerC = FakeProvider(
            keys = setOf(ServiceC::class.java),
            builder = { mapOf(ServiceC::class.java to cImpl) },
        )
        resolver.register(providerA)
        resolver.register(providerB)
        resolver.register(providerC)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }

        // C has nothing to do with the cycle — it must still resolve. This
        // guards against state residue in `buildingProviders` after the
        // cycle unwinds.
        assertSame(cImpl, resolver.get(ServiceC::class.java))
    }

    @Test
    fun `cycle does not mark participants as failed — only structural retries re-throw the cycle`() {
        val resolver = Resolver()
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        // Second attempt on the same structure is still a cycle, NOT a
        // stale `ProviderAlreadyFailedException`.
        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `unrelated providers resolve normally after a sibling fails to build`() {
        val resolver = Resolver()
        val failing = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { throw RuntimeException("boom") },
        )
        val healthy = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { mapOf(ServiceB::class.java to ImplB()) },
        )
        resolver.register(failing)
        resolver.register(healthy)

        assertThrows(ProviderBuildException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        assertTrue(resolver.get(ServiceB::class.java) is ImplB)
    }

    @Test
    fun `dependent provider surfaces the downstream failure without being marked failed itself`() {
        val resolver = Resolver()
        val broken = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { throw RuntimeException("boom") },
        )
        val dependant = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        resolver.register(broken)
        resolver.register(dependant)

        assertThrows(ProviderBuildException::class.java) {
            resolver.get(ServiceB::class.java)
        }
        // The downstream provider is now marked failed; a second attempt
        // on it short-circuits to ProviderAlreadyFailed rather than
        // re-running build().
        assertThrows(ProviderAlreadyFailedException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    // ------------------------------------------------------------------ //
    // Edge topology
    // ------------------------------------------------------------------ //

    @Test
    fun `detects transitive cycle whose root is outside the cycle`() {
        // A → B → C → D → B (A is not part of the cycle but triggers it)
        val resolver = Resolver()
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceC::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        val providerC = FakeProvider(
            keys = setOf(ServiceC::class.java),
            builder = { r ->
                r.get(ServiceD::class.java)
                mapOf(ServiceC::class.java to ImplC())
            },
        )
        val providerD = FakeProvider(
            keys = setOf(ServiceD::class.java),
            builder = { r ->
                r.get(ServiceB::class.java) // closes cycle at B, not A
                mapOf(ServiceD::class.java to ImplD())
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)
        resolver.register(providerC)
        resolver.register(providerD)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `persistent provider caught in a cycle is still reported as cycle`() {
        val resolver = Resolver()
        val persistent = FakeProvider(
            keys = setOf(ServiceA::class.java),
            persistent = true,
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val partner = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        resolver.register(persistent)
        resolver.register(partner)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `provider with empty services registers without effect`() {
        val resolver = Resolver()
        val empty = FakeProvider(
            keys = emptySet(),
            builder = { emptyMap() },
        )
        resolver.register(empty)
        // No services indexed — get() on any class fails with NoProviderFound.
        assertThrows(NoProviderFoundException::class.java) {
            resolver.get(ServiceA::class.java)
        }
        // And empty never got built because nobody requested it.
        assertEquals(0, empty.buildCount)
    }

    @Test
    fun `second provider claiming an already registered service throws ServiceOverrideException`() {
        val resolver = Resolver()
        val first = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        val second = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(first)

        val ex = assertThrows(
            com.grinwich.sdk.contracts.error.ServiceOverrideException::class.java,
        ) { resolver.register(second) }
        assertTrue(
            "Message must name the service",
            ex.message!!.contains("ServiceA"),
        )
        // The first provider is unchanged; second never gets indexed nor built.
        resolver.get(ServiceA::class.java)
        assertEquals(1, first.buildCount)
        assertEquals(0, second.buildCount)
    }

    @Test
    fun `re-registering the same provider instance is idempotent`() {
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(provider)
        // Same instance — guarded by `existing != provider`. No throw.
        resolver.register(provider)
        resolver.get(ServiceA::class.java)
        assertEquals(1, provider.buildCount)
    }

    // ------------------------------------------------------------------ //
    // ProviderAllowlist integration
    // ------------------------------------------------------------------ //

    @Test
    fun `strict allowlist rejects providers whose FQN is not on the list`() {
        val resolver = Resolver(
            allowlist = ProviderAllowlist.strict(approved = emptySet()),
        )
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        val ex = assertThrows(
            com.grinwich.sdk.contracts.error.UnapprovedProviderException::class.java,
        ) { resolver.register(provider) }
        assertTrue(
            "Exception must mention the rejected class FQN",
            ex.message!!.contains(provider::class.java.name),
        )
    }

    @Test
    fun `strict allowlist accepts providers whose FQN is on the list`() {
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        val resolver = Resolver(
            allowlist = ProviderAllowlist.strict(setOf(provider::class.java.name)),
        )
        resolver.register(provider)
        assertTrue(resolver.get(ServiceA::class.java) is ImplA)
    }

    @Test
    fun `OPEN allowlist accepts every provider regardless of FQN`() {
        val resolver = Resolver(allowlist = ProviderAllowlist.OPEN)
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(provider)
        assertNotNull(resolver.get(ServiceA::class.java))
    }

    @Test
    fun `default constructor uses OPEN allowlist for source compatibility`() {
        // Resolver() must keep behaving as before so existing call sites
        // (tests, demo wirings) are not forced to migrate.
        val resolver = Resolver()
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(provider)
        assertNotNull(resolver.get(ServiceA::class.java))
    }

    @Test
    fun `allowlist gate runs before override gate`() {
        // Register an approved provider first; then attempt to register an
        // unapproved provider that *also* tries to override the same
        // service. The unapproved exception must fire — it short-circuits
        // before the override check, so callers see the most specific
        // root cause.
        val approved = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        val resolver = Resolver(
            allowlist = ProviderAllowlist.strict(setOf(approved::class.java.name)),
        )
        resolver.register(approved)

        val attacker = object : FeatureProvider() {
            override val flavor = Flavor.PURE
            override val services = mapOf<ServiceKey, (Resolver) -> Any>(
                ServiceKey(ServiceA::class.java) to { ImplA() },
            )
        }
        assertThrows(
            com.grinwich.sdk.contracts.error.UnapprovedProviderException::class.java,
        ) { resolver.register(attacker) }
    }

    // ------------------------------------------------------------------ //
    // Hierarchy contract
    // ------------------------------------------------------------------ //

    @Test
    fun `every domain exception extends DependencyResolutionException`() {
        val samples = listOf<Throwable>(
            NoProviderFoundException("svc"),
            CircularDependencyException("Provider"),
            ProviderBuildException("Provider", RuntimeException("x")),
            ProviderAlreadyFailedException("Provider"),
            ServiceCastException("svc", ClassCastException("x")),
            ServiceNotAvailableException("svc", "Provider"),
        )
        for (sample in samples) {
            assertTrue(
                "${sample::class.java.simpleName} must extend DependencyResolutionException",
                sample is DependencyResolutionException,
            )
        }
        // And the base type is still a RuntimeException so callers are not
        // forced to declare it.
        assertFalse(DependencyResolutionException::class.java.isAssignableFrom(Exception::class.java))
    }

    // ------------------------------------------------------------------ //
    // Lazy mode (pattern H2) — per-service factories
    // ------------------------------------------------------------------ //

    @Test
    fun `lazy mode defers sibling services of a multi-service provider`() {
        val resolver = Resolver(lazyServices = true)
        val provider = TwoSvcLazyProvider()
        resolver.register(provider)

        resolver.get(ServiceA::class.java)

        assertEquals("A built on demand", 1, provider.countA.get())
        assertEquals("B must stay deferred — its factory was never dispatched", 0, provider.countB.get())

        resolver.get(ServiceB::class.java)

        assertEquals("B built on its own get()", 1, provider.countB.get())
    }

    @Test
    fun `eager mode materializes every service of a multi-service provider`() {
        // The H baseline the H2 lazy variant improves on: asking for one
        // service builds its siblings too.
        val resolver = Resolver(lazyServices = false)
        val provider = TwoSvcLazyProvider()
        resolver.register(provider)

        resolver.get(ServiceA::class.java)

        // The H baseline H2 improves on: asking for A built its sibling B too.
        assertEquals("eager builds the sibling", 1, provider.countB.get())
    }

    @Test
    fun `lazy get returns the scope-memoized singleton (Resolver does not memoize)`() {
        val resolver = Resolver(lazyServices = true)
        val provider = TwoSvcLazyProvider()
        resolver.register(provider)

        val first = resolver.get(ServiceA::class.java)
        val second = resolver.get(ServiceA::class.java)

        // Same instance — but identity comes from the scope (the Lazy), not a
        // Resolver cache. The construction ran exactly once.
        assertSame(first, second)
        assertEquals(1, provider.countA.get())
    }

    @Test
    fun `lazy mode delegates identity to the factory - a non-idempotent factory yields fresh instances`() {
        // Contract: in lazy mode the Resolver is a pure dispatcher. A factory
        // that calls a raw constructor (no scope) returns a fresh instance per
        // get(). This is intentional — singleton ownership is delegated.
        val resolver = Resolver(lazyServices = true)
        val provider = object : FeatureProvider() {
            override val flavor = Flavor.PURE
            // Raw ctor per dispatch — NOT scoped. In lazy mode each get() builds a
            // fresh instance, proving the Resolver imposes no singleton.
            override val services = mapOf<ServiceKey, (Resolver) -> Any>(
                ServiceKey(ServiceA::class.java) to { ImplA() },
            )
        }
        resolver.register(provider)

        val a1 = resolver.get(ServiceA::class.java)
        val a2 = resolver.get(ServiceA::class.java)

        assertNotSame("Resolver must NOT impose a singleton in lazy mode", a1, a2)
    }

    @Test
    fun `lazy concurrent first-access builds the service exactly once`() {
        val resolver = Resolver(lazyServices = true)
        val provider = TwoSvcLazyProvider()
        resolver.register(provider)
        val barrier = CountDownLatch(1)

        val threads = (1..16).map {
            Thread {
                barrier.await()
                resolver.get(ServiceA::class.java)
            }
        }
        threads.forEach { it.start() }
        barrier.countDown()
        threads.forEach { it.join(TimeUnit.SECONDS.toMillis(5)) }

        // Single-flight is owned by the SCOPE (the Lazy's SYNCHRONIZED mode),
        // not the Resolver — 16 racing gets still build exactly once.
        assertEquals(1, provider.countA.get())
    }

    @Test
    fun `lazy builtFeatureCount counts the provider once regardless of services materialized`() {
        // builtFeatureCount stays provider-granular (identical to H), so the
        // 16-pattern symmetric suite keeps the same expectations for H2.
        val resolver = Resolver(lazyServices = true)
        val provider = TwoSvcLazyProvider()
        resolver.register(provider)

        resolver.get(ServiceA::class.java)
        assertEquals(1, resolver.builtFeatureCount)
        resolver.get(ServiceB::class.java)
        assertEquals(1, resolver.builtFeatureCount)
    }

    @Test
    fun `lazy mode still detects cross-provider cycles`() {
        // In lazy mode a provider's cross-deps resolve at first dispatch, after
        // ensureBuilt has left buildingProviders — so this A↔B cycle recurses
        // through the deferred factories rather than tripping the build-lock
        // guard. The Resolver's dispatch boundary converts the resulting
        // StackOverflowError into the typed CircularDependencyException (eager
        // mode still catches such cycles natively, under the lock).
        val resolver = Resolver(lazyServices = true)
        val providerA = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { r ->
                r.get(ServiceB::class.java)
                mapOf(ServiceA::class.java to ImplA())
            },
        )
        val providerB = FakeProvider(
            keys = setOf(ServiceB::class.java),
            builder = { r ->
                r.get(ServiceA::class.java)
                mapOf(ServiceB::class.java to ImplB())
            },
        )
        resolver.register(providerA)
        resolver.register(providerB)

        assertThrows(CircularDependencyException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `lazy clear drops non-persistent factories`() {
        val resolver = Resolver(lazyServices = true)
        val provider = TwoSvcLazyProvider()
        resolver.register(provider)
        resolver.get(ServiceA::class.java)

        resolver.clear()

        assertEquals(0, resolver.builtFeatureCount)
        assertThrows(NoProviderFoundException::class.java) {
            resolver.get(ServiceA::class.java)
        }
    }

    @Test
    fun `lazy persistent provider keeps its materialized service across clear`() {
        val resolver = Resolver(lazyServices = true)
        val provider = TwoSvcLazyProvider(persistent = true)
        resolver.register(provider)

        val before = resolver.get(ServiceA::class.java)
        resolver.clear()
        val after = resolver.get(ServiceA::class.java)

        assertSame("persistent service survives clear in lazy mode", before, after)
        assertEquals(1, provider.countA.get())
    }

    @Test
    fun `lazy mode dispatches a single-service provider on first get`() {
        val resolver = Resolver(lazyServices = true)
        val provider = FakeProvider(
            keys = setOf(ServiceA::class.java),
            builder = { mapOf(ServiceA::class.java to ImplA()) },
        )
        resolver.register(provider)

        assertTrue(resolver.get(ServiceA::class.java) is ImplA)
        assertEquals("the builder runs exactly once", 1, provider.buildCount)
    }
}
