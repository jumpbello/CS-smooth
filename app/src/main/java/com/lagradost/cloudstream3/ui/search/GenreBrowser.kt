package com.lagradost.cloudstream3.ui.search

import android.app.Activity
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.APIHolder
import androidx.appcompat.app.AlertDialog
import android.widget.FrameLayout
import android.app.Dialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fasterxml.jackson.annotation.JsonProperty
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.ui.quicksearch.QuickSearchFragment
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.Coroutines.main
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage

private data class CatalogItem(
    @JsonProperty("name") val name: String?,
    @JsonProperty("poster") val poster: String?,
    @JsonProperty("releaseInfo") val year: String?,
)

private data class CatalogPage(@JsonProperty("metas") val metas: List<CatalogItem>?)

private data class AnimeTitle(@JsonProperty("romaji") val romaji: String?, @JsonProperty("english") val english: String?)
private data class AnimeCover(@JsonProperty("large") val large: String?)
private data class AnimeMedia(
    @JsonProperty("title") val title: AnimeTitle?,
    @JsonProperty("coverImage") val cover: AnimeCover?,
    @JsonProperty("seasonYear") val year: Int?,
)
private data class AnimePage(@JsonProperty("media") val media: List<AnimeMedia>?)
private data class AnimeData(@JsonProperty("Page") val page: AnimePage?)
private data class AnimeResponse(@JsonProperty("data") val data: AnimeData?)

private const val MOVIES = 0
private const val SERIES = 1
private const val ANIME = 2
private const val ADULT = 3

// pilihan terakhir, supaya kembali dari pencarian tidak mulai dari awal
private var lastGenre = "Action"
private var lastType = MOVIES
private var lastAnimeGenre = "Action"
private var adultConfirmed = false // berlaku selama aplikasi berjalan

/**
 * Jelajah judul per genre. Hasil pencarian penyedia tidak membawa data genre, jadi daftarnya
 * diambil dari katalog Cinemeta; judul yang dipilih dicari di penyedia yang terpasang.
 */
