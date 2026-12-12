package com.smsai.autoreply

import android.content.Context

data class ApiConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val maxTokens: Int
)

class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("settings", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = sp.getBoolean("enabled", true)
        set(v) { sp.edit().putBoolean("enabled", v).apply() }

    var keepAlive: Boolean
        get() = sp.getBoolean("keepAlive", true)
        set(v) { sp.edit().putBoolean("keepAlive", v).apply() }

    var baseUrl: String
        get() = sp.getString("baseUrl", "https://platform.doona.ai/v1") ?: ""
        set(v) { sp.edit().putString("baseUrl", v).apply() }

    var apiKey: String
        get() = sp.getString("apiKey", "") ?: ""
        set(v) { sp.edit().putString("apiKey", v).apply() }

    var model: String
        get() = sp.getString("model", "claude-haiku-5-5") ?: ""
        set(v) { sp.edit().putString("model", v).apply() }

    var maxTokens: Int
        get() = sp.getInt("maxTokens", 1024)
        set(v) { sp.edit().putInt("maxTokens", v).apply() }

    var memoryCount: Int
        get() = sp.getInt("memoryCount", 20)
        set(v) { sp.edit().putInt("memoryCount", v).apply() }

    var systemPrompt: String
        get() = sp.getString("systemPrompt", DEFAULT_PROMPT) ?: ""
        set(v) { sp.edit().putString("systemPrompt", v).apply() }

    fun config() = ApiConfig(baseUrl, apiKey, model, maxTokens)

    companion object {
        const val DEFAULT_PROMPT =
            "تو یک دستیار هوشمند هستی که از طریق پیامک پاسخ می‌دهی. " +
            "پاسخ‌ها را کوتاه، روان و مفید بنویس و از فرمت مارک‌دان (مثل ** یا #) استفاده نکن. " +
            "به همان زبانی که کاربر نوشته جواب بده."
    }
}
