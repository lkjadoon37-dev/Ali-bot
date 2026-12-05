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
The current pixel sampler estimates relative candle OHLC from red/green pixels in a fixed chart region. On-device ML Kit OCR now scans the right-side price axis periodically, reads multiple decimal tick labels, and extrapolates a chart-top/chart-bottom price calibration from their pixel positions. A candle-data quality gate blocks signals when fewer than eight candles are readable or the pixel batch looks frozen/corrupt. Manual top/bottom chart-price calibration remains a fallback. The sampler still does not reliably read the broker's live quote or exact candle timestamps across all Quotex layouts; these require real-device validation.

## Build
From this folder: `gradle testDebugUnitTest assembleDebug`.
GitHub Actions workflow: `.github/workflows/price-action-ai.yml`.
