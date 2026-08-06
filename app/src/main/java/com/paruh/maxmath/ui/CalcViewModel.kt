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
import kotlinx.coroutines.launch
import java.util.UUID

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
        _state.value = CalcUiState(loading = true)
        job = viewModelScope.launch {
            val request = CalcRequest(UUID.randomUUID().toString(), task)
            val response = client.compute(request)
            _state.value = CalcUiState(
                loading = false,
                response = response.takeIf { it.ok },
                error = response.error,
            )
        }
    }

    fun cancel() {
        job?.cancel()
        MaximaEngine.cancel()
        _state.value = CalcUiState()
    }

    fun showError(message: String?) {
        val text = message ?: AppLocale.wrap(getApplication()).getString(R.string.error_input_invalid)
        _state.value = CalcUiState(error = text)
    }
}
