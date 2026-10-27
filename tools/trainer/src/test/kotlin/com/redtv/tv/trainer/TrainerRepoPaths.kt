package com.redtv.tv.trainer

import java.io.File

/** 从单测工作目录上溯到仓库根（认 `settings.gradle.kts`），找不到就报错而不是猜路径 */
internal fun trainerRepoRoot(): File {
    val start = File(System.getProperty("user.dir"))
    return generateSequence(start) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: throw IllegalStateException("从 $start 上溯找不到仓库根（settings.gradle.kts）")
}

internal fun trainerRepoFile(vararg parts: String): File {
    val f = parts.fold(trainerRepoRoot()) { acc, p -> File(acc, p) }
    if (!f.isFile) throw IllegalStateException("读不到 $f")
    return f
}
