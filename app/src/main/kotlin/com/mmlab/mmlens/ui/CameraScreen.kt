package com.mmlab.mmlens.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Box as NBox
import com.mmlab.mmlens.domain.Focus
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.ViewMap
import com.mmlab.mmlens.domain.isolate
import com.mmlab.mmlens.report.kindName
import com.mmlab.mmlens.vision.LiveAnalyzer
import com.mmlab.mmlens.vision.upright
import java.util.concurrent.Executors

/** يربط الكاميرا بالواجهة: إذن الكاميرا، ثم المعاينة والتحليل الحي والتقاط الصورة. */
@Composable
fun CameraRoute(model: CameraModel, onReports: () -> Unit, onSettings: () -> Unit, onReport: (String) -> Unit, onSignIn: () -> Unit, onAd: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state by model.state.collectAsStateWithLifecycle()
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        // بعد الرفض النهائي لا يظهر طلب النظام، فنفتح الإعدادات بدلًا منه
        refused = !ok && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
    }
    if (!granted) {
        // عند العودة من إعدادات الهاتف نتحقق من الإذن من جديد
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(owner) {
            owner.lifecycle.currentStateFlow.collect {
                granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            }
        }
        PermissionScreen(refused) {
            if (refused) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            else ask.launch(Manifest.permission.CAMERA)
        }
        return
    }
    val capture = remember { ImageCapture.Builder().setResolutionSelector(selector(Size(1920, 1440))).build() }
    var failed by remember { mutableStateOf(false) }
    CameraScreen(
        state = state,
        cameraFailed = failed,
        onEvent = { e ->
            when (e) {
                CameraEvent.Analyze -> if (model.press()) capture.takePicture(
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) = image.use { model.analyze(it.upright()) }
                        override fun onError(exception: ImageCaptureException) = model.cameraFailed()
                    },
                )
                CameraEvent.Session -> if (state.sessionId == null) model.startSession() else model.endSession()?.let(onReport)
                CameraEvent.Draw -> model.startDrawing()
                CameraEvent.ClosePanel -> model.closePanel()
                CameraEvent.Agree -> model.agree()
                CameraEvent.SignIn -> onSignIn()
                CameraEvent.Reward -> onAd()
                CameraEvent.Reports -> onReports()
                CameraEvent.Settings -> { model.closePanel(); onSettings() }
                is CameraEvent.Tap -> model.tap(e.x, e.y)
                is CameraEvent.Pick -> model.focus(e.focus)
            }
        },
        preview = { LivePreview(model, capture) { failed = true } },
    )
}

private fun selector(size: Size) = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
    .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()

@Composable
private fun LivePreview(model: CameraModel, capture: ImageCapture, onFailed: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER; keepScreenOn = true } }
    val thread = remember { Executors.newSingleThreadExecutor() }
    val live = remember { arrayOfNulls<LiveAnalyzer>(1) }
    var release by remember { mutableStateOf({}) }
    LaunchedEffect(owner) {
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val preview = Preview.Builder().setResolutionSelector(selector(Size(1440, 1080))).build().apply { surfaceProvider = view.surfaceProvider }
            // إطار واحد قيد التحليل، والأقدم يُهمل حتى يبقى العرض حيًا
            val frames = ImageAnalysis.Builder().setResolutionSelector(selector(Size(960, 720)))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
            thread.execute {
                val a = LiveAnalyzer(context.applicationContext, model::onFrame, model::onLiveBroken)
                live[0] = a
                frames.setAnalyzer(thread, a)
            }
            provider.unbindAll()
            // الكاميرا مرتبطة بعمر النشاط كله، فنفصلها بأنفسنا عند مغادرة هذه الشاشة
            release = { frames.clearAnalyzer(); provider.unbind(preview, frames, capture) }
            val lens = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            provider.bindToLifecycle(owner, lens, preview, frames, capture)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // أخطاء الكاميرا متعددة الأنواع حسب الجهاز، وكلها تعني: لا كاميرا الآن
            onFailed()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            release()
            thread.execute { live[0]?.close() }
            thread.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

@Composable
fun PermissionScreen(refused: Boolean, onAsk: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Ink).safeDrawingPadding().padding(28.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
) {
    androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.logo), null, Modifier.size(132.dp).clip(RoundedCornerShape(30.dp)))
    Text(stringResource(R.string.cam_need), color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    Button(onAsk, Modifier.heightIn(min = 52.dp)) { Text(stringResource(if (refused) R.string.cam_settings else R.string.cam_allow)) }
}

