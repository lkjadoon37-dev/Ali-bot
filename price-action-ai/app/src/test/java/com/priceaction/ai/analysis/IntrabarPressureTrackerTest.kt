package com.priceaction.ai.analysis
import com.priceaction.ai.Candle
import org.junit.Assert.assertEquals
import org.junit.Test
class IntrabarPressureTrackerTest {
 @Test fun countsUpAndDownScreenFrameChanges(){
  val tracker=IntrabarPressureTracker()
  tracker.update(Candle(1.0,1.01,0.99,1.0))
  tracker.update(Candle(1.0,1.02,0.99,1.01))
  tracker.update(Candle(1.0,1.03,0.99,1.02))
  tracker.update(Candle(1.0,1.03,0.98,1.00))
  val s=tracker.snapshot()
  assertEquals(2,s.upwardMoves)
  assertEquals(1,s.downwardMoves)
 }
 @Test fun resetStartsANewMinute(){
  val tracker=IntrabarPressureTracker()
  tracker.update(Candle(1.0,1.01,0.99,1.0))
  tracker.update(Candle(1.0,1.02,0.99,1.01))
  tracker.reset()
  assertEquals(0,tracker.snapshot().totalMoves)
 }
}
