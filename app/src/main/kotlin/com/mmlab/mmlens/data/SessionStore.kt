package com.mmlab.mmlens.data

import android.graphics.Bitmap
import android.util.AtomicFile
import com.mmlab.mmlens.domain.Session
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File

/** كل جلسة مجلد على الجهاز: ملف session.json وصورها. لا يغادر شيء منها الجهاز من هنا. */
class SessionStore(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<Session>> = _all.asStateFlow()

    private fun dir(id: String) = File(root, id)

    /** ملف تالف لا يُسقط التطبيق ولا بقية التقارير. */
    private fun load(): List<Session> = root.listFiles().orEmpty().mapNotNull { d ->
        runCatching { json.decodeFromString<Session>(AtomicFile(File(d, FILE)).readFully().decodeToString()) }.getOrNull()
            // جلسة أُغلق التطبيق أثناءها: تصبح تقريرًا منتهيًا بما حُفظ منها
            ?.let { s -> if (s.endMs == null) s.copy(endMs = s.shots.lastOrNull()?.timeMs ?: s.startMs) else s }
    }.sortedByDescending { it.startMs }

    fun get(id: String) = _all.value.firstOrNull { it.id == id }

    @Synchronized
    fun save(s: Session) {
        dir(s.id).mkdirs()
        // كتابة ذرّية: لا يبقى ملف نصف مكتوب إن أُغلق التطبيق
        val f = AtomicFile(File(dir(s.id), FILE))
        val out = f.startWrite()
        runCatching { out.write(json.encodeToString(Session.serializer(), s).toByteArray()) }
            .onSuccess { f.finishWrite(out) }.onFailure { f.failWrite(out); throw it }
        _all.value = (_all.value.filter { it.id != s.id } + s).sortedByDescending { it.startMs }
    }

    /** تعديل آمن عند التزامن: الكاميرا والعامل الخلفي قد يعدّلان الجلسة نفسها. */
    @Synchronized
    fun update(id: String, change: (Session) -> Session): Session? = get(id)?.let(change)?.also(::save)

    @Synchronized
    fun delete(id: String) {
        dir(id).deleteRecursively()
        _all.value = _all.value.filter { it.id != id }
    }

    fun image(sessionId: String, name: String) = File(dir(sessionId), name)

    fun putImage(sessionId: String, name: String, jpeg: ByteArray) {
        dir(sessionId).mkdirs()
        image(sessionId, name).writeBytes(jpeg)
    }

    fun bytesUsed(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    private companion object { const val FILE = "session.json" }
}

fun Bitmap.jpeg(quality: Int = 88): ByteArray = ByteArrayOutputStream().also { compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
