package com.indodaxbot.bot

import android.content.Context
import com.indodaxbot.trading.LiveSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Persists the LIVE safety settings. Armed is always OFF after a fresh install and must be switched on by hand. */
class LiveStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("live_prefs", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<LiveSettings> = _settings

    fun save(s: LiveSettings) {
        prefs.edit().putBoolean("armed", s.armed)
            .putLong("max_order_idr", s.maxOrderIdr).putLong("daily_loss_limit_idr", s.dailyLossLimitIdr).apply()
        _settings.value = s
    }

    fun disarm() = save(_settings.value.copy(armed = false))

    private fun load(): LiveSettings {
        val d = LiveSettings()
        return LiveSettings(
            armed = prefs.getBoolean("armed", false),
            maxOrderIdr = prefs.getLong("max_order_idr", d.maxOrderIdr),
            dailyLossLimitIdr = prefs.getLong("daily_loss_limit_idr", d.dailyLossLimitIdr)
        )
    }
}
