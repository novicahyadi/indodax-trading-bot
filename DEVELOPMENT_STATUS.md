# Development Status

Last updated: 2026-11-15

## Build status
Phase 1 built successfully on GitHub Actions (confirmed by the user, 2026-11-14).
**Phase 2 code is written but NOT yet compiled or tested.** The next GitHub Actions run is its first check (it runs the unit tests before building the APK).

## Phase 5: background bot, paper execution, portfolio summary (written 2026-11-15, NOT yet compiled)
- `bot/BotService`: foreground service (type dataSync) with a persistent notification (status + Stop button) and a partial wake lock. START_STICKY: if the system kills it, it resumes when the user had left the bot enabled. No restart after a phone reboot.
- `bot/BotEngine` (PAPER only): (1) refreshes the signal 20 s after each candle close and when settings change, (2) acts on each actionable signal once, (3) every 15 s fetches the price, fills paper limit orders, and runs chase-cancel, take profit and the synthetic stop loss. All activity is written to the bot_event table and shown on the Dashboard.
- `trading/ExecutionPlanner`: pure decision logic, unit-tested. MARKET_MAKER: limit buy at the signal candle Low, chase-cancel at 0% filled, take profit once anything is filled, staged stop loss armed at fill level 1/2/3/100%, SELL signal cancels everything then limit sell at the signal High. MARKET_TAKER: market buy, market sell on SELL, optional SL/TP.
- `SignalService.events`: an actionable signal is emitted exactly once, from whichever caller (Dashboard or bot) first sees the new candle, so opening the Dashboard can no longer "steal" a signal from the bot.
- Order size per BUY is a new setting (Execution tab, default Rp1,000,000, minimum Rp50,000).
- Dashboard: Trading Bot card (start/stop, status, last 6 events) and Paper Portfolio card (equity at the bid, total P/L vs start, realized today / 24 h / all time from closed trades, unrealized, win rate). Settings has a new Bot tab with the MIUI keep-alive guide and shortcuts.
- `AppContainer`/`BotApp`: one shared set of objects for the UI and the service.
Decisions and limits (read these):
1. PAPER only. There is no live order code.
2. Stop loss is synthetic (price polling every 15 s), checked against the bid. A fast move can gap past it. In real trading Indodax has no stop-limit order.
3. If a maker limit buy at the signal Low would already be at or above the ask, the entry is SKIPPED (logged), not converted to a market buy.
4. After a SELL signal in maker mode the stop loss and take profit are cancelled while the limit sell at the High waits. If that order never fills, the position is unprotected.
5. Paper limit orders fill in two halves (50% steps) so the staged stop-loss levels are exercised.
6. The bot treats ANY open paper position as its own (including one made with the manual test buttons on the Positions screen). A leftover below the minimum order (Rp50,000) is ignored.
7. Take profit and stop loss use the settings at the time of the check, not frozen at entry.
8. Portfolio snapshots (history over time) are NOT built: they need a new table and a real Room migration, which I chose not to ship untested. The summary is computed from positions and balances.
9. The engine itself is not covered by unit tests (it needs a database and network); the planner and the portfolio math are.
10. Needs a real-device check: notification permission prompt, service survival on MIUI with the guide applied, and whether 5m candles exist on Indodax.

## Settings layout (2026-11-22, NOT yet compiled)
Strategy tab: the reversal options are grouped into a SELL Strategy block (zone, sell trigger, sell threshold) and a BUY Strategy block (zone, buy threshold). Execution tab: cards for Trade Sizing, Mode (maker/taker options) and Trading fees. Layout only, no logic change.

## Separate reversal thresholds + sell trigger (2026-11-22, NOT yet compiled)
- The single reversal threshold is split into a BUY and a SELL threshold (the old saved value becomes the default for both).
- New "Sell trigger": ONCE_TOUCHING fires SELL on the candle where the signal line first reaches the sell zone from below (previous value below the zone minimum, current at or above it), once per approach, no threshold needed (field hidden). WAIT_REVERSAL is the previous behaviour (reversal inside the zone, with the SELL threshold). Default WAIT_REVERSAL.
- Not covered: a line that is already inside the zone when the bot starts gives no ONCE_TOUCHING signal until it leaves and re-enters.

