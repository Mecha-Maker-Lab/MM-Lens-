package com.mmlab.mmlens.domain

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/** إطار بإحداثيات نسبية (0..1) من الصورة القائمة. */
@Serializable
data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    val w get() = r - l
    val h get() = b - t
    val area get() = max(0f, w) * max(0f, h)
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2

    fun contains(x: Float, y: Float) = x in l..r && y in t..b

    /** نسبة التداخل بين إطارين (IoU). */
    fun iou(o: Box): Float {
        val i = max(0f, min(r, o.r) - max(l, o.l)) * max(0f, min(b, o.b) - max(t, o.t))
        return if (i <= 0f) 0f else i / (area + o.area - i)
    }

    /** يصحح إطارًا مرسومًا بأي اتجاه ويقصه على حدود الصورة. */
    fun normalized() = Box(
        min(l, r).coerceIn(0f, 1f), min(t, b).coerceIn(0f, 1f),
        max(l, r).coerceIn(0f, 1f), max(t, b).coerceIn(0f, 1f),
    )

    fun padded(p: Float) = Box(l - w * p, t - h * p, r + w * p, b + h * p).normalized()

    fun mix(o: Box, k: Float) = Box(l + (o.l - l) * k, t + (o.t - t) * k, r + (o.r - r) * k, b + (o.b - b) * k)
}

/** فئات التركيز الأربع. CODE تشمل الباركود والقيم المقروءة من العدادات. */
@Serializable
enum class Kind { OBJECT, TEXT, CODE, DIAGRAM }

/** شيء مكتشف. [key] اسم ثابت للأشياء (مثل "chair")، أو النص نفسه للنصوص والرموز. */
data class Detection(val kind: Kind, val key: String, val score: Float, val box: Box, val id: Int = 0)

private val READING = Regex("""^[-+]?[\d٠-٩]+([.,:/][\d٠-٩]+)*\s*(%|°\s?[CF]?|[a-zA-Zµ]{1,4}(/[a-zA-Z]{1,3}|[²³23])?)?$""")

/** النص الذي هو رقم مع وحدة اختيارية يُعد قياسًا، وغيره نصًا. */
fun textKind(text: String): Kind = if (READING.matches(text.trim())) Kind.CODE else Kind.TEXT

/**
 * يثبّت الوسوم بين الإطارات: يظهر الشيء بعد رؤيته [minHits] مرات، ويبقى حتى [maxMisses] إطارات غياب،
 * وتتحرك حدوده بنعومة حتى لا ترتجف فوق الصورة.
 */
class Tracker(private val minHits: Int = 2, private val maxMisses: Int = 5, private val smooth: Float = 0.55f) {
    private class Track(var d: Detection, var hits: Int, var misses: Int)

    private val tracks = mutableListOf<Track>()
    private var nextId = 1

    fun update(found: List<Detection>): List<Detection> {
        val free = tracks.toMutableList()
        for (d in found.sortedByDescending { it.score }) {
            // نربط بأفضل تتبع من النوع نفسه؛ النصوص تُقبل ولو تغيّر حرف لأن المكان واحد
            val hit = free.filter { it.d.kind == d.kind && (d.kind != Kind.OBJECT || it.d.key == d.key) }
                .maxByOrNull { it.d.box.iou(d.box) }?.takeIf { it.d.box.iou(d.box) > 0.25f }
            if (hit != null) {
                free -= hit
                hit.d = d.copy(id = hit.d.id, box = hit.d.box.mix(d.box, smooth), score = hit.d.score * .6f + d.score * .4f)
                hit.hits++
                hit.misses = 0
            } else {
                tracks += Track(d.copy(id = nextId++), 1, 0)
            }
        }
        free.forEach { it.misses++ }
        tracks.removeAll { it.misses > maxMisses || (it.hits < minHits && it.misses > 1) }
        return tracks.filter { it.hits >= minHits }.map { it.d }
    }

    fun clear() = tracks.clear()
}

/** العدسات الأربع: كل عدسة تغيّر ما يُبرز على الصورة، والتفاصيل تبقى في البطاقة. */
@Serializable
enum class Lens {
    GENERAL, INSPECT, TEXT, COUNT;

    /** الوضع الحر يعمل كله على الجهاز، وفحص العيوب يحتاج النموذج السحابي. */
    val free get() = this != INSPECT
}

