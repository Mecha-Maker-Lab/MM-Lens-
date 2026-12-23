package com.mmlab.mmlens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.common.truth.Truth.assertThat
import com.mmlab.mmlens.data.jpeg
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.Box
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Focus
import com.mmlab.mmlens.domain.Item
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.LiveLine
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.Seen
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Shot
import com.mmlab.mmlens.domain.ShotStatus
import com.mmlab.mmlens.domain.Translated
import com.mmlab.mmlens.ui.CameraEvent
import com.mmlab.mmlens.ui.CameraScreen
import com.mmlab.mmlens.ui.CameraState
import com.mmlab.mmlens.ui.LensTheme
import com.mmlab.mmlens.ui.Panel
import com.mmlab.mmlens.ui.PanelBody
import com.mmlab.mmlens.ui.PermissionScreen
import com.mmlab.mmlens.ui.ReportScreen
import com.mmlab.mmlens.ui.ReportsScreen
import com.mmlab.mmlens.ui.SettingsScreen
import com.mmlab.mmlens.ui.SettingsState
import com.mmlab.mmlens.ui.label
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

val result = Analysis(
    "عداد ضغط", "عداد ضغط ميكانيكي يشير إلى 6 بار تقريبًا. المؤشر داخل النطاق الأخضر.", "العداد من النوع ذي الأنبوب المنحني. التدريج من 0 إلى 10 بار.",
    listOf(Item("الضغط", "6 bar"), Item("المدى", "0-10 bar")), listOf(Translated("DO NOT EXCEED 8 BAR", "لا تتجاوز 8 بار")),
    listOf("زجاج العداد عليه خدش بسيط"), "لا تعتمد على هذه القراءة وحدها قبل العمل على خط مضغوط.", 82,
)

fun sample(id: String, lang: String) = Session(
    id, if (lang == "ar") "فحص غرفة المضخات" else "Pump room check", lang, 1_798_000_000_000, 1_798_000_300_000,
    listOf(Shot("one", 1_798_000_060_000, "one.jpg", "", ShotStatus.DONE, result), Shot("two", 1_798_000_090_000, "two.jpg", "", ShotStatus.PENDING)),
    listOf(Seen(Kind.OBJECT, "chair", "كرسي", 2, 1), Seen(Kind.TEXT, "PUMP 2", "PUMP 2", 1, 2), Seen(Kind.CODE, "6 bar", "6 bar", 1, 3)),
    "ظهرت في الجلسة مضخة وعداد ضغط يعمل ضمن المدى الطبيعي.", listOf("تنظيف زجاج العداد"),
)

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ar-w392dp-h850dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()
    private val app: App = ApplicationProvider.getApplicationContext()
    private val things = listOf(
        Detection(Kind.OBJECT, "laptop", .9f, Box(.18f, .42f, .62f, .66f), 1), Detection(Kind.OBJECT, "cup", .8f, Box(.66f, .5f, .8f, .64f), 2),
        Detection(Kind.CODE, "24.5 °C", .9f, Box(.3f, .24f, .52f, .31f), -3),
    )

    @Composable private fun Scene() = Canvas(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF8FA3AD), Color(0xFF54483F))))) {
        drawRect(Color(0xFF6E5138), Offset(0f, size.height * .62f), Size(size.width, size.height))
        drawRect(Color(0xFF2B2E33), Offset(size.width * .2f, size.height * .43f), Size(size.width * .4f, size.height * .2f))
        drawRect(Color(0xFFE8E2D4), Offset(size.width * .68f, size.height * .52f), Size(size.width * .1f, size.height * .11f))
        drawRect(Color(0xFFF7F7F7), Offset(size.width * .3f, size.height * .24f), Size(size.width * .22f, size.height * .07f))
    }

    private fun shot(name: String, dark: Boolean = false, body: @Composable () -> Unit) {
        rule.setContent { LensTheme(dark) { Surface(content = body) } }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    private fun state(focus: Focus = Focus.All, session: String? = null) =
        CameraState(things, 3, 4, LiveLine.of(things, "ar") { it.label("ar") }, focus, sessionId = session)

    @Test fun camera() {
        val seen = mutableListOf<CameraEvent>()
        shot("camera", true) { CameraScreen(state(), false, { seen += it }) { Scene() } }
        rule.onNodeWithText("تحليل").assertIsDisplayed().performClick()
        rule.onNodeWithText("بدء جلسة").performClick()
        assertThat(seen).containsExactly(CameraEvent.Analyze, CameraEvent.Session).inOrder()
    }
    @Test fun focused() = shot("focused", true) { CameraScreen(state(Focus.Thing(things[0]), "s"), false, {}) { Scene() } }
    @Test fun permission() = shot("permission", true) { PermissionScreen(false) {} }
    @Test fun panel() = shot("panel", true) { PanelBody(Panel.Done(result)) {} }
    @Test fun consent() = shot("consent", true) { PanelBody(Panel.Consent(Provider.OPENROUTER)) {} }
    @Test fun failed() = shot("failed", true) { PanelBody(Panel.Failed(Failure.NEEDS_KEY)) {} }
    @Test fun reports() = shot("reports") { ReportsScreen(listOf(sample("a", "ar"), sample("b", "ar").copy(title = "جلسة 2")), 5_300_000, {}, {}) }
    @Test @Config(qualifiers = "+night") fun reportNight() = report("report_night")
    @Test fun reportDay() = report("report")
    @Test fun settings() = shot("settings") { SettingsScreen(SettingsState(Provider.OPENROUTER), {}, {}) }
    @Test @Config(qualifiers = "en-w392dp-h850dp-xhdpi") fun settingsEnglish() = shot("settings_en") { SettingsScreen(SettingsState(Provider.GEMINI, hasKey = true, model = "x"), {}, {}) }
    /** أكبر حجم خط في النظام: لا يختفي الزران الأساسيان. */
    @Test fun cameraBigFont() {
        androidx.test.core.app.ApplicationProvider.getApplicationContext<App>()
        org.robolectric.RuntimeEnvironment.setFontScale(2f)
        shot("camera_big", true) { CameraScreen(state(), false, {}) { Scene() } }
        rule.onNodeWithText("تحليل").assertIsDisplayed()
    }

    private fun report(name: String) {
        val s = sample(name, "ar")
        app.store.save(s)
        app.store.putImage(name, "one.jpg", Bitmap.createBitmap(400, 260, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(70, 90, 110)) }.jpeg())
        shot(name) { ReportScreen(s, { app.store.image(name, it.image) }, {}, {}, {}, {}, {}) }
    }
}
