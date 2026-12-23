package com.mmlab.mmlens.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.Defect
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.MeasureKind
import com.mmlab.mmlens.domain.PinEvent
import com.mmlab.mmlens.domain.Pt
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Severity
import com.mmlab.mmlens.domain.isolate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.mmlab.mmlens.domain.Box as NBox

/** لغة التواريخ بأرقام 123 في اللغتين. */
fun dates(lang: String): Locale = Locale.forLanguageTag("$lang-u-nu-latn")

fun failureText(f: Failure) = when (f) {
    Failure.NO_NETWORK -> R.string.err_no_network
    Failure.NEEDS_KEY -> R.string.err_needs_key
    Failure.BAD_KEY -> R.string.err_bad_key
    Failure.NEEDS_MODEL -> R.string.err_needs_model
    Failure.NEEDS_SIGN_IN -> R.string.err_needs_sign_in
    Failure.QUOTA -> R.string.err_quota
    Failure.BUSY -> R.string.err_busy
    Failure.BAD_REPLY -> R.string.err_bad_reply
    Failure.FACE_CHECK -> R.string.err_face_check
    Failure.CAMERA -> R.string.cam_error
    Failure.SERVICE -> R.string.err_service
}

fun kindName(k: Kind) = when (k) {
    Kind.OBJECT -> R.string.k_object
    Kind.TEXT -> R.string.k_text
    Kind.CODE -> R.string.k_code
    Kind.DIAGRAM -> R.string.k_diagram
}

fun severityName(s: Severity) = when (s) {
    Severity.MINOR -> R.string.sev_minor
    Severity.MEDIUM -> R.string.sev_medium
    Severity.MAJOR -> R.string.sev_major
}

fun measureName(k: MeasureKind) = when (k) {
    MeasureKind.LENGTH -> R.string.m_length
    MeasureKind.DISTANCE -> R.string.m_distance
    MeasureKind.ANGLE -> R.string.m_angle
}

fun eventName(e: PinEvent) = when (e) {
    PinEvent.LEFT -> R.string.ev_left
    PinEvent.BACK -> R.string.ev_back
    PinEvent.MOVED -> R.string.ev_moved
    PinEvent.COLOR -> R.string.ev_color
    PinEvent.NEAR -> R.string.ev_near
}

/** مدة مثل 1:05. */
fun clock(ms: Long): String = String.format(Locale.US, "%d:%02d", ms / 60_000, ms / 1000 % 60)

fun Context.copy(text: String) {
    getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("MM Lens", text))
    // من Android 13 يؤكد النظام النسخ بنفسه
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
}

/** نص قد يكون بأي لغة: يتبع اتجاه أول حرف فيه. */
val anyDir = TextStyle(textDirection = TextDirection.Content)

@Composable
fun Wide(text: Int, enabled: Boolean = true, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled) { Text(stringResource(text)) }

/** زر أيقونة بمساحة لمس كاملة. */
@Composable
fun IconAct(icon: Int, label: Int, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 24.dp, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.size(48.dp).clip(CircleShape).clickable(enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center,
) { Icon(painterResource(icon), stringResource(label), Modifier.size(size), tint = if (enabled) tint else tint.copy(alpha = .4f)) }

/** زر صغير بأيقونة وكلمة. */
@Composable
fun Pill(text: String, icon: Int? = null, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(22.dp), color = if (on) c.primary else c.surfaceContainerHighest, contentColor = (if (on) c.onPrimary else c.onSurface).copy(alpha = if (enabled) 1f else .45f)) {
        Row(Modifier.heightIn(min = 44.dp).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(painterResource(icon), null, Modifier.size(20.dp))
            Text(text, style = MaterialTheme.typography.labelLarge.merge(anyDir))
        }
    }
}

/** اسم العنصر، أو كلمة عامة إن لم يُعرف. */
fun itemName(r: Resources, f: Finding): String = f.name.ifBlank { r.getString(if (f.key == WHOLE) R.string.item_whole else R.string.item_unknown) }

/** عنوان الجلسة: ما كتبه المستخدم، وإلا أول عنصرين وعدد الباقي. */
fun titleOf(r: Resources, s: Session): String {
    if (s.title.isNotBlank()) return s.title
    val names = s.items.map { itemName(r, it) }.distinct()
    val two = names.take(2)
    val rest = s.items.count { itemName(r, it) !in two }
    return when {
        two.isEmpty() -> r.getString(R.string.title_empty)
        rest > 0 -> r.getString(R.string.title_and, two.joinToString(if (r.getString(R.string.lang) == "ar") "، " else ", "), r.getQuantityString(R.plurals.others, rest, "$rest"))
        two.size == 2 -> r.getString(R.string.title_and, two[0], two[1])
        else -> two[0]
    }
}

/** إطار مشترك للشاشات. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, snack: SnackbarHostState? = null, body: @Composable (PaddingValues) -> Unit) = Scaffold(
    snackbarHost = { snack?.let { SnackbarHost(it) } },
    topBar = { TopAppBar(title = { Text(title, maxLines = 1) }, navigationIcon = { IconAct(R.drawable.ic_back, R.string.back, onClick = onBack) }, actions = { actions() }) },
    content = body,
)

/** صورة من القرص. [sample] تصغير القراءة حتى لا تمتلئ الذاكرة. */
@Composable
fun picture(file: File?, sample: Int = 2): ImageBitmap? = produceState<ImageBitmap?>(null, file) {
    value = file?.let { f -> withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap() } }
}.value