object LabelPicker {
    const val MAX = 5
    private const val MAX_TEXT = 14

    /** الوسوم المعروضة: الأوضح والأكبر دون تكديس، حسب العدسة. [countKey] النوع الذي يُعد. */
    fun pick(all: List<Detection>, lens: Lens = Lens.GENERAL, countKey: String? = null): List<Detection> {
        val pool = when (lens) {
            Lens.GENERAL -> all
            Lens.INSPECT -> all.filter { it.kind == Kind.OBJECT }
            Lens.TEXT -> all.filter { it.kind != Kind.OBJECT }
            Lens.COUNT -> return all.filter { it.kind == Kind.OBJECT && it.key == countKey }
        }
        val max = if (lens == Lens.TEXT) MAX_TEXT else MAX
        val out = mutableListOf<Detection>()
        for (d in pool.sortedByDescending { it.score * (0.35f + min(it.box.area, 0.4f)) }) {
            if (out.size == max) break
            if (out.none { it.box.iou(d.box) > 0.6f }) out += d
        }
        return out
    }

    /** أصغر شيء تحت الإصبع، لأن الأشياء الصغيرة تكون غالبًا داخل الكبيرة. */
    fun hit(shown: List<Detection>, x: Float, y: Float): Detection? =
        shown.filter { it.box.padded(.1f).contains(x, y) }.minByOrNull { it.box.area }

    /** مكان مربع تقريبًا حول الإصبع لشيء لا وسم عليه. [aspect] عرض الصورة على ارتفاعها. */
    fun around(x: Float, y: Float, aspect: Float): Box {
        val w = .42f
        val h = w * aspect
        val l = (x - w / 2).coerceIn(0f, 1f - w)
        val t = (y - h / 2).coerceIn(0f, max(0f, 1f - h))
        return Box(l, t, l + w, t + h).normalized()
    }
}

object Counting {
    /** عدد كل نوع ظاهر، والأكثر أولًا. */
    fun types(all: List<Detection>): List<Pair<String, Int>> =
        all.filter { it.kind == Kind.OBJECT }.groupingBy { it.key }.eachCount().toList().sortedByDescending { it.second }

    /** النوع المعدود: ما اختاره المستخدم، وإلا الأكثر ظهورًا. */
    fun key(all: List<Detection>, chosen: String?): String? = chosen ?: types(all).firstOrNull()?.first
}

/** يقترح عدسة أنسب للمشهد إن ثبت سببه [holdMs]، ومرة واحدة لكل عدسة حتى لا يزعج. */
class LensHint(private val holdMs: Long = 2_000, private val showMs: Long = 6_000) {
    private val done = mutableSetOf<Lens>()
    private var candidate: Lens? = null
    private var since = 0L

    fun update(all: List<Detection>, lens: Lens, nowMs: Long): Lens? {
        val fit = when {
            lens != Lens.GENERAL -> null
            all.count { it.kind == Kind.TEXT } >= 6 -> Lens.TEXT
            (Counting.types(all).firstOrNull()?.second ?: 0) >= 5 -> Lens.COUNT
            else -> null
        }?.takeIf { it !in done }
        if (fit != candidate) {
            // اختفى السبب بعد أن ظهر الاقتراح: يكفي ظهوره مرة
            candidate?.takeIf { nowMs - since > holdMs }?.let(done::add)
            candidate = fit
            since = nowMs
        }
        if (fit == null || nowMs - since < holdMs) return null
        if (nowMs - since > holdMs + showMs) { done += fit; return null }
        return fit
    }
}

/** يحوّل بين إحداثيات الصورة والشاشة عندما تملأ الصورة الشاشة ويُقص الزائد (FILL_CENTER). */
class ViewMap(imgW: Float, imgH: Float, viewW: Float, viewH: Float) {
    private val scale = max(viewW / imgW, viewH / imgH)
    private val w = imgW * scale
    private val h = imgH * scale
    private val dx = (viewW - w) / 2
    private val dy = (viewH - h) / 2

    fun toView(b: Box) = Box(b.l * w + dx, b.t * h + dy, b.r * w + dx, b.b * h + dy)
    fun toImage(x: Float, y: Float) = ((x - dx) / w) to ((y - dy) / h)
}
