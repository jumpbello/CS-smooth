package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.ui.search.CatalogPager
import com.lagradost.cloudstream3.ui.search.PageStatus
import com.lagradost.cloudstream3.ui.search.sourceWithFallback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CatalogSourceTest {
    @Test
    fun failedSourceDoesNotStopOthersAndIsRetried() = runBlocking {
        var calls = 0
        val flaky: suspend (Int) -> List<Int?> = {
            calls++
            if (calls == 1) error("jaringan")
            listOf(9)
        }
        val good: suspend (Int) -> List<Int?> = { offset -> if (offset == 0) listOf(1, 2, 3) else emptyList() }
        val pager = CatalogPager<Int>(listOf(flaky, good), { it.toString() }, { true }, pageSize = 2)

        val first = pager.next()
        assertEquals(listOf(1, 2), first.items)
        assertEquals(PageStatus.ERROR, first.status)

        val second = pager.next()
        assertEquals(listOf(9, 3), second.items)
        assertEquals(PageStatus.MORE, second.status)
    }

    @Test
    fun unreadableItemsStillCountTowardsOffset() = runBlocking {
        val offsets = mutableListOf<Int>()
        val source: suspend (Int) -> List<Int?> = { offset ->
            offsets.add(offset)
            when (offset) {
                0 -> listOf(1, null, 2)
                3 -> listOf(3)
                else -> emptyList()
            }
        }
        val page = CatalogPager<Int>(listOf(source), { it.toString() }, { true }, pageSize = 3).next()
        assertEquals(listOf(1, 2, 3), page.items)
        assertEquals(listOf(0, 3), offsets)
    }

    @Test
    fun sourceWithoutMatchesDoesNotUseUpFetches() = runBlocking {
        var calls = 0
        val noMatch: suspend (Int) -> List<Int?> = { offset ->
            calls++
            listOf(-offset - 1)
        }
        val good: suspend (Int) -> List<Int?> = { offset -> if (offset == 0) (1..10).toList() else emptyList() }
        val page = CatalogPager<Int>(listOf(noMatch, good), { it.toString() }, { it > 0 }, pageSize = 4).next()
        assertEquals(listOf(1, 2, 3, 4), page.items)
        assertEquals(1, calls)
    }

    @Test
    fun fallbackWorksAfterFirstPageAndKeepsItsOwnPageNumber() = runBlocking {
        var primaryCalls = 0
        val pages = mutableListOf<Int>()
        val source = sourceWithFallback<Int>(
            primary = { offset ->
                primaryCalls++
                if (offset > 0) error("server")
                (1..25).toList()
            },
            backup = { page ->
                pages.add(page)
                listOf(page * 100)
            },
            backupPageSize = 30,
        )
        assertEquals(25, source(0).size)
        assertEquals(listOf(200), source(25))
        assertEquals(listOf(300), source(26))
        assertEquals(listOf(2, 3), pages)
        assertEquals(2, primaryCalls) // setelah pindah, sumber utama tidak dicoba lagi
    }

    @Test
    fun fallbackDoesNotSwallowCancellation() {
        var backupCalls = 0
        val source = sourceWithFallback<Int>(
            primary = { throw CancellationException() },
            backup = {
                backupCalls++
                emptyList()
            },
            backupPageSize = 30,
        )
        assertThrows(CancellationException::class.java) { runBlocking { source(0) } }
        assertEquals(0, backupCalls)
    }
}
