package com.mmlab.mmlens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mmlab.mmlens.cloud.PendingWorker
import com.mmlab.mmlens.domain.AnalysisException
import com.mmlab.mmlens.domain.Deep
import com.mmlab.mmlens.domain.FactKind
import com.mmlab.mmlens.domain.Facts
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Links
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.ui.Act
import com.mmlab.mmlens.ui.CameraModel
import com.mmlab.mmlens.ui.CameraRoute
import com.mmlab.mmlens.ui.Card
import com.mmlab.mmlens.ui.CardEvent
import com.mmlab.mmlens.ui.CardModel
import com.mmlab.mmlens.ui.CardUi
import com.mmlab.mmlens.ui.LensTheme
import com.mmlab.mmlens.ui.LogRoute
import com.mmlab.mmlens.ui.MeasureRoute
import com.mmlab.mmlens.ui.SettingsEvent
import com.mmlab.mmlens.ui.SettingsScreen
import com.mmlab.mmlens.ui.SettingsState
import com.mmlab.mmlens.ui.canLock
import com.mmlab.mmlens.ui.copy
import com.mmlab.mmlens.ui.unlock
import kotlinx.coroutines.launch

/** النشاط الوحيد: ينقل بين الكاميرا والسجل والقياس والإعدادات. */
class MainActivity : AppCompatActivity() {
    private val app get() = application as App

    /** زر الصوت يجمّد الصورة، على شاشة الكاميرا وحدها. */
    private var volume: (() -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.firstRunLanguage()
        // عناصر بقيت من مرة سابقة أُغلق فيها التطبيق قبل تحليلها
        if (app.store.all.value.any { it.pending }) PendingWorker.schedule(this)
        setContent { Root() }
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        val volume = volume
        if (volume == null || code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return super.onKeyDown(code, event)
        // الضغط المطوّل يكرر الحدث؛ نكتفي بأوله
        return if (event.repeatCount > 0) true else volume() || super.onKeyDown(code, event)
    }

    private fun toast(id: Int) = Toast.makeText(this, id, Toast.LENGTH_LONG).show()

    private fun browse(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        toast(R.string.export_failed)
    }

    @Composable
    private fun Root() {
        // الوجهة نص بسيط يُحفظ تلقائيًا عند إعادة إنشاء النشاط
        var at by rememberSaveable { mutableStateOf("camera") }
        val lang = getString(R.string.lang)
        val model = viewModel(key = lang) {
            CameraModel(app, lang, { b, naming -> app.reader.read(b, lang, naming) }, moving = { app.motion.moving }, buzz = {
                app.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(90, VibrationEffect.DEFAULT_AMPLITUDE))
            })
        }
        val state by model.state.collectAsState()
        val dark = at == "camera" || at == "measure"
        val night = dark || isSystemInDarkTheme()
        // أيقونات شريط الحالة تتبع لون الشاشة لا الهاتف: الكاميرا داكنة دائمًا
        LaunchedEffect(night) {
            val bars = if (night) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            enableEdgeToEdge(bars, bars)
        }
        LensTheme(forceDark = dark) {
            when (at) {
                "camera" -> {
                    DisposableEffect(state.free) {
                        volume = if (state.free) null else ({ model.shutter(); true })
                        onDispose { volume = null }
                    }
                    CameraRoute(
                        model,
                        ui = { c -> CardUi(model.isPinned(c), state.reference?.itemId == c.item.id, app.freeLeft()) { card, name -> card.session?.let { app.store.image(it, name) } } },
                        onCard = { e ->
                            when ((e as? CardEvent.Do)?.act) {
                                Act.PIN -> model.pin()
                                Act.UNPIN -> { model.unpin(); model.close() }
                                Act.COMPARE -> model.compare()
                                Act.UNREF -> model.dropReference()
                                Act.MEASURE -> at = "measure"
                                else -> when (e) {
                                    is CardEvent.Count -> model.count(e.delta)
                                    CardEvent.AddSum -> model.addToSum()
                                    CardEvent.ResetSum -> model.resetSum()
                                    else -> common(model.cards, e) { model.close(); at = "settings" }
                                }
                            }
                        },
                        onLog = { at = "log" }, onSettings = { at = "settings" },
                    )
                }
                "measure" -> {
                    // أُغلقت البطاقة أو أُعيد إنشاء التطبيق: لا عنصر نقيسه
                    val card = remember { model.cards.current() }
                    if (card == null) LaunchedEffect(Unit) { at = "camera" }
                    else MeasureRoute(state.frozen) { list, image -> model.measured(list, image); at = "camera" }
                }
                "log" -> LogRoute(app, this, { cards, e -> common(cards, e) { at = "settings" } }) { at = "camera" }
                else -> SettingsHost { at = "camera" }
            }
        }
    }

