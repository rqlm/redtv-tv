package com.redtv.tv.core.data.local

/**
 * 双检锁的锁内二次判空。
 *
 * 第二次判空不是优化，是正确性：两个线程同时看到 null 时，先拿到锁的建完并发布，
 * 后拿到锁的必须复用；少了这一眼，后一个会再建一个实例、覆盖前者，并把它连带的连接泄漏掉。
 */
internal object DoubleCheckedLocking {

    fun <T : Any> get(peek: () -> T?, publish: (T) -> Unit, create: () -> T): T =
        peek() ?: synchronized(this) {
            peek() ?: create().also(publish)
        }
}
