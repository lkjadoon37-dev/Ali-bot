package com.priceaction.ai.analysis

import com.priceaction.ai.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SignalOutcomeEvaluatorTest {
    @Test fun callWinsWhenNextCandleClosesAboveEntry() {
        assertEquals(SignalOutcome.WIN, SignalOutcomeEvaluator.evaluate(Direction.CALL, 1.1000, 1.1005))
    }

    @Test fun callLosesWhenNextCandleClosesBelowEntry() {
        assertEquals(SignalOutcome.LOSS, SignalOutcomeEvaluator.evaluate(Direction.CALL, 1.1000, 1.0995))
    }

    @Test fun putWinsWhenNextCandleClosesBelowEntry() {
        assertEquals(SignalOutcome.WIN, SignalOutcomeEvaluator.evaluate(Direction.PUT, 1.1000, 1.0995))
    }

    @Test fun putLosesWhenNextCandleClosesAboveEntry() {
        assertEquals(SignalOutcome.LOSS, SignalOutcomeEvaluator.evaluate(Direction.PUT, 1.1000, 1.1005))
    }

    @Test fun equalPriceIsDrawAndWaitIsNotTracked() {
        assertEquals(SignalOutcome.DRAW, SignalOutcomeEvaluator.evaluate(Direction.CALL, 1.1000, 1.1000))
        assertNull(SignalOutcomeEvaluator.evaluate(Direction.WAIT, 1.1000, 1.1005))
    }
}
