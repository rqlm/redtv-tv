package com.redtv.tv.core.data

import java.io.File
import java.io.FileOutputStream

/**
 * 开机自检的判断口径：本机片库到底要不要动。
 *
 * 单独剥成不依赖 Android 的对象，和 [[LibraryBackupGate]] 同一个理由——真正读库要 Context
 * 和库文件，JVM 单测碰不到，而"要不要把这份库挪走"恰恰是不可逆的那一步，必须钉在测试里。
 */
object LibrarySelfCheck {

    enum class Verdict {
        /** 还没有库文件（首次安装/刚清除数据）：没什么可检，Room 会从预置片库自己拷一份 */
        NO_FILE,

        /** 结构完好，照常开库 */
        HEALTHY,

        /** 坏得能确认里面没有观看进度：挪到一边让 Room 重新铺预置库，这轮才有救 */
        QUARANTINE,

        /**
         * 坏是坏了，但里面可能还留着进度：把字节原样复制一份留成残骸，再从 Room 的路上让开。
         *
         * 这一档从前叫"一个字节都不碰，只把失败喊出来等人处置"，那句话在真机上是假的（两台设备各自
         * 复现同一条链：体检喊完"没动"，0.1 秒后 Room 开库撞上损坏，DefaultDatabaseErrorHandler 直接
         * 删文件重铺包内预置片库——残骸、进度、以及那句承诺一起消失，用户零感知）。
         * 既然 Room 接手就一定会删，复制就是唯一还能保住字节的动作。
         */
        COPY_ASIDE_AND_REPORT,

        /** 自检自己没跑成（读文件/开库抛了）：同样一个字节都不碰，但别把它混写成"库已确认损坏" */
        CHECK_FAILED
    }

    /**
     * @param progressRows 读得到的进度行数；读不到（表都不在/查询抛了）时传 [ROWS_UNKNOWN]
     */
    fun verdict(
        filePresent: Boolean,
        sqliteHeaderOk: Boolean,
        integrityOk: Boolean,
        progressReadable: Boolean,
        progressRows: Int
    ): Verdict = when {
        !filePresent -> Verdict.NO_FILE
        // 连魔数都对不上就不是 SQLite 文件（拷一半断的、被人当成别的文件盖过来的）。
        // 这种字节串里读不出任何进度，挪走换一份预置库是唯一能把 App 救回来的路
        !sqliteHeaderOk -> Verdict.QUARANTINE
        integrityOk -> Verdict.HEALTHY
        // 下面两条是用户口径"先分情况"：进度可能在里面的，不能像确认无进度那样直接改名挪走。
        // 注意这条判据管的是"怎么处理字节"，不再是"动不动"——Room 那边动定比我们早，见 [[Verdict.COPY_ASIDE_AND_REPORT]]
        !progressReadable -> Verdict.COPY_ASIDE_AND_REPORT
        progressRows > 0 -> Verdict.COPY_ASIDE_AND_REPORT
        else -> Verdict.QUARANTINE
    }

    const val ROWS_UNKNOWN = -1

    /** 挪走后的文件名：带时刻、不覆盖前一次的残骸，留一份可供人工取证的原样 */
    fun quarantineName(dbName: String, stamp: String): String = "$dbName.corrupt-$stamp"

    /**
     * 残骸复制走之后给老人看得懂的那句话。四件事缺一不可：发生了什么、字节留在哪、
     * 进度还在不在、下一步去哪儿。"从备份恢复"是设置页里那个按钮的原名，改成别的说法人就找不到了。
     *
     * @param debrisName 残骸文件名；null 表示副本没复制成（磁盘放不下是最现实的一种），
     *   这句话必须自己承认残骸没留住——写一句"留在 xxx"而那个文件根本不存在，比不写更坏
     * @param progressRows 读得出的进度条数；读不到时传 [ROWS_UNKNOWN]，措辞要跟着软一档
     */
    fun recoveryNotice(debrisName: String?, progressRows: Int): String =
        "片库文件坏过一次，已用出厂片库重新装好，能正常看片；" +
            (debrisName?.let { "损坏的那份原样留在 $it。" } ?: "损坏的那份没能留下来，多半是存储空间不够。") +
            (if (progressRows == ROWS_UNKNOWN) "里面的观看进度读不出来，多半没能保住。"
             else "里面的 $progressRows 条观看进度没能保住。") +
            "想找回进度：设置 → 片库备份 → 从备份恢复。这期间不自动采集，处置后恢复。"

    /**
     * 把残骸原样复制一份留证。成功返回 null，失败返回一句原因。
     *
     * 只做复制，不删原件——删原件是调用方看到 null 之后的动作，这样"先删后拷"那种顺序错误
     * 在结构上就不可能发生，也能在 JVM 里用两个临时文件把字节逐条验穿。
     *
     * sync 不是讲究：这台机器要防的就是断电，副本还压在页缓存里没落到闪存，等于没复制。
     * 校验长度放在 sync 之后——磁盘满时最常见的形态是"写进去一半，剩下报成功"。
     */
    fun copyAside(source: File, target: File): String? {
        if (!source.exists()) return "残骸文件已经不见了"
        if (target.exists()) return "同名残骸已存在，不覆盖上一次的现场"
        return runCatching {
            source.inputStream().use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, COPY_BUFFER_SIZE)
                    output.flush()
                    output.fd.sync()
                }
            }
            if (target.length() != source.length()) {
                error("副本字节数对不上：${target.length()} ≠ ${source.length()}")
            }
            null
        }.getOrElse { e ->
            // 半途而废的副本比没有副本更坏：它顶着一个可信的名字，内容却只有半份
            runCatching { target.delete() }
            e.message ?: e.javaClass.simpleName
        }
    }

    private const val COPY_BUFFER_SIZE = 64 * 1024

    /**
     * 不靠"打开会抛异常"来判类型：前 16 字节就是 SQLite 的魔数。
     * 读不到（文件比魔数还短）也算对不上。
     */
    fun hasSqliteHeader(file: File): Boolean = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(SQLITE_MAGIC.size)
            if (input.read(head) != SQLITE_MAGIC.size) return@runCatching false
            head.contentEquals(SQLITE_MAGIC)
        }
    }.getOrDefault(false)

    private val SQLITE_MAGIC = "SQLite format 3".toByteArray() + 0.toByte()
}
