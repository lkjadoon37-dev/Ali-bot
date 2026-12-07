package com.priceaction.ai.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PriceAxisLabelParserTest {
    @Test fun parsesFiveDecimalForexQuotes() {
        assertEquals(1.23456, PriceAxisLabelParser.parse("1.23456")!!, 1e-8)
    }

    @Test fun parsesTwoDecimalQuotes() {
        assertEquals(2350.50, PriceAxisLabelParser.parse("2,350.50")!!, 1e-8)
        assertEquals(2350.50, PriceAxisLabelParser.parse("2350.50")!!, 1e-8)
        assertEquals(123.45, PriceAxisLabelParser.parse("123.45")!!, 1e-8)
    }

    @Test fun rejectsTimesIntegersAndMalformedNumbers() {
        assertNull(PriceAxisLabelParser.parse("12:34"))
        assertNull(PriceAxisLabelParser.parse("1234"))
        assertNull(PriceAxisLabelParser.parse("1.234.56"))
        assertNull(PriceAxisLabelParser.parse("Price"))
    }
}
