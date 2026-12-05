package com.pulse.app.core

import android.util.Log
import com.pulse.app.BuildConfig

/** Debug-only logging. Never pass personal data (queries, file names are fine in debug; no accounts/tokens). */
object Plog {
    private const val TAG = "Pulse"
    fun d(msg: String) { if (BuildConfig.DEBUG) Log.d(TAG, msg) }
    fun w(msg: String, t: Throwable? = null) { if (BuildConfig.DEBUG) Log.w(TAG, msg, t) }
    fun e(msg: String, t: Throwable? = null) { Log.e(TAG, msg, t) }
}
