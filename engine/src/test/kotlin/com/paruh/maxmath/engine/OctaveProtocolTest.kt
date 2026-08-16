package com.paruh.maxmath.engine

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OctaveProtocolTest {
    @Test
    fun requestRoundTripKeepsClientIdTaskAndDeadline() {
        val request = OctaveRequest(
            id = "request-42",
            task = OctaveRunScriptTask("disp('ok')", "demo.m"),
            timeoutMs = 45_000L,
        )

        val parsed = OctaveRequest.fromJson(request.toJson())

        assertEquals(request, parsed)
    }

    @Test
    fun structuredFailureEventRoundTripsDiagnosticsAndLocation() {
        val failure = OctaveFailure(
            code = OctaveFailureCode.PROCESS_EXITED,
            stage = OctaveFailureStage.EXECUTION,
            message = "Octave exited",
            details = "stderr tail",
            exitCode = 127,
            location = OctaveScriptLocation(
                file = "/work/demo.m",
                name = "demo",
                line = 7,
                column = 3,
            ),
        )

        val parsed = OctaveEvent.fromJson(
            OctaveEvent.Failure("request-1", failure).toJson(),
        ) as OctaveEvent.Failure

        assertEquals("request-1", parsed.requestId)
        assertEquals(failure, parsed.failure)
        assertTrue(parsed.failure.diagnosticText().contains("/work/demo.m:7:3"))
    }

    @Test
    fun typedPreviewRoundTripsRecursiveComplexTextAndSpecialNumbers() {
        val value = OctavePreviewValue.Matrix(
            listOf(
                listOf(
                    OctavePreviewValue.Scalar(OctaveSpecialNumber.Finite(1.5)),
                    OctavePreviewValue.Complex(
                        OctaveSpecialNumber.Finite(2.0),
                        OctaveSpecialNumber.NegativeInfinity,
                    ),
                ),
                listOf(
                    OctavePreviewValue.Text("hello"),
                    OctavePreviewValue.Logical(true),
                ),
            ),
        )
        val preview = OctavePreview(text = "preview", value = value)

        val parsed = OctavePreview.fromJson(preview.toJson())

        assertEquals(value, parsed.value)
        assertNull("Complex/text matrices must fall back to plain text", parsed.latexValueJson())
    }

    @Test
    fun compactPreviewWireDoesNotExpandEveryScalarIntoAnObject() {
        val row = List(100) {
            OctavePreviewValue.Scalar(OctaveSpecialNumber.Finite(it.toDouble()))
        }
        val preview = OctavePreview(
            text = "matrix",
            value = OctavePreviewValue.Matrix(List(100) { row }),
            kind = "matrix",
            dims = intArrayOf(100, 100),
        )

        val wire = preview.toJson().toString()

        assertTrue(wire.toByteArray().size < 384 * 1024)
        assertTrue(!wire.contains("\"kind\":\"scalar\""))
        assertEquals(preview.value, OctavePreview.fromJson(preview.toJson()).value)
    }

    @Test
    fun emptyMatrixKeepsItsTypedKindAcrossCompactWire() {
        val preview = OctavePreview(
            text = "[]",
            value = OctavePreviewValue.Matrix(emptyList()),
            kind = "matrix",
            dims = intArrayOf(0, 0),
        )

        assertEquals(preview.value, OctavePreview.fromJson(preview.toJson()).value)
    }

    @Test
    fun specialNumberWordsRemainTextInsideNestedValues() {
        val value = OctavePreviewValue.Vector(
            listOf(
                OctavePreviewValue.Text("NaN"),
                OctavePreviewValue.Text("Inf"),
                OctavePreviewValue.Scalar(OctaveSpecialNumber.NaN),
            ),
        )
        val preview = OctavePreview(text = "mixed", value = value, kind = "vector")

        assertEquals(value, OctavePreview.fromJson(preview.toJson()).value)
    }

    @Test
    fun topLevelStringAndSummaryKeepPlainText() {
        listOf("string", "summary").forEach { kind ->
            val preview = OctavePreview(
                text = "NaN",
                value = OctavePreviewValue.Text("NaN"),
                kind = kind,
                truncated = kind == "summary",
            )

            val parsed = OctavePreview.fromJson(preview.toJson())

            assertEquals("NaN", parsed.text)
            assertEquals(OctavePreviewValue.Text("NaN"), parsed.value)
        }
    }

    @Test
    fun largeTypedTextIsNotDuplicatedOnTheBinderWire() {
        val text = "x".repeat(192 * 1024)
        val preview = OctavePreview(
            text = text,
            value = OctavePreviewValue.Text(text),
            kind = "string",
        )

        val wire = preview.toJson().toString()

        assertTrue(wire.toByteArray().size < 384 * 1024)
        assertEquals(text, OctavePreview.fromJson(preview.toJson()).text)
    }

    @Test
    fun legacyPreviewEnvelopeParsesScalarVectorAndNonFiniteValues() {
        val scalar = OctavePreview("1.5", "1.5")
        val vector = OctavePreview("values", "[1,\"Inf\",\"-Inf\",\"NaN\"]")
        val complex = OctavePreview("1+2i", "{\"re\":1,\"im\":2}")

        assertEquals(
            OctavePreviewValue.Scalar(OctaveSpecialNumber.Finite(1.5)),
            scalar.value,
        )
        assertTrue(scalar.latexValueJson()!!.startsWith("["))
        assertEquals(
            OctavePreviewValue.Vector(
                listOf(
                    OctavePreviewValue.Scalar(OctaveSpecialNumber.Finite(1.0)),
                    OctavePreviewValue.Scalar(OctaveSpecialNumber.PositiveInfinity),
                    OctavePreviewValue.Scalar(OctaveSpecialNumber.NegativeInfinity),
                    OctavePreviewValue.Scalar(OctaveSpecialNumber.NaN),
                ),
            ),
            vector.value,
        )
        assertEquals(
            OctavePreviewValue.Complex(
                OctaveSpecialNumber.Finite(1.0),
                OctaveSpecialNumber.Finite(2.0),
            ),
            complex.value,
        )
        assertNull(complex.latexValueJson())
    }

    @Test
    fun doneEventCarriesWorkspaceInTheTerminalResponse() {
        val response = OctaveResponse(
            id = "request-workspace",
            ok = true,
            output = "ans = 2",
            workspace = listOf(
                OctaveVariable("ans", "double", intArrayOf(1, 1), 8, false, false, false),
            ),
        )

        val parsed = OctaveEvent.fromJson(
            JSONObject(OctaveEvent.Done(response.id, response).toJson().toString()),
        ) as OctaveEvent.Done

        assertEquals("ans", parsed.response.workspace!!.single().name)
        assertTrue(parsed.response.ok)
    }

    @Test
    fun doneEventRejectsMismatchedInnerResponseId() {
        val json = OctaveEvent.Done(
            "outer",
            OctaveResponse("inner", true, ""),
        ).toJson()
        try {
            OctaveEvent.fromJson(json)
            fail("mismatched response ID should have been rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
