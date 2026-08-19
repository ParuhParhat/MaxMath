package com.paruh.maxmath.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.json.JSONObject

class OctaveTaskTest {

    @Test
    fun requestIdRejectsPathCharactersBeforeTheyReachArtifactNames() {
        try {
            OctaveRequest("../other", OctaveWhosTask)
            fail("unsafe request ID should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun requestRejectsFractionalDeadlineInsteadOfSilentlyTruncatingIt() {
        val json = JSONObject()
            .put("id", "request-1")
            .put("task", OctaveWhosTask.toJson())
            .put("timeoutMs", 1.5)
        try {
            OctaveRequest.fromJson(json)
            fail("fractional timeout should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun evalRoundTrip() {
        val task = OctaveEvalTask("x = [1 2; 3 4]; inv(x)")
        val parsed = OctaveTask.fromJson(task.toJson())
        assertEquals(task, parsed)
    }

    @Test
    fun runScriptRoundTrip() {
        val task = OctaveRunScriptTask("disp('hi')", "test.m")
        val parsed = OctaveTask.fromJson(task.toJson())
        assertEquals(task, parsed)
    }

    @Test
    fun clearTaskNameNullable() {
        val all = OctaveClearTask(null)
        val parsed = OctaveTask.fromJson(all.toJson())
        assertEquals(OctaveClearTask(null), parsed)
        assertNull((parsed as OctaveClearTask).name)
    }

    @Test
    fun sourceFileTransportRoundTripsWithoutInlineSource() {
        val task = OctaveSourceFileTask("src_123_demo.m", "demo.m")

        val parsed = OctaveTask.fromJson(task.toJson())

        assertEquals(task, parsed)
        assertTrue(!task.toJson().has("script"))
    }

    @Test
    fun responseRoundTripWithWorkspace() {
        val response = OctaveResponse(
            id = "r1",
            ok = true,
            output = "ans = 42",
            plotSpec = """{"layout":[1,1],"axes":[]}""",
            workspace = listOf(
                OctaveVariable("A", "double", intArrayOf(2, 2), 32, false, false, true),
            ),
            preview = OctavePreview("[[1,2],[3,4]]", "[[1,2],[3,4]]"),
        )
        val parsed = OctaveResponse.fromJson(response.toJson().toString())
        assertEquals("r1", parsed.id)
        assertTrue(parsed.ok)
        assertEquals("ans = 42", parsed.output)
        assertEquals(1, parsed.workspace!!.size)
        assertEquals("A", parsed.workspace[0].name)
        assertTrue(parsed.workspace[0].global)
        assertEquals("[[1,2],[3,4]]", parsed.preview!!.valueJson)
    }
}