## Fees setting and taker min-TP / max-SL (2026-11-22, NOT yet compiled)
- Settings > Execution has "Trading fees (%)": maker and taker, separately for BUY and SELL (4 values, 0-5 %). Stored in StrategyStore, read by the paper broker on every order; the sell-side taker fee is used for P/L estimates. They will apply to live trading later. Defaults are still the unverified placeholders 0.30 % maker / 0.51 % taker.
- Market taker: new option "Minimum take profit and maximum stop loss", mutually exclusive with "Use stop loss and take profit" (UI switches the other off; the validator rejects both). It only gates SELL signals: a SELL is executed only if net P/L (after fees, same % as the Positions screen) is >= +min TP or <= -max SL; otherwise the SELL signal is ignored and the position is held. It never sells on its own, and BUY signals are unaffected. Risk: if price stays between the two limits, the position stays open however many SELL signals come.

## Paper P/L fix (2026-11-22)
User report: positions showed a loss although the price was above the entry, and the portfolio total P/L (-182) disagreed with the open position (-5,281). Cause 1 was NOT a bug: with placeholder fees (0.51% taker on both buy and sell) a round trip costs about 1.02%, so a price move smaller than that is a loss (checked by hand: -5,139 at bid 1,189,170,000). Cause 2 WAS a bug: portfolio equity valued BTC at the bid without the estimated sell fee, while unrealized P/L deducted it. Equity is now net of the estimated sell fee, so total P/L = realized + unrealized (unit-tested). Positions screen now shows a Break-even price for open positions and no longer shows the live price on closed ones. The real Indodax fee rates are still UNVERIFIED (the docs page I could reach lists none): compare with a real trade history before trusting paper P/L.

## Strategy rework: normalized 0-100 indicator, dual signal (written 2026-11-15, NOT yet compiled)
Replaces the raw +/- zones (invalid across coins with different price scales).
- Indicator: MACD and signal line are scaled to 0-100 over a rolling window of `norm_lookback` candles (highest/lowest over both lines; range 0 gives 50/50). Closed candles only.
- WARMING_UP until candles >= macd_slow + macd_signal + norm_lookback (default 85). The service fetches more than that.
- Strategy 1 (reversal zone) and strategy 2 (crossover angle) follow the formulas in the request exactly; each has an on/off switch. `signal_logic_mode` AND/OR. With one switch off, only the active one counts. Choice made for OR: if the two disagree (one BUY, one SELL) the result is HOLD.
- Settings is now in tabs: API, Strategy, Execution, Paper. The timeframe selector moved to Settings > Strategy (and is no longer on the Dashboard card, which only shows a label). All parameters have input validation (zones 0-100, buy zone below sell zone, angle 0-90, EMA ranges, lookback 10-500, at least one strategy on).
- Execution settings (maker/taker, chase-cancel, SL/TP, SL levels 30/50/80, taker SL/TP toggle) are validated and stored, but **nothing uses them yet**: order execution is Phase 5/6.
- Chart: indicator panel has a fixed 0-100 axis, ZONA SELL and ZONA BUY bands (follow the settings) drawn behind the blue MACD and orange signal lines. No new library.
- Signal rows in the DB now store the normalized values (macd, signal, difference). No schema change (DB stays v3).
- Tests: NormalizerTest (new), StrategyTest and SignalEvaluatorTest rewritten; the first BUY/SELL candles on the test wave were cross-checked with an independent Python calculation.
UI refinement (2026-11-15): Settings > Strategy uses cards (timeframe, collapsible Indicator Settings, Strategies with tinted zone boxes); the duplicate OFF text under the signal card title was removed (only the badge remains). Both strategies OFF is allowed. 5m timeframe added (Indodax support unverified).
Open points for the execution phase: Indodax cannot create STOP_LOSS_LIMIT orders, so the staged stop loss must be synthetic (only works while the phone and service are online); selling at the signal candle's High after cancelling the SL leaves the position unprotected until it fills; weekly/3-day candle alignment is unverified; the early part of a series is seeded EMA, so 85 candles is a minimum, not a guarantee of accuracy.

