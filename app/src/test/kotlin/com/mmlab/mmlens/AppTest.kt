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
import com.mmlab.mmlens.domain.Ask
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Deep
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.Measure
import com.mmlab.mmlens.domain.MeasureKind
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.report.Pages
import com.mmlab.mmlens.report.PdfReport
import com.mmlab.mmlens.ui.Act
import com.mmlab.mmlens.ui.CameraModel
import com.mmlab.mmlens.ui.Card
import com.mmlab.mmlens.ui.Eye
import com.mmlab.mmlens.ui.Step
import com.mmlab.mmlens.ui.acts
import com.mmlab.mmlens.ui.placed
import com.mmlab.mmlens.ui.titleOf
import com.mmlab.mmlens.vision.CardInfo
import com.mmlab.mmlens.vision.Frame
import com.mmlab.mmlens.vision.Guess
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
    private val photo = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
    private val good = """{"title":"كوب خزفي","summary":"كوب شاي","notes":["افحصه"],"confidence":90,"search":"mug"}"""
    private val cup = Detection(Kind.OBJECT, "cup", .9f, Box(.1f, .1f, .5f, .5f), 1)
    private val chair = Detection(Kind.OBJECT, "chair", .9f, Box(.6f, .6f, .9f, .9f), 2)
    private var now = 1_000_000L
    private var print = floatArrayOf(1f, 0f)
    private var seen = emptyList<Detection>()
    private var shots = 0

    @Before fun agree() = app.prefs.agree(app.prefs.provider)

    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!what() && System.currentTimeMillis() < end) { ShadowLooper.idleMainLooper(); Thread.sleep(10) }
        assertThat(what()).isTrue()
    }

    private fun model(blur: suspend (Bitmap) -> Bitmap = { it }, info: CardInfo? = null, ask: suspend (String, ByteArray?) -> String = { _, _ -> good }) =
        CameraModel(app, "ar", { _, _ -> info ?: CardInfo(print = print) }, blur, ask, clock = { now }).apply {
            eye = object : Eye {
                override suspend fun shoot() = photo.also { shots++ }
                override suspend fun look(b: Bitmap, lens: Lens) = seen
            }
        }

    private fun CameraModel.see(vararg d: Detection, at: Long = 10) = onFrame(Frame(d.toList(), photo, false, at))
    private val CameraModel.card get() = cards.current()
    private fun CameraModel.ready() = waitFor { card?.step == Step.Idle }
    private fun items() = app.store.all.value.flatMap { it.items }

    /** لمسة على شيء حي تفتح بطاقته وتحفظه دون إرسال أي شيء، والإغلاق يعيد البث. */
    @Test fun tapOpensAndSavesLocally() {
        var sent = 0
        val m = model { _, _ -> sent++; good }
        m.see(cup, chair)
        assertThat(m.state.value.guide).isTrue()
        m.tap(.3f, .3f)
        m.ready()
        assertThat(m.state.value.frozen).isNull()
        val f = items().single()
        assertThat(f.key to f.name).isEqualTo("cup" to "كوب")
        assertThat(app.store.image(app.store.all.value[0].id, f.image).length()).isGreaterThan(0)
        assertThat(sent).isEqualTo(0)
        assertThat(m.state.value.guide).isFalse()
        m.close()
        assertThat(m.card).isNull()
        assertThat(m.state.value.picked).isNull()
    }

    /** الشخص لا يحفظ في السجل إلا بعد طلب البحث العميق صراحة. */
    @Test fun personSavedOnlyOnRequest() {
        val m = model()
        m.see(Detection(Kind.OBJECT, "person", .9f, Box(.1f, .1f, .5f, .9f), 4))
        m.tap(.3f, .3f)
        m.ready()
        assertThat(items()).isEmpty()
        assertThat(m.card!!.acts(false, false)).containsExactly(Act.DEEP, Act.PIN)
        m.cards.deep(Deep.EXPLAIN)
        waitFor { items().singleOrNull()?.status == Status.DONE }
        assertThat(m.card!!.item.result!!.summary).isEqualTo("كوب شاي")
    }

    /** فشل فحص الوجوه يمنع الحفظ والإرسال. */
    @Test fun faceCheckFailureBlocksEverything() {
        var sent = 0
        val m = model({ throw AnalysisException(Failure.FACE_CHECK) }) { _, _ -> sent++; good }
        m.see(cup)
        m.tap(.3f, .3f)
        waitFor { m.card?.step == Step.Failed(Failure.FACE_CHECK) }
        assertThat(m.card!!.ready).isFalse()
        m.cards.deep(Deep.EXPLAIN)
        waitFor { m.card?.step is Step.Failed && app.inFlight.isEmpty() }
        assertThat(sent).isEqualTo(0)
        assertThat(items()).isEmpty()
    }

    /** لا إرسال قبل الموافقة، والموافقة تكمل الطلب نفسه، وضغطتان ترسلان مرة واحدة. */
    @Test fun consentThenSendOnce() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var sent = 0
        val m = model { _, _ -> sent++; gate.await(); good }
        m.see(cup)
        m.tap(.3f, .3f)
        m.ready()
        m.cards.deep(Deep.EXPLAIN)
        assertThat(m.card!!.step).isInstanceOf(Step.Consent::class.java)
        assertThat(sent).isEqualTo(0)
        m.cards.agree()
        m.cards.deep(Deep.EXPLAIN)
        waitFor { sent == 1 }
        gate.complete(Unit)
        waitFor { m.card!!.item.result != null }
        assertThat(sent).isEqualTo(1)
        assertThat(m.card!!.item.name).isEqualTo("كوب خزفي")
    }

    /** النص المعدل يصل للنموذج ويحفظ. */
    @Test fun editedTextIsLinked() {
        var prompt = ""
        val m = model(info = CardInfo("Samsnug X1", print = print)) { p, _ -> prompt = p; good }
        m.see(cup)
        m.tap(.3f, .3f)
        m.ready()
        assertThat(m.card!!.text).isEqualTo("Samsnug X1")
        m.cards.type("Samsung X1")
        m.cards.deep(Deep.EXPLAIN)
        waitFor { m.card!!.item.result != null }
        assertThat(prompt).contains("Samsung X1")
        assertThat(items().single().text).isEqualTo("Samsung X1")
    }

    /** انقطاع الإنترنت يؤجل العنصر، والعامل يكمله لاحقا بالنص المحفوظ نفسه. */
    @Test fun offlineQueues() {
        androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        val m = model { _, _ -> throw AnalysisException(Failure.NO_NETWORK) }
        m.see(cup)
        m.tap(.3f, .3f)
        m.ready()
        m.cards.deep(Deep.INSPECT)
        waitFor { m.card?.step == Step.Queued }
        assertThat(items().single().ask!!.deep).isEqualTo(Deep.INSPECT)
        assertThat(items().single().status).isEqualTo(Status.PENDING)
        assertThat(app.inFlight).isEmpty()
    }

    /** نتيجة تصل بعد إغلاق البطاقة تحفظ ولا تفتحها، والعامل لا يرسل ما يحلل الآن. */
    @Test fun lateResultSaved() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val m = model { _, _ -> gate.await(); good }
        m.see(cup)
        m.tap(.3f, .3f)
        m.ready()
        m.cards.deep(Deep.EXPLAIN)
        waitFor { items().single().status == Status.PENDING }
        m.close()
        // لا مفتاح هنا: لو حاول العامل إرسالها لأصبحت FAILED
        kotlinx.coroutines.runBlocking { com.mmlab.mmlens.cloud.runPending(app) }
        assertThat(items().single().status).isEqualTo(Status.PENDING)
        gate.complete(Unit)
        waitFor { items().single().status == Status.DONE && app.inFlight.isEmpty() }
        assertThat(m.card).isNull()
    }

    /** العنصر نفسه في الجلسة سجل واحد، والمختلف سجل جديد، والتوقف الطويل جلسة جديدة. */
    @Test fun sameItemOneRecordAndIdleSession() {
        val m = model()
        fun open() { m.see(cup); m.tap(.3f, .3f); m.ready(); m.close() }
        open(); open()
        assertThat(items()).hasSize(1)
        print = floatArrayOf(0f, 1f)
        open()
        assertThat(items()).hasSize(2)
        assertThat(app.store.all.value).hasSize(1)
        now += 16 * 60_000
        open()
        assertThat(app.store.all.value).hasSize(2)
        assertThat(app.store.all.value.count { it.endMs == null }).isEqualTo(1)
    }

    /** لمس مكان لا وسم عليه: يسميه نموذج التسمية، وإلا يصبح نصا إن كان فيه نص. */
    @Test fun unknownPlaceGetsName() {
        val m = model(info = CardInfo(guess = Guess("kettle", "إبريق", .7f), print = print))
        m.tap(.8f, .2f)
        m.ready()
        assertThat(m.card!!.item.name).isEqualTo("إبريق")
        assertThat(m.card!!.item.score).isEqualTo(70)
        val t = model(info = CardInfo("PUMP 2\n50 Hz", guess = Guess("x", "x", .1f), print = print))
        t.tap(.8f, .2f)
        t.ready()
        assertThat(t.card!!.item.kind to t.card!!.item.name).isEqualTo(Kind.TEXT to "PUMP 2")
    }

    /** التجميد يوقف الوسوم الحية، والفحص يرسل الصورة كلها، وأماكن العيوب تعود لإحداثيات الصورة. */
    @Test fun freezeInspect() {
        val m = model { _, _ -> """{"title":"مضخة","summary":"خدش","defects":[{"name":"خدش","severity":"minor","x0":0,"y0":0,"x1":500,"y1":500}],"confidence":80}""" }
        m.lens(Lens.INSPECT)
        seen = listOf(cup)
        m.shutter()
        waitFor { m.state.value.shown.isNotEmpty() }
        m.see(chair)
        assertThat(m.state.value.shown.single().key).isEqualTo("cup")
        m.tap(.3f, .3f)
        m.ready()
        assertThat(m.card!!.acts(false, false).first()).isEqualTo(Act.INSPECT)
        m.cards.deep(Deep.INSPECT)
        waitFor { m.card!!.item.check != null }
        val b = placed(m.card!!).single().box!!
        // العنصر من .1 إلى .5 مع هامش .08، والعيب في ربعه الأول
        assertThat(b.l).isWithin(.01f).of(.068f)
        assertThat(b.r).isWithin(.01f).of(.3f)
        m.whole()
        waitFor { m.card?.item?.key == "image" && m.card?.item?.check != null }
        m.shutter()
        assertThat(m.state.value.frozen).isNull()
        assertThat(m.card).isNull()
    }

    /** الوضع الحر لا يفتح بطاقة ولا يحفظ ولا يلتقط، ويتذكره التطبيق. */
    @Test fun freeModeKeepsNothing() {
        val m = model()
        m.lens(Lens.INSPECT)
        m.free(true)
        assertThat(m.state.value.lens).isEqualTo(Lens.GENERAL)
        m.see(cup)
        m.tap(.3f, .3f)
        m.shutter()
        m.swipe(true)
        assertThat(m.state.value.lens).isEqualTo(Lens.TEXT)
        ShadowLooper.idleMainLooper()
        assertThat(m.card).isNull()
        assertThat(shots).isEqualTo(0)
        assertThat(app.store.all.value).isEmpty()
        assertThat(model().state.value.free).isTrue()
    }

    /** العد: الأكثر أولا، واللمس يبدل النوع، والتصحيح والجمع مرة لكل لقطة. */
    @Test fun counting() {
        val m = model()
        val cups = (0..3).map { cup.copy(box = Box(.1f * it, .1f, .1f * it + .08f, .2f), id = 10 + it) }
        m.lens(Lens.COUNT)
        m.see(*cups.toTypedArray(), chair)
        assertThat(m.state.value.shown).hasSize(4)
        m.tap(.7f, .7f)
        assertThat(m.state.value.shown.single().key).isEqualTo("chair")
        m.tap(.14f, .15f)
        assertThat(m.state.value.countKey).isEqualTo("cup")
        seen = cups
        fun open() { m.see(*cups.toTypedArray()); m.tap(.14f, .15f); m.ready() }
        open()
        assertThat(m.card!!.item.count).isEqualTo(4)
        m.count(-1); m.addToSum(); m.addToSum()
        assertThat(m.card!!.item.sum).isEqualTo(3)
        m.close()
        open()
        m.addToSum()
        assertThat(items().single().total).isEqualTo(7)
        assertThat(m.card!!.acts(false, false).first()).isEqualTo(Act.COUNT)
    }

    /** التثبيت يعيد البث الحي، ويسجل خروج العنصر وعودته في سجله. */
    @Test fun pinTracksAndLogs() {
        var buzz = 0
        val m = CameraModel(app, "ar", { _, _ -> CardInfo(print = print) }, { it }, buzz = { buzz++ })
        m.eye = object : Eye { override suspend fun shoot() = photo; override suspend fun look(b: Bitmap, lens: Lens) = seen }
        m.see(cup, at = 100)
        m.tap(.3f, .3f)
        m.ready()
        m.pin()
        assertThat(m.card).isNull()
        assertThat(m.needObjects).isTrue()
        for (t in 200L..1000L step 200) m.see(cup, at = t)
        assertThat(m.state.value.pin!!.box).isNotNull()
        for (t in 1200L..2400L step 200) m.see(at = t)
        assertThat(m.state.value.pin!!.box).isNull()
        assertThat(m.state.value.alert).isNotNull()
        assertThat(buzz).isEqualTo(1)
        m.see(cup.copy(id = 9), at = 2600)
        m.tap(.3f, .3f)
        assertThat(m.isPinned(m.card!!)).isTrue()
        m.unpin()
        assertThat(items().single().track!!.notes.map { it.event.name }).containsExactly("LEFT", "BACK").inOrder()
        assertThat(m.state.value.pin).isNull()
    }

    /** المقارنة: الأول يصبح مرجعا، والثاني يظهر تشابهه فورا دون إرسال. */
    @Test fun compareWithReference() {
        var sent = 0
        val m = model { _, _ -> sent++; good }
        m.see(cup, chair)
        m.tap(.3f, .3f)
        m.ready()
        m.compare()
        waitFor { m.state.value.reference != null }
        assertThat(m.card).isNull()
        print = floatArrayOf(.6f, .8f)
        m.tap(.7f, .7f)
        m.ready()
        assertThat(m.card!!.similarity).isEqualTo(60)
        assertThat(sent).isEqualTo(0)
        m.compare()
        waitFor { m.card!!.item.compare != null }
        assertThat(sent).isEqualTo(1)
    }

    /** القياس يضاف لعنصر البطاقة مع صورته. */
    @Test fun measureIsSaved() {
        val m = model()
        m.see(cup)
        m.tap(.3f, .3f)
        m.ready()
        m.measured(listOf(Measure(MeasureKind.LENGTH, .24, .01)), photo)
        waitFor { items().single().measures.size == 1 }
        assertThat(app.store.image(app.store.all.value[0].id, items().single().measureImage).length()).isGreaterThan(0)
    }

    /** ملف جلسة تالف لا يمنع البقية، والجلسة المقطوعة تنتهي عند آخر نشاط. */
    @Test fun crashKeepsSession() {
        val root = File(app.filesDir, "t1")
        val f = Finding("s", 9, Kind.OBJECT, "cup", "كوب", image = "s.jpg", status = Status.PENDING, ask = Ask(Deep.EXPLAIN, "p"))
        SessionStore(root).save(Session("a", "", "ar", 5, lastMs = 9, items = listOf(f)))
        File(root, "bad").mkdirs(); File(root, "bad/session.json").writeText("{نصف")
        val again = SessionStore(root).all.value
        assertThat(again.map { it.id }).containsExactly("a")
        assertThat(again[0].endMs).isEqualTo(9)
        assertThat(again[0].pending).isTrue()
    }

    /** الحذف يتراجع مع صورته، والتنظيف يمحو الصور التي لا عنصر لها فقط. */
    @Test fun deleteUndoPurge() {
        val s = sample("d", "ar")
        app.store.save(s)
        s.items.forEach { app.store.putImage("d", it.image, photo.jpeg()) }
        val gone = app.store.remove(setOf("gauge"))
        assertThat(app.store.get("d")!!.items.map { it.id }).doesNotContain("gauge")
        app.store.restore(gone)
        assertThat(app.store.get("d")!!.items).isEqualTo(s.items)
        app.store.remove(setOf("gauge"))
        app.store.purge()
        assertThat(app.store.image("d", "gauge.jpg").exists()).isFalse()
        assertThat(app.store.image("d", "pump.jpg").exists()).isTrue()
        app.store.remove(s.items.map { it.id }.toSet())
        app.store.purge()
        assertThat(app.store.get("d")).isNull()
    }

    /** العنوان من المحتوى بجمع عربي صحيح، وما كتبه المستخدم يبقى. */
    @Test fun titles() {
        fun s(vararg n: String) = Session("t", "", "ar", 0, items = n.mapIndexed { i, x -> Finding("$i", 0, Kind.OBJECT, x, x) })
        val r = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag("ar")) }).resources
        assertThat(titleOf(r, s("عداد"))).isEqualTo("عداد")
        assertThat(titleOf(r, s("عداد", "مضخة"))).isEqualTo("عداد ومضخة")
        assertThat(titleOf(r, s("عداد", "مضخة", "كوب", "كرسي", "صمام"))).isEqualTo("عداد، مضخة و3 عناصر أخرى")
        assertThat(titleOf(r, s("عداد", "مضخة", "كوب", "كوب"))).isEqualTo("عداد، مضخة وعنصران آخران")
        assertThat(titleOf(r, s("عداد").copy(title = "غرفتي"))).isEqualTo("غرفتي")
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

    /** ملف PDF يكتب للغتين ولتقرير طويل وصورة مفقودة. */
    @Test fun pdfBothLanguages() {
        val long = "نص طويل للتجربة. ".repeat(700)
        for (lang in listOf("ar", "en")) {
            val s = sample("pdf$lang", lang).let { it.copy(items = it.items + Finding("x", 3, Kind.OBJECT, "x", "", image = "missing.jpg", result = Analysis("ط", long))) }
            app.store.save(s)
            app.store.putImage(s.id, "gauge.jpg", scene().jpeg())
            // PdfDocument غير مدعوم في هذه البيئة، فنرسم الصفحات نفسها على صور
            val made = mutableListOf<Bitmap>()
            var ended = 0
            PdfReport(app, s) { f, name -> assertThat(f.id).isNotEmpty(); app.store.image(s.id, name) }.draw(object : Pages {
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

    /** مفتاح فيه سطر جديد يعطي رسالة مفهومة ولا يُسقط التطبيق. */
    @Test fun brokenKeyIsReported() {
        val e = runCatching { com.mmlab.mmlens.cloud.httpSend(com.mmlab.mmlens.domain.HttpCall("http://127.0.0.1:1/", mapOf("Authorization" to "a\nb"), null)) }.exceptionOrNull()
        assertThat((e as AnalysisException).failure).isEqualTo(Failure.BAD_KEY)
    }

    /** الأزرار حسب النوع: رابط الرمز يفتح، والنص يترجم، ولا تثبيت من السجل. */
    @Test fun actionsFitTheItem() {
        fun c(f: Finding, live: Boolean = true) = Card(f, "s", live = live).acts(false, false)
        assertThat(c(Finding("1", 0, Kind.CODE, "https://a.b", "x", codes = listOf("https://a.b"))).first()).isEqualTo(Act.OPEN)
        assertThat(c(Finding("1", 0, Kind.CODE, "690123", "x", codes = listOf("690123")))).doesNotContain(Act.OPEN)
        assertThat(c(Finding("1", 0, Kind.TEXT, "hi", "hi", text = "hi")).take(3)).containsExactly(Act.DEEP, Act.TRANSLATE, Act.COPY)
        assertThat(c(Finding("1", 0, Kind.OBJECT, "cup", "x")).take(3)).containsExactly(Act.DEEP, Act.PIN, Act.COMPARE).inOrder()
        assertThat(c(Finding("1", 0, Kind.OBJECT, "cup", "x"), live = false)).containsNoneOf(Act.PIN, Act.COMPARE, Act.MEASURE)
    }
}
