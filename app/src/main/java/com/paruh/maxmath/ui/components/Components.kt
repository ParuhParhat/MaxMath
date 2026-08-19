@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.paruh.maxmath.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.delay
import com.paruh.maxmath.R
import com.paruh.maxmath.engine.CalcResponse
import com.paruh.maxmath.ui.CalcUiState
import com.paruh.maxmath.ui.CalcActivity
import com.paruh.maxmath.ui.icons.AppIcons
import com.paruh.maxmath.ui.theme.MathMonoStyle
import com.paruh.maxmath.ui.theme.Sizing
import com.paruh.maxmath.ui.theme.Spacing

/**
 * [ModuleScaffold] 内容区的滚动状态。
 *
 * 用 CompositionLocal 而不是改 content 的签名：算完之后要把结果卡片滚进视野，
 * 而这个需求只有 ResultSection 关心，没必要让八个调用点都接一个参数。
 */
val LocalModuleScrollState = compositionLocalOf<ScrollState?> { null }

internal const val FEEDBACK_ICON_IDLE_TAG = "feedback_icon_idle"
internal const val FEEDBACK_ICON_SUCCESS_TAG = "feedback_icon_success"

@Composable
fun ModuleScaffold(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    // 用 pinned 而不是 enterAlways：内容区是普通的 verticalScroll Column 而非
    // 惰性列表，会折叠的顶栏在这种容器上手感会抖。pinned 只在内容滚动时
    // 给顶栏加一层色调容器色，足够表达层次。
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            AppIcons.Navigation.Back,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        CompositionLocalProvider(LocalModuleScrollState provides scrollState) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(scrollState)
                    .padding(Spacing.l),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                content()
            }
        }
    }
}

/**
 * 数学表达式输入。关掉自动纠错与自动大写：输入法会把 `x` 开头的式子首字母
 * 大写、把 `sin` 纠成别的词，而 Maxima 是大小写敏感的。
 */
@Composable
fun ExpressionField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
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
        keyboardOptions = MathKeyboardOptions,
    )
}

/**
 * @param keyboardType 默认 [KeyboardType.Decimal]，只适合纯数值字段（绘图区间、
 *   方位角/仰角）。极限的趋近点可以是 `inf`、方向是 `plus`/`minus`、积分上下限
 *   可以是符号表达式——那些调用点必须显式传 [KeyboardType.Text]，否则数字键盘
 *   直接把功能弄坏。
 */
@Composable
fun NumberField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Decimal,
    imeAction: ImeAction = ImeAction.Next,
    onValueChange: (String) -> Unit,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value,
        onValueChange = {
            onValueChange(
                it.filter { c ->
                    c.isDigit() || c == '.' || c == '-' || c == '+' || c == '/' || c == '^' || c.isLetter()
                },
            )
        },
        label = { Text(label) },
        modifier = modifier.width(Sizing.numberField),
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.None,
        ),
        keyboardActions = KeyboardActions(
            onNext = { focus.moveFocus(FocusDirection.Next) },
            onDone = { focus.clearFocus() },
        ),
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(label)
        IconButton(
            onClick = { onChange((value - 1).coerceAtLeast(min)) },
            enabled = value > min,
        ) {
            Icon(AppIcons.Action.Remove, contentDescription = stringResource(R.string.decrease_value, label))
        }
        Text(
            value.toString(),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(Sizing.stepperValue),
        )
        IconButton(
            onClick = { onChange((value + 1).coerceAtMost(max)) },
            enabled = value < max,
        ) {
            Icon(AppIcons.Action.Add, contentDescription = stringResource(R.string.increase_value, label))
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
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        for (r in 0 until rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (c in 0 until cols) {
                    OutlinedTextField(
                        value = cells.getOrNull(r)?.getOrNull(c) ?: "",
                        onValueChange = { onChange(r, c, it) },
                        modifier = Modifier.width(Sizing.matrixCell),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        // 单元格支持符号表达式（InputValidator 会用 MathInputParser
                        // 逐个解析），所以不能上数字键盘；真正的问题是输入法的
                        // 自动大写/纠错，关掉即可。
                        keyboardOptions = MathKeyboardOptions,
                        keyboardActions = KeyboardActions(
                            // 默认焦点顺序就是布局顺序，逐行从左到右走完整个网格。
                            onNext = { focus.moveFocus(FocusDirection.Next) },
                        ),
                    )
                }
            }
        }
    }
}

/** 运算选择。用 FlowRow：矩阵模块有 5 个选项，窄屏上 Row 会直接截断。 */
@Composable
fun <T> OpChipRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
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
        Spacer(Modifier.width(Spacing.s))
        Switch(checked = advanced, onCheckedChange = onAdvancedChange)
    }
}

/**
 * Text action with short-lived visual confirmation. The label remains stable so
 * accessibility and layout do not jump; only the leading icon changes shape.
 */
@Composable
fun FeedbackTextButton(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    feedbackIcon: ImageVector = AppIcons.Status.Success,
) {
    var feedbackToken by remember { mutableIntStateOf(0) }
    var showingFeedback by remember { mutableStateOf(false) }
    LaunchedEffect(feedbackToken) {
        if (feedbackToken == 0) return@LaunchedEffect
        delay(1_400)
        showingFeedback = false
    }
    TextButton(
        onClick = {
            onClick()
            showingFeedback = true
            feedbackToken++
        },
        modifier = modifier,
    ) {
        FeedbackActionIcon(showingFeedback, icon, feedbackIcon)
        Spacer(Modifier.width(Spacing.xs))
        Text(label)
    }
}

