@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.paruh.maxmath.ui.console

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.components.FeedbackTextButton
import com.paruh.maxmath.ui.components.LatexResult
import com.paruh.maxmath.ui.icons.AppIcons
import com.paruh.maxmath.ui.theme.MathMonoStyle
import com.paruh.maxmath.ui.theme.Sizing
import com.paruh.maxmath.ui.theme.Spacing

internal const val VARIABLE_DETAIL_VALUE_TAG = "variable_detail_value"
internal const val OCTAVE_PLOT_SCREEN_TAG = "octave_plot_screen"

@Composable
fun VariableDetailScreen(
    state: ConsoleUiState,
    viewModel: ConsoleViewModel,
    onBack: () -> Unit,
) {
    val name = state.selectedVariableName
    val variable = state.workspace.firstOrNull { it.name == name }
    val previewText = state.previewText
    val previewJson = state.previewJson
    val context = LocalContext.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name ?: stringResource(R.string.console_variable_details)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            AppIcons.Navigation.Back,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (variable == null) {
                Text(stringResource(R.string.console_variable_missing))
                return@Column
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(variable.name, style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${variable.className}  ${variable.dims.joinToString("×")}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        formatBytes(variable.bytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.running) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.console_loading_variable))
                }
            }
            state.failure?.let { ConsoleFailureCard(it) }
            if (!state.running && state.failure != null) {
                Button(onClick = viewModel::retrySelectedVariable) {
                    Icon(
                        AppIcons.Action.Retry,
                        contentDescription = null,
                        modifier = Modifier.size(Sizing.iconSmall),
                    )
                    Spacer(Modifier.width(Spacing.xs))
                    Text(stringResource(R.string.console_retry))
                }
            }
            if (previewText != null) {
                Card(
                    Modifier
                        .fillMaxWidth()
                        .testTag(VARIABLE_DETAIL_VALUE_TAG),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.console_preview),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (previewJson != null) {
                                Text(stringResource(R.string.console_latex))
                                Spacer(Modifier.width(6.dp))
                                Switch(
                                    checked = state.showLatex,
                                    onCheckedChange = { viewModel.toggleLatex() },
                                )
                            }
                        }
                        if (state.showLatex && previewJson != null) {
                            val tex = OctaveLatex.fromValueJson(previewJson)
                            if (tex != null) LatexResult(tex, previewText) else Text(previewText, style = MathMonoStyle)
                        } else {
                            Text(previewText, style = MathMonoStyle)
                        }
                        if (state.preview?.truncated == true) {
                            Text(
                                stringResource(R.string.console_preview_truncated),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FeedbackTextButton(
                            label = stringResource(R.string.console_copy_value),
                            onClick = { copyVariable(context, name.orEmpty(), previewText) },
                            icon = AppIcons.Action.Copy,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun OctavePlotScreen(
    state: ConsoleUiState,
    onBack: () -> Unit,
    scrollState: androidx.compose.foundation.ScrollState? = null,
) {
    val plot = state.plot
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.console_plot_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            AppIcons.Navigation.Back,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        if (plot == null) {
            Text(
                stringResource(R.string.console_no_plot),
                modifier = Modifier.padding(padding).padding(16.dp),
            )
        } else {
            val plotScroll = scrollState ?: rememberScrollState()
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 12.dp)
                    .verticalScroll(plotScroll)
                    .testTag(OCTAVE_PLOT_SCREEN_TAG),
            ) {
                OctavePlotPanel(
                    plot,
                    Modifier.fillMaxWidth(),
                    stacked = true,
                    stackedScrollState = plotScroll,
                )
            }
        }
    }
}

private fun copyVariable(context: Context, label: String, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
}
