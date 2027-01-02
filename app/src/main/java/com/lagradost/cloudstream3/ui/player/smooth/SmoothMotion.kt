package com.lagradost.cloudstream3.ui.player.smooth

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.R
import kotlin.math.abs

/**
 * Mengalihkan keluaran video ExoPlayer ke [SmoothVideoView] saat Smooth Motion aktif,
 * dan mengembalikannya ke surface asli PlayerView saat tidak bisa dipakai.
 */
@OptIn(UnstableApi::class)
class SmoothMotion(private val host: () -> PlayerView?) : SmoothVideoView.Listener {

    /** Hanya pemutar layar penuh yang menyalakan ini; trailer tetap biasa. */
    var allowed = false

    private var player: ExoPlayer? = null
    private var view: SmoothVideoView? = null
    private var frame: ViewGroup? = null
    private var surface: Surface? = null
    private var attachedTo: Surface? = null // surface kita yang sedang dipakai decoder
    private var failed = false
    private var announce = false
    private var warnedProtected = false
    private var watchdog = Watchdog()
    private var environment = Environment()
    private var badLag = 0
    private var level = Level.OFF
    private val handler = Handler(Looper.getMainLooper())

    /** Satu baris keadaan untuk Stats, panel, dan Settings. */
    var status = "-"
        private set(value) {
            if (field != value) Log.i(TAG, "status: $value")
            field = value
        }

    private val tick = object : Runnable {
        override fun run() {
            val context = host()?.context ?: return
            val before = environment
            environment = readEnvironment(context)
            // Saat tingkatnya OFF tidak ada angka dari renderer; detik ini dihitung lancar.
            if (level == Level.OFF && watchdog.drop > 0) watch(false)
            if (environment != before) apply()
            handler.postDelayed(this, 1000)
        }
    }

