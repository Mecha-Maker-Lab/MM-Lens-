package com.mmlab.mmlens.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Finding
import com.mmlab.mmlens.domain.Kind
import com.mmlab.mmlens.domain.Lens
import com.mmlab.mmlens.domain.LogKind
import com.mmlab.mmlens.domain.LogQuery
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Status
import com.mmlab.mmlens.domain.isolate
import java.io.File
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale

sealed interface LogEvent {
    data object Back : LogEvent
    data class Open(val session: String, val item: String) : LogEvent
    data class Delete(val ids: Set<String>) : LogEvent
    /** [ids] فارغة: الجلسة كلها. */
    data class Export(val session: String?, val ids: Set<String>) : LogEvent
    data class Rename(val session: String, val title: String) : LogEvent
    data class Place(val on: Boolean) : LogEvent
}

private fun filterName(k: LogKind) = when (k) {
    LogKind.ALL -> R.string.f_all
    LogKind.OBJECTS -> R.string.f_objects
    LogKind.TEXTS -> R.string.f_texts
    LogKind.MEASURES -> R.string.f_measures
    LogKind.DEFECTS -> R.string.f_defects
}

private fun kindIcon(f: Finding) = when {
    f.lens == Lens.COUNT -> R.drawable.ic_lens_count
    f.measures.isNotEmpty() -> R.drawable.ic_measure
    f.check != null -> R.drawable.ic_lens_inspect
    f.kind == Kind.OBJECT || f.kind == Kind.DIAGRAM -> R.drawable.ic_lens_general
    else -> R.drawable.ic_lens_text
}

@Composable
private fun dayName(d: LocalDate, today: LocalDate, lang: String) = when (d) {
    today -> stringResource(R.string.today)
    today.minusDays(1) -> stringResource(R.string.yesterday)
    else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(dates(lang)).format(d)
}

