package com.mmlab.mmlens.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Defect
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Labels
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.ViewMap
import com.mmlab.mmlens.domain.isolate
import kotlin.math.abs
import com.mmlab.mmlens.domain.Box as NBox

sealed interface CameraEvent {
    data object Shutter : CameraEvent
    data object Draw : CameraEvent
    data object Log : CameraEvent
    data object Settings : CameraEvent
    data object Torch : CameraEvent
    data object DropReference : CameraEvent
    /** null: فحص الصورة المجمّدة كلها. */
    data class Whole(val query: String?) : CameraEvent
    data class Tap(val x: Float, val y: Float) : CameraEvent
    data class Drawn(val box: NBox) : CameraEvent
    data class Pick(val lens: Lens) : CameraEvent
    data class Swipe(val next: Boolean) : CameraEvent
    data class Free(val on: Boolean) : CameraEvent
    /** تكبير البث الحي بعامل نسبي. */
    data class Zoom(val by: Float) : CameraEvent
}

fun lensName(l: Lens) = when (l) {
    Lens.GENERAL -> R.string.lens_general
    Lens.INSPECT -> R.string.lens_inspect
    Lens.TEXT -> R.string.lens_text
    Lens.COUNT -> R.string.lens_count
}

private fun lensIcon(l: Lens) = when (l) {
    Lens.GENERAL -> R.drawable.ic_lens_general
    Lens.INSPECT -> R.drawable.ic_lens_inspect
    Lens.TEXT -> R.drawable.ic_lens_text
    Lens.COUNT -> R.drawable.ic_lens_count
}

@Composable
fun PermissionScreen(refused: Boolean, onAsk: () -> Unit) = Column(
    Modifier.fillMaxSize().background(Ink).safeDrawingPadding().padding(28.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
) {
    Image(painterResource(R.drawable.logo), null, Modifier.size(132.dp).clip(RoundedCornerShape(30.dp)))
    Text(stringResource(R.string.cam_need), color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    Button(onAsk, Modifier.heightIn(min = 52.dp)) { Text(stringResource(if (refused) R.string.cam_settings else R.string.cam_allow)) }
}

/** شاشة الكاميرا دون اعتماد على العتاد، حتى تُختبر وتُصوَّر. [defects] عيوب البطاقة المفتوحة على الصورة المجمّدة. */
@Composable
fun CameraScreen(state: CameraState, onEvent: (CameraEvent) -> Unit, defects: List<Defect> = emptyList(), preview: @Composable () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val lang = stringResource(R.string.lang)
    Box(Modifier.fillMaxSize().background(Ink)) {
        preview()
        Picture(state, lang, defects, onEvent)
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.align(Alignment.TopStart).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if ((state.dark || state.torch) && state.frozen == null) Glass(R.drawable.ic_torch, if (state.torch) R.string.torch_off else R.string.torch_on, state.torch) { onEvent(CameraEvent.Torch) }
            }
            state.reference?.let { r ->
                Box(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                    Image(r.image.asImageBitmap(), stringResource(R.string.ref_ready, itemOr(r.name)), Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).border(1.5.dp, Violet, RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    Box(Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onEvent(CameraEvent.DropReference) }, contentAlignment = Alignment.TopEnd) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.act_unref), Modifier.padding(4.dp).background(Ink.copy(alpha = .8f), CircleShape).padding(3.dp).size(16.dp), tint = Color.White)
                    }
                }
            }
            if (state.lens == Lens.COUNT && state.shown.isNotEmpty() && state.frozen == null) Text(
                "${state.shown.size}", Modifier.align(Alignment.TopCenter).padding(top = 12.dp).background(Ink.copy(alpha = .5f), RoundedCornerShape(18.dp)).padding(horizontal = 22.dp, vertical = 2.dp),
                color = Color.White, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold,
            )
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Line(state, onEvent)
                if (state.frozen == null) LensStrip(state, onEvent)
                else Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.lens == Lens.INSPECT) Pill(stringResource(R.string.act_inspect), R.drawable.ic_lens_inspect, on = true) { onEvent(CameraEvent.Whole(null)) }
                    Pill(stringResource(R.string.draw_frame), R.drawable.ic_frame, on = state.drawing) { onEvent(CameraEvent.Draw) }
                    Pill(stringResource(R.string.query), R.drawable.ic_write) { asking = true }
                }
                // في الوضع الحر لا التقاط ولا سجل: قراءة فقط
                Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp), horizontalArrangement = if (state.free) Arrangement.End else Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (!state.free) {
                        Glass(R.drawable.ic_log, R.string.log) { onEvent(CameraEvent.Log) }
                        Shutter(state.frozen != null, state.shooting, !state.failed) { onEvent(CameraEvent.Shutter) }
                    }
                    Glass(R.drawable.ic_settings, R.string.settings) { onEvent(CameraEvent.Settings) }
                }
            }
        }
    }
    if (asking) QueryDialog({ asking = false }) { asking = false; if (it.isNotBlank()) onEvent(CameraEvent.Whole(it.trim())) }
}

