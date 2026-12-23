package com.mmlab.mmlens.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import com.mmlab.mmlens.App
import com.mmlab.mmlens.data.jpeg
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Counting
import com.mmlab.mmlens.domain.Deep
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.LabelPicker
import com.mmlab.mmlens.domain.Labels
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.LensHint
import com.mmlab.mmlens.domain.LiveLine
import com.mmlab.mmlens.domain.Measure
import com.mmlab.mmlens.domain.Pt
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.TrackNote
import com.mmlab.mmlens.domain.isolate
import com.mmlab.mmlens.vision.CardInfo
import com.mmlab.mmlens.vision.Frame
import com.mmlab.mmlens.vision.PinView
import com.mmlab.mmlens.vision.Pinner
import com.mmlab.mmlens.vision.Prepare
import com.mmlab.mmlens.vision.similarity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

/** المرجع المثبت للمقارنة؛ في الذاكرة فقط. */
class Reference(val itemId: String, val name: String, val image: Bitmap, val print: FloatArray?)

/** تنبيه تتبع يظهر لحظات في سطر الشرح. */
data class Alert(val note: TrackNote, val target: String, val untilMs: Long)

data class CameraState(
    val lens: Lens = Lens.GENERAL,
    val shown: List<Detection> = emptyList(),
    val imgW: Int = 3,
    val imgH: Int = 4,
    val line: String = "",
    /** العنصر المبرز بالبنفسجي: صاحب البطاقة، أو الملموس في الوضع الحر. */
    val picked: Detection? = null,
    val frozen: Bitmap? = null,
    val drawing: Boolean = false,
    val free: Boolean = false,
    val guide: Boolean = false,
    val hint: Lens? = null,
    val countKey: String? = null,
    val sum: Int = 0,
    val pin: PinView? = null,
    val alert: Alert? = null,
    val reference: Reference? = null,
    val dark: Boolean = false,
    val torch: Boolean = false,
    /** صورة تُلتقط الآن للتجميد. */
    val shooting: Boolean = false,
    val liveBroken: Boolean = false,
    val failed: Boolean = false,
)

fun Detection.label(lang: String) = if (kind == Kind.OBJECT) Labels.name(key, lang) else key

/** ما يحتاجه النموذج من الكاميرا نفسها؛ تنفّذه شاشة الكاميرا. */
interface Eye {
    /** صورة كبيرة قائمة، أو null إن تعذرت الكاميرا تمامًا. */
    suspend fun shoot(): Bitmap?
    /** ما يعرفه الكاشف وما يُقرأ من نص في صورة ثابتة. */
    suspend fun look(b: Bitmap, lens: Lens): List<Detection>
}

