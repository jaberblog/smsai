package com.smsai.autoreply

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : Exception(message)

object AiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    /** Accepts ".../v1", ".../v1/" or the full ".../v1/chat/completions". */
    fun normalizeBase(raw: String): String {
        var u = raw.trim().trimEnd('/')
        for (suffix in listOf("/chat/completions", "/models")) {
            if (u.endsWith(suffix)) u = u.removeSuffix(suffix).trimEnd('/')
        }
        return u
    }

    private fun str(o: JSONObject, key: String): String =
        if (o.isNull(key)) "" else o.optString(key, "")

    /** Blocking call — run on a background thread. messages = (role, content). */
    fun chat(cfg: ApiConfig, messages: List<Pair<String, String>>): String {
        require(cfg.baseUrl.isNotBlank()) { "آدرس API خالی است" }
        require(cfg.model.isNotBlank()) { "مدل انتخاب نشده است" }

        val arr = JSONArray()
        for ((role, content) in messages) {
            arr.put(JSONObject().put("role", role).put("content", content))
        }
        val body = JSONObject()
            .put("model", cfg.model)
            .put("messages", arr)
            .put("stream", true)
            .put("max_tokens", cfg.maxTokens)

        val req = Request.Builder()
            .url(normalizeBase(cfg.baseUrl) + "/chat/completions")
            .header("Authorization", "Bearer ${cfg.apiKey}")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()

        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                val err = resp.body?.string().orEmpty().take(300)
                throw ApiException(resp.code, "HTTP ${resp.code}: $err")
            }
            val src = resp.body?.source() ?: throw ApiException(resp.code, "پاسخ خالی از سرور")
            val sse = StringBuilder()
            val raw = StringBuilder()
            var sawSse = false

            while (true) {
                val line = src.readUtf8Line() ?: break
                raw.append(line).append('\n')
                if (!line.startsWith("data:")) continue
                sawSse = true
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break
                try {
                    val choices = JSONObject(data).optJSONArray("choices") ?: continue
                    if (choices.length() == 0) continue
                    val ch = choices.getJSONObject(0)
                    val delta = ch.optJSONObject("delta")
                    val piece = when {
                        delta != null -> str(delta, "content")
                        ch.optJSONObject("message") != null -> str(ch.getJSONObject("message"), "content")
                        else -> ""
                    }
                    sse.append(piece)
                } catch (_: Exception) {
                    // ignore malformed chunk
                }
            }

            val result = if (sawSse) {
                sse.toString()
            } else {
                // server ignored stream=true and returned a normal JSON body
                val j = JSONObject(raw.toString().trim())
                val choices = j.optJSONArray("choices")
                    ?: throw ApiException(200, "پاسخ نامعتبر: ${raw.toString().take(200)}")
                str(choices.getJSONObject(0).getJSONObject("message"), "content")
            }
            val text = result.trim()
            if (text.isEmpty()) throw ApiException(200, "مدل پاسخ خالی برگرداند")
            text
        }
    }

    /** GET {base}/models -> list of model ids */
    fun listModels(cfg: ApiConfig): List<String> {
        require(cfg.baseUrl.isNotBlank()) { "آدرس API خالی است" }
        val req = Request.Builder()
            .url(normalizeBase(cfg.baseUrl) + "/models")
            .header("Authorization", "Bearer ${cfg.apiKey}")
            .get()
            .build()

        return client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw ApiException(resp.code, "HTTP ${resp.code}: ${text.take(300)}")
            val trimmed = text.trim()
            val arr: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val o = JSONObject(trimmed)
                o.optJSONArray("data") ?: o.optJSONArray("models") ?: JSONArray()
            }
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val item = arr.get(i)
                val id = if (item is JSONObject) {
                    if (item.has("id")) item.optString("id") else item.optString("name")
                } else item.toString()
                if (id.isNotBlank()) out.add(id)
            }
            out.distinct().sorted()
        }
    }
}
