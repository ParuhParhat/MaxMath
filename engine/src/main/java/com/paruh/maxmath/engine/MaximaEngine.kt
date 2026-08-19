package com.paruh.maxmath.engine

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Maxima 引擎门面：暴露 init/run/cancel/stop 四个入口。
 *
 * JNI 层负责启动/维护跨平台编译的 maxima 子进程并交换 stdin/stdout；
 * 安装、脚本执行与绘图渲染分别由 EngineInstaller / ScriptRunner / PlotRenderer
 * 承担，内部复杂度不泄露到接口之外。
 */
object MaximaEngine {

    private const val EVAL_TIMEOUT_MS = 120_000L

    /** 常驻 Maxima 子进程的空闲回收上限；所有任务均由 :engine 服务调用。 */
    private const val IDLE_STOP_MS = 60_000L

    private val loadLock = Any()
    private val runLock = Any()

    private val idleReaper = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "maxima-idle").apply { isDaemon = true }
    }

    @Volatile
    private var idleTask: ScheduledFuture<*>? = null

    @Volatile
    private var lastActivity = 0L

    /** 是否有 nativeRun 正在进行；cancel 只在这种情况下才需要动子进程。 */
    @Volatile
    private var running = false

    private const val LOG_TAG = "MaximaEngine"

    @Volatile
    private var loaded = false

    @Volatile
    private var installed = false

    /** nativeStart 已提交启动参数；包括尚在执行冷启动握手的阶段。 */
    @Volatile
    private var nativeConfigured = false

    @Volatile
    private var engineDir: File? = null

    @Volatile
    private var appContext: Context? = null

    /** 保存启动参数；原生层按需惰性拉起常驻子进程。 */
    private external fun nativeStart(
        maximaPath: String,
        runtimeDir: String,
        workDir: String,
        userDir: String,
        initLisp: String,
        libDir: String,
        eclDataDir: String,
    )
    private external fun nativeRun(scriptPath: String, timeoutMs: Long): String
    private external fun nativeStop(): Boolean
    private external fun nativeCancel(): Boolean

    /**
     * 供 ScriptRunner 执行脚本。原生层维护一个常驻的 maxima REPL：完成信号
     * 是 init.lisp 里 maxmath_done() 打出并 finish-output 刷新的哨兵，而不再是
     * 进程退出，因此不用每个请求重新载入 12MB 的 ECL 映像并重启 Maxima。
     * 每个请求前原生层会先 kill(all) 清掉上一次的用户绑定。
     *
     * 只有哨兵完整到达时子进程才会被复用；超时、取消或异常退出都会杀掉进程，
     * 下一次请求重新拉起。
     */
    internal fun eval(script: String): String = synchronized(runLock) {
        val dir = engineDir ?: return@synchronized "[engine] 引擎尚未初始化"
        val scriptFile = File(dir, "tmp/script_${System.nanoTime()}.mac")
        scriptFile.parentFile?.mkdirs()
        scriptFile.writeText(script)
        running = true
        val result = try {
            nativeRun(scriptFile.absolutePath, EVAL_TIMEOUT_MS)
        } finally {
            running = false
            scriptFile.delete()
            scheduleIdleStop()
        }
        result
    }

    /**
     * 空闲一段时间后放掉常驻子进程。回收动作同样要拿 runLock，因此绝不会
     * 打断进行中的计算：真轮到它时若 [lastActivity] 已被新的请求刷新，
     * 说明期间又算过，直接跳过。
     */
    private fun scheduleIdleStop() {
        val stamp = System.nanoTime()
        lastActivity = stamp
        idleTask?.cancel(false)
        idleTask = idleReaper.schedule(
            {
                synchronized(runLock) {
                    if (lastActivity == stamp && installed) {
                        nativeStop()
                    }
                }
            },
            IDLE_STOP_MS,
            TimeUnit.MILLISECONDS,
        )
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
                appContext = context.applicationContext
                nativeStart(
                    install.maximaPath,
                    install.runtimeDir,
                    install.workDir,
                    install.userDir,
                    install.initLispPath,
                    install.libDir,
                    install.eclDataDir,
                )
                nativeConfigured = true
                Log.i(
                    LOG_TAG,
                        "engine ready: binary=${install.maximaPath} libDir=${install.libDir} " +
                        "ecl=${install.eclDataDir} runtimeId=${install.runtimeId}",
                )
                val handshake = verifyStartup(File(install.workDir))
                if (handshake != null) {
                    nativeStop()
                    nativeConfigured = false
                    engineDir = null
                    appContext = null
                    return handshake
                }
            }
        }
        installed = true
        null
    }

    /** Verify the real Maxima search path, not merely the presence of files on disk. */
    private fun verifyStartup(workDir: File): String? {
        val outFile = File(workDir, "out/startup_${System.nanoTime()}.txt")
        outFile.parentFile?.mkdirs()
        val escaped = outFile.absolutePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val script = """
            |with_stdout("$escaped",
            |  errcatch(block([p,d],
            |    p: file_search("linearalgebra"),
            |    d: determinant(ident(3)),
            |    print("MAXMATH_RESULT"),
            |    print(string([p,d])),
            |    print("MAXMATH_TEX"),
            |    print(string(d)))))$
        """.trimMargin()
        val outcome = ScriptRunner.runScript(script, outFile, ::eval)
        return if (outcome.ok && outcome.plain?.contains("linearalgebra") == true &&
            outcome.plain.endsWith(",1]")
        ) {
            null
        } else {
            "Maxima 启动自检失败：${outcome.errorText ?: outcome.plain ?: "linearalgebra 不可用"}"
        }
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

    /**
     * 中止进行中的计算。
     *
     * 必须判断 [running]：请求级取消不能误杀一个已完成、准备复用的空闲子进程。
     */
    fun cancel() {
        // 不持有 runLock：nativeRun 可能在等待子进程，取消必须立即可达。
        if (nativeConfigured && running) {
            nativeCancel()
        }
    }

    fun stop() {
        synchronized(runLock) {
            if (nativeConfigured) {
                nativeStop()
            }
        }
    }
}
