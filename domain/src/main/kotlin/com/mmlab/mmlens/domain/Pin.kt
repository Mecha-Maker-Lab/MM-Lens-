package com.mmlab.mmlens.domain

import kotlinx.serialization.Serializable
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** صورة رمادية صغيرة لمتابعة رقعة منها. */
class Gray(val w: Int, val h: Int, val px: ByteArray) {
    fun at(x: Int, y: Int) = px[y * w + x].toInt() and 0xFF
}

/**
 * يتابع أي جزء من الصورة ولو لم يعرف الكاشف نوعه: يحفظ رقعة 24×24 ويبحث عن أشبه مكان بها.
 * البحث قرب آخر مكان أولًا، وفي الصورة كلها إن ضاع.
 */
class PatchTracker(frame: Gray, start: Box) {
    private var patch = sample(frame, start)
    var box = start
        private set
    private var lost = false

    /** المكان الجديد، أو null إن لم يعد الجزء ظاهرًا. */
    fun update(f: Gray): Box? {
        var best = box
        var top = -1f
        fun tryAt(b: Box) {
            if (b.l < -.02f || b.t < -.02f || b.r > 1.02f || b.b > 1.02f) return
            val s = score(sample(f, b))
            if (s > top) { top = s; best = b }
        }
        if (lost) {
            val sx = max(box.w * .1f, .012f)
            val sy = max(box.h * .1f, .012f)
            var y = 0f
            while (y + box.h <= 1f) {
                var x = 0f
                while (x + box.w <= 1f) { tryAt(at(box, x + box.w / 2, y + box.h / 2, 1f)); x += sx }
                y += sy
            }
        } else {
            for (k in SCALES) for (i in -6..6) for (j in -6..6)
                tryAt(at(box, box.cx + i * box.w * .1f, box.cy + j * box.h * .1f, k))
        }
        // تدقيق المكان حول أفضل نتيجة
        for (step in floatArrayOf(.05f, .02f)) {
            val c = best
            for (k in SCALES) for (i in -2..2) for (j in -2..2) tryAt(at(c, c.cx + i * c.w * step, c.cy + j * c.h * step, k))
        }
        if (top < if (lost) FOUND else KEEP) { lost = true; return null }
        lost = false
        box = best
        // تحديث بطيء للرقعة يجاري تغيّر الزاوية والإضاءة دون انجراف سريع
        if (top > .85f) {
            val now = sample(f, best)
            for (i in patch.indices) patch[i] += (now[i] - patch[i]) * .04f
            normalize(patch, 0f)
        }
        return best
    }

    private fun score(o: FloatArray): Float { var s = 0f; for (i in o.indices) s += o[i] * patch[i]; return s }

    private companion object {
        const val N = 24
        const val KEEP = .55f
        const val FOUND = .72f
        val SCALES = floatArrayOf(.94f, 1f, 1.06f)

        fun at(b: Box, cx: Float, cy: Float, k: Float) = Box(cx - b.w * k / 2, cy - b.h * k / 2, cx + b.w * k / 2, cy + b.h * k / 2)

        fun sample(f: Gray, b: Box): FloatArray {
            val out = FloatArray(N * N)
            for (j in 0 until N) {
                val y = ((b.t + b.h * (j + .5f) / N) * f.h).toInt().coerceIn(0, f.h - 1)
                for (i in 0 until N) out[j * N + i] = f.at(((b.l + b.w * (i + .5f) / N) * f.w).toInt().coerceIn(0, f.w - 1), y).toFloat()
            }
            // جزء بلا أي ملامح لا يمكن تمييزه
            normalize(out, 4f)
            return out
        }

        fun normalize(a: FloatArray, flat: Float) {
            val m = a.average().toFloat()
            var e = 0f
            for (i in a.indices) { a[i] -= m; e += a[i] * a[i] }
            val k = if (e <= a.size * flat) 0f else 1f / sqrt(e)
            for (i in a.indices) a[i] *= k
        }
    }
}

/** بصمة لون بسيطة لا تتأثر بشدة الإضاءة: توزيع درجات اللون، وخانة للرماديات. */
class ColorSig(private val bins: FloatArray) {
    /** من 0 (نفس اللون) إلى 1. */
    fun distance(o: ColorSig): Float { var s = 0f; for (i in bins.indices) s += min(bins[i], o.bins[i]); return 1f - s }

