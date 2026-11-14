package com.redtv.tv.feature.player

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 防止 player 目录再长出“死实现”：文件写了、测试绿灯、生产代码却没引用。
 * 按文件内声明的顶层类型名判断（文件名不一定等于类名，如 PlayerContract.kt 里是 PlayerUiState）。
 */
class PlayerFeatureGuardTest {

    @Test
    fun `player 目录下每个文件都必须被生产代码引用`() {
        val playerDir = File("src/main/java/com/redtv/tv/feature/player")
        assertTrue("player 目录不存在：${playerDir.absolutePath}", playerDir.isDirectory)

        val sources = File("src/main").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

        val unused = playerDir.listFiles { f -> f.isFile && f.extension == "kt" }
            .orEmpty()
            .filter { file ->
                val declarations = DECLARATION.findAll(file.readText())
                    .map { it.groupValues[1] }
                    .toList()
                val names = declarations.ifEmpty { listOf(file.nameWithoutExtension) }
                sources.none { other ->
                    other != file && names.any { name -> other.readText().contains(name) }
                }
            }
            .map { it.name }
            .sorted()

        assertTrue("以下文件未被生产代码引用，属于死实现：$unused", unused.isEmpty())
    }

    private companion object {
        val DECLARATION = Regex(
            """^(?:(?:internal|private|public|abstract|sealed|data|enum|annotation|value|open|inner)\s+)*(?:class|object|interface)\s+(\w+)""",
            RegexOption.MULTILINE
        )
    }
}
