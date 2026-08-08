package com.paruh.maxmath.ui.plot.gl

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.paruh.maxmath.ui.plot.PlotRange
import com.paruh.maxmath.ui.theme.GlPalette
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.atan
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class GlPlotKind { SURFACE, CONTOUR }

/** 每帧可变的视图状态；由手势更新，GL 线程每帧读取。 */
data class GlViewState(
    val kind: GlPlotKind = GlPlotKind.SURFACE,
    val azimuthDeg: Float = 60f,
    val elevationDeg: Float = 30f,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
)

/**
 * OpenGL ES 2.0 渲染器：绘制 3D 曲面（逐顶点光照）与等高线热力图
 * （等值线覆盖）。渲染只在手势状态/网格变化时触发（RENDERMODE_WHEN_DIRTY）。
 *
 * 手势期间每一帧都会走一遍这里，所以 [onDrawFrame] 这条路径上**不分配**：
 * 所有矩阵都是构造一次的字段，逐帧原地重写（见 [Mat4]）。相机（旋转、视图、
 * 投影）每帧只算一次，曲面与坐标轴共用——原先两边各算一遍，且各自读一次
 * [state]，手势正好落在两者之间时还会画出网格与坐标轴对不上的一帧。
 */
internal class PlotGlRenderer : GLSurfaceView.Renderer {

    @Volatile
    var state: GlViewState = GlViewState()

    /**
     * 跟随主题的配色。与 [state] 同样是 UI 线程写、GL 线程每帧读：
     * FloatArray 的**内容**本身不是天然安全发布的，但 volatile 写
     * [GlPalette] 引用建立了 happens-before 边，而这些数组构造后绝不修改。
     */
    @Volatile
    var palette: GlPalette = GlPalette.Light

    /**
     * 截图期间的临时覆盖。导出的 PNG 恒为浅色，理由同
     * [com.paruh.maxmath.ui.plot.Plot2DPainter.renderToBitmap]：否则深色模式下
     * readPixels 会抓到深色帧缓冲，而 2D 那条路径仍然产出白底，同一个
     * 「保存 PNG」会给出两种观感完全不同的文件。
     */
    @Volatile
    var paletteOverride: GlPalette? = null

    private var program = 0
    private var axesProgram = 0
    private var mesh: GlMesh? = null
    private var range: PlotRange? = null
    private var width = 1
    private var height = 1

    private var positionBuf = 0
    private var normalBuf = 0
    private var colorBuf = 0
    private var indexBuf = 0
    private var contourBuf = 0
    private var contourSize = 0

    /**
     * 标签字号（像素）。由 [com.paruh.maxmath.ui.plot.gl.PlotGlController] 按
     * 屏幕密度推下来；变了就要重建图集与标签顶点，因为字形度量变了。
     */
    @Volatile
    var labelTextPx: Float = DEFAULT_LABEL_PX

    private var axisXBuf = 0
    private var axisYBuf = 0
    private var axisZBuf = 0
    private var frameBuf = 0
    private var axisXCount = 0
    private var axisYCount = 0
    private var axisZCount = 0
    private var frameCount = 0

    private var labelBuf = 0
    private var labelVertexCount = 0
    private var atlas: GlyphAtlas? = null

    /** 图集当前是按哪个字号建的；-1 表示还没建过（见 [ensureAtlas]）。 */
    private var atlasTextPx = -1f

    /** 坐标轴几何随网格、范围与模式变化，任一变了就重建。 */
    private var axesKind: GlPlotKind? = null
    private var axesDirty = true

    private var captureCallback: ((Bitmap) -> Unit)? = null

