package com.lagradost.cloudstream3.ui.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class MediaKind { MOVIE, SERIES, ANIME }

enum class CatalogSort { DEFAULT, NEWEST, RATING, TITLE }

data class CatalogEntry(
    val name: String,
    val poster: String?,
    val year: Int?,
    val rating: Double?, // skala 0-10
    val genres: List<String>?,
    val kind: MediaKind,
)

fun normalizeGenre(genre: String) = (catalogGenre(genre) ?: genre.trim()).lowercase()

data class CatalogFilter(
    val kinds: Set<MediaKind> = setOf(MediaKind.MOVIE),
    val include: Set<String> = emptySet(),
    val matchAll: Boolean = false,
    val exclude: Set<String> = emptySet(),
    val yearFrom: Int? = null,
    val yearTo: Int? = null,
    val minRating: Double? = null,
    val sort: CatalogSort = CatalogSort.DEFAULT,
    val showIncomplete: Boolean = false,
) {
    val activeCount: Int
        get() = listOf(
            include.isNotEmpty(), exclude.isNotEmpty(), yearFrom != null || yearTo != null,
            minRating != null, sort != CatalogSort.DEFAULT,
        ).count { it }

    fun matches(entry: CatalogEntry): Boolean {
        if (kinds.isNotEmpty() && entry.kind !in kinds) return false
        if (include.isNotEmpty() || exclude.isNotEmpty()) {
            val own = entry.genres.orEmpty().map(::normalizeGenre).toSet()
            if (own.isEmpty()) {
                if (!showIncomplete) return false
            } else {
                if (exclude.any { normalizeGenre(it) in own }) return false
                val wanted = include.map(::normalizeGenre)
                if (wanted.isNotEmpty() && !(if (matchAll) own.containsAll(wanted) else wanted.any { it in own })) {
                    return false
                }
            }
        }
        if (yearFrom != null || yearTo != null) {
            val year = entry.year
            if (year == null) {
                if (!showIncomplete) return false
            } else if (year < (yearFrom ?: year) || year > (yearTo ?: year)) return false
        }
        if (minRating != null) {
            val rating = entry.rating
            if (rating == null) {
                if (!showIncomplete) return false
            } else if (rating < minRating) return false
        }
        return true
    }

    /** Hanya mengurutkan yang sudah dimuat. Nilai yang tidak diketahui ditaruh di akhir. */
    fun sorted(entries: List<CatalogEntry>): List<CatalogEntry> = when (sort) {
        CatalogSort.DEFAULT -> entries
        CatalogSort.NEWEST -> entries.sortedByDescending { it.year ?: Int.MIN_VALUE }
        CatalogSort.RATING -> entries.sortedByDescending { it.rating ?: -1.0 }
        CatalogSort.TITLE -> entries.sortedBy { it.name.lowercase() }
    }
}

enum class PageStatus { MORE, END, LIMIT, ERROR }

class PageResult<T>(val items: List<T>, val status: PageStatus)

/**
 * Mengisi satu halaman layar dari beberapa sumber. [sources] menerima jumlah item mentah yang
 * sudah diambil dari sumber itu; item yang tidak bisa dibaca dikembalikan sebagai null supaya
 * hitungan halamannya tetap benar. Sumber yang gagal dilewati sampai pemanggilan [next] berikutnya.
 * Ganti filter = buat pager baru, hasil pager lama diabaikan.
 */
class CatalogPager<T : Any>(
    private val sources: List<suspend (offset: Int) -> List<T?>>,
    private val key: (T) -> String,
    private val accept: (T) -> Boolean,
    private val pageSize: Int = 20,
    private val maxFetches: Int = 5,
) {
    private val offsets = IntArray(sources.size)
    private val done = BooleanArray(sources.size)
    private val seen = HashSet<String>()
    private val buffers = List(sources.size) { ArrayDeque<T>() } // per sumber, diambil bergantian
    private var turn = 0
    private val mutex = Mutex()

    suspend fun next(): PageResult<T> = mutex.withLock {
        var fetches = 0
        val failed = BooleanArray(sources.size)
        val tried = BooleanArray(sources.size)
        while (fetches < maxFetches) {
            val open = sources.indices.map { (turn + it) % sources.size }.filter { !done[it] && !failed[it] }
            // sumber tanpa stok didahulukan sekali, supaya semua jenis muncul di halaman tanpa
            // terus menunggu sumber yang isinya tidak cocok dengan filter
            val index = open.firstOrNull { buffers[it].isEmpty() && !tried[it] }
                ?: open.firstOrNull().takeIf { buffers.sumOf { it.size } < pageSize }
                ?: break
            fetches++
            tried[index] = true
            turn = index + 1
            val page = try {
                sources[index](offsets[index])
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed[index] = true
                continue
            }
            offsets[index] += page.size
            val readable = page.filterNotNull()
            var fresh = false
            for (item in readable) {
                if (!seen.add(key(item))) continue
                fresh = true
                if (accept(item)) buffers[index].addLast(item)
            }
            // kosong atau halaman berulang
            if (page.isEmpty() || (readable.isNotEmpty() && !fresh)) done[index] = true
        }
        val items = ArrayList<T>(pageSize)
        while (items.size < pageSize && buffers.any { it.isNotEmpty() }) {
            for (buffer in buffers) {
                if (items.size < pageSize) buffer.removeFirstOrNull()?.let(items::add)
            }
        }
        val status = when {
            failed.any { it } -> PageStatus.ERROR
            buffers.all { it.isEmpty() } && done.all { it } -> PageStatus.END
            items.size < pageSize && fetches >= maxFetches -> PageStatus.LIMIT
            else -> PageStatus.MORE
        }
        PageResult(items, status)
    }
}
