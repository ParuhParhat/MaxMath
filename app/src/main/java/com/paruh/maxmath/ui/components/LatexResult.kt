package com.paruh.maxmath.ui.components

import android.util.Log
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.paruh.maxmath.R
import com.paruh.maxmath.ui.theme.MathMonoStyle
import ru.noties.jlatexmath.JLatexMathDrawable
import ru.noties.jlatexmath.JLatexMathView

/**
 * Maxima tex1 输出的兼容性归一化。
 *
 * Maxima 5.49 的矩阵 tex 输出带 `\ifx...\fi` 条件宏
 * （`\ifx\endpmatrix\undefined\pmatrix{\else\begin{pmatrix}\fi`），
 * jlatexmath 不识别该条件宏，必须归一成标准 `\begin{pmatrix}`；
 * 行分隔符 `\cr` 也要换成 LaTeX 的 `\\`。
 */
object LatexNormalizer {

    fun normalize(tex: String): String = tex
        .replace(
            "\\ifx\\endpmatrix\\undefined\\pmatrix{\\else\\begin{pmatrix}\\fi",
            "\\begin{pmatrix}",
        )
        .replace(
            "\\ifx\\endpmatrix\\undefined}\\else\\end{pmatrix}\\fi",
            "\\end{pmatrix}",
        )
        .replace(Regex("\\\\ifx.*?\\\\fi"), "")
        .replace("\\cr", "\\\\")
        .trim()
}

/**
 * 结果公式渲染：优先用原生 jlatexmath 排版 LaTeX，
 * 解析失败时回退显示 Maxima 纯文本，避免原始代码直接铺在界面上。
 */
@Composable
fun LatexResult(tex: String, plain: String?, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val textColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val textSizePx = with(density) { 18.sp.toPx() }
    val drawable = remember(tex, textSizePx, textColor) {
        runCatching {
            JLatexMathDrawable.builder(LatexNormalizer.normalize(tex))
                .textSize(textSizePx)
                .color(textColor)
                .align(JLatexMathDrawable.ALIGN_CENTER)
                .build()
        }
    }
    drawable.fold(
        onSuccess = { d ->
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Center,
            ) {
                AndroidView(
                    factory = { JLatexMathView(it) },
                    update = { it.setLatexDrawable(d) },
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .testTag("latex_view"),
                )
            }
        },
        onFailure = { e ->
            Log.w("LatexResult", "latex render failed: ${e.message}", e)
            // 回退的是 Maxima 纯文本（ASCII 排版的矩阵），必须等宽才对得齐。
            Text(plain ?: tex, style = MathMonoStyle)
            Text(
                stringResource(R.string.error_latex_render_failed, e.message ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}
