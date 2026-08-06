package com.paruh.maxmath.engine

import android.content.Context
import android.util.Log
import java.io.File

/**
 * Maxima 引擎门面：暴露 init/run/cancel/stop 四个入口。
 *
 * JNI 层负责启动/维护跨平台编译的 maxima 子进程并交换 stdin/stdout；
 * 安装、脚本执行与绘图渲染分别由 EngineInstaller / ScriptRunner / PlotRenderer
 * 承担，内部复杂度不泄露到接口之外。
 */
object MaximaEngine {

    private const val EVAL_TIMEOUT_MS = 120_000L
    internal const val TIMEOUT_MARKER = "[engine] 计算超时"

    private val loadLock = Any()
    private val runLock = Any()

    private const val LOG_TAG = "MaximaEngine"

    @Volatile
    private var loaded = false

    @Volatile
    private var installed = false

    @Volatile
    private var engineDir: File? = null

    @Volatile
    private var maximaPath: String? = null

    @Volatile
    private var initLispPath: String? = null

    @Volatile
    private var libDir: String? = null

    @Volatile
    private var eclDataDir: String? = null

    @Volatile
    private var appContext: Context? = null

    private external fun nativeRun(
        maximaPath: String,
        workDir: String,
        initLisp: String,
        scriptPath: String,
        libDir: String,
        eclDataDir: String,
        timeoutMs: Long,
    ): String
    private external fun nativeStop(): Boolean
    private external fun nativeCancel(): Boolean

    /**
     * 供 ScriptRunner 执行脚本：每个请求独立启动一次 maxima -batch，
     * 以进程退出作为完成信号，不依赖 stdout 哨兵。
     */
    internal fun eval(script: String): String = synchronized(runLock) {
        val dir = engineDir ?: return@synchronized "[engine] 引擎尚未初始化"
        val binary = maximaPath ?: return@synchronized "[engine] 引擎尚未初始化"
        val initLisp = initLispPath ?: return@synchronized "[engine] 引擎尚未初始化"
        val lib = libDir ?: return@synchronized "[engine] 引擎尚未初始化"
        val eclDir = eclDataDir ?: return@synchronized "[engine] 引擎尚未初始化"
        val scriptFile = File(dir, "tmp/script_${System.nanoTime()}.mac")
        scriptFile.parentFile?.mkdirs()
        scriptFile.writeText(script)
        val result = nativeRun(binary, dir.absolutePath, initLisp, scriptFile.absolutePath, lib, eclDir, EVAL_TIMEOUT_MS)
        scriptFile.delete()
        if (result.startsWith(TIMEOUT_MARKER)) {
            // 超时后原生层已杀死子进程；init 状态本身仍有效，下次直接重跑。
        }
        result
    }

    /**
     * 初始化：解压 assets/engine 到私有目录并启动 maxima 进程。
     * 返回 null 表示成功，否则返回可展示的错误信息。
     */
    fun init(context: Context): String? = synchronized(loadLock) {
        if (installed) return null
        if (!loaded) {
            try {
                System.loadLibrary("maxmath_engine")
                loaded = true
            } catch (e: UnsatisfiedLinkError) {
                return "原生库未打包（libmaxmath_engine.so）"
            }
        }
        when (val install = EngineInstaller.install(context)) {
            is EngineInstaller.InstallResult.Failure -> {
                Log.e(LOG_TAG, "install failed: ${install.message}")
                return install.message
            }
            is EngineInstaller.InstallResult.Success -> {
                engineDir = File(install.workDir)
                maximaPath = install.maximaPath
                initLispPath = install.initLispPath
                libDir = install.libDir
                eclDataDir = install.eclDataDir
                appContext = context.applicationContext
                Log.i(
                    LOG_TAG,
                    "engine ready: binary=${install.maximaPath} libDir=${install.libDir} " +
                        "ecl=${install.eclDataDir}",
                )
            }
        }
        installed = true
        null
    }

    fun isReady(): Boolean = installed

    fun run(request: CalcRequest): CalcResponse {
        check(installed) { "引擎尚未初始化" }
        val context = appContext ?: return CalcResponse(id = request.id, ok = false, error = "引擎尚未初始化")
        val dir = engineDir!!
        val outDir = File(dir, "out").apply { mkdirs() }
        val stamp = "${System.currentTimeMillis()}_${request.id.hashCode().toUInt()}"
        return if (request.task is PlotTask) {
            PlotRenderer.run(request, context, dir, outDir, stamp)
        } else {
            ScriptRunner.run(request, outDir, stamp)
        }
    }

    fun cancel() {
        // 不持有 runLock：nativeRun 可能在等待子进程，取消必须立即可达。
        if (installed) {
            nativeCancel()
        }
    }

    fun stop() {
        synchronized(runLock) {
            if (installed) {
                nativeStop()
            }
        }
    }
}
