package com.paruh.maxmath.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 计算客户端：轻操作在当前进程执行，重操作转发到 :engine 独立进程。
 */
open class EngineClient(private val context: Context) {

    open suspend fun compute(request: CalcRequest): CalcResponse =
        if (OpRegistry.isHeavy(request.task)) {
            computeHeavy(request)
        } else {
            computeLight(request)
        }

    private suspend fun computeLight(request: CalcRequest): CalcResponse =
        withContext(Dispatchers.Default) {
            val initError = MaximaEngine.init(context)
            if (initError != null) {
                return@withContext CalcResponse(id = request.id, ok = false, error = initError)
            }
            try {
                MaximaEngine.run(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CalcResponse(id = request.id, ok = false, error = e.message ?: "引擎未就绪")
            }
        }

    private suspend fun computeHeavy(request: CalcRequest): CalcResponse =
        suspendCancellableCoroutine { cont ->
            val serviceIntent = Intent(context, EngineService::class.java)
            var connection: ServiceConnection? = null

            fun cleanup() {
                connection?.let { context.unbindService(it) }
                connection = null
            }

            val replyMessenger = Messenger(HandlerProxy { msg ->
                val json = msg.data.getString("json") ?: return@HandlerProxy
                val response = CalcResponse.fromJson(json)
                if (cont.isActive) cont.resume(response)
                cleanup()
            })

            cont.invokeOnCancellation {
                cleanup()
                try {
                    context.startService(
                        Intent(context, EngineService::class.java)
                            .setAction(EngineService.ACTION_CANCEL)
                    )
                } catch (_: Exception) {
                }
            }

            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                    val messenger = Messenger(binder!!)
                    val msg = Message.obtain()
                    val b = Bundle()
                    b.putString("action", "eval")
                    b.putString("json", request.toJson())
                    msg.data = b
                    msg.replyTo = replyMessenger
                    try {
                        messenger.send(msg)
                    } catch (e: Exception) {
                        if (cont.isActive) {
                            cont.resume(CalcResponse(request.id, ok = false, error = e.message ?: "引擎连接失败"))
                        }
                        cleanup()
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    if (cont.isActive) {
                        cont.resume(CalcResponse(request.id, ok = false, error = "引擎进程已断开"))
                    }
                    cleanup()
                }
            }

            val bound = context.bindService(serviceIntent, connection!!, Context.BIND_AUTO_CREATE)
            if (!bound) {
                if (cont.isActive) {
                    cont.resume(CalcResponse(request.id, ok = false, error = "无法绑定引擎服务"))
                }
                cleanup()
            }
        }

    private class HandlerProxy(val onMessage: (Message) -> Unit) : android.os.Handler(
        android.os.Looper.getMainLooper()
    ) {
        override fun handleMessage(msg: Message) = onMessage(msg)
    }
}
