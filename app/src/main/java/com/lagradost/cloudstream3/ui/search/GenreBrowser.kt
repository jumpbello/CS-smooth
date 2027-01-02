package com.lagradost.cloudstream3.ui.search

import android.app.Activity
import android.util.Log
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
import android.text.InputType
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ScrollView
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
import com.lagradost.cloudstream3.ui.NsfwGuard
import com.lagradost.cloudstream3.ui.quicksearch.QuickSearchFragment
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.Coroutines.main
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage

private data class CatalogMeta(
    @JsonProperty("name") val name: String?,
    @JsonProperty("poster") val poster: String?,
    @JsonProperty("releaseInfo") val year: String?,
    @JsonProperty("imdbRating") val rating: String?,
    @JsonProperty("genres") val genres: List<String>?,
    @JsonProperty("genre") val genre: List<String>?,
)

private data class CatalogPage(@JsonProperty("metas") val metas: List<CatalogMeta>?)

private data class AnimeTitle(@JsonProperty("romaji") val romaji: String?, @JsonProperty("english") val english: String?)
private data class AnimeCover(@JsonProperty("large") val large: String?)
private data class AnimeMedia(
    @JsonProperty("title") val title: AnimeTitle?,
    @JsonProperty("coverImage") val cover: AnimeCover?,
    @JsonProperty("seasonYear") val year: Int?,
    @JsonProperty("genres") val genres: List<String>?,
    @JsonProperty("averageScore") val score: Int?,
)
private data class AnimePage(@JsonProperty("media") val media: List<AnimeMedia>?)
private data class AnimeData(@JsonProperty("Page") val page: AnimePage?)
private data class AnimeResponse(@JsonProperty("data") val data: AnimeData?)

// pilihan terakhir, supaya kembali dari pencarian tidak mulai dari awal
private var lastFilter = CatalogFilter(include = setOf("Action"))
private var adultConfirmed = false // berlaku selama aplikasi berjalan

private fun adultEnabled() = MainAPI.settingsForProvider.enableAdult

/** Genre anime yang boleh dipilih sekarang; genre dewasa ikut kalau toggle 18+ menyala. */
private fun availableAnimeGenres(adult: Boolean) = if (adult) animeGenres + adultAnimeGenres else animeGenres

/** Daftar genre gabungan untuk panel filter. */
private fun filterGenres() =
    (catalogGenres + availableAnimeGenres(adultEnabled())).distinctBy(::normalizeGenre).sorted()

// Judul tanpa nama dikembalikan sebagai null supaya hitungan halaman di pager tetap benar.
private suspend fun cinemeta(series: Boolean, genre: String?, offset: Int): List<CatalogEntry?> {
    val kind = if (series) "series" else "movie"
    val extra = listOfNotNull(genre?.let { "genre=$it" }, offset.takeIf { it > 0 }?.let { "skip=$it" })
    val path = if (extra.isEmpty()) "" else "/" + extra.joinToString("&")
    return app.get("https://v3-cinemeta.strem.io/catalog/$kind/top$path.json")
        .parsed<CatalogPage>().metas.orEmpty().map { meta ->
            meta.name?.let { name ->
                CatalogEntry(
                    name, meta.poster, meta.year?.take(4)?.toIntOrNull(),
                    meta.rating?.toDoubleOrNull(), meta.genres ?: meta.genre,
                    if (series) MediaKind.SERIES else MediaKind.MOVIE,
                )
            }
        }
}

private data class MalImage(@JsonProperty("large_image_url") val large: String?)
private data class MalImages(@JsonProperty("jpg") val jpg: MalImage?)
private data class MalName(@JsonProperty("name") val name: String)
private data class MalDate(@JsonProperty("year") val year: Int?)
private data class MalProp(@JsonProperty("from") val from: MalDate?)
private data class MalAired(@JsonProperty("prop") val prop: MalProp?)
private data class MalAnime(
    @JsonProperty("title") val title: String?,
    @JsonProperty("title_english") val english: String?,
    @JsonProperty("images") val images: MalImages?,
    @JsonProperty("year") val year: Int?,
    @JsonProperty("aired") val aired: MalAired?,
    @JsonProperty("score") val score: Double?,
    @JsonProperty("genres") val genres: List<MalName>?,
    @JsonProperty("themes") val themes: List<MalName>?,
    @JsonProperty("explicit_genres") val explicit: List<MalName>?,
)
private data class MalPage(@JsonProperty("data") val data: List<MalAnime>?)

