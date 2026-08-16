package com.paruh.maxmath.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.CalcEvent
import com.paruh.maxmath.engine.CalcFailure
import com.paruh.maxmath.engine.EngineClient
import com.paruh.maxmath.engine.MathTask
import com.paruh.maxmath.engine.MaximaEngine
import com.paruh.maxmath.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * @property loading 是否有计算在跑。
 * @property response 最近一次成功的结果；重算期间**不清空**，界面因此不会塌陷。
 * @property error 最近一次失败的原因；发起新计算时清掉。
 *
 * 「结果已过期」不单独存字段——它就是 `loading && response != null`，
 * 再加一个标志位只会多一份可能对不上的真相。
 */
sealed interface CalcActivity {
    val requestId: String?
    data object Idle : CalcActivity { override val requestId: String? = null }
    data class Preparing(override val requestId: String) : CalcActivity
    data class Running(override val requestId: String) : CalcActivity
    data class Cancelling(override val requestId: String) : CalcActivity
}

data class CalcUiState(
    val activity: CalcActivity = CalcActivity.Idle,
    val response: CalcResponse? = null,
    val error: String? = null,
    val failure: CalcFailure? = null,
) {
    val loading: Boolean get() = activity !is CalcActivity.Idle
}

class CalcViewModel : AndroidViewModel {

    private val client: EngineClient

    constructor(application: Application) : super(application) {
        client = EngineClient(application)
    }

    internal constructor(application: Application, client: EngineClient) : super(application) {
        this.client = client
    }

    private val _state = MutableStateFlow(CalcUiState())
    val state: StateFlow<CalcUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var cancelJob: Job? = null

    fun compute(task: MathTask) {
        if (_state.value.loading) return
        // 保留上一次结果：重算时不清空，界面不会塌陷再展开。
        // 错误必须清掉，否则旧报错会和新的进度指示并排显示。
        val request = CalcRequest(UUID.randomUUID().toString(), task)
        _state.update {
            it.copy(
                activity = CalcActivity.Preparing(request.id),
                error = null,
                failure = null,
            )
        }
        job = viewModelScope.launch {
            val response = try {
                client.compute(request) event@{ event ->
                    if (event.requestId != request.id) return@event
                    when (event) {
                        is CalcEvent.Preparing -> _state.update { current ->
                            if (current.activity.requestId == request.id) {
                                current.copy(activity = CalcActivity.Preparing(request.id))
                            } else {
                                current
                            }
                        }
                        is CalcEvent.Running -> _state.update { current ->
                            if (current.activity is CalcActivity.Preparing &&
                                current.activity.requestId == request.id
                            ) {
                                current.copy(activity = CalcActivity.Running(request.id))
                            } else {
                                current
                            }
                        }
                        is CalcEvent.Done,
                        is CalcEvent.Failure,
                        -> Unit
                    }
                }
            } catch (cancelled: CancellationException) {
                return@launch
            }
            if (_state.value.activity.requestId != request.id) return@launch
            if (_state.value.activity is CalcActivity.Cancelling) return@launch
            // 这里整体赋值：一次计算结束后，旧结果就该被新结果或新错误取代。
            // 若协程已被 cancel()，withContext 恢复时会先抛 CancellationException，
            // 走不到这一行，因此被取消的计算不会覆盖主线程刚写好的状态。
            _state.value = CalcUiState(
                activity = CalcActivity.Idle,
                response = response.takeIf { it.ok },
                error = response.failure?.message ?: response.error,
                failure = response.failure,
            )
        }
    }

    /** 取消的是这次请求，不是整个界面：结果停留在取消前的样子。 */
    fun cancel() {
        val requestId = _state.value.activity.requestId ?: return
        if (_state.value.activity is CalcActivity.Cancelling) return
        _state.update { it.copy(activity = CalcActivity.Cancelling(requestId)) }
        cancelJob?.cancel()
        cancelJob = viewModelScope.launch {
            val terminal = runCatching { client.cancel(requestId) }.getOrNull()
            if (_state.value.activity.requestId != requestId) return@launch
            if (terminal is CalcEvent.Done) {
                job?.cancel()
                job = null
                _state.update { it.copy(activity = CalcActivity.Idle) }
            } else {
                _state.update { it.copy(activity = CalcActivity.Running(requestId)) }
            }
        }
    }

    fun showError(message: String?) {
        val text = message ?: AppLocale.wrap(getApplication()).getString(R.string.error_input_invalid)
        _state.update {
            it.copy(activity = CalcActivity.Idle, error = text, failure = null)
        }
    }
}
