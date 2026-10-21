package com.redtv.tv.trainer

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
/**
 * 常量与 md5 的"收单"守卫：`PATH_MODEL` 与 `md5()` 此前在 TrainMain.kt 与 ScoreLibrary.kt 各写一份
 * （值/实现逐字相同），任一侧改动都会让另一侧静默漂移。收进 TrainerShared.kt 后，整个 trainer 包
 * 里两条定义各只许出现一次——有人再复制一份，这里先红。
 */
class TrainerSharedTest {

    private val trainerDir: File = listOf(
        "tools/trainer/src/main/kotlin/com/redtv/tv/trainer",
        "../../tools/trainer/src/main/kotlin/com/redtv/tv/trainer"
    ).map(::File).firstOrNull { it.isDirectory }
        ?: error("找不到 trainer 源码目录，本测试须从仓库根或 trainer 模块根跑")

    private val allMainSources: String by lazy {
        trainerDir.listFiles { f -> f.isFile && f.name.endsWith(".kt") }
            ?.joinToString("\n") { it.readText(Charsets.UTF_8) }
            ?: error("trainer 源码目录为空")
    }

    @Test
    fun `PATH_MODEL 与 md5 在整个 trainer 包里各只有一份定义`() {
        val pathDecls = Regex("""const\s+val\s+PATH_MODEL\b""").findAll(allMainSources).count()
        val md5Decls = Regex("""fun\s+md5\(""").findAll(allMainSources).count()
        assertEquals("PATH_MODEL 只允许一处定义（收单后被复制就会红）", 1, pathDecls)
        assertEquals("md5 只允许一处定义（收单后被复制就会红）", 1, md5Decls)
    }

    @Test
    fun `收单后 PATH_MODEL 仍指向随包资产`() {
        assertEquals("app/src/main/assets/filter_model.txt", PATH_MODEL)
    }

    /** 与旧实现同一把尺：MD5 官方测试向量，钉死"十六进制小写、无分隔、Locale.US"没被收单带歪 */
    @Test
    fun `收单后 md5 与公开向量一致`() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", md5(ByteArray(0)))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", md5("abc".toByteArray(Charsets.UTF_8)))
    }
}
