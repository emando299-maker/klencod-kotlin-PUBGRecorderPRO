package com.pubgrecorder.pro

import android.content.Context

class AppSettings(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun b(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun i(k: String, d: Int) = sp.getInt(k, d)

    var auto: Boolean get() = b("auto", true); set(v) { sp.edit().putBoolean("auto", v).apply() }
    var res: Int get() = i("res", 720); set(v) { sp.edit().putInt("res", v).apply() }
    var fps: Int get() = i("fps", 30); set(v) { sp.edit().putInt("fps", v).apply() }
    var mbps: Int get() = i("mbps", 6); set(v) { sp.edit().putInt("mbps", v).apply() }
    /** 0 بدون، 1 لعبة، 2 ميكروفون، 3 لعبة+ميكروفون */
    var audioMode: Int get() = i("audio", 1); set(v) { sp.edit().putInt("audio", v).apply() }
    var landscape: Boolean get() = b("land", true); set(v) { sp.edit().putBoolean("land", v).apply() }
    var floating: Boolean get() = b("float", true); set(v) { sp.edit().putBoolean("float", v).apply() }
}

data class RecConfig(
    val width: Int,
    val height: Int,
    val fps: Int,
    val bitrate: Int,
    val audioMode: Int,
    val encoderName: String
)
