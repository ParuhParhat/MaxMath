package com.paruh.maxmath.ui.plot.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.core.graphics.createBitmap

/**
 * 坐标轴数值标签用的字形图集：一张纹理，加上排版用的 [metrics]。
 *
 * 走 GL 而不是在 GLSurfaceView 上盖一层 Compose Canvas，是因为「保存 PNG」
 * 用 glReadPixels 抓帧缓冲：Compose 覆盖层不在帧缓冲里，导出的图会没有数字，
 * 屏幕上看到的和存下来的对不上。
 *
 * 字形一次性画进一张位图并传成纹理，之后每个字符只是一个贴图四边形。
 * 图集尺寸向上取到 2 的幂并生成 mipmap：标签在透视下会被缩小，
 * 没有 mipmap 的缩小采样会让数字闪烁。
 *
 * 这个类只管纹理的生成与释放；把标签排成顶点的那段纯计算在 [GlyphMetrics] 里，
 * 那部分不碰 GL，可以单测。
 */
internal class GlyphAtlas private constructor(
    val texture: Int,
    val metrics: GlyphMetrics,
) {

    /** 释放纹理。必须在 GL 线程调用。 */
    fun release() {
        if (texture != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
        }
    }

    companion object {

        /**
         * 按 [textSizePx] 生成图集并上传纹理。必须在 GL 线程调用。
         * 纹理创建失败时返回 null，调用方据此跳过标签绘制。
         */
        fun create(textSizePx: Float): GlyphAtlas? {
            val chars = GlyphMetrics.CHARS
            val padding = GlyphMetrics.PADDING
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = textSizePx
                color = Color.WHITE
            }
            val fm = paint.fontMetrics
            val cellHeight = padding * 2f + (fm.bottom - fm.top)
            val n = chars.length
            val advance = FloatArray(n)
            val cellWidth = FloatArray(n)
            val cellStart = FloatArray(n)
            var x = 0f
            val single = CharArray(1)
            for (i in 0 until n) {
                single[0] = chars[i]
                advance[i] = paint.measureText(single, 0, 1)
                cellWidth[i] = advance[i] + padding * 2f
                cellStart[i] = x
                x += cellWidth[i]
            }

            val atlasWidth = nextPowerOfTwo(kotlin.math.ceil(x).toInt().coerceAtLeast(1))
            val atlasHeight = nextPowerOfTwo(kotlin.math.ceil(cellHeight).toInt().coerceAtLeast(1))
            val bitmap = createBitmap(atlasWidth, atlasHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val baseline = padding - fm.top
            for (i in 0 until n) {
                single[0] = chars[i]
                canvas.drawText(single, 0, 1, cellStart[i] + padding, baseline, paint)
            }

            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            if (ids[0] == 0) {
                bitmap.recycle()
                return null
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR_MIPMAP_LINEAR,
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR,
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE,
            )
            GLES20.glTexParameteri(
                GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE,
            )
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            bitmap.recycle()

            val u0 = FloatArray(n)
            val u1 = FloatArray(n)
            for (i in 0 until n) {
                u0[i] = cellStart[i] / atlasWidth
                u1[i] = (cellStart[i] + cellWidth[i]) / atlasWidth
            }
            return GlyphAtlas(
                texture = ids[0],
                metrics = GlyphMetrics(
                    advance = advance,
                    cellWidth = cellWidth,
                    u0 = u0,
                    u1 = u1,
                    cellHeight = cellHeight,
                    v1 = cellHeight / atlasHeight,
                ),
            )
        }

        private fun nextPowerOfTwo(v: Int): Int {
            var p = 1
            while (p < v) p = p shl 1
            return p
        }
    }
}
