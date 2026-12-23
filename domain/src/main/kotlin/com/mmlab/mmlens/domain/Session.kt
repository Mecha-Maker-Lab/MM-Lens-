package com.mmlab.mmlens.domain

import kotlinx.serialization.Serializable

@Serializable enum class ShotStatus { PENDING, DONE, FAILED }

/** لقطة ضغط عليها المستخدم للتحليل. [image] اسم ملف الصورة المموّهة داخل مجلد الجلسة. */
@Serializable
data class Shot(
    val id: String,
    val timeMs: Long,
    val image: String,
    val prompt: String,
    val status: ShotStatus = ShotStatus.PENDING,
    val result: Analysis? = null,
)

/** سطر في جدول البيانات: ما رآه الجهاز أثناء الجلسة. */
@Serializable
data class Seen(val kind: Kind, val key: String, val text: String, val count: Int, val firstMs: Long)

@Serializable
data class Session(
    val id: String,
    val title: String,
    val lang: String,
    val startMs: Long,
    val endMs: Long? = null,
    val shots: List<Shot> = emptyList(),
    val seen: List<Seen> = emptyList(),
    val summary: String = "",
    val notes: List<String> = emptyList(),
) {
    val pending get() = shots.any { it.status == ShotStatus.PENDING }

    /** ملاحظات التقرير: ملاحظات الملخص، وإلا ملاحظات اللقطات دون تكرار. */
    fun allNotes() = notes.ifEmpty { shots.flatMap { it.result?.notes.orEmpty() }.distinct() }
}

/** يجمع ما يظهر أثناء الجلسة: أكبر عدد ظهر معًا لكل شيء، وكل نص أو رمز مرة واحدة. */
class Recorder(initial: List<Seen> = emptyList()) {
    private val rows = LinkedHashMap<String, Seen>()

    init { initial.forEach { rows[id(it.kind, it.key)] = it } }

    private fun id(kind: Kind, key: String) = "$kind|" + key.lowercase().filter { it.isLetterOrDigit() }

    /** يعيد true إن تغيّر الجدول، حتى لا نحفظ دون داعٍ. يُستدعى من خيط الكاميرا بينما تقرأ الواجهة الصفوف. */
    @Synchronized
    fun observe(now: List<Detection>, timeMs: Long, name: (Detection) -> String): Boolean {
        var changed = false
        for ((id, group) in now.groupBy { id(it.kind, it.key) }) {
            val d = group.first()
            if (d.kind == Kind.TEXT && d.key.count { it.isLetterOrDigit() } < 3) continue
            val old = rows[id]
            val count = if (d.kind == Kind.OBJECT) group.size else 1
            if (old == null) {
                if (rows.size >= LIMIT) continue
                rows[id] = Seen(d.kind, d.key, name(d), count, timeMs)
                changed = true
            } else if (count > old.count) {
                rows[id] = old.copy(count = count)
                changed = true
            }
        }
        return changed
    }

    @Synchronized
    fun rows() = rows.values.toList()

    companion object { const val LIMIT = 300 }
}

/** يعزل النص اللاتيني حتى لا ينقلب ترتيبه داخل سطر عربي (مثل 24.5 °C). */
fun isolate(s: String) = if (s.any { it in 'A'..'z' || it.isDigit() }) "\u2068$s\u2069" else s

/** سطر الشرح البسيط من الجهاز: أسماء الأشياء مع العدد، مثل «شخص ×2، كرسي». */
object LiveLine {
    fun of(now: List<Detection>, lang: String, name: (Detection) -> String): String {
        val sep = if (lang == "ar") "، " else ", "
        return now.groupBy { name(it) }.entries.sortedByDescending { e -> e.value.maxOf { it.score } }.take(4)
            .joinToString(sep) { (n, l) -> val safe = isolate(n)
                if (l.size > 1) "$safe ×${l.size}" else safe
            }
    }
}
