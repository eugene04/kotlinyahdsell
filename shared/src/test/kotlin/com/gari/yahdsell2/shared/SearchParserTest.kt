package com.gari.yahdsell2.shared

import com.gari.yahdsell2.shared.search.SearchParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SearchParserTest {
    @Test
    fun pricesAndCategories() {
        val a = SearchParser.parse("used iphone under \$300")
        assertEquals(30_000, a.maxPriceCents)
        assertEquals("Phones & Tablets", a.category)
        assertEquals("iphone", a.query)

        val b = SearchParser.parse("sofa between 100 and 250")
        assertEquals(10_000, b.minPriceCents)
        assertEquals(25_000, b.maxPriceCents)
        assertEquals("Furniture", b.category)

        val c = SearchParser.parse("new car over 5k")
        assertEquals(500_000, c.minPriceCents)
        assertEquals("New", c.condition)
        assertEquals("Vehicles", c.category)

        val d = SearchParser.parse("something nice")
        assertNull(d.category)
        assertNull(d.maxPriceCents)
    }
}
