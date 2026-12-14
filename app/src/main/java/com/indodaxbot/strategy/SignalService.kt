package com.indodaxbot.strategy

import android.content.Context
import com.indodaxbot.api.ApiResult
import com.indodaxbot.api.Candle
import com.indodaxbot.api.Candles
import com.indodaxbot.api.IndodaxClient
import com.indodaxbot.api.Kind
import com.indodaxbot.data.AppDatabase
import com.indodaxbot.data.TradingSignal
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** An actionable (new, fresh) BUY/SELL signal, emitted once per candle to whoever trades on it. */
data class SignalEvent(
    val type: SignalType,
    val candleTimeSec: Long,
    val low: Long,
    val high: Long,
    val closePrice: Double
)

/** Remembers which combined signal was handled last, so the same one is never traded twice. */
interface SignalMemory {
    fun get(id: String): String?
    fun set(id: String, identity: String)
}

class InMemorySignalMemory : SignalMemory {
    private val m = HashMap<String, String>()
    override fun get(id: String) = m[id]
    override fun set(id: String, identity: String) { m[id] = identity }
}

/** Survives app restarts (SharedPreferences; the database schema stays untouched). */
class PrefsSignalMemory(context: Context) : SignalMemory {
    private val prefs = context.applicationContext.getSharedPreferences("signal_memory", Context.MODE_PRIVATE)
    override fun get(id: String): String? = prefs.getString(id, null)
    override fun set(id: String, identity: String) { prefs.edit().putString(id, identity).apply() }
}

data class SignalSnapshot(
    val config: StrategyConfig,
    /** The MACD indicator and its two strategies (also the data of the chart). */
    val evaluation: Evaluation,
    val lastSignal: TradingSignal?,
    val evaluatedAtMs: Long,
    /** Last closed MACD candles, for the chart. */
    val chartCandles: List<Candle>,
    /** Final decision after combining the groups. */
    val status: EvalStatus = EvalStatus.OK,
    val type: SignalType = SignalType.HOLD,
    val actionable: Boolean = false,
    val note: String? = null,
    val macdGroup: GroupSignal? = null,
    val rsiGroup: GroupSignal? = null,
    /** Result per RSI strategy at the latest closed RSI candle (keys: basic, divergence, swing, ma, trend, stoch). */
    val rsiDetail: Map<String, SignalType> = emptyMap()
)

/**
 * Fetches candles, evaluates the active strategies on CLOSED candles only, and acts once per combined
 * signal. Evaluation is meant to run when a candle of the smallest used timeframe closes; groups on a
 * larger timeframe use their latest closed candle. Calls are serialized by a mutex.
 */
