package com.darkian.omnity.data.managed

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Acquisition (§6, §15 cases 1, 4–6, 11–12, 20, 22): commit protocol, single-flight,
 * queue/gate policy, compensation after rename, ENOSPC pause and the one 403 re-resolve.
 * The fetcher, gate and sleeper are fakes; the engine runs on a real IO scope and
 * tests poll for completion.
 */
class AcquisitionEngineTest {

    private class FakeGate(@Volatile var open: Boolean = true, @Volatile var buffering: Boolean = false) :
        ManagedGate {
        override fun open(): Boolean = open
        override fun buffering(): Boolean = buffering
    }

    private fun engine(
        fixture: ManagedFixture,
        fetcher: ManagedFetcher,
        gate: ManagedGate = FakeGate(),
        sleeper: suspend (Long) -> Unit = { fixture.clock.advance(it) },
        resolveFresh: suspend (String, String, Boolean) -> AcquisitionRequest? = { _, _, _ -> null },
    ): AcquisitionEngine = AcquisitionEngine(
        store = fixture.sharedStore,
        fileOps = fixture.fileOps,
        clock = fixture.clock,
        fetcher = fetcher,
        gate = gate,
        config = { fixture.configValue },
        downloadsCompleteVerified = { fixture.downloadsComplete(it) },
        resolveFresh = resolveFresh,
        sleeper = sleeper,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private fun request(fixture: ManagedFixture, songId: String, bytes: Int = 4096) = AcquisitionRequest(
        songId = songId,
        qualifiedAtMs = fixture.clock.nowValue,
        url = "https://example.invalid/$songId?clen=$bytes",
        headers = mapOf("User-Agent" to "test"),
        expectedBytes = bytes.toLong(),
        mimeType = "audio/webm",
    )

    private fun writingFetcher(fixture: ManagedFixture, magic: Boolean = true): ManagedFetcher =
        ManagedFetcher { _, _, part, maxBytes, _ ->
            val data = if (magic) fixture.webmBytes(maxBytes.toInt()) else ByteArray(maxBytes.toInt())
            part.writeBytes(data)
        }

    @Test fun `eligible fetch commits with qualifiedAt from the trigger`() {
        val fixture = ManagedFixture()
        val engine = engine(fixture, writingFetcher(fixture))
        val qualifiedAt = fixture.clock.nowValue - 5_000L
        assertTrue(engine.enqueue(request(fixture, "songA").copy(qualifiedAtMs = qualifiedAt)))
        assertTrue(awaitTrue { engine.stateOf("songA") == AcquisitionState.COMMITTED })
        val entry = fixture.entryStore.get("songA")!!
        assertEquals(ManagedState.READY, entry.state)
        assertEquals(qualifiedAt, entry.lastPlayedAt) // D6: persisted at commit, not fetch end
        assertEquals(4096L, entry.sizeBytes)
        assertEquals("webm", entry.container)
        assertTrue(fixture.paths.fileFor(entry).exists())
        // No .part left behind (case 4).
        assertTrue(fixture.paths.tmpDir.listFiles().isNullOrEmpty())
        engine.close()
    }

    @Test fun `truncated and wrong-magic fetches never produce a row`() {
        val fixture = ManagedFixture()
        val short = ManagedFetcher { _, _, part, _, _ -> part.writeBytes(fixture.webmBytes(100)) }
        val engine = engine(fixture, short)
        assertTrue(engine.enqueue(request(fixture, "short")))
        assertTrue(awaitTrue { engine.stateOf("short") == AcquisitionState.ABORTED })
        assertNull(fixture.entryStore.get("short"))
        assertTrue(fixture.paths.tmpDir.listFiles().isNullOrEmpty())
        engine.close()

        val fixture2 = ManagedFixture()
        val engine2 = engine(fixture2, writingFetcher(fixture2, magic = false))
        assertTrue(engine2.enqueue(request(fixture2, "junk")))
        assertTrue(awaitTrue { engine2.stateOf("junk") == AcquisitionState.ABORTED })
        assertNull(fixture2.entryStore.get("junk"))
        assertTrue(fixture2.paths.tmpDir.listFiles().isNullOrEmpty())
        engine2.close()
    }

    @Test fun `single-flight per song and queue cap drops the oldest`() {
        val fixture = ManagedFixture()
        val gate = FakeGate(open = false) // hold the worker at the gate
        val engine = engine(fixture, writingFetcher(fixture), gate = gate)
        assertTrue(engine.enqueue(request(fixture, "first")))
        assertFalse(engine.enqueue(request(fixture, "first"))) // already queued/fetching
        for (i in 1..5) assertTrue(engine.enqueue(request(fixture, "q$i")))
        // Queue holds at most 5 past the in-flight one: 'first' is gated, q1..q5 queued,
        // one more enqueue drops the oldest queued (q1).
        assertTrue(engine.enqueue(request(fixture, "q6")))
        assertEquals(AcquisitionState.ABORTED, engine.stateOf("q1"))
        assertEquals(5, engine.queuedCount())
        gate.open = true
        assertTrue(awaitTrue { engine.stateOf("q6") == AcquisitionState.COMMITTED })
        assertEquals(AcquisitionState.ABORTED, engine.stateOf("q1"))
        assertNotNull(fixture.entryStore.get("q2"))
        engine.close()
    }

    @Test fun `gate timeout drops the request without fetching`() {
        val fixture = ManagedFixture()
        val gate = FakeGate(open = false)
        var fetched = false
        val fetcher = ManagedFetcher { _, _, part, maxBytes, _ ->
            fetched = true
            part.writeBytes(fixture.webmBytes(maxBytes.toInt()))
        }
        val engine = engine(fixture, fetcher, gate = gate)
        assertTrue(engine.enqueue(request(fixture, "gated")))
        // The fake sleeper advances the fake clock, so the 120 s gate budget burns instantly.
        assertTrue(awaitTrue(timeoutMs = 5_000L) { engine.stateOf("gated") == AcquisitionState.ABORTED })
        assertFalse(fetched)
        assertNull(fixture.entryStore.get("gated"))
        engine.close()
    }

    @Test fun `admission failure after rename deletes the renamed file`() {
        val fixture = ManagedFixture()
        fixture.downloadsComplete = { true } // Downloads wins between fetch and commit
        val engine = engine(fixture, writingFetcher(fixture))
        assertTrue(engine.enqueue(request(fixture, "dup")))
        assertTrue(awaitTrue { engine.stateOf("dup") == AcquisitionState.ABORTED })
        assertNull(fixture.entryStore.get("dup"))
        // Compensation (case 11): no orphan in files/, no .part in tmp/.
        assertTrue(fixture.paths.filesDir.listFiles().isNullOrEmpty())
        assertTrue(fixture.paths.tmpDir.listFiles().isNullOrEmpty())
        engine.close()
    }

    @Test fun `enospc pauses caching and removes the part`() {
        val fixture = ManagedFixture()
        val fetcher = ManagedFetcher { _, _, part, _, _ ->
            part.writeBytes(ByteArray(64))
            throw FetchFailure(FetchFailKind.ENOSPC, "No space left on device")
        }
        val engine = engine(fixture, fetcher)
        assertTrue(engine.enqueue(request(fixture, "full")))
        assertTrue(awaitTrue { engine.pausedUntilMs > fixture.clock.nowValue })
        assertTrue(fixture.paths.tmpDir.listFiles().isNullOrEmpty())
        assertNull(fixture.entryStore.get("full"))
        // While paused, new triggers are refused (case 20).
        assertFalse(engine.enqueue(request(fixture, "later")))
        engine.close()
    }

    @Test fun `403 triggers exactly one re-resolve`() {
        val fixture = ManagedFixture()
        var fetches = 0
        val fetcher = ManagedFetcher { url, _, part, maxBytes, _ ->
            fetches++
            if (url.contains("stale")) throw FetchFailure(FetchFailKind.FORBIDDEN_403, "Server answered 403")
            part.writeBytes(fixture.webmBytes(maxBytes.toInt()))
        }
        var resolves = 0
        val engine = engine(
            fixture, fetcher,
            resolveFresh = { songId, _, _ ->
                resolves++
                request(fixture, songId).copy(url = "https://example.invalid/fresh")
            },
        )
        val stale = request(fixture, "song403").copy(url = "https://example.invalid/stale")
        assertTrue(engine.enqueue(stale))
        assertTrue(awaitTrue { engine.stateOf("song403") == AcquisitionState.COMMITTED })
        assertEquals(1, resolves)
        assertEquals(2, fetches)
        assertNotNull(fixture.entryStore.get("song403"))
        engine.close()
    }

    @Test fun `rebuffer during fetch aborts and requeues once`() {
        val fixture = ManagedFixture()
        val gate = FakeGate()
        var attempts = 0
        val fetcher = ManagedFetcher { _, _, part, maxBytes, onProgress ->
            attempts++
            gate.buffering = false
            if (attempts == 1) {
                gate.buffering = true
                onProgress(0.5f) // engine wrapper throws REBUFFER
            }
            part.writeBytes(fixture.webmBytes(maxBytes.toInt()))
        }
        val sleeps = mutableListOf<Long>()
        val engine = engine(fixture, fetcher, gate = gate, sleeper = { ms ->
            sleeps += ms
            fixture.clock.advance(ms)
        })
        assertTrue(engine.enqueue(request(fixture, "buf")))
        assertTrue(awaitTrue { engine.stateOf("buf") == AcquisitionState.COMMITTED })
        assertEquals(2, attempts)
        assertTrue(sleeps.contains(60_000L)) // requeued after 60 s (§6)
        engine.close()
    }

    @Test fun `track skip does not cancel, close does and leaves nothing`() {
        val fixture = ManagedFixture()
        val gate = FakeGate(open = false)
        val engine = engine(fixture, writingFetcher(fixture), gate = gate)
        assertTrue(engine.enqueue(request(fixture, "keepme")))
        // A track transition is not an engine event: nothing cancels the request.
        assertTrue(
            engine.stateOf("keepme") == AcquisitionState.QUEUED ||
                engine.stateOf("keepme") == AcquisitionState.FETCHING,
        )
        gate.open = true
        assertTrue(awaitTrue { engine.stateOf("keepme") == AcquisitionState.COMMITTED })
        // Service destruction (close) with a fetch queued behind a closed gate: nothing remains.
        val fixture2 = ManagedFixture()
        val gate2 = FakeGate(open = false)
        val engine2 = engine(fixture2, writingFetcher(fixture2), gate = gate2)
        assertTrue(engine2.enqueue(request(fixture2, "doomed")))
        engine2.close()
        assertEquals(AcquisitionState.ABORTED, engine2.stateOf("doomed"))
        assertNull(fixture2.entryStore.get("doomed"))
        assertTrue(fixture2.paths.tmpDir.listFiles().isNullOrEmpty())
        assertTrue(fixture2.paths.filesDir.listFiles().isNullOrEmpty())
        engine.close()
    }

    @Test fun `acquisition survives in-flight registration through reconcile`() {
        // Case 12 at store level: a file registered in-flight is never reconciled away,
        // even with no row yet (rename happened, commit has not).
        val fixture = ManagedFixture()
        val store = fixture.store()
        val orphan = fixture.writeManagedFile("inflight", 4096)
        store.registerInFlight(orphan.name)
        kotlinx.coroutines.runBlocking { store.reconcile(startup = false) }
        assertTrue(orphan.exists())
        store.unregisterInFlight(orphan.name)
        kotlinx.coroutines.runBlocking { store.reconcile(startup = true) }
        assertFalse(orphan.exists())
    }

    @Test fun `disabled caching refuses at enqueue and admission`() {
        val fixture = ManagedFixture()
        fixture.configValue = fixture.configValue.copy(enabled = false)
        val engine = engine(fixture, writingFetcher(fixture))
        assertFalse(engine.enqueue(request(fixture, "off")))
        assertNull(fixture.entryStore.get("off"))
        engine.close()
    }

    @Test fun `fetch deferred when the gate never opens is counted`() {
        val fixture = ManagedFixture()
        val gate = FakeGate(open = false)
        val engine = engine(fixture, writingFetcher(fixture), gate = gate)
        assertTrue(engine.enqueue(request(fixture, "never")))
        assertTrue(awaitTrue { engine.stateOf("never") == AcquisitionState.ABORTED })
        assertEquals(1L, fixture.entryStore.let { engineAttemptAborts(fixture) })
        engine.close()
    }

    private fun engineAttemptAborts(fixture: ManagedFixture): Long =
        fixture.sharedStore.counters.snapshot().acquisitionsAborted.values.sum()
}
