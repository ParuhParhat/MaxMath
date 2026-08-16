package com.paruh.maxmath.engine

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** 工作区变量摘要，对应 Octave whos() 的结构化结果。 */
data class OctaveVariable(
    val name: String,
    val className: String,
    val dims: IntArray,
    val bytes: Long,
    val complex: Boolean,
    val sparse: Boolean,
    val global: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("class", className)
        .put("dims", JSONArray(dims.toList()))
        .put("bytes", bytes)
        .put("complex", complex)
        .put("sparse", sparse)
        .put("global", global)

    companion object {
        fun fromJson(obj: JSONObject): OctaveVariable {
            val dimsArr = obj.getJSONArray("dims")
            return OctaveVariable(
                name = obj.getString("name"),
                className = obj.getString("class"),
                dims = IntArray(dimsArr.length()) { dimsArr.getInt(it) },
                bytes = obj.optLong("bytes", 0L),
                complex = bool(obj, "complex"),
                sparse = bool(obj, "sparse"),
                global = bool(obj, "global"),
            )
        }

        private fun bool(obj: JSONObject, key: String): Boolean = when (val value = obj.opt(key)) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            else -> false
        }
    }
}

/** Stable machine-readable categories used by IPC, diagnostics, and UI policy. */
enum class OctaveFailureCode(val wireValue: String) {
    INVALID_REQUEST("invalid_request"),
    BIND_FAILED("bind_failed"),
    NULL_BINDER("null_binder"),
    SERVICE_DISCONNECTED("service_disconnected"),
    CLIENT_DEADLINE("client_deadline"),
    PROTOCOL_ERROR("protocol_error"),
    BUSY("busy"),
    INSTALL_FAILED("install_failed"),
    LINK_FAILED("link_failed"),
    START_FAILED("start_failed"),
    EXECUTION_FAILED("execution_failed"),
    CANCELLED("cancelled"),
    CANCEL_NOT_ACTIVE("cancel_not_active"),
    TIMEOUT("timeout"),
    MEMORY_LIMIT("memory_limit"),
    PROCESS_EXITED("process_exited"),
    IO_ERROR("io_error"),
    IPC_ERROR("ipc_error"),
    UNKNOWN("unknown");

    companion object {
        fun fromWire(value: String): OctaveFailureCode = entries.firstOrNull {
            it.wireValue == value
        } ?: UNKNOWN
    }
}

enum class OctaveFailureStage(val wireValue: String) {
    REQUEST("request"),
    BIND("bind"),
    INSTALLATION("installation"),
    LINKING("linking"),
    STARTUP("startup"),
    EXECUTION("execution"),
    CANCELLATION("cancellation"),
    RESPONSE("response");

    companion object {
        fun fromWire(value: String): OctaveFailureStage = entries.firstOrNull {
            it.wireValue == value
        } ?: RESPONSE
    }
}

/** Source frame for a script failure, when Octave supplied one. */
data class OctaveScriptLocation(
    val file: String? = null,
    val name: String? = null,
    val line: Int,
    val column: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("line", line)
        .apply {
            file?.let { put("file", it) }
            name?.let { put("name", it) }
            column?.let { put("column", it) }
        }

    companion object {
        fun fromJson(obj: JSONObject): OctaveScriptLocation = OctaveScriptLocation(
            file = obj.optString("file").ifBlank { null },
            name = obj.optString("name").ifBlank { null },
            line = obj.getInt("line"),
            column = if (obj.has("column") && !obj.isNull("column")) obj.getInt("column") else null,
        )
    }
}

/** A structured failure safe to show in collapsed form while retaining diagnostics. */
data class OctaveFailure(
    val code: OctaveFailureCode,
    val stage: OctaveFailureStage,
    val message: String,
    val details: String? = null,
    val exitCode: Int? = null,
    val location: OctaveScriptLocation? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("code", code.wireValue)
        .put("stage", stage.wireValue)
        .put("message", message)
        .apply {
            details?.let { put("details", it) }
            exitCode?.let { put("exitCode", it) }
            location?.let { put("location", it.toJson()) }
        }

    fun diagnosticText(): String = buildString {
        append(message)
        append("\ncode=").append(code.wireValue)
        append("\nstage=").append(stage.wireValue)
        exitCode?.let { append("\nexitCode=").append(it) }
        location?.let { source ->
            append("\nlocation=")
            source.file?.let { append(it).append(':') }
            append(source.line)
            source.column?.let { append(':').append(it) }
            source.name?.let { append(" (").append(it).append(')') }
        }
        details?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): OctaveFailure = OctaveFailure(
            code = OctaveFailureCode.fromWire(obj.optString("code")),
            stage = OctaveFailureStage.fromWire(obj.optString("stage")),
            message = obj.optString("message").ifBlank { "Octave request failed" },
            details = obj.optString("details").ifBlank { null },
            exitCode = if (obj.has("exitCode") && !obj.isNull("exitCode")) {
                obj.getInt("exitCode")
            } else {
                null
            },
            location = obj.optJSONObject("location")?.let(OctaveScriptLocation::fromJson),
        )
    }
}

