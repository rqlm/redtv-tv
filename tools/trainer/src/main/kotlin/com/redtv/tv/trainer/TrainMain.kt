package com.redtv.tv.trainer

import com.redtv.tv.core.spider.FilterFeatures
import com.redtv.tv.core.spider.VideoNormalizer

/** 骨架版自检：共享的归一化与特征代码能不能在 JVM 侧跑起来 */
fun main() {
    val norm = VideoNormalizer.normTitle("《长津湖之水门桥 2022》")
    println("norm=$norm features=${FilterFeatures.of(norm).size}")
}