    private val positionAttr = intArrayOf(0)
    private val normalAttr = intArrayOf(0)
    private val colorAttr = intArrayOf(0)
    private val mvpUniform = intArrayOf(0)
    private val normalUniform = intArrayOf(0)
    private val lightUniform = intArrayOf(0)
    private val shadedUniform = intArrayOf(0)
    private val colorUniform = intArrayOf(0)
    // axesProgram 的位置同样在链接后缓存：原先每帧都对它做一次
    // glGetUniformLocation/glGetAttribLocation，那是同步的驱动查询。
    private val axesMvpUniform = intArrayOf(0)
    private val axesPosAttr = intArrayOf(0)
    private var labelProgram = 0
    private val labelAnchorAttr = intArrayOf(0)
    private val labelOffsetAttr = intArrayOf(0)
    private val labelUvAttr = intArrayOf(0)
    private val labelMvpUniform = intArrayOf(0)
    private val labelViewportUniform = intArrayOf(0)
    private val labelColorUniform = intArrayOf(0)
    private val labelTexUniform = intArrayOf(0)

    // 逐帧复用的矩阵，只属于 GL 线程。
    private val rotYM = Mat4.identity()
    private val rotXM = Mat4.identity()
    private val rotM = Mat4.identity()
    private val viewM = Mat4.identity()
    private val projM = Mat4.identity()
    private val modelM = Mat4.identity()
    private val mvpM = Mat4.identity()
    private val normalizeM = Mat4.identity()
    private val normalMat = FloatArray(9)
    private val deleteIds = IntArray(5)

    /** [projM] 只跟 kind 与宽高比有关，变了才重算。 */
    private var projKind: GlPlotKind? = null
    private var projWidth = 0
    private var projHeight = 0

    /**
     * 曲面的视场角随 zoom 变，投影矩阵因此也要跟着重算。
     * 忘了把 zoom 放进缓存键的话，捏合会完全没有反应。
     */
    private var projZoom = 0f

    override fun onSurfaceCreated(
        unused: javax.microedition.khronos.opengles.GL10?,
        config: javax.microedition.khronos.egl.EGLConfig?,
    ) {
        // glClearColor 挪到 onDrawFrame：底色要跟随主题，而 onSurfaceCreated
        // 只在上下文创建时跑一次。
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        // 混合方程一次设好，但**不**在这里开启：唯一需要它的是等高线热力图
        // （非有限单元的 alpha 为 0），曲面与所有线条的 alpha 恒为 1，
        // 全程开着只是让整屏不透明像素白白走一遍混合。见 drawMesh。
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        axesProgram = compileProgram(AXES_VERTEX_SHADER, AXES_FRAGMENT_SHADER)
        if (program != 0) {
            positionAttr[0] = GLES20.glGetAttribLocation(program, "aPos")
            normalAttr[0] = GLES20.glGetAttribLocation(program, "aNormal")
            colorAttr[0] = GLES20.glGetAttribLocation(program, "aColor")
            mvpUniform[0] = GLES20.glGetUniformLocation(program, "uMvp")
            normalUniform[0] = GLES20.glGetUniformLocation(program, "uNormalMat")
            lightUniform[0] = GLES20.glGetUniformLocation(program, "uLightDir")
            shadedUniform[0] = GLES20.glGetUniformLocation(program, "uShaded")
        }
        if (axesProgram != 0) {
            colorUniform[0] = GLES20.glGetUniformLocation(axesProgram, "uColor")
            axesMvpUniform[0] = GLES20.glGetUniformLocation(axesProgram, "uMvp")
            axesPosAttr[0] = GLES20.glGetAttribLocation(axesProgram, "aPos")
        }
        labelProgram = compileProgram(LABEL_VERTEX_SHADER, LABEL_FRAGMENT_SHADER)
        if (labelProgram != 0) {
            labelAnchorAttr[0] = GLES20.glGetAttribLocation(labelProgram, "aAnchor")
            labelOffsetAttr[0] = GLES20.glGetAttribLocation(labelProgram, "aOffset")
            labelUvAttr[0] = GLES20.glGetAttribLocation(labelProgram, "aUv")
            labelMvpUniform[0] = GLES20.glGetUniformLocation(labelProgram, "uMvp")
            labelViewportUniform[0] = GLES20.glGetUniformLocation(labelProgram, "uViewport")
            labelColorUniform[0] = GLES20.glGetUniformLocation(labelProgram, "uColor")
            labelTexUniform[0] = GLES20.glGetUniformLocation(labelProgram, "uTex")
        }
        // 上下文重建后纹理与缓冲名全部作废。这里**只清账、不删除**：
        // 旧名字在新上下文里可能已经被重新分配出去，对它调 glDelete*
        // 会删掉刚建好的别人的对象。同理 atlas 直接丢弃而不 release。
        atlas = null
        atlasTextPx = -1f
        forgetAxisBuffers()
        axesDirty = true
        uploadMesh(mesh, range)
    }

