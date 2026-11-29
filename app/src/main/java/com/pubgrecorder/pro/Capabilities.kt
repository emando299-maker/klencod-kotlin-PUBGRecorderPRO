package com.pubgrecorder.pro

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** فحص قدرات الجهاز الفعلية: لا يُعرض إعداد إلا إذا كان المشفّر يدعمه. */
object Capabilities {
    private const val AVC = "video/avc"
    val RES = listOf(480, 720, 1080)
    val FPS = listOf(24, 30, 60)
    val MBPS = listOf(2, 4, 6, 8, 12)

    private val info: MediaCodecInfo? by lazy {
        val enc = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { ci ->
            ci.isEncoder && ci.supportedTypes.any { it.equals(AVC, true) }
        }
        enc.firstOrNull { it.isHardwareAccelerated && !it.isSoftwareOnly } ?: enc.firstOrNull()
    }
    val encoderName: String? get() = info?.name
    val isHardware: Boolean get() = info?.isHardwareAccelerated == true

    private fun vc(): MediaCodecInfo.VideoCapabilities? =
        try { info?.getCapabilitiesForType(AVC)?.videoCapabilities } catch (e: Exception) { null }

    private fun realScreen(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels, dm.heightPixels)
        }
    }

    fun dims(ctx: Context, shortTarget: Int, landscape: Boolean): Pair<Int, Int> {
        val (a, b) = realScreen(ctx)
        val longS = max(a, b)
        val shortS = min(a, b)
        val s = min(shortTarget, shortS) and 1.inv()
        val l = ((s.toDouble() * longS / shortS) / 16).roundToInt() * 16
        return if (landscape) Pair(l, s) else Pair(s, l)
    }

    fun supportedResolutions(ctx: Context, landscape: Boolean): List<Int> {
        val v = vc() ?: return emptyList()
        val shortS = realScreen(ctx).let { min(it.first, it.second) }
        return RES.filter { it <= shortS }.filter {
            val (w, h) = dims(ctx, it, landscape)
            try { v.isSizeSupported(w, h) } catch (e: Exception) { false }
        }
    }

    fun supportedFps(ctx: Context, res: Int, landscape: Boolean): List<Int> {
        val v = vc() ?: return emptyList()
        val (w, h) = dims(ctx, res, landscape)
        return FPS.filter {
            try { v.getSupportedFrameRatesFor(w, h).contains(it.toDouble()) } catch (e: Exception) { false }
        }
    }

    fun supportedBitrates(): List<Int> {
        val v = vc() ?: return emptyList()
        return MBPS.filter { v.bitrateRange.contains(it * 1_000_000) }
    }

    private fun autoPick(ctx: Context, resList: List<Int>): Pair<Int, Int> {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val gb = mi.totalMem / 1_073_741_824.0
        val wanted = when { gb < 3.5 -> 480; gb < 7.0 -> 720; else -> 1080 }
        val res = resList.filter { it <= wanted }.maxOrNull() ?: resList.first()
        val mbps = when (res) { 480 -> 2; 720 -> 6; else -> 8 }
        return Pair(res, mbps)
    }

    /** يحوّل إعدادات المستخدم إلى إعدادات مدعومة فعلياً، أو null إذا لا يوجد مشفّر مناسب. */
    fun resolve(ctx: Context, s: AppSettings): RecConfig? {
        val name = encoderName ?: return null
        val land = s.landscape
        val resList = supportedResolutions(ctx, land)
        if (resList.isEmpty()) return null
        val res: Int
        val targetMbps: Int
        val wantFps: Int
        if (s.auto) {
            val a = autoPick(ctx, resList)
            res = a.first; targetMbps = a.second; wantFps = 30
        } else {
            res = resList.filter { it <= s.res }.maxOrNull() ?: resList.first()
            targetMbps = s.mbps; wantFps = s.fps
        }
        val fpsList = supportedFps(ctx, res, land)
        val fps = if (wantFps in fpsList) wantFps else if (30 in fpsList) 30 else fpsList.firstOrNull() ?: return null
        val bl = supportedBitrates()
        val mbps = bl.filter { it <= targetMbps }.maxOrNull() ?: bl.firstOrNull() ?: return null
        val (w, h) = dims(ctx, res, land)
        return RecConfig(w, h, fps, mbps * 1_000_000, s.audioMode, name)
    }
}
