package com.redtv.tv.trainer

import java.security.MessageDigest
import java.util.Locale

/**
 * 训练链路里被 TrainMain.kt 与 ScoreLibrary.kt 共用的一份常量与工具。
 *
 * 收单动机：`PATH_MODEL`（随包模型路径）与 `md5()` 此前在这两个文件各写一份、逐字相同，
 * 任一侧改动都会让另一侧静默漂移。这里收成一份 `internal`，两个入口都用它；
 * 由 TrainerSharedTest 钉住"整个 trainer 包里各只有一份定义"。
 */

/** 随包模型资产路径：`:train` 写它、`:scoreLibrary` 读它，口径只许这一处 */
internal const val PATH_MODEL = "app/src/main/assets/filter_model.txt"

/** 十六进制与小数都钉死 Locale.US：默认 Locale 变了会让 md5 对不上 */
internal fun md5(bytes: ByteArray): String =
    MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { String.format(Locale.US, "%02x", it) }
