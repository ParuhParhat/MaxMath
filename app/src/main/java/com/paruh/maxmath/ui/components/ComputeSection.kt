package com.paruh.maxmath.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.CalcUiState
import com.paruh.maxmath.ui.icons.AppIcons
import com.paruh.maxmath.ui.theme.Sizing
import com.paruh.maxmath.ui.theme.Spacing

/**
 * 计算 / 取消动作行。
 *
 * 计算按钮的标签**恒定不变**，运行中只是置灰——不要改成在「计算」和「计算中…」
 * 之间切换：进度卡片里已经有「计算中…」，按钮再显示一遍会让同一段文本出现两个
 * 节点，Compose 测试的 onNodeWithText 会因歧义失败。
 *
 * 引擎单次求值上限 120 秒（MaximaEngine.EVAL_TIMEOUT_MS），没有取消按钮时用户
 * 只能干等，这是这轮改动里价值最高的一处。
 */
@Composable
fun ComputeActionRow(
    loading: Boolean,
    onCompute: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    computeLabel: String = stringResource(R.string.compute),
    computeIcon: ImageVector = AppIcons.Action.Compute,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(onClick = onCompute, enabled = !loading) {
            Icon(
                computeIcon,
                contentDescription = null,
                modifier = Modifier.size(Sizing.iconSmall),
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(computeLabel)
        }
        AnimatedVisibility(visible = loading) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.testTag("cancel_button"),
            ) {
                Icon(
                    AppIcons.Action.Stop,
                    contentDescription = null,
                    modifier = Modifier.size(Sizing.iconSmall),
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

/**
 * 结果区：接好剪贴板，并在一次计算落地后把结果滚进视野。
 *
 * 结果卡片在每个模块页都是最后一个元素，所以滚到 maxValue 就是滚到结果。
 */
@Composable
fun ResultSection(
    state: CalcUiState,
    modifier: Modifier = Modifier,
    scrollIntoView: Boolean = true,
) {
    val context = LocalContext.current
    val scrollState = LocalModuleScrollState.current
    // 只在「刚从运行中变成结束」时滚动：首次进入页面、或返回一个已有结果的页面
    // 都不该抢用户的滚动位置。
    var wasLoading by remember { mutableStateOf(false) }
    LaunchedEffect(state.loading) {
        val justFinished = wasLoading && !state.loading
        wasLoading = state.loading
        if (justFinished && scrollIntoView && scrollState != null) {
            // 等一帧：结果卡片这时才参与布局，maxValue 在此之前还是旧值。
            withFrameNanos { }
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }
    ResultCard(
        state = state,
        onCopyTex = { copyToClipboard(context, "tex", it) },
        onCopyPlain = { copyToClipboard(context, "plain", it) },
        modifier = modifier,
    )
}

/** 六个简单模块页共用的收尾：动作行 + 结果区。 */
@Composable
fun ComputeSection(
    state: CalcUiState,
    onCompute: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    computeLabel: String = stringResource(R.string.compute),
    computeIcon: ImageVector = AppIcons.Action.Compute,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        ComputeActionRow(
            loading = state.loading,
            onCompute = onCompute,
            onCancel = onCancel,
            computeLabel = computeLabel,
            computeIcon = computeIcon,
        )
        ResultSection(state)
    }
}
