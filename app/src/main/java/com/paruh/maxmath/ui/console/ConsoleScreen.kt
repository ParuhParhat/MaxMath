@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.paruh.maxmath.ui.console

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.paruh.maxmath.R
import com.paruh.maxmath.engine.OctaveClient
import com.paruh.maxmath.engine.OctaveFailure
import com.paruh.maxmath.engine.OctaveFailureCode
import com.paruh.maxmath.ui.components.FeedbackTextButton
import com.paruh.maxmath.ui.components.LatexResult
import com.paruh.maxmath.ui.icons.AppIcons
import com.paruh.maxmath.ui.theme.MathMonoStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ConsoleScreen(
    onBack: () -> Unit,
    onOpenVariable: (String) -> Unit = {},
    onOpenPlot: () -> Unit = {},
    viewModelOverride: ConsoleViewModel? = null,
) {
    val context = LocalContext.current
    val vm: ConsoleViewModel = viewModelOverride ?: viewModel(
        factory = viewModelFactory {
            initializer {
                ConsoleViewModel(OctaveClient(context.applicationContext))
            }
        },
    )
    val state by vm.state.collectAsState()
    val store = remember { ScriptStore(context.applicationContext) }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var input by rememberSaveable { mutableStateOf("") }
    var history by rememberSaveable { mutableStateOf(listOf<String>()) }
    var historyIndex by rememberSaveable { mutableIntStateOf(-1) }
    val symbolicHint = stringResource(R.string.console_symbolic_hint)

    ConsoleScaffold(
        selectedTab = tab,
        onTabSelected = { tab = it },
        onBack = onBack,
    ) {
        when (tab) {
            0 -> ConsoleTab(
                state = state,
                input = input,
                onInputChange = { input = it },
                onSubmit = {
                    val cmd = input
                    input = ""
                    history = (listOf(cmd) + history).take(100)
                    historyIndex = -1
                    if (isSymbolicCommand(cmd)) {
                        vm.submitHint(symbolicHint)
                    } else {
                        vm.submit(cmd)
                    }
                },
                onCancel = vm::cancel,
                onHistoryPrev = {
                    if (history.isNotEmpty()) {
                        val next = (historyIndex + 1).coerceAtMost(history.size - 1)
                        historyIndex = next
                        input = history[next]
                    }
                },
                onHistoryNext = {
                    if (historyIndex > 0) {
                        historyIndex -= 1
                        input = history[historyIndex]
                    } else {
                        historyIndex = -1
                        input = ""
                    }
                },
                timeoutMs = state.timeoutMs,
                onTimeoutChange = vm::setTimeoutMs,
                onOpenPlot = onOpenPlot,
            )
            1 -> WorkspaceTab(state, vm, onOpenVariable)
            2 -> ScriptsTab(store, vm, activity = state.activity)
        }
    }
}

internal const val CONSOLE_TAB_ROW_TAG = "console_tab_row"
internal const val CONSOLE_COMMAND_INPUT_TAG = "console_command_input"
internal const val CONSOLE_PLOT_CARD_TAG = "console_plot_card"

