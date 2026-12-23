package com.mmlab.mmlens.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mmlab.mmlens.App
import com.mmlab.mmlens.R
import com.mmlab.mmlens.cloud.summaryFor
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.report.PdfReport
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** يطلب البصمة أو قفل الشاشة من النظام نفسه. */
fun unlock(activity: Activity, done: (Boolean) -> Unit) {
    val b = BiometricPrompt.Builder(activity).setTitle(activity.getString(R.string.lock_title))
    if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
    else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
    b.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = done(true)
        override fun onAuthenticationError(code: Int, message: CharSequence?) = done(false)
    })
}

fun Activity.canLock() = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

/** السجل وعناصره، خلف القفل إن فعّله المستخدم. */
@Composable
fun LogRoute(app: App, activity: Activity, onEvent: (CardModel, CardEvent) -> Unit, onBack: () -> Unit) {
    val lang = stringResource(R.string.lang)
    val locked = app.prefs.lock && activity.canLock()
    var open by remember { mutableStateOf(!locked) }
    var asking by remember { mutableStateOf(false) }
    var item by rememberSaveable { mutableStateOf<String?>(null) }
    fun ask() {
        if (open || asking) return
        asking = true
        unlock(activity) { ok -> asking = false; if (ok) open = true else onBack() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // إعلان واحد بعد العودة من مشاركة التقرير، ثم القفل إن لزم
        if (app.shared) { app.shared = false; app.ads.interstitial(activity, ::ask) } else ask()
    }
    // نافذة قفل الشاشة نفسها قد توقف النشاط، فلا نقفل من جديد أثناءها
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (locked && !asking) open = false }
    if (locked) DisposableEffect(Unit) {
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    if (!open) {
        BackHandler(onBack = onBack)
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }
    LaunchedEffect(Unit) { app.ads.prepare(activity) }
    val at = item
    if (at != null) Opened(app, lang, at.substringBefore('/'), at.substringAfter('/'), onEvent) { item = null }
    else Listed(app, activity, lang, { s, i -> item = "$s/$i" }, onBack)
}

@Composable
private fun Opened(app: App, lang: String, session: String, id: String, onEvent: (CardModel, CardEvent) -> Unit, onClose: () -> Unit) {
    val model = remember(id) { CardModel(app, lang, { p, j -> app.cloud.ask(app, p, j) }) { it } }
    DisposableEffect(id) {
        val f = app.store.item(session, id)
        if (f != null) model.show(Card(f, session, live = false))
        onDispose { model.clear() }
    }
    val card by model.card.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    ItemScreen(card, app.store.item(session, id)?.image?.let { app.store.image(session, it) }, CardUi(left = app.freeLeft(), file = { _, n -> app.store.image(session, n) })) { e ->
        if (e == CardEvent.Close) onClose() else onEvent(model, e)
    }
}

@Composable
private fun Listed(app: App, activity: Activity, lang: String, onOpen: (String, String) -> Unit, onBack: () -> Unit) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val all by app.store.all.collectAsStateWithLifecycle()
    var place by remember { mutableStateOf(app.prefs.place) }
    var exporting by remember { mutableStateOf(false) }
    val bytes by produceState(0L, all) { value = withContext(app.io) { app.store.bytesUsed() } }
    val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> place = r.values.any { it }; app.prefs.place = place }
    // صور ما حُذف تُمحى عند مغادرة السجل، بعد انتهاء فرصة التراجع
    DisposableEffect(Unit) { onDispose { app.scope.launch { withContext(app.io) { app.store.purge() } } } }
    BackHandler(onBack = onBack)
    LogScreen(all, bytes, place, { s, f -> app.store.image(s, f.image) }, snack) { e ->
        when (e) {
            LogEvent.Back -> onBack()
            is LogEvent.Open -> onOpen(e.session, e.item)
            is LogEvent.Rename -> app.store.update(e.session) { it.copy(title = e.title) }
            is LogEvent.Place -> if (!e.on) { app.prefs.place = false; place = false }
            else if (app.places.allowed) { app.prefs.place = true; place = true }
            else permit.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            is LogEvent.Delete -> {
                val gone = app.store.remove(e.ids)
                scope.launch {
                    snack.currentSnackbarData?.dismiss()
                    val n = e.ids.size
                    if (snack.showSnackbar(res.getQuantityString(R.plurals.deleted, n, "$n"), res.getString(R.string.undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) app.store.restore(gone)
                }
            }
            is LogEvent.Export -> if (!exporting) {
                exporting = true
                app.scope.launch {
                    try { share(app, activity, lang, e) } finally { exporting = false }
                }
            }
        }
    }
    if (exporting) AlertDialog({}, confirmButton = {}, text = {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(); Text(stringResource(R.string.exporting), Modifier.padding(end = 8.dp)) }
    })
}

/** يجهّز التقرير ثم يفتح قائمة المشاركة. الملخص يُطلب هنا فقط. */
private suspend fun share(app: App, activity: Activity, lang: String, e: LogEvent.Export) {
    val whole = e.session?.let(app.store::get)
    val source = app.store.all.value
    // عناصر مختارة قد تكون من جلسات مختلفة: تقرير واحد بترتيب الوقت
    val base = whole ?: source.flatMap { it.items }.filter { it.id in e.ids }.sortedBy { it.timeMs }.let { l -> Session("selection", lang = lang, startMs = l.firstOrNull()?.timeMs ?: return, items = l) }
    val home = source.flatMap { s -> s.items.map { it.id to s.id } }.toMap()
    try {
        val wrap = summaryFor(app, base)
        val ready = if (wrap == null) base else base.copy(summary = wrap.summary, notes = wrap.notes)
        if (whole != null && wrap != null) app.store.update(whole.id) { if (it.items == whole.items) it.copy(summary = wrap.summary, notes = wrap.notes) else it }
        val file = withContext(app.io) { PdfReport(activity, ready) { f, name -> app.store.image(home[f.id] ?: base.id, name) }.write() }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, titleOf(activity.resources, ready)))
        app.shared = true
    } catch (_: IOException) {
        Toast.makeText(activity, R.string.export_failed, Toast.LENGTH_LONG).show()
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(activity, R.string.export_failed, Toast.LENGTH_LONG).show()
    }
}