@Composable
internal fun FeedbackActionIcon(
    showingFeedback: Boolean,
    icon: ImageVector,
    feedbackIcon: ImageVector = AppIcons.Status.Success,
) {
    Crossfade(
        targetState = showingFeedback,
        animationSpec = tween(durationMillis = 120),
        label = "feedbackActionIcon",
    ) { confirmed ->
        Icon(
            if (confirmed) feedbackIcon else icon,
            contentDescription = null,
            modifier = Modifier
                .size(Sizing.iconSmall)
                .testTag(if (confirmed) FEEDBACK_ICON_SUCCESS_TAG else FEEDBACK_ICON_IDLE_TAG),
        )
    }
}

/**
 * 结果区。三个分支是**叠加**而不是互斥的：重算期间上一次的结果继续显示
 * （淡出到 45%），下面同时挂一张进度卡片，界面不会塌陷再展开。
 */
@Composable
fun ResultCard(
    state: CalcUiState,
    onCopyTex: (String) -> Unit,
    onCopyPlain: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(
        targetValue = if (state.loading) 0.45f else 1f,
        label = "resultAlpha",
    )
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (state.loading) {
            LoadingCard(state.activity)
        }
        state.error?.let { ErrorCard(it) }
        state.response?.let {
            ResultContent(it, onCopyTex, onCopyPlain, modifier.alpha(alpha))
        }
    }
}

@Composable
private fun LoadingCard(activity: CalcActivity) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(Spacing.l),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(Sizing.progress))
            Column {
                Text(
                    stringResource(
                        when (activity) {
                            is CalcActivity.Preparing -> R.string.engine_preparing
                            is CalcActivity.Cancelling -> R.string.engine_cancelling
                            else -> R.string.computing
                        },
                    ),
                )
            }
        }
    }
}

/**
 * 引擎错误可能是两千字符的原始 Maxima/native 输出，所以默认折叠成一行摘要。
 *
 * 摘要和完整正文必须**二选一**：两者同时渲染会让同一段文本匹配到两个节点，
 * Compose 测试里的 onNodeWithText(...).assertExists() 会因为「找到 2 个」而失败。
 */
@Composable
private fun ErrorCard(message: String) {
    // rememberSaveable：旋转屏幕不该把用户刚展开的长错误又收回去。
    var expanded by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(
            Modifier.padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    AppIcons.Status.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(Sizing.iconSmall),
                )
                Spacer(Modifier.width(Spacing.s))
                Text(
                    stringResource(R.string.error_detail),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("error_expand_toggle"),
                ) {
                    Crossfade(
                        targetState = expanded,
                        animationSpec = tween(durationMillis = 120),
                        label = "errorDetailIcon",
                    ) { isExpanded ->
                        Icon(
                            if (isExpanded) AppIcons.Status.Collapse else AppIcons.Status.Expand,
                            contentDescription = stringResource(
                                if (isExpanded) R.string.collapse_details else R.string.expand_details,
                            ),
                        )
                    }
                }
            }
            if (expanded) {
                Text(
                    message,
                    style = MathMonoStyle,
                    // heightIn 必须在外层：先限定最大高度，再让内部可滚动，
                    // 否则父级垂直滚动会给它无限高度约束并抛异常。
                    modifier = Modifier
                        .heightIn(max = Sizing.errorBodyMax)
                        .verticalScroll(rememberScrollState()),
                )
                FeedbackTextButton(
                    label = stringResource(R.string.copy_error),
                    onClick = { copyToClipboard(context, "error", message) },
                    icon = AppIcons.Action.Copy,
                )
            } else {
                Text(
                    message.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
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
    Card(modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Text(stringResource(R.string.result), style = MaterialTheme.typography.titleMedium)
            val result = response.result
            val imagePath = result?.imagePath
            val tex = result?.tex
            val plain = result?.plain
            if (imagePath != null) {
                // 绘图走 PlotViewModel，不经过这里；这个分支目前不可达，
                // 但绝不能把磁盘路径直接摆给用户看。
                Text(stringResource(R.string.result_image_saved), style = MaterialTheme.typography.bodySmall)
            } else if (tex != null) {
                LatexResult(tex, plain)
            } else if (plain != null) {
                // Maxima 的纯文本是 ASCII 排版的矩阵，必须等宽才对得齐。
                Text(plain, style = MathMonoStyle)
            }
            HorizontalDivider()
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                tex?.let {
                    FeedbackTextButton(
                        label = stringResource(R.string.copy_tex),
                        onClick = { onCopyTex(tex) },
                        icon = AppIcons.Action.Copy,
                    )
                }
                plain?.let {
                    FeedbackTextButton(
                        label = stringResource(R.string.copy_plain),
                        onClick = { onCopyPlain(plain) },
                        icon = AppIcons.Action.Copy,
                    )
                }
            }
        }
    }
}

/** 数学输入通用键盘选项：文本键盘，但关掉自动纠错与自动大写。 */
private val MathKeyboardOptions = KeyboardOptions(
    keyboardType = KeyboardType.Text,
    imeAction = ImeAction.Next,
    autoCorrectEnabled = false,
    capitalization = KeyboardCapitalization.None,
)

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    // Android 13 起系统自己会弹复制确认，应用再弹一次就是重复。
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
        Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}