@Composable
private fun itemOr(name: String) = isolate(name.ifBlank { stringResource(R.string.item_unknown) })

/** سطر الشرح الوحيد: الأهم يحل محل الأقل أهمية. */
@Composable
private fun Line(s: CameraState, onEvent: (CameraEvent) -> Unit) {
    val lang = stringResource(R.string.lang)
    val text = when {
        s.failed -> stringResource(R.string.cam_error)
        s.alert != null -> stringResource(eventName(s.alert.note.event), itemOr(s.alert.target), isolate(Labels.name(s.alert.note.name, lang)))
        s.drawing -> stringResource(R.string.draw_hint)
        s.frozen != null -> stringResource(R.string.frozen_tap)
        s.reference != null -> stringResource(R.string.ref_ready, itemOr(s.reference.name))
        s.hint == Lens.TEXT -> stringResource(R.string.hint_text)
        s.hint == Lens.COUNT -> stringResource(R.string.hint_count)
        s.guide && !s.free && s.shown.isNotEmpty() -> stringResource(R.string.guide_tap)
        s.lens == Lens.INSPECT -> stringResource(R.string.inspect_hint)
        s.liveBroken -> stringResource(R.string.live_error)
        s.lens == Lens.COUNT -> if (s.line.isBlank()) stringResource(R.string.count_none) else if (s.sum > 0) stringResource(R.string.count_line, s.line, "${s.sum}") else s.line
        s.line.isNotBlank() -> s.line
        s.free -> stringResource(R.string.free_hint)
        else -> stringResource(R.string.live_none)
    }
    val hint = s.hint?.takeIf { s.frozen == null && s.alert == null && s.reference == null }
    Text(
        text, Modifier.padding(horizontal = 16.dp).widthIn(max = 560.dp).clip(RoundedCornerShape(16.dp)).background(Ink.copy(alpha = .5f))
            .then(if (hint != null) Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onEvent(CameraEvent.Pick(hint)) } else Modifier).padding(horizontal = 14.dp, vertical = 8.dp),
        color = if (s.alert != null || hint != null) Violet else Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge,
    )
}

/** العدسات: أيقونات، والمختارة وحدها باسمها. في آخرها عين الوضع الحر. */
@Composable
private fun LensStrip(s: CameraState, onEvent: (CameraEvent) -> Unit) = Row(
    Modifier.clip(RoundedCornerShape(26.dp)).background(Ink.copy(alpha = .55f)).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Lens.entries.filter { !s.free || it.free }.forEach { l ->
        val on = l == s.lens
        val name = stringResource(lensName(l))
        Row(
            Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(22.dp)).background(if (on) Violet else Color.Transparent)
                .clickable(role = Role.Tab) { onEvent(CameraEvent.Pick(l)) }.semantics { selected = on; contentDescription = name }.heightIn(min = 44.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(lensIcon(l)), null, Modifier.size(22.dp), tint = if (on) OnViolet else Color.White)
            if (on) Text(name, color = OnViolet, style = MaterialTheme.typography.labelLarge)
        }
    }
    Box(Modifier.padding(horizontal = 4.dp).size(1.dp, 22.dp).background(Color.White.copy(alpha = .3f)))
    IconAct(R.drawable.ic_free, if (s.free) R.string.free_off else R.string.free_on, tint = if (s.free) Violet else Color.White, size = 22.dp) { onEvent(CameraEvent.Free(!s.free)) }
}