## Phase 4: Paper trading (written 2026-11-14, NOT yet compiled)
Phase 3 was confirmed on the phone (HOLD signal, MACD - signal = histogram checks out, candle time = open time confirmed).
- All money is exact integers: IDR as whole rupiah, BTC as satoshis (`trading/Money.kt`). No floating point in balances, fees or P/L.
- `trading/PositionMath.kt`: weighted average entry, realized P/L (average-cost, buy fees included in cost), unrealized P/L valued at the bid minus estimated sell fee, P/L from the first partial fill. OPEN/CLOSED and FILLING/HOLDING are derived from quantities, independent of order states.
- `trading/OrderStateMachine.kt`: CREATED, SUBMITTED, OPEN, PARTIALLY_FILLED, FILLED, CANCEL_PENDING, CANCELLED, REJECTED, FAILED with enforced transitions.
- `trading/PaperBroker.kt`: market buy/sell, limit buy/sell (fill when the market crosses; partial fills in 50% steps), cancel, reserved IDR/BTC, no sell above available BTC, minimum order Rp50,000. Each operation is one DB transaction. PAPER data is stored with `mode = PAPER` and every query filters on it.
- Room DB v3: Position, TradingOrder (unique client order id), TradeExecution, PaperBalance with foreign keys and indexes. Versions 1-2 may be wiped; from v3 on a schema change needs a real Migration (Room will refuse to open otherwise).
- UI: Positions screen (cards, badges, expandable orders, ALL/OPEN/CLOSED filters, required sorting) with temporary paper test buttons; Settings has the paper balance reset (two taps to confirm).
- Limit orders are only matched while the Positions screen is open (30 s). Real background matching comes with the Foreground Service in Phase 5.

Known gaps / honest limits:
1. Fee rates are placeholders (taker 0.51%, maker 0.30%) and fees are charged in IDR; real Indodax may charge in the received asset. Compare with a real trade history before trusting P/L.
2. Not done yet: PaperTransaction table (executions serve as history for now), Portfolio snapshots and the 24 h / daily / all-time portfolio summary (all-time realized query exists), TP/SL fields are stored but nothing sets them yet, MACD signals do not trigger paper trades yet (Phase 5).
3. A tiny leftover amount below Rp50,000 cannot be sold (same rule as the exchange) and keeps a position open.
4. Paper-broker database operations have no automated tests yet (they need a device or Robolectric); the pure math and state machine do.

## Phase 3: MACD engine (written 2026-11-14, built and confirmed on phone)
- `strategy/Macd.kt`: EMA (seeded with simple average), MACD 12/26/9, crossover rules exactly as in the spec.
- `strategy/SignalEvaluator.kt`: closed candles only; needs 87 candles warm-up; blocks signals on gaps/invalid prices; a signal is `actionable` only if its candle is new (not processed before) AND closed less than one timeframe ago. Stale signals are displayed but never traded.
- `strategy/SignalService.kt`: fetches 200 candles, saves signal + last-processed-candle cursor in one DB transaction; unique index prevents two signals for the same candle.
- Room DB is now v2 with `fallbackToDestructiveMigration` (acceptable only while no financial data is stored; MUST be replaced by real migrations in Phase 4).
- Dashboard: MACD signal card (BUY/SELL/HOLD, MACD, signal line, histogram, last signal, timeframe 15m), re-evaluated shortly after each candle close while the app is open.
- Timeframe is fixed at 15m for now; the Settings option comes with the bot configuration.
- The test expectations were cross-checked with an independent Python version of the same math (EMA values, buy/sell crossovers on a test wave).
- Doubts: candle `Time` is assumed to be the open time; if live candles look shifted by one, the freshness check needs adjusting.

