package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Text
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
import com.paruh.maxmath.engine.VectorKind
import com.paruh.maxmath.engine.VectorTask

@Composable
fun VectorSpaceScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var dims by rememberSaveable { mutableStateOf(2) }
    var count by rememberSaveable { mutableStateOf(2) }
    var op by rememberSaveable { mutableStateOf(VectorKind.INNER) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var cells by remember { mutableStateOf(List(2) { List(2) { "" } }) }

    LaunchedEffect(dims, count) {
        cells = List(count) { r ->
            List(dims) { c -> cells.getOrNull(r)?.getOrNull(c) ?: "" }
        }
    }

    ModuleScaffold(title = stringResource(R.string.module_vector), onBack = onBack) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stepper(stringResource(R.string.dims), dims) { dims = it }
            Stepper(stringResource(R.string.vector_count), count) { count = it }
        }
        Text("u₁ … uₙ", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        MatrixInput(count, dims, cells) { r, c, v ->
            cells = updateCell(cells, r, c, v)
        }
        AdvancedSwitch(advanced) { advanced = it }
        OpChipRow(
            options = listOf(
                VectorKind.INNER to stringResource(R.string.op_inner),
                VectorKind.NORM to stringResource(R.string.op_norm),
                VectorKind.GRAMSCHMIDT to stringResource(R.string.op_gramschmidt),
            ),
            selected = op,
        ) { op = it }
        Button(onClick = {
            try {
                InputValidator.requireParsable(context, cells, advanced)
                val task = when (op) {
                    VectorKind.INNER -> {
                        require(cells.size >= 2) { context.getString(R.string.error_vector_need_two) }
                        VectorTask(kind = op, vectors = cells, raw = advanced)
                    }
                    VectorKind.NORM -> VectorTask(kind = op, vectors = listOf(cells[0]), raw = advanced)
                    VectorKind.GRAMSCHMIDT -> VectorTask(kind = op, vectors = cells, raw = advanced)
                }
                vm.compute(task)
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
