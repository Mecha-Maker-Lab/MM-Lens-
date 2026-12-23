package com.mmlab.mmlens.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Facts
import com.mmlab.mmlens.domain.FactKind
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Labels
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.MeasureText
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.domain.isolate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import java.io.File
import java.text.DateFormat
import java.util.Date

sealed interface CardEvent {
    data class Do(val act: Act) : CardEvent
    data class Type(val text: String) : CardEvent
    data class Copy(val text: String) : CardEvent
    data class Count(val delta: Int) : CardEvent
    data class Edit(val change: (Finding) -> Finding) : CardEvent
    data object AddSum : CardEvent
    data object ResetSum : CardEvent
    data object Agree : CardEvent
    data object Dismiss : CardEvent
    data object Close : CardEvent
    data object SignIn : CardEvent
    data object Reward : CardEvent
    data object Settings : CardEvent
}

/** ما تعرفه الشاشة ولا تعرفه البطاقة. [left] المتبقي اليوم من الخادم المجاني. */
class CardUi(val pinned: Boolean = false, val isReference: Boolean = false, val left: Int? = null, val file: (Card, String) -> File? = { _, _ -> null })

private fun icon(a: Act) = when (a) {
    Act.DEEP -> R.drawable.ic_deep
    Act.INSPECT -> R.drawable.ic_lens_inspect
    Act.COUNT -> R.drawable.ic_lens_count
    Act.PIN -> R.drawable.ic_pin
    Act.UNPIN -> R.drawable.ic_unpin
    Act.COMPARE, Act.UNREF -> R.drawable.ic_compare
    Act.MEASURE -> R.drawable.ic_measure
    Act.TRANSLATE -> R.drawable.ic_translate
    Act.COPY -> R.drawable.ic_copy
    Act.OPEN -> R.drawable.ic_open
    Act.WEB -> R.drawable.ic_web
    Act.EDIT -> R.drawable.ic_edit
}

private fun word(a: Act) = when (a) {
    Act.DEEP -> R.string.act_deep
    Act.INSPECT -> R.string.act_inspect
    Act.COUNT -> R.string.act_count
    Act.PIN -> R.string.act_pin
    Act.UNPIN -> R.string.act_unpin
    Act.COMPARE -> R.string.act_compare
    Act.UNREF -> R.string.act_unref
    Act.MEASURE -> R.string.act_measure
    Act.TRANSLATE -> R.string.act_translate
    Act.COPY -> R.string.act_copy
    Act.OPEN -> R.string.act_open
    Act.WEB -> R.string.act_web
    Act.EDIT -> R.string.act_edit
}

/** البطاقة من أسفل الشاشة بربع ارتفاعها، والسحب يكشف الباقي. ما خلفها يبقى ظاهرًا وقابلًا للمس. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardSheet(card: Card?, ui: CardUi, onEvent: (CardEvent) -> Unit, content: @Composable () -> Unit) {
    val sheet = rememberStandardBottomSheetState(SheetValue.Hidden, skipHiddenState = false)
    var last by remember { mutableStateOf(card) }
    if (card != null) last = card
    val density = LocalDensity.current
    val screen = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    var head by remember { mutableIntStateOf(0) }
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // ربع الشاشة، أو ما يكفي للاسم والأزرار الثلاثة مع الخط الكبير
    val peek = maxOf(screen / 4, with(density) { head.toDp() } + HANDLE).coerceAtMost(screen / 2) + nav
    LaunchedEffect(card?.item?.id) {
        if (card == null) return@LaunchedEffect sheet.hide()
        settle { sheet.partialExpand() }
        snapshotFlow { sheet.currentValue }.first { it == SheetValue.Hidden }
        onEvent(CardEvent.Close)
    }
    var worked by remember(card?.item?.id) { mutableStateOf(false) }
    LaunchedEffect(card?.step) {
        val s = card?.step ?: return@LaunchedEffect
        // نتيجة وصلت أو سؤال ينتظر جوابًا: لا نتركهما تحت حافة الشاشة
        if (s is Step.Consent || s is Step.Failed || worked && s != Step.Working) settle { sheet.expand() }
        worked = s == Step.Working
    }
    BottomSheetScaffold(
        scaffoldState = rememberBottomSheetScaffoldState(sheet), sheetPeekHeight = peek, containerColor = Color.Transparent,
        sheetContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        sheetContent = {
            last?.let { c ->
                Column(Modifier.fillMaxWidth().heightIn(max = screen * .86f).verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 20.dp)) {
                    CardBody(c, ui, { head = it }, onEvent)
                }
            }
        },
    ) { Box(Modifier.fillMaxSize()) { content() } }
}

private val HANDLE = 52.dp

/** حركة قد يقاطعها إصبع المستخدم: المقاطعة ليست إلغاءً للشاشة. */
private suspend fun settle(move: suspend () -> Unit) = try { move() } catch (e: CancellationException) { currentCoroutineContext().ensureActive() }

