package com.mmlab.mmlens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import com.mmlab.mmlens.data.jpeg
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Defect
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Item
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.LiveLine
import com.mmlab.mmlens.domain.Measure
import com.mmlab.mmlens.domain.MeasureKind
import com.mmlab.mmlens.domain.P3
import com.mmlab.mmlens.domain.PinEvent
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.Pt
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Severity
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.domain.Table
import com.mmlab.mmlens.domain.TrackLog
import com.mmlab.mmlens.domain.TrackNote
import com.mmlab.mmlens.domain.Trail
import com.mmlab.mmlens.domain.Translated
import com.mmlab.mmlens.measure.ArState
import com.mmlab.mmlens.ui.Alert
import com.mmlab.mmlens.ui.ArMeasureScreen
import com.mmlab.mmlens.ui.CameraEvent
import com.mmlab.mmlens.ui.CameraScreen
import com.mmlab.mmlens.ui.CameraState
import com.mmlab.mmlens.ui.Card
import com.mmlab.mmlens.ui.CardEvent
import com.mmlab.mmlens.ui.CardSheet
import com.mmlab.mmlens.ui.CardUi
import com.mmlab.mmlens.ui.ItemScreen
import com.mmlab.mmlens.ui.LensTheme
import com.mmlab.mmlens.ui.LogEvent
import com.mmlab.mmlens.ui.LogScreen
import com.mmlab.mmlens.ui.PermissionScreen
import com.mmlab.mmlens.ui.PhotoMeasureScreen
import com.mmlab.mmlens.ui.Reference
import com.mmlab.mmlens.ui.SettingsScreen
import com.mmlab.mmlens.ui.SettingsState
import com.mmlab.mmlens.ui.Step
import com.mmlab.mmlens.ui.label
import com.mmlab.mmlens.vision.PinView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val DAY = 86_400_000L
private const val NOW = 1_798_000_000_000

/** مشهد مرسوم يحل محل صورة الكاميرا: طاولة وحاسوب وكوب ولوحة قراءة. */
fun scene(): Bitmap = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888).also { b ->
    val c = Canvas(b)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun rect(x: Float, y: Float, r: Float, d: Float, color: Int) { p.color = color; c.drawRect(x * 900, y * 1200, r * 900, d * 1200, p) }
    c.drawColor(0xFF93A4AC.toInt())
    rect(0f, .62f, 1f, 1f, 0xFF6E5138.toInt())
    rect(.2f, .43f, .6f, .64f, 0xFF2B2E33.toInt())
    rect(.68f, .52f, .78f, .63f, 0xFFE8E2D4.toInt())
    rect(.3f, .24f, .52f, .31f, 0xFFF7F7F7.toInt())
    p.color = 0xFF222222.toInt(); p.textSize = 54f
    c.drawText("24.5 °C", .31f * 900, .29f * 1200, p)
}

val gauge = Analysis(
    "عداد ضغط", "عداد ضغط ميكانيكي يشير إلى 6 بار تقريبًا. المؤشر داخل النطاق الأخضر.", "العداد من النوع ذي الأنبوب المنحني. التدريج من 0 إلى 10 بار.",
    listOf(Item("الضغط", "6 bar"), Item("المدى", "0-10 bar")), listOf(Translated("DO NOT EXCEED 8 BAR", "لا تتجاوز 8 بار")),
    listOf("زجاج العداد عليه خدش بسيط"), "لا تعتمد على هذه القراءة وحدها قبل العمل على خط مضغوط.", 82, Table(listOf("القراءة", "القيمة"), listOf(listOf("الضغط", "6 bar"), listOf("الحد", "8 bar"))), search = "WIKA 232.50",
)
val check = Analysis("", "خدش على الزجاج وصدأ خفيف عند الوصلة.", confidence = 74, defects = listOf(
    Defect("خدش في الزجاج", Severity.MINOR, "تنظيف الزجاج وإعادة الفحص.", Box(.3f, .2f, .6f, .45f)), Defect("صدأ عند الوصلة", Severity.MAJOR, "تبديل الوصلة.", Box(.42f, .7f, .72f, .9f))))

