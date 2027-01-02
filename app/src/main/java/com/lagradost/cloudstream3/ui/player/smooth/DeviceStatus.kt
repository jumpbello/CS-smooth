package com.lagradost.cloudstream3.ui.player.smooth

import android.app.ActivityManager
import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

fun readEnvironment(context: Context): Environment {
    val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val memory = ActivityManager.MemoryInfo()
    (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
    return Environment(
        thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) power?.currentThermalStatus ?: 0 else 0,
        powerSave = power?.isPowerSaveMode == true,
        lowMemory = memory.lowMemory,
    )
}

/**
 * Mengukur engine yang sebenarnya di konteks OpenGL tersendiri, di thread latar.
 * Satu sampel = satu frame sumber: cari gerak + tiga gambar (24 → 60 fps), ditunggu sampai
 * GPU selesai. Hasilnya disimpan per versi sistem.
 */
object DeviceBenchmark {
    private const val VERSION = 1
    private const val SAMPLES = 20

    private val running = AtomicBoolean(false)
    private val cancelled = AtomicBoolean(false)
    private val waiting = mutableListOf<() -> Unit>()

    private fun key() = "$VERSION/${Build.FINGERPRINT}"
    private fun prefs(context: Context) = PreferenceManager.getDefaultSharedPreferences(context)

    /** null = belum pernah diukur di sistem ini. */
    fun tier(context: Context): Int? = prefs(context).takeIf { it.getString("smooth_bench_key", null) == key() }
        ?.getInt("smooth_bench_tier", 0)

    fun summary(context: Context): String {
        if (!SmoothSettings.isSupported(context)) return "Tier 0: perangkat tidak mendukung (butuh OpenGL ES 3.1)"
        val tier = tier(context) ?: return if (running.get()) "Sedang mengukur…" else "Belum diukur"
        return "Tier $tier · ${prefs(context).getString("smooth_bench_text", "")}"
    }

    fun cancel() = cancelled.set(true)

    /** [done] dipanggil di thread utama setelah hasil tersimpan (tidak dipanggil kalau batal). */
    fun run(context: Context, done: () -> Unit) {
        val app = context.applicationContext
        synchronized(waiting) { waiting.add(done) }
        if (!running.compareAndSet(false, true)) return
        cancelled.set(false)
        Thread({
            val result = try {
                measure()
            } catch (e: Exception) {
                DiagnosticLog.error("Benchmark gagal: ${e.message}")
                emptyList()
            }
            val finished = !cancelled.get()
            if (finished) {
                val text = result.withIndex().joinToString { (i, ms) ->
                    String.format(Locale.US, "%s %.1f ms", Level.entries[i + 1].name, ms)
                }
                val tier = tierFor(result)
                prefs(app).edit {
                    putString("smooth_bench_key", key())
                    putInt("smooth_bench_tier", tier)
                    putString("smooth_bench_text", "P95 per frame: $text")
                }
                DiagnosticLog.info("Benchmark: tier $tier, P95 $text")
                android.util.Log.i("SmoothMotion", "benchmark tier=$tier $text")
            }
            running.set(false)
            val callbacks = synchronized(waiting) { waiting.toList().also { waiting.clear() } }
            if (finished) Handler(Looper.getMainLooper()).post { callbacks.forEach { it() } }
        }, "smooth-benchmark").apply { priority = Thread.MIN_PRIORITY + 2 }.start()
    }

    /** P95 (ms) per tingkat, berhenti di tingkat pertama yang tidak lolos. */
    private fun measure(): List<Float> {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(EGL14.eglInitialize(display, IntArray(2), 0, IntArray(2), 1)) { "EGL" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40 /* ES3 */, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, IntArray(1), 0) && configs[0] != null) { "EGL config" }
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1920, EGL14.EGL_HEIGHT, 1080, EGL14.EGL_NONE), 0,
        )
        try {
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "EGL current" }
            val results = mutableListOf<Float>()
            for (level in Level.entries.drop(1)) {
                if (cancelled.get()) break
                val ms = measureLevel(level) ?: break
                results.add(ms)
                if (ms > BENCHMARK_BUDGET_MS) break
            }
            return results
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }

    private fun measureLevel(level: Level): Float? {
        val width = level.maxSide
        val height = level.maxSide * 9 / 16
        val engine = SmoothNative.create(width, height, level.quality, false)
        if (engine == 0L) return null
        // dua frame berisi kotak-kotak acak yang bergeser, supaya pencarian gerak bekerja
        val random = Random(1)
        val cells = IntArray(128 * 128) { random.nextInt(256) }
        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        textures.forEachIndexed { index, texture ->
            val pixels = ByteBuffer.allocateDirect(width * height * 4)
            for (y in 0 until height) for (x in 0 until width) {
                val v = cells[((y / 12) and 127) * 128 + (((x + index * 14) / 12) and 127)].toByte()
                pixels.put(v).put(v).put(v).put(-1)
            }
            pixels.position(0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels,
            )
        }
        val times = mutableListOf<Float>()
        var due = System.nanoTime()
        try {
            for (i in 0 until SAMPLES + 3) { // tiga pertama pemanasan shader
                if (cancelled.get()) return null
                val began = System.nanoTime()
                due += 41_666_667
                SmoothNative.pushFrame(engine, textures[i % 2], 1f, 0f, 0f, 1f, 0f, 0f, due, true)
                for (step in 1..3) {
                    SmoothNative.render(
                        engine, 0, due - 41_666_667 * (3 - step) / 3, 0, 0, width, height,
                        1f, 0f, 0f, 1f, 0f, 0f, 1, 1f,
                    )
                }
                GLES20.glFinish()
                if (i >= 3) times.add((System.nanoTime() - began) / 1e6f)
                Thread.sleep(8) // beri GPU napas untuk video yang sedang diputar
            }
        } finally {
            SmoothNative.destroy(engine)
            GLES20.glDeleteTextures(2, textures, 0)
        }
        times.sort()
        return times[(times.size * 95 / 100).coerceAtMost(times.size - 1)]
    }
}
