package com.mmlab.mmlens.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import com.mmlab.mmlens.App
import com.mmlab.mmlens.cloud.PendingWorker
import com.mmlab.mmlens.cloud.summarize
import com.mmlab.mmlens.data.jpeg
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Focus
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.LabelPicker
import com.mmlab.mmlens.domain.Labels
import com.mmlab.mmlens.domain.LiveLine
import com.mmlab.mmlens.domain.Prompts
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.Recorder
import com.mmlab.mmlens.domain.ReplyParser
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Shot
import com.mmlab.mmlens.domain.ShotStatus
import com.mmlab.mmlens.vision.Prepare
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** ما يظهر في لوحة النتيجة. */
sealed interface Panel {
    data object None : Panel
    data object Working : Panel
    data class Done(val a: Analysis) : Panel
    data class Failed(val why: Failure) : Panel
    data object Queued : Panel
    data class Consent(val provider: Provider) : Panel
}

data class CameraState(
    val shown: List<Detection> = emptyList(),
    val imgW: Int = 3,
    val imgH: Int = 4,
    val line: String = "",
    val focus: Focus = Focus.All,
    val drawing: Boolean = false,
    val sessionId: String? = null,
    val panel: Panel = Panel.None,
    val liveBroken: Boolean = false,
)

fun Detection.label(lang: String) = if (kind == Kind.OBJECT) Labels.name(key, lang) else key