fun showGenreBrowser(activity: Activity?, tag: String? = null) {
    if (activity == null) return
    if (tag != null) {
        val genre = catalogGenre(tag)
        if (genre == null) {
            showToast(activity.getString(R.string.genre_unknown, tag), Toast.LENGTH_LONG)
        }
        lastGenre = genre ?: "Action"
        if (lastType != SERIES) lastType = MOVIES
    }
    val density = activity.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val dialog = Dialog(activity, R.style.DialogFullscreen)
    val items = mutableListOf<CatalogItem>()
    var request = 0 // jawaban permintaan lama diabaikan
    var loading = false
    var ended = false

    val status = TextView(activity).apply {
        gravity = Gravity.CENTER
        setTextColor(Color.LTGRAY)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        isFocusable = true
    }

    class Holder(val poster: ImageView, val title: TextView, view: View) : RecyclerView.ViewHolder(view)

    val adapter = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val poster = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val title = TextView(activity).apply {
                setTextColor(Color.WHITE)
                textSize = 12f
                maxLines = 2
                minLines = 2
            }
            val view = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                isFocusable = true
                isClickable = true
                setBackgroundResource(R.drawable.outline_drawable)
                addView(poster, LinearLayout.LayoutParams(MATCH_PARENT, dp(160)))
                addView(title)
            }
            return Holder(poster, title, view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.poster.loadImage(item.poster)
            holder.title.text = listOfNotNull(item.name, item.year).joinToString(" · ")
            holder.itemView.contentDescription = item.name
            holder.itemView.setOnClickListener {
                val name = item.name ?: return@setOnClickListener
                dialog.dismiss()
                QuickSearchFragment.pushSearch(activity, name)
            }
        }
    }

    // 18+: tidak ada katalog sendiri; hanya mencari di ekstensi NSFW yang dipasang pengguna.
    fun searchAdult() {
        val providers = APIHolder.apis.withLock {
            APIHolder.apis.filter { TvType.NSFW in it.supportedTypes }.map { it.name }
        }
        when {
            !MainAPI.settingsForProvider.enableAdult -> showToast(R.string.genre_adult_disabled, Toast.LENGTH_LONG)
            providers.isEmpty() -> showToast(R.string.genre_adult_none, Toast.LENGTH_LONG)
            else -> {
                fun open() {
                    adultConfirmed = true
                    dialog.dismiss()
                    QuickSearchFragment.pushSearch(activity, null, providers.toTypedArray())
                }
                if (adultConfirmed) open() else AlertDialog.Builder(activity, R.style.AlertDialogCustom)
                    .setMessage(R.string.genre_adult_confirm)
                    .setPositiveButton(R.string.yes) { _, _ -> open() }
                    .setNegativeButton(R.string.no, null)
                    .show()
            }
        }
    }

    fun load(reset: Boolean) {
        if (reset) {
            request++
            ended = false
            loading = false
            val count = items.size
            items.clear()
            adapter.notifyItemRangeRemoved(0, count)
        }
        status.setOnClickListener(null)
        if (lastType == ADULT) {
            status.setText(R.string.genre_adult_hint)
            status.setOnClickListener { searchAdult() }
            return
        }
        if (loading || ended) return
        loading = true
        val mine = request
        val type = lastType
        val genre = lastGenre
        val animeGenre = lastAnimeGenre
        val count = items.size
        status.setText(R.string.genre_loading)
        activity.ioSafe {
            val page = try {
                if (type == ANIME) {
                    app.post("https://graphql.anilist.co", data = mapOf("query" to animeQuery(animeGenre, count / 30 + 1)))
                        .parsed<AnimeResponse>().data?.page?.media.orEmpty().map {
                            CatalogItem(it.title?.english ?: it.title?.romaji, it.cover?.large, it.year?.toString())
                        }
                } else {
                    val kind = if (type == SERIES) "series" else "movie"
                    val skip = if (count == 0) "" else "&skip=$count"
                    app.get("https://v3-cinemeta.strem.io/catalog/$kind/top/genre=$genre$skip.json")
                        .parsed<CatalogPage>().metas.orEmpty()
                }
            } catch (e: Exception) {
                logError(e)
                null
            }
            main {
                if (mine != request) return@main
                loading = false
                if (page == null) {
                    status.setText(R.string.genre_error)
                    status.setOnClickListener { load(false) }
                    return@main
                }
                ended = page.isEmpty()
                val start = items.size
                items.addAll(page)
                adapter.notifyItemRangeInserted(start, page.size)
                status.setText(if (type == ANIME) R.string.genre_source_anime else R.string.genre_source)
            }
        }
    }

    fun chipRow(names: List<String>, selected: Int, pick: (Int) -> Unit): View {
        val group = ChipGroup(activity).apply {
            isSingleSelection = true
            isSingleLine = true
            setPadding(dp(12), 0, dp(12), 0)
        }
        names.forEachIndexed { index, name ->
            group.addView(Chip(activity).apply {
                text = name
                id = View.generateViewId()
                isCheckable = true
                isChecked = index == selected
                setOnClickListener {
                    isChecked = true
                    pick(index)
                    load(reset = true)
                }
            })
        }
        return HorizontalScrollView(activity).apply { addView(group) }
    }

    val columns = (activity.resources.displayMetrics.widthPixels / dp(120)).coerceIn(3, 8)
    val grid = RecyclerView(activity).apply {
        layoutManager = GridLayoutManager(activity, columns)
        this.adapter = adapter
        addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val manager = recyclerView.layoutManager as GridLayoutManager
                if (dy > 0 && manager.findLastVisibleItemPosition() >= items.size - columns * 2) {
                    load(reset = false)
                }
            }
        })
    }
    val types = listOf(
        activity.getString(R.string.genre_movies), activity.getString(R.string.genre_series),
        activity.getString(R.string.genre_anime), "18+",
    )
    val genres = FrameLayout(activity)
    fun showGenres() {
        genres.removeAllViews()
        when (lastType) {
            ANIME -> genres.addView(chipRow(animeGenres, animeGenres.indexOf(lastAnimeGenre)) { lastAnimeGenre = animeGenres[it] })
            ADULT -> Unit
            else -> genres.addView(chipRow(catalogGenres, catalogGenres.indexOf(lastGenre)) { lastGenre = catalogGenres[it] })
        }
    }
    showGenres()
    dialog.setContentView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        setBackgroundColor(0xFF0B0B0F.toInt())
        addView(chipRow(types, lastType) {
            lastType = it
            showGenres()
        })
        addView(genres)
        addView(status)
        addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    })
    dialog.show()
    load(reset = true)
}