/** السجل: أيام، وفيها جلسات، وفيها عناصر. البحث والفلترة على الجهاز. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LogScreen(all: List<Session>, bytes: Long, place: Boolean, image: (String, Finding) -> File, snack: SnackbarHostState? = null, nowMs: Long = System.currentTimeMillis(), onEvent: (LogEvent) -> Unit) {
    val lang = stringResource(R.string.lang)
    val zone = ZoneId.systemDefault()
    val type = MaterialTheme.typography
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    var text by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(LogKind.ALL) }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val query = remember(text, nowMs / 3_600_000) { LogQuery.parse(text, nowMs, zone) }
    val shown = remember(all, query, kind) {
        all.map { s -> s to s.items.filter { kind.has(it) && query.matches(it) }.sortedByDescending { it.timeMs } }.filter { it.second.isNotEmpty() }.sortedByDescending { it.first.startMs }
    }
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    // عنصر حُذف أو اختفى لا يبقى محددًا
    val chosen = picked.filter { id -> all.any { s -> s.items.any { it.id == id } } }.toSet()
    fun toggle(id: String) { picked = if (id in chosen) picked - id else (chosen + id).toList() }
    val time = remember(lang) { DateFormat.getTimeInstance(DateFormat.SHORT, dates(lang)) }
    val res = LocalResources.current

    androidx.activity.compose.BackHandler(chosen.isNotEmpty()) { picked = emptyList() }
    Page(
        if (chosen.isEmpty()) stringResource(R.string.log) else pluralStringResource(R.plurals.items, chosen.size, "${chosen.size}"),
        { if (chosen.isEmpty()) onEvent(LogEvent.Back) else picked = emptyList() },
        actions = {
            if (chosen.isEmpty()) IconAct(R.drawable.ic_place, if (place) R.string.place_off else R.string.place_on, tint = if (place) MaterialTheme.colorScheme.primary else soft) { if (place) onEvent(LogEvent.Place(false)) else asking = true }
            else {
                IconAct(R.drawable.ic_export, R.string.export_pdf) { onEvent(LogEvent.Export(null, chosen)); picked = emptyList() }
                IconAct(R.drawable.ic_delete, R.string.delete) { onEvent(LogEvent.Delete(chosen)); picked = emptyList() }
            }
        },
        snack = snack,
    ) { pad ->
        if (all.none { it.items.isNotEmpty() }) {
            Box(Modifier.padding(pad).fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) { Text(stringResource(R.string.log_empty), style = type.bodyLarge) }
            return@Page
        }
        Column(Modifier.padding(top = pad.calculateTopPadding()).fillMaxSize()) {
            OutlinedTextField(
                text, { text = it.take(120) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, shape = RoundedCornerShape(24.dp),
                placeholder = { Text(stringResource(R.string.log_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(22.dp)) },
                trailingIcon = if (text.isEmpty()) null else ({ IconAct(R.drawable.ic_close, R.string.close, size = 20.dp) { text = "" } }),
            )
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LogKind.entries.forEach { k -> Pill(stringResource(filterName(k)), on = k == kind) { kind = k } }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 16.dp)) {
                if (shown.isEmpty()) item { Text(stringResource(R.string.log_nothing), Modifier.padding(28.dp), style = type.bodyLarge) }
                var day: LocalDate? = null
                for ((s, found) in shown) {
                    val d = Instant.ofEpochMilli(s.startMs).atZone(zone).toLocalDate()
                    if (d != day) { day = d; item("day$d") { Text(dayName(d, today, lang), Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 2.dp), style = type.titleLarge) } }
                    item(s.id) {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.title_edit)) { renaming = s.id }.heightIn(min = 48.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.Center) {
                                Text(titleOf(res, s), style = type.titleMedium.merge(anyDir), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(time.format(Date(s.startMs)), style = type.bodyMedium, color = soft)
                            }
                            IconAct(R.drawable.ic_export, R.string.export_pdf, tint = MaterialTheme.colorScheme.primary) { onEvent(LogEvent.Export(s.id, emptySet())) }
                        }
                    }
                    items(found, key = { it.id }) { f ->
                        Swipe({ onEvent(LogEvent.Delete(setOf(f.id))) }) {
                            val on = f.id in chosen
                            Row(
                                Modifier.fillMaxWidth().background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
                                    .combinedClickable(role = Role.Button, onLongClick = { toggle(f.id) }) { if (chosen.isEmpty()) onEvent(LogEvent.Open(s.id, f.id)) else toggle(f.id) }
                                    .semantics { selected = on }.padding(horizontal = 20.dp, vertical = 7.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                                    picture(f.image.takeIf { it.isNotEmpty() }?.let { image(s.id, f) }, 8)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                                    if (on) Box(Modifier.fillMaxSize().background(Violet.copy(alpha = .75f)), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_check), null, tint = OnViolet) }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(itemName(f) + (f.total?.let { " ×$it" } ?: ""), style = type.bodyLarge.merge(anyDir), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val state = when (f.status) { Status.PENDING -> stringResource(R.string.pending); Status.FAILED -> stringResource(R.string.shot_failed); else -> null }
                                    Text(listOfNotNull(time.format(Date(f.timeMs)), f.place.ifBlank { null }, state).joinToString(" · "), style = type.bodyMedium, color = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(painterResource(kindIcon(f)), stringResource(kindName(f.kind)), Modifier.size(20.dp), tint = soft)
                            }
                        }
                    }
                }
                item("bytes") { Text(stringResource(R.string.storage_used, isolate(String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0))), Modifier.padding(20.dp), style = type.bodyMedium, color = soft) }
            }
        }
    }
    renaming?.let { id ->
        val s = all.firstOrNull { it.id == id } ?: return@let
        var t by rememberSaveable(id) { mutableStateOf(titleOf(res, s)) }
        AlertDialog({ renaming = null }, title = { Text(stringResource(R.string.title_edit)) }, text = { OutlinedTextField(t, { t = it.take(80) }) },
            confirmButton = { TextButton({ renaming = null; onEvent(LogEvent.Rename(id, t.trim())) }, enabled = t.isNotBlank()) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton({ renaming = null }) { Text(stringResource(R.string.cancel)) } })
    }
    if (asking) AlertDialog({ asking = false }, title = { Text(stringResource(R.string.place_on)) }, text = { Text(stringResource(R.string.place_ask)) },
        confirmButton = { TextButton({ asking = false; onEvent(LogEvent.Place(true)) }) { Text(stringResource(R.string.place_allow)) } },
        dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } })
}

/** سحب العنصر يحذفه، والتراجع من الشريط السفلي. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Swipe(onDelete: () -> Unit, row: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) { if (state.currentValue != SwipeToDismissBoxValue.Settled) { onDelete(); state.snapTo(SwipeToDismissBoxValue.Settled) } }
    SwipeToDismissBox(state, backgroundContent = {
        Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            repeat(2) { Icon(painterResource(R.drawable.ic_delete), null, tint = MaterialTheme.colorScheme.onError) }
        }
    }) { row() }
}

/** عنصر من السجل: صورته وعليها العلامات، والبطاقة نفسها فوقها. */
@Composable
fun ItemScreen(card: Card?, photo: File?, ui: CardUi, onEvent: (CardEvent) -> Unit) = CardSheet(card, ui, onEvent) {
    Box(Modifier.fillMaxSize().background(Ink)) {
        val f = card?.item ?: return@Box
        picture(photo, 1)?.let { Marked(it, itemName(f), f.check?.defects.orEmpty(), f.points, Modifier.align(Alignment.TopCenter).padding(top = 48.dp, start = 12.dp, end = 12.dp)) }
    }
}
