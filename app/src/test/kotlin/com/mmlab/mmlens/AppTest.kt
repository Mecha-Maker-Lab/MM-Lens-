package com.mmlab.mmlens

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.mmlab.mmlens.cloud.HttpReply
import com.mmlab.mmlens.data.SessionStore
import com.mmlab.mmlens.data.jpeg
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Shot
import com.mmlab.mmlens.domain.ShotStatus
import com.mmlab.mmlens.report.Pages
import com.mmlab.mmlens.report.PdfReport
import com.mmlab.mmlens.ui.CameraModel
import com.mmlab.mmlens.ui.Panel
import com.mmlab.mmlens.ui.dropNote
import com.mmlab.mmlens.vision.Prepare
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AppTest {
    private val app: App = ApplicationProvider.getApplicationContext()
    private val photo = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
    private val good = """{"title":"عداد","summary":"عداد ضغط","notes":["افحصه"],"confidence":90}"""

    @Before fun agree() = app.prefs.agree(app.prefs.provider)

    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!what() && System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
        assertThat(what()).isTrue()
    }

    private fun model(blur: suspend (Bitmap) -> Bitmap = { it }, ask: suspend (String, ByteArray) -> String) = CameraModel(app, "ar", { "جلسة" }, blur, ask)

    private fun CameraModel.shoot() { assertThat(press()).isTrue(); analyze(photo) }

    /** الجلسة تبقى بعد إغلاق التطبيق فجأة وتصبح تقريرا منتهيا. */
    @Test fun crashKeepsSession() {
        val root = File(app.filesDir, "t1")
        SessionStore(root).save(Session("a", "ت", "ar", 5, shots = listOf(Shot("s", 9, "s.jpg", "p"))))
        File(root, "bad").mkdirs(); File(root, "bad/session.json").writeText("{نصف")
        val again = SessionStore(root).all.value
        assertThat(again.map { it.id }).containsExactly("a")
        assertThat(again[0].endMs).isEqualTo(9)
        assertThat(again[0].pending).isTrue()
    }

    /** فشل فحص الوجوه يمنع الإرسال والحفظ. */
    @Test fun faceCheckFailureBlocksSending() {
        var sent = 0
        val m = model({ throw AnalysisException(Failure.FACE_CHECK) }) { _, _ -> sent++; good }
        m.startSession()
        val id = m.state.value.sessionId!!
        m.shoot()
        waitFor { m.state.value.panel is Panel.Failed }
        assertThat(m.state.value.panel).isEqualTo(Panel.Failed(Failure.FACE_CHECK))
        assertThat(sent).isEqualTo(0)
        assertThat(app.store.get(id)!!.shots).isEmpty()
    }

    /** لا إرسال قبل الموافقة. */
    @Test fun nothingSentBeforeConsent() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        var sent = 0
        val m = model { _, _ -> sent++; good }
        m.shoot()
        assertThat(m.state.value.panel).isInstanceOf(Panel.Consent::class.java)
        assertThat(sent).isEqualTo(0)
        m.agree()
        waitFor { m.state.value.panel is Panel.Done }
        assertThat(sent).isEqualTo(1)
    }

    /** انقطاع الإنترنت داخل جلسة يحفظ اللقطة وخارجها يخبر المستخدم. */
    @Test fun offlineQueuesInSessionOnly() {
        androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        val m = model { _, _ -> throw AnalysisException(Failure.NO_NETWORK) }
        m.shoot()
        waitFor { m.state.value.panel is Panel.Failed }
        m.closePanel()
        m.startSession()
        val id = m.state.value.sessionId!!
        m.shoot()
        waitFor { m.state.value.panel == Panel.Queued }
        val s = app.store.get(id)!!
        assertThat(s.pending).isTrue()
        assertThat(app.store.image(id, s.shots[0].image).length()).isGreaterThan(0)
    }

    /** نتيجة تصل بعد إغلاق اللوحة تحفظ في الجلسة ولا تعيد فتح اللوحة. */
    @Test fun lateResultSavedNotReopened() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val m = model { _, _ -> gate.await(); good }
        m.startSession()
        val id = m.state.value.sessionId!!
        m.shoot()
        waitFor { app.store.get(id)!!.shots.size == 1 }
        m.closePanel()
        gate.complete(Unit)
        waitFor { app.store.get(id)!!.shots[0].status == ShotStatus.DONE }
        assertThat(m.state.value.panel).isEqualTo(Panel.None)
    }

    /** الجدول الحي يحفظ عند إنهاء الجلسة. */
    @Test fun tableSavedAtEnd() {
        val m = model { _, _ -> good }
        m.startSession()
        repeat(3) { m.onFrame(listOf(Detection(Kind.OBJECT, "chair", .9f, Box(.1f, .1f, .5f, .5f), 1)), 4, 3) }
        val id = m.endSession()!!
        assertThat(app.store.get(id)!!.seen.single().text).isEqualTo("كرسي")
    }

    /** التمويه يمحو الوجه ويترك الباقي والقص يحترم الحدود. */
    @Test fun blurAndCrop() {
        val b = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        for (x in 0 until 200) for (y in 0 until 200) b.setPixel(x, y, if ((x + y) % 2 == 0) Color.WHITE else Color.BLACK)
        val out = Prepare.hide(b, listOf(Rect(80, 80, 120, 120), Rect(190, 190, 260, 260)))
        assertThat(Color.red(out.getPixel(100, 100))).isIn(60..200)
        assertThat(out.getPixel(10, 10)).isEqualTo(b.getPixel(10, 10))
        val c = Prepare.crop(b, Box(.5f, .5f, 1f, 1f))
        assertThat(c.width to c.height).isEqualTo(100 to 100)
        assertThat(Prepare.crop(Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888), null).width).isEqualTo(1600)
    }

    /** حذف ملاحظة يزيلها من الملخص واللقطات. */
    @Test fun dropNoteEverywhere() {
        val s = Session("n", "", "ar", 0, shots = listOf(Shot("s", 1, "", "", ShotStatus.DONE, Analysis(notes = listOf("أ", "ب")))), notes = listOf("أ"))
        assertThat(dropNote(s, "أ").allNotes()).containsExactly("ب")
    }

    /** ملف PDF يكتب للغتين ولتقرير طويل وصورة مفقودة. */
    @Test fun pdfBothLanguages() {
        val long = "نص طويل للتجربة. ".repeat(700)
        for (lang in listOf("ar", "en")) {
            val s = sample("pdf$lang", lang).let { it.copy(shots = it.shots + Shot("x", 3, "missing.jpg", "", ShotStatus.DONE, Analysis("ط", long))) }
            app.store.save(s)
            app.store.putImage(s.id, "one.jpg", photo.jpeg())
            // PdfDocument غير مدعوم في هذه البيئة، فنرسم الصفحات نفسها على صور
            val made = mutableListOf<Bitmap>()
            var ended = 0
            PdfReport(app, app.store, s).draw(object : Pages {
                override fun begin(number: Int, w: Int, h: Int) = android.graphics.Canvas(Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE); made += this }).apply { scale(2f, 2f) }
                override fun end() { ended++ }
            })
            assertThat(made.size).isAtLeast(3)
            assertThat(ended).isEqualTo(made.size)
            made.forEachIndexed { i, b -> File("build/shots").mkdirs(); File("build/shots/pdf_${lang}_$i.jpg").writeBytes(b.jpeg()) }
        }
    }

    /** ردود الخادم والمزود تتحول لأسباب مفهومة. */
    @Test fun networkFailure() {
        assertThat(HttpReply(200, "x").status).isEqualTo(200)
        val e = runCatching { com.mmlab.mmlens.cloud.httpSend(com.mmlab.mmlens.domain.HttpCall("http://127.0.0.1:1/", emptyMap(), null)) }.exceptionOrNull()
        assertThat((e as AnalysisException).failure).isEqualTo(Failure.NO_NETWORK)
    }

    /** ضغطتان سريعتان ترسلان صورة واحدة، وإغلاق اللوحة قبل الالتقاط يلغي الإرسال. */
    @Test fun doublePressSendsOnce() {
        var sent = 0
        val m = model { _, _ -> sent++; good }
        assertThat(m.press()).isTrue()
        assertThat(m.press()).isFalse()
        m.closePanel()
        m.analyze(photo)
        ShadowLooper.idleMainLooper()
        assertThat(sent).isEqualTo(0)
        m.shoot()
        waitFor { m.state.value.panel is Panel.Done }
        assertThat(sent).isEqualTo(1)
    }

    /** لقطة قيد التحليل لا يرسلها العامل الخلفي مرة ثانية. */
    @Test fun workerSkipsShotInFlight() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val m = model { _, _ -> gate.await(); good }
        m.startSession()
        val id = m.state.value.sessionId!!
        m.shoot()
        waitFor { app.store.get(id)!!.shots.size == 1 }
        // لا مفتاح هنا: لو حاول العامل إرسالها لأصبحت FAILED
        kotlinx.coroutines.runBlocking { com.mmlab.mmlens.cloud.runPending(app) }
        assertThat(app.store.get(id)!!.shots[0].status).isEqualTo(ShotStatus.PENDING)
        gate.complete(Unit)
        waitFor { app.store.get(id)!!.shots[0].status == ShotStatus.DONE && app.inFlight.isEmpty() }
    }

    /** الشيء المختار إن اختفى ثانيتين يعود التركيز للعام. */
    @Test fun lostTargetReturnsToAll() {
        val m = model { _, _ -> good }
        val cup = Detection(Kind.OBJECT, "cup", .9f, Box(.1f, .1f, .5f, .5f), 1)
        m.onFrame(listOf(cup), 3, 4)
        m.tap(.3f, .3f)
        assertThat(m.state.value.focus).isEqualTo(com.mmlab.mmlens.domain.Focus.Thing(cup))
        m.onFrame(emptyList(), 3, 4)
        assertThat(m.state.value.focus).isInstanceOf(com.mmlab.mmlens.domain.Focus.Thing::class.java)
        Thread.sleep(2100)
        m.onFrame(emptyList(), 3, 4)
        assertThat(m.state.value.focus).isEqualTo(com.mmlab.mmlens.domain.Focus.All)
    }

    /** مفتاح فيه سطر جديد يعطي رسالة مفهومة ولا يُسقط التطبيق. */
    @Test fun brokenKeyIsReported() {
        val e = runCatching { com.mmlab.mmlens.cloud.httpSend(com.mmlab.mmlens.domain.HttpCall("http://127.0.0.1:1/", mapOf("Authorization" to "a\nb"), null)) }.exceptionOrNull()
        assertThat((e as AnalysisException).failure).isEqualTo(Failure.BAD_KEY)
    }
}
