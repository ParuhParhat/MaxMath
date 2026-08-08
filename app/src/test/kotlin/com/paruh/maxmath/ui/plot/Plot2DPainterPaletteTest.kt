package com.paruh.maxmath.ui.plot

import android.graphics.Color as AndroidColor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.paruh.maxmath.ui.theme.PlotPalette
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 钉住「导出的 PNG 恒为浅色」这个决定。
 *
 * 保存/分享出去的图会进相册、会发到聊天和文档里，深色底板在那些场景看起来
 * 像渲染出错；而另一条 2D 保存路径直接复制引擎产出的白底 matplotlib PNG，
 * 实时路径若跟随主题，同一个「保存 PNG」会因为用户有没有拖动过而给出两种
 * 观感完全不同的文件。有人以后想把默认值改成跟随主题，这条会先亮红灯。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class Plot2DPainterPaletteTest {

    private val range = PlotRange(-2.0, 2.0, -2.0, 2.0)

    /** 采样点避开边框、网格线与坐标轴。 */
    private fun backgroundLuminance(argb: Int): Double {
        val r = AndroidColor.red(argb) / 255.0
        val g = AndroidColor.green(argb) / 255.0
        val b = AndroidColor.blue(argb) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    @Test
    fun exportDefaultsToLightRegardlessOfTheme() {
        val bitmap = Plot2DPainter.renderToBitmap(
            width = 64,
            height = 64,
            range = range,
            expressions = emptyList(),
            annotations = null,
        )
        val lum = backgroundLuminance(bitmap.getPixel(3, 3))
        assertTrue("导出图底色应为浅色，实测亮度 $lum", lum > 0.8)
    }

    @Test
    fun darkPaletteIsHonouredWhenExplicitlyRequested() {
        // 屏幕上的实时画布走的就是这条路径，深色主题必须真的画成深色。
        val bitmap = Plot2DPainter.renderToBitmap(
            width = 64,
            height = 64,
            range = range,
            expressions = emptyList(),
            annotations = null,
            palette = PlotPalette.Dark,
        )
        val lum = backgroundLuminance(bitmap.getPixel(3, 3))
        assertTrue("深色配色下底色应为深色，实测亮度 $lum", lum < 0.2)
    }

    @Test
    fun paletteSwitchingIsNotSticky() {
        // applyPalette 用引用相等做门禁，切回来必须真的切回来，
        // 否则深色渲染一次之后导出就永久变深了。
        Plot2DPainter.renderToBitmap(64, 64, range, emptyList(), null, palette = PlotPalette.Dark)
        val backToLight = Plot2DPainter.renderToBitmap(64, 64, range, emptyList(), null)
        assertTrue(backgroundLuminance(backToLight.getPixel(3, 3)) > 0.8)
    }
}