private suspend fun myanimelist(genre: String?, offset: Int, adult: Boolean): List<CatalogEntry?> {
    val response = app.get(malUrl(genre, offset / 25 + 1, adult))
    // batas laju / server MAL sedang gagal harus jadi error, bukan daftar kosong
    check(response.isSuccessful) { "Tenrai ${response.code}" }
    return response.parsed<MalPage>().data!!.map { anime ->
        (anime.english ?: anime.title)?.let { name ->
            CatalogEntry(
                name, anime.images?.jpg?.large,
                anime.year ?: anime.aired?.prop?.from?.year, anime.score,
                (anime.genres.orEmpty() + anime.themes.orEmpty() + anime.explicit.orEmpty())
                    .map { g -> if (g.name == "Suspense") "Thriller" else g.name },
                MediaKind.ANIME,
            )
        }
    }
}

private suspend fun anilist(genre: String?, page: Int, adult: Boolean): List<CatalogEntry?> {
    check(genre != "Erotica") { "AniList tidak punya genre Erotica" }
    val response = app.post("https://graphql.anilist.co", data = mapOf("query" to animeQuery(genre, page, adult)))
    check(response.isSuccessful) { "AniList ${response.code}" }
    return response.parsed<AnimeResponse>().data!!.page!!.media.orEmpty().map { anime ->
        (anime.title?.english ?: anime.title?.romaji)?.let { name ->
            CatalogEntry(
                name, anime.cover?.large, anime.year,
                anime.score?.let { score -> score / 10.0 }, anime.genres, MediaKind.ANIME,
            )
        }
    }
}

/** MyAnimeList dulu; kalau gagal di halaman mana pun, sumber ini pindah ke AniList. */
private fun animeSource(genre: String?, adult: Boolean): suspend (Int) -> List<CatalogEntry?> =
    sourceWithFallback<CatalogEntry?>(
        primary = { offset ->
            myanimelist(genre, offset, adult).also { Log.i("CatalogAnime", "MyAnimeList: ${it.size}") }
        },
        backup = { page -> anilist(genre, page, adult).also { Log.i("CatalogAnime", "AniList: ${it.size}") } },
        backupPageSize = 30,
        onFallback = { Log.w("CatalogAnime", "MyAnimeList gagal: $it") },
    )

/**
 * Bagian filter yang bisa dikerjakan server: satu genre per sumber. Mode OR dengan beberapa genre
 * memakai satu sumber per genre; sisanya disaring di aplikasi.
 */
private fun pagerFor(filter: CatalogFilter): CatalogPager<CatalogEntry> {
    val adult = adultEnabled()
    val wanted = filter.include.toList()
    val queries: List<String?> = when {
        wanted.isEmpty() -> listOf(null)
        filter.matchAll -> wanted.take(1)
        else -> wanted
    }
    val sources = mutableListOf<suspend (Int) -> List<CatalogEntry?>>()
    for (kind in filter.kinds) {
        val known = if (kind == MediaKind.ANIME) availableAnimeGenres(adult) else catalogGenres
        for (query in queries) {
            val genre = query?.let { q -> known.firstOrNull { normalizeGenre(it) == normalizeGenre(q) } }
            if (query != null && genre == null) continue
            if (kind == MediaKind.ANIME) {
                sources.add(animeSource(genre, adult))
            } else {
                val source: suspend (Int) -> List<CatalogEntry?> = { offset ->
                    cinemeta(kind == MediaKind.SERIES, genre, offset)
                }
                sources.add(source)
            }
        }
    }
    return CatalogPager<CatalogEntry>(
        sources,
        { "${it.kind}:${it.name.lowercase()}:${it.year}" },
        { entry ->
            filter.matches(entry) && (adultEnabled() ||
                    (entry.genres.orEmpty().none { it in hiddenAnimeGenres } && !NsfwGuard.isAdult(null, entry.genres)))
        },
    )
}

/**
 * Jelajah judul dengan multi-filter. Hasil pencarian penyedia tidak membawa data genre, jadi
 * daftarnya diambil dari katalog publik; judul yang dipilih dicari di penyedia yang terpasang.
 */