/** محتوى البطاقة. [onHead] ارتفاع الجزء الظاهر قبل السحب. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardBody(card: Card, ui: CardUi, onHead: (Int) -> Unit = {}, onEvent: (CardEvent) -> Unit) {
    var editing by rememberSaveable(card.item.id) { mutableStateOf(false) }
    val item = card.item
    val lang = stringResource(R.string.lang)
    val type = MaterialTheme.typography
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val acts = card.acts(ui.pinned, ui.isReference)
    val press = { a: Act -> if (a == Act.EDIT) editing = true else onEvent(CardEvent.Do(a)) }
    fun enabled(a: Act) = when (a) {
        Act.DEEP, Act.INSPECT, Act.COUNT, Act.TRANSLATE -> !card.busy && card.ready
        Act.COMPARE, Act.MEASURE, Act.EDIT -> !card.busy && card.session != null
        else -> true
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.fillMaxWidth().onSizeChanged { onHead(it.height) }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Header(card, ui, lang, onEvent)
            if (item.lens == Lens.COUNT) CountBlock(card, onEvent)
            if (card.step !is Step.Consent) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                acts.take(3).forEachIndexed { i, a -> Action(a, i == 0, enabled(a), Modifier.weight(1f)) { press(a) } }
            }
        }
        StepBlock(card, onEvent)
        if (card.step is Step.Consent) return@Column
        if (acts.size > 3) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            acts.drop(3).forEach { a -> Pill(stringResource(word(a)), icon(a), enabled = enabled(a)) { press(a) } }
        }
        card.similarity?.let { Text(stringResource(R.string.similarity, isolate("$it%")), style = type.titleMedium) }
        item.result?.let { AnalysisBody(it) }
        // في السجل صورة العنصر ظاهرة خلف البطاقة وعليها العلامات نفسها
        if (card.live && (item.check != null || item.points.isNotEmpty())) Photo(card, ui)
        item.check?.let { a ->
            Text(stringResource(R.string.defects), style = type.titleMedium)
            if (a.defects.isEmpty()) Text(stringResource(R.string.defects_none), style = type.bodyLarge)
            a.defects.forEach { d ->
                Column {
                    Text("${d.name} · ${stringResource(severityName(d.severity))}", style = type.bodyLarge, fontWeight = FontWeight.SemiBold)
                    if (d.advice.isNotBlank()) Text(d.advice, style = type.bodyMedium, color = soft)
                }
            }
            AnalysisBody(a)
        }
        item.compare?.let { Text(stringResource(R.string.compare_title), style = type.titleMedium); AnalysisBody(it) }
        if (item.translation.isNotBlank()) {
            Text(stringResource(R.string.translation), style = type.titleMedium)
            Text(item.translation, Modifier.fillMaxWidth(), style = type.bodyLarge.merge(anyDir))
        }
        if (card.text.isNotBlank() || item.text.isNotBlank()) {
            OutlinedTextField(card.text, { onEvent(CardEvent.Type(it)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.text_found)) }, textStyle = type.bodyLarge.merge(anyDir), maxLines = 6)
            val facts = remember(card.text) { Facts.of(card.text) }
            if (facts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                facts.forEach { f -> Pill("${stringResource(factName(f.kind))}: ${isolate(f.value)}", R.drawable.ic_copy) { onEvent(CardEvent.Copy(f.value)) } }
            }
        }
        if (item.codes.isNotEmpty()) {
            Text(stringResource(R.string.codes), style = type.titleMedium)
            item.codes.forEach { Text(it, Modifier.fillMaxWidth().clickable { onEvent(CardEvent.Copy(it)) }.padding(vertical = 6.dp), style = type.bodyLarge.merge(anyDir)) }
        }
        if (item.measures.isNotEmpty()) {
            Text(stringResource(R.string.measures), style = type.titleMedium)
            item.measures.forEach { m -> Text("${stringResource(measureName(m.kind))}: ${isolate(MeasureText.of(m, lang))}", style = type.bodyLarge) }
            picture(item.measureImage.takeIf { it.isNotEmpty() }?.let { ui.file(card, it) })?.let { Marked(it, itemName(item), emptyList(), emptyList(), Modifier.fillMaxWidth()) }
            Text(stringResource(R.string.measure_note), style = type.bodyMedium, color = soft)
        }
        item.track?.let { t ->
            val time = remember(lang) { DateFormat.getTimeInstance(DateFormat.MEDIUM, dates(lang)) }
            Text(stringResource(R.string.track), style = type.titleMedium)
            Text(stringResource(R.string.track_time, isolate(clock(t.visibleMs))), style = type.bodyLarge)
            t.notes.forEach { n -> Text("${time.format(Date(n.atMs))}  ${stringResource(eventName(n.event), isolate(item.name), isolate(Labels.name(n.name, lang)))}", style = type.bodyMedium) }
        }
        if (item.note.isNotBlank()) {
            Text(stringResource(R.string.note), style = type.titleMedium)
            Text(item.note, Modifier.fillMaxWidth(), style = type.bodyLarge.merge(anyDir))
        }
    }
    if (editing) EditDialog(item, { editing = false }) { editing = false; onEvent(CardEvent.Edit(it)) }
}

private fun factName(k: FactKind) = when (k) {
    FactKind.BRAND -> R.string.fact_brand
    FactKind.MODEL -> R.string.fact_model
    FactKind.SERIAL -> R.string.fact_serial
    FactKind.VALUE -> R.string.fact_value
    FactKind.DATE -> R.string.fact_date
}

@Composable
private fun Header(card: Card, ui: CardUi, lang: String, onEvent: (CardEvent) -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    val item = card.item
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.weight(1f)) {
        Text(itemName(item), style = MaterialTheme.typography.titleLarge.merge(anyDir), maxLines = 2, overflow = TextOverflow.Ellipsis)
        val time = remember(lang) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, dates(lang)) }
        val line = listOfNotNull(
            if (card.step == Step.Reading) stringResource(R.string.reading) else null,
            item.score?.takeIf { item.result == null }?.let { if (it < 60) stringResource(R.string.percent_low, isolate("$it%")) else isolate("$it%") },
            if (!card.live) time.format(Date(item.timeMs)) else null, item.place.ifBlank { null },
            ui.left?.takeIf { it <= 3 }?.let { stringResource(R.string.left, "$it") },
        ).joinToString(" · ")
        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodyMedium, color = soft)
    }
    if (card.busy) CircularProgressIndicator(Modifier.padding(horizontal = 8.dp).size(22.dp), strokeWidth = 2.5.dp)
    IconAct(R.drawable.ic_close, R.string.close, tint = soft) { onEvent(CardEvent.Close) }
}

@Composable
fun itemName(f: Finding) = itemName(LocalResources.current, f)

@Composable
private fun Action(a: Act, main: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(modifier, RoundedCornerShape(14.dp), if (main) c.primary else c.surfaceContainerHighest, (if (main) c.onPrimary else c.onSurface).copy(alpha = if (enabled) 1f else .45f)) {
        Column(Modifier.heightIn(min = 64.dp).clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Icon(painterResource(icon(a)), null, Modifier.size(24.dp))
            Text(stringResource(word(a)), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** العدد وتصحيحه وجمعه مع لقطات أخرى. */
