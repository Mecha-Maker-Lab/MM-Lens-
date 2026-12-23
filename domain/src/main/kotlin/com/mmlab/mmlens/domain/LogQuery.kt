package com.mmlab.mmlens.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** مرشحات السجل. DEFECTS كل ما فُحص. */
enum class LogKind {
    ALL, OBJECTS, TEXTS, MEASURES, DEFECTS;

    fun has(f: Finding) = when (this) {
        ALL -> true
        OBJECTS -> f.kind == Kind.OBJECT || f.kind == Kind.DIAGRAM
        TEXTS -> f.kind == Kind.TEXT || f.kind == Kind.CODE
        MEASURES -> f.measures.isNotEmpty()
        DEFECTS -> f.check != null
    }
}

/** يوحّد أشكال الحروف العربية ويزيل التشكيل حتى يجد البحث الكلمة كيفما كُتبت. */
fun fold(s: String): String = buildString {
    for (c in s.lowercase()) when (c) {
        'أ', 'إ', 'آ', 'ٱ' -> append('ا')
        'ة' -> append('ه')
        'ى' -> append('ي')
        in '\u064B'..'\u0652', 'ـ', '\u2068', '\u2069' -> Unit
        in '٠'..'٩' -> append('0' + (c - '٠'))
        else -> append(c)
    }
}

/** بحث على الجهاز بجملة عادية: كلمات ووقت ونوع، مثل «أرني كل الأجهزة التي فحصتها الأسبوع الماضي». */
data class LogQuery(val words: List<String>, val from: Long?, val to: Long?, val kind: LogKind?) {
    fun matches(f: Finding): Boolean {
        if (from != null && f.timeMs < from || to != null && f.timeMs >= to || kind != null && !kind.has(f)) return false
        if (words.isEmpty()) return true
        val hay = haystack(f)
        return words.all { it in hay }
    }

    companion object {
        private fun haystack(f: Finding): String {
            fun parts(a: Analysis?) = if (a == null) emptyList() else
                listOf(a.title, a.summary, a.details, a.caution) + a.items.flatMap { listOf(it.name, it.value) } +
                    a.texts.flatMap { listOf(it.original, it.translation) } + a.notes + a.defects.map { it.name }
            return fold((listOf(f.name, f.key, f.text, f.note, f.place, f.translation, f.query) + f.codes + parts(f.result) + parts(f.check)).joinToString("\n"))
        }

        private val FILLER = ("ارني اعرض اظهر ابحث عن كل جميع التي الذي اللي في من ما منذ خلال مع هذا هذه تم فحصتها فحصته فحصت رايتها رايته رايت صورتها صورته صورت حفظتها حفظته سجلتها قراتها لي " +
            "show me find search all the that i we scanned inspected saw seen checked captured in from during on of for my a an and").split(' ').toSet()
        private val KINDS = mapOf(
            LogKind.OBJECTS to "اجهزه اشياء عناصر devices objects things items", LogKind.TEXTS to "نصوص ملصقات رموز باركود texts labels codes barcodes",
            LogKind.MEASURES to "قياسات مقاسات measurements measures", LogKind.DEFECTS to "عيوب فحوصات defects inspections",
        ).flatMap { (k, v) -> v.split(' ').map { it to k } }.toMap()

        fun parse(text: String, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): LogQuery {
            var s = " " + fold(text).replace(Regex("""[؟?،,.!:؛;"'«»]"""), " ").replace(Regex("""\s+"""), " ").trim() + " "
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            // الأسبوع يبدأ الأحد في العربية والاثنين في الإنجليزية
            val start = if (text.any { it in '\u0600'..'\u06FF' }) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
            val week = today.with(TemporalAdjusters.previousOrSame(start))
            val month = today.withDayOfMonth(1)
            val times: List<Pair<List<String>, Pair<LocalDate, LocalDate>>> = listOf(
                listOf("الاسبوع الماضي", "الاسبوع الفائت", "الاسبوع السابق", "last week") to (week.minusWeeks(1) to week),
                listOf("هذا الاسبوع", "الاسبوع الحالي", "this week") to (week to week.plusWeeks(1)),
                listOf("الشهر الماضي", "الشهر الفائت", "الشهر السابق", "last month") to (month.minusMonths(1) to month),
                listOf("هذا الشهر", "الشهر الحالي", "this month") to (month to month.plusMonths(1)),
                listOf("اليوم", "today") to (today to today.plusDays(1)),
                listOf("امس", "البارحه", "yesterday") to (today.minusDays(1) to today),
            )
            var range: Pair<LocalDate, LocalDate>? = null
            for ((names, r) in times) {
                val n = names.firstOrNull { " $it " in s } ?: continue
                range = r
                s = s.replace(" $n ", " ")
                break
            }
            var kind: LogKind? = null
            val words = mutableListOf<String>()
            for (raw in s.trim().split(' ').filter { it.isNotEmpty() }) {
                if (raw in FILLER) continue
                val w = stem(raw)
                val k = KINDS[w] ?: KINDS[raw]
                if (k != null && kind == null) kind = k else if (w !in FILLER) words += w
            }
            fun ms(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
            return LogQuery(words, range?.first?.let(::ms), range?.second?.let(::ms), kind)
        }

        /** يزيل «ال» وجمع المؤنث حتى تجد «العدادات» كلمة «عداد». */
        private fun stem(w: String): String {
            var s = w
            for (p in listOf("وال", "بال", "لل", "ال")) if (s.startsWith(p) && s.length - p.length >= 3) { s = s.removePrefix(p); break }
            return if (s.endsWith("ات") && s.length >= 5 && s !in KINDS) s.removeSuffix("ات") else s
        }
    }
}
