package com.paruh.maxmath.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.CalcViewModel
import com.paruh.maxmath.ui.components.AdvancedSwitch
import com.paruh.maxmath.ui.components.ExpressionField
import com.paruh.maxmath.ui.components.ModuleScaffold
import com.paruh.maxmath.ui.components.OpChipRow
import com.paruh.maxmath.ui.components.ResultCard
import com.paruh.maxmath.ui.components.copyToClipboard
import com.paruh.maxmath.engine.ExpandTask
import com.paruh.maxmath.engine.PolynomialKind
import com.paruh.maxmath.engine.PolynomialTask
import com.paruh.maxmath.engine.SimplifyTask

private enum class PolynomialOp {
    FACTOR,
    GCD,
    ROOTS,
    EXPAND,
    SIMPLIFY,
}

@Composable
fun PolynomialScreen(onBack: () -> Unit) {
    val vm: CalcViewModel = viewModel()
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var expr1 by rememberSaveable { mutableStateOf("x^4-1") }
    var expr2 by rememberSaveable { mutableStateOf("x^2-1") }
    var variable by rememberSaveable { mutableStateOf("x") }
    var op by rememberSaveable { mutableStateOf(PolynomialOp.FACTOR) }
    var advanced by rememberSaveable { mutableStateOf(false) }

    ModuleScaffold(title = stringResource(R.string.module_polynomial), onBack = onBack) {
        ExpressionField(
            label = stringResource(R.string.expr1),
            value = expr1,
            onValueChange = { expr1 = it },
            hint = stringResource(R.string.expression_hint),
        )
        if (op == PolynomialOp.GCD) {
            ExpressionField(
                label = stringResource(R.string.expr2),
                value = expr2,
                onValueChange = { expr2 = it },
            )
        }
        if (op == PolynomialOp.ROOTS) {
            OutlinedTextField(
                value = variable,
                onValueChange = { variable = it },
                label = { Text(stringResource(R.string.variable)) },
                modifier = Modifier.width(140.dp),
                singleLine = true,
            )
        }
        AdvancedSwitch(advanced) { advanced = it }
        OpChipRow(
            options = listOf(
                PolynomialOp.FACTOR to stringResource(R.string.op_factor),
                PolynomialOp.GCD to stringResource(R.string.op_gcd),
                PolynomialOp.ROOTS to stringResource(R.string.op_roots),
                PolynomialOp.EXPAND to stringResource(R.string.op_expand),
                PolynomialOp.SIMPLIFY to stringResource(R.string.op_simplify),
            ),
            selected = op,
        ) { op = it }
        Button(onClick = {
            try {
                val task = when (op) {
                    PolynomialOp.FACTOR -> PolynomialTask(
                        kind = PolynomialKind.FACTOR,
                        expression = expr1,
                        raw = advanced,
                    )
                    PolynomialOp.GCD -> PolynomialTask(
                        kind = PolynomialKind.GCD,
                        expression = expr1,
                        expr2 = expr2,
                        raw = advanced,
                    )
                    PolynomialOp.ROOTS -> PolynomialTask(
                        kind = PolynomialKind.ROOTS,
                        expression = expr1,
                        variable = variable.trim(),
                        raw = advanced,
                    )
                    PolynomialOp.EXPAND -> ExpandTask(expression = expr1, raw = advanced)
                    PolynomialOp.SIMPLIFY -> SimplifyTask(expression = expr1, raw = advanced)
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
