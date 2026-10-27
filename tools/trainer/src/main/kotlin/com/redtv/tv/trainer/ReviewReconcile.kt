package com.redtv.tv.trainer

/** 收口四态（spec §9.3）：一句"不留"要等台账、派生表、asset 库、设备四处都对上才算落地 */
object ReviewReconcile {

    data class Result(
        /** 台账说了不留，但 asset 还活着或派生表没写上——本轮必须处理完 */
        val debt: List<String>,
        /** 三处都清了，设备上还活着——等装机，不许反复清 */
        val pendingInstall: List<String>,
        /** 四处都清了 */
        val effective: List<String>,
        /** asset 还活着、设备上曾经有过又没了：装机/覆盖升级会把这一部复活 */
        val assetLiveDevicePurged: List<String>
    ) {
        val clear: Boolean get() = debt.isEmpty()
    }

    fun compute(
        negatives: List<TitleYearPair>,
        assetLiveKeys: Set<String>,
        deviceLiveKeys: Set<String>,
        deviceKnownKeys: Set<String>,
        tsvKeys: Set<String>
    ): Result {
        val debt = ArrayList<String>()
        val pendingInstall = ArrayList<String>()
        val effective = ArrayList<String>()
        val negativeKeys = HashSet<String>()
        for (p in negatives) {
            val k = mergeKey(p.title, p.year)
            negativeKeys.add(k)
            when {
                k in assetLiveKeys || k !in tsvKeys -> debt.add(k)
                k in deviceLiveKeys -> pendingInstall.add(k)
                else -> effective.add(k)
            }
        }
        val hint = (assetLiveKeys - negativeKeys)
            .filter { it in deviceKnownKeys && it !in deviceLiveKeys }
            .sorted()
        return Result(debt.sorted(), pendingInstall.sorted(), effective.sorted(), hint)
    }
}
