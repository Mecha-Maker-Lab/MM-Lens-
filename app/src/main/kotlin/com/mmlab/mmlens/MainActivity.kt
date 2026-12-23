package com.mmlab.mmlens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mmlab.mmlens.cloud.PendingWorker
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Shot
import com.mmlab.mmlens.domain.ShotStatus
import com.mmlab.mmlens.report.PdfReport
import com.mmlab.mmlens.ui.CameraEvent
import com.mmlab.mmlens.ui.CameraModel
import com.mmlab.mmlens.ui.CameraRoute
import com.mmlab.mmlens.ui.LensTheme
import com.mmlab.mmlens.ui.Panel
import com.mmlab.mmlens.ui.ReportScreen
import com.mmlab.mmlens.ui.ReportsScreen
import com.mmlab.mmlens.ui.ResultPanel
import com.mmlab.mmlens.ui.SettingsEvent
import com.mmlab.mmlens.ui.SettingsScreen
import com.mmlab.mmlens.ui.SettingsState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** النشاط الوحيد: ينقل بين الكاميرا والتقارير والتقرير والإعدادات. */
class MainActivity : AppCompatActivity() {
    private val app get() = application as App

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.firstRunLanguage()
        enableEdgeToEdge()
        // لقطات بقيت من مرة سابقة أُغلق فيها التطبيق قبل تحليلها
        if (app.store.all.value.any { it.pending }) PendingWorker.schedule(this)
        setContent { Root() }
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()

    @Composable
    private fun Root() {
        // الوجهة نص بسيط يُحفظ تلقائيًا عند إعادة إنشاء النشاط: camera، reports، settings، report:<id>، fresh:<id>
        var at by rememberSaveable { mutableStateOf("camera") }
        val lang = getString(R.string.lang)
        val model = viewModel(key = lang) {
            CameraModel(app, lang, titleOf = { ms ->
                getString(R.string.report_title_default, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.forLanguageTag(lang)).format(Date(ms)))
            })
        }
        val all by app.store.all.collectAsStateWithLifecycle()
        LensTheme(forceDark = at == "camera") {
            when {
                at == "camera" -> CameraRoute(model, { at = "reports" }, { at = "settings" }, { at = "fresh:$it" }, { signIn(model) }, { reward(model) })
                at == "reports" -> {
                    BackHandler { at = "camera" }
                    LaunchedEffect(Unit) { app.ads.prepare(this@MainActivity) }
                    val bytes by produceState(0L, all) { value = withContext(app.io) { app.store.bytesUsed() } }
                    ReportsScreen(all, bytes, { at = "camera" }) { at = "report:$it" }
                }
                at == "settings" -> SettingsHost { at = "camera" }
                else -> {
                    val fresh = at.startsWith("fresh:")
                    val s = all.firstOrNull { it.id == at.substringAfter(':') }
                    // الإعلان البيني بعد إغلاق تقرير جلسة انتهت للتو فقط
                    val leave = { if (fresh) app.ads.interstitial(this) { at = "camera" } else at = "reports" }
                    if (fresh) LaunchedEffect(Unit) { app.ads.prepare(this@MainActivity) }
                    BackHandler { leave() }
                    if (s == null) LaunchedEffect(at) { at = "reports" } else ReportHost(s, leave)
                }
            }
        }
    }

    @Composable
    private fun ReportHost(s: Session, leave: () -> Unit) {
        // إعادة المحاولة مع مزود لم يوافق عليه المستخدم بعد تعرض الموافقة أولًا
        var ask by remember { mutableStateOf<Shot?>(null) }
        fun retry(shot: Shot) {
            app.store.update(s.id) { now -> now.copy(shots = now.shots.map { if (it.id == shot.id) it.copy(status = ShotStatus.PENDING) else it }) }
            PendingWorker.schedule(this, now = true)
        }
        ask?.let { shot ->
            ResultPanel(Panel.Consent(app.prefs.provider)) { e ->
                ask = null
                if (e == CameraEvent.Agree) { app.prefs.agree(app.prefs.provider); retry(shot) }
            }
        }
        ReportScreen(
            s, { app.store.image(s.id, it.image) }, leave,
            onChange = { app.store.update(s.id, it) },
            onDelete = { leave(); app.store.delete(s.id) },
            onRetry = { shot -> if (app.prefs.agreed(app.prefs.provider)) retry(shot) else ask = shot },
            onPdf = { sharePdf(s) },
        )
    }

    private fun sharePdf(s: Session) {
        lifecycleScope.launch {
            try {
                val file = withContext(app.io) { PdfReport(this@MainActivity, app.store, s).write() }
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, s.title))
            } catch (_: IOException) {
                toast(R.string.export_failed)
            } catch (_: ActivityNotFoundException) {
                toast(R.string.export_failed)
            }
        }
    }

    private fun signIn(model: CameraModel?, done: () -> Unit = {}) {
        lifecycleScope.launch {
            val ok = app.google.token(this@MainActivity, interactive = true) != null
            if (ok) model?.closePanel() else toast(R.string.sign_in_failed)
            done()
        }
    }

    private fun reward(model: CameraModel) {
        lifecycleScope.launch {
            val uid = app.cloud.rewardUser(this@MainActivity)
            if (uid == null) { toast(R.string.ad_failed); return@launch }
            app.ads.rewarded(this@MainActivity, uid) { earned ->
                if (earned) model.closePanel()
                toast(if (earned) R.string.ad_thanks else R.string.ad_failed)
            }
        }
    }

    @Composable
    private fun SettingsHost(onBack: () -> Unit) {
        fun read(p: Provider = app.prefs.provider) = SettingsState(
            p, app.google.available, app.prefs.signedIn, app.keys.has(p), app.prefs.model(p), adPrivacy = app.ads.privacyRequired,
        )
        var s by remember { mutableStateOf(read()) }
        BackHandler(onBack = onBack)
        SettingsScreen(s, onBack) { e ->
            when (e) {
                is SettingsEvent.Use -> { app.prefs.provider = e.p; s = read() }
                is SettingsEvent.SaveKey -> { app.keys.put(s.provider, e.key); s = read() }
                SettingsEvent.DeleteKey -> { app.keys.remove(s.provider); s = read() }
                is SettingsEvent.Model -> { app.prefs.setModel(s.provider, e.id); s = read() }
                SettingsEvent.CloseModels -> s = s.copy(models = null)
                SettingsEvent.LoadModels -> {
                    val p = s.provider
                    s = s.copy(loading = true, failure = null)
                    lifecycleScope.launch {
                        val next = try { read(p).copy(models = app.cloud.models(p)) } catch (x: AnalysisException) { read(p).copy(failure = x.failure) }
                        // تجاهل الرد إن بدّل المستخدم المزود أثناء الانتظار
                        if (s.provider == p) s = next
                    }
                }
                SettingsEvent.SignIn -> signIn(null) { s = read() }
                SettingsEvent.SignOut -> lifecycleScope.launch { app.google.signOut(this@MainActivity); s = read() }
                is SettingsEvent.Language -> AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(e.tag))
                SettingsEvent.AdPrivacy -> app.ads.privacyForm(this)
            }
        }
    }
}