class CameraModel(
    private val app: App,
    private val lang: String,
    private val titleOf: (Long) -> String,
    private val blur: suspend (Bitmap) -> Bitmap = Prepare::blurFaces,
    private val ask: suspend (String, ByteArray) -> String = { prompt, jpeg -> app.cloud.ask(app, prompt, jpeg) },
) : ViewModel() {
    private val _state = MutableStateFlow(CameraState())
    val state = _state.asStateFlow()
    private var recorder: Recorder? = null
    private var savedAt = 0L
    private var lostAt = 0L

    /** لقطة تنتظر موافقة المستخدم على الإرسال. */
    private var held: Pair<Bitmap, Focus>? = null

    /** نتيجة إطار من المحلل الحي (تصل من خيط التحليل). */
    fun onFrame(all: List<Detection>, w: Int, h: Int) {
        // الشيء المختار خرج من الصورة منذ ثانيتين: نعود للعام بدل إرسال مكان لم يعد فيه
        val target = (_state.value.focus.follow(all) as? Focus.Thing)?.target
        if (target == null || all.any { it.id == target.id }) lostAt = 0L else if (lostAt == 0L) lostAt = System.currentTimeMillis()
        val lost = lostAt != 0L && System.currentTimeMillis() - lostAt > LOST_MS
        _state.update { s ->
            val focus = if (lost && s.focus is Focus.Thing && s.panel == Panel.None) Focus.All else s.focus.follow(all)
            val shown = LabelPicker.pick(all, focus)
            s.copy(shown = shown, imgW = w, imgH = h, focus = focus, line = LiveLine.of(shown, lang) { it.label(lang) })
        }
        val id = _state.value.sessionId ?: return
        val now = System.currentTimeMillis()
        // الجدول يُحفظ كل ثانيتين كحد أقصى، فلا تضيع الجلسة إن أُغلق التطبيق فجأة
        val changed = recorder?.observe(all, now) { it.label(lang) } ?: false
        if (changed && now - savedAt > 2000) { savedAt = now; saveRows(id) }
    }

    private fun saveRows(id: String) {
        val rows = recorder?.rows() ?: return
        app.store.update(id) { it.copy(seen = rows) }
    }

    fun onLiveBroken() = _state.update { it.copy(liveBroken = true) }

    fun tap(x: Float, y: Float) = _state.update { s ->
        val hit = LabelPicker.hit(s.shown, x, y)
        // لمس الشيء المختار مرة أخرى يلغي التركيز
        s.copy(focus = if (hit == null || (s.focus as? Focus.Thing)?.target?.id == hit.id) (if (hit == null) s.focus else Focus.All) else Focus.Thing(hit))
    }

    fun focus(f: Focus) = _state.update { it.copy(focus = f, drawing = false) }
    fun startDrawing() = _state.update { it.copy(drawing = true) }
    fun closePanel() { held = null; _state.update { it.copy(panel = Panel.None) } }

    fun startSession() {
        val now = System.currentTimeMillis()
        val s = Session(UUID.randomUUID().toString(), titleOf(now), lang, now)
        app.store.save(s)
        recorder = Recorder()
        _state.update { it.copy(sessionId = s.id) }
    }

    /** ينهي الجلسة ويعيد معرّفها لفتح تقريرها؛ الملخص يُكتب في الخلفية. */
    fun endSession(): String? {
        val id = _state.value.sessionId ?: return null
        saveRows(id)
        recorder = null
        _state.update { it.copy(sessionId = null, panel = Panel.None) }
        app.store.update(id) { it.copy(endMs = System.currentTimeMillis()) }?.let(::wrapUp)
        return id
    }

    /** لحظة الضغط على «تحليل»، قبل وصول الصورة. false إن كان هناك تحليل جارٍ، فلا تُرسل صورتان بضغطتين. */
    fun press(): Boolean {
        if (_state.value.panel != Panel.None) return false
        _state.update { it.copy(panel = Panel.Working) }
        return true
    }

    fun analyze(photo: Bitmap) {
        // أغلق المستخدم اللوحة قبل اكتمال الالتقاط: ألغى الطلب
        if (_state.value.panel != Panel.Working) return
        val focus = _state.value.focus
        val p = app.prefs.provider
        if (!app.prefs.agreed(p)) {
            held = photo to focus
            _state.update { it.copy(panel = Panel.Consent(p)) }
            return
        }
        run(photo, focus)
    }

    fun agree() {
        val (photo, focus) = held ?: return closePanel()
        held = null
        app.prefs.agree(app.prefs.provider)
        // لقطات سابقة كانت تنتظر هذه الموافقة
        if (app.store.all.value.any { it.pending }) PendingWorker.schedule(app, now = true)
        run(photo, focus)
    }

    private fun run(photo: Bitmap, focus: Focus) {
        val session = _state.value.sessionId
        _state.update { it.copy(panel = Panel.Working) }
        // نطاق التطبيق: تُحفظ النتيجة في الجلسة ولو أُغلقت الشاشة قبل وصولها
        app.scope.launch {
            val prompt = Prompts.image(lang, focus)
            var shot: Shot? = null
            val panel = try {
                val jpeg = withContext(app.io) { Prepare.crop(blur(photo), focus.region()).jpeg() }
                if (session != null) {
                    val id = UUID.randomUUID().toString()
                    app.inFlight += id
                    shot = Shot(id, System.currentTimeMillis(), "$id.jpg", prompt)
                    withContext(app.io) { app.store.putImage(session, shot.image, jpeg) }
                    app.store.update(session) { it.copy(shots = it.shots + shot) }
                }
                val a = ReplyParser.analysis(ask(prompt, jpeg))
                finish(session, shot, ShotStatus.DONE, a)
                Panel.Done(a)
            } catch (e: AnalysisException) {
                if (e.failure == Failure.NO_NETWORK && shot != null) {
                    Panel.Queued
                } else {
                    finish(session, shot, ShotStatus.FAILED, null)
                    Panel.Failed(e.failure)
                }
            } catch (_: java.io.IOException) {
                finish(session, shot, ShotStatus.FAILED, null)
                Panel.Failed(Failure.SERVICE)
            } finally {
                shot?.let { app.inFlight -= it.id }
            }
            if (panel == Panel.Queued) PendingWorker.schedule(app)
            // إن أغلق المستخدم اللوحة أثناء الانتظار لا نعيد فتحها
            _state.update { if (it.panel == Panel.Working) it.copy(panel = panel) else it }
        }
    }

    private fun finish(session: String?, shot: Shot?, status: ShotStatus, a: Analysis?) {
        if (session == null || shot == null) return
        val s = app.store.update(session) { now ->
            now.copy(shots = now.shots.map { if (it.id == shot.id) it.copy(status = status, result = a) else it })
        }
        // وصلت آخر نتيجة بعد إنهاء الجلسة: نكتب الملخص الآن
        if (s != null) wrapUp(s)
    }

    private fun wrapUp(s: Session) {
        app.scope.launch { if (!summarize(app, s)) PendingWorker.schedule(app) }
    }

    fun cameraFailed() = _state.update { it.copy(panel = Panel.Failed(Failure.CAMERA)) }

    override fun onCleared() { endSession() }

    private companion object { const val LOST_MS = 2000 }
}
