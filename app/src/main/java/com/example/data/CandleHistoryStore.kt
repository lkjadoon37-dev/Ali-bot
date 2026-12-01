package com.example.data

import android.content.Context
import com.example.model.Candle
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Stores only validated OHLC values locally; no screen images are saved. */
class CandleHistoryStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "quotex_candle_history_v1",
        Context.MODE_PRIVATE
    )

    @Synchronized
    fun update(pairName: String, incoming: List<Candle>): List<Candle> {
        val normalizedPair = pairName.trim().uppercase(Locale.US)
        if (normalizedPair.isBlank() || incoming.isEmpty()) return emptyList()

        val safePairKey = normalizedPair.replace(Regex("[^A-Z0-9]+"), "_").trim('_')
        val key = "pair_" + safePairKey
        val existing = readCandles(key)
        val merged = CandleHistoryBuffer.merge(existing, incoming)
        if (merged != existing) {
            writeCandles(key, merged)
            preferences.edit().putString(key + "_name", normalizedPair).commit()
        }
        return merged
    }

    private fun readCandles(key: String): List<Candle> {
        val raw = preferences.getString(key, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val candle = Candle(
                        index = size,
                        open = item.optDouble("o", Double.NaN),
                        high = item.optDouble("h", Double.NaN),
                        low = item.optDouble("l", Double.NaN),
                        close = item.optDouble("c", Double.NaN)
                    )
                    if (
                        candle.open.isFinite() && candle.high.isFinite() &&
                        candle.low.isFinite() && candle.close.isFinite() &&
                        candle.open > 0.0 && candle.high > 0.0 &&
                        candle.low > 0.0 && candle.close > 0.0 &&
                        candle.high >= maxOf(candle.open, candle.close) &&
                        candle.low <= minOf(candle.open, candle.close) &&
                        candle.high > candle.low
                    ) add(candle)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeCandles(key: String, candles: List<Candle>) {
        val array = JSONArray()
        candles.takeLast(300).forEach { candle ->
            array.put(
                JSONObject()
                    .put("o", candle.open)
                    .put("h", candle.high)
                    .put("l", candle.low)
                    .put("c", candle.close)
            )
        }
        preferences.edit().putString(key, array.toString()).commit()
    }
}
