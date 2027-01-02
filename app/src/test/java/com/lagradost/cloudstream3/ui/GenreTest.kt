package com.lagradost.cloudstream3.ui

import com.lagradost.cloudstream3.ui.search.catalogGenre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GenreTest {
    @Test
    fun providerTagsMapToCatalogGenres() {
        assertEquals("Action", catalogGenre(" action "))
        assertEquals("Comedy", catalogGenre("Komedi"))
        assertEquals("Sci-Fi", catalogGenre("Science Fiction"))
        assertNull(catalogGenre("Isekai"))
    }
}