class SignalService(
    private val client: IndodaxClient,
    private val db: AppDatabase,
    private val config: () -> StrategyConfig,
    val pair: String = "BTCIDR",
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val memory: SignalMemory = InMemorySignalMemory()
) {
    private val mutex = Mutex()
    private val _events = MutableSharedFlow<SignalEvent>(extraBufferCapacity = 8)

    /**
     * Emits each actionable signal exactly once, from whichever caller (Dashboard or bot) first sees the
     * new candle. Nobody listening means the signal is not traded.
     */
    val events: SharedFlow<SignalEvent> = _events

    suspend fun refresh(): ApiResult<SignalSnapshot> = mutex.withLock { doRefresh() }

    private suspend fun doRefresh(): ApiResult<SignalSnapshot> {
        val cfg = config()   // read once: a config change mid-refresh applies from the next refresh
        val macdTf = Candles.timeframeSeconds(cfg.timeframe)
            ?: return ApiResult.Failure(Kind.MALFORMED, "Unsupported timeframe")
        val rsiTf = Candles.timeframeSeconds(cfg.rsiTimeframe)
            ?: return ApiResult.Failure(Kind.MALFORMED, "Unsupported RSI timeframe")
        val nowMs = clock()
        val nowSec = nowMs / 1000
        val needMacd = cfg.anyEnabled || cfg.macdShow || !cfg.rsiGroupOn
        val macdCount = maxOf(200, cfg.requiredCandles + CHART_CANDLES + 20)
        val rsiCount = maxOf(200, cfg.rsiPeriod + cfg.rsiStrat.lookbackNeeded + CHART_CANDLES)

        // One request when both indicators use the same timeframe.
        val sameTf = needMacd && cfg.rsiGroupOn && cfg.timeframe == cfg.rsiTimeframe
        var macdClosed: List<Candle> = emptyList()
        var rsiClosed: List<Candle> = emptyList()
        if (needMacd) {
            val raw = client.candles(pair, cfg.timeframe, if (sameTf) maxOf(macdCount, rsiCount) else macdCount)
            when (raw) {
                is ApiResult.Success -> macdClosed = Candles.closedOnly(raw.value, macdTf, nowSec)
                is ApiResult.Failure -> return raw
            }
        }
        if (cfg.rsiGroupOn) {
            if (sameTf) rsiClosed = macdClosed else {
                when (val raw = client.candles(pair, cfg.rsiTimeframe, rsiCount)) {
                    is ApiResult.Success -> rsiClosed = Candles.closedOnly(raw.value, rsiTf, nowSec)
                    is ApiResult.Failure -> return raw
                }
            }
        }

        val dao = db.signalDao()
        val eval = if (needMacd) SignalEvaluator.evaluate(macdClosed, macdTf, nowSec, null, cfg)
        else Evaluation(EvalStatus.NOT_CONFIGURED, note = "MACD group is OFF")
        val chart = macdClosed.takeLast(CHART_CANDLES)

        // --- groups ---
        var status = EvalStatus.OK
        var note: String? = null
        var macdGroup: GroupSignal? = null
        var rsiGroup: GroupSignal? = null
        var rsiDetail: Map<String, SignalType> = emptyMap()
        if (cfg.anyEnabled) {
            val t = eval.latest
            if (eval.status == EvalStatus.OK && t != null) macdGroup = GroupSignal(eval.type, macdTf, t.timeSec)
            else { status = eval.status; note = eval.note }
        }
        if (cfg.rsiGroupOn) {
            val need = cfg.rsiPeriod + cfg.rsiStrat.lookbackNeeded
            if (rsiClosed.size < need) {
                status = EvalStatus.WARMING_UP; note = "WARMING_UP: RSI needs $need candles, have ${rsiClosed.size}"
            } else if (SignalEvaluator.hasGap(rsiClosed, rsiTf, SignalEvaluator.GAP_CHECK_CANDLES)) {
                status = EvalStatus.MISSING_CANDLES; note = "Missing candles in recent RSI data"
            } else {
                val ctx = rsiContextOf(rsiClosed, cfg)
                val res = RsiStrategies.evaluateAt(ctx, ctx.n - 1, cfg)
                rsiDetail = res.perStrategy
                rsiGroup = GroupSignal(res.combined, rsiTf, ctx.timeSec[ctx.n - 1])
            }
        }
        if (!cfg.anySignal) {
            status = EvalStatus.NOT_CONFIGURED; note = "All strategies are OFF"
        }
        // A switched-on group without data means NO decision (an AND must never pass on half the data).
        val missing = (cfg.anyEnabled && macdGroup == null) || (cfg.rsiGroupOn && rsiGroup == null)
        if (status != EvalStatus.OK || missing) {
            val last = dao.latest(pair, cfg.evalTimeframe, 1).firstOrNull()
            return ApiResult.Success(
                SignalSnapshot(cfg, eval, last, nowMs, chart, status.takeIf { it != EvalStatus.OK } ?: EvalStatus.WARMING_UP,
                    SignalType.HOLD, false, note, macdGroup, rsiGroup, rsiDetail)
            )
        }

        val combined = SignalEngine.combine(macdGroup, rsiGroup, cfg.groupLogic)
        val memId = "$pair|${cfg.key()}"
        var actionable = false
        if (combined.type != SignalType.HOLD) {
            val isNew = memory.get(memId) != combined.identity
            val fresh = combined.isFresh(nowSec)
            actionable = isNew && fresh
            if (isNew) {
                val smallest = combined.contributors.minByOrNull { it.tfSec }!!
                val base = (if (smallest.tfSec == macdTf && macdGroup in combined.contributors) macdClosed else rsiClosed)
                    .lastOrNull { it.timeSec == smallest.candleTimeSec }
                val l = eval.latest
                dao.insert(
                    TradingSignal(
                        pair = pair, timeframe = cfg.evalTimeframe, type = combined.type.name,
                        candleTimeSec = smallest.candleTimeSec,
                        macd = l?.macdNorm ?: 0.0, signalLine = l?.signalNorm ?: 0.0,
                        histogram = if (l != null) l.macdNorm - l.signalNorm else 0.0,
                        closePrice = base?.close ?: 0.0, actionable = actionable, createdAtMs = nowMs
                    )
                )
                memory.set(memId, combined.identity)
                if (actionable && base != null) {
                    _events.tryEmit(SignalEvent(combined.type, base.timeSec, Math.round(base.low), Math.round(base.high), base.close))
                }
                if (!fresh) note = "Signal is stale, not actionable"
            }
        }
        val last = dao.latest(pair, cfg.evalTimeframe, 1).firstOrNull()
        return ApiResult.Success(
            SignalSnapshot(cfg, eval, last, nowMs, chart, EvalStatus.OK, combined.type, actionable, note, macdGroup, rsiGroup, rsiDetail)
        )
    }

    companion object {
        const val CHART_CANDLES = 80
    }
}