/** A real component, including values JSON cannot represent as a number. */
sealed interface OctaveSpecialNumber {
    data class Finite(val value: Double) : OctaveSpecialNumber {
        init {
            require(value.isFinite()) { "Finite preview component cannot be NaN or infinite" }
        }
    }
    data object NaN : OctaveSpecialNumber
    data object PositiveInfinity : OctaveSpecialNumber
    data object NegativeInfinity : OctaveSpecialNumber

    fun toJsonValue(): Any = when (this) {
        is Finite -> value
        NaN -> "NaN"
        PositiveInfinity -> "Inf"
        NegativeInfinity -> "-Inf"
    }

    companion object {
        fun fromJsonValue(value: Any?): OctaveSpecialNumber? = when (value) {
            null, JSONObject.NULL -> NaN
            is Number -> Finite(value.toDouble())
            "NaN" -> NaN
            "Inf", "+Inf" -> PositiveInfinity
            "-Inf" -> NegativeInfinity
            else -> null
        }
    }
}

/** Typed recursive preview value; strings and complex cells never masquerade as doubles. */
sealed interface OctavePreviewValue {
    data class Scalar(val value: OctaveSpecialNumber) : OctavePreviewValue
    data class Logical(val value: Boolean) : OctavePreviewValue
    data class Complex(
        val re: OctaveSpecialNumber,
        val im: OctaveSpecialNumber,
    ) : OctavePreviewValue
    data class Text(val value: String) : OctavePreviewValue
    data class Vector(val values: List<OctavePreviewValue>) : OctavePreviewValue
    data class Matrix(val rows: List<List<OctavePreviewValue>>) : OctavePreviewValue

    fun toJson(): JSONObject = JSONObject().apply {
        when (this@OctavePreviewValue) {
            is Scalar -> put("kind", "scalar").put("value", value.toJsonValue())
            is Logical -> put("kind", "logical").put("value", value)
            is Complex -> put("kind", "complex")
                .put("re", re.toJsonValue())
                .put("im", im.toJsonValue())
            is Text -> put("kind", "text").put("value", value)
            is Vector -> put("kind", "vector").put(
                "values",
                JSONArray(values.map { it.toJson() }),
            )
            is Matrix -> put("kind", "matrix").put(
                "rows",
                JSONArray(rows.map { row -> JSONArray(row.map { it.toJson() }) }),
            )
        }
    }

    /** Compact value representation used on Binder; it never expands scalars into objects. */
    fun toCompactJsonValue(): Any = when (this) {
        is Scalar -> value.toJsonValue()
        is Logical -> value
        is Complex -> JSONObject()
            .put("re", re.toJsonValue())
            .put("im", im.toJsonValue())
        is Text -> JSONObject().put("text", value)
        is Vector -> JSONArray(values.map { it.toCompactJsonValue() })
        is Matrix -> JSONArray(rows.map { row ->
            JSONArray(row.map { it.toCompactJsonValue() })
        })
    }

    fun inferredKind(): String = when (this) {
        is Scalar, is Logical, is Complex -> "scalar"
        is Text -> "string"
        is Vector -> "vector"
        is Matrix -> "matrix"
    }

    fun displayText(): String = when (this) {
        is Scalar -> value.displayText()
        is Logical -> value.toString()
        is Complex -> formatComplex(re, im)
        is Text -> value
        is Vector -> values.joinToString(prefix = "[ ", postfix = " ]") { it.displayText() }
        is Matrix -> rows.joinToString(prefix = "[\n", separator = "\n", postfix = "\n]") { row ->
            row.joinToString(prefix = "  ", separator = "  ") { it.displayText() }
        }
    }