    /** Decoder software tidak bisa melepas frame lebih awal, jadi videonya tidak ditahan. */
    private var softwareDecoder = false
    private val decoderListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime, decoderName: String,
            initializedTimestampMs: Long, initializationDurationMs: Long,
        ) {
            softwareDecoder = decoderName.contains("ffmpeg", ignoreCase = true)
            view?.compensate = !softwareDecoder
        }
    }

    /** Angka terakhir dari renderer; null kalau Smooth Motion tidak sedang dipakai. */
    var stats: SmoothStats? = null
        private set

    private val playerListener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) = apply()
        override fun onTracksChanged(tracks: Tracks) = apply()
        override fun onRenderedFirstFrame() = apply()
    }

    /** Ikuti zoom / geser yang diterapkan pemutar ke surface aslinya. */
    private val mirrorTransform = ViewTreeObserver.OnPreDrawListener {
        val source = host()?.videoSurfaceView
        val target = view
        if (source != null && target != null) {
            if (target.scaleX != source.scaleX) target.scaleX = source.scaleX
            if (target.scaleY != source.scaleY) target.scaleY = source.scaleY
            if (target.translationX != source.translationX) target.translationX = source.translationX
            if (target.translationY != source.translationY) target.translationY = source.translationY
        }
        true
    }

    fun setPlayer(newPlayer: ExoPlayer?) {
        if (newPlayer !== player) {
            player?.removeListener(playerListener)
            player?.removeAnalyticsListener(decoderListener)
            handler.removeCallbacks(tick)
            softwareDecoder = false
            // PlayerView sudah memasang surface aslinya ke pemutar baru.
            attachedTo = null
            host()?.videoSurfaceView?.visibility = View.VISIBLE
            player = newPlayer
            warnedProtected = false
            watchdog = Watchdog()
            badLag = 0
            stats = null
            newPlayer?.addListener(playerListener)
            newPlayer?.addAnalyticsListener(decoderListener)
            if (newPlayer != null) handler.post(tick)
        }
        apply()
    }

    /** Terapkan keadaan sekarang; aman dipanggil berkali-kali. */
    fun apply() {
        val playerView = host() ?: return
        val exo = player ?: return
        val context = playerView.context
        val wanted = SmoothSettings.isEnabled(context) || !SmoothSettings.filter(context).isNeutral
        if (!SmoothSettings.isEnabled(context)) status = "Smooth Motion mati"
        if (!allowed || failed || !wanted || !SmoothSettings.isSupported(context)) {
            detach()
            return
        }
        val size = exo.videoSize
        if (size.width <= 0 || size.height <= 0) return
        if (isProtectedOrHdr(exo)) {
            if (!warnedProtected) {
                warnedProtected = true
                DiagnosticLog.warn("Smooth Motion dilewati: video DRM atau HDR")
                showToast(R.string.smooth_motion_protected, Toast.LENGTH_SHORT)
            }
            detach()
            return
        }

        val config = decide(context) ?: run {
            detach()
            return
        }
        val target = view ?: createView(playerView) ?: return
        target.compensate = !softwareDecoder
        target.configure(size.width, size.height, config)
        val output = surface ?: return // menunggu surface OpenGL siap
        if (attachedTo !== output) {
            attachedTo = output
            announce = true
            exo.setVideoSurface(output)
            setVideoAhead(target.aheadUs)
            DiagnosticLog.info("Smooth Motion aktif: ${size.width}x${size.height}, ${SmoothSettings.load(context)}")
            playerView.videoSurfaceView?.visibility = View.INVISIBLE
            redrawIfPaused(exo)
        }
    }

    fun release() {
        detach()
        DeviceBenchmark.cancel()
        handler.removeCallbacks(tick)
        player?.removeAnalyticsListener(decoderListener)
        player?.removeListener(playerListener)
        player = null
    }

    private fun createView(playerView: PlayerView): SmoothVideoView? {
        val content = playerView.findViewById<AspectRatioFrameLayout>(
            androidx.media3.ui.R.id.exo_content_frame
        ) ?: return null
        val created = SmoothVideoView(content.context, this)
        // Indeks 0: subtitle, shutter, dan tombol tetap berada di atas video.
        content.addView(
            created, 0, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        content.viewTreeObserver.addOnPreDrawListener(mirrorTransform)
        frame = content
        view = created
        return created
    }

    /** Tingkat yang diminta pengguna (atau hasil benchmark); null = belum diukur. */
    private fun wanted(context: Context, config: SmoothConfig): Level? = when {
        config.auto -> DeviceBenchmark.tier(context)?.let { Level.entries[it] }
        config.maxSide > 1280 -> Level.QUALITY
        config.maxSide > 960 -> Level.BALANCED
        else -> Level.LITE
    }

    private fun limit(context: Context) = ceiling(
        environment, SmoothSettings.thermalProtection(context), SmoothSettings.batteryOptimization(context),
    )

    /** Pengaturan yang benar-benar dipakai; null = putar lewat jalur asli. */
    private fun decide(context: Context): SmoothConfig? {
        val config = SmoothSettings.load(context)
        val effectsOnly = SmoothSettings.filter(context).takeUnless { it.isNeutral }?.let {
            SmoothConfig(maxSide = 1920, quality = 0, auto = false, interpolate = false, filter = it)
        }
        if (!config.interpolate) {
            level = Level.OFF
            status = "Smooth Motion mati"
            return effectsOnly
        }
        val wanted = wanted(context, config)
        if (wanted == null) {
            level = Level.OFF
            status = "Mengukur kemampuan perangkat…"
            DeviceBenchmark.run(context) {
                if (DeviceBenchmark.tier(context) == 0) {
                    showToast(R.string.smooth_motion_too_slow, Toast.LENGTH_LONG)
                }
                apply()
            }
            return effectsOnly
        }
        if (!SmoothSettings.autoAdjust(context)) watchdog = Watchdog()
        val limit = limit(context)
        level = watchdog.level(wanted, limit)
        status = "Aktif: ${level.name} (diminta ${wanted.name})" +
                (if (limit < wanted) " · dibatasi panas/baterai/memori" else "") +
                (if (watchdog.drop > 0) " · diturunkan karena lambat" else "")
        return when {
            level == Level.OFF -> effectsOnly
            level == wanted && !config.auto -> config
            else -> config.copy(maxSide = level.maxSide, quality = level.quality)
        }
    }

    private fun watch(bad: Boolean) {
        val context = host()?.context ?: return
        if (!SmoothSettings.autoAdjust(context)) return
        val wanted = wanted(context, SmoothSettings.load(context)) ?: return
        val maxDrop = minOf(wanted.ordinal, limit(context).ordinal)
        if (watchdog.tick(bad, maxDrop)) {
            DiagnosticLog.warn("Smooth Motion ${if (bad) "kewalahan" else "lancar lagi"}: penurunan ${watchdog.drop} tingkat")
            apply()
        }
    }

    private fun detach() {
        stats = null
        val old = view ?: return
        if (attachedTo != null) restoreOutput()
        view = null
        surface = null
        frame?.viewTreeObserver?.removeOnPreDrawListener(mirrorTransform)
        old.release()
        frame?.removeView(old)
        frame = null
    }

    private fun restoreOutput() {
        DiagnosticLog.info("Smooth Motion dilepas, kembali ke pemutar biasa")
        attachedTo = null
        setVideoAhead(0)
        val original = host()?.videoSurfaceView ?: return
        original.visibility = View.VISIBLE
        val exo = player ?: return
        when (original) {
            is TextureView -> exo.setVideoTextureView(original)
            is SurfaceView -> exo.setVideoSurfaceView(original)
        }
        redrawIfPaused(exo)
    }

    /** Kompensasi waktu tahan: hanya renderer decoder hardware yang mendukungnya. */
    private fun setVideoAhead(aheadUs: Long) {
        val exo = player ?: return
        for (index in 0 until exo.rendererCount) {
            (exo.getRenderer(index) as? SmoothSyncVideoRenderer)?.aheadUs = aheadUs
        }
    }

    /** Setelah surface diganti saat dijeda, minta decoder menggambar ulang frame ini. */
    private fun redrawIfPaused(exo: ExoPlayer) {
        if (exo.playbackState == Player.STATE_READY && !exo.playWhenReady) {
            exo.seekTo(exo.currentPosition)
        }
    }

    /** DRM butuh surface aman, dan HDR akan pucat kalau lewat shader SDR. */
    private fun isProtectedOrHdr(exo: ExoPlayer): Boolean {
        val selected = exo.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group ->
                (0 until group.length).filter { group.isTrackSelected(it) }
                    .map { group.getTrackFormat(it) }
            }
        return (selected + listOfNotNull(exo.videoFormat)).any {
            it.drmInitData != null || it.cryptoType != C.CRYPTO_TYPE_NONE ||
                    ColorInfo.isTransferHdr(it.colorInfo)
        }
    }

    override fun onVideoSurface(surface: Surface?) {
        this.surface = surface
        if (surface == null) {
            if (attachedTo != null) restoreOutput()
        } else {
            apply()
        }
    }

    override fun onEngineError() {
        failed = true
        DiagnosticLog.error("Engine Smooth Motion gagal dibuat di perangkat ini")
        detach()
        showToast(R.string.smooth_motion_unsupported, Toast.LENGTH_LONG)
    }

    override fun onVideoAhead(aheadUs: Long) {
        if (attachedTo != null) setVideoAhead(aheadUs)
    }

    override fun onStats(stats: SmoothStats) {
        this.stats = stats
        Log.i(
            TAG, "stats source=${stats.sourceFps} shown=${stats.shownFps} skip=${stats.skipped} " +
                    "lag=${"%.0f".format(stats.lagMs)}ms render=${"%.1f".format(stats.renderMs)}ms " +
                    "${stats.width}x${stats.height}"
        )
        adapt(stats)
        // Beri tahu sekali setelah videonya benar-benar berjalan.
        if (announce && stats.interpolating && stats.sourceFps > 5) {
            announce = false
            val context = host()?.context ?: return
            showToast(
                context.getString(R.string.smooth_motion_stats, stats.sourceFps, stats.shownFps),
                Toast.LENGTH_SHORT,
            )
        }
    }

    /** Gambar tertinggal, frame terlewat, atau sinkron meleset terus dianggap buruk. */
    private fun adapt(stats: SmoothStats) {
        if (!stats.interpolating || stats.sourceFps <= 5) return
        badLag = if (abs(stats.lagMs) > 100) badLag + 1 else 0
        watch(stats.shownFps < stats.targetFps * 0.8f || stats.skipped > stats.sourceFps / 8 || badLag >= 2)
    }

    private companion object {
        const val TAG = "SmoothMotion"
    }
}