    fun mix(o: ColorSig, k: Float) = ColorSig(FloatArray(bins.size) { bins[it] + (o.bins[it] - bins[it]) * k })

    companion object {
        private const val HUES = 9

        /** [argb] عينات من منتصف العنصر. */
        fun of(argb: IntArray): ColorSig {
            val b = FloatArray(HUES + 1)
            for (c in argb) {
                val r = c shr 16 and 0xFF
                val g = c shr 8 and 0xFF
                val u = c and 0xFF
                val hi = max(r, max(g, u))
                val lo = min(r, min(g, u))
                val d = (hi - lo).toFloat()
                if (hi < 32 || d / hi < .22f) { b[HUES] += 1f; continue }
                val hue = when (hi) { r -> ((g - u) / d + 6f) % 6f; g -> (u - r) / d + 2f; else -> (r - g) / d + 4f }
                // توزيع على خانتين متجاورتين حتى لا يقفز اللون الواقع على الحد بينهما
                val p = hue / 6f * HUES
                val i = p.toInt() % HUES
                b[i] += 1f - (p - p.toInt())
                b[(i + 1) % HUES] += p - p.toInt()
            }
            for (i in b.indices) b[i] /= max(1, argb.size).toFloat()
            return ColorSig(b)
        }
    }
}

@Serializable enum class PinEvent { LEFT, BACK, MOVED, COLOR, NEAR }

/** حدث تتبع. [name] اسم الجسم المقترب. */
@Serializable data class TrackNote(val event: PinEvent, val atMs: Long, val name: String = "")

/** ملخص التتبع في السجل: مدة الظهور والتنبيهات بأوقاتها، دون مسار. */
@Serializable data class TrackLog(val visibleMs: Long, val notes: List<TrackNote> = emptyList())

data class Trail(val x: Float, val y: Float, val ms: Long)

/** يتابع عنصرًا واحدًا مثبتًا ويصدر التنبيهات. [byPatch] لعنصر لا يعرفه الكاشف. */
class PinTracker(val kind: Kind, val key: String, start: Box, private var id: Int, private var color: ColorSig?, val byPatch: Boolean) {
    /** الأشخاص: ينتهي التتبع بخروجهم ولا يُستأنف. */
    private val person = kind == Kind.OBJECT && key == "person"
    var box: Box? = start
        private set
    var ended = false
        private set
    var visibleMs = 0L
        private set
    val path = ArrayDeque<Trail>()
    val notes = mutableListOf<TrackNote>()
    private var last = start
    private var seenAt = 0L
    private var calledAt = 0L
    private var gone = false
    private var ever = false
    private var colorSince = 0L
    private var movedAt = -COOL
    private var near: MutableSet<Int>? = null

    /**
     * [patch] مكان الرقعة من [PatchTracker]، و[cameraMoving] الهاتف نفسه يتحرك الآن.
     * يعيد التنبيهات الجديدة في هذا الإطار.
     */
    fun update(all: List<Detection>, patch: Box?, nowMs: Long, cameraMoving: Boolean, colorOf: (Box) -> ColorSig?): List<TrackNote> {
        if (ended) return emptyList()
        // توقف التحليل نفسه (تجميد أو شاشة أخرى) ليس غيابًا للعنصر
        if (calledAt != 0L && nowMs - calledAt > PAUSE && seenAt != 0L) seenAt += nowMs - calledAt
        calledAt = nowMs
        val before = notes.size
        val hit = if (byPatch) patch?.let { Detection(kind, key, 1f, it, id) } else find(all, colorOf)
        if (hit == null) {
            if (seenAt == 0L) seenAt = nowMs
            if (!gone && nowMs - seenAt > GONE) {
                gone = true
                box = null
                path.clear()
                if (person) ended = true else notes += TrackNote(PinEvent.LEFT, nowMs)
            }
            trim(nowMs)
            return notes.drop(before)
        }
        if (gone) { gone = false; near = null; notes += TrackNote(PinEvent.BACK, nowMs) }
        else if (seenAt != 0L) visibleMs += min(500, nowMs - seenAt)
        seenAt = nowMs
        ever = true
        id = hit.id
        last = hit.box
        box = hit.box
        path += Trail(hit.box.cx, hit.box.cy, nowMs)
        trim(nowMs)
        if (!cameraMoving) moved(nowMs)
        colorOf(hit.box)?.let { changed(it, nowMs) }
        approached(all, hit, nowMs)
        return notes.drop(before)
    }

