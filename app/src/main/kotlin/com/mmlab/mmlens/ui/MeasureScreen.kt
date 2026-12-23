package com.mmlab.mmlens.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas as ABitmapCanvas
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableException
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Measure
import com.mmlab.mmlens.domain.MeasureKind
import com.mmlab.mmlens.domain.MeasureText
import com.mmlab.mmlens.domain.P3
import com.mmlab.mmlens.domain.Pt
import com.mmlab.mmlens.domain.Ruler
import com.mmlab.mmlens.domain.isolate
import com.mmlab.mmlens.measure.ArState
import com.mmlab.mmlens.measure.ArView
import com.mmlab.mmlens.measure.arSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.mmlab.mmlens.domain.Box as NBox

private enum class Way { CHECK, AR, PHOTO }

/** القياس: بالواقع المعزز إن دعمه الهاتف، وإلا من صورة فيها بطاقة أو ورقة A4. */
@Composable
fun MeasureRoute(frozen: Bitmap?, onDone: (List<Measure>, Bitmap?) -> Unit) {
    val activity = LocalActivity.current ?: return
    var way by remember { mutableStateOf(Way.CHECK) }
    var note by remember { mutableStateOf<Int?>(null) }
    var session by remember { mutableStateOf<Session?>(null) }
    var asked by remember { mutableStateOf(false) }
    BackHandler { onDone(emptyList(), null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (way == Way.CHECK) when (val r = prepare(activity, !asked)) {
            Ready.Waiting -> asked = true
            is Ready.Yes -> { session = r.session; way = Way.AR }
            is Ready.No -> { note = r.why; way = Way.PHOTO }
        }
    }
    DisposableEffect(Unit) { onDispose { session?.close() } }
    val s = session
    if (way == Way.AR && s != null) ArMeasure(s, { note = R.string.ar_failed; way = Way.PHOTO }, { way = Way.PHOTO }, onDone)
    if (way == Way.PHOTO) PhotoMeasure(frozen, note, onDone)
}

private sealed interface Ready {
    class Yes(val session: Session) : Ready
    class No(val why: Int?) : Ready
    /** فُتح متجر Play لتثبيت الخدمة. */
    data object Waiting : Ready
}

private fun prepare(activity: Activity, mayInstall: Boolean): Ready = try {
    val a = ArCoreApk.getInstance().checkAvailability(activity)
    when {
        a.isUnsupported -> Ready.No(null)
        ArCoreApk.getInstance().requestInstall(activity, mayInstall) == ArCoreApk.InstallStatus.INSTALL_REQUESTED -> Ready.Waiting
        else -> Ready.Yes(arSession(activity))
    }
} catch (_: com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException) {
    Ready.No(R.string.ar_need)
} catch (_: com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException) {
    Ready.No(null)
} catch (_: UnavailableException) {
    Ready.No(R.string.ar_failed)
}

@Composable
private fun ArMeasure(session: Session, onBroken: () -> Unit, onPhoto: () -> Unit, onDone: (List<Measure>, Bitmap?) -> Unit) {
    val context = LocalContext.current
    val lang = stringResource(R.string.lang)
    var state by remember { mutableStateOf(ArState()) }
    var kind by remember { mutableStateOf(MeasureKind.LENGTH) }
    val view = remember { ArView(context, session, { state = it }, onBroken) }
    // يبدأ التتبع ويتوقف مع الشاشة؛ الترتيب مهم: الجلسة قبل العرض عند البدء وبعده عند التوقف
    val scope = rememberCoroutineScope()
    val opening = remember { arrayOfNulls<Job>(1) }
    fun stop() { opening[0]?.cancel(); view.onPause(); session.pause() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // شاشة الكاميرا السابقة قد تحتاج لحظة حتى تترك العدسة، فنعيد المحاولة قبل الانتقال للبديل
        opening[0] = scope.launch {
            repeat(8) { try { session.resume(); view.onResume(); return@launch } catch (_: CameraNotAvailableException) { delay(250) } }
            onBroken()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { stop() }
    DisposableEffect(Unit) { onDispose { stop() } }
    val live = measure(kind, state, state.aim)
    var saving by remember { mutableStateOf(false) }
    fun save(m: Measure) {
        // ضغطتان سريعتان لا تحفظان القياس مرتين
        if (saving) return
        saving = true
        view.snapshot { b -> onDone(listOf(m), b?.let { stamp(it, kind, state, MeasureText.of(m, lang)) }) }
    }
    ArMeasureScreen(
        state, kind, live, { AndroidView({ view }, Modifier.fillMaxSize()) },
        onKind = { kind = it; view.reset() }, onUndo = view::undo, onPhoto = onPhoto,
        onPoint = {
            val need = if (kind == MeasureKind.ANGLE) 2 else 1
            when {
                kind == MeasureKind.DISTANCE -> live?.let(::save)
                state.points.size >= need -> live?.let { m -> view.mark(); save(m) }
                else -> view.mark()
            }
        },
        onBack = { onDone(emptyList(), null) },
    )
}

/** القياس حتى النقطة تحت العلامة، أو null إن لم تكتمل النقاط. */
private fun measure(kind: MeasureKind, s: ArState, aim: P3?): Measure? {
    if (aim == null) return null
    return when (kind) {
        MeasureKind.DISTANCE -> Ruler.distance(s.distance, s.jitter)
        MeasureKind.LENGTH -> s.points.lastOrNull()?.let { Ruler.length(it, aim, s.distance, s.jitter) }
        // الترتيب: طرف، ثم الرأس، ثم الطرف الآخر
        MeasureKind.ANGLE -> if (s.points.size < 2) null else Ruler.angle(s.points[0], s.points[1], aim, s.distance, s.jitter)
    }
}

/** واجهة القياس الحي دون عتاد، حتى تُختبر وتُصوَّر. */
@Composable
fun ArMeasureScreen(
    s: ArState, kind: MeasureKind, live: Measure?, camera: @Composable () -> Unit,
    onKind: (MeasureKind) -> Unit, onUndo: () -> Unit, onPhoto: () -> Unit, onPoint: () -> Unit, onBack: () -> Unit,
) = Box(Modifier.fillMaxSize().background(Ink)) {
    val lang = stringResource(R.string.lang)
    val m = rememberTextMeasurer(8)
    camera()
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(size.width / 2, size.height / 2)
        val marks = s.marks.map { p -> p?.let { Offset(it.x * size.width, it.y * size.height) } }
        val chain = marks + if (s.aim != null && kind != MeasureKind.DISTANCE) listOf(c) else emptyList()
        chain.zipWithNext().forEach { (a, b) -> if (a != null && b != null) drawLine(Violet, a, b, 3.dp.toPx(), StrokeCap.Round) }
        marks.forEach { if (it != null) dot(it) }
        val color = if (s.aim != null) Violet else Color.White.copy(alpha = .6f)
        drawCircle(color, 17.dp.toPx(), c, style = Stroke(2.5.dp.toPx()))
        drawCircle(color, 2.5.dp.toPx(), c)
        live?.let { label(m, MeasureText.of(it, lang), c + Offset(0f, -46.dp.toPx())) }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconAct(R.drawable.ic_back, R.string.back, Modifier.background(Ink.copy(alpha = .5f), CircleShape), Color.White, onClick = onBack)
            Pill(stringResource(R.string.ar_from_photo), onClick = onPhoto)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Hint(stringResource(when {
                !s.tracking || s.aim == null -> R.string.ar_move
                kind == MeasureKind.ANGLE && s.points.size == 1 -> R.string.ar_corner
                s.points.isEmpty() -> R.string.ar_aim
                else -> R.string.ar_next
            }))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((k, name) in listOf(MeasureKind.LENGTH to R.string.mode_length, MeasureKind.DISTANCE to R.string.mode_distance, MeasureKind.ANGLE to R.string.mode_angle)) Pill(stringResource(name), on = k == kind) { onKind(k) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onPoint, Modifier.heightIn(min = 56.dp).widthIn(min = 200.dp), enabled = s.aim != null) { Text(stringResource(if (kind == MeasureKind.DISTANCE) R.string.ar_save_distance else R.string.ar_point), style = MaterialTheme.typography.titleMedium) }
                if (s.points.isNotEmpty()) TextButton(onUndo) { Text(stringResource(R.string.ar_undo), color = Color.White) }
            }
            Text(stringResource(R.string.ar_notice), Modifier.background(Ink.copy(alpha = .5f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp), color = Color.White.copy(alpha = .8f), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, Modifier.clip(RoundedCornerShape(16.dp)).background(Ink.copy(alpha = .55f)).padding(horizontal = 14.dp, vertical = 8.dp), color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)

private fun DrawScope.label(m: TextMeasurer, text: String, at: Offset) {
    val w = m.measure(text).size.width.toFloat()
    tag(m, text, NBox(at.x - w / 2, at.y, at.x + w / 2, at.y + 1), Violet, OnViolet)
}

/** يرسم نقاط القياس وقيمته على الصورة المحفوظة. */
private fun stamp(b: Bitmap, kind: MeasureKind, s: ArState, text: String): Bitmap {
    val end = Pt(.5f, .5f)
    return stamp(b, (if (kind == MeasureKind.DISTANCE) emptyList() else s.marks.filterNotNull()) + end, text)
}

private fun stamp(b: Bitmap, points: List<Pt>, text: String): Bitmap = b.copy(Bitmap.Config.ARGB_8888, true).also { out ->
    val c = ABitmapCanvas(out)
    val u = minOf(b.width, b.height) / 100f
    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = VIOLET; strokeWidth = u * .8f }
    val at = points.map { it.x * b.width to it.y * b.height }
    at.zipWithNext().forEach { (p, q) -> c.drawLine(p.first, p.second, q.first, q.second, line) }
    at.forEach { c.drawCircle(it.first, it.second, u * 1.4f, line) }
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(28, 5, 64); textSize = u * 4.2f; isFakeBoldText = true }
    val w = ink.measureText(text)
    val x = (at.last().first - w / 2).coerceIn(u * 2, (b.width - w - u * 2).coerceAtLeast(u * 2))
    val y = (at.minOf { it.second } - u * 4).coerceAtLeast(u * 7)
    c.drawRoundRect(x - u * 1.5f, y - u * 4.4f, x + w + u * 1.5f, y + u * 1.6f, u, u, line)
    c.drawText(text, x, y, ink)
}

private const val VIOLET = 0xFFB07CFF.toInt()

/** البديل: صورة فيها العنصر وبجانبه بطاقة أو ورقة A4 معروفة الطول. */
@Composable
private fun PhotoMeasure(frozen: Bitmap?, note: Int?, onDone: (List<Measure>, Bitmap?) -> Unit) {
    var photo by remember { mutableStateOf(frozen) }
    var failed by remember { mutableStateOf(false) }
    val lang = stringResource(R.string.lang)
    val b = photo
    if (b == null) TakePhoto(note, failed, { onDone(emptyList(), null) }) { shot -> failed = shot == null; photo = shot }
    else PhotoMeasureScreen(b, note, { photo = null }, { onDone(emptyList(), null) }) { m, points -> onDone(listOf(m), stamp(b, points, MeasureText.of(m, lang))) }
}

/** نقاط اللمس الأربع على صورة ثابتة: طرفا المرجع ثم طرفا العنصر. */
@Composable
fun PhotoMeasureScreen(photo: Bitmap, note: Int?, onRetake: () -> Unit, onBack: () -> Unit, start: List<Pt> = emptyList(), onDone: (Measure, List<Pt>) -> Unit) {
    val lang = stringResource(R.string.lang)
    var ref by remember { mutableStateOf<Double?>(if (start.isEmpty()) null else Ruler.CARD) }
    var points by remember { mutableStateOf(start) }
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    val text = rememberTextMeasurer(8)
    fun px(p: Pt) = Pt(p.x * photo.width, p.y * photo.height)
    val r = ref
    val result = if (r != null && points.size == 4) Ruler.fromReference(r, px(points[0]), px(points[1]), px(points[2]), px(points[3]), maxOf(photo.width, photo.height).toFloat()) else null
    // الصورة كاملة داخل الشاشة، دون قص حتى يصل الإصبع إلى الحواف
    val k = minOf(size.width / photo.width.toFloat(), size.height / photo.height.toFloat())
    val left = (size.width - photo.width * k) / 2
    val top = (size.height - photo.height * k) / 2
    fun view(p: Pt) = Offset(left + p.x * photo.width * k, top + p.y * photo.height * k)
    Box(Modifier.fillMaxSize().background(Ink)) {
        Image(remember(photo) { photo.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        Canvas(Modifier.fillMaxSize().onSizeChanged { size = it }.pointerInput(r, photo, size) {
            detectTapGestures { t ->
                val x = (t.x - left) / (photo.width * k)
                val y = (t.y - top) / (photo.height * k)
                if (r != null && points.size < 4 && x in 0f..1f && y in 0f..1f) points = points + Pt(x, y)
            }
        }) {
            if (points.size >= 2) drawLine(Silver, view(points[0]), view(points[1]), 3.dp.toPx(), StrokeCap.Round)
            if (points.size == 4) drawLine(Violet, view(points[2]), view(points[3]), 3.dp.toPx(), StrokeCap.Round)
            points.forEach { dot(view(it)) }
            result?.let { label(text, MeasureText.of(it, lang), (view(points[2]) + view(points[3])) / 2f + Offset(0f, -14.dp.toPx())) }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth()) { IconAct(R.drawable.ic_back, R.string.back, Modifier.background(Ink.copy(alpha = .5f), CircleShape), Color.White, onClick = onBack) }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (note != null && r == null) Hint(stringResource(note))
                Hint(when {
                    r == null -> stringResource(R.string.ref_choose)
                    points.size < 2 -> stringResource(R.string.ref_step1)
                    points.size < 4 -> stringResource(R.string.ref_step2)
                    result == null -> stringResource(R.string.ref_small)
                    else -> "${stringResource(R.string.m_length)}: ${isolate(MeasureText.of(result, lang))}"
                })
                if (r == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(stringResource(R.string.ref_card)) { ref = Ruler.CARD }
                    Pill(stringResource(R.string.ref_a4)) { ref = Ruler.A4 }
                    Pill(stringResource(R.string.retake), onClick = onRetake)
                } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (result != null) Button({ onDone(result, points.drop(2)) }, Modifier.heightIn(min = 52.dp)) { Text(stringResource(R.string.ok), style = MaterialTheme.typography.titleMedium) }
                    TextButton({ if (points.isEmpty()) ref = null else points = points.dropLast(1) }) { Text(stringResource(R.string.ar_undo), color = Color.White) }
                    TextButton({ points = emptyList(); ref = null }) { Text(stringResource(R.string.retake), color = Color.White) }
                }
            }
        }
    }
}
