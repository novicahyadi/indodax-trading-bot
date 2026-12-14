package com.indodaxbot.strategy

import android.content.Context
import com.indodaxbot.trading.FeeRates
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Persists the strategy and execution settings (SharedPreferences, no extra dependency) and
 * publishes them as StateFlows so the Dashboard and Settings stay in sync.
 * Callers must validate with [StrategyValidator] before saving.
 */
class StrategyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("strategy_prefs", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(loadStrategy())
    private val _execution = MutableStateFlow(loadExecution())
    private val _fees = MutableStateFlow(loadFees())

    val config: StateFlow<StrategyConfig> = _config
    val execution: StateFlow<ExecutionConfig> = _execution
    /** Trading fees, shared by paper trading now and live trading later. */
    val fees: StateFlow<FeeRates> = _fees
    val current: StrategyConfig get() = _config.value

    fun saveFees(f: FeeRates) {
        prefs.edit()
            .putInt(K_F_MB, f.makerBuyBps).putInt(K_F_MS, f.makerSellBps)
            .putInt(K_F_TB, f.takerBuyBps).putInt(K_F_TS, f.takerSellBps)
            .apply()
        _fees.value = f
    }

    private fun loadFees(): FeeRates {
        val d = FeeRates()
        fun bps(key: String, def: Int) = prefs.getInt(key, def).takeIf { it in 0..500 } ?: def
        return FeeRates(bps(K_F_MB, d.makerBuyBps), bps(K_F_MS, d.makerSellBps), bps(K_F_TB, d.takerBuyBps), bps(K_F_TS, d.takerSellBps))
    }

    fun saveStrategy(c: StrategyConfig) {
        prefs.edit()
            .putString(K_TF, c.timeframe)
            .putString(K_MACD_PRICE, c.macdPrice.name).putBoolean(K_MACD_SHOW, c.macdShow)
            .putInt(K_RSI_PERIOD, c.rsiPeriod).putString(K_RSI_PRICE, c.rsiPrice.name)
            .putString(K_RSI_TF, c.rsiTimeframe).putBoolean(K_RSI_SHOW, c.rsiShow)
            .putInt(K_FAST, c.macd.fast).putInt(K_SLOW, c.macd.slow).putInt(K_SIGNAL, c.macd.signal)
            .putInt(K_LOOKBACK, c.normLookback)
            .putString(K_BUY_MIN, c.buyZoneMin.toString()).putString(K_BUY_MAX, c.buyZoneMax.toString())
            .putString(K_SELL_MIN, c.sellZoneMin.toString()).putString(K_SELL_MAX, c.sellZoneMax.toString())
            .putBoolean(K_EN_REV, c.enableReversal)
            .putString(K_BUY_DIST, c.buyMinDistance.toString()).putString(K_BUY_SLOPE, c.buyMinSlope.toString())
            .putString(K_SELL_TRIGGER, c.sellTrigger.name)
            .putString(K_SELL_DIST, c.sellMinDistance.toString()).putString(K_SELL_SLOPE, c.sellMinSlope.toString())
            .putBoolean(K_EN_CROSS, c.enableCrossover).putString(K_ANGLE, c.minCrossoverAngle.toString())
            .putString(K_LOGIC, c.logicMode.name)
            .putString(K_RSI_OS, c.rsiOversold.toString()).putString(K_RSI_OB, c.rsiOverbought.toString())
            .putString(K_GROUP_LOGIC, c.groupLogic.name).putString(K_RSI_STRAT, c.rsiStrat.encode())
            .apply()
        _config.value = c
    }

    fun saveExecution(e: ExecutionConfig) {
        prefs.edit()
            .putString(K_EXEC, e.mode.name)
            .putString(K_CHASE, e.makerChaseCancelPct.toString())
            .putString(K_M_SL, e.makerStopLossPct.toString())
            .putString(K_M_TP, e.makerTakeProfitPct.toString())
            .putInt(K_L1, e.slLevel1).putInt(K_L2, e.slLevel2).putInt(K_L3, e.slLevel3)
            .putBoolean(K_T_SL_ON, e.takerUseSl).putBoolean(K_T_TP_ON, e.takerUseTp)
            .putString(K_T_SL, e.takerStopLossPct.toString())
            .putString(K_T_TP, e.takerTakeProfitPct.toString())
            .putLong(K_ORDER, e.orderSizeIdr)
            .putBoolean(K_T_MINTP_ON, e.takerUseMinTp).putBoolean(K_T_MAXSL_ON, e.takerUseMaxSl)
            .putString(K_T_MINTP, e.takerMinTakeProfitPct.toString())
            .putString(K_T_MAXSL, e.takerMaxStopLossPct.toString())
            .apply()
        _execution.value = e
    }

    private fun dbl(key: String, def: Double): Double =
        prefs.getString(key, null)?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: def

    private fun loadStrategy(): StrategyConfig {
        val d = StrategyConfig()
        val params = try {
            MacdParams(prefs.getInt(K_FAST, d.macd.fast), prefs.getInt(K_SLOW, d.macd.slow), prefs.getInt(K_SIGNAL, d.macd.signal))
        } catch (e: IllegalArgumentException) {
            MacdParams()
        }
        val logic = try {
            LogicMode.valueOf(prefs.getString(K_LOGIC, null) ?: d.logicMode.name)
        } catch (e: IllegalArgumentException) {
            d.logicMode
        }
        val loaded = StrategyConfig(
            timeframe = prefs.getString(K_TF, d.timeframe)?.takeIf { it in Timeframes.all } ?: d.timeframe,
            macd = params,
            macdPrice = AppliedPrice.parse(prefs.getString(K_MACD_PRICE, null)),
            macdShow = prefs.getBoolean(K_MACD_SHOW, d.macdShow),
            rsiPeriod = prefs.getInt(K_RSI_PERIOD, d.rsiPeriod),
            rsiPrice = AppliedPrice.parse(prefs.getString(K_RSI_PRICE, null)),
            rsiTimeframe = prefs.getString(K_RSI_TF, d.rsiTimeframe)?.takeIf { it in Timeframes.all } ?: d.rsiTimeframe,
            rsiShow = prefs.getBoolean(K_RSI_SHOW, d.rsiShow),
            normLookback = prefs.getInt(K_LOOKBACK, d.normLookback),
            buyZoneMin = dbl(K_BUY_MIN, d.buyZoneMin), buyZoneMax = dbl(K_BUY_MAX, d.buyZoneMax),
            sellZoneMin = dbl(K_SELL_MIN, d.sellZoneMin), sellZoneMax = dbl(K_SELL_MAX, d.sellZoneMax),
            enableReversal = prefs.getBoolean(K_EN_REV, d.enableReversal),
            // Old "reversal threshold" keys had a different meaning (one-candle rise) and are not reused.
            buyMinDistance = dbl(K_BUY_DIST, d.buyMinDistance),
            buyMinSlope = dbl(K_BUY_SLOPE, d.buyMinSlope),
            sellTrigger = try {
                SellTrigger.valueOf(prefs.getString(K_SELL_TRIGGER, null) ?: d.sellTrigger.name)
            } catch (e: IllegalArgumentException) {
                d.sellTrigger
            },
            sellMinDistance = dbl(K_SELL_DIST, d.sellMinDistance),
            sellMinSlope = dbl(K_SELL_SLOPE, d.sellMinSlope),
            enableCrossover = prefs.getBoolean(K_EN_CROSS, d.enableCrossover),
            minCrossoverAngle = dbl(K_ANGLE, d.minCrossoverAngle),
            logicMode = logic,
            rsiOversold = dbl(K_RSI_OS, d.rsiOversold), rsiOverbought = dbl(K_RSI_OB, d.rsiOverbought),
            groupLogic = try {
                LogicMode.valueOf(prefs.getString(K_GROUP_LOGIC, null) ?: d.groupLogic.name)
            } catch (e: IllegalArgumentException) {
                d.groupLogic
            },
            rsiStrat = RsiStrategyConfig.decode(prefs.getString(K_RSI_STRAT, null))
        )
        // Fall back to defaults if stored values somehow fail validation.
        val err = StrategyValidator.validate(
            loaded.macd.fast, loaded.macd.slow, loaded.macd.signal, loaded.normLookback,
            loaded.buyZoneMin, loaded.buyZoneMax, loaded.sellZoneMin, loaded.sellZoneMax,
            loaded.buyMinDistance, loaded.buyMinSlope, loaded.sellMinDistance, loaded.sellMinSlope, loaded.sellTrigger, loaded.minCrossoverAngle, loaded.enableReversal, loaded.enableCrossover
        )
        val rsiErr = StrategyValidator.validateRsi(loaded.rsiPeriod)
            ?: StrategyValidator.validateRsiLevels(loaded.rsiOversold, loaded.rsiOverbought)
            ?: StrategyValidator.validateRsiStrategies(loaded.rsiStrat)
        return if (err == null && rsiErr == null) loaded else d.copy(timeframe = loaded.timeframe)
    }

    private fun loadExecution(): ExecutionConfig {
        val d = ExecutionConfig()
        val mode = try {
            ExecutionMode.valueOf(prefs.getString(K_EXEC, null) ?: d.mode.name)
        } catch (e: IllegalArgumentException) {
            d.mode
        }
        val loaded = ExecutionConfig(
            mode = mode,
            makerChaseCancelPct = dbl(K_CHASE, d.makerChaseCancelPct),
            makerStopLossPct = dbl(K_M_SL, d.makerStopLossPct),
            makerTakeProfitPct = dbl(K_M_TP, d.makerTakeProfitPct),
            slLevel1 = prefs.getInt(K_L1, d.slLevel1),
            slLevel2 = prefs.getInt(K_L2, d.slLevel2),
            slLevel3 = prefs.getInt(K_L3, d.slLevel3),
            // The earlier single switch (taker_use_sl_tp) meant both on.
            takerUseSl = prefs.getBoolean(K_T_SL_ON, prefs.getBoolean(K_T_USE, false)),
            takerUseTp = prefs.getBoolean(K_T_TP_ON, prefs.getBoolean(K_T_USE, false)),
            takerStopLossPct = dbl(K_T_SL, d.takerStopLossPct),
            takerTakeProfitPct = dbl(K_T_TP, d.takerTakeProfitPct),
            orderSizeIdr = prefs.getLong(K_ORDER, d.orderSizeIdr),
            // The earlier single switch (taker_use_min_tp_max_sl) meant both on.
            takerUseMinTp = prefs.getBoolean(K_T_MINTP_ON, prefs.getBoolean(K_T_MM, false)),
            takerUseMaxSl = prefs.getBoolean(K_T_MAXSL_ON, prefs.getBoolean(K_T_MM, false)),
            takerMinTakeProfitPct = dbl(K_T_MINTP, d.takerMinTakeProfitPct),
            takerMaxStopLossPct = dbl(K_T_MAXSL, d.takerMaxStopLossPct)
        )
        val err = StrategyValidator.validateExecution(
            loaded.makerChaseCancelPct, loaded.makerStopLossPct, loaded.makerTakeProfitPct,
            loaded.slLevel1, loaded.slLevel2, loaded.slLevel3,
            loaded.takerUseSl, loaded.takerUseTp, loaded.takerStopLossPct, loaded.takerTakeProfitPct, loaded.orderSizeIdr,
            loaded.takerUseMinTp, loaded.takerUseMaxSl, loaded.takerMinTakeProfitPct, loaded.takerMaxStopLossPct
        )
        return if (err == null) loaded else d
    }

    private companion object {
        const val K_TF = "tf"
        const val K_FAST = "fast"
        const val K_SLOW = "slow"
        const val K_SIGNAL = "signal"
        const val K_LOOKBACK = "norm_lookback"
        const val K_BUY_MIN = "buy_zone_min"
        const val K_BUY_MAX = "buy_zone_max"
        const val K_SELL_MIN = "sell_zone_min"
        const val K_SELL_MAX = "sell_zone_max"
        const val K_EN_REV = "enable_reversal_signal"
        const val K_BUY_DIST = "buy_bounce_distance"
        const val K_BUY_SLOPE = "buy_bounce_slope"
        const val K_SELL_DIST = "sell_drop_distance"
        const val K_SELL_SLOPE = "sell_drop_slope"
        const val K_SELL_TRIGGER = "sell_trigger_mode"
        const val K_EN_CROSS = "enable_crossover_signal"
        const val K_ANGLE = "min_crossover_angle"
        const val K_LOGIC = "signal_logic_mode"
        const val K_EXEC = "execution_mode"
        const val K_CHASE = "maker_chase_cancel_pct"
        const val K_M_SL = "maker_stop_loss_pct"
        const val K_M_TP = "maker_take_profit_pct"
        const val K_L1 = "sl_trigger_level_1"
        const val K_L2 = "sl_trigger_level_2"
        const val K_L3 = "sl_trigger_level_3"
        const val K_MACD_PRICE = "macd_price"
        const val K_MACD_SHOW = "macd_show"
        const val K_RSI_PERIOD = "rsi_period"
        const val K_RSI_PRICE = "rsi_price"
        const val K_RSI_TF = "rsi_timeframe"
        const val K_RSI_SHOW = "rsi_show"
        const val K_RSI_OS = "rsi_oversold"
        const val K_RSI_OB = "rsi_overbought"
        const val K_GROUP_LOGIC = "group_logic_mode"
        const val K_RSI_STRAT = "rsi_strategies"
        const val K_T_USE = "taker_use_sl_tp"   // legacy: one switch for both
        const val K_T_SL_ON = "taker_use_sl"
        const val K_T_TP_ON = "taker_use_tp"
        const val K_T_SL = "taker_stop_loss_pct"
        const val K_T_TP = "taker_take_profit_pct"
        const val K_ORDER = "order_size_idr"
        const val K_T_MM = "taker_use_min_tp_max_sl"   // legacy: one switch for both
        const val K_T_MINTP_ON = "taker_use_min_tp"
        const val K_T_MAXSL_ON = "taker_use_max_sl"
        const val K_T_MINTP = "taker_min_take_profit_pct"
        const val K_T_MAXSL = "taker_max_stop_loss_pct"
        const val K_F_MB = "fee_maker_buy_bps"
        const val K_F_MS = "fee_maker_sell_bps"
        const val K_F_TB = "fee_taker_buy_bps"
        const val K_F_TS = "fee_taker_sell_bps"
    }
}
