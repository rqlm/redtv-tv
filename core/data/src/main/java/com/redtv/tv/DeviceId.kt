package com.redtv.tv

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.util.UUID

/** 设备指纹：优先 ANDROID_ID，兜底持久化随机 ID（无账号方案） */
object DeviceId {

    private const val PREF = "redtv"
    private const val KEY = "device_id"

    @SuppressLint("HardwareIds")
    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        prefs.getString(KEY, null)?.let { return it }
        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.takeIf { it.length in 8..64 }
            ?: "tv-" + UUID.randomUUID().toString().replace("-", "")
        prefs.edit().putString(KEY, id).apply()
        return id
    }
}
