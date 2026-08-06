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

    override fun onCreate() {
        super.onCreate()
        thread = HandlerThread("maxima-engine").apply { start() }
        handler = Handler(thread.looper) { msg -> handleMessage(msg) }
        messenger = Messenger(handler)
    }

    override fun onBind(intent: Intent?): IBinder? = messenger?.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            MaximaEngine.cancel()
            Process.killProcess(Process.myPid())
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        MaximaEngine.stop()
        thread.quitSafely()
        super.onDestroy()
    }

    private fun handleMessage(msg: Message): Boolean {
        val bundle = msg.data
        val reply = msg.replyTo
        when (bundle.getString("action")) {
            "eval" -> {
                val requestJson = bundle.getString("json") ?: return true
                val request = CalcRequest.fromJson(requestJson)
                // 首次解压 68MB 引擎资产较慢，放在工作线程执行，避免服务主线程 ANR。
                val initError = MaximaEngine.init(applicationContext)
                if (initError != null) {
                    sendReply(reply, CalcResponse(id = request.id, ok = false, error = initError).toJson())
                    return true
                }
                val response = try {
                    MaximaEngine.run(request)
                } catch (e: Exception) {
                    CalcResponse(id = request.id, ok = false, error = e.message ?: "引擎内部错误")
                }
                sendReply(reply, response.toJson())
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
    }
}
