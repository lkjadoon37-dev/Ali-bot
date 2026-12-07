package com.priceaction.ai.capture

/**
 * Extracts numeric price-axis ticks from OCR lines.
 *
 * Supports common 2–8 decimal quotes and US-style thousands separators.
 * It deliberately rejects integers, timestamps, and malformed mixed numbers.
 */
object PriceAxisLabelParser {
    private val pricePattern = Regex(
        "(?<![\\d.])(?:\\d{1,3}(?:,\\d{3})+|\\d{1,12})\\.\\d{2,8}(?![\\d.])"
    )

    fun parse(line: String): Double? {
        val compact = line.replace(" ", "")
        val raw = pricePattern.find(compact)?.value ?: return null
        return raw.replace(",", "").toDoubleOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
    }
}
