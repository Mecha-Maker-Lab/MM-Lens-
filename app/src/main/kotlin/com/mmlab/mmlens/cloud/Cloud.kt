package com.mmlab.mmlens.cloud

import android.content.Context
import android.util.Base64
import com.mmlab.mmlens.BuildConfig
import com.mmlab.mmlens.data.KeyVault
import com.mmlab.mmlens.data.Prefs
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.HttpCall
import com.mmlab.mmlens.domain.ModelInfo
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.ProviderApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class HttpReply(val status: Int, val body: String)

/** ينفّذ طلبًا واحدًا؛ انقطاع الشبكة يصبح NO_NETWORK. */
fun httpSend(call: HttpCall): HttpReply {
    val c = URL(call.url).openConnection() as HttpURLConnection
    var connected = false
    try {
        c.connectTimeout = 15_000
        c.readTimeout = 90_000
        // مفتاح ملصوق خطأً قد يحوي رموزًا لا تقبلها ترويسة HTTP
        try {
            call.headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        } catch (_: IllegalArgumentException) {
            throw AnalysisException(Failure.BAD_KEY)
        }
        if (call.body != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        c.connect()
        connected = true
        if (call.body != null) {
            c.outputStream.use { it.write(call.body!!.toByteArray()) }
        }
        val status = c.responseCode
        val stream = if (status in 200..299) c.inputStream else c.errorStream
        return HttpReply(status, stream?.use { it.readBytes().decodeToString() }.orEmpty())
    } catch (_: SocketTimeoutException) {
        // اتصلنا لكن الرد تأخر: النموذج بطيء أو مزدحم وليس انقطاعًا
        throw AnalysisException(if (connected) Failure.BUSY else Failure.NO_NETWORK)
    } catch (_: IOException) {
        throw AnalysisException(Failure.NO_NETWORK)
    } finally {
        c.disconnect()
    }
}

/** يرسل الطلب للمزود المختار: مباشرة بمفتاح المستخدم، أو عبر خادم MM Lens المجاني. */
class Cloud(
    private val prefs: Prefs,
    private val keys: KeyVault,
    private val google: GoogleAuth,
    private val io: CoroutineDispatcher,
    private val send: (HttpCall) -> HttpReply = ::httpSend,
) {
    /** يعيد نص الرد. [jpeg] فارغ لملخص التقرير والترجمة، ولا يُحسبان من الحد اليومي. */
    suspend fun ask(context: Context, prompt: String, jpeg: ByteArray?): String {
        val p = prefs.provider
        return if (p == Provider.MMLENS) server(context, prompt, jpeg) else withContext(io) {
            val key = keys.get(p) ?: throw AnalysisException(Failure.NEEDS_KEY)
            val model = prefs.model(p).ifBlank { throw AnalysisException(Failure.NEEDS_MODEL) }
            val r = send(ProviderApi.ask(p, key, model, prompt, jpeg?.b64()))
            if (r.status !in 200..299) throw AnalysisException(ProviderApi.failureOf(r.status, r.body))
            ProviderApi.replyText(p, r.body)
        }
    }

    suspend fun models(p: Provider): List<ModelInfo> = withContext(io) {
        val r = send(ProviderApi.listModels(p, keys.get(p) ?: throw AnalysisException(Failure.NEEDS_KEY)))
        if (r.status !in 200..299) throw AnalysisException(ProviderApi.failureOf(r.status, r.body))
        runCatching { ProviderApi.parseModels(p, r.body) }.getOrElse { throw AnalysisException(Failure.SERVICE) }
    }

    private suspend fun server(context: Context, prompt: String, jpeg: ByteArray?): String {
        if (BuildConfig.SERVER_URL.isBlank()) throw AnalysisException(Failure.NEEDS_KEY)
        val token = google.token(context, interactive = false) ?: throw AnalysisException(Failure.NEEDS_SIGN_IN)
        val body = buildJsonObject { put("prompt", prompt); if (jpeg != null) put("image", jpeg.b64()) }.toString()
        val r = withContext(io) { send(HttpCall("${BuildConfig.SERVER_URL}/analyze", mapOf("Authorization" to "Bearer $token"), body)) }
        r.field("left")?.toIntOrNull()?.let { prefs.left = it }
        when (r.status) {
            in 200..299 -> Unit
            401 -> throw AnalysisException(Failure.NEEDS_SIGN_IN)
            402 -> throw AnalysisException(Failure.QUOTA)
            else -> throw AnalysisException(ProviderApi.failureOf(r.status, r.body))
        }
        return r.field("text") ?: throw AnalysisException(Failure.BAD_REPLY)
    }

    /** معرّف المستخدم لدى الخادم، يُربط به إعلان المكافأة ليتحقق منه الخادم بنفسه. ويحدّث الرصيد المتبقي. */
    suspend fun rewardUser(context: Context): String? {
        val token = google.token(context, interactive = false) ?: return null
        return withContext(io) {
            runCatching { send(HttpCall("${BuildConfig.SERVER_URL}/me", mapOf("Authorization" to "Bearer $token"), null)) }.getOrNull()?.let { r ->
                r.field("left")?.toIntOrNull()?.let { prefs.left = it }
                r.field("uid")
            }
        }
    }

    private fun HttpReply.field(k: String) =
        runCatching { ((Json.parseToJsonElement(body) as JsonObject)[k] as? JsonPrimitive)?.contentOrNull }.getOrNull()

    private fun ByteArray.b64() = Base64.encodeToString(this, Base64.NO_WRAP)
}