    private fun trim(nowMs: Long) { while (path.isNotEmpty() && nowMs - path.first().ms > TRAIL) path.removeFirst() }

    private fun find(all: List<Detection>, colorOf: (Box) -> ColorSig?): Detection? {
        val same = all.filter { it.kind == kind && it.key == key }
        same.firstOrNull { it.id == id }?.let { return it }
        if (!gone) same.maxByOrNull { it.box.iou(last) }?.takeIf { it.box.iou(last) > .2f }?.let { return it }
        // ظاهر قبل لحظات واختفى: ننتظر المهلة قبل البحث عن شبيه له
        if (ever && !gone) return null
        // عاد بعد غياب، أو ثُبّت من صورة مجمّدة ثم تحرك الهاتف: النوع نفسه واللون والشكل متقاربان
        val ratio = last.w / max(last.h, 1e-3f)
        return same.filter { d -> (d.box.w / max(d.box.h, 1e-3f) / ratio).let { it in .55f..1.8f } }
            .mapNotNull { d -> val c = color ?: return@mapNotNull d to 0f; colorOf(d.box)?.let { d to it.distance(c) } }
            .filter { it.second < .45f }.minByOrNull { it.second }?.first
    }

    /** حركة مفاجئة: انتقال كبير في ثلث ثانية بعد سكون. */
    private fun moved(nowMs: Long) {
        val now = path.last()
        val recent = path.lastOrNull { nowMs - it.ms >= 300 } ?: return
        val older = path.firstOrNull { nowMs - it.ms <= 1200 } ?: return
        if (nowMs - older.ms < 700 || nowMs - movedAt < COOL) return
        val limit = max(.09f, min(last.w, last.h) * .45f)
        if (hypot(now.x - recent.x, now.y - recent.y) > limit && hypot(recent.x - older.x, recent.y - older.y) < limit * .4f) {
            movedAt = nowMs
            notes += TrackNote(PinEvent.MOVED, nowMs)
        }
    }

    private fun changed(now: ColorSig, nowMs: Long) {
        val base = color ?: run { color = now; return }
        val d = now.distance(base)
        when {
            d < .4f -> { colorSince = 0L; if (d < .2f) color = base.mix(now, .02f) }
            colorSince == 0L -> colorSince = nowMs
            nowMs - colorSince > 600 -> { colorSince = 0L; color = now; notes += TrackNote(PinEvent.COLOR, nowMs) }
        }
    }

    private fun approached(all: List<Detection>, me: Detection, nowMs: Long) {
        val others = all.filter { it.kind == Kind.OBJECT && it.id != me.id && it.box.iou(me.box) < .6f }
        fun gap(b: Box) = max(max(b.l - me.box.r, me.box.l - b.r), max(b.t - me.box.b, me.box.t - b.b))
        // ما كان قريبًا عند التثبيت ليس اقترابًا جديدًا
        val set = near ?: others.filter { gap(it.box) < FAR }.map { it.id }.toMutableSet().also { near = it; return }
        for (o in others) {
            val g = gap(o.box)
            if (g < CLOSE && set.add(o.id)) notes += TrackNote(PinEvent.NEAR, nowMs, o.key)
            else if (g > FAR) set.remove(o.id)
        }
        // جسم اختفى ثم عاد بمعرّف جديد لا يبقى في القائمة
        if (set.size > 40) set.retainAll(others.map { it.id }.toSet())
    }

    fun log() = TrackLog(visibleMs, notes.takeLast(40).toList())

    private companion object {
        const val GONE = 900L
        const val PAUSE = 1_500L
        const val TRAIL = 3_000L
        const val COOL = 4_000L
        const val CLOSE = .025f
        const val FAR = .09f
    }
}

/** يقرر ظهور أيقونة الفلاش. */
class DarkSwitch(private val on: Int = 42, private val off: Int = 62) {
    private var dark = false

    /** [luma] متوسط سطوع الصورة 0..255. حدّان مختلفان حتى لا تومض الأيقونة. */
    fun update(luma: Int): Boolean { dark = if (dark) luma < off else luma < on; return dark }
}

