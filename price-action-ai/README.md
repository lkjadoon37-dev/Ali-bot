# Price Action AI

Standalone Android APK project under `price-action-ai/`; the existing Ali-bot analyzer is kept separate.

## Price Action scope
- Candle anatomy, rejection, engulfing and one-sided momentum
- Repeated horizontal support/resistance reaction levels
- Break-and-retest detection
- Simple trendline reaction from recent swing points
- Tight candle-cluster breakout detection
- Consecutive-candle reaction confirmation
- Optional round-number reactions after calibration
- CALL / PUT / WAIT output from price-only scoring
- Android MediaProjection screen capture

No EMA, RSI, MACD, Stochastic, SMC, volume or broker order-flow scores are used.

## Scanner limitations
The current pixel sampler estimates relative candle OHLC from red/green pixels in a fixed chart region. It does not yet OCR the broker's right-side price-axis labels or live quote, and it cannot guarantee exact candle timestamps across all Quotex layouts. Automatic multi-tick price-axis OCR, pixel-to-price calibration, and a strict candle-data quality gate remain required before signals can be considered reliable. Manual top/bottom chart-price calibration remains a prototype fallback.

## Build
From this folder: `gradle testDebugUnitTest assembleDebug`.
GitHub Actions workflow: `.github/workflows/price-action-ai.yml`.
