package com.guupiao.huataitradeassistant.store

import android.content.Context
import org.json.JSONObject

class TradeConfigStore(
    context: Context
) {

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 保存当前调试配置，便于下次继续复用。 */
    fun saveConfig(config: JSONObject) {
        prefs.edit().putString(KEY_CONFIG, config.toString()).apply()
    }

    /** 读取最近一次保存的调试配置，没有时返回默认配置。 */
    fun loadConfig(): JSONObject {
        val raw = prefs.getString(KEY_CONFIG, null) ?: return defaultConfig()
        return runCatching { JSONObject(raw) }.getOrElse { defaultConfig() }
    }

    companion object {
        private const val PREF_NAME = "trade_debug_config"
        private const val KEY_CONFIG = "last_trade_config"

        /** 返回一份适合首次安装后直接调试的默认配置。 */
        fun defaultConfig(): JSONObject {
            return JSONObject(
                """
                {
                  "packageName": "com.htsc.android.stock",
                  "action": "buy",
                  "stockCode": "600602",
                  "price": "22.30",
                  "quantity": "100",
                  "dryRun": true,
                  "steps": {
                    "buyTab": {"x": 80, "y": 2230},
                    "sellTab": {"x": 220, "y": 2230},
                    "stockCode": {"x": 340, "y": 1830},
                    "price": {"x": 340, "y": 1935},
                    "quantity": {"x": 340, "y": 2040},
                    "lockButton": {"x": 650, "y": 1935},
                    "lockBuyOne": {"x": 650, "y": 1860},
                    "lockSellOne": {"x": 650, "y": 1790},
                    "submit": {"x": 430, "y": 2145}
                  },
                  "timings": {
                    "afterOpenAppMs": 900,
                    "afterTabTapMs": 350,
                    "afterCodeInputMs": 300,
                    "afterPriceStepMs": 250,
                    "afterQtyInputMs": 250
                  }
                }
                """.trimIndent()
            )
        }
    }
}
