package com.paruh.maxmath.engine

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OctaveSessionTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun bootRequiresACompleteHandshake() {
        val process = ScriptedProcess { _, child -> child.exit(127) }
        val session = newSession(process)

        val result = session.start("request-1")

        assertFalse(result.ok)
        assertEquals(OctaveSessionFailureKind.EXITED, result.failure?.kind)
        assertFalse(process.isAlive)
    }

    @Test
    fun launchFailureLeavesNoDeadProcessMarkerAndCanRetry() {
        val healthy = ScriptedProcess { script, child -> child.complete(script) }
        var attempts = 0
        val session = OctaveSession(
            config = config(),
            processFactory = OctaveProcessFactory { _, _ ->
                attempts += 1
                if (attempts == 1) throw java.io.IOException("exec failed")
                healthy
            },
            rssReader = { 0L },
        )

        assertFalse(session.start("first").ok)
        assertTrue(session.start("second").ok)
        session.close()
    }

    @Test
    fun cancellationDoesNotWaitForTheExecutingThread() {
        val commandStarted = CountDownLatch(1)
        val process = ScriptedProcess { script, child ->
            if (script.contains("1 + 1")) {
                commandStarted.countDown()
            } else {
                child.complete(script)
            }
        }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)
        val executor = Executors.newSingleThreadExecutor()
        val result = executor.submit<OctaveSessionResult> {
            session.execute("request-2", "1 + 1", 30_000L) {}
        }
        assertTrue(commandStarted.await(1, TimeUnit.SECONDS))

        val started = System.nanoTime()
        assertTrue(session.cancel("request-2"))
        val response = result.get(2, TimeUnit.SECONDS)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        assertTrue("cancel took ${elapsedMs}ms", elapsedMs < 2_000L)
        assertEquals(OctaveSessionFailureKind.CANCELLED, response.failure?.kind)
        executor.shutdownNow()
    }

    @Test
    fun clearedCancellationAllowsAnEqualRequestIdInstanceToBeReused() {
        val firstId = String(charArrayOf('r', 'e', 'u', 's', 'e'))
        val decodedAgain = String(charArrayOf('r', 'e', 'u', 's', 'e'))
        val process = ScriptedProcess { script, child -> child.complete(script) }
        val session = newSession(process)

        assertTrue(session.cancel(firstId))
        session.clearCancellation(decodedAgain)

        assertTrue(session.start(decodedAgain).ok)
        session.close()
    }

    @Test
    fun timeoutClosesTheProcess() {
        val process = ScriptedProcess { script, child ->
            if (script.contains("pause(300)")) Unit else child.complete(script)
        }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)

        val response = session.execute("request-3", "pause(300)", 25L) {}

        assertEquals(OctaveSessionFailureKind.TIMEOUT, response.failure?.kind)
        assertFalse(process.isAlive)
    }

    @Test
    fun outputIsStreamedInBoundedChunksAndTranscriptIsCapped() {
        val payload = "x".repeat(OctaveSession.MAX_OUTPUT_BYTES + 16_384)
        val process = ScriptedProcess { script, child ->
            if (script.contains("emit_large_output")) {
                child.line(payload)
                child.complete(script)
            } else {
                child.complete(script)
            }
        }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)
        val chunks = mutableListOf<String>()

        val response = session.execute("request-4", "emit_large_output", 5_000L, chunks::add)

        assertTrue(response.truncated)
        assertTrue(response.output.toByteArray(StandardCharsets.UTF_8).size <= OctaveSession.MAX_OUTPUT_BYTES)
        assertTrue(chunks.isNotEmpty())
        assertTrue(chunks.all { it.toByteArray(StandardCharsets.UTF_8).size <= OctaveSession.MAX_STREAM_CHUNK_BYTES })
        assertTrue(
            chunks.sumOf { it.toByteArray(StandardCharsets.UTF_8).size } <= OctaveSession.MAX_OUTPUT_BYTES,
        )
    }

    @Test
    fun eofIsAnExplicitEventRatherThanANullQueueElement() {
        val process = ScriptedProcess { script, child ->
            if (script.contains("exit")) child.exit(0) else child.complete(script)
        }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)

        val response = session.execute("request-5", "exit", 1_000L) {}

        assertEquals(OctaveSessionFailureKind.EXITED, response.failure?.kind)
        assertNotNull(response.failure?.details)
    }

    @Test
    fun aNewGenerationRunsTheNextRequestAfterTheOldProcessExits() {
        val firstProcess = ScriptedProcess { script, child ->
            if (script.contains("exit_now")) child.exit(0) else child.complete(script)
        }
        val first = newSession(firstProcess)
        assertTrue(first.start("boot-1").ok)
        assertEquals(
            OctaveSessionFailureKind.EXITED,
            first.execute("exit-request", "exit_now", 1_000L) {}.failure?.kind,
        )

        val secondProcess = ScriptedProcess { script, child -> child.complete(script) }
        val second = newSession(secondProcess)
        assertTrue(second.start("boot-2").ok)

        assertTrue(second.execute("next-request", "1 + 1", 1_000L) {}.ok)
        second.close()
    }

    @Test
    fun aClosedGenerationCannotLeakReaderEventsIntoARestart() {
        val process = ScriptedProcess { script, child -> child.complete(script) }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)

        session.close()
        process.line("stale output")
        val restart = session.start("new")

        assertFalse(restart.ok)
        assertEquals(OctaveSessionFailureKind.NOT_STARTED, restart.failure?.kind)
    }

    @Test
    fun unknownMaxmathPrefixRemainsUserOutput() {
        val process = ScriptedProcess { script, child ->
            if (script.contains("emit_user_marker")) {
                child.line("MAXMATH_HELLO user data")
            }
            child.complete(script)
        }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)
        val output = mutableListOf<String>()

        val response = session.execute("marker", "emit_user_marker", 1_000L, output::add)

        assertTrue(response.ok)
        assertTrue(output.joinToString("").contains("MAXMATH_HELLO user data"))
    }

    @Test
    fun reservedProtocolPrefixWithAnotherRequestIdRemainsUserOutput() {
        val process = ScriptedProcess { script, child ->
            if (script.contains("emit_spoofed_marker")) {
                child.line("MAXMATH_ERROR {\"version\":1,\"requestId\":\"other\",\"message\":\"user\"}")
            }
            child.complete(script)
        }
        val session = newSession(process)
        assertTrue(session.start("boot").ok)
        val output = mutableListOf<String>()

        val response = session.execute("current", "emit_spoofed_marker", 1_000L, output::add)

        assertTrue(response.ok)
        assertTrue(output.joinToString("").contains("MAXMATH_ERROR"))
    }

    private fun config() = OctaveSessionConfig(
        execPath = "/native/liboctavebin.so",
        libDir = "/native",
        octaveHome = "/runtime/usr",
        bridgeDir = "/runtime/maxmath",
        workDir = "/work",
        homeDir = "/home",
        tmpDir = "/tmp",
        outDir = File(temporaryFolder.root, "out").absolutePath,
    )

    private fun newSession(process: ScriptedProcess): OctaveSession = OctaveSession(
        config = config(),
        processFactory = OctaveProcessFactory { _, _ -> process },
        rssReader = { 0L },
    )

    private class ScriptedProcess(
        private val responder: (String, ScriptedProcess) -> Unit,
    ) : OctaveChildProcess {
        private val alive = AtomicBoolean(true)
        private val input = PipedInputStream(2 * 1024 * 1024)
        private val childOutput = PipedOutputStream(input)
        private val pending = ByteArrayOutputStream()
        private var exitCode = 0

        override val stdout: InputStream = input
        override val stdin: OutputStream = object : OutputStream() {
            override fun write(b: Int) {
                pending.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                pending.write(b, off, len)
            }

            override fun flush() {
                val script = pending.toString(StandardCharsets.UTF_8.name())
                pending.reset()
                responder(script, this@ScriptedProcess)
            }
        }
        override val isAlive: Boolean get() = alive.get()
        override val pid: Long = 42L

        fun line(text: String) {
            if (!alive.get()) return
            childOutput.write(text.toByteArray(StandardCharsets.UTF_8))
            childOutput.write('\n'.code)
            childOutput.flush()
        }

        fun complete(script: String) {
            val sentinel = Regex("printf\\('\\\\n([^']+)\\\\n'\\)")
                .find(script)
                ?.groupValues
                ?.get(1)
                ?: error("missing sentinel in $script")
            line(sentinel)
        }

        fun exit(code: Int) {
            exitCode = code
            if (alive.compareAndSet(true, false)) childOutput.close()
        }

        override fun destroyForcibly() {
            exit(137)
        }

        override fun waitFor(timeoutMs: Long): Boolean = !alive.get()

        override fun exitCodeOrNull(): Int? = if (alive.get()) null else exitCode
    }
}
