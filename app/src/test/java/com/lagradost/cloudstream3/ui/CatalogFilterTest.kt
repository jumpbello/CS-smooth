package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.ui.search.CatalogEntry
import com.lagradost.cloudstream3.ui.search.CatalogFilter
import com.lagradost.cloudstream3.ui.search.CatalogPager
import com.lagradost.cloudstream3.ui.search.CatalogSort
import com.lagradost.cloudstream3.ui.search.MediaKind
import com.lagradost.cloudstream3.ui.search.PageStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogFilterTest {
    private fun entry(
        genres: List<String>? = listOf("Action", "Sci-Fi"), year: Int? = 2020, rating: Double? = 7.0,
        name: String = "a", kind: MediaKind = MediaKind.MOVIE,
    ) = CatalogEntry(name, null, year, rating, genres, kind)

    @Test
    fun combinesTypeGenreYearRating() {
        val filter = CatalogFilter(include = setOf("Action"), yearFrom = 2020, yearTo = 2020, minRating = 7.0)
        assertTrue(filter.matches(entry()))
        assertFalse(filter.matches(entry(kind = MediaKind.SERIES)))
        assertFalse(filter.matches(entry(year = 2019)))
        assertFalse(filter.matches(entry(year = 2021)))
        assertFalse(filter.matches(entry(rating = 6.9)))
    }

    @Test
    fun genreModesAliasAndExcludeWins() {
        val both = setOf("action", "Science Fiction")
        assertTrue(CatalogFilter(include = both, matchAll = true).matches(entry()))
        assertFalse(CatalogFilter(include = both, matchAll = true).matches(entry(genres = listOf("Action"))))
        assertTrue(CatalogFilter(include = both).matches(entry(genres = listOf("Action"))))
        assertFalse(CatalogFilter(include = setOf("Action"), exclude = setOf("Action")).matches(entry()))
        assertFalse(CatalogFilter(exclude = setOf("scifi")).matches(entry()))
    }

    @Test
    fun unknownMetadataIsHiddenUnlessAsked() {
        val filter = CatalogFilter(include = setOf("Action"), yearFrom = 2000, minRating = 5.0)
        val unknown = entry(genres = null, year = null, rating = null)
        assertFalse(filter.matches(unknown))
        assertTrue(filter.copy(showIncomplete = true).matches(unknown))
        assertTrue(CatalogFilter().matches(unknown))
    }

    @Test
    fun sortPutsUnknownLast() {
        val list = listOf(entry(name = "b", year = null), entry(name = "c", year = 2001), entry(name = "a", year = 2010))
        assertEquals(listOf("a", "c", "b"), CatalogFilter(sort = CatalogSort.NEWEST).sorted(list).map { it.name })
        assertEquals(listOf("a", "b", "c"), CatalogFilter(sort = CatalogSort.TITLE).sorted(list).map { it.name })
    }

    @Test
    fun adultDetectionUsesWholeTagsAndProviderType() {
        assertTrue(NsfwGuard.isAdult(TvType.NSFW))
        assertTrue(NsfwGuard.isAdult(TvType.Movie, listOf(" Hentai ")))
        assertTrue(NsfwGuard.isAdult(TvType.Movie, providerTypes = setOf(TvType.NSFW)))
        assertFalse(NsfwGuard.isAdult(TvType.Movie, providerTypes = setOf(TvType.NSFW, TvType.Movie)))
        assertFalse(NsfwGuard.isAdult(TvType.Movie, listOf("Young Adult", "Adult Animation")))
    }

    @Test
    fun toggleControlsVisibility() {
        val before = MainAPI.settingsForProvider.enableAdult
        try {
            MainAPI.settingsForProvider.enableAdult = false
            assertFalse(NsfwGuard.allowed(TvType.NSFW, null))
            MainAPI.settingsForProvider.enableAdult = true
            assertTrue(NsfwGuard.allowed(TvType.NSFW, null))
        } finally {
            MainAPI.settingsForProvider.enableAdult = before
        }
    }

    private fun pager(pages: List<List<Int>>, pageSize: Int = 3, maxFetches: Int = 5, failAt: Int = -1): CatalogPager<Int> {
        var call = 0
        val source: suspend (Int) -> List<Int> = {
            if (call == failAt) {
                call++
                error("jaringan")
            }
            val index = call++ - if (failAt in 0 until call - 1) 1 else 0
            pages.getOrElse(index) { emptyList() }
        }
        return CatalogPager(listOf(source), { it.toString() }, { true }, pageSize, maxFetches)
    }

    @Test
    fun pagerBuffersDedupsAndEnds() = runBlocking {
        val pager = pager(listOf(listOf(1, 2), listOf(2, 3, 4), listOf(3, 4)))
        assertEquals(listOf(1, 2, 3), pager.next().items)
        val rest = pager.next()
        assertEquals(listOf(4), rest.items) // sisa buffer; halaman berulang = habis
        assertEquals(PageStatus.END, rest.status)
    }

    @Test
    fun pagerMixesEverySource() = runBlocking {
        val movies: suspend (Int) -> List<Int> = { offset -> if (offset == 0) (1..50).toList() else emptyList() }
        val anime: suspend (Int) -> List<Int> = { offset -> if (offset == 0) (101..130).toList() else emptyList() }
        val page = CatalogPager(listOf(movies, anime), { it.toString() }, { true }, pageSize = 4).next()
        assertEquals(listOf(1, 101, 2, 102), page.items)
    }

    @Test
    fun pagerStopsAtFetchLimit() = runBlocking {
        val result = pager((1..9).map { listOf(it) }, pageSize = 20, maxFetches = 5).next()
        assertEquals(5, result.items.size)
        assertEquals(PageStatus.LIMIT, result.status)
    }

    @Test
    fun pagerKeepsPartialItemsOnErrorAndRetries() = runBlocking {
        val pager = pager(listOf(listOf(1), listOf(2)), failAt = 1)
        val first = pager.next()
        assertEquals(listOf(1), first.items)
        assertEquals(PageStatus.ERROR, first.status)
        assertEquals(listOf(2), pager.next().items)
    }

    @Test
    fun pagerDoesNotSwallowCancellation() {
        val source: suspend (Int) -> List<Int> = { throw CancellationException() }
        val pager = CatalogPager(listOf(source), { it.toString() }, { true })
        assertThrows(CancellationException::class.java) { runBlocking { pager.next() } }
    }
}
