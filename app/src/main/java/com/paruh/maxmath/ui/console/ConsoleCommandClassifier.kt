package com.paruh.maxmath.ui.console

/**
 * 控制台命令分类：首版为数值专用，符号命令只给提示；错误文本行号用于
 * 脚本编辑器定位。独立成纯函数，方便单测。
 */
internal fun isSymbolicCommand(command: String): Boolean {
    val pattern = Regex(
        """^(?:[A-Za-z_][A-Za-z0-9_]*\s*=\s*)?(syms|sym|solve|dsolve|diff|limit|laplace|ilaplace|fourier|ifourier|ztrans|iztrans|int)(\s|\(|$)""",
        RegexOption.IGNORE_CASE,
    )
    return pattern.containsMatchIn(command.trim())
}

/** 从 Octave 错误文本提取行号：error: ... at line N 或 called from ... line N。 */
internal fun parseErrorLine(errorText: String): Int? {
    val regex = Regex("line\\s+(\\d+)", RegexOption.IGNORE_CASE)
    return regex.findAll(errorText).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
}
