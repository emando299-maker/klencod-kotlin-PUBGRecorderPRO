package com.pubgrecorder.pro

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** حالة التسجيل المشتركة داخل العملية (Activity + الخدمات). */
object RecorderState {
    const val IDLE = 0
    const val RECORDING = 1
    const val PAUSED = 2

    @Volatile var state = IDLE
        private set
    @Volatile var elapsedProvider: (() -> Long)? = null

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(Int) -> Unit>()

    fun add(l: (Int) -> Unit) { listeners.add(l) }
    fun remove(l: (Int) -> Unit) { listeners.remove(l) }
    fun update(s: Int) {
        state = s
        if (s == IDLE) elapsedProvider = null
        main.post { listeners.forEach { it(s) } }
    }
    fun elapsed(): Long = elapsedProvider?.invoke() ?: 0L
}
