package com.paruh.maxmath.engine

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform

/**
 * Matplotlib 渲染适配器：把 PlotSpec JSON 交给 :engine 进程内嵌 Python
 * 的 plot_renderer 模块，返回 PNG 字节。Python 只在这里惰性启动一次，
 * UI 进程不加载任何 Python 运行时。
 */
internal object MatplotlibPlotter {

    private val startLock = Any()
    private val renderLock = Any()

    @Volatile
    private var started = false

    fun render(context: Context, specJson: String): ByteArray = synchronized(renderLock) {
        // Matplotlib/Python 非线程安全；即使未来多个调用方并发绘图，
        // 接口也保证每次渲染串行执行。
        ensureStarted(context)
        val module = Python.getInstance().getModule("plot_renderer")
        val result = module.callAttr("render", specJson)
        val bytes = result.toJava(ByteArray::class.java)
        bytes
    }

    private fun ensureStarted(context: Context) {
        if (started) return
        synchronized(startLock) {
            if (!started) {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(context.applicationContext))
                }
                started = true
            }
        }
    }
}