fun showGenreBrowser(activity: Activity?, tag: String? = null) {
    if (activity == null) return
    if (tag != null) {
        val adultGenre = adultAnimeGenres.firstOrNull { adultEnabled() && it.equals(tag.trim(), ignoreCase = true) }
        if (adultGenre != null) {
            lastFilter = CatalogFilter(kinds = setOf(MediaKind.ANIME), include = setOf(adultGenre))
        } else {
            val genre = catalogGenre(tag)
            if (genre == null) {
                showToast(activity.getString(R.string.genre_unknown, tag), Toast.LENGTH_LONG)
            }
            lastFilter = CatalogFilter(
                kinds = (lastFilter.kinds - MediaKind.ANIME).ifEmpty { setOf(MediaKind.MOVIE) },
                include = setOf(genre ?: "Action"),
            )
        }
    }
    if (!adultEnabled()) {
        // pilihan genre dewasa dilepas setelah toggle 18+ dimatikan
        lastFilter = lastFilter.copy(
            include = lastFilter.include - hiddenAnimeGenres,
            exclude = lastFilter.exclude - hiddenAnimeGenres,
        )
    }
    val density = activity.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).toInt()
    val dialog = Dialog(activity, R.style.DialogFullscreen)
    val items = mutableListOf<CatalogEntry>()
    var pager = pagerFor(lastFilter) // diganti setiap filter berubah; jawaban pager lama diabaikan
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
            holder.title.text = listOfNotNull(
                item.name, item.year, item.rating?.takeIf { it > 0 }?.let { "★ $it" },
            ).joinToString(" · ")
            holder.itemView.contentDescription = item.name
            holder.itemView.setOnClickListener {
                dialog.dismiss()
                QuickSearchFragment.pushSearch(activity, item.name)
            }
        }
    }

    // Chip 18+: mencari langsung di ekstensi NSFW yang dipasang pengguna.
    fun searchAdult() {
        val providers = APIHolder.apis.withLock {
            APIHolder.apis.filter { TvType.NSFW in it.supportedTypes }.map { it.name }
        }
        when {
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
            pager = pagerFor(lastFilter)
            ended = false
            loading = false
            val count = items.size
            items.clear()
            adapter.notifyItemRangeRemoved(0, count)
        }
        if (loading || ended) return
        loading = true
        status.setOnClickListener(null)
        status.setText(R.string.genre_loading)
        val mine = pager
        val filter = lastFilter
        activity.ioSafe {
            val result = mine.next()
            main {
                if (mine !== pager) return@main
                loading = false
                ended = result.status == PageStatus.END
                if (filter.sort == CatalogSort.DEFAULT) {
                    val start = items.size
                    items.addAll(result.items)
                    adapter.notifyItemRangeInserted(start, result.items.size)
                } else {
                    val all = filter.sorted(items + result.items)
                    items.clear()
                    items.addAll(all)
                    adapter.notifyDataSetChanged()
                }
                status.setText(
                    when {
                        result.status == PageStatus.ERROR -> R.string.genre_error
                        result.status == PageStatus.LIMIT -> R.string.filter_more
                        items.isEmpty() && ended -> R.string.filter_empty
                        filter.sort != CatalogSort.DEFAULT -> R.string.filter_sorted_note
                        else -> R.string.genre_source
                    }
                )
                if (result.status == PageStatus.ERROR || result.status == PageStatus.LIMIT) {
                    status.setOnClickListener { load(false) }
                }
            }
        }
    }

    fun chip(label: String, on: Boolean, checkable: Boolean = true, click: Chip.() -> Unit) =
        Chip(activity).apply {
            text = label
            id = View.generateViewId()
            isCheckable = checkable
            isChecked = on
            setOnClickListener { click() }
        }

    fun chips(single: Boolean = false) = ChipGroup(activity).apply {
        isSingleSelection = single
        setPadding(dp(12), 0, dp(12), 0)
    }

    val top = FrameLayout(activity)

    /** Panel filter. Perubahan baru berlaku setelah tombol Terapkan. */
    fun showFilters(done: () -> Unit) {
        var draft = lastFilter
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        fun heading(text: Int) = content.addView(TextView(activity).apply {
            setText(text)
            setPadding(dp(20), dp(12), dp(20), 0)
        })

        // satu ketukan: sertakan (+), ketukan kedua: kecualikan (−), ketiga: lepas
        heading(R.string.filter_genres)
        content.addView(chips().apply {
            filterGenres().forEach { genre ->
                fun label() = when (genre) {
                    in draft.include -> "+ $genre"
                    in draft.exclude -> "− $genre"
                    else -> genre
                }
                addView(chip(label(), genre in draft.include || genre in draft.exclude) {
                    draft = when (genre) {
                        in draft.include -> draft.copy(include = draft.include - genre, exclude = draft.exclude + genre)
                        in draft.exclude -> draft.copy(exclude = draft.exclude - genre)
                        else -> draft.copy(include = draft.include + genre)
                    }
                    text = label()
                    isChecked = genre in draft.include || genre in draft.exclude
                })
            }
        })
        val all = CheckBox(activity).apply {
            setText(R.string.filter_match_all)
            isChecked = draft.matchAll
        }
        content.addView(all)

        fun number(hint: Int, value: Number?, decimal: Boolean = false) = EditText(activity).apply {
            setHint(hint)
            setText(value?.toString().orEmpty())
            inputType = InputType.TYPE_CLASS_NUMBER or
                    if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_NUMBER_VARIATION_NORMAL
            isSingleLine = true
        }
        val from = number(R.string.filter_year_from, draft.yearFrom)
        val to = number(R.string.filter_year_to, draft.yearTo)
        content.addView(LinearLayout(activity).apply {
            setPadding(dp(16), 0, dp(16), 0)
            addView(from, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(to, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
        val rating = number(R.string.filter_rating, draft.minRating, decimal = true)
        content.addView(rating)

        heading(R.string.filter_sort)
        val sorts = listOf(
            R.string.filter_sort_default, R.string.filter_sort_newest,
            R.string.filter_sort_rating, R.string.filter_sort_title,
        )
        content.addView(chips(single = true).apply {
            CatalogSort.entries.forEachIndexed { index, sort ->
                addView(chip(activity.getString(sorts[index]), draft.sort == sort) {
                    isChecked = true
                    draft = draft.copy(sort = sort)
                })
            }
        })
        val incomplete = CheckBox(activity).apply {
            setText(R.string.filter_incomplete)
            isChecked = draft.showIncomplete
        }
        content.addView(incomplete)

        AlertDialog.Builder(activity, R.style.AlertDialogCustom)
            .setView(ScrollView(activity).apply { addView(content) })
            .setPositiveButton(R.string.filter_apply) { _, _ ->
                lastFilter = draft.copy(
                    matchAll = all.isChecked,
                    yearFrom = from.text.toString().toIntOrNull(),
                    yearTo = to.text.toString().toIntOrNull(),
                    minRating = rating.text.toString().toDoubleOrNull()?.coerceIn(0.0, 10.0),
                    showIncomplete = incomplete.isChecked,
                )
                done()
                load(reset = true)
            }
            .setNeutralButton(R.string.filter_reset) { _, _ ->
                lastFilter = CatalogFilter(kinds = lastFilter.kinds)
                done()
                load(reset = true)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showTop() {
        top.removeAllViews()
        val group = chips().apply { isSingleLine = true }
        val names = listOf(R.string.genre_movies, R.string.genre_series, R.string.genre_anime)
        MediaKind.entries.forEachIndexed { index, kind ->
            group.addView(chip(activity.getString(names[index]), kind in lastFilter.kinds) {
                val kinds = lastFilter.kinds.let { if (kind in it) it - kind else it + kind }
                if (kinds.isEmpty()) {
                    isChecked = true // minimal satu jenis
                } else {
                    lastFilter = lastFilter.copy(kinds = kinds)
                    load(reset = true)
                }
            })
        }
        val count = lastFilter.activeCount
        val label = activity.getString(R.string.filter_title) + if (count > 0) " ($count)" else ""
        group.addView(chip(label, count > 0, checkable = false) { showFilters(::showTop) })
        if (adultEnabled()) {
            group.addView(chip("18+", false, checkable = false) { searchAdult() })
        }
        top.addView(HorizontalScrollView(activity).apply { addView(group) })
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
    showTop()
    dialog.setContentView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        fitsSystemWindows = true
        setBackgroundColor(0xFF0B0B0F.toInt())
        addView(top)
        addView(status)
        addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    })
    dialog.show()
    load(reset = true)
}