    override fun onSurfaceChanged(
        unused: javax.microedition.khronos.opengles.GL10?,
        w: Int,
        h: Int,
    ) {
        width = w.coerceAtLeast(1)
        height = h.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(unused: javax.microedition.khronos.opengles.GL10?) {
        // 每帧各读一次 volatile：曲面与覆盖层必须看到同一个状态。
        val p = paletteOverride ?: palette
        val current = state
        val bg = p.background
        GLES20.glClearColor(bg[0], bg[1], bg[2], bg[3])
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        ensureAtlas()
        ensureAxes(current.kind)
        updateCamera(current)
        drawMesh(current)
        drawOverlays(current, p)
        drawLabels(current, p)
        captureCallback?.let { cb ->
            captureCallback = null
            cb(readPixels())
        }
    }

    /** 必须在 GL 线程调用。 */
    fun uploadMesh(newMesh: GlMesh?, newRange: PlotRange?) {
        mesh = newMesh
        range = newRange
        // 坐标轴刻度是按数据范围算的，网格换了就得跟着换。
        axesDirty = true
        deleteBuffers()
        if (newMesh == null || newRange == null) return
        positionBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.positions)
        normalBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.normals)
        colorBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.colors)
        indexBuf = createElementBuffer(newMesh.indices)
        contourBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, newMesh.contourLines)
        contourSize = newMesh.contourLines.size / 3
    }

    /** 必须在 GL 线程调用。 */
    fun requestCapture(callback: (Bitmap) -> Unit) {
        captureCallback = callback
    }

    /**
     * 字号变了就重建图集：字形度量变了，标签顶点也得跟着重算。
     *
     * 门禁只看字号、不看 [atlas] 是否为 null：纹理创建失败时 atlas 就是 null，
     * 拿它当条件会让每一帧都重新画一张位图再失败一次。失败就是失败，
     * 这个字号下不再重试，标签静默缺席。
     */
    private fun ensureAtlas() {
        val wanted = labelTextPx
        if (wanted == atlasTextPx) return
        atlas?.release()
        atlas = GlyphAtlas.create(wanted)
        atlasTextPx = wanted
        axesDirty = true
    }

    /**
     * 重建坐标轴与标签的缓冲。只在网格/范围/模式/字号变化时跑——
     * [PlotGlAxes.build] 会分配，绝不能进逐帧路径。
     */
    private fun ensureAxes(kind: GlPlotKind) {
        if (!axesDirty && kind == axesKind) return
        axesDirty = false
        axesKind = kind
        deleteAxisBuffers()

        val current = mesh ?: return
        val currentRange = range ?: return
        val axes = PlotGlAxes.build(currentRange, current.zMin, current.zMax, kind)
        axisXBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, axes.axisX)
        axisYBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, axes.axisY)
        axisZBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, axes.axisZ)
        frameBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, axes.frame)
        axisXCount = axes.axisX.size / 3
        axisYCount = axes.axisY.size / 3
        axisZCount = axes.axisZ.size / 3
        frameCount = axes.frame.size / 3

        val glyphs = atlas
        if (glyphs != null) {
            val vertices = glyphs.metrics.buildVertices(axes.labels)
            labelBuf = createBuffer(GLES20.GL_ARRAY_BUFFER, vertices)
            labelVertexCount = vertices.size / GlyphMetrics.FLOATS_PER_VERTEX
        }
    }

    /** 相机每帧只算一次，[drawMesh]、[drawOverlays] 与 [drawLabels] 共用结果。 */
    private fun updateCamera(s: GlViewState) {
        val kind = s.kind
        // 等高线是正交投影，与 zoom 无关：键里固定填 1，免得捏合时白重算。
        val zoomKey = if (kind == GlPlotKind.SURFACE) s.zoom.coerceAtLeast(MIN_PROJECTION_ZOOM) else 1f
        if (kind != projKind || width != projWidth || height != projHeight || zoomKey != projZoom) {
            val aspect = width.toFloat() / height
            if (kind == GlPlotKind.SURFACE) {
                // 缩放靠收窄视场：tan(fov'/2) = tan(fov/2)/zoom，
                // 屏幕上的放大倍率因此与 zoom 严格成正比。
                val halfFov = atan(tan(FOV_RADIANS / 2f) / zoomKey)
                projM.setPerspective(halfFov * 2f, aspect, NEAR_PLANE, FAR_PLANE)
            } else {
                projM.setOrtho(-aspect, aspect, -1f, 1f, -1f, 1f)
            }
            projKind = kind
            projWidth = width
            projHeight = height
            projZoom = zoomKey
        }
        if (kind == GlPlotKind.SURFACE) {
            rotYM.setRotationY(Math.toRadians(s.azimuthDeg.toDouble()).toFloat())
            rotXM.setRotationX(Math.toRadians(s.elevationDeg.toDouble()).toFloat())
            // 相机不动。推近相机来缩放会让盒子最近的角穿过近平面被切掉。
            viewM.setLookAt(0f, 0f, EYE_DISTANCE, 0f, 0f, 0f, 0f, 1f, 0f)
        } else {
            viewM.setIdentity()
        }
    }

    private fun drawMesh(s: GlViewState) {
        val current = mesh ?: return
        val currentRange = range ?: return
        if (program == 0 || positionBuf == 0 || current.indices.isEmpty()) return

        val shaded = s.kind == GlPlotKind.SURFACE
        if (shaded) {
            PlotGlModels.surfaceNormalizeInto(normalizeM, currentRange, current.zMin, current.zMax)
            // 没有 scale(zoom)：曲面的缩放由视场角承担，见 updateCamera。
            modelM.setIdentity()
                .translate(s.panX, s.panY, 0f)
                .multiply(rotYM)
                .multiply(rotXM)
                .multiply(normalizeM)
        } else {
            PlotGlModels.contourLineModelInto(modelM, s, currentRange)
        }

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(mvpUniform[0], 1, false, mvp(modelM), 0)
        // 法线矩阵 = (R * S)^(-T) = R * S^(-1)：每列（即 S^(-1) 的第 j 个对角元）
        // 修正非均匀归一化缩放（2/ex、2/ey、2/ez），否则光照会偏斜。
        if (shaded) {
            val ex = (currentRange.xMax - currentRange.xMin).toFloat().coerceAtLeast(1e-6f)
            val ey = (currentRange.yMax - currentRange.yMin).toFloat().coerceAtLeast(1e-6f)
            val ez = (current.zMax - current.zMin).coerceAtLeast(1e-6f)
            rotM.set(rotYM).multiply(rotXM)
            Mat4.normalMatrixInto(normalMat, rotM, ex / 2f, ey / 2f, ez / 2f)
            GLES20.glUniformMatrix3fv(normalUniform[0], 1, false, normalMat, 0)
        } else {
            GLES20.glUniformMatrix3fv(normalUniform[0], 1, false, IDENTITY_MAT3, 0)
        }
        GLES20.glUniform3fv(lightUniform[0], 1, LIGHT_DIR, 0)
        GLES20.glUniform1i(shadedUniform[0], if (shaded) 1 else 0)

        GLES20.glEnableVertexAttribArray(positionAttr[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, positionBuf)
        GLES20.glVertexAttribPointer(positionAttr[0], 3, GLES20.GL_FLOAT, false, 0, 0)
        if (shaded) {
            GLES20.glEnableVertexAttribArray(normalAttr[0])
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, normalBuf)
            GLES20.glVertexAttribPointer(normalAttr[0], 3, GLES20.GL_FLOAT, false, 0, 0)
        }
        GLES20.glEnableVertexAttribArray(colorAttr[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, colorBuf)
        GLES20.glVertexAttribPointer(colorAttr[0], 4, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, indexBuf)
        // 唯一用得上混合的地方：等高线热力图靠 alpha=0 挖出非有限区域的洞。
        // 曲面顶点 alpha 恒为 1，开混合只会白白多一遍逐像素读改写。
        if (!shaded) GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, current.indices.size, GLES20.GL_UNSIGNED_SHORT, 0)
        if (!shaded) GLES20.glDisable(GLES20.GL_BLEND)

        GLES20.glDisableVertexAttribArray(positionAttr[0])
        GLES20.glDisableVertexAttribArray(normalAttr[0])
        GLES20.glDisableVertexAttribArray(colorAttr[0])
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun drawOverlays(s: GlViewState, palette: GlPalette) {
        if (axesProgram == 0) return
        GLES20.glUseProgram(axesProgram)
        val mvpLoc = axesMvpUniform[0]
        val posLoc = axesPosAttr[0]
        GLES20.glEnableVertexAttribArray(posLoc)

        if (s.kind == GlPlotKind.SURFACE) {
            overlayModelInto(modelM, s)
            GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvp(modelM), 0)
            // 包围盒与刻度短线先画：它们是数据边界的参照，被曲面遮住才合理。
            drawLines(posLoc, colorUniform[0], frameBuf, frameCount, palette.frame)
            drawLines(posLoc, colorUniform[0], axisXBuf, axisXCount, palette.axisX)
            drawLines(posLoc, colorUniform[0], axisYBuf, axisYCount, palette.axisY)
            drawLines(posLoc, colorUniform[0], axisZBuf, axisZCount, palette.axisZ)
        } else {
            val currentRange = range
            if (currentRange != null) {
                // 热力图与等值线/边框都在 z=0：开启深度测试时后画的线会被
                // 同一深度的热力图遮挡，因此画线前临时关闭深度测试。
                GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                // 边框与刻度顶点已是归一化 [-1,1] 坐标，只应用 pan/zoom；
                // 等值线顶点是数据坐标，需要先归一化，两者不能共用一个模型。
                PlotGlModels.contourFrameModelInto(modelM, s)
                GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvp(modelM), 0)
                drawLines(posLoc, colorUniform[0], frameBuf, frameCount, palette.frame)
                drawLines(posLoc, colorUniform[0], axisXBuf, axisXCount, palette.axisX)
                drawLines(posLoc, colorUniform[0], axisYBuf, axisYCount, palette.axisY)
                if (contourBuf != 0 && contourSize > 0) {
                    PlotGlModels.contourLineModelInto(modelM, s, currentRange)
                    GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvp(modelM), 0)
                    drawLines(posLoc, colorUniform[0], contourBuf, contourSize, palette.contour)
                }
                GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            }
        }

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    /**
     * 覆盖层的模型矩阵：与曲面同样的 pan/旋转，但**不含**归一化那一步。
     * 坐标轴顶点本来就在归一化空间里（[PlotGlAxes]），再归一化一次就错了。
     *
     * 同样没有 scale(zoom)——必须与 [drawMesh] 的曲面模型保持一致，
     * 否则包围盒会和它框住的曲面分家。
     */
    private fun overlayModelInto(dest: Mat4, s: GlViewState): Mat4 =
        dest.setIdentity()
            .translate(s.panX, s.panY, 0f)
            .multiply(rotYM)
            .multiply(rotXM)

    /**
     * 刻度数值与轴名。最后画且关掉深度测试：标签是读数用的，
     * 被曲面挡住就失去了意义。
     */
    private fun drawLabels(s: GlViewState, palette: GlPalette) {
        val glyphs = atlas ?: return
        if (labelProgram == 0 || labelBuf == 0 || labelVertexCount == 0) return
        if (s.kind == GlPlotKind.SURFACE) {
            overlayModelInto(modelM, s)
        } else {
            PlotGlModels.contourFrameModelInto(modelM, s)
        }

        GLES20.glUseProgram(labelProgram)
        GLES20.glUniformMatrix4fv(labelMvpUniform[0], 1, false, mvp(modelM), 0)
        GLES20.glUniform2f(labelViewportUniform[0], width.toFloat(), height.toFloat())
        GLES20.glUniform4fv(labelColorUniform[0], 1, palette.label, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glyphs.texture)
        GLES20.glUniform1i(labelTexUniform[0], 0)

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, labelBuf)
        val stride = GlyphMetrics.FLOATS_PER_VERTEX * 4
        GLES20.glEnableVertexAttribArray(labelAnchorAttr[0])
        GLES20.glVertexAttribPointer(labelAnchorAttr[0], 3, GLES20.GL_FLOAT, false, stride, 0)
        GLES20.glEnableVertexAttribArray(labelOffsetAttr[0])
        GLES20.glVertexAttribPointer(labelOffsetAttr[0], 2, GLES20.GL_FLOAT, false, stride, 3 * 4)
        GLES20.glEnableVertexAttribArray(labelUvAttr[0])
        GLES20.glVertexAttribPointer(labelUvAttr[0], 2, GLES20.GL_FLOAT, false, stride, 5 * 4)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, labelVertexCount)
        GLES20.glDisableVertexAttribArray(labelAnchorAttr[0])
        GLES20.glDisableVertexAttribArray(labelOffsetAttr[0])
        GLES20.glDisableVertexAttribArray(labelUvAttr[0])
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    /** proj * view * model，写进复用的 [mvpM] 并返回它的后备数组。 */
    private fun mvp(model: Mat4): FloatArray = mvpM.set(projM).multiply(viewM).multiply(model).m

    private fun drawLines(posLoc: Int, colorLoc: Int, buffer: Int, count: Int, color: FloatArray) {
        if (buffer == 0 || count <= 0) return
        GLES20.glUniform4fv(colorLoc, 1, color, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        GLES20.glVertexAttribPointer(posLoc, 3, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, count)
    }

    /**
     * GL 的原点在左下、Bitmap 在左上，所以要上下对翻，同时把 RGBA 转成 ARGB。
     * 原地对调行即可，不必另开一个同样大的目标数组——1080p 下那是白白多出的
     * 8 MB 瞬时分配，而且发生在 GL 线程上。
     */
    private fun readPixels(): Bitmap {
        val bytes = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bytes)
        val pixels = IntArray(width * height)
        bytes.asIntBuffer().get(pixels)
        var top = 0
        var bottom = height - 1
        while (top < bottom) {
            val topRow = top * width
            val bottomRow = bottom * width
            for (col in 0 until width) {
                val t = pixels[topRow + col]
                pixels[topRow + col] = rgbaToArgb(pixels[bottomRow + col])
                pixels[bottomRow + col] = rgbaToArgb(t)
            }
            top++
            bottom--
        }
        if (top == bottom) {
            // 高度为奇数时的中间行：只换字节序，不换位置。
            val middle = top * width
            for (col in 0 until width) {
                pixels[middle + col] = rgbaToArgb(pixels[middle + col])
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun rgbaToArgb(v: Int): Int {
        val r = v and 0xFF
        val g = (v shr 8) and 0xFF
        val b = (v shr 16) and 0xFF
        val a = (v shr 24) and 0xFF
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 收集非 0 的缓冲 id 到复用的 [deleteIds]，原实现每次都要 filter 出一个装箱 List。 */
    private fun collectBuffer(count: Int, buffer: Int): Int {
        if (buffer == 0) return count
        deleteIds[count] = buffer
        return count + 1
    }

    /** 坐标轴与标签的缓冲；随范围/模式/字号重建，与网格缓冲各管各的。 */
    private fun deleteAxisBuffers() {
        var n = 0
        n = collectBuffer(n, axisXBuf)
        n = collectBuffer(n, axisYBuf)
        n = collectBuffer(n, axisZBuf)
        n = collectBuffer(n, frameBuf)
        n = collectBuffer(n, labelBuf)
        if (n > 0) {
            GLES20.glDeleteBuffers(n, deleteIds, 0)
        }
        forgetAxisBuffers()
    }

    /** 只把 id 归零，不碰 GL。上下文重建后旧名字已不属于我们，见 onSurfaceCreated。 */
    private fun forgetAxisBuffers() {
        axisXBuf = 0
        axisYBuf = 0
        axisZBuf = 0
        frameBuf = 0
        labelBuf = 0
        axisXCount = 0
        axisYCount = 0
        axisZCount = 0
        frameCount = 0
        labelVertexCount = 0
    }

    private fun deleteBuffers() {
        var n = 0
        n = collectBuffer(n, positionBuf)
        n = collectBuffer(n, normalBuf)
        n = collectBuffer(n, colorBuf)
        n = collectBuffer(n, indexBuf)
        n = collectBuffer(n, contourBuf)
        if (n > 0) {
            GLES20.glDeleteBuffers(n, deleteIds, 0)
        }
        positionBuf = 0
        normalBuf = 0
        colorBuf = 0
        indexBuf = 0
        contourBuf = 0
        contourSize = 0
    }

    private fun createBuffer(target: Int, data: FloatArray): Int {
        if (data.isEmpty()) return 0
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder())
        buf.asFloatBuffer().put(data)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(target, ids[0])
        GLES20.glBufferData(target, buf.capacity(), buf, GLES20.GL_STATIC_DRAW)
        return ids[0]
    }

    private fun createElementBuffer(data: IntArray): Int {
        if (data.isEmpty()) return 0
        require(data.all { it in 0..0xFFFF }) { "GL ES 2.0 索引必须能用 unsigned short 表示" }
        val shorts = ShortArray(data.size) { data[it].toShort() }
        val buf = ByteBuffer.allocateDirect(shorts.size * 2).order(ByteOrder.nativeOrder())
        buf.asShortBuffer().put(shorts)
        buf.position(0)
        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[0])
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, buf.capacity(), buf, GLES20.GL_STATIC_DRAW)
        return ids[0]
    }

    private fun compileProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc) ?: return 0
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc) ?: return 0
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e("MaximaEngine", "GL program link failed: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, source: String): Int? {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e("MaximaEngine", "GL shader compile failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return null
        }
        return shader
    }

    companion object {

        /**
         * 光照方向是常量，不必每帧重新构造数组。
         * 线条颜色已挪进 [GlPalette]（同样是构造一次的常量数组）。
         */
        private val LIGHT_DIR = normalize(floatArrayOf(0.4f, 0.7f, 0.8f))
        private val IDENTITY_MAT3 = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        private val FOV_RADIANS = Math.toRadians(45.0).toFloat()

        /** 只是防止除零，不是手势的缩放下限——那个在 GlGestureMath 里。 */
        private const val MIN_PROJECTION_ZOOM = 0.05f

        /**
         * 归一化空间里坐标轴几何到原点的最大距离：包围盒的角是 √3≈1.732，
         * 但刻度短线、数值标签和轴名都画在盒外，最远的是 z 轴名的锚点
         * （约 2.028）。取 2.05 留一点余量。
         *
         * [PlotGlAxesTest] 会断言 [PlotGlAxes] 生成的每个顶点和标签锚点
         * 都在这个半径内——这个常量是相机参数的依据，不能靠手算维持。
         */
        const val CONTENT_RADIUS = 2.05f

        /**
         * 相机到原点的距离。**不随 zoom 变**。
         *
         * 原来是 `EYE_DISTANCE / zoom`，同时模型又乘了一遍 `scale(zoom)`：
         * 缩放被应用了两次（捏合 2 倍实际放大 4 倍），而且相机推近到 zoom≈1.7
         * 时盒子最近的角就穿过近平面被切开了——曲面被切不容易看出来，
         * 一条直棱被切非常显眼。现在缩放只由视场角承担，相机固定不动，
         * 任何缩放级别都不可能切到几何。
         *
         * 半径 R 的球完整落在**竖直**视场里的条件是 d ≥ R/sin(fov/2)。
         * 竖屏时宽高比小于 1、水平视场比竖直窄，角上的标签仍可能出屏——
         * 那要靠调小 PlotGlAxes 的间距或按宽高比退相机，不在本次改动内。
         */
        private val EYE_DISTANCE = CONTENT_RADIUS / sin(FOV_RADIANS / 2f)

        /**
         * 近远平面贴着内容取，而不是 0.1..100，深度精度好得多。
         *
         * 留一成余量：正好取 EYE±R 的话，半径 R 上的点就压在平面上，
         * 舍入到哪一侧全看运气。3.10..7.61 相比 0.1..100 依然是巨大的收窄。
         */
        private const val DEPTH_MARGIN = 1.1f
        private val NEAR_PLANE = EYE_DISTANCE - CONTENT_RADIUS * DEPTH_MARGIN
        private val FAR_PLANE = EYE_DISTANCE + CONTENT_RADIUS * DEPTH_MARGIN

        private fun normalize(v: FloatArray): FloatArray {
            val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
            return if (len == 0f) {
                floatArrayOf(0f, 0f, 1f)
            } else {
                floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
            }
        }

        private const val VERTEX_SHADER = """
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec4 aColor;
            uniform mat4 uMvp;
            uniform mat3 uNormalMat;
            varying vec3 vNormal;
            varying vec4 vColor;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
                // 这里不归一化：插值本来就会破坏单位长度，片元里还得再来一次。
                vNormal = uNormalMat * aNormal;
                vColor = aColor;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec3 vNormal;
            varying vec4 vColor;
            uniform vec3 uLightDir;
            uniform int uShaded;
            void main() {
                // uShaded 是 uniform，写成真正的分支，等高线那条路径
                // （整屏热力图 + 4x MSAA，最吃填充率的一处）就完全不必算光照。
                if (uShaded == 1) {
                    // uLightDir 在 CPU 侧已归一化，见 LIGHT_DIR。
                    float diff = max(dot(normalize(vNormal), uLightDir), 0.0);
                    gl_FragColor = vec4(vColor.rgb * (0.35 + 0.65 * diff), vColor.a);
                } else {
                    gl_FragColor = vColor;
                }
            }
        """

        private const val AXES_VERTEX_SHADER = """
            attribute vec3 aPos;
            uniform mat4 uMvp;
            void main() {
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
        """

        private const val AXES_FRAGMENT_SHADER = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """

        /**
         * 标签着色器。锚点先按 MVP 投影，再在裁剪空间里按**像素**偏移平移：
         * 偏移乘上 clip.w 抵消随后的透视除法，于是标签始终正对屏幕、
         * 字号恒定，不会随着盒子转到远处而缩小成一团。
         */
        private const val LABEL_VERTEX_SHADER = """
            attribute vec3 aAnchor;
            attribute vec2 aOffset;
            attribute vec2 aUv;
            uniform mat4 uMvp;
            uniform vec2 uViewport;
            varying vec2 vUv;
            void main() {
                vec4 clip = uMvp * vec4(aAnchor, 1.0);
                if (clip.w <= 0.0) {
                    // 锚点在相机背后：丢到裁剪体外。否则透视除法会把它
                    // 翻到屏幕正面，画出一串鬼影数字。
                    gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
                } else {
                    clip.xy += aOffset / uViewport * 2.0 * clip.w;
                    gl_Position = clip;
                }
                vUv = aUv;
            }
        """

        private const val LABEL_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vUv;
            uniform sampler2D uTex;
            uniform vec4 uColor;
            void main() {
                // 图集只有 alpha 有意义，颜色跟主题走。
                gl_FragColor = vec4(uColor.rgb, uColor.a * texture2D(uTex, vUv).a);
            }
        """

        /** 密度未知时的标签字号；实际值由控制器按屏幕密度推下来。 */
        const val DEFAULT_LABEL_PX = 28f
    }
}
