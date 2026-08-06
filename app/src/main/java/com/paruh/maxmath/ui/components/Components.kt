@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.paruh.maxmath.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import com.paruh.maxmath.R
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.ui.CalcUiState
import androidx.compose.ui.res.stringResource

@Composable
fun ModuleScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
fun ExpressionField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String? = null,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = hint?.let { { Text(it) } },
        modifier = modifier.fillMaxWidth(),
        singleLine = false,
        minLines = 1,
        maxLines = 4,
    )
}

@Composable
fun NumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter { c -> c.isDigit() || c == '.' || c == '-' || c == '+' || c == '/' || c == '^' || c.isLetter() }) },
        label = { Text(label) },
        modifier = modifier.width(140.dp),
        singleLine = true,
    )
}

@Composable
fun Stepper(
    label: String,
    value: Int,
    min: Int = 1,
    max: Int = 8,
    onChange: (Int) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label)
        IconButton(onClick = { onChange((value - 1).coerceAtLeast(min)) }) {
            Text("−")
        }
        Text(value.toString(), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.width(32.dp))
        IconButton(onClick = { onChange((value + 1).coerceAtMost(max)) }) {
            Icon(Icons.Default.Add, contentDescription = "+")
        }
    }
}

@Composable
fun MatrixInput(
    rows: Int,
    cols: Int,
    cells: List<List<String>>,
    onChange: (row: Int, col: Int, value: String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (r in 0 until rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (c in 0 until cols) {
                    OutlinedTextField(
                        value = cells.getOrNull(r)?.getOrNull(c) ?: "",
                        onValueChange = { onChange(r, c, it) },
                        modifier = Modifier.width(76.dp),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

@Composable
fun <T> OpChipRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (op, label) ->
            FilterChip(
                selected = selected == op,
                onClick = { onSelect(op) },
                label = { Text(label) },
            )
        }
    }
}

@Composable
fun AdvancedSwitch(
    advanced: Boolean,
    onAdvancedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.advanced), style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(8.dp))
        Switch(checked = advanced, onCheckedChange = onAdvancedChange)
    }
}

@Composable
fun ResultCard(
    state: CalcUiState,
    onCopyTex: (String) -> Unit,
    onCopyPlain: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        state.loading -> {
            Card(modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.width(24.dp).height(24.dp))
                    Text(stringResource(R.string.computing))
                }
            }
        }
        state.error != null -> ErrorCard(state.error)
        state.response != null -> ResultContent(state.response!!, onCopyTex, onCopyPlain, modifier)
    }
}

@Composable
private fun ErrorCard(message: String) {
    var expanded by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.error_detail), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "▲" else "▼")
            }
            if (expanded) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    // heightIn 必须在外层：先限定最大高度，再让内部可滚动，
                    // 否则父级垂直滚动会给它无限高度约束并抛异常。
                    modifier = Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

@Composable
private fun ResultContent(
    response: CalcResponse,
    onCopyTex: (String) -> Unit,
    onCopyPlain: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.result), style = MaterialTheme.typography.titleMedium)
            val result = response.result
            val imagePath = result?.imagePath
            val tex = result?.tex
            val plain = result?.plain
            if (imagePath != null) {
                Text("PNG: $imagePath", style = MaterialTheme.typography.bodySmall)
            } else if (tex != null) {
                LatexResult(tex, plain)
            } else if (plain != null) {
                Text(plain, style = MaterialTheme.typography.bodyLarge)
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tex?.let {
                    TextButton(onClick = { onCopyTex(tex) }) { Text(stringResource(R.string.copy_tex)) }
                }
                plain?.let {
                    TextButton(onClick = { onCopyPlain(plain) }) { Text(stringResource(R.string.copy_plain)) }
                }
            }
        }
    }
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
