package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.CalcViewModel
import com.paruh.maxmath.ui.InputValidator
import com.paruh.maxmath.ui.updateCell
import com.paruh.maxmath.ui.components.AdvancedSwitch
import com.paruh.maxmath.ui.components.MatrixInput
import com.paruh.maxmath.ui.components.ModuleScaffold
import com.paruh.maxmath.ui.components.OpChipRow
import com.paruh.maxmath.ui.components.ResultCard
import com.paruh.maxmath.ui.components.Stepper
import com.paruh.maxmath.ui.components.copyToClipboard
import com.paruh.maxmath.engine.MatrixInput
import com.paruh.maxmath.engine.MatrixKind
import com.paruh.maxmath.engine.MatrixTask

@Composable
fun QuadraticFormScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var n by rememberSaveable { mutableStateOf(2) }
    var op by rememberSaveable { mutableStateOf(MatrixKind.QUAD_EXPAND) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var variables by rememberSaveable { mutableStateOf("x1,x2") }
    var cells by remember { mutableStateOf(List(2) { List(2) { "" } }) }

    LaunchedEffect(n) {
        cells = List(n) { r ->
            List(n) { c ->
                if (r == c) "1" else cells.getOrNull(r)?.getOrNull(c) ?: ""
            }
        }
    }

    ModuleScaffold(title = stringResource(R.string.module_quadratic), onBack = onBack) {
        Stepper(stringResource(R.string.dims), n, min = 2, max = 4) { n = it }
        Text("A = (aᵢⱼ)", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        MatrixInput(n, n, cells) { r, c, v ->
            cells = updateCell(cells, r, c, v)
        }
        OutlinedTextField(
            value = variables,
            onValueChange = { variables = it },
            label = { Text(stringResource(R.string.quad_variables)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        AdvancedSwitch(advanced) { advanced = it }
        OpChipRow(
            options = listOf(
                MatrixKind.QUAD_EXPAND to stringResource(R.string.op_quad_expand),
                MatrixKind.QUAD_SIGNATURE to stringResource(R.string.op_quad_eigen),
            ),
            selected = op,
        ) { op = it }
        Button(onClick = {
            try {
                InputValidator.requireParsable(context, cells, advanced)
                val vars = variables.split(',').map { it.trim() }.filter { it.isNotBlank() }
                    .ifEmpty { (1..n).map { "x$it" } }
                vm.compute(
                    MatrixTask(
                        kind = op,
                        matrix = MatrixInput(cells = cells),
                        variables = vars,
                        raw = advanced,
                    )
                )
            } catch (e: Exception) {
                vm.showError(e.message)
            }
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
