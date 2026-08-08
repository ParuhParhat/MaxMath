package com.paruh.maxmath.ui.plot.gl

import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.theme.GlPalette
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/**
 * 3D/等高线的 GL 视图控制器：负责把网格与手势状态推给渲染器，
 * 并提供当前帧截图（保存 PNG 用）。所有 GL 调用都经 queueEvent 在 GL 线程执行。
 */
class PlotGlController {

    private var view: GLSurfaceView? = null
    private val renderer = PlotGlRenderer()

    @Volatile
    private var mesh: GlMesh? = null

    @Volatile
    private var range: PlotRange? = null

    fun attach(glView: GLSurfaceView) {
        view = glView
        glView.setEGLContextClientVersion(2)
        glView.setEGLConfigChooser(MultisampleConfigChooser(glView.context.getString(R.string.error_gl_config)))
        glView.setRenderer(renderer)
        glView.preserveEGLContextOnPause = true
        glView.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    fun setMesh(mesh: GlMesh?, range: PlotRange?) {
        this.mesh = mesh
        this.range = range
        refresh()
    }

    /** 在 GL 线程重放当前网格并请求渲染（视图刚创建/恢复后调用）。 */
    fun refresh() {
        val glView = view ?: return
        val currentMesh = mesh
        val currentRange = range
        glView.queueEvent {
            renderer.uploadMesh(currentMesh, currentRange)
            glView.requestRender()
        }
    }

    fun setState(state: GlViewState) {
        renderer.state = state
        requestRender()
    }

    fun setPalette(palette: GlPalette) {
        renderer.palette = palette
        requestRender()
    }

    /**
     * 坐标轴数值标签的字号（像素）。渲染器不认识屏幕密度，只能由界面层
     * 把 sp 换算好推下来；变了会触发字形图集与标签顶点重建。
     */
    fun setLabelTextSize(px: Float) {
        renderer.labelTextPx = px
        requestRender()
    }

    /**
     * 异步截取当前 GL 帧（回调在 GL 线程）。
     *
     * 截图前临时切成浅色配色，回调后立即还原并重绘：导出的 PNG 与 2D 那条
     * 路径保持一致，都是浅色底；屏幕上的深色视图在下一帧就恢复。
     */
    fun capture(onBitmap: (Bitmap) -> Unit) {
        val glView = view ?: return
        glView.queueEvent {
            renderer.paletteOverride = GlPalette.Light
            renderer.requestCapture { bitmap ->
                renderer.paletteOverride = null
                onBitmap(bitmap)
                glView.requestRender()
            }
            glView.requestRender()
        }
    }

    private fun requestRender() {
        view?.requestRender()
    }
}

@Composable
fun PlotGlSurface(
    controller: PlotGlController,
    modifier: Modifier = Modifier,
    palette: GlPalette = GlPalette.Light,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = remember { GLSurfaceView(context).apply { controller.attach(this) } }
    // 与 2D 画布的刻度标签同一个字号（Plot2DPainter 用 10.sp）。
    val labelPx = with(density) { 10.sp.toPx() }
    LaunchedEffect(view) {
        view.onResume()
        controller.refresh()
    }
    LaunchedEffect(labelPx) {
        controller.setLabelTextSize(labelPx)
    }
    // 首次组合时也会触发：这个 Surface 只在 glMesh 就绪后才进入组合树，
    // 所以配色必须在这里推一次，不能只靠后续的主题切换。
    LaunchedEffect(palette) {
        controller.setPalette(palette)
    }
    DisposableEffect(view) {
        onDispose { view.onPause() }
    }
    AndroidView(factory = { view }, modifier = modifier)
}

/** 优先申请 4x MSAA，失败时退回无 MSAA 的普通配置。 */
private class MultisampleConfigChooser(
    private val failMessage: String,
) : GLSurfaceView.EGLConfigChooser {

    companion object {
        private const val EGL_OPENGL_ES2_BIT = 4
    }

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        val numConfigs = IntArray(1)
        val configs = arrayOfNulls<EGLConfig>(1)
        val msaaAttrs = intArrayOf(
            EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 16,
            EGL10.EGL_SAMPLE_BUFFERS, 1,
            EGL10.EGL_SAMPLES, 4,
            EGL10.EGL_NONE,
        )
        if (egl.eglChooseConfig(display, msaaAttrs, configs, 1, numConfigs) && numConfigs[0] >= 1) {
            return configs[0]!!
        }
        val plainAttrs = intArrayOf(
            EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL10.EGL_RED_SIZE, 8,
            EGL10.EGL_GREEN_SIZE, 8,
            EGL10.EGL_BLUE_SIZE, 8,
            EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 16,
            EGL10.EGL_NONE,
        )
        check(egl.eglChooseConfig(display, plainAttrs, configs, 1, numConfigs) && numConfigs[0] >= 1) {
            failMessage
        }
        return configs[0]!!
    }
}