sealed interface CameraEvent {
    data object Analyze : CameraEvent
    data object Session : CameraEvent
    data object Draw : CameraEvent
    data object ClosePanel : CameraEvent
    data object Agree : CameraEvent
    data object SignIn : CameraEvent
    data object Reward : CameraEvent
    data object Reports : CameraEvent
    data object Settings : CameraEvent
    data class Tap(val x: Float, val y: Float) : CameraEvent
    data class Pick(val focus: Focus) : CameraEvent
}

/** شاشة الكاميرا دون اعتماد على العتاد، حتى تُختبر وتُصوَّر. */
@Composable
fun CameraScreen(state: CameraState, cameraFailed: Boolean, onEvent: (CameraEvent) -> Unit, preview: @Composable () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val lang = stringResource(R.string.lang)
    Box(Modifier.fillMaxSize().background(Ink)) {
        preview()
        Overlay(state, lang, onEvent)
        Column(Modifier.fillMaxSize().safeDrawingPadding(), verticalArrangement = Arrangement.SpaceBetween) {
            // الأعلى: التقارير والإعدادات
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Chip(stringResource(R.string.reports), enabled = state.sessionId == null) { onEvent(CameraEvent.Reports) }
                if (state.sessionId != null) RecordingMark()
                Chip(stringResource(R.string.settings), enabled = state.sessionId == null) { onEvent(CameraEvent.Settings) }
            }
            Column(
                Modifier.fillMaxWidth().background(Ink.copy(alpha = .78f)).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // سطر الشرح البسيط
                val line = when {
                    cameraFailed -> stringResource(R.string.cam_error)
                    state.drawing -> stringResource(R.string.focus_area_hint)
                    state.liveBroken -> stringResource(R.string.live_error)
                    state.focus == Focus.Only(Kind.DIAGRAM) -> stringResource(R.string.focus_diagram_hint)
                    state.focus is Focus.Thing -> stringResource(R.string.focus_on, isolate(state.focus.target.label(lang)))
                    state.line.isNotBlank() -> state.line
                    state.focus == Focus.Only(Kind.TEXT) -> stringResource(R.string.focus_text_hint)
                    else -> stringResource(R.string.live_none)
                }
                Text(line, Modifier.fillMaxWidth().padding(horizontal = 20.dp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                FocusRow(state, onEvent) { asking = true }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val recording = state.sessionId != null
                    BigButton(stringResource(if (recording) R.string.rec_stop else R.string.rec_start), Modifier.weight(1f), Silver, Ink) { onEvent(CameraEvent.Session) }
                    BigButton(stringResource(if (state.panel == Panel.Working) R.string.analyzing else R.string.analyze), Modifier.weight(1f), Violet, Color(0xFF1C0540),
                        enabled = state.panel == Panel.None && !cameraFailed) { onEvent(CameraEvent.Analyze) }
                }
            }
        }
    }
    if (asking) QueryDialog((state.focus as? Focus.Query)?.text.orEmpty(), { asking = false }) { asking = false; onEvent(CameraEvent.Pick(if (it.isBlank()) Focus.All else Focus.Query(it.trim()))) }
    ResultPanel(state.panel, onEvent)
}

@Composable
private fun RecordingMark() = Box(Modifier.padding(top = 18.dp).size(12.dp).background(Color(0xFFFF5A52), CircleShape))

@Composable
private fun BigButton(text: String, modifier: Modifier, bg: Color, fg: Color, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.heightIn(min = 58.dp).clip(RoundedCornerShape(16.dp)).background(if (enabled) bg else bg.copy(alpha = .45f))
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
) { Text(text, color = fg, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium) }

@Composable
private fun Chip(text: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
        .background(if (selected) Violet else Ink.copy(alpha = .72f))
        .border(1.dp, if (selected) Violet else Silver.copy(alpha = .45f), RoundedCornerShape(24.dp))
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
    contentAlignment = Alignment.Center,
) { Text(text, color = (if (selected) Color(0xFF1C0540) else Color.White).copy(alpha = if (enabled) 1f else .45f), maxLines = 1, style = MaterialTheme.typography.labelLarge) }

/** اختيار التركيز: عام، فئة، إطار، أو كتابة المطلوب. لمس الشيء نفسه يكون على الصورة. */
@Composable
private fun FocusRow(state: CameraState, onEvent: (CameraEvent) -> Unit, onAsk: () -> Unit) {
    val f = state.focus
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(stringResource(R.string.focus_all), f == Focus.All && !state.drawing) { onEvent(CameraEvent.Pick(Focus.All)) }
        Chip(stringResource(R.string.focus_area), f is Focus.Area || state.drawing) { onEvent(CameraEvent.Draw) }
        Chip((f as? Focus.Query)?.text?.take(24) ?: stringResource(R.string.focus_query), f is Focus.Query, onClick = onAsk)
        Kind.entries.forEach { k -> Chip(stringResource(kindName(k)), f == Focus.Only(k)) { onEvent(CameraEvent.Pick(Focus.Only(k))) } }
    }
}

