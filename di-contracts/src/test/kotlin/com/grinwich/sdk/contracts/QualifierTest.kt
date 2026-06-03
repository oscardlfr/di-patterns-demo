package com.grinwich.sdk.contracts

import com.grinwich.sdk.contracts.error.NoProviderFoundException
import com.grinwich.sdk.contracts.error.ServiceOverrideException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The **qualifier variant** ([QualifierResolver]): several providers publishing
 * the same type under different tags, resolved by `get(type, qualifier)`. Proves
 * the capability the mainline `Class`-keyed [Resolver] deliberately omits to stay
 * allocation-free — see `QualifierBenchmark` for the cost it trades for it.
 */
class QualifierTest {

    private interface Storage
    private class FakeStorage(val label: String) : Storage

    /** Publishes one [Storage] under [qualifier] (null = the unqualified tag). */
    private class StorageProvider(
        qualifier: Any?,
        label: String,
    ) : QualifiedFeatureProvider() {
        override val services: Map<ServiceKey, (QualifierResolver) -> Any> =
            mapOf(ServiceKey(Storage::class.java, qualifier) to { FakeStorage(label) })
    }

    @Test
    fun `two providers publish the same type under different qualifiers`() {
        val resolver = QualifierResolver()
        resolver.register(StorageProvider(qualifier = "fake", label = "F"))
        resolver.register(StorageProvider(qualifier = "real", label = "R"))

        val fake = resolver.get(Storage::class.java, "fake") as FakeStorage
        val real = resolver.get(Storage::class.java, "real") as FakeStorage

        assertEquals("F", fake.label)
        assertEquals("R", real.label)
        assertNotSame(fake, real)
    }

    @Test
    fun `qualified resolution caches per key`() {
        val resolver = QualifierResolver()
        resolver.register(StorageProvider(qualifier = "fake", label = "F"))

        val a = resolver.get(Storage::class.java, "fake")
        val b = resolver.get(Storage::class.java, "fake")
        assertSame(a, b)
    }

    @Test
    fun `get without qualifier does not resolve a qualified-only service`() {
        val resolver = QualifierResolver()
        resolver.register(StorageProvider(qualifier = "fake", label = "F"))

        // (Storage, null) was never published — only (Storage, "fake").
        assertThrows(NoProviderFoundException::class.java) {
            resolver.get(Storage::class.java)
        }
    }

    @Test
    fun `unqualified provider resolves at the null tag`() {
        val resolver = QualifierResolver()
        resolver.register(StorageProvider(qualifier = null, label = "U"))

        assertEquals("U", (resolver.get(Storage::class.java) as FakeStorage).label)
        assertSame(resolver.get(Storage::class.java), resolver.get(Storage::class.java, null))
    }

    @Test
    fun `override guard is per (type, qualifier)`() {
        val resolver = QualifierResolver()
        resolver.register(StorageProvider(qualifier = "fake", label = "F1"))

        // Same (Storage, "fake") from a DIFFERENT provider → override rejected.
        val ex = assertThrows(ServiceOverrideException::class.java) {
            resolver.register(StorageProvider(qualifier = "fake", label = "F2"))
        }
        assertTrue(ex.message!!.contains("Storage"))

        // But a different qualifier on the same type coexists.
        resolver.register(StorageProvider(qualifier = "real", label = "R"))
        assertEquals("F1", (resolver.get(Storage::class.java, "fake") as FakeStorage).label)
        assertEquals("R", (resolver.get(Storage::class.java, "real") as FakeStorage).label)
    }
}