    /** Returns a legacy real-array literal only when the LaTeX renderer can represent it. */
    fun toLatexJsonLiteral(): String? {
        return when (this) {
            is Scalar -> value.toLatexValue()?.let { JSONArray(listOf(it)).toString() }
            is Vector -> values.toLatexArray()?.toString()
            is Matrix -> {
                val arrays = rows.map { it.toLatexArray() ?: return null }
                JSONArray(arrays).toString()
            }
            is Logical, is Complex, is Text -> null
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): OctavePreviewValue = when (obj.getString("kind")) {
            "scalar" -> Scalar(requireNumber(obj.opt("value")))
            "logical" -> Logical(obj.getBoolean("value"))
            "complex" -> Complex(
                re = requireNumber(obj.opt("re")),
                im = requireNumber(obj.opt("im")),
            )
            "text" -> Text(obj.optString("value"))
            "vector" -> Vector(values(obj.getJSONArray("values")))
            "matrix" -> Matrix(buildList {
                val rows = obj.getJSONArray("rows")
                for (index in 0 until rows.length()) {
                    add(values(rows.getJSONArray(index)))
                }
            })
            else -> throw IllegalArgumentException("Unknown Octave preview value kind")
        }

        fun fromJsonLiteral(raw: String): OctavePreviewValue? = runCatching {
            fromJsonValue(JSONTokener(raw).nextValue())
        }.getOrNull()

        private fun fromJsonValue(value: Any?): OctavePreviewValue {
            return when (value) {
                is Number, JSONObject.NULL -> Scalar(requireNumber(value))
                is Boolean -> Logical(value)
                is String -> OctaveSpecialNumber.fromJsonValue(value)?.let(::Scalar) ?: Text(value)
                is JSONObject -> {
                    if (value.has("kind")) return fromJson(value)
                    if (value.has("text")) return Text(value.getString("text"))
                    Complex(
                        re = requireNumber(value.opt("re")),
                        im = requireNumber(value.opt("im")),
                    )
                }
                is JSONArray -> fromArray(value)
                else -> throw IllegalArgumentException("Unsupported Octave preview JSON value")
            }
        }

        private fun fromArray(array: JSONArray): OctavePreviewValue {
            if (array.length() == 0) return Vector(emptyList())
            val nested = (0 until array.length()).all { array.opt(it) is JSONArray }
            return if (nested) {
                Matrix(buildList {
                    for (index in 0 until array.length()) {
                        val row = array.getJSONArray(index)
                        add(buildList {
                            for (column in 0 until row.length()) add(fromJsonValue(row.opt(column)))
                        })
                    }
                })
            } else {
                Vector(buildList {
                    for (index in 0 until array.length()) add(fromJsonValue(array.opt(index)))
                })
            }
        }

        private fun values(array: JSONArray): List<OctavePreviewValue> = buildList {
            for (index in 0 until array.length()) {
                val raw = array.opt(index)
                add(if (raw is JSONObject && raw.has("kind")) fromJson(raw) else fromJsonValue(raw))
            }
        }

        private fun requireNumber(value: Any?): OctaveSpecialNumber =
            requireNotNull(OctaveSpecialNumber.fromJsonValue(value)) {
                "Invalid Octave numeric component"
            }
    }
}

private fun OctaveSpecialNumber.toLatexValue(): Double? = when (this) {
    is OctaveSpecialNumber.Finite -> value
    else -> null
}

private fun List<OctavePreviewValue>.toLatexArray(): JSONArray? {
    val values = map { value ->
        val scalar = value as? OctavePreviewValue.Scalar ?: return null
        scalar.value.toLatexValue() ?: return null
    }
    return JSONArray(values)
}

private fun OctaveSpecialNumber.displayText(): String = when (this) {
    is OctaveSpecialNumber.Finite -> value.toString()
    OctaveSpecialNumber.NaN -> "NaN"
    OctaveSpecialNumber.PositiveInfinity -> "Inf"
    OctaveSpecialNumber.NegativeInfinity -> "-Inf"
}

private fun formatComplex(
    real: OctaveSpecialNumber,
    imaginary: OctaveSpecialNumber,
): String {
    val imaginaryText = imaginary.displayText()
    val negative = imaginaryText.startsWith('-')
    val magnitude = if (negative) imaginaryText.removePrefix("-") else imaginaryText
    return real.displayText() + (if (negative) "-" else "+") + magnitude + "i"
}