## Phase 2: Indodax API (written 2026-11-14, unverified)
- `api/IndodaxClient`: OkHttp, HTTPS only, timeouts, rate gate. Public: ticker, candles. Signed reads: account, openOrders, order (by id or clientOrderId), testConnection. **No order placement or cancel yet (Phase 6).**
- `api/Signer`: HMAC-SHA256 hex over the exact query string that is sent.
- `api/Parsers`, `api/Candles` (closed-candle filter), `api/Models` (Credentials toString is redacted; money uses BigDecimal).
- `security/CredentialStore`: AES-256-GCM key in Android Keystore, ciphertext only in SharedPreferences.
- UI: Settings (save, test connection, remove, warns if the key has withdraw permission) and a Dashboard price view.
- Tests: signer (RFC 4231 vector), query builder, parsers, closed-candle logic.
- Retrofit was not added: OkHttp alone is enough and avoids an extra dependency.

Known doubts to resolve on the first real run:
1. The docs say HMAC-SHA256, but their sample output is 128 hex characters (SHA-512 length). If "Test API connection" returns a signature error (-1022), try SHA-512.
2. Candle `Time` is assumed to be the candle open time.
3. Account `balances[].asset` casing is normalized to upper case.
4. Real order status values (partial fill) still unconfirmed.

## Phase 1: Project foundation
Done:
- Gradle config with pinned versions: AGP 8.5.2, Kotlin 2.0.20, KSP 2.0.20-1.0.25, Gradle 8.9 (installed by the CI workflow)
- Manifest, Compose Material 3 shell with Dashboard / Positions / Settings bottom navigation
- Room database with one entity (BotEvent)
- GitHub Actions workflow: unit tests, debug APK, artifact upload

Pending in Phase 1:
- Remaining Room entities, DataStore, dark/light theme, Gradle wrapper (optional, CI uses setup-gradle)
- Confirm the first cloud build succeeds

## Indodax API findings (official docs: github.com/btcid/indodax-official-api-docs)
Read the docs on 2026-11-14. Verify again before Phase 2.

**Two private APIs exist.** TAPI v2 is the current one. The legacy `https://indodax.com/tapi` is documented as headed for decommissioning (no date announced), and its `tradeHistory` and `orderHistory` methods were scheduled to be removed on 2026-04-07. **Use TAPI v2 only.**

TAPI v2:
- Base URL `https://api.indodax.com/`
- Headers `X-APIKEY` and `Sign`. Signature is HMAC-SHA256 (hex) of the query string / form body using the secret. Requires `timestamp` (ms), optional `recvWindow` (default 5000).
- Needs a dedicated TAPI v2 key; old keys do not work.
- Trade permission **requires an IP whitelist**. See risk below.
- Endpoints: `POST /api/v2/order`, `DELETE /api/v2/order`, `GET /api/v2/order`, `GET /api/v2/openOrders`, `GET /api/v2/account`, `GET /api/v2/order/histories`, `GET /api/v2/myTrades`
- Order creation supports `LIMIT` and `MARKET` only. **STOP_LIMIT is explicitly rejected on creation**, and no OCO is documented. So stop-loss must be synthetic (local price monitoring).
- MARKET BUY takes `quoteOrderQty` in IDR; MARKET SELL and LIMIT take `quantity`.
- Supports `newClientOrderId` (max 36 chars, alphanumeric `_-`). Duplicates are rejected, which helps duplicate-order prevention.
- Order status carries `origQty`, `executedQty`, `status` (NEW seen in docs; history shows FILLED / CANCELLED / REJECTED). Exact partial-fill status enum is on the docs' enums page, which I have not read yet.
- A successful create response may not be immediately visible via `GET /api/v2/order`. After a timeout, check by `clientOrderId` before retrying.
- Trade fills (`myTrades`) include `commission` and `commissionAsset`, usable for fee accounting.
- Rate limits: create order 20 req/s per pair, cancel 30 req/s, most reads 300 req/min per IP (the docs also mention 10 req/10 s for some general info, so keep the client conservative). Public API 180 req/min. Exceeding the trade limit triggers a 5-second block.
- Private WebSocket order updates exist (needs a token from `POST https://indodax.com/api/private_ws/v1/generate_token`). Not planned until after REST polling works.