@Composable
private fun QueryDialog(start: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.query_title)) },
        text = { OutlinedTextField(text, { text = it.take(120) }, placeholder = { Text(stringResource(R.string.query_hint)) }, singleLine = true) },
        confirmButton = { TextButton({ onDone(text) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** الوسوم فوق الصورة: زوايا رفيعة واسم صغير، فضية، والمحدد بنفسجي. */
@Composable
private fun Overlay(state: CameraState, lang: String, onEvent: (CameraEvent) -> Unit) {
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    var from by remember { mutableStateOf<Offset?>(null) }
    var to by remember { mutableStateOf(Offset.Zero) }
    val measurer = rememberTextMeasurer(24)
    val map = ViewMap(state.imgW.toFloat(), state.imgH.toFloat(), size.width.toFloat(), size.height.toFloat())
    val names = state.shown.joinToString { it.label(lang) }
    Canvas(
        Modifier.fillMaxSize().onSizeChanged { size = it }.semantics { contentDescription = names }
            .pointerInput(state.drawing, size, state.imgW, state.imgH) {
                val m = ViewMap(state.imgW.toFloat(), state.imgH.toFloat(), size.width.toFloat(), size.height.toFloat())
                if (state.drawing) {
                    detectDragGestures(
                        onDragStart = { from = it; to = it },
                        onDragCancel = { from = null },
                        onDragEnd = {
                            val a = from
                            from = null
                            if (a != null) {
                                val (l, t) = m.toImage(a.x, a.y)
                                val (r, b) = m.toImage(to.x, to.y)
                                val box = NBox(l, t, r, b).normalized()
                                // إطار صغير جدًا غالبًا لمسة غير مقصودة
                                if (box.w > .04f && box.h > .03f) onEvent(CameraEvent.Pick(Focus.Area(box)))
                            }
                        },
                    ) { change, _ -> to = change.position }
                } else {
                    detectTapGestures { val (x, y) = m.toImage(it.x, it.y); onEvent(CameraEvent.Tap(x, y)) }
                }
            },
    ) {
        for (d in state.shown) {
            val picked = (state.focus as? Focus.Thing)?.target?.id == d.id
            val color = if (picked) Violet else Silver
            val b = map.toView(d.box)
            corners(b, color, if (picked) 3.dp.toPx() else 1.8.dp.toPx())
            val t = measurer.measure(
                d.label(lang).let { if (it.length > 26) it.take(25) + "…" else it },
                TextStyle(color = if (picked) Color(0xFF1C0540) else Ink, fontSize = 12.sp, textDirection = TextDirection.Content), maxLines = 1,
            )
            val padX = 6.dp.toPx()
            val h = t.size.height + 4.dp.toPx()
            val w = t.size.width + 2 * padX
            // الاسم فوق الشيء، وداخله إن لم تتسع الشاشة
            val x = b.l.coerceIn(0f, (this.size.width - w).coerceAtLeast(0f))
            val y = (if (b.t - h - 4.dp.toPx() > 100.dp.toPx()) b.t - h - 4.dp.toPx() else b.t + 6.dp.toPx())
            drawRoundRect(color, Offset(x, y), androidx.compose.ui.geometry.Size(w, h), CornerRadius(5.dp.toPx()))
            drawText(t, topLeft = Offset(x + padX, y + 2.dp.toPx()))
        }
        (state.focus as? Focus.Area)?.let { corners(map.toView(it.box), Violet, 3.dp.toPx()) }
        from?.let { corners(NBox(minOf(it.x, to.x), minOf(it.y, to.y), maxOf(it.x, to.x), maxOf(it.y, to.y)), Violet, 3.dp.toPx()) }
    }
}

private fun DrawScope.corners(b: NBox, c: Color, w: Float) {
    val n = minOf(b.w, b.h, 88.dp.toPx()) * .25f
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, Offset(x1, y1), Offset(x2, y2), w, StrokeCap.Round)
    line(b.l, b.t, b.l + n, b.t); line(b.l, b.t, b.l, b.t + n)
    line(b.r, b.t, b.r - n, b.t); line(b.r, b.t, b.r, b.t + n)
    line(b.l, b.b, b.l + n, b.b); line(b.l, b.b, b.l, b.b - n)
    line(b.r, b.b, b.r - n, b.b); line(b.r, b.b, b.r, b.b - n)
}
