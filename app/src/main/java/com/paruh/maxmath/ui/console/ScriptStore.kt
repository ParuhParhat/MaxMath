package com.paruh.maxmath.ui.console

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * 脚本仓库：Octave 运行沙箱内的 .m 文件。
 * SAF 导入/导出由界面层调用 [importFrom]/[exportTo] 完成，运行目录始终固定。
 */
class ScriptStore(context: Context) {

    private val scriptsDir = File(context.filesDir, "octave/work/scripts").apply { mkdirs() }

    data class ScriptFile(val name: String, val size: Long, val modified: Long)

    fun list(): List<ScriptFile> =
        scriptsDir.listFiles { f -> f.isFile && f.extension == "m" }
            ?.map { ScriptFile(it.name, it.length(), it.lastModified()) }
            ?.sortedByDescending { it.modified }
            ?: emptyList()

    fun read(name: String): String {
        val f = file(name) ?: return ""
        return if (f.exists()) f.readText() else ""
    }

    fun save(name: String, content: String): String {
        val safe = sanitize(name)
        File(scriptsDir, safe).writeText(content)
        return safe
    }

    fun delete(name: String) {
        file(name)?.delete()
    }

    /** 通过 SAF 导入：把外部文件内容复制进沙箱（保留原文件名）。 */
    fun importFrom(context: Context, uri: Uri): String? {
        val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null }
            ?: return null
        val safe = sanitize(name)
        val target = File(scriptsDir, safe)
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        return safe
    }

    /** 通过 SAF 导出：把沙箱脚本内容写到用户选择的 URI。 */
    fun exportTo(context: Context, name: String, uri: Uri): Boolean {
        val f = file(name) ?: return false
        context.contentResolver.openOutputStream(uri)?.use { output ->
            f.inputStream().use { input -> input.copyTo(output) }
        } ?: return false
        return true
    }

    private fun file(name: String): File? {
        val safe = sanitize(name)
        val f = File(scriptsDir, safe)
        return if (f.exists()) f else null
    }

    private fun sanitize(name: String): String {
        val safe = name.replace(Regex("[^A-Za-z0-9_.\\-]"), "_")
        return safe.ifBlank { "script.m" }.let {
            if (it.endsWith(".m")) it else "$it.m"
        }
    }
}