/** منطق شاشة الكاميرا: العدسات والتجميد والبطاقات والتثبيت والعد. */
class CameraModel(
    private val app: App,
    private val lang: String,
    private val read: suspend (Bitmap, Boolean) -> CardInfo,
    private val blur: suspend (Bitmap) -> Bitmap = Prepare::blurFaces,
    ask: suspend (String, ByteArray?) -> String = { prompt, jpeg -> app.cloud.ask(app, prompt, jpeg) },
    private val moving: () -> Boolean = { false },
    private val buzz: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow(CameraState(free = app.prefs.free, guide = !app.prefs.guided))
    val state = _state.asStateFlow()
    val cards = CardModel(app, lang, ask, ::keep)
    @Volatile var eye: Eye? = null
    private val hints = LensHint()

    /** آخر ما رآه المحلل، لمعرفة مكان العنصر لحظة وصول صورته. */
    @Volatile private var all = emptyList<Detection>()
    @Volatile private var pinner: Pinner? = null
    private var pinned: Card? = null
    private var sessionId: String? = null

    /** بصمات عناصر هذه الجلسة، لمعرفة العنصر نفسه إن فُتح ثانية. */
    private val prints = mutableMapOf<String, FloatArray>()

    /** المثبت من الأنواع المعروفة يحتاج الكاشف في كل العدسات. */
    val needObjects get() = pinner?.byDetector == true

    /** إطار من المحلل الحي (من خيط التحليل). */
    fun onFrame(f: Frame) {
        if (_state.value.frozen != null) return
        all = f.all
        val p = pinner
        val step = p?.step(f, moving())
        if (p != null && p === pinner) step?.second?.lastOrNull()?.let { note ->
            buzz()
            _state.update { it.copy(alert = Alert(note, p.name, f.nowMs + ALERT_MS)) }
            app.scope.launch { savePin() }
        }
        if (p?.ended == true) { pinner = null; pinned = null }
        _state.update { s -> s.seeing(f.all).copy(
            imgW = f.bitmap.width, imgH = f.bitmap.height, dark = f.dark,
            hint = if (s.free) null else hints.update(f.all, s.lens, f.nowMs),
            pin = pinner?.let { if (it === p) step?.first else s.pin },
            alert = s.alert?.takeIf { it.untilMs > f.nowMs },
        ) }
    }

    /** يحسب الوسوم والسطر من نتائج جديدة حسب العدسة. */
    private fun CameraState.seeing(now: List<Detection>): CameraState {
        val key = if (lens == Lens.COUNT) Counting.key(now, countKey) else null
        val shown = LabelPicker.pick(now, lens, key)
        val same = picked?.let { p -> now.firstOrNull { it.id == p.id } ?: now.filter { it.kind == p.kind && it.key == p.key }.maxByOrNull { it.box.iou(p.box) }?.takeIf { it.box.iou(p.box) > .1f } }
        return copy(shown = shown, picked = same ?: if (free) null else picked, countKey = countKey, sum = key?.let(::sumOf) ?: 0,
            line = if (lens == Lens.COUNT) key?.let { "${isolate(Labels.name(it, lang))}: ${shown.size}" }.orEmpty() else LiveLine.of(shown, lang) { it.label(lang) })
    }

    private fun sumOf(key: String) = current()?.items?.firstOrNull { it.lens == Lens.COUNT && it.key == key }?.sum ?: 0

    fun liveBroken() = _state.update { it.copy(liveBroken = true) }
    fun cameraFailed(failed: Boolean) = _state.update { it.copy(failed = failed) }
    fun torch(on: Boolean) = _state.update { it.copy(torch = on) }

    fun lens(l: Lens) {
        if (_state.value.free && !l.free) return
        if (_state.value.lens == l) return
        close()
        _state.update { it.copy(lens = l, countKey = null, hint = null, picked = null, shown = emptyList(), line = "") }
    }

    /** السحب على الصورة ينقل للعدسة المجاورة. */
    fun swipe(next: Boolean) {
        val list = Lens.entries.filter { !_state.value.free || it.free }
        list.getOrNull(list.indexOf(_state.value.lens) + if (next) 1 else -1)?.let(::lens)
    }

    fun free(on: Boolean) {
        close()
        if (on) unpin()
        app.prefs.free = on
        _state.update { it.copy(free = on, picked = null, hint = null, reference = null, lens = if (on && !it.lens.free) Lens.GENERAL else it.lens) }
    }

    /** زر الالتقاط أو زر الصوت: يجمّد الصورة، وضغطة ثانية تعيدها حية. */
    fun shutter() {
        val s = _state.value
        if (s.free || s.shooting) return
        if (s.frozen != null) return close()
        val eye = eye ?: return
        cards.close()
        _state.update { it.copy(shooting = true, picked = null) }
        app.scope.launch {
            val b = eye.shoot()
            if (b == null) { _state.update { it.copy(shooting = false, failed = true) }; return@launch }
            _state.update { it.copy(shooting = false, frozen = b, imgW = b.width, imgH = b.height, hint = null, alert = null) }
            val found = eye.look(b, _state.value.lens)
            // ربما عاد المستخدم للبث الحي أثناء القراءة
            if (_state.value.frozen === b) { all = found; _state.update { it.seeing(found) } }
        }
    }

    /** يغلق البطاقة أو التجميد وتعود الكاميرا حية فورًا. */
    fun close() {
        cards.close()
        _state.update { it.copy(frozen = null, drawing = false, picked = null) }
    }

    fun startDrawing() = _state.update { it.copy(drawing = true) }

    fun tap(x: Float, y: Float) {
        val s = _state.value
        if (s.shooting || s.drawing) return
        val hit = LabelPicker.hit(s.shown, x, y)
        // نوع آخر في عدسة العدّ: يبدّل المعدود، في الوضعين
        val other = if (s.lens == Lens.COUNT) LabelPicker.hit(all.filter { it.kind == Kind.OBJECT }, x, y)?.takeIf { it.key != Counting.key(all, s.countKey) } else null
        if (other != null) return _state.update { it.copy(countKey = other.key).seeing(all) }
        if (s.free) return _state.update { it.copy(picked = if (hit?.id == it.picked?.id) null else hit) }
        if (s.pin?.box?.contains(x, y) == true && s.frozen == null) pinned?.let { c -> return reopen(c) }
        if (s.lens == Lens.COUNT) {
            // المعدود نفسه أو مكان لا وسم عليه: يفتح بطاقة العد
            val key = Counting.key(all, s.countKey)?.takeIf { hit != null }
            return open(Detection(Kind.OBJECT, key.orEmpty(), 1f, Box(0f, 0f, 1f, 1f)), known = key != null, whole = true, at = Pt(x, y))
        }
        val target = hit ?: Detection(Kind.OBJECT, "", 0f, LabelPicker.around(x, y, s.imgW / s.imgH.toFloat()))
        open(target, known = hit != null)
    }

    /** إطار مرسوم على صورة مجمّدة. */
    fun drawn(b: Box) {
        _state.update { it.copy(drawing = false) }
        open(Detection(Kind.OBJECT, "", 0f, b.normalized()), known = false, padded = false)
    }

    /** الصورة المجمّدة كلها: فحص عيوبها، أو البحث عما كتبه المستخدم. */
    fun whole(query: String = "") {
        if (_state.value.frozen == null) return
        val d = Detection(Kind.OBJECT, WHOLE, 0f, Box(0f, 0f, 1f, 1f))
        open(d, known = true, whole = true, query = query, name = query, then = if (query.isBlank()) Deep.INSPECT else Deep.EXPLAIN)
    }

    private fun current(): Session? = sessionId?.let(app.store::get)?.takeIf { it.active(clock()) }

    private fun open(d: Detection, known: Boolean, whole: Boolean = false, padded: Boolean = true, at: Pt? = null, query: String = "", name: String = "", then: Deep? = null) {
        val s = _state.value
        val live = s.frozen == null
        val label = name.ifBlank { if (known && d.key != WHOLE) d.label(lang).lineSequence().first().take(60) else "" }
        val item = Finding(
            UUID.randomUUID().toString(), clock(), d.kind, if (d.kind == Kind.OBJECT) d.key else d.key.take(120), label, s.lens,
            score = if (known && d.key != WHOLE && !whole) (d.score * 100).roundToInt() else null, query = query,
            text = if (d.kind == Kind.TEXT) d.key else "", codes = if (d.kind == Kind.CODE) listOf(d.key) else emptyList(),
        )
        cards.show(Card(item, step = Step.Reading, box = d.box, liveId = d.id.takeIf { known && live && !whole }, at = at))
        app.prefs.guided = true
        _state.update { it.copy(picked = d.takeIf { !whole }, guide = false, hint = null) }
        // نطاق التطبيق: ما فُتحت بطاقته يُحفظ ولو أُغلقت قبل اكتمال القراءة
        app.scope.launch { capture(item, d, known, whole, padded, s.frozen, then) }
    }

    private suspend fun capture(item: Finding, d: Detection, known: Boolean, whole: Boolean, padded: Boolean, frozen: Bitmap?, then: Deep?) {
        val photo = frozen ?: eye?.shoot() ?: return cards.on(item.id) { it.copy(step = Step.Failed(Failure.CAMERA)) }
        // تحرك العنصر أو الهاتف أثناء الالتقاط: نأخذ مكانه الأحدث
        val now = if (frozen == null && known) all.firstOrNull { it.id == d.id }?.box ?: d.box else d.box
        val region = if (whole) null else if (padded) now.padded(.08f) else now
        cards.on(item.id) { it.copy(crop = region) }
        val clean = try {
            withContext(app.io) { Prepare.crop(blur(photo), region) }
        } catch (e: AnalysisException) {
            return cards.on(item.id) { it.copy(step = Step.Failed(e.failure)) }
        }
        val info = withContext(app.io) { read(clean, d.kind == Kind.OBJECT && !known) }
        var found = item.with(info, known, whole)
        if (item.lens == Lens.COUNT && known) {
            val same = eye?.look(photo, Lens.COUNT).orEmpty().filter { it.kind == Kind.OBJECT && it.key == item.key }.ifEmpty { all.filter { it.key == item.key } }
            found = found.copy(count = same.size, points = same.map { Pt(it.box.cx, it.box.cy) })
        }
        val jpeg = withContext(app.io) { clean.jpeg() }
        if (found.person) {
            // لا يُحفظ شخص في السجل إلا إن طلب المستخدم البحث العميق
            cards.on(item.id) { it.copy(item = found, text = found.text, jpeg = jpeg, step = Step.Idle) }
            return
        }
        val (session, saved) = save(found, jpeg, info.print)
        val ref = _state.value.reference
        cards.on(item.id) { c ->
            c.copy(item = saved, session = session, text = saved.text, print = info.print, step = Step.Idle,
                similarity = if (ref?.print != null && info.print != null && ref.itemId != saved.id && saved.kind == Kind.OBJECT) (similarity(ref.print, info.print) * 100).roundToInt() else null)
        }
        app.scope.launch {
            val place = app.places.now(lang)
            if (place.isNotEmpty()) app.store.change(session, saved.id) { it.copy(place = place) }
        }
        if (then != null && cards.current()?.item?.id == saved.id) cards.deep(then)
    }

    /** يكمل العنصر بما قرأه الجهاز من صورته. */
    private fun Finding.with(info: CardInfo, known: Boolean, whole: Boolean): Finding {
        val g = info.guess?.takeIf { it.score >= .3f }
        val base = copy(text = text.ifBlank { if (person || lens == Lens.COUNT) "" else info.text }, codes = if (lens == Lens.COUNT) codes else (codes + info.codes).distinct())
        return when {
            known || whole -> base
            g != null -> base.copy(key = g.key, name = g.name, score = (g.score * 100).roundToInt())
            info.codes.isNotEmpty() -> base.copy(kind = Kind.CODE, key = info.codes.first().take(120), name = info.codes.first().take(60))
            info.text.length >= 3 -> base.copy(kind = Kind.TEXT, key = info.text.take(120), name = info.text.lineSequence().first().take(60))
            else -> base
        }
    }

    /** يحفظ العنصر في الجلسة الجارية أو يحدّث سجله السابق فيها. */
    private suspend fun save(f: Finding, jpeg: ByteArray, print: FloatArray?): Pair<String, Finding> {
        val s = current() ?: Session(UUID.randomUUID().toString(), lang = lang, startMs = clock()).also { n ->
            // انتهت الجلسة السابقة بالتوقف
            sessionId?.let { old -> app.store.update(old) { it.copy(endMs = it.lastMs) } }
            prints.clear()
            sessionId = n.id
            app.store.save(n)
        }
        val old = s.items.lastOrNull { o -> f.sameAs(o, prints[o.id]?.let { p -> print?.let { similarity(p, it) } }) }
        val id = old?.id ?: f.id
        // نتيجة سابقة مرتبطة بصورتها، فلا نبدّل الصورة تحتها
        val fresh = old == null || old.plain || f.lens == Lens.COUNT
        val image = if (fresh) "${UUID.randomUUID()}.jpg" else old!!.image
        if (fresh) withContext(app.io) { app.store.putImage(s.id, image, jpeg) }
        val merged = when {
            old == null -> f.copy(image = image)
            !fresh -> old.copy(timeMs = f.timeMs)
            else -> old.copy(timeMs = f.timeMs, image = image, score = f.score, text = old.text.ifBlank { f.text }, codes = (old.codes + f.codes).distinct(), count = f.count, points = f.points)
        }
        if (print != null) prints[id] = print
        app.store.update(s.id) { now -> if (old == null) now.add(merged) else now.change(id) { merged }.copy(lastMs = clock()) }
        return s.id to merged
    }

    /** حفظ شخص بعد طلب البحث العميق صراحة. */
    private suspend fun keep(c: Card): Card {
        val (session, saved) = save(c.item, c.jpeg ?: return c, null)
        cards.on(saved.id) { it.copy(item = saved, session = session, jpeg = null) }
        return c.copy(item = saved, session = session, jpeg = null)
    }

    private fun reopen(c: Card) {
        cards.show(c.copy(step = Step.Idle, item = c.session?.let { app.store.item(it, c.item.id) } ?: c.item))
        _state.update { it.copy(picked = null) }
    }

    fun isPinned(c: Card) = pinned?.item?.id == c.item.id

    /** تثبيت صاحب البطاقة وتتبعه؛ يحل محل أي مثبت سابق. */
    fun pin() {
        val c = cards.current() ?: return
        val box = c.box ?: return
        savePin()
        val live = c.liveId?.let { id -> all.firstOrNull { it.id == id } }
        val name = c.item.name
        pinner = Pinner(name, c.item.kind, c.item.key, live?.box ?: box, c.liveId ?: if (c.item.kind == Kind.OBJECT && c.item.key in Labels.ar) Int.MAX_VALUE else 0, _state.value.frozen)
        pinned = c
        close()
    }

    fun unpin() {
        savePin()
        pinner = null
        pinned = null
        _state.update { it.copy(pin = null, alert = null) }
    }

    /** الأشخاص لا يُحفظ لهم تتبع. */
    private fun savePin() {
        val c = pinned ?: return
        val log = pinner?.log() ?: return
        if (c.session != null && !c.item.person) app.store.change(c.session, c.item.id) { it.copy(track = log) }
    }

    /** أول مرة يصبح العنصر مرجعًا، وبعدها تُطلب تفاصيل الفرق. */
    fun compare() {
        val c = cards.current() ?: return
        val ref = _state.value.reference
        if (ref != null) return cards.compare(ref.image)
        val session = c.session ?: return
        app.scope.launch {
            val b = withContext(app.io) { android.graphics.BitmapFactory.decodeFile(app.store.image(session, c.item.image).path) } ?: return@launch
            _state.update { it.copy(reference = Reference(c.item.id, c.item.name, b, c.print)) }
            close()
        }
    }

    fun dropReference() = _state.update { it.copy(reference = null) }

    fun count(delta: Int) = cards.edit { it.copy(count = ((it.count ?: 0) + delta).coerceAtLeast(0)) }

    /** يضيف عدد هذه اللقطة إلى المجموع مرة واحدة. */
    fun addToSum() {
        val c = cards.current() ?: return
        if (c.summed || c.item.count == null) return
        cards.edit { it.copy(sum = it.sum + (it.count ?: 0)) }
        cards.on(c.item.id) { it.copy(summed = true) }
    }

    fun resetSum() { cards.edit { it.copy(sum = 0) }; cards.current()?.let { c -> cards.on(c.item.id) { it.copy(summed = false) } } }

    /** قياس وصل من شاشة القياس، مع صورته إن وُجدت. */
    fun measured(list: List<Measure>, image: Bitmap?) {
        val c = cards.current() ?: return
        val session = c.session ?: return
        if (list.isEmpty()) return
        app.scope.launch {
            val name = image?.let {
                try {
                    withContext(app.io) { "${UUID.randomUUID()}.jpg".also { n -> app.store.putImage(session, n, Prepare.crop(blur(it), null).jpeg()) } }
                } catch (_: AnalysisException) { null }
            }
            app.store.change(session, c.item.id) { it.copy(measures = it.measures + list, measureImage = name ?: it.measureImage) }
        }
    }

    /** يعود المستخدم بعد غياب: لا نعرض وسومًا قديمة. */
    fun rest() { all = emptyList(); _state.update { it.copy(shown = emptyList(), line = "", torch = false) } }

    override fun onCleared() {
        savePin()
        cards.clear()
        sessionId?.let { id -> app.store.update(id) { it.copy(endMs = clock()) } }
    }

    private companion object { const val ALERT_MS = 4_000L }
}
