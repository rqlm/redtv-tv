package com.redtv.tv.core.common

import java.util.concurrent.atomic.AtomicBoolean

/**
 * 采集与片单回填共用的进程级写闸。
 *
 * 两条链都会写 tb_video / tb_play_line，而 tb_play_line 只有非唯一索引（幂等靠"先查已存集序号再插入"），
 * 并发窗口下 OnConflictStrategy.IGNORE 拦不住同集重复行，重复行会污染集数口径。
 */
// L4 阶段 A：拆出 :core:common 后原 internal 即模块私有，
// 而 app 侧 data/spider 就是模块外消费者——可见性随之升为 public
object SpiderWriteGate {
    private val busy = AtomicBoolean(false)

    /** 占用写闸；已被占用返回 false，调用方按"稍后再来"处理，不排队（排队会让 8 分钟预算的批次白等） */
    fun tryEnter(): Boolean = busy.compareAndSet(false, true)

    fun leave() {
        busy.set(false)
    }
}