    /** أحداث البطاقة المشتركة بين الكاميرا والسجل. */
    private fun common(cards: CardModel, e: CardEvent, settings: () -> Unit) {
        val card = cards.current() ?: return
        when (e) {
            is CardEvent.Do -> when (e.act) {
                Act.DEEP -> cards.deep(Deep.EXPLAIN)
                Act.INSPECT -> cards.deep(Deep.INSPECT)
                Act.COUNT -> cards.deep(Deep.COUNT)
                Act.TRANSLATE -> cards.translate()
                Act.COPY -> copy(card.text.ifBlank { card.item.codes.joinToString("\n") })
                Act.OPEN -> card.item.codes.firstNotNullOfOrNull(Links::web)?.let(::browse)
                Act.WEB -> browse(Links.search(words(card)))
                else -> Unit
            }
            is CardEvent.Type -> cards.type(e.text)
            is CardEvent.Copy -> copy(e.text)
            is CardEvent.Edit -> cards.edit(e.change)
            is CardEvent.Count -> cards.edit { it.copy(count = ((it.count ?: 0) + e.delta).coerceAtLeast(0)) }
            CardEvent.ResetSum -> cards.edit { it.copy(sum = 0) }
            CardEvent.Agree -> cards.agree()
            CardEvent.Dismiss -> cards.dismiss()
            CardEvent.SignIn -> signIn { cards.dismiss() }
            CardEvent.Reward -> reward(cards)
            CardEvent.Settings -> settings()
            CardEvent.AddSum, CardEvent.Close -> Unit
        }
    }

    /** كلمات بحث المتصفح: اقتراح النموذج إن وُجد، وإلا الاسم مع الماركة والموديل. */
    private fun words(c: Card): String = c.item.result?.search?.ifBlank { null } ?: buildList {
        addAll(Facts.of(c.text).filter { it.kind == FactKind.BRAND || it.kind == FactKind.MODEL }.map { it.value })
        add(c.item.query.ifBlank { c.item.name })
        if (size == 1 && c.item.kind != Kind.OBJECT) c.item.codes.firstOrNull()?.let(::add)
    }.filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { c.text }

    private fun signIn(done: () -> Unit) {
        lifecycleScope.launch {
            if (app.google.token(this@MainActivity, interactive = true) == null) toast(R.string.sign_in_failed) else app.cloud.rewardUser(this@MainActivity)
            done()
        }
    }

    private fun reward(cards: CardModel) {
        lifecycleScope.launch {
            val uid = app.cloud.rewardUser(this@MainActivity)
            if (uid == null) { toast(R.string.ad_failed); return@launch }
            app.ads.rewarded(this@MainActivity, uid) { earned ->
                if (earned) { cards.dismiss(); app.prefs.left = null }
                toast(if (earned) R.string.ad_thanks else R.string.ad_failed)
            }
        }
    }

    @Composable
    private fun SettingsHost(onBack: () -> Unit) {
        fun read(p: Provider = app.prefs.provider) = SettingsState(
            p, app.google.available, app.prefs.signedIn, app.keys.has(p), app.prefs.model(p), adPrivacy = app.ads.privacyRequired, left = app.prefs.left, lock = app.prefs.lock,
        )
        var s by remember { mutableStateOf(read()) }
        BackHandler(onBack = onBack)
        // الرصيد المتبقي من الخادم، إن دخل المستخدم بحسابه
        LaunchedEffect(s.signedIn) { if (s.provider == Provider.MMLENS && s.signedIn) { app.cloud.rewardUser(this@MainActivity); s = s.copy(left = app.prefs.left) } }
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
                SettingsEvent.SignIn -> signIn { s = read() }
                SettingsEvent.SignOut -> lifecycleScope.launch { app.google.signOut(this@MainActivity); app.prefs.left = null; s = read() }
                is SettingsEvent.Language -> AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(e.tag))
                SettingsEvent.AdPrivacy -> app.ads.privacyForm(this)
                // التعطيل أيضًا يحتاج البصمة، وإلا فتح السجلَ أي شخص من الإعدادات
                is SettingsEvent.Lock -> if (!canLock()) toast(R.string.lock_none) else unlock(this) { ok -> if (ok) { app.prefs.lock = e.on; s = read() } }
            }
        }
    }
}
