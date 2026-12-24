package com.mmlab.mmlens.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mmlab.mmlens.App
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Defect
import com.mmlab.mmlens.domain.Detection
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.vision.LiveAnalyzer
import com.mmlab.mmlens.vision.upright
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import com.mmlab.mmlens.domain.Box as NBox

/** يربط الكاميرا بالواجهة: الإذن، ثم المعاينة والتحليل الحي والتقاط الصورة والبطاقة. */
@Composable
fun CameraRoute(model: CameraModel, ui: (Card) -> CardUi, onCard: (CardEvent) -> Unit, onLog: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val state by model.state.collectAsStateWithLifecycle()
    val card by model.cards.card.collectAsStateWithLifecycle()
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
    // الرجوع: يغلق البطاقة أو التجميد أولًا، ثم يخرج من التطبيق
    BackHandler(card != null || state.frozen != null, model::close)
    var camera by remember { mutableStateOf<Camera?>(null) }
    LaunchedEffect(camera, state.torch) { camera?.cameraControl?.enableTorch(state.torch) }
    val flash = camera?.cameraInfo?.hasFlashUnit() == true
    val open = card
    CardSheet(open, open?.let(ui) ?: CardUi(), { if (it == CardEvent.Close) model.close() else onCard(it) }) {
        CameraScreen(
            if (flash) state else state.copy(dark = false),
            onEvent = { e ->
                when (e) {
                    CameraEvent.Shutter -> model.shutter()
                    CameraEvent.Draw -> model.startDrawing()
                    CameraEvent.Log -> { model.close(); onLog() }
                    CameraEvent.Settings -> { model.close(); onSettings() }
                    CameraEvent.Torch -> model.torch(!state.torch)
                    CameraEvent.DropReference -> model.dropReference()
                    is CameraEvent.Whole -> model.whole(e.query.orEmpty())
                    is CameraEvent.Tap -> model.tap(e.x, e.y)
                    is CameraEvent.Drawn -> model.drawn(e.box)
                    is CameraEvent.Pick -> model.lens(e.lens)
                    is CameraEvent.Swipe -> model.swipe(e.next)
                    is CameraEvent.Free -> model.free(e.on)
                    is CameraEvent.Zoom -> camera?.let { c ->
                        c.cameraInfo.zoomState.value?.let { z -> c.cameraControl.setZoomRatio((z.zoomRatio * e.by).coerceIn(z.minZoomRatio, minOf(z.maxZoomRatio, 10f))) }
                    }
                }
            },
            defects = open?.let(::placed).orEmpty(),
        ) { LivePreview(model, state) { camera = it } }
    }
}

/** عيوب البطاقة بإحداثيات الصورة المجمّدة كلها بدل الجزء المقصوص. */
fun placed(c: Card): List<Defect> {
    val r = c.crop ?: NBox(0f, 0f, 1f, 1f)
    return c.item.check?.defects.orEmpty().map { d -> d.copy(box = d.box?.let { NBox(r.l + it.l * r.w, r.t + it.t * r.h, r.l + it.r * r.w, r.t + it.b * r.h) }) }
}

private fun selector(size: Size) = ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
    .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()

