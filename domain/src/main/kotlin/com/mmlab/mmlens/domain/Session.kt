package com.mmlab.mmlens.domain

import kotlinx.serialization.Serializable

/** حالة الطلب السحابي للعنصر. PENDING ينتظر الإنترنت أو النتيجة. */
@Serializable enum class Status { NONE, PENDING, DONE, FAILED }

/** الطلبات السحابية التي ترسل صورة العنصر نفسها، فيمكن تأجيلها حتى يعود الإنترنت. */
@Serializable enum class Deep { EXPLAIN, INSPECT, COUNT }

@Serializable data class Ask(val deep: Deep, val prompt: String)

@Serializable data class Pt(val x: Float, val y: Float)

/** عنصر في السجل: كل ما عُرف عن شيء فُتحت بطاقته. [image] اسم الصورة المموّهة داخل مجلد الجلسة. */
@Serializable
data class Finding(
    val id: String,
    val timeMs: Long,
    val kind: Kind,
    val key: String,
    val name: String,
    val lens: Lens = Lens.GENERAL,
    /** ثقة الجهاز بالاسم من 0 إلى 100. */
    val score: Int? = null,
    val image: String = "",
    /** النص المقروء، ويعدّله المستخدم قبل ربطه بالبحث. */
    val text: String = "",
    val codes: List<String> = emptyList(),
    /** ما كتبه المستخدم في «كتابة المطلوب». */
    val query: String = "",
    val ask: Ask? = null,
    val status: Status = Status.NONE,
    val result: Analysis? = null,
    /** نتيجة فحص العيوب. */
    val check: Analysis? = null,
    val compare: Analysis? = null,
    val translation: String = "",
    val count: Int? = null,
    /** مجموع اللقطات التي جمعها المستخدم بزر «جمع». */
    val sum: Int = 0,
    val points: List<Pt> = emptyList(),
    val measures: List<Measure> = emptyList(),
    val measureImage: String = "",
    val track: TrackLog? = null,
    val note: String = "",
    val place: String = "",
    /** غيّر المستخدم الاسم بنفسه، فلا يبدّله النموذج. */
    val renamed: Boolean = false,
) {
    val person get() = kind == Kind.OBJECT && key == "person"

    /** لا نتيجة ولا قياس ولا تعديل بعد، فيمكن تحديث صورته بأحدث لقطة. */
    val plain get() = status == Status.NONE && result == null && check == null && compare == null && count == null && measures.isEmpty()

    /** العدد الذي يظهر في السجل والتقرير. */
    val total get() = if (sum > 0) sum else count

    /** العنصر نفسه في الجلسة: النص بحروفه، والشيء بنوعه وتشابه صورته. */
    fun sameAs(o: Finding, similarity: Float?): Boolean {
        if (kind != o.kind || lens == Lens.COUNT != (o.lens == Lens.COUNT) || query != o.query) return false
        if (lens == Lens.COUNT) return key == o.key
        return if (kind == Kind.OBJECT) key == o.key && similarity != null && similarity >= .82f
        else letters(key).let { it.isNotEmpty() && it == letters(o.key) }
    }
}

private fun letters(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

@Serializable
data class Session(
    val id: String,
    /** فارغ: يُكتب العنوان من المحتوى. */
    val title: String = "",
    val lang: String,
    val startMs: Long,
    val lastMs: Long = startMs,
    val endMs: Long? = null,
    val items: List<Finding> = emptyList(),
    val summary: String = "",
    val notes: List<String> = emptyList(),
) {
    val pending get() = items.any { it.status == Status.PENDING }

    /** انتهت بإغلاق التطبيق أو بعد توقف طويل. */
    fun active(nowMs: Long) = endMs == null && nowMs - lastMs < IDLE_MS

    /** ملاحظات التقرير: ملاحظات الملخص، وإلا ملاحظات العناصر دون تكرار. */
    fun allNotes() = notes.ifEmpty { items.flatMap { it.result?.notes.orEmpty() + it.check?.notes.orEmpty() }.distinct() }

    /** أي تغيير في العناصر يجعل الملخص السابق قديمًا. */
    fun change(id: String, f: (Finding) -> Finding) = copy(items = items.map { if (it.id == id) f(it) else it }, summary = "", notes = emptyList())
    fun add(f: Finding) = copy(items = items + f, lastMs = maxOf(lastMs, f.timeMs), summary = "", notes = emptyList())
    fun drop(ids: Set<String>) = copy(items = items.filter { it.id !in ids }, summary = "", notes = emptyList())

    companion object { const val IDLE_MS = 15 * 60_000L }
}

/** يعزل النص اللاتيني حتى لا ينقلب ترتيبه داخل سطر عربي (مثل 24.5 °C). */
fun isolate(s: String) = if (s.any { it in 'A'..'z' || it.isDigit() }) "\u2068$s\u2069" else s

/** سطر الشرح البسيط من الجهاز: أسماء الأشياء مع العدد، مثل «شخص ×2، كرسي». */
object LiveLine {
    fun of(now: List<Detection>, lang: String, name: (Detection) -> String): String {
        val sep = if (lang == "ar") "، " else ", "
        return now.groupBy { name(it) }.entries.sortedByDescending { e -> e.value.maxOf { it.score } }.take(4)
            .joinToString(sep) { (n, l) ->
                val safe = isolate(n.lineSequence().first().take(40))
                if (l.size > 1) "$safe ×${l.size}" else safe
            }
    }
}
