package com.priceaction.ai.analysis

import com.priceaction.ai.Direction
import kotlin.math.abs

enum class SignalOutcome { WIN, LOSS, DRAW }

/** Evaluates a CALL/PUT against the next fully closed candle's close versus its open. */
object SignalOutcomeEvaluator {
    fun evaluate(direction: Direction, entryPrice: Double, closePrice: Double): SignalOutcome? {
        if (direction == Direction.WAIT || !entryPrice.isFinite() || !closePrice.isFinite()) return null
        val delta = closePrice - entryPrice
        val flatTolerance = maxOf(abs(entryPrice) * 1e-9, 1e-10)
        if (abs(delta) <= flatTolerance) return SignalOutcome.DRAW
        return when (direction) {
            Direction.CALL -> if (delta > 0.0) SignalOutcome.WIN else SignalOutcome.LOSS
            Direction.PUT -> if (delta < 0.0) SignalOutcome.WIN else SignalOutcome.LOSS
            Direction.WAIT -> null
        }
    }
}