@Composable
internal fun ConsoleScaffold(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    onBack: () -> Unit,
    contentWindowInsets: WindowInsets =
        ScaffoldDefaults.contentWindowInsets.union(WindowInsets.ime),
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.module_console)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(AppIcons.Navigation.Back, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
        contentWindowInsets = contentWindowInsets,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding),
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                modifier = Modifier.testTag(CONSOLE_TAB_ROW_TAG),
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { onTabSelected(0) },
                    text = { Text(stringResource(R.string.console_tab_console)) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { onTabSelected(1) },
                    text = { Text(stringResource(R.string.console_tab_workspace)) },
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { onTabSelected(2) },
                    text = { Text(stringResource(R.string.console_tab_scripts)) },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
internal fun ConsoleTab(
    state: ConsoleUiState,
    input: String,
    onInputChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    onHistoryPrev: () -> Unit,
    onHistoryNext: () -> Unit,
    timeoutMs: Long,
    onTimeoutChange: (Long) -> Unit,
    onOpenPlot: () -> Unit,
) {
    val listState = rememberLazyListState()
    val plot = state.plot
    val inputDescription = stringResource(R.string.console_input_hint)
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            items(state.lines) { line ->
                Text(
                    line.text,
                    style = MathMonoStyle,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    color = when (line.kind) {
                        ConsoleLineKind.CMD -> MaterialTheme.colorScheme.primary
                        ConsoleLineKind.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(vertical = 1.dp),
                )
            }
            if (plot != null) {
                item {
                    Card(
                        onClick = onOpenPlot,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .testTag(CONSOLE_PLOT_CARD_TAG),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.console_plot_ready),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    pluralStringResource(
                                        R.plurals.console_plot_axes_count,
                                        plot.axes.size,
                                        plot.axes.size,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = onOpenPlot) {
                                Icon(
                                    AppIcons.Action.ViewPlot,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.console_view_plot))
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        LaunchedEffect(state.lines.size) {
            val count = state.lines.size
            if (count > 0) listState.animateScrollToItem(count - 1)
        }

        state.failure?.let { failure ->
            ConsoleFailureCard(failure)
            Spacer(Modifier.height(6.dp))
        }

        if (state.running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(
                        when (state.activity) {
                            is ConsoleActivity.Starting -> R.string.console_starting
                            is ConsoleActivity.Running -> R.string.console_running
                            is ConsoleActivity.Cancelling -> R.string.console_cancelling
                            ConsoleActivity.Idle -> R.string.console_running
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onCancel,
                    enabled = state.activity !is ConsoleActivity.Cancelling,
                ) {
                    Icon(
                        AppIcons.Action.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.cancel))
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.console_timeout),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                listOf(30_000L to "30s", 120_000L to "120s", 300_000L to "300s").forEach { (ms, label) ->
                    TextButton(
                        onClick = { onTimeoutChange(ms) },
                        enabled = timeoutMs != ms,
                    ) {
                        Text(label, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onHistoryPrev) {
                Icon(
                    AppIcons.Action.HistoryPrevious,
                    contentDescription = stringResource(R.string.console_history_previous),
                )
            }
            IconButton(onClick = onHistoryNext) {
                Icon(
                    AppIcons.Action.HistoryNext,
                    contentDescription = stringResource(R.string.console_history_next),
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier
                    .weight(1f)
                    .testTag(CONSOLE_COMMAND_INPUT_TAG)
                    .semantics { contentDescription = inputDescription },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                singleLine = false,
                minLines = 1,
                maxLines = 4,
            )
            Spacer(Modifier.width(6.dp))
            Button(
                onClick = onSubmit,
                enabled = state.activity is ConsoleActivity.Idle && input.isNotBlank(),
            ) {
                Icon(
                    AppIcons.Action.Run,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.console_run))
            }
        }
    }
}

@Composable
private fun WorkspaceTab(
    state: ConsoleUiState,
    vm: ConsoleViewModel,
    onOpenVariable: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.console_workspace, state.workspace.size),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = vm::refreshWorkspace, enabled = !state.running) {
                Icon(AppIcons.Action.Refresh, contentDescription = stringResource(R.string.console_refresh))
            }
            TextButton(
                onClick = { vm.clearVariable("") },
                enabled = !state.running,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                ),
            ) {
                Icon(
                    AppIcons.Action.ClearAll,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.console_clear_all))
            }
        }
        if (state.workspace.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.console_workspace_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                items(state.workspace, key = { it.name }) { v ->
                    Card(
                        onClick = {
                            if (!state.running) {
                                vm.openVariable(v.name)
                                onOpenVariable(v.name)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(v.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${v.className}  ${v.dims.joinToString("×")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                formatBytes(v.bytes),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            IconButton(
                                onClick = { vm.clearVariable(v.name) },
                                enabled = !state.running,
                                colors = IconButtonDefaults.iconButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                    disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                ),
                            ) {
                                Icon(
                                    AppIcons.Action.Delete,
                                    contentDescription = stringResource(R.string.console_delete_var),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScriptsTab(store: ScriptStore, vm: ConsoleViewModel, activity: ConsoleActivity) {
    val context = LocalContext.current
    var scripts by remember { mutableStateOf(store.list()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var content by remember { mutableStateOf(TextFieldValue()) }
    var errorLine by remember { mutableStateOf<Int?>(null) }
    val editorScroll = rememberScrollState()
    val gutterScroll = rememberScrollState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val lineHeightPx = with(density) { 22.dp.toPx() }
    val scope = rememberCoroutineScope()
    val cursorPosition = remember(content.text, content.selection.start) {
        scriptCursorPosition(content.text, content.selection.start)
    }
    LaunchedEffect(editorScroll.value, gutterScroll.maxValue) {
        gutterScroll.scrollTo(editorScroll.value.coerceAtMost(gutterScroll.maxValue))
    }
    fun reload() {
        scripts = store.list()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = store.importFrom(context, uri)
            if (name != null) {
                selected = name
                val text = store.read(name)
                content = TextFieldValue(text, TextRange(text.length))
                reload()
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            selected?.let { store.exportTo(context, it, uri) }
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("text/plain", "application/octet-stream")) },
                enabled = activity is ConsoleActivity.Idle,
            ) {
                Icon(
                    AppIcons.Action.Import,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.console_import))
            }
            OutlinedButton(
                onClick = {
                    selected?.let { name -> exportLauncher.launch(name) }
                },
                enabled = selected != null && activity is ConsoleActivity.Idle,
            ) {
                Icon(
                    AppIcons.Action.Export,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.console_export))
            }
            OutlinedButton(
                onClick = {
                    var name = "script.m"
                    var i = 1
                    while (scripts.any { it.name == name }) {
                        name = "script$i.m"
                        i++
                    }
                    store.save(name, "% $name\n")
                    selected = name
                    val text = store.read(name)
                    content = TextFieldValue(text, TextRange(text.length))
                    reload()
                },
                enabled = activity is ConsoleActivity.Idle,
            ) {
                Icon(
                    AppIcons.Action.NewScript,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.console_new_script))
            }
        }
        if (selected != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(selected!!, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Button(
                    onClick = {
                        val name = selected ?: return@Button
                        val saved = store.save(name, content.text)
                        errorLine = null
                        vm.runScript(saved, content.text) { failure ->
                            errorLine = failure.location?.line
                                ?: parseErrorLine(failure.diagnosticText())
                            errorLine?.let { line ->
                                scope.launch {
                                    editorScroll.scrollTo(((line - 1) * lineHeightPx).toInt().coerceAtLeast(0))
                                }
                            }
                        }
                    },
                    enabled = activity is ConsoleActivity.Idle,
                ) {
                    Icon(
                        AppIcons.Action.Run,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.console_run_script))
                }
                if (activity !is ConsoleActivity.Idle) {
                    CircularProgressIndicator(modifier = Modifier.width(22.dp).height(22.dp))
                    TextButton(
                        onClick = vm::cancel,
                        enabled = activity !is ConsoleActivity.Cancelling,
                    ) {
                        Icon(
                            AppIcons.Action.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.cancel))
                    }
                }
                IconButton(
                    onClick = {
                        selected?.let { store.delete(it) }
                        selected = null
                        content = TextFieldValue()
                        reload()
                    },
                    enabled = activity is ConsoleActivity.Idle,
                    colors = IconButtonDefaults.iconButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                        disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    ),
                ) {
                    Icon(
                        AppIcons.Action.Delete,
                        contentDescription = stringResource(R.string.console_delete_script),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (errorLine != null) {
                    Text(
                        stringResource(R.string.console_error_line, errorLine!!),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(
                        R.string.console_cursor_position,
                        cursorPosition.line,
                        cursorPosition.column,
                        cursorPosition.totalLines,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.weight(1f).fillMaxWidth().heightIn(min = 160.dp)) {
                Column(
                    modifier = Modifier
                        .verticalScroll(gutterScroll, enabled = false)
                        .padding(end = 6.dp),
                ) {
                    content.text.lines().forEachIndexed { index, _ ->
                        Text(
                            "${index + 1}",
                            style = MathMonoStyle,
                            fontSize = 12.sp,
                            lineHeight = 22.sp,
                            color = if (index + 1 == errorLine) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
                OutlinedTextField(
                    value = content,
                    onValueChange = {
                        content = it
                        errorLine = null
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(editorScroll),
                    enabled = activity is ConsoleActivity.Idle,
                    textStyle = MathMonoStyle.copy(lineHeight = 22.sp),
                )
            }
            // 草稿自动保存：停止输入 500ms 后写回沙箱，避免误触返回丢失内容。
            LaunchedEffect(selected, content.text) {
                val name = selected ?: return@LaunchedEffect
                if (content.text.isNotEmpty()) {
                    delay(500)
                    store.save(name, content.text)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                items(scripts, key = { it.name }) { s ->
                    Card(
                        onClick = {
                            selected = s.name
                            val text = store.read(s.name)
                            content = TextFieldValue(text, TextRange(text.length))
                        },
                        enabled = activity is ConsoleActivity.Idle,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    ) {
                        Row(Modifier.padding(12.dp)) {
                            Text(s.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(
                                formatBytes(s.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

internal data class ScriptCursorPosition(
    val line: Int,
    val column: Int,
    val totalLines: Int,
)

internal fun scriptCursorPosition(text: String, cursor: Int): ScriptCursorPosition {
    val safeCursor = cursor.coerceIn(0, text.length)
    val beforeCursor = text.substring(0, safeCursor)
    val lastNewline = beforeCursor.lastIndexOf('\n')
    return ScriptCursorPosition(
        line = beforeCursor.count { it == '\n' } + 1,
        column = safeCursor - lastNewline,
        totalLines = text.count { it == '\n' } + 1,
    )
}

@Composable
internal fun ConsoleFailureCard(failure: OctaveFailure) {
    var expanded by rememberSaveable(failure.code, failure.stage, failure.message) {
        mutableStateOf(false)
    }
    val context = LocalContext.current
    val diagnostic = remember(failure) { failure.diagnosticText() }
    val summary = when (failure.code) {
        OctaveFailureCode.INSTALL_FAILED -> stringResource(R.string.console_failure_install)
        OctaveFailureCode.LINK_FAILED -> stringResource(R.string.console_failure_link)
        OctaveFailureCode.START_FAILED -> stringResource(R.string.console_failure_start)
        OctaveFailureCode.TIMEOUT,
        OctaveFailureCode.CLIENT_DEADLINE,
        -> stringResource(R.string.console_failure_timeout)
        OctaveFailureCode.MEMORY_LIMIT -> stringResource(R.string.console_failure_memory)
        OctaveFailureCode.IPC_ERROR,
        OctaveFailureCode.PROTOCOL_ERROR,
        OctaveFailureCode.IO_ERROR,
        -> stringResource(R.string.console_failure_ipc)
        OctaveFailureCode.BIND_FAILED,
        OctaveFailureCode.NULL_BINDER,
        OctaveFailureCode.SERVICE_DISCONNECTED,
        -> stringResource(R.string.console_failure_service)
        OctaveFailureCode.CANCELLED -> stringResource(R.string.console_failure_cancelled)
        OctaveFailureCode.PROCESS_EXITED -> stringResource(R.string.console_failure_exited)
        else -> failure.message
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(AppIcons.Status.Warning, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.error_detail),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Crossfade(
                    targetState = expanded,
                    animationSpec = tween(durationMillis = 120),
                    label = "consoleErrorDetailIcon",
                ) { isExpanded ->
                    Icon(
                        if (isExpanded) AppIcons.Status.Collapse else AppIcons.Status.Expand,
                        contentDescription = stringResource(
                            if (isExpanded) R.string.collapse_details else R.string.expand_details,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            if (expanded) {
                Text(
                    diagnostic,
                    style = MathMonoStyle,
                    modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                )
                FeedbackTextButton(
                    label = stringResource(R.string.copy_error),
                    onClick = { copyConsoleError(context, diagnostic) },
                    icon = AppIcons.Action.Copy,
                )
            } else {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun copyConsoleError(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("Octave error", text))
}


internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.1f KB".format(bytes / 1e3)
    else -> "$bytes B"
}