/** Typed variable preview. [valueJson] is retained only for the current engine adapter. */
data class OctavePreview(
    val text: String,
    val valueJson: String? = null,
    val value: OctavePreviewValue? = valueJson?.let(OctavePreviewValue::fromJsonLiteral),
    val kind: String? = null,
    val className: String? = null,
    val dims: IntArray? = null,
    val complex: Boolean = false,
    val truncated: Boolean = false,
    val estimatedBytes: Long? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .apply {
            val parsedLegacy = valueJson?.let { raw ->
                runCatching { JSONTokener(raw).nextValue() }.getOrNull()
            }
            val compactValue = value?.toCompactJsonValue() ?: parsedLegacy
            if (compactValue == null) {
                put("text", text)
            }
            compactValue?.let { put("value", it) }
            if (compactValue == null) valueJson?.let { put("valueJson", it) }
            (kind ?: value?.inferredKind())?.let { put("kind", it) }
            className?.let { put("class", it) }
            dims?.let { put("dims", JSONArray(it.toList())) }
            put("complex", complex)
            put("truncated", truncated)
            estimatedBytes?.let { put("estimatedBytes", it) }
        }

    fun latexValueJson(): String? = if (value != null) {
        value.toLatexJsonLiteral()
    } else {
        valueJson
    }

    companion object {
        fun fromJson(obj: JSONObject): OctavePreview {
            val legacyJson = obj.optString("valueJson").ifBlank { null }
            val kind = obj.optString("kind").ifBlank { null }
            val compact = obj.opt("value").takeUnless { it == null || it === JSONObject.NULL }
            val compactJson = compact?.let { jsonLiteral(it) }
            val typedValue = when {
                compact == null -> legacyJson?.let(OctavePreviewValue::fromJsonLiteral)
                kind == "string" || kind == "summary" -> OctavePreviewValue.Text(
                    if (compact is JSONObject && compact.has("text")) {
                        compact.getString("text")
                    } else {
                        compact.toString()
                    },
                )
                kind == "matrix" && compact is JSONArray && compact.length() == 0 ->
                    OctavePreviewValue.Matrix(emptyList())
                compact is JSONObject && compact.has("kind") -> OctavePreviewValue.fromJson(compact)
                else -> compactJson?.let(OctavePreviewValue::fromJsonLiteral)
            }
            return OctavePreview(
                text = if (obj.has("text")) {
                    obj.optString("text")
                } else {
                    typedValue?.displayText().orEmpty()
                },
                valueJson = legacyJson ?: compactJson,
                value = typedValue,
                kind = kind,
                className = obj.optString("class").ifBlank { null },
                dims = obj.optJSONArray("dims")?.let { dimensions ->
                    IntArray(dimensions.length()) { dimensions.getInt(it) }
                },
                complex = obj.optBoolean("complex", false),
                truncated = obj.optBoolean("truncated", false),
                estimatedBytes = if (obj.has("estimatedBytes") && !obj.isNull("estimatedBytes")) {
                    obj.getLong("estimatedBytes")
                } else {
                    null
                },
            )
        }

        private fun jsonLiteral(value: Any): String = when (value) {
            is String -> JSONObject.quote(value)
            else -> value.toString()
        }
    }
}

/** Complete terminal response. Streaming output is delivered separately as events. */
data class OctaveResponse(
    val id: String,
    val ok: Boolean,
    val output: String,
    val plotSpec: String? = null,
    val plotPath: String? = null,
    val workspace: List<OctaveVariable>? = null,
    val preview: OctavePreview? = null,
    val error: String? = null,
    val failure: OctaveFailure? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("ok", ok)
        .put("output", output)
        .apply {
            plotSpec?.let { put("plotSpec", it) }
            plotPath?.let { put("plotPath", it) }
            workspace?.let { variables ->
                put("workspace", JSONArray(variables.map(OctaveVariable::toJson)))
            }
            preview?.let { put("preview", it.toJson()) }
            error?.let { put("error", it) }
            failure?.let { put("failure", it.toJson()) }
        }

    fun effectiveFailure(): OctaveFailure? = failure ?: if (!ok) {
        OctaveFailure(
            code = OctaveFailureCode.EXECUTION_FAILED,
            stage = OctaveFailureStage.EXECUTION,
            message = error?.ifBlank { null } ?: "Octave request failed",
            details = output.takeIf { it.isNotBlank() },
        )
    } else {
        null
    }

    companion object {
        fun failed(
            id: String,
            failure: OctaveFailure,
            output: String = "",
        ): OctaveResponse = OctaveResponse(
            id = id,
            ok = false,
            output = output,
            error = failure.message,
            failure = failure,
        )

        fun fromJson(json: String): OctaveResponse = fromJson(JSONObject(json))

        fun fromJson(obj: JSONObject): OctaveResponse {
            val workspace = obj.optJSONArray("workspace")?.let { array ->
                buildList {
                    for (index in 0 until array.length()) {
                        add(OctaveVariable.fromJson(array.getJSONObject(index)))
                    }
                }
            }
            return OctaveResponse(
                id = obj.getString("id"),
                ok = obj.optBoolean("ok"),
                output = obj.optString("output"),
                plotSpec = obj.optString("plotSpec").ifBlank { null },
                plotPath = obj.optString("plotPath").ifBlank { null },
                workspace = workspace,
                preview = obj.optJSONObject("preview")?.let(OctavePreview::fromJson),
                error = obj.optString("error").ifBlank { null },
                failure = obj.optJSONObject("failure")?.let(OctaveFailure::fromJson),
            )
        }
    }
}
