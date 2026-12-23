package com.mmlab.mmlens.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.mmlab.mmlens.App
import com.mmlab.mmlens.cloud.PendingWorker
import com.mmlab.mmlens.cloud.answered
import com.mmlab.mmlens.data.jpeg
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Ask
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Deep
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.Links
import com.mmlab.mmlens.domain.Prompts
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.Pt
import com.mmlab.mmlens.domain.ReplyParser
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.vision.Prepare
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ما يجري الآن في البطاقة. */
sealed interface Step {
    data object Idle : Step
    /** تُلتقط صورة العنصر ويُقرأ نصه على الجهاز. */
    data object Reading : Step
    data object Working : Step
    data object Queued : Step
    data class Failed(val why: Failure) : Step
    data class Consent(val provider: Provider) : Step
}

/**
 * البطاقة المفتوحة. [session] null لعنصر لم يُحفظ (شخص). [box] مكانه في الصورة،
 * و[liveId] معرّفه في البث الحي إن كان من الأنواع المعروفة. [text] ما يظهر في حقل النص قبل تأكيده.
 */
data class Card(
    val item: Finding,
    val session: String? = null,
    val step: Step = Step.Idle,
    val text: String = item.text,
    val box: Box? = null,
    /** الجزء الذي قُص للبطاقة؛ أماكن العيوب محسوبة داخله. null الصورة كلها. */
    val crop: Box? = null,
    val liveId: Int? = null,
    val live: Boolean = true,
    val similarity: Int? = null,
    val print: FloatArray? = null,
    val jpeg: ByteArray? = null,
    val at: Pt? = null,
    /** أُضيفت هذه اللقطة إلى المجموع. */
    val summed: Boolean = false,
) {
    val busy get() = step == Step.Working || step == Step.Reading

    /** لها صورة جاهزة على الجهاز. */
    val ready get() = session != null || jpeg != null
}

enum class Act { DEEP, INSPECT, COUNT, PIN, UNPIN, COMPARE, UNREF, MEASURE, TRANSLATE, COPY, OPEN, WEB, EDIT }

/** إجراءات البطاقة حسب نوع العنصر، والأهم أولًا: الثلاثة الأولى تظهر قبل السحب. */
fun Card.acts(pinned: Boolean, isReference: Boolean): List<Act> {
    val saved = session != null
    val pin = if (!live) null else if (pinned) Act.UNPIN else Act.PIN
    val list = when {
        item.lens == Lens.COUNT -> listOf(Act.COUNT)
        item.person -> listOf(Act.DEEP, pin)
        item.query.isNotBlank() || item.lens == Lens.INSPECT && item.key == WHOLE -> listOf(if (item.lens == Lens.INSPECT) Act.INSPECT else Act.DEEP, Act.WEB)
        item.kind == Kind.TEXT -> listOf(Act.DEEP, Act.TRANSLATE, Act.COPY, pin, Act.WEB)
        item.kind == Kind.CODE -> if (item.codes.any { Links.web(it) != null }) listOf(Act.OPEN, Act.COPY, Act.DEEP, pin) else listOf(Act.DEEP, Act.COPY, Act.WEB, pin)
        else -> listOf(
            if (item.lens == Lens.INSPECT) Act.INSPECT else null, Act.DEEP, pin,
            if (!live) null else if (isReference) Act.UNREF else Act.COMPARE,
            if (live) Act.MEASURE else null, if (text.isNotBlank()) Act.TRANSLATE else null, Act.WEB,
        )
    }
    return list.filterNotNull() + if (saved) listOf(Act.EDIT) else emptyList()
}

/** مفتاح عنصر يمثل الصورة كلها. */
const val WHOLE = "image"

