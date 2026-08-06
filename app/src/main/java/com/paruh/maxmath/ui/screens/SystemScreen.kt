package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.CalcViewModel
import com.paruh.maxmath.ui.components.AdvancedSwitch
import com.paruh.maxmath.ui.components.ExpressionField
import com.paruh.maxmath.ui.components.ModuleScaffold
import com.paruh.maxmath.ui.components.ResultCard
import com.paruh.maxmath.ui.components.copyToClipboard
import com.paruh.maxmath.engine.SystemTask

@Composable
fun SystemScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var equations by rememberSaveable { mutableStateOf("x+y=1; 2x-y=3") }
    var variables by rememberSaveable { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }

    ModuleScaffold(title = stringResource(R.string.module_system), onBack = onBack) {
        ExpressionField(
            label = stringResource(R.string.equations),
            value = equations,
            onValueChange = { equations = it },
            hint = stringResource(R.string.equations_hint),
        )
        OutlinedTextField(
            value = variables,
            onValueChange = { variables = it },
            label = { Text(stringResource(R.string.variables)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        AdvancedSwitch(advanced) { advanced = it }
        Button(onClick = {
            vm.compute(
                SystemTask(
                    equations = equations.trim(),
                    variables = variables.split(',').map { it.trim() }.filter { it.isNotBlank() },
                    raw = advanced,
                )
            )
        }) {
            Text(stringResource(R.string.compute))
        }
        ResultCard(
            state = state,
            onCopyTex = { copyToClipboard(context, "tex", it) },
            onCopyPlain = { copyToClipboard(context, "plain", it) },
        )
    }
}