@Composable
private fun Glass(icon: Int, label: Int, on: Boolean = false, onClick: () -> Unit) =
    IconAct(icon, label, Modifier.background(if (on) Violet else Ink.copy(alpha = .5f), CircleShape), if (on) OnViolet else Color.White, onClick = onClick)

/** زر الالتقاط: دائرة فضية، وبعد التجميد علامة إغلاق للعودة للبث الحي. */
@Composable
fun Shutter(frozen: Boolean, shooting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val name = stringResource(if (frozen) R.string.unfreeze else R.string.freeze)
    Box(Modifier.size(76.dp).clip(CircleShape).border(3.dp, Silver, CircleShape).clickable(enabled && !shooting, role = Role.Button, onClick = onClick).semantics { contentDescription = name }, contentAlignment = Alignment.Center) {
        when {
            shooting -> CircularProgressIndicator(Modifier.size(34.dp), color = Violet)
            frozen -> Icon(painterResource(R.drawable.ic_close), null, Modifier.size(32.dp), tint = Color.White)
            else -> Box(Modifier.size(60.dp).background(Silver, CircleShape))
        }
    }
}

@Composable
private fun QueryDialog(onClose: () -> Unit, onDone: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.query_title)) },
        text = { OutlinedTextField(text, { text = it.take(120) }, placeholder = { Text(stringResource(R.string.query_hint)) }, singleLine = true) },
        confirmButton = { TextButton({ onDone(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.act_deep)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** الصورة المجمّدة إن وُجدت، والوسوم فوقها أو فوق البث الحي، وكل اللمسات. */
@Composable
private fun Picture(state: CameraState, lang: String, defects: List<Defect>, onEvent: (CameraEvent) -> Unit) {
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    // تكبير الصورة المجمّدة؛ تكبير البث الحي تقوم به الكاميرا نفسها
    var scale by remember(state.frozen) { mutableFloatStateOf(1f) }
    var shift by remember(state.frozen) { mutableStateOf(Offset.Zero) }
    var from by remember { mutableStateOf<Offset?>(null) }
    var to by remember { mutableStateOf(Offset.Zero) }
    val now by rememberUpdatedState(state)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measurer = rememberTextMeasurer(24)
    val levels = com.mmlab.mmlens.domain.Severity.entries.map { stringResource(severityName(it)) }

    fun toImage(p: Offset) = ViewMap(now.imgW.toFloat(), now.imgH.toFloat(), size.width.toFloat(), size.height.toFloat()).toImage((p.x - shift.x) / scale, (p.y - shift.y) / scale)
    fun zoom(by: Float, center: Offset, pan: Offset) {
        val next = (scale * by).coerceIn(1f, 6f)
        val s = center + pan - (center - shift) * (next / scale)
        scale = next
        // لا تظهر حافة فارغة
        shift = Offset(s.x.coerceIn(size.width * (1 - next), 0f), s.y.coerceIn(size.height * (1 - next), 0f))
    }

    val frozen = remember(state.frozen) { state.frozen?.asImageBitmap() }
    if (frozen != null) Image(frozen, null, Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = shift.x; translationY = shift.y; transformOrigin = TransformOrigin(0f, 0f) }, contentScale = ContentScale.Crop)
    Canvas(
        Modifier.fillMaxSize().onSizeChanged { size = it }.semantics {
            contentDescription = state.shown.joinToString { it.label(lang) }
            customActions = state.shown.distinctBy { it.id }.map { d -> CustomAccessibilityAction(d.label(lang)) { onEvent(CameraEvent.Tap(d.box.cx, d.box.cy)); true } }
        }.pointerInput(state.drawing, rtl) {
            if (state.drawing) detectDragGestures(
                onDragStart = { from = it; to = it },
                onDragCancel = { from = null },
                onDragEnd = {
                    val a = from
                    from = null
                    if (a != null) {
                        val (l, t) = toImage(a)
                        val (r, b) = toImage(to)
                        val box = NBox(l, t, r, b).normalized()
                        // إطار صغير جدًا غالبًا لمسة غير مقصودة
                        if (box.w > .04f && box.h > .03f) onEvent(CameraEvent.Drawn(box))
                    }
                },
            ) { change, _ -> to = change.position }
            else awaitEachGesture {
                val down = awaitFirstDown()
                var moved = Offset.Zero
                var pinch = false
                do {
                    val e = awaitPointerEvent()
                    if (e.changes.count { it.pressed } > 1) {
                        pinch = true
                        if (now.frozen == null) onEvent(CameraEvent.Zoom(e.calculateZoom())) else zoom(e.calculateZoom(), e.calculateCentroid(), e.calculatePan())
                    } else if (!pinch) {
                        val d = e.changes.first().positionChange()
                        moved += d
                        if (now.frozen != null && scale > 1f && moved.getDistance() > viewConfiguration.touchSlop) zoom(1f, Offset.Zero, d)
                    }
                } while (e.changes.any { it.pressed })
                if (pinch) return@awaitEachGesture
                if (moved.getDistance() < viewConfiguration.touchSlop) {
                    val (x, y) = toImage(down.position)
                    if (x in 0f..1f && y in 0f..1f) onEvent(CameraEvent.Tap(x, y))
                } else if (now.frozen == null && abs(moved.x) > 60.dp.toPx() && abs(moved.x) > 2 * abs(moved.y)) {
                    onEvent(CameraEvent.Swipe(next = (moved.x < 0) != rtl))
                }
            }
        },
    ) {
        val base = ViewMap(state.imgW.toFloat(), state.imgH.toFloat(), this.size.width, this.size.height)
        fun view(b: NBox) = base.toView(b).let { NBox(it.l * scale + shift.x, it.t * scale + shift.y, it.r * scale + shift.x, it.b * scale + shift.y) }
        val top = 60.dp.toPx()
        val pin = state.pin
        val pinBox = pin?.box?.takeIf { state.frozen == null }
        for (d in state.shown) {
            val picked = state.picked?.id == d.id
            val color = if (picked) Violet else Silver
            val b = view(d.box)
            if (state.lens == Lens.COUNT) { dot(Offset((b.l + b.r) / 2, (b.t + b.b) / 2)); continue }
            if (pinBox != null && d.box.iou(pin.box) > .5f) continue
            corners(b, color, if (picked) 3.dp.toPx() else 1.8.dp.toPx())
            // عدسة النصوص: النص نفسه مقروء تحت الإطار، فلا نغطيه بلوحة
            if (state.lens != Lens.TEXT || d.kind == Kind.OBJECT) tag(measurer, d.label(lang).lineSequence().first().let { if (it.length > 26) it.take(25) + "…" else it }, b, color, if (picked) OnViolet else Ink, top)
        }
        // مكان لمسه المستخدم أو رسمه دون وسم
        state.picked?.takeIf { p -> state.shown.none { it.id == p.id } && (p.id == 0 || state.frozen != null) }?.let { corners(view(it.box), Violet, 3.dp.toPx()) }
        if (pin != null && pinBox != null) {
            pin.path.zipWithNext().forEach { (a, b) ->
                val age = ((pin.nowMs - b.ms) / 3000f).coerceIn(0f, 1f)
                val p = view(NBox(a.x, a.y, b.x, b.y))
                drawLine(Violet.copy(alpha = .8f * (1 - age)), Offset(p.l, p.t), Offset(p.r, p.b), 3.dp.toPx(), StrokeCap.Round)
            }
            val b = view(pinBox)
            corners(b, Violet, 3.dp.toPx())
            tag(measurer, clock(pin.visibleMs), b, Violet, OnViolet, top)
        }
        if (state.frozen != null) defects.forEach { d -> d.box?.let { defect(measurer, view(it), levels[d.severity.ordinal]) } }
        from?.let { corners(NBox(minOf(it.x, to.x), minOf(it.y, to.y), maxOf(it.x, to.x), maxOf(it.y, to.y)), Violet, 3.dp.toPx()) }
    }
}