@Composable
private fun LivePreview(model: CameraModel, state: CameraState, onCamera: (Camera?) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val owner = LocalLifecycleOwner.current
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FILL_CENTER; keepScreenOn = true } }
    val capture = remember { ImageCapture.Builder().setResolutionSelector(selector(Size(1920, 1440))).build() }
    // أولوية أقل من الواجهة حتى تبقى المعاينة ناعمة على الهواتف البطيئة
    val thread = remember { Executors.newSingleThreadExecutor { r -> Thread(r, "live").apply { priority = Thread.MIN_PRIORITY + 1 } } }
    var live by remember { mutableStateOf<LiveAnalyzer?>(null) }
    var release by remember { mutableStateOf({}) }
    LaunchedEffect(live, state.lens, state.frozen, state.shooting) { live?.let { it.lens = state.lens; it.paused = state.frozen != null || state.shooting } }
    LaunchedEffect(owner) {
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val preview = Preview.Builder().setResolutionSelector(selector(Size(1440, 1080))).build().apply { surfaceProvider = view.surfaceProvider }
            // إطار واحد قيد التحليل، والأقدم يُهمل حتى يبقى العرض حيًا
            val frames = ImageAnalysis.Builder().setResolutionSelector(selector(Size(960, 720)))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888).build()
            thread.execute {
                val box = arrayOfNulls<LiveAnalyzer>(1)
                val a = LiveAnalyzer(app, { f -> model.onFrame(f); box[0]?.needObjects = model.needObjects }, model::liveBroken)
                box[0] = a
                live = a
                frames.setAnalyzer(thread, a)
            }
            provider.unbindAll()
            // الكاميرا مرتبطة بعمر النشاط كله، فنفصلها بأنفسنا عند مغادرة هذه الشاشة
            release = { frames.clearAnalyzer(); provider.unbind(preview, frames, capture) }
            val lens = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
            onCamera(provider.bindToLifecycle(owner, lens, preview, frames, capture))
            model.cameraFailed(false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // أخطاء الكاميرا متعددة الأنواع حسب الجهاز، وكلها تعني: لا كاميرا الآن
            model.cameraFailed(true)
        }
    }
    DisposableEffect(owner) {
        app.motion.start()
        model.eye = object : Eye {
            override suspend fun shoot() = capture.shoot() ?: live?.snapshot()
            override suspend fun look(b: Bitmap, lens: Lens): List<Detection> = withContext(Dispatchers.Default) {
                val a = live ?: return@withContext emptyList()
                val things = if (lens == Lens.TEXT) emptyList() else a.still(b)
                if (lens == Lens.COUNT || lens == Lens.INSPECT) things else things + a.readStill(b, lens == Lens.TEXT).await()
            }
        }
        val rest = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) model.rest() }
        owner.lifecycle.addObserver(rest)
        onDispose {
            owner.lifecycle.removeObserver(rest)
            model.eye = null
            model.rest()
            app.motion.stop()
            onCamera(null)
            release()
            thread.execute { live?.close() }
            thread.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** صورة كاملة الدقة، أو null إن فشلت الكاميرا أو لم ترد خلال 6 ثوانٍ، حتى لا تنتظر البطاقة بلا نهاية. */
private suspend fun ImageCapture.shoot(): Bitmap? = withTimeoutOrNull(6_000) {
    suspendCancellableCoroutine { c ->
        // فك الصورة خارج خيط الواجهة حتى لا تتجمد لحظة الالتقاط
        takePicture(Dispatchers.Default.asExecutor(), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) = image.use { val b = runCatching { it.upright() }.getOrNull(); if (c.isActive) c.resume(b) }
            override fun onError(exception: ImageCaptureException) { if (c.isActive) c.resume(null) }
        })
    }
}

/** معاينة بسيطة لالتقاط صورة القياس فيها المرجع، دون تحليل حي. */
@Composable
fun TakePhoto(note: Int?, failed: Boolean, onBack: () -> Unit, onShot: (Bitmap?) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE; scaleType = PreviewView.ScaleType.FIT_CENTER } }
    val capture = remember { ImageCapture.Builder().setResolutionSelector(selector(Size(1920, 1440))).build() }
    var release by remember { mutableStateOf({}) }
    var busy by remember { mutableStateOf(false) }
    var broken by remember { mutableStateOf(false) }
    LaunchedEffect(owner) {
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val preview = Preview.Builder().setResolutionSelector(selector(Size(1440, 1080))).build().apply { surfaceProvider = view.surfaceProvider }
            provider.unbindAll()
            release = { provider.unbind(preview, capture) }
            provider.bindToLifecycle(owner, if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            broken = true
        }
    }
    DisposableEffect(Unit) { onDispose { release() } }
    Box(Modifier.fillMaxSize().background(Ink)) {
        AndroidView({ view }, Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
            IconAct(R.drawable.ic_back, R.string.back, Modifier.align(Alignment.Start).background(Ink.copy(alpha = .5f), CircleShape), Color.White, onClick = onBack)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (note != null) Hint(stringResource(note))
                Hint(stringResource(if (failed || broken) R.string.cam_error else R.string.ref_choose))
                Shutter(false, busy, !broken) { busy = true; scope.launch { val b = capture.shoot(); busy = false; onShot(b) } }
            }
        }
    }
}
