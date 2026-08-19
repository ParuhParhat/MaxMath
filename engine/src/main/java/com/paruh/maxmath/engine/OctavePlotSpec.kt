package com.paruh.maxmath.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Octave 绘图桥生成的 figure 规格（plot_spec.json）。
 * 由 Octave 侧 maxmath_flush 输出，App 侧解析后交给 2D/GL 渲染。
 */
data class OctaveLine(
    val x: DoubleArray,
    val y: DoubleArray,
    val style: String = "",
)

data class OctaveLine3d(
    val x: DoubleArray,
    val y: DoubleArray,
    val z: DoubleArray,
    val style: String = "",
)

data class OctaveSurface(
    val x: DoubleArray,
    val y: DoubleArray,
    val z: DoubleArray,
    val rows: Int,
    val cols: Int,
    val kind: String = "surf",
)

data class OctaveContour(
    val x: DoubleArray,
    val y: DoubleArray,
    val z: DoubleArray,
    val rows: Int,
    val cols: Int,
    val levels: DoubleArray = DoubleArray(0),
    val filled: Boolean = false,
)

data class OctaveImage(
    val x: DoubleArray,
    val y: DoubleArray,
    val colors: DoubleArray,
    val rows: Int,
    val cols: Int,
)

data class OctaveText(
    val x: Double,
    val y: Double,
    val z: Double? = null,
    val text: String,
)

data class OctaveAxes(
    val position: Int = 1,
    val type: String = "2d",
    val title: String = "",
    val xlabel: String = "",
    val ylabel: String = "",
    val zlabel: String = "",
    val legend: List<String> = emptyList(),
    val grid: Boolean = false,
    val xlim: DoubleArray? = null,
    val ylim: DoubleArray? = null,
    val zlim: DoubleArray? = null,
    val axismode: String = "auto",
    val visible: Boolean = true,
    val lines: List<OctaveLine> = emptyList(),
    val lines3d: List<OctaveLine3d> = emptyList(),
    val surfaces: List<OctaveSurface> = emptyList(),
    val contours: List<OctaveContour> = emptyList(),
    val images: List<OctaveImage> = emptyList(),
    val texts: List<OctaveText> = emptyList(),
    val azimuth: Double = 60.0,
    val elevation: Double = 30.0,
    val colormap: String = "viridis",
    val colorbar: Boolean = false,
    val clim: DoubleArray? = null,
    val yDirection: String = "normal",
)