fun sample(id: String, lang: String, start: Long = NOW) = Session(
    id, "", lang, start, start + 300_000, start + 300_000,
    listOf(
        Finding("gauge", start + 60_000, Kind.OBJECT, "gauge", "عداد ضغط", image = "gauge.jpg", text = "WIKA\nMODEL 232.50\nS/N 11A7K2\n0-10 bar", status = Status.DONE, result = gauge, check = check,
            measures = listOf(Measure(MeasureKind.LENGTH, .24, .01), Measure(MeasureKind.ANGLE, 87.0, 3.0)), place = "الملز، الرياض", note = "يُراجع الشهر القادم",
            track = TrackLog(65_000, listOf(TrackNote(PinEvent.LEFT, start + 90_000), TrackNote(PinEvent.NEAR, start + 95_000, "person")))),
        Finding("pump", start + 90_000, Kind.OBJECT, "pump", "مضخة", image = "pump.jpg", status = Status.PENDING),
        Finding("bottles", start + 120_000, Kind.OBJECT, "bottle", "زجاجة", Lens.COUNT, image = "b.jpg", count = 12, sum = 36, points = listOf(Pt(.2f, .5f), Pt(.4f, .5f))),
        Finding("label", start + 150_000, Kind.TEXT, "PUMP 2", "PUMP 2", image = "label.jpg", text = "PUMP 2", translation = "مضخة 2", codes = listOf("https://example.com")),
    ),
    "ظهرت في الجلسة مضخة وعداد ضغط يعمل ضمن المدى الطبيعي.", listOf("تنظيف زجاج العداد"),
)

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ar-w392dp-h850dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val app: App = ApplicationProvider.getApplicationContext()
    private val photo = scene()
    private val things = listOf(
        Detection(Kind.OBJECT, "laptop", .9f, Box(.18f, .42f, .62f, .66f), 1), Detection(Kind.OBJECT, "cup", .8f, Box(.66f, .5f, .8f, .64f), 2),
        Detection(Kind.CODE, "24.5 °C", .9f, Box(.3f, .24f, .52f, .31f), -3),
    )
    private val live = CameraState(shown = things, imgW = 3, imgH = 4, line = LiveLine.of(things, "ar") { it.label("ar") })

    @Composable private fun Scene() = Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)

    private fun shot(name: String, dark: Boolean = false, body: @Composable () -> Unit) {
        rule.setContent { LensTheme(dark) { Surface(content = body) } }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }
    private fun camera(name: String, s: CameraState, card: Card? = null, ui: CardUi = CardUi(), defects: List<Defect> = emptyList(), on: (CameraEvent) -> Unit = {}, onCard: (CardEvent) -> Unit = {}) =
        shot(name, true) { CardSheet(card, ui, onCard) { CameraScreen(s, on, defects) { Scene() } } }

    private val cup = Finding("cup", NOW, Kind.OBJECT, "cup", "كوب", score = 87, image = "x")

    @Test fun camera() {
        val seen = mutableListOf<CameraEvent>()
        camera("camera", live, on = { seen += it })
        rule.onNodeWithContentDescription("تجميد الصورة").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("السجل").performClick()
        rule.onNodeWithContentDescription("نصوص").performClick()
        rule.onNodeWithContentDescription("تشغيل الوضع الحر").performClick()
        assertThat(seen).containsExactly(CameraEvent.Shutter, CameraEvent.Log, CameraEvent.Pick(Lens.TEXT), CameraEvent.Free(true)).inOrder()
    }
    @Test fun free() {
        camera("free", live.copy(free = true, picked = things[1], dark = true))
        rule.onNodeWithContentDescription("السجل").assertDoesNotExist()
        rule.onNodeWithContentDescription("تجميد الصورة").assertDoesNotExist()
        rule.onNodeWithContentDescription("فحص").assertDoesNotExist()
    }
    /** البطاقة تظهر بثلاثة أزرار كاملة قبل السحب، والكاميرا خلفها تقبل اللمس. */
    @Test fun card() {
        val seen = mutableListOf<CardEvent>()
        val cam = mutableListOf<CameraEvent>()
        camera("card", live.copy(picked = things[1]), Card(cup, "s"), CardUi(left = 2), on = { cam += it }, onCard = { seen += it })
        for (n in listOf("بحث عميق", "تثبيت", "مقارنة")) rule.onNodeWithText(n).assertIsDisplayed()
        rule.onNodeWithText("تثبيت").performClick()
        assertThat(seen).containsExactly(CardEvent.Do(com.mmlab.mmlens.ui.Act.PIN))
        rule.onRoot().performTouchInput { down(center.copy(y = height * .3f)); up() }
        rule.waitForIdle()
        assertThat(cam.single()).isInstanceOf(CameraEvent.Tap::class.java)
    }
    /** أثناء قراءة العنصر لا يمكن الإرسال. */
    @Test fun reading() {
        camera("reading", live, Card(cup.copy(name = ""), step = Step.Reading))
        rule.onNodeWithText("بحث عميق").assertIsNotEnabled()
        rule.onNodeWithText("تثبيت").assertIsEnabled()
    }
    @Test fun consent() = camera("consent", live, Card(cup, "s", Step.Consent(Provider.OPENROUTER)))
    @Test fun failed() = camera("failed", live, Card(cup, "s", Step.Failed(Failure.NEEDS_KEY)))
    @Test fun frozenInspect() {
        val s = live.copy(lens = Lens.INSPECT, frozen = photo, imgW = 900, imgH = 1200, shown = things.take(2))
        camera("frozen", s, defects = listOf(Defect("خدش", Severity.MINOR, "", Box(.25f, .45f, .4f, .55f)), Defect("كسر", Severity.MAJOR, "", Box(.45f, .5f, .58f, .62f))))
        for (n in listOf("فحص", "رسم إطار", "كتابة المطلوب")) rule.onNodeWithText(n).assertIsDisplayed()
    }
    @Test fun counting() = camera("count", live.copy(lens = Lens.COUNT, line = "كوب: 3", sum = 9, shown = (0..2).map { things[1].copy(box = Box(.2f + .2f * it, .5f, .3f + .2f * it, .6f), id = it + 1) }))
    @Test fun countCard() = camera("count_card", live.copy(lens = Lens.COUNT), Card(sample("s", "ar").items[2], "s"))
    @Test fun pinned() = camera("pinned", live.copy(
        pin = PinView("كوب", things[1].box, 65_000, (0..12).map { Trail(.4f + it * .027f, .75f - it * .013f, 10_000L + it * 200) }, 12_500),
        alert = Alert(TrackNote(PinEvent.NEAR, 0, "person"), "كوب", 0), reference = Reference("r", "حاسوب محمول", photo, null)))
    @Test fun permission() = shot("permission", true) { PermissionScreen(false) {} }
    @Test fun item() = shot("item") { ItemScreen(Card(sample("s", "ar").items[0], "s", live = false), save("i"), CardUi()) {} }
    /** البطاقة كاملة كما تظهر بعد السحب. */
    @Test @Config(qualifiers = "ar-w392dp-h2600dp-xhdpi") fun cardFull() = shot("card_full") { androidx.compose.foundation.layout.Column { com.mmlab.mmlens.ui.CardBody(Card(sample("s", "ar").items[0], "s"), CardUi(file = { _, _ -> save("f") })) {} } }
    @Test fun ar() = shot("ar", true) { ArMeasureScreen(ArState(true, P3(0.0, 0.0, 0.0), .8, .002, listOf(P3(.2, .0, .0)), listOf(Pt(.2f, .62f))), MeasureKind.LENGTH, Measure(MeasureKind.LENGTH, .24, .012), { Scene() }, {}, {}, {}, {}, {}) }
    @Test fun photoMeasure() = shot("photo_measure", true) { PhotoMeasureScreen(photo, null, {}, {}, listOf(Pt(.68f, .63f), Pt(.78f, .63f), Pt(.2f, .64f), Pt(.6f, .64f))) { _, _ -> } }

    private fun save(id: String) = app.store.run { putImage(id, "gauge.jpg", photo.jpeg()); image(id, "gauge.jpg") }
    private fun log(name: String, lang: String = "ar", on: (LogEvent) -> Unit = {}) {
        val old = sample("b", lang, NOW - 3 * DAY)
        val all = listOf(sample("a", lang), old.copy(title = "غرفة المضخات", items = old.items.take(2).map { it.copy(id = it.id + "2") }))
        save("a"); save("b")
        shot(name) { LogScreen(all, 5_300_000, true, { s, f -> app.store.image(s, f.image) }, nowMs = NOW + 600_000, onEvent = on) }
    }
    @Test fun logDay() {
        val seen = mutableListOf<LogEvent>()
        log("log") { seen += it }
        rule.onAllNodesWithText("مضخة")[0].performTouchInput { longClick() }
        rule.onNodeWithContentDescription("حذف").performClick()
        assertThat(seen.single()).isEqualTo(LogEvent.Delete(setOf("pump")))
    }
    @Test fun logSearch() {
        log("log_plain")
        rule.onNodeWithText("ابحث: عدادات الأسبوع الماضي").performTextInput("العدادات اليوم")
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/log_search.png")
        rule.onNodeWithText("مضخة").assertDoesNotExist()
        rule.onNodeWithText("غرفة المضخات").assertDoesNotExist()
        rule.onNodeWithText("عداد ضغط").assertIsDisplayed()
    }
    @Test @Config(qualifiers = "+night") fun logNight() = log("log_night")
    @Test @Config(qualifiers = "en-w392dp-h850dp-xhdpi") fun logEnglish() = log("log_en", "en")
    @Test fun logEmpty() = shot("log_empty") { LogScreen(emptyList(), 0, false, { s, f -> app.store.image(s, f.image) }) {} }
    @Test fun settings() = shot("settings") { SettingsScreen(SettingsState(Provider.MMLENS, serverReady = true, signedIn = true, left = 7, lock = true), {}, {}) }
    @Test @Config(qualifiers = "en-w392dp-h850dp-xhdpi") fun settingsEnglish() = shot("settings_en") { SettingsScreen(SettingsState(Provider.GEMINI, hasKey = true, model = "x"), {}, {}) }
    @Test @Config(qualifiers = "en-w392dp-h850dp-xhdpi") fun cameraEnglish() = camera("camera_en", live.copy(hint = Lens.TEXT), Card(cup.copy(name = "Cup"), "s"))
    /** أكبر حجم خط في النظام: الأزرار الأساسية تبقى ظاهرة. */
    @Test fun cameraBigFont() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        camera("camera_big", live)
        rule.onNodeWithContentDescription("تجميد الصورة").assertIsDisplayed()
        rule.onNodeWithContentDescription("الإعدادات").assertIsDisplayed()
    }
    @Test fun cardBigFont() {
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        camera("card_big", live, Card(cup, "s"))
        for (n in listOf("بحث عميق", "تثبيت", "مقارنة")) rule.onNodeWithText(n).assertIsDisplayed()
    }
}
