package com.paruh.maxmath.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.paruh.maxmath.engine.CalcRequest
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.engine.EngineClient
import com.paruh.maxmath.engine.MathTask
import com.paruh.maxmath.engine.MaximaEngine
import com.paruh.maxmath.R
import kotlinx.coroutines.Job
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
data class CalcUiState(
    val loading: Boolean = false,
    val response: CalcResponse? = null,
    val error: String? = null,
)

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

    fun compute(task: MathTask) {
        job?.cancel()
        MaximaEngine.cancel()
        // 保留上一次结果：重算时不清空，界面不会塌陷再展开。
        // 错误必须清掉，否则旧报错会和新的进度指示并排显示。
        _state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            val request = CalcRequest(UUID.randomUUID().toString(), task)
            val response = client.compute(request)
            // 这里整体赋值：一次计算结束后，旧结果就该被新结果或新错误取代。
            // 若协程已被 cancel()，withContext 恢复时会先抛 CancellationException，
            // 走不到这一行，因此被取消的计算不会覆盖主线程刚写好的状态。
            _state.value = CalcUiState(
                loading = false,
                response = response.takeIf { it.ok },
                error = response.error,
            )
        }
    }

    /** 取消的是这次请求，不是整个界面：结果停留在取消前的样子。 */
    fun cancel() {
        job?.cancel()
        MaximaEngine.cancel()
        _state.update { it.copy(loading = false) }
    }

    fun showError(message: String?) {
        val text = message ?: AppLocale.wrap(getApplication()).getString(R.string.error_input_invalid)
        _state.update { it.copy(loading = false, error = text) }
    }
}
