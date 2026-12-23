package com.mmlab.mmlens.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** مصادر التحليل العميق. MMLENS خادم التطبيق المجاني؛ والبقية بمفتاح المستخدم. */
@Serializable
enum class Provider(val title: String, val keyUrl: String, val policyUrl: String) {
    MMLENS("MM Lens", "", ""),
    OPENROUTER("OpenRouter", "https://openrouter.ai/keys", "https://openrouter.ai/privacy"),
    GEMINI("Google Gemini", "https://aistudio.google.com/apikey", "https://ai.google.dev/gemini-api/terms"),
    CLAUDE("Anthropic Claude", "https://platform.claude.com/settings/keys", "https://www.anthropic.com/legal/privacy"),
    OPENAI("OpenAI", "https://platform.openai.com/api-keys", "https://openai.com/policies/privacy-policy"),
}

data class HttpCall(val url: String, val headers: Map<String, String>, val body: String?)

@Serializable data class ModelInfo(val id: String, val name: String, val free: Boolean)

/** يبني طلبات كل مزود ويقرأ ردوده. لا شبكة هنا حتى يُختبر بسهولة. */
object ProviderApi {
    /** موجّه OpenRouter الذي يختار نموذجًا مجانيًا متاحًا؛ هو الاختيار الموصى به. */
    const val OPENROUTER_FREE = "openrouter/free"

    fun defaultModel(p: Provider) = if (p == Provider.OPENROUTER) OPENROUTER_FREE else ""

    private fun auth(p: Provider, key: String) = when (p) {
        Provider.GEMINI -> mapOf("x-goog-api-key" to key)
        Provider.CLAUDE -> mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01")
        else -> mapOf("Authorization" to "Bearer $key")
    }

    fun listModels(p: Provider, key: String) = HttpCall(
        when (p) {
            Provider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200"
            Provider.CLAUDE -> "https://api.anthropic.com/v1/models?limit=100"
            Provider.OPENAI -> "https://api.openai.com/v1/models"
            else -> "https://openrouter.ai/api/v1/models"
        },
        auth(p, key), null,
    )

    fun parseModels(p: Provider, body: String): List<ModelInfo> {
        val root = Json.parseToJsonElement(body).jsonObject
        val list = when (p) {
            Provider.GEMINI -> root.arr("models").filter { m -> m.arr0("supportedGenerationMethods").any { it.text() == "generateContent" } }
                .map { ModelInfo(it.s("name").removePrefix("models/"), it.s("displayName"), false) }.filter { m -> NOT_VISION.none { it in m.id } }
            Provider.CLAUDE -> root.arr("data").map { ModelInfo(it.s("id"), it.s("display_name"), false) }
            Provider.OPENAI -> root.arr("data").map { ModelInfo(it.s("id"), it.s("id"), false) }
                .filter { m -> m.id.startsWith("gpt-") && NOT_VISION.none { it in m.id } }.sortedByDescending { it.id }
            else -> root.arr("data").filter { m -> (m["architecture"] as? JsonObject)?.arr0("input_modalities").orEmpty().any { it.text() == "image" } }
                .map { m ->
                    val price = m["pricing"] as? JsonObject
                    ModelInfo(m.s("id"), m.s("name"), price != null && price.s("prompt").toDoubleOrNull() == 0.0 && price.s("completion").toDoubleOrNull() == 0.0)
                }.sortedByDescending { it.free }
        }
        return list.filter { it.id.isNotBlank() }.map { if (it.name.isBlank()) it.copy(name = it.id) else it }
    }

    private val NOT_VISION = listOf("audio", "realtime", "transcribe", "tts", "image", "search", "instruct", "gpt-3.5")

    fun ask(p: Provider, key: String, model: String, prompt: String, jpegBase64: String?): HttpCall = when (p) {
        Provider.GEMINI -> HttpCall(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", auth(p, key),
            buildJsonObject {
                putJsonArray("contents") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") {
                            if (jpegBase64 != null) addJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", jpegBase64) } }
                            addJsonObject { put("text", prompt) }
                        }
                    }
                }
                // بعض النماذج المفتوحة لدى Google ترفض وضع JSON، والتعليمات نفسها تطلبه على أي حال
                if (model.startsWith("gemini-")) putJsonObject("generationConfig") { put("responseMimeType", "application/json") }
            }.toString(),
        )
        Provider.CLAUDE -> HttpCall(
            "https://api.anthropic.com/v1/messages", auth(p, key),
            buildJsonObject {
                put("model", model)
                put("max_tokens", 8000)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            if (jpegBase64 != null) addJsonObject {
                                put("type", "image")
                                putJsonObject("source") { put("type", "base64"); put("media_type", "image/jpeg"); put("data", jpegBase64) }
                            }
                            addJsonObject { put("type", "text"); put("text", prompt) }
                        }
                    }
                }
            }.toString(),
        )
        else -> HttpCall(
            if (p == Provider.OPENAI) "https://api.openai.com/v1/chat/completions" else "https://openrouter.ai/api/v1/chat/completions",
            auth(p, key),
            buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            addJsonObject { put("type", "text"); put("text", prompt) }
                            if (jpegBase64 != null) addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$jpegBase64") }
                            }
                        }
                    }
                }
            }.toString(),
        )
    }

    /** نص الرد من جسم JSON لكل مزود. */
    fun replyText(p: Provider, body: String): String {
        val text = runCatching {
            val root = Json.parseToJsonElement(body).jsonObject
            when (p) {
                Provider.GEMINI -> (root.arr("candidates").first()["content"] as JsonObject).arr("parts")
                    .filter { it["thought"]?.text() != "true" }.joinToString("") { it.s("text") }
                Provider.CLAUDE -> root.arr("content").filter { it.s("type") == "text" }.joinToString("") { it.s("text") }
                else -> (root.arr("choices").first()["message"] as JsonObject).s("content")
            }
        }.getOrDefault("")
        if (text.isBlank()) throw AnalysisException(Failure.BAD_REPLY)
        return text
    }

    fun failureOf(status: Int, body: String): Failure = when {
        status == 401 || status == 403 || (status == 400 && "API_KEY_INVALID" in body) -> Failure.BAD_KEY
        status == 404 -> Failure.NEEDS_MODEL
        status == 402 || status == 429 || status == 503 || status == 529 -> Failure.BUSY
        else -> Failure.SERVICE
    }

    private fun JsonObject.arr0(k: String) = (this[k] as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.arr(k: String) = arr0(k).filterIsInstance<JsonObject>()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun kotlinx.serialization.json.JsonElement.text() = (this as? JsonPrimitive)?.contentOrNull.orEmpty()
}
