
package com.example.analysis

import com.example.model.Candle

data class MomentumDivergenceResult(
    val bullish: Boolean = false,
    val bearish: Boolean = false,
    val rsiBullish: Boolean = false,
    val rsiBearish: Boolean = false,
    val stochasticBullish: Boolean = false,
    val stochasticBearish: Boolean = false,
    val bullishScore: Int = 0,
    val bearishScore: Int = 0,
    val summary: String = "No divergence detected",
)

object MomentumDivergenceAnalyzer {

    private const val PIVOT_LEFT = 2
    private const val PIVOT_RIGHT = 2
    private const val MAX_PIVOT_DISTANCE = 35
    private const val MIN_PIVOT_DISTANCE = 4

    fun analyze(candles: List<Candle>): MomentumDivergenceResult {
        if (candles.size < 30) {
            return MomentumDivergenceResult()
        }

        val rsiSeries =
            TechnicalIndicatorEngine.computeRsiSeries(
                candles.map { it.close },
                14
            )

        val (stochasticK, _) =
            TechnicalIndicatorEngine.computeStochastic(
                candles,
                14,
                3,
                3
            )

        val lowPivots = findLowPivots(candles)
        val highPivots = findHighPivots(candles)

        val recentLowPair = findRecentPair(lowPivots)
        val recentHighPair = findRecentPair(highPivots)

        var rsiBullish = false
        var rsiBearish = false
        var stochasticBullish = false
        var stochasticBearish = false

        if (recentLowPair != null) {
            val (older, newer) = recentLowPair

            rsiBullish =
                candles[newer].low < candles[older].low &&
                    rsiSeries[newer] > rsiSeries[older] + 1.0

            stochasticBullish =
                candles[newer].low < candles[older].low &&
                    stochasticK[newer] > stochasticK[older] + 2.0
        }

        if (recentHighPair != null) {
            val (older, newer) = recentHighPair

            rsiBearish =
                candles[newer].high > candles[older].high &&
                    rsiSeries[newer] < rsiSeries[older] - 1.0

            stochasticBearish =
                candles[newer].high > candles[older].high &&
                    stochasticK[newer] < stochasticK[older] - 2.0
        }

        val bullishScore =
            (if (rsiBullish) 5 else 0) +
                (if (stochasticBullish) 5 else 0)

        val bearishScore =
            (if (rsiBearish) 5 else 0) +
                (if (stochasticBearish) 5 else 0)

        val bullish = bullishScore > 0
        val bearish = bearishScore > 0

        val summary = when {
            rsiBullish && stochasticBullish ->
                "Strong bullish divergence: RSI + Stochastic"

            rsiBearish && stochasticBearish ->
                "Strong bearish divergence: RSI + Stochastic"

            rsiBullish ->
                "Bullish RSI divergence"

            stochasticBullish ->
                "Bullish Stochastic divergence"

            rsiBearish ->
                "Bearish RSI divergence"

            stochasticBearish ->
                "Bearish Stochastic divergence"

            else ->
                "No confirmed divergence"
        }

        return MomentumDivergenceResult(
            bullish = bullish,
            bearish = bearish,
            rsiBullish = rsiBullish,
            rsiBearish = rsiBearish,
            stochasticBullish = stochasticBullish,
            stochasticBearish = stochasticBearish,
            bullishScore = bullishScore,
            bearishScore = bearishScore,
            summary = summary,
        )
    }

    private fun findLowPivots(
        candles: List<Candle>
    ): List<Int> {
        val pivots = mutableListOf<Int>()

        for (
            i in PIVOT_LEFT until
                candles.size - PIVOT_RIGHT
        ) {
            val current = candles[i].low

            if (!current.isFinite()) continue

            val leftValid =
                (i - PIVOT_LEFT until i).all {
                    candles[it].low > current
                }

            val rightValid =
                (i + 1..i + PIVOT_RIGHT).all {
                    candles[it].low > current
                }

            if (leftValid && rightValid) {
                pivots.add(i)
            }
        }

        return pivots
    }

    private fun findHighPivots(
        candles: List<Candle>
    ): List<Int> {
        val pivots = mutableListOf<Int>()

        for (
            i in PIVOT_LEFT until
                candles.size - PIVOT_RIGHT
        ) {
            val current = candles[i].high

            if (!current.isFinite()) continue

            val leftValid =
                (i - PIVOT_LEFT until i).all {
                    candles[it].high < current
                }

            val rightValid =
                (i + 1..i + PIVOT_RIGHT).all {
                    candles[it].high < current
                }

            if (leftValid && rightValid) {
                pivots.add(i)
            }
        }

        return pivots
    }

    private fun findRecentPair(
        pivots: List<Int>
    ): Pair<Int, Int>? {
        if (pivots.size < 2) return null

        val newer = pivots.last()
        val older = pivots[pivots.lastIndex - 1]

        val distance = newer - older

        if (distance < MIN_PIVOT_DISTANCE) return null
        if (distance > MAX_PIVOT_DISTANCE) return null

        return Pair(older, newer)
    }
}
