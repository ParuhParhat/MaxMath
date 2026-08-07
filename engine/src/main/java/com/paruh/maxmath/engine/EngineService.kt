package com.paruh.maxmath.engine

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process

/**
 * 独立进程中的引擎服务（android:process=":engine"）。
 * 重计算通过 Messenger 转发到这里执行；取消即终止该进程。
 */
class EngineService : Service() {

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var messenger: Messenger? = null

    /**
     * 空闲计时器。客户端每次请求后都会 unbind，若无其他绑定，服务连同
     * :engine 进程会立刻销毁——常驻 Maxima 进程也就无从常驻，每个请求还要
     * 重付进程创建、System.loadLibrary 和 Python/Matplotlib 启动的代价。
     * 因此这里在最后一次请求后多留 [IDLE_TIMEOUT_MS]，然后主动收摊。
     */
    private val idleStop = Runnable {
        MaximaEngine.stop()
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("maxima-engine").apply { start() }
        handler = Handler(thread.looper) { msg -> handleMessage(msg) }
        messenger = Messenger(handler)
        // startService 让服务不随最后一次 unbind 立即销毁；真正的结束由
        // 空闲计时器或取消触发。后台启动受限时会抛异常，此时退化成原来的
        // “每次请求重建进程”，不能让引擎进程直接崩掉。
        try {
            startService(Intent(this, EngineService::class.java))
        } catch (_: Exception) {
        }
    }

    override fun onBind(intent: Intent?): IBinder? = messenger?.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            MaximaEngine.cancel()
            Process.killProcess(Process.myPid())
            return START_NOT_STICKY
        }
        // 不需要系统在被杀后重建：保活靠 startService + stopSelf 这一对。
        return START_NOT_STICKY
    }

    /** 允许重新绑定，否则复用期间的第二次 bind 拿不到 onBind 的 binder。 */
    override fun onUnbind(intent: Intent?): Boolean = true

    override fun onDestroy() {
        handler.removeCallbacks(idleStop)
        MaximaEngine.stop()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun restartIdleTimer() {
        handler.removeCallbacks(idleStop)
        handler.postDelayed(idleStop, IDLE_TIMEOUT_MS)
    }

    private fun handleMessage(msg: Message): Boolean {
        val bundle = msg.data
        val reply = msg.replyTo
        when (bundle.getString("action")) {
            "eval" -> {
                // 请求期间不计空闲；回复后重新计时。
                handler.removeCallbacks(idleStop)
                val requestJson = bundle.getString("json") ?: return true
                val request = CalcRequest.fromJson(requestJson)
                // 首次解压引擎资产较慢，放在工作线程执行，避免服务主线程 ANR。
                val initError = MaximaEngine.init(applicationContext)
                if (initError != null) {
                    sendReply(reply, CalcResponse(id = request.id, ok = false, error = initError).toJson())
                    restartIdleTimer()
                    return true
                }
                val response = try {
                    MaximaEngine.run(request)
                } catch (e: Exception) {
                    CalcResponse(id = request.id, ok = false, error = e.message ?: "引擎内部错误")
                }
                sendReply(reply, response.toJson())
                restartIdleTimer()
            }
            "cancel" -> {
                MaximaEngine.cancel()
                sendReply(reply, """{"id":"","ok":true,"error":null}""")
                // 独立进程被用户取消：直接结束本进程，保证重计算真正终止
                Process.killProcess(Process.myPid())
            }
        }
        return true
    }

    private fun sendReply(reply: Messenger?, json: String) {
        if (reply == null) return
        try {
            val m = Message.obtain()
            val b = Bundle()
            b.putString("json", json)
            m.data = b
            reply.send(m)
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_CANCEL = "com.paruh.maxmath.engine.CANCEL"

        /**
         * 空闲多久后释放常驻 Maxima 与 :engine 进程。取值要盖住“看完结果再
         * 算下一题”的间隔，又不至于让一个几十 MB 的进程长期挂着。
         */
        private const val IDLE_TIMEOUT_MS = 60_000L
    }
}