Public API (`https://indodax.com`):
- Ticker `/api/ticker/btcidr`, pairs `/api/pairs` (BTC/IDR min order 50,000 IDR or 0.0001 BTC per the docs example), `/api/price_increments`
- Candles: `/tradingview/history_v2?symbol=BTCIDR&tf=15&from=<unix s>&to=<unix s>`, timeframes 1, 15, 30, 60, 240, 1D, 3D, 1W. Response fields Time, Open, High, Low, Close, Volume. Volume can be "0" on empty candles. Candles need a closed-candle check, since the latest one can still be forming.

## Open risks and decisions for you
1. **IP whitelist vs phone.** Trade keys require registered IPs. A phone on mobile data or changing Wi-Fi has a changing IP, so live orders may be rejected (`-2015`). This is the biggest threat to a phone-only live bot. Paper trading is unaffected. Decide before Phase 6; options include a fixed home IP or confirming Indodax's current IP rules.
2. **Synthetic stop-loss** only works while the phone is online and the service is alive. If connectivity or MIUI kills the service, no stop-loss is active.
3. The task spec said "never request withdrawal permissions". The app will only ever call trade and read endpoints, and the README will tell you to create a key without withdraw permission.
4. I only read the first part of INDODAX-TradeAPI-2.md (the last ~1,200 characters, the rest of the trade-history fields, were not read) and have not read the enums page, so the status values are not final.

## Next steps
1. Upload the Phase 2 files, let the workflow run, fix any compile or test errors.
2. Install the APK, save a read/trade key, tap "Test API connection" and report the result.
3. Phase 3: MACD engine (EMA, MACD, crossover, duplicate-signal prevention, signal history).

## Reversal by bounce distance + slope, and independent Min TP / Max SL (2026-11-29, NOT yet compiled)
- Reversal zone strategy no longer uses a one-candle "threshold" (a smoothed signal line bends slowly, so any threshold above ~0 almost never fired). New rule: find the turning point of the current leg (trough for BUY, peak for SELL; it must lie inside the zone). BUY fires on the first candle where the line is at least `buyMinDistance` points above the trough AND the average rise since the trough is at least `buyMinSlope` points per candle. SELL (waiting for reversal) mirrors it with `sellMinDistance` / `sellMinSlope`. One signal per leg. Defaults 5 points and 1 point/candle. "Once touching" is unchanged.
- Old saved `*_reversal_threshold` values are ignored (different meaning); new keys are used with the defaults.
- Execution (taker): "Minimum take profit" and "Maximum stop loss" are now two separate switches (either one or both); each is still exclusive with "Use stop loss and take profit". Only min TP = SELL obeyed only at net P/L >= min TP (a losing position is held until it gets there). Only max SL = profit sells, a loss smaller than max SL is held, a loss >= max SL sells. Both = previous behaviour. Old single saved switch is read as "both on".
- Tests: reversal bounce tests (values cross-checked with an independent Python port), planner tests for min-only / max-only / both, validator tests. First BUY/SELL on the sine-wave test now at candles 96 / 121.
- Not verified: how often the defaults (5 points, 1 point/candle) signal on real BTC/IDR candles; tune in Settings or after paper runs.

