package com.redtv.tv.core.util

import android.util.Log
import com.redtv.tv.BuildConfig

object RedLogger {
    private const val TAG_PREFIX = "redtv"

    fun v(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.v("$TAG_PREFIX/$tag", message, throwable)
    }

    fun d(tag: String, message: String, throwable: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.d("$TAG_PREFIX/$tag", message, throwable)
    }

    fun i(tag: String, message: String, throwable: Throwable? = null) {
        Log.i("$TAG_PREFIX/$tag", message, throwable)
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        Log.w("$TAG_PREFIX/$tag", message, throwable)
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        Log.e("$TAG_PREFIX/$tag", message, throwable)
    }
}