data class OctaveFigure(
    val layout: IntArray = intArrayOf(1, 1),
    val axes: List<OctaveAxes> = emptyList(),
    val requestId: String? = null,
    val protocolVersion: Int? = null,
) {
    val rows: Int get() = layout.getOrElse(0) { 1 }
    val cols: Int get() = layout.getOrElse(1) { 1 }

    companion object {
        fun fromJson(json: String): OctaveFigure? = runCatching {
            parse(JSONObject(json))
        }.getOrNull()

        private fun parse(obj: JSONObject): OctaveFigure {
            val protocolVersion = if (obj.has("version")) {
                requireOctaveProtocolVersion(obj)
            } else {
                null
            }
            val layout = obj.optJSONArray("layout")?.let { arr ->
                IntArray(arr.length()) { arr.getInt(it) }
            } ?: intArrayOf(1, 1)
            val axes = obj.optJSONArray("axes")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        add(parseAxes(arr.getJSONObject(i)))
                    }
                }
            } ?: emptyList()
            return OctaveFigure(
                layout = layout,
                axes = axes,
                requestId = obj.optString("requestId").ifBlank { null },
                protocolVersion = protocolVersion,
            )
        }

        private fun parseAxes(obj: JSONObject): OctaveAxes {
            val lines = obj.optJSONArray("lines")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            OctaveLine(
                                x = doubles(o, "x"),
                                y = doubles(o, "y"),
                                style = o.optString("style"),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            val lines3d = obj.optJSONArray("lines3d")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            OctaveLine3d(
                                x = doubles(o, "x"),
                                y = doubles(o, "y"),
                                z = doubles(o, "z"),
                                style = o.optString("style"),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            val surfaces = obj.optJSONArray("surfaces")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            OctaveSurface(
                                x = doubles(o, "x"),
                                y = doubles(o, "y"),
                                z = grid(o, "z").values,
                                rows = grid(o, "z").rows,
                                cols = grid(o, "z").cols,
                                kind = o.optString("kind", "surf"),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            val contours = obj.optJSONArray("contours")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        add(
                            OctaveContour(
                                x = doubles(o, "x"),
                                y = doubles(o, "y"),
                z = grid(o, "z").values,
                rows = grid(o, "z").rows,
                cols = grid(o, "z").cols,
                levels = doubles(o, "levels"),
                filled = bool(o, "filled"),
                            ),
                        )
                    }
                }
            } ?: emptyList()
            val images = obj.optJSONArray("images")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val image = arr.getJSONObject(i)
                        val colors = grid(image, "c")
                        add(
                            OctaveImage(
                                x = doubles(image, "x"),
                                y = doubles(image, "y"),
                                colors = colors.values,
                                rows = colors.rows,
                                cols = colors.cols,
                            ),
                        )
                    }
                }
            } ?: emptyList()
            val legend = obj.optJSONArray("legend")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) add(arr.getString(i))
                }
            } ?: emptyList()
            val texts = obj.optJSONArray("texts")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val text = arr.getJSONObject(i)
                        val x = text.optDouble("x", Double.NaN)
                        val y = text.optDouble("y", Double.NaN)
                        if (x.isFinite() && y.isFinite()) {
                            add(
                                OctaveText(
                                    x = x,
                                    y = y,
                                    z = finiteDoubleOrNull(text, "z"),
                                    text = text.optString("text"),
                                ),
                            )
                        }
                    }
                }
            } ?: emptyList()
            val view = doubles(obj, "view")
            return OctaveAxes(
                position = obj.optInt("position", 1),
                type = obj.optString("type", "2d"),
                title = obj.optString("title"),
                xlabel = obj.optString("xlabel"),
                ylabel = obj.optString("ylabel"),
                zlabel = obj.optString("zlabel"),
                legend = legend,
                grid = bool(obj, "grid"),
                xlim = doubles(obj, "xlim"),
                ylim = doubles(obj, "ylim"),
                zlim = doubles(obj, "zlim"),
                axismode = obj.optString("axismode", "auto"),
                visible = bool(obj, "visible", true),
                lines = lines,
                lines3d = lines3d,
                surfaces = surfaces,
                contours = contours,
                images = images,
                texts = texts,
                azimuth = view.getOrElse(0) { 60.0 },
                elevation = view.getOrElse(1) { 30.0 },
                colormap = obj.optString("colormap", "viridis"),
                colorbar = bool(obj, "colorbar"),
                clim = doubles(obj, "clim"),
                yDirection = obj.optString("ydirection", "normal"),
            )
        }

        private fun doubles(obj: JSONObject, key: String): DoubleArray {
            val arr = obj.optJSONArray(key) ?: return DoubleArray(0)
            return flatten(arr)
        }

        /** 解析 2D 网格：z 形如 [[..],[..]]，返回展平值 + 行/列数。 */
        private fun grid(obj: JSONObject, key: String): Grid {
            val arr = obj.optJSONArray(key) ?: return Grid(DoubleArray(0), 0, 0)
            val first = arr.optJSONArray(0)
            if (first == null) {
                return Grid(flatten(arr), 1, arr.length())
            }
            val rows = arr.length()
            val cols = first.length()
            return Grid(flatten(arr), rows, cols)
        }

        private fun flatten(arr: JSONArray): DoubleArray {
            if (arr.length() > 0 && arr.optJSONArray(0) != null) {
                // 嵌套网格：逐行展平
                val rows = arr.length()
                val cols = arr.getJSONArray(0).length()
                val out = DoubleArray(rows * cols)
                for (i in 0 until rows) {
                    val row = arr.getJSONArray(i)
                    for (j in 0 until cols) {
                        out[i * cols + j] = if (row.isNull(j)) Double.NaN else row.getDouble(j)
                    }
                }
                return out
            }
            return DoubleArray(arr.length()) {
                if (arr.isNull(it)) Double.NaN else arr.getDouble(it)
            }
        }

        private fun bool(obj: JSONObject, key: String, default: Boolean = false): Boolean {
            val v = obj.opt(key) ?: return default
            return when (v) {
                is Boolean -> v
                is Number -> v.toInt() != 0
                else -> default
            }
        }

        private fun finiteDoubleOrNull(obj: JSONObject, key: String): Double? {
            val value = obj.opt(key) ?: return null
            if (value is JSONArray && value.length() == 0) return null
            val number = (value as? Number)?.toDouble() ?: return null
            return number.takeIf(Double::isFinite)
        }
    }

    private data class Grid(val values: DoubleArray, val rows: Int, val cols: Int)
}
