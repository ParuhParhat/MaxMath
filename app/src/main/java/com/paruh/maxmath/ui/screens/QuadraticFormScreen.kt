package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.CalcViewModel
import com.paruh.maxmath.ui.InputValidator
import com.paruh.maxmath.ui.MatrixCellsSaver
import com.paruh.maxmath.ui.updateCell
import com.paruh.maxmath.ui.components.AdvancedSwitch
import com.paruh.maxmath.ui.components.ComputeSection
import com.paruh.maxmath.ui.components.MatrixInput
import com.paruh.maxmath.ui.components.ModuleScaffold
import com.paruh.maxmath.ui.components.OpChipRow
import com.paruh.maxmath.ui.components.Stepper
import com.paruh.maxmath.engine.MatrixInput
import com.paruh.maxmath.engine.MatrixKind
import com.paruh.maxmath.engine.MatrixTask

@Composable
fun QuadraticFormScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var n by rememberSaveable { mutableIntStateOf(2) }
    var op by rememberSaveable { mutableStateOf(MatrixKind.QUAD_EXPAND) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var variables by rememberSaveable { mutableStateOf("x1,x2") }
    var cells by rememberSaveable(stateSaver = MatrixCellsSaver) {
        mutableStateOf(List(2) { r -> List(2) { c -> if (r == c) "1" else "" } })
    }

    LaunchedEffect(n) {
        // 只在维度真的变了时重建，否则旋转后的重组会白白跑一遍。
        if (cells.size != n || cells.firstOrNull()?.size != n) {
            // 已有的值优先于对角线默认的 "1"：否则用户把对角元改成别的数、
            // 一旋转屏幕就被打回 1。
            cells = List(n) { r ->
                List(n) { c -> cells.getOrNull(r)?.getOrNull(c) ?: if (r == c) "1" else "" }
            }
        }
    }

    ModuleScaffold(title = stringResource(R.string.module_quadratic), onBack = onBack) {
        Stepper(stringResource(R.string.dims), n, min = 2, max = 4) { n = it }
        Text(
            stringResource(R.string.quad_matrix_label),
            style = MaterialTheme.typography.bodySmall,
        )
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
        ComputeSection(
            state = state,
            onCompute = {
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
            },
            onCancel = vm::cancel,
        )
    }
}
