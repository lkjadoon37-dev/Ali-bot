
data class IndicatorSnapshot(
    val ema9Series: List<Double>,
    val ema21Series: List<Double>,
    val bbUpperSeries: List<Double>,
    val bbMiddleSeries: List<Double>,
    val bbLowerSeries: List<Double>,
    val currentEma9: Double,
    val previousEma9: Double,
    val currentEma21: Double,
    val previousEma21: Double,
    val bollinger: BollingerBands,
    val atr: Double,
    val averageVolume: Double,
    val currentVolume: Double,
    val volumeRatio: Double,

    // EMA 50
    val ema50Series: List<Double> = emptyList(),
    val currentEma50: Double = 0.0,
    val previousEma50: Double = 0.0,

    // RSI 14
    val rsi14: Double = 50.0,

    // MACD 12, 26, 9
    val macdLine: Double = 0.0,
    val macdSignal: Double = 0.0,
    val macdHistogram: Double = 0.0,
)
