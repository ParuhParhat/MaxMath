package com.paruh.maxmath.ui.plot.gl

import com.paruh.maxmath.ui.plot.PlotRange

/**
 * 各类几何的模型矩阵。
 *
 * 从 [PlotGlRenderer] 里拆出来：这些是纯 [Mat4] 运算，一句 GL 调用都没有，
 * 原先挂在渲染器的伴生对象上只是为了让单测够得着。渲染器那个文件已经同时管着
 * 着色器、相机、三条绘制路径、图集与缓冲区生命周期，把能独立测的部分留在里面
 * 只会让它更难拆。
 *
 * 每个矩阵都有一个分配版和一个原地版：渲染器逐帧调用原地版复用同一块
 * [Mat4]（GL 线程上一次 GC 就是一帧掉帧），分配版转调原地版，
 * 于是测试测到的始终是渲染时真正跑的那份实现。
 */
internal object PlotGlModels {

    /**
     * 曲面网格归一化：数据坐标 → [-1,1]^3，中心平移到原点。
     * 必须先平移再缩放（S*T），否则中心不会落在原点。
     */
    fun surfaceNormalize(range: PlotRange, zMin: Float, zMax: Float): Mat4 =
        surfaceNormalizeInto(Mat4.identity(), range, zMin, zMax)

    /** [surfaceNormalize] 的原地版本：渲染器逐帧复用同一个 [dest]。 */
    fun surfaceNormalizeInto(dest: Mat4, range: PlotRange, zMin: Float, zMax: Float): Mat4 {
        val ex = (range.xMax - range.xMin).toFloat().coerceAtLeast(1e-6f)
        val ey = (range.yMax - range.yMin).toFloat().coerceAtLeast(1e-6f)
        val ez = (zMax - zMin).coerceAtLeast(1e-6f)
        return dest.setIdentity()
            .scale(2f / ex, 2f / ey, 2f / ez)
            .translate(-range.centerX.toFloat(), -range.centerY.toFloat(), -(zMin + zMax) / 2f)
    }

    /**
     * 等高线边框模型：顶点已是归一化 [-1,1] 坐标，只应用 pan/zoom。
     *
     * 这里的 scale(zoom) 是对的，与曲面不同：等高线是正交投影，缩放没有别处
     * 可以承担。曲面的缩放由视场角承担，模型里不再乘一次——见
     * [PlotGlRenderer] 的 updateCamera。
     */
    fun contourFrameModel(state: GlViewState): Mat4 =
        contourFrameModelInto(Mat4.identity(), state)

    /** [contourFrameModel] 的原地版本。 */
    fun contourFrameModelInto(dest: Mat4, state: GlViewState): Mat4 =
        dest.setIdentity()
            .translate(state.panX, state.panY, 0f)
            .scale(state.zoom)

    /**
     * 等高线等值线模型：顶点是数据坐标，需先归一化（与热力图 mesh 完全一致）。
     */
    fun contourLineModel(state: GlViewState, range: PlotRange): Mat4 =
        contourLineModelInto(Mat4.identity(), state, range)

    /** [contourLineModel] 的原地版本。 */
    fun contourLineModelInto(dest: Mat4, state: GlViewState, range: PlotRange): Mat4 {
        val ex = (range.xMax - range.xMin).toFloat().coerceAtLeast(1e-6f)
        val ey = (range.yMax - range.yMin).toFloat().coerceAtLeast(1e-6f)
        // 原式是 frame * (scale * translate)；矩阵乘法结合律让它等于
        // ((frame * scale) * translate)，于是可以一路原地做完。
        return contourFrameModelInto(dest, state)
            .scale(2f / ex, 2f / ey, 1f)
            .translate(-range.centerX.toFloat(), -range.centerY.toFloat(), 0f)
    }
}
