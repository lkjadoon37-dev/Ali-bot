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
The root `.github/workflows/price-action-ai.yml` workflow builds this standalone project from the `price-action-ai/` directory. It verifies the `com.priceaction.ai` package; the root Ali-bot `app/` module is not the APK target.


## Signal score and performance goal
- The displayed confidence is a rule-strength score derived from candle and market-structure evidence; it is **not** a measured win probability.
- There is no fixed 70% confidence cutoff for CALL or PUT. Directional signals require completed-candle pattern or confluence confirmation; weak, conflicting, or unclear setups remain WAIT.
- The project goal is to test whether a 70% or better win rate can be achieved over a meaningful sample. This is a validation target, not a guarantee.
- The in-app performance dashboard resolves each CALL/PUT against the next fully closed M1 candle, records WIN/LOSS/DRAW with timestamps, and shows the running win rate and streaks. Draws are excluded from the win-rate denominator; missed next-candle checks are not counted as losses.
