# Price Action AI

A standalone Android APK project, isolated from the Ali-bot analyzer by using a separate Git branch and a separate Gradle project directory.

## Scope
- Candle anatomy and OHLC-derived pressure estimates
- Candle rejection and engulfing
- One-sided momentum / Marubozu-like candles
- Optional round-number reactions (only with real-price calibration)
- CALL / PUT / WAIT decision engine
- User-approved Android MediaProjection capture

## Important first-build limitations
The first screen sampler detects common red/green candle pixels and converts them to normalized relative OHLC. It does not read a broker's actual traded volume or real quote prices. Consequently, round-number logic is implemented in the analysis engine but is not activated by screen sampling until real price-scale calibration/OCR is added. The displayed signal is a research prototype, not a validated trading edge.

## Build
From this folder: `gradle testDebugUnitTest assembleDebug`.

GitHub Actions builds and uploads `price-action-ai-debug-apk`.

## Verification
The standalone Price Action AI workflow is run from this project directory; the root Ali-bot `app/` module is not the APK target.