@Composable
private fun CountBlock(card: Card, onEvent: (CardEvent) -> Unit) {
    val n = card.item.count
    if (n == null) return Text(stringResource(R.string.count_unknown), style = MaterialTheme.typography.bodyLarge)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconAct(R.drawable.ic_minus, R.string.count_less, enabled = !card.busy) { onEvent(CardEvent.Count(-1)) }
        Text("$n", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
        IconAct(R.drawable.ic_plus, R.string.count_more, enabled = !card.busy) { onEvent(CardEvent.Count(1)) }
        Box(Modifier.weight(1f))
        Pill(stringResource(R.string.count_add), R.drawable.ic_plus, enabled = !card.busy && !card.summed) { onEvent(CardEvent.AddSum) }
    }
    if (card.item.sum > 0) Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.count_total, "${card.item.sum}"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton({ onEvent(CardEvent.ResetSum) }) { Text(stringResource(R.string.count_reset)) }
    }
}

@Composable
private fun StepBlock(card: Card, onEvent: (CardEvent) -> Unit) {
    val type = MaterialTheme.typography
    when (val s = card.step) {
        Step.Working -> Text(stringResource(R.string.working), style = type.bodyLarge)
        Step.Queued -> Text(stringResource(R.string.queued), style = type.bodyLarge)
        is Step.Failed -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(failureText(s.why)), style = type.bodyLarge)
            when (s.why) {
                Failure.NEEDS_KEY, Failure.BAD_KEY, Failure.NEEDS_MODEL, Failure.BUSY -> Wide(R.string.open_settings) { onEvent(CardEvent.Settings) }
                Failure.NEEDS_SIGN_IN -> Wide(R.string.sign_in) { onEvent(CardEvent.SignIn) }
                Failure.QUOTA -> Wide(R.string.watch_ad) { onEvent(CardEvent.Reward) }
                else -> Unit
            }
        }
        is Step.Consent -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val uri = LocalUriHandler.current
            Text(stringResource(R.string.consent_title), style = type.titleMedium)
            Text(stringResource(R.string.consent_body, if (s.provider == Provider.MMLENS) stringResource(R.string.consent_server) else isolate(s.provider.title)), style = type.bodyLarge)
            if (s.provider.policyUrl.isNotBlank()) TextButton({ uri.openUri(s.provider.policyUrl) }) { Text(stringResource(R.string.consent_policy)) }
            Wide(R.string.consent_agree) { onEvent(CardEvent.Agree) }
            TextButton({ onEvent(CardEvent.Dismiss) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
        }
        Step.Idle, Step.Reading -> when (card.item.status) {
            Status.PENDING -> Text(stringResource(R.string.pending), style = type.bodyLarge, color = MaterialTheme.colorScheme.primary)
            Status.FAILED -> Text(stringResource(R.string.shot_failed), style = type.bodyLarge)
            else -> Unit
        }
    }
}

