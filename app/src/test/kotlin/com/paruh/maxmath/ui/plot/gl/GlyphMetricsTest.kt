package com.paruh.maxmath.ui.plot.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 顶点排版是喂给 GPU 的裸数组，排错了不会报错，只会画歪。
 * 用合成的度量数组构造 [GlyphMetrics]，把布局约定钉死在这里。
 */
class GlyphMetricsTest {

    private val n = GlyphMetrics.CHARS.length

    /** 每个字形宽 10px、字符盒 14px（含两侧 2px 边距），高 20px。 */
    private fun metrics() = GlyphMetrics(
        advance = FloatArray(n) { 10f },
        cellWidth = FloatArray(n) { 14f },
        u0 = FloatArray(n) { it * 0.05f },
        u1 = FloatArray(n) { it * 0.05f + 0.04f },
        cellHeight = 20f,
        v1 = 0.5f,
    )

    private fun floatsPerGlyph() =
        GlyphMetrics.VERTICES_PER_GLYPH * GlyphMetrics.FLOATS_PER_VERTEX

    @Test
    fun `each drawable character contributes two triangles`() {
        val out = metrics().buildVertices(listOf(AxisLabel("123", 0f, 0f, 0f)))
        assertEquals(3 * floatsPerGlyph(), out.size)
    }

    @Test
    fun `characters outside the atlas are skipped rather than drawn wrong`() {
        // 'Q' 不在 CHARS 里。跳过它，而不是拿 indexOf 的 -1 去索引数组。
        val out = metrics().buildVertices(listOf(AxisLabel("1Q2", 0f, 0f, 0f)))
        assertEquals(2 * floatsPerGlyph(), out.size)
    }

    @Test
    fun `a label with nothing drawable produces no vertices`() {
        assertEquals(0, metrics().buildVertices(listOf(AxisLabel("", 0f, 0f, 0f))).size)
        assertEquals(0, metrics().buildVertices(listOf(AxisLabel("QQ", 1f, 2f, 3f))).size)
        assertEquals(0, metrics().buildVertices(emptyList()).size)
    }

    @Test
    fun `every vertex of a label carries the same anchor`() {
        // 锚点是标签整体的位置，逐顶点重复；偏移才是像素级的排版。
        val out = metrics().buildVertices(listOf(AxisLabel("42", 0.25f, -1.5f, 0.75f)))
        val stride = GlyphMetrics.FLOATS_PER_VERTEX
        for (v in 0 until out.size / stride) {
            assertEquals(0.25f, out[v * stride], 0f)
            assertEquals(-1.5f, out[v * stride + 1], 0f)
            assertEquals(0.75f, out[v * stride + 2], 0f)
        }
    }

    @Test
    fun `text is centred on the anchor both ways`() {
        val stride = GlyphMetrics.FLOATS_PER_VERTEX
        val out = metrics().buildVertices(listOf(AxisLabel("12", 0f, 0f, 0f)))
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (v in 0 until out.size / stride) {
            val ox = out[v * stride + 3]
            val oy = out[v * stride + 4]
            if (ox < minX) minX = ox
            if (ox > maxX) maxX = ox
            if (oy < minY) minY = oy
            if (oy > maxY) maxY = oy
        }
        // 两个字形共 20px 宽，各带 2px 边距 ⇒ 覆盖 -12..12，中心在 0。
        assertEquals(0f, minX + maxX, 1e-4f)
        assertEquals(-12f, minX, 1e-4f)
        assertEquals(12f, maxX, 1e-4f)
        // 纵向按字形盒居中：-10..10。
        assertEquals(-10f, minY, 1e-4f)
        assertEquals(10f, maxY, 1e-4f)
    }

    @Test
    fun `glyphs advance left to right in order`() {
        val stride = GlyphMetrics.FLOATS_PER_VERTEX
        val glyph = floatsPerGlyph()
        val out = metrics().buildVertices(listOf(AxisLabel("123", 0f, 0f, 0f)))
        // 每个字形的第一个顶点是它的左上角，应当每次前进一个 advance。
        val first = out[3]
        val second = out[glyph + 3]
        val third = out[2 * glyph + 3]
        assertEquals(10f, second - first, 1e-4f)
        assertEquals(10f, third - second, 1e-4f)
        assertTrue(first < second && second < third)
        // uv 取自各自的字符：'1' 是 CHARS 里的下标 1，'2' 是 2。
        assertEquals(1 * 0.05f, out[5], 1e-6f)
        assertEquals(2 * 0.05f, out[glyph + 5], 1e-6f)
    }

    @Test
    fun `multiple labels are packed back to back`() {
        val out = metrics().buildVertices(
            listOf(AxisLabel("1", 0f, 0f, 0f), AxisLabel("2", 1f, 1f, 1f)),
        )
        assertEquals(2 * floatsPerGlyph(), out.size)
        // 第二个标签的顶点带的是第二个锚点。
        assertEquals(1f, out[floatsPerGlyph()], 0f)
    }
}
