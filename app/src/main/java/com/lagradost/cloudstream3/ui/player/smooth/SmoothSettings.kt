package com.lagradost.cloudstream3.ui.player.smooth

import android.app.ActivityManager
import android.content.Context
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.R

/** Pengaturan yang dipakai renderer. */
data class SmoothConfig(
    val targetFps: Int = 60,      // 0 = ikuti layar
    val maxSide: Int = 1280,      // sisi terpanjang video saat diproses
    val quality: Int = 1,         // 0 ringan, 1 seimbang, 2 teliti
    val strength: Float = 1f,     // intensitas gerak 0..1
    val compare: Boolean = false, // kiri asli, kanan halus
    val offsetMs: Int = 0,        // koreksi sinkron; positif = video ditunda
    val auto: Boolean = true,       // mode Auto: tingkat ditentukan hasil benchmark
    val interpolate: Boolean = true, // false = hanya efek video
    val filter: VideoFilter = VideoFilter(),
)

/** Efek video dalam persen (-100..100, ketajaman 0..100); semua 0 = asli. */
data class VideoFilter(
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val warmth: Int = 0,
    val sharpness: Int = 0,
) {
    val isNeutral get() = this == VideoFilter()

    fun values() = listOf(brightness, contrast, saturation, warmth, sharpness)

    companion object {
        fun of(v: List<Int>) = VideoFilter(v[0], v[1], v[2], v[3], v[4])

        val presets = listOf(
            R.string.filter_original to VideoFilter(),
            R.string.filter_vivid to VideoFilter(contrast = 10, saturation = 30, sharpness = 20),
            R.string.filter_cinema to VideoFilter(brightness = -3, contrast = 15, saturation = -8, warmth = 15),
            R.string.filter_bright to VideoFilter(brightness = 10, contrast = -5, saturation = 5),
            R.string.filter_sharp to VideoFilter(contrast = 5, sharpness = 60),
            R.string.filter_warm to VideoFilter(warmth = 40),
            R.string.filter_cool to VideoFilter(warmth = -40),
            R.string.filter_night to VideoFilter(brightness = -8, saturation = -10, warmth = 70),
            R.string.filter_mono to VideoFilter(contrast = 10, saturation = -100),
        )
    }
}

/** Angka per detik dari renderer. */
data class SmoothStats(
    val sourceFps: Int,
    val shownFps: Int,
    val targetFps: Int,
    val skipped: Int,
    val renderMs: Float,
    val lagMs: Float,
    val width: Int,
    val height: Int,
    val passthrough: Boolean,
    val interpolating: Boolean = true,
)

object SmoothSettings {
    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(context.getString(R.string.smooth_motion_key), false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit {
            putBoolean(context.getString(R.string.smooth_motion_key), enabled)
        }
    }

    private val filterKeys = listOf(
        "video_filter_brightness", "video_filter_contrast", "video_filter_saturation",
        "video_filter_warmth", "video_filter_sharpness",
    )

    fun filter(context: Context): VideoFilter =
        VideoFilter.of(filterKeys.map { prefs(context).getInt(it, 0) })

    fun setFilter(context: Context, filter: VideoFilter) {
        prefs(context).edit {
            filterKeys.zip(filter.values()).forEach { (key, value) -> putInt(key, value) }
        }
    }

    fun autoAdjust(context: Context) = prefs(context).getBoolean("smooth_auto_adjust", true)
    fun thermalProtection(context: Context) = prefs(context).getBoolean("smooth_thermal", true)
    fun batteryOptimization(context: Context) = prefs(context).getBoolean("smooth_battery", true)

    fun load(context: Context): SmoothConfig {
        val prefs = prefs(context)
        fun number(key: Int, default: Int) =
            prefs.getString(context.getString(key), null)?.toIntOrNull() ?: default

        val mode = prefs.getString(context.getString(R.string.smooth_motion_mode_key), "auto")
        val (side, quality) = when (mode) {
            "performance" -> 960 to 0
            "balanced" -> 1280 to 1
            "quality" -> 1920 to 2
            "custom" -> number(R.string.smooth_motion_quality_key, 1280) to
                    number(R.string.smooth_motion_level_key, 1)

            else -> 1280 to 1
        }
        val filter = filter(context)
        // Efek saja: tidak perlu cari gerak, jadi diproses di resolusi penuh.
        if (!isEnabled(context)) {
            return SmoothConfig(
                maxSide = 1920, quality = 0, auto = false, interpolate = false, filter = filter,
            )
        }
        return SmoothConfig(
            filter = filter,
            targetFps = number(R.string.smooth_motion_fps_key, 60),
            maxSide = side,
            quality = quality,
            strength = prefs.getInt(
                context.getString(R.string.smooth_motion_strength_key), 100
            ) / 100f,
            compare = prefs.getBoolean(context.getString(R.string.smooth_motion_compare_key), false),
            offsetMs = prefs.getInt(context.getString(R.string.smooth_motion_offset_key), 0),
            auto = mode == null || mode == "auto",
        )
    }

    /** Engine butuh OpenGL ES 3.1 (compute shader) dan library Rust. */
    fun isSupported(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val glVersion = manager?.deviceConfigurationInfo?.reqGlEsVersion ?: 0
        return glVersion >= 0x30001 && SmoothNative.available
    }
}
