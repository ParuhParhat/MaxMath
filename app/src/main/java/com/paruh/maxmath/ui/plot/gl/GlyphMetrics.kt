package com.paruh.maxmath.ui.plot.gl

/**
 * 字形排版数据，以及把标签排成顶点数组的那段纯计算。
 *
 * 从 [GlyphAtlas] 里拆出来：原先字体度量、位图绘制、纹理上传和顶点排版挤在
 * 一个类里，而排版是这里面唯一有可能算错、又完全不需要 GL 的部分——四个下标、
 * 六个顶点、居中偏移，错一个字就歪一片。混在一起的结果是它一行测试都没有。
 * 现在这个类可以直接用合成的度量数组构造出来，在 JVM 上测。
 *
 * 单位：[advance]、[cellWidth]、[cellHeight] 是像素；[u0]、[u1]、[v1] 是纹理坐标。
 */
internal class GlyphMetrics(
    private val advance: FloatArray,
    private val cellWidth: FloatArray,
    private val u0: FloatArray,
    private val u1: FloatArray,
    private val cellHeight: Float,
    private val v1: Float,
) {

    /**
     * 把 [labels] 编译成可直接绘制的顶点数组。
     *
     * 每个字形 6 个顶点（两个三角形），每个顶点 [FLOATS_PER_VERTEX] 个浮点：
     * `ax, ay, az` 是标签在归一化空间的锚点（一个标签的所有顶点共用），
     * `ox, oy` 是相对锚点的**像素**偏移（y 向上），`u, v` 是图集纹理坐标。
     * 顶点着色器把锚点投影到裁剪空间后再按像素偏移平移，标签因此始终正对
     * 屏幕、大小恒定——见 PlotGlRenderer.LABEL_VERTEX_SHADER。
     *
     * 文本以锚点为中心：横向按总宽居中，纵向按字形盒居中。
     * 图集里没有的字符直接跳过，不占顶点。
     */
    fun buildVertices(labels: List<AxisLabel>): FloatArray {
        var glyphs = 0
        for (label in labels) {
            for (c in label.text) if (indexOf(c) >= 0) glyphs++
        }
        if (glyphs == 0) return FloatArray(0)

        val out = FloatArray(glyphs * VERTICES_PER_GLYPH * FLOATS_PER_VERTEX)
        val top = cellHeight / 2f
        val bottom = -cellHeight / 2f
        var at = 0
        for (label in labels) {
            var totalWidth = 0f
            for (c in label.text) {
                val i = indexOf(c)
                if (i >= 0) totalWidth += advance[i]
            }
            var pen = -totalWidth / 2f
            for (c in label.text) {
                val i = indexOf(c)
                if (i < 0) continue
                // 字形在图集里带一圈透明边距，四边形要连边距一起画出来，
                // 否则线性采样会把相邻字形的边缘拖进来。
                val left = pen - PADDING
                val right = left + cellWidth[i]
                at = putVertex(out, at, label, left, top, u0[i], 0f)
                at = putVertex(out, at, label, left, bottom, u0[i], v1)
                at = putVertex(out, at, label, right, bottom, u1[i], v1)
                at = putVertex(out, at, label, left, top, u0[i], 0f)
                at = putVertex(out, at, label, right, bottom, u1[i], v1)
                at = putVertex(out, at, label, right, top, u1[i], 0f)
                pen += advance[i]
            }
        }
        return out
    }

    private fun putVertex(
        out: FloatArray,
        at: Int,
        label: AxisLabel,
        ox: Float,
        oy: Float,
        u: Float,
        v: Float,
    ): Int {
        out[at] = label.x
        out[at + 1] = label.y
        out[at + 2] = label.z
        out[at + 3] = ox
        out[at + 4] = oy
        out[at + 5] = u
        out[at + 6] = v
        return at + FLOATS_PER_VERTEX
    }

    private fun indexOf(c: Char): Int = CHARS.indexOf(c)

    companion object {

        const val FLOATS_PER_VERTEX = 7
        const val VERTICES_PER_GLYPH = 6

        /** 数值标签只会用到这些字符：数字、小数点、正负号、指数与轴名。 */
        const val CHARS = "0123456789.-+exyz"

        /** 字形四周的透明边距（像素），防止线性采样串味。 */
        const val PADDING = 2f
    }
}
