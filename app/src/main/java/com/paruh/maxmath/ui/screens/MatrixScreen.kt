package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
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
fun MatrixScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var rows by rememberSaveable { mutableStateOf(2) }
    var cols by rememberSaveable { mutableStateOf(2) }
    var op by rememberSaveable { mutableStateOf(MatrixKind.DET) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var rawText by rememberSaveable { mutableStateOf("") }
    var cells by remember { mutableStateOf(List(2) { List(2) { "" } }) }

    LaunchedEffect(rows, cols) {
        cells = List(rows) { r ->
            List(cols) { c -> cells.getOrNull(r)?.getOrNull(c) ?: "" }
        }
    }

    ModuleScaffold(title = stringResource(R.string.module_matrix), onBack = onBack) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stepper(stringResource(R.string.rows), rows) { rows = it }
            Stepper(stringResource(R.string.cols), cols) { cols = it }
        }

        if (advanced) {
            OutlinedTextField(
                value = rawText,
                onValueChange = { rawText = it },
                label = { Text(stringResource(R.string.raw_matrix)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false,
                minLines = 2,
            )
        } else {
            Text(stringResource(R.string.matrix_payload), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            MatrixInput(rows, cols, cells) { r, c, v ->
                cells = updateCell(cells, r, c, v)
            }
        }

        AdvancedSwitch(advanced) { advanced = it }

        OpChipRow(
            options = listOf(
                MatrixKind.DET to stringResource(R.string.op_det),
                MatrixKind.INV to stringResource(R.string.op_inv),
                MatrixKind.TRANSPOSE to stringResource(R.string.op_transpose),
                MatrixKind.RANK to stringResource(R.string.op_rank),
                MatrixKind.TRACE to stringResource(R.string.op_trace),
            ),
            selected = op,
        ) { op = it }

        Button(onClick = {
            try {
                InputValidator.requireParsable(context, cells, advanced)
                val matrix = if (advanced && rawText.isNotBlank()) {
                    MatrixInput(rawText = rawText)
                } else {
                    MatrixInput(cells = cells)
                }
                vm.compute(MatrixTask(kind = op, matrix = matrix, raw = advanced))
            } catch (e: Exception) {
                vm.showError(e.message)
            }
        }, enabled = !state.loading) {
            Text(if (state.loading) stringResource(R.string.computing) else stringResource(R.string.compute))
        }

        ResultCard(
            state = state,
            onCopyTex = { copyToClipboard(context, "tex", it) },
            onCopyPlain = { copyToClipboard(context, "plain", it) },
        )
    }
}
