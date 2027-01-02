package com.lagradost.cloudstream3.ui.player.smooth

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.lagradost.cloudstream3.R

/**
 * Panel samping di dalam pemutar. Semua perubahan langsung diterapkan lewat [onChange],
 * dan video tetap terlihat di sebelahnya.
 */
fun showPlayerPanel(activity: Activity, effects: Boolean, status: () -> String = { "" }, onChange: () -> Unit) {
    val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
    val density = activity.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()

    val column = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(24))
    }

    fun label(text: CharSequence, size: Float = 13f) = TextView(activity).apply {
        this.text = text
        textSize = size
        setTextColor(Color.WHITE)
        if (size > 15f) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(4))
        column.addView(this)
    }

    fun switch(title: Int, checked: Boolean, set: (Boolean) -> Unit) = SwitchCompat(activity).apply {
        setText(title)
        setTextColor(Color.WHITE)
        isChecked = checked
        minHeight = dp(48)
        setOnCheckedChangeListener { _, value ->
            set(value)
            onChange()
        }
        column.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun chips(names: List<String>, selected: Int, pick: (Int) -> Unit): ChipGroup {
        val group = ChipGroup(activity).apply { isSingleSelection = true }
        names.forEachIndexed { index, name ->
            group.addView(Chip(activity).apply {
                text = name
                id = View.generateViewId()
                isCheckable = true
                isChecked = index == selected
                setOnClickListener {
                    isChecked = true
                    pick(index)
                    onChange()
                }
            })
        }
        column.addView(group)
        return group
    }

    fun choice(title: Int, key: Int, default: String, values: Int, names: Int) {
        label(activity.getString(title))
        val keys = activity.resources.getStringArray(values)
        val current = prefs.getString(activity.getString(key), default) ?: default
        chips(activity.resources.getStringArray(names).toList(), keys.indexOf(current)) {
            prefs.edit { putString(activity.getString(key), keys[it]) }
        }
    }

    fun boolean(key: Int) = prefs.getBoolean(activity.getString(key), false)
    fun setBoolean(key: Int): (Boolean) -> Unit = { prefs.edit { putBoolean(activity.getString(key), it) } }

    if (!effects) {
        switch(R.string.smooth_motion, SmoothSettings.isEnabled(activity)) {
            SmoothSettings.setEnabled(activity, it)
        }
        choice(
            R.string.smooth_motion_mode, R.string.smooth_motion_mode_key, "auto",
            R.array.smooth_motion_mode_values, R.array.smooth_motion_mode_short,
        )
        choice(
            R.string.smooth_motion_fps, R.string.smooth_motion_fps_key, "60",
            R.array.smooth_motion_fps_values, R.array.smooth_motion_fps_short,
        )
        switch(
            R.string.smooth_motion_compare, boolean(R.string.smooth_motion_compare_key),
            setBoolean(R.string.smooth_motion_compare_key),
        )
        switch(
            R.string.stats_for_nerds, boolean(R.string.stats_for_nerds_key),
            setBoolean(R.string.stats_for_nerds_key),
        )
        fun option(title: Int, key: String) =
            switch(title, prefs.getBoolean(key, true)) { prefs.edit { putBoolean(key, it) } }
        option(R.string.smooth_auto_adjust, "smooth_auto_adjust")
        option(R.string.smooth_thermal, "smooth_thermal")
        option(R.string.smooth_battery, "smooth_battery")
        label("${status()}\n${DeviceBenchmark.summary(activity)}", 12f)
    } else {
        label(activity.getString(R.string.video_effects_title), 18f)
        var filter = SmoothSettings.filter(activity)
        val bars = mutableListOf<Pair<SeekBar, TextView>>()
        val titles = listOf(
            R.string.filter_brightness, R.string.filter_contrast, R.string.filter_saturation,
            R.string.filter_warmth, R.string.filter_sharpness,
        ).map { activity.getString(it) }
        val mins = listOf(-100, -100, -100, -100, 0)

        fun show() = filter.values().forEachIndexed { i, value ->
            bars[i].first.progress = value - mins[i]
            bars[i].second.text = "${titles[i]}: $value"
        }

        lateinit var presets: ChipGroup
        presets = chips(
            VideoFilter.presets.map { activity.getString(it.first) },
            VideoFilter.presets.indexOfFirst { it.second == filter },
        ) {
            filter = VideoFilter.presets[it].second
            SmoothSettings.setFilter(activity, filter)
            show()
        }
        titles.indices.forEach { i ->
            val text = label("")
            val bar = SeekBar(activity).apply {
                max = 100 - mins[i]
                keyProgressIncrement = 5 // remote TV
                minimumHeight = dp(40)
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seek: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    filter = VideoFilter.of(filter.values().toMutableList().also { it[i] = progress + mins[i] })
                    text.text = "${titles[i]}: ${progress + mins[i]}"
                    presets.clearCheck()
                    SmoothSettings.setFilter(activity, filter)
                    onChange()
                }

                override fun onStartTrackingTouch(seek: SeekBar?) = Unit
                override fun onStopTrackingTouch(seek: SeekBar?) = Unit
            })
            column.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            bars.add(bar to text)
        }
        show()
    }

    val dialog = Dialog(activity, R.style.AlertDialogCustom)
    dialog.setContentView(ScrollView(activity).apply {
        background = GradientDrawable().apply {
            setColor(0xCC101014.toInt())
            cornerRadius = 24 * density
            setStroke(dp(1), 0x33FFFFFF)
        }
        addView(column)
    })
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        // Tetap layar penuh: panel ini tidak boleh memunculkan bar sistem.
        addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        val width = minOf(dp(340), activity.resources.displayMetrics.widthPixels * 9 / 10)
        setGravity(Gravity.END or Gravity.CENTER_VERTICAL)
        setLayout(width, MATCH_PARENT)
    }
    dialog.show()
}