@Composable
private fun Photo(card: Card, ui: CardUi) {
    val saved = picture(card.item.image.takeIf { it.isNotEmpty() }?.let { ui.file(card, it) }, 1)
    val image = saved ?: remember(card.jpeg) { card.jpeg?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } } ?: return
    Marked(image, itemName(card.item), card.item.check?.defects.orEmpty(), card.item.points, Modifier.fillMaxWidth())
}

/** تعديل كل ما كُتب عن العنصر. */
@Composable
private fun EditDialog(f: Finding, onClose: () -> Unit, onSave: ((Finding) -> Finding) -> Unit) {
    var name by rememberSaveable { mutableStateOf(f.name) }
    var text by rememberSaveable { mutableStateOf(f.text) }
    var summary by rememberSaveable { mutableStateOf(f.result?.summary.orEmpty()) }
    var details by rememberSaveable { mutableStateOf(f.result?.details.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(f.note) }
    @Composable fun field(value: String, label: Int, set: (String) -> Unit) =
        OutlinedTextField(value, set, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, textStyle = MaterialTheme.typography.bodyLarge.merge(anyDir), maxLines = 5)
    AlertDialog(
        onClose, title = { Text(stringResource(R.string.act_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                field(name, R.string.edit_name) { name = it.take(80) }
                if (f.text.isNotBlank()) field(text, R.string.edit_text) { text = it.take(4000) }
                if (f.result != null) { field(summary, R.string.edit_summary) { summary = it }; field(details, R.string.edit_details) { details = it } }
                field(note, R.string.note) { note = it.take(1000) }
            }
        },
        confirmButton = {
            TextButton({
                onSave { now -> now.copy(name = name.trim(), renamed = now.renamed || name.trim() != f.name, text = text, note = note.trim(), result = now.result?.copy(summary = summary.trim(), details = details.trim())) }
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
