package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.CalcViewModel
import com.paruh.maxmath.ui.components.AdvancedSwitch
import com.paruh.maxmath.ui.components.ComputeSection
import com.paruh.maxmath.ui.components.ExpressionField
import com.paruh.maxmath.ui.components.ModuleScaffold
import com.paruh.maxmath.ui.components.NumberField
import com.paruh.maxmath.ui.components.OpChipRow
import com.paruh.maxmath.ui.theme.Sizing
import com.paruh.maxmath.ui.theme.Spacing
import com.paruh.maxmath.engine.CalculusKind
import com.paruh.maxmath.engine.CalculusTask

@Composable
fun CalculusScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val state by vm.state.collectAsState()
    var expression by rememberSaveable { mutableStateOf("sin(x)/x") }
    var variable by rememberSaveable { mutableStateOf("x") }
    var op by rememberSaveable { mutableStateOf(CalculusKind.LIMIT) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var point by rememberSaveable { mutableStateOf("0") }
    var direction by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf("1") }
    var lower by rememberSaveable { mutableStateOf("0") }
    var upper by rememberSaveable { mutableStateOf("1") }

    ModuleScaffold(title = stringResource(R.string.module_calculus), onBack = onBack) {
        ExpressionField(
            label = stringResource(R.string.expression),
            value = expression,
            onValueChange = { expression = it },
            hint = stringResource(R.string.expression_hint),
        )
        OutlinedTextField(
            value = variable,
            onValueChange = { variable = it },
            label = { Text(stringResource(R.string.variable)) },
            modifier = Modifier.width(Sizing.numberField),
            singleLine = true,
        )
        if (op == CalculusKind.LIMIT) {
            // 趋近点可以是 inf / minf，方向是 plus / minus——都不是数字，
            // 上数字键盘会直接把这两个字段变成废的。
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                NumberField(
                    stringResource(R.string.point),
                    point,
                    keyboardType = KeyboardType.Text,
                ) { point = it }
                NumberField(
                    stringResource(R.string.direction),
                    direction,
                    keyboardType = KeyboardType.Text,
                ) { direction = it }
            }
        }
        if (op == CalculusKind.DIFF) {
            NumberField(stringResource(R.string.order), order) { order = it }
        }
        if (op == CalculusKind.INTEGRATE) {
            // 积分上下限允许符号表达式（%pi、inf 等），同理走文本键盘。
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                NumberField(
                    stringResource(R.string.lower),
                    lower,
                    keyboardType = KeyboardType.Text,
                ) { lower = it }
                NumberField(
                    stringResource(R.string.upper),
                    upper,
                    keyboardType = KeyboardType.Text,
                ) { upper = it }
            }
        }
        AdvancedSwitch(advanced) { advanced = it }
        OpChipRow(
            options = listOf(
                CalculusKind.LIMIT to stringResource(R.string.op_limit),
                CalculusKind.DIFF to stringResource(R.string.op_diff),
                CalculusKind.INTEGRATE to stringResource(R.string.op_integrate),
                CalculusKind.INDEFINITE_INTEGRATE to stringResource(R.string.op_indefinite_integrate),
            ),
            selected = op,
        ) { op = it }
        ComputeSection(
            state = state,
            onCompute = {
                try {
                    vm.compute(
                        CalculusTask(
                            kind = op,
                            expression = expression,
                            variable = variable.trim(),
                            point = point.trim(),
                            direction = direction.trim().ifBlank { null },
                            order = order.toIntOrNull() ?: 1,
                            lower = lower.trim().ifBlank { null },
                            upper = upper.trim().ifBlank { null },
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