/** منطق البطاقة: مشترك بين الكاميرا والسجل. ما حُفظ يُقرأ دائمًا من السجل نفسه. */
class CardModel(
    private val app: App,
    private val lang: String,
    private val ask: suspend (String, ByteArray?) -> String,
    /** يحفظ عنصرًا لم يُحفظ بعد (شخص) عندما يطلب المستخدم إرساله. */
    private val keep: suspend (Card) -> Card,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val open = MutableStateFlow<Card?>(null)

    /** إجراء ينتظر موافقة المستخدم على الإرسال. */
    private var held: (() -> Unit)? = null

    val card: StateFlow<Card?> = combine(open, app.store.all) { _, _ -> current() }.stateIn(scope, SharingStarted.Eagerly, null)

    /** البطاقة الآن بأحدث ما في السجل؛ null إن حُذف عنصرها. */
    fun current(): Card? = open.value?.let { c -> if (c.session == null) c else app.store.item(c.session, c.item.id)?.let { c.copy(item = it) } }

    fun show(c: Card) { commit(); held = null; open.value = c }

    /** تغيير البطاقة [id] إن كانت ما زالت مفتوحة. */
    fun on(id: String, f: (Card) -> Card) = open.update { if (it?.item?.id == id) f(it) else it }

    fun close() { commit(); held = null; open.value = null }

    fun type(text: String) = open.update { it?.copy(text = text.take(4000)) }

    /** يحفظ تعديل النص. يُستدعى عند البحث أو الإغلاق، لا مع كل حرف. */
    private fun commit() {
        val c = current() ?: return
        if (c.step == Step.Reading || c.text == c.item.text) return
        edit { it.copy(text = c.text) }
    }

    /** يغيّر العنصر في السجل إن حُفظ، وفي البطاقة دائمًا. */
    fun edit(f: (Finding) -> Finding) {
        val c = current() ?: return
        val now = f(c.item)
        open.update { if (it?.item?.id == now.id) it.copy(item = now, text = if (now.text != c.item.text) now.text else it.text) else it }
        c.session?.let { s -> app.store.change(s, now.id) { now } }
    }

    fun agree() {
        val go = held ?: return
        held = null
        app.prefs.agree(app.prefs.provider)
        open.update { it?.copy(step = Step.Idle) }
        // عناصر سابقة كانت تنتظر هذه الموافقة
        if (app.store.all.value.any { it.pending }) PendingWorker.schedule(app, now = true)
        go()
    }

    fun dismiss() { held = null; open.update { it?.copy(step = Step.Idle) } }

    /** لا إرسال دون موافقة، ولا طلبان معًا من بطاقة واحدة. */
    private fun allowed(again: () -> Unit): Card? {
        commit()
        val c = open.value ?: return null
        if (c.busy) return null
        val p = app.prefs.provider
        if (!app.prefs.agreed(p)) {
            held = again
            open.update { it?.copy(step = Step.Consent(p)) }
            return null
        }
        return c
    }

    /** بحث عميق أو فحص عيوب أو عدّ دقيق على صورة العنصر. */
    fun deep(kind: Deep) {
        val before = allowed { deep(kind) } ?: return
        val id = before.item.id
        on(id) { it.copy(step = Step.Working) }
        // نطاق التطبيق: تُحفظ النتيجة ولو أُغلقت البطاقة قبل وصولها
        app.scope.launch {
            val c = if (before.session == null) keep(before) else before
            val item = c.session?.let { app.store.item(it, id) } ?: c.item
            val request = Ask(kind, Prompts.of(kind, lang, item, c.at))
            app.inFlight += id
            val step = try {
                val session = c.session
                val jpeg = c.jpeg ?: session?.takeIf { item.image.isNotEmpty() }?.let { withContext(app.io) { app.store.image(it, item.image).readBytes() } }
                    ?: throw AnalysisException(Failure.FACE_CHECK)
                if (session != null) app.store.change(session, id) { it.copy(status = Status.PENDING, ask = request) }
                val reply = ask(request.prompt, jpeg)
                val done = (session?.let { app.store.item(it, id) } ?: item).answered(request, reply)
                if (session != null) app.store.change(session, id) { done } else on(id) { it.copy(item = done) }
                Step.Idle
            } catch (e: AnalysisException) {
                if (e.failure == Failure.NO_NETWORK && c.session != null) Step.Queued else Step.Failed(e.failure)
            } catch (_: java.io.IOException) {
                Step.Failed(Failure.SERVICE)
            }
            if (step is Step.Failed && c.session != null) app.store.change(c.session, id) { it.copy(status = if (it.result == null && it.check == null && it.count == null) Status.FAILED else Status.DONE, ask = null) }
            app.inFlight -= id
            if (step == Step.Queued) PendingWorker.schedule(app)
            on(id) { it.copy(step = step) }
        }
    }

    fun translate(): Unit = simple({ translate() }) { item ->
        val t = ReplyParser.translation(ask(Prompts.translate(lang, item.text), null));
        { it.copy(translation = t) }
    }

    /** يرسل صورة واحدة فيها المرجع والعنصر جنبًا إلى جنب. */
    fun compare(reference: Bitmap): Unit = simple({ compare(reference) }) { item ->
        val session = current()?.session
        val both = withContext(app.io) {
            val mine = if (session == null || item.image.isEmpty()) null else BitmapFactory.decodeFile(app.store.image(session, item.image).path)
            Prepare.beside(reference, mine ?: throw AnalysisException(Failure.FACE_CHECK)).jpeg()
        }
        val a = ReplyParser.analysis(ask(Prompts.compare(lang), both));
        { it.copy(compare = a) }
    }

    /** طلب لا يُؤجل: يحتاج إنترنت الآن، ونتيجته تغيير واحد في العنصر. */
    private fun simple(again: () -> Unit, work: suspend (Finding) -> (Finding) -> Finding) {
        val c = allowed(again) ?: return
        val id = c.item.id
        on(id) { it.copy(step = Step.Working) }
        app.scope.launch {
            val step = try {
                val change = work((c.session?.let { app.store.item(it, id) } ?: c.item).let { if (it.text.isBlank()) it.copy(text = c.text) else it })
                if (c.session != null) app.store.change(c.session, id, change)
                on(id) { it.copy(item = change(it.item)) }
                Step.Idle
            } catch (e: AnalysisException) {
                Step.Failed(e.failure)
            }
            on(id) { it.copy(step = step) }
        }
    }

    fun clear() { close(); scope.cancel() }
}