## Phase 6a: live safety layer + Backtest (2026-12-01, NOT yet compiled, NOT tested against the real exchange)
Research (official docs, TAPI v2): create `POST /api/v2/order` (LIMIT/MARKET only, `newClientOrderId` max 36 chars, MARKET BUY uses `quoteOrderQty` in IDR), cancel `DELETE /api/v2/order` (by `orderId` or `origClientOrderId`), `GET /api/v2/order`, `GET /api/v2/openOrders`, `GET /api/v2/myTrades` (fills with `commission` + `commissionAsset`). Status enum: NEW, PARTIALLY_FILLED, FILLED, CANCELLED, REJECTED. IP whitelist is mandatory for create/cancel (error -2015 otherwise). A created order may not be visible immediately via GET (-2013 / 1112): look it up by client id before any retry. A "Deadman switch" exists only on the legacy `/tapi` API (HMAC-SHA512), not in TAPI v2; not used.
Built now:
- `api/OrderRequest.kt`, `IndodaxClient.createOrder / cancelOrder / myTrades`, signed POST/DELETE. `createOrder` refuses to send unless LIVE is armed (and validates the request first). Cancels are always allowed (kill switch).
- `trading/LiveSafety.kt` + `bot/LiveStore.kt`: armed switch (off by default), max order per BUY (refused, not shrunk), daily realized-loss limit (blocks new BUYs only), key preflight (must have trade, must NOT have withdraw), kill switch (disarm + stop bot + cancel all open BTCIDR orders; does not sell held BTC).
- Settings > Live tab (limits, key check, arming dialog that needs typing LIVE, kill switch). Settings > Backtest tab.
- `trading/Backtest.kt`: replays current strategy/execution/fees over historical candles using the live `DualSignal` and `ExecutionPlanner`.
NOT built yet (Phase 6b): LiveBroker (placing orders from the bot, syncing fills via myTrades, reconciliation on start), engine wiring and LIVE data on the Positions/Dashboard screens. The bot still trades PAPER only; "armed" has no trading effect yet.
Open points for 6b: commission can be charged in BTC (then net quantity < ordered; sell only what the account really holds); real min order size and price/quantity precision must come from `/api/pairs` and `/api/price_increments`; the daily loss limit counts closed positions only.
Backtest limits: OHLC only (no spread/slippage), market orders at candle close, maker orders fill 100 % or not at all, staged maker stop-loss ignored, history length depends on what `history_v2` returns.

## Stage 1: independent SL/TP, indicators with price + timeframe, RSI indicator (2026-12-14, NOT yet compiled)
- Taker "Use stop loss and take profit" is now two switches: Stop loss and Take profit (each sells on its own, alone or together, measured from the average entry price WITHOUT fees, checked every ~15 s). Both stay mutually exclusive with Minimum take profit / Maximum stop loss (which only filter SELL signals). The old single saved switch is read as "both on".
- Indicators in Settings > Strategy: (1) Customized MACD with Normalization: fast/slow/signal, lookback, "apply to price" (open, high, low, close, median HL/2, typical HLC/3, weighted HLCC/4), its own timeframe, "Show on Dashboard" (hides the chart only; the signal still works). (2) RSI (Wilder): period, apply to price, timeframe, "Show on Dashboard". The old separate Timeframe card is gone: the timeframe belongs to each indicator.
- Dashboard: new RSI card (own candles at the RSI timeframe, refreshed at each of its candle closes, levels 30/50/70). The price card refreshes on the shortest timeframe shown.
- Strategies card: the two MACD strategies are grouped under "Group: Customized MACD with Normalization".
- NOT done yet (Stage 2): the 6 RSI strategies (basic 30/70, divergence, swing rejection, RSI + MA crossover, RSI trendline, stochastic RSI), the per-group AND/OR plus group-to-group AND/OR, evaluation on the smallest timeframe among the indicators in use. Signals still come from the MACD indicator only; the RSI is display-only for now.
- Not verified: how Indodax candles behave at each timeframe for RSI warm-up; RSI is computed on the last ~150+ candles.

## Stage 2 – RSI strategies, group combination (NOT compiled yet)
- Indicator Settings card: no numbering; accordion (tap an indicator to expand, the other collapses); RSI got **Level** (oversold/overbought, default 30/70) used by the chart and the strategies.
- Six RSI strategies (Basic, Divergence, Swing rejection, RSI+MA crossover, Trendline, Stochastic RSI), each with a switch and its own parameters (shown when switched on). They give one-time events.
- Combination: AND/OR inside the RSI group, AND/OR inside the MACD group, then AND/OR between the groups.
- Evaluation runs when a candle of the smallest used timeframe closes; a group on a larger timeframe holds its signal for its own candle. A signal is traded once per "identity" (type + contributing candles), remembered in SharedPreferences (no DB change). Freshness is checked per contributing group.
- Backtest uses the same rules (multi-timeframe).
- Files: strategy/RsiStrategies.kt, SignalEngine.kt, StrategyConfig/Store/SignalService, bot/BotEngine, trading/Backtest, ui/Settings/Signals/RsiCard, AppContainer, tests/RsiStrategiesTest.
- Known limits: RSI swing/divergence/trendline definitions are one reasonable interpretation; Dashboard shows per-strategy results only (no RSI markers on the chart); untested on real data.