fun DrawScope.corners(b: NBox, c: Color, w: Float) {
    val n = minOf(b.w, b.h, 88.dp.toPx()) * .25f
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, Offset(x1, y1), Offset(x2, y2), w, StrokeCap.Round)
    line(b.l, b.t, b.l + n, b.t); line(b.l, b.t, b.l, b.t + n)
    line(b.r, b.t, b.r - n, b.t); line(b.r, b.t, b.r, b.t + n)
    line(b.l, b.b, b.l + n, b.b); line(b.l, b.b, b.l, b.b - n)
    line(b.r, b.b, b.r - n, b.b); line(b.r, b.b, b.r, b.b - n)
}

/** لوحة اسم صغيرة، فوق [b] وداخله إن لم تتسع الشاشة. [top] أعلى حد مسموح. */
fun DrawScope.tag(m: TextMeasurer, text: String, b: NBox, bg: Color, fg: Color, top: Float = 0f) {
    val t = m.measure(text, TextStyle(color = fg, fontSize = 12.sp, textDirection = TextDirection.Content), maxLines = 1)
    val pad = 6.dp.toPx()
    val h = t.size.height + 4.dp.toPx()
    val w = t.size.width + 2 * pad
    val x = b.l.coerceIn(0f, (size.width - w).coerceAtLeast(0f))
    val y = if (b.t - h - 4.dp.toPx() > top) b.t - h - 4.dp.toPx() else b.t + 6.dp.toPx()
    drawRoundRect(bg, Offset(x, y), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
    drawText(t, topLeft = Offset(x + pad, y + 2.dp.toPx()))
}

/** صورة العنصر وعليها أماكن العيوب ونقاط العد. */
@Composable
fun Marked(image: ImageBitmap, name: String, defects: List<Defect>, points: List<Pt>, modifier: Modifier = Modifier) {
    val m = rememberTextMeasurer(16)
    val levels = Severity.entries.map { stringResource(severityName(it)) }
    Box(modifier.aspectRatio(image.width / image.height.toFloat()).clip(RoundedCornerShape(12.dp))) {
        Image(image, name, Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
        Canvas(Modifier.matchParentSize()) {
            for (d in defects) d.box?.let { defect(m, NBox(it.l * size.width, it.t * size.height, it.r * size.width, it.b * size.height), levels[d.severity.ordinal]) }
            for (p in points) dot(Offset(p.x * size.width, p.y * size.height))
        }
    }
}

fun DrawScope.defect(m: TextMeasurer, b: NBox, level: String) {
    corners(b, Violet, 2.4.dp.toPx())
    tag(m, level, b, Violet, OnViolet)
}

fun DrawScope.dot(at: Offset) {
    drawCircle(Ink.copy(alpha = .55f), 7.dp.toPx(), at)
    drawCircle(Violet, 5.dp.toPx(), at)
}

/** نتيجة تحليل كاملة: المختصر والتنبيه والثقة ثم التفاصيل. الاسم يظهر في رأس البطاقة. */
@Composable
fun AnalysisBody(a: Analysis) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val type = MaterialTheme.typography
    if (a.summary.isNotBlank()) Text(a.summary, style = type.bodyLarge)
    if (a.caution.isNotBlank()) Text("${stringResource(R.string.caution)}: ${a.caution}", color = MaterialTheme.colorScheme.error, style = type.bodyLarge, fontWeight = FontWeight.SemiBold)
    a.confidence?.let {
        Text(stringResource(if (it < 60) R.string.confidence_low else R.string.confidence, isolate("$it%")), color = MaterialTheme.colorScheme.onSurfaceVariant, style = type.bodyMedium)
    }
    if (a.details.isNotBlank() && a.details != a.summary) Text(a.details, style = type.bodyMedium)
    if (a.items.isNotEmpty()) {
        Text(stringResource(R.string.data), style = type.titleMedium)
        a.items.forEach {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(it.name, Modifier.weight(1f), style = type.bodyMedium.merge(anyDir))
                if (it.value.isNotBlank()) Text(isolate(it.value), Modifier.weight(1f), style = type.bodyMedium, fontWeight = FontWeight.SemiBold)
            }
            HorizontalDivider()
        }
    }
    a.table?.let { t ->
        Text(stringResource(R.string.table), style = type.titleMedium)
        (listOf(t.columns) + t.rows).forEachIndexed { i, r ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.forEach { Text(isolate(it), Modifier.weight(1f), style = type.bodyMedium, fontWeight = if (i == 0) FontWeight.SemiBold else null) }
            }
            HorizontalDivider()
        }
    }
    if (a.texts.isNotEmpty()) {
        Text(stringResource(R.string.texts), style = type.titleMedium)
        a.texts.forEach {
            Text(it.original, Modifier.fillMaxWidth(), style = type.bodyMedium.merge(anyDir), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(it.translation, Modifier.fillMaxWidth(), style = type.bodyMedium)
        }
    }
    if (a.notes.isNotEmpty()) {
        Text(stringResource(R.string.notes), style = type.titleMedium)
        a.notes.forEach { Text("• $it", style = type.bodyMedium) }
    }
}
