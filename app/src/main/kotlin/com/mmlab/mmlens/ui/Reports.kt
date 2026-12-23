package com.mmlab.mmlens.ui

import android.graphics.BitmapFactory
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Session
import com.mmlab.mmlens.domain.Shot
import com.mmlab.mmlens.domain.ShotStatus
import com.mmlab.mmlens.report.kindName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun locale() = Locale.forLanguageTag(stringResource(R.string.lang))

/** إطار مشترك للشاشات: عنوان وزر رجوع مكتوب. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, body: @Composable (PaddingValues) -> Unit) = Scaffold(
    topBar = { TopAppBar(title = { Text(title, maxLines = 1) }, navigationIcon = { TextButton(onBack) { Text(stringResource(R.string.back)) } }, actions = { actions() }) },
    content = body,
)

@Composable
fun ReportsScreen(all: List<Session>, bytes: Long, onBack: () -> Unit, onOpen: (String) -> Unit) = Page(stringResource(R.string.reports), onBack) { pad ->
    val context = LocalContext.current
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale())
    if (all.isEmpty()) {
        Column(Modifier.padding(pad).fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center) {
            Text(stringResource(R.string.reports_empty), style = MaterialTheme.typography.bodyLarge)
        }
        return@Page
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, pad.calculateTopPadding() + 8.dp, 16.dp, pad.calculateBottomPadding() + 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(all, key = { it.id }) { s ->
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().clickable { onOpen(s.id) }.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(s.title, style = MaterialTheme.typography.titleMedium)
                    Text(date.format(Date(s.startMs)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(pluralStringResource(R.plurals.shots, s.shots.size, s.shots.size), style = MaterialTheme.typography.bodyMedium)
                        Text(pluralStringResource(R.plurals.items, s.seen.size, s.seen.size), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (s.pending) Text(stringResource(R.string.pending), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item { Text(stringResource(R.string.storage_used, Formatter.formatShortFileSize(context, bytes)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun picture(file: File): ImageBitmap? = produceState<ImageBitmap?>(null, file) {
    value = withContext(Dispatchers.IO) {
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
    }
}.value

@Composable
fun ReportScreen(
    s: Session, image: (Shot) -> File, onBack: () -> Unit, onChange: ((Session) -> Session) -> Unit, onDelete: () -> Unit, onRetry: (Shot) -> Unit, onPdf: () -> Unit,
) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val type = MaterialTheme.typography
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val date = DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT, locale())
    val time = DateFormat.getTimeInstance(DateFormat.MEDIUM, locale())
    Page("", onBack, { TextButton(onPdf) { Text(stringResource(R.string.export_pdf)) } }) { pad ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp, pad.calculateTopPadding(), 20.dp, pad.calculateBottomPadding() + 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(s.title, style = type.headlineMedium)
                Text(date.format(Date(s.startMs)), style = type.bodyMedium, color = soft)
                TextButton({ renaming = true }, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.report_edit_title)) }
            }
            if (s.summary.isBlank() && s.shots.isEmpty() && s.seen.isEmpty()) item { Text(stringResource(R.string.report_blank), style = type.bodyLarge) }
            if (s.summary.isNotBlank()) item {
                Text(stringResource(R.string.summary), style = type.titleLarge)
                Text(s.summary, style = type.bodyLarge)
            }
            if (s.shots.isNotEmpty()) item { Text(stringResource(R.string.pictures), style = type.titleLarge) }
            items(s.shots, key = { it.id }) { shot ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        picture(image(shot))?.let { Image(it, shot.result?.title, Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit) }
                        Text(time.format(Date(shot.timeMs)), style = type.bodyMedium, color = soft)
                        when {
                            shot.result != null -> AnalysisBody(shot.result!!, true)
                            shot.status == ShotStatus.PENDING -> Text(stringResource(R.string.pending), color = MaterialTheme.colorScheme.primary)
                            else -> {
                                Text(stringResource(R.string.shot_failed))
                                TextButton({ onRetry(shot) }) { Text(stringResource(R.string.retry)) }
                            }
                        }
                        TextButton({ onChange { now -> now.copy(shots = now.shots.filter { it.id != shot.id }) } }) { Text(stringResource(R.string.remove_item)) }
                    }
                }
            }
            if (s.seen.isNotEmpty()) item { Text(stringResource(R.string.data), style = type.titleLarge) }
            items(s.seen, key = { "${it.kind}${it.key}" }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(row.text, Modifier.fillMaxWidth(), style = type.bodyLarge.copy(textDirection = if (row.kind == com.mmlab.mmlens.domain.Kind.OBJECT) TextDirection.Unspecified else TextDirection.Content))
                        Text(stringResource(kindName(row.kind)), style = type.bodyMedium, color = soft)
                    }
                    if (row.count > 1) Text("×${row.count}", style = type.titleMedium)
                    TextButton({ onChange { now -> now.copy(seen = now.seen - row) } }) { Text(stringResource(R.string.delete)) }
                }
                HorizontalDivider()
            }
            val notes = s.allNotes()
            if (notes.isNotEmpty()) item { Text(stringResource(R.string.notes), style = type.titleLarge) }
            items(notes) { n ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("• $n", Modifier.weight(1f), style = type.bodyLarge)
                    TextButton({ onChange { now -> dropNote(now, n) } }) { Text(stringResource(R.string.delete)) }
                }
            }
            item { TextButton({ deleting = true }) { Text(stringResource(R.string.report_delete), color = MaterialTheme.colorScheme.error) } }
        }
    }
    if (renaming) {
        var t by rememberSaveable { mutableStateOf(s.title) }
        AlertDialog({ renaming = false }, title = { Text(stringResource(R.string.report_edit_title)) },
            text = { OutlinedTextField(t, { t = it.take(80) }) },
            confirmButton = { TextButton({ renaming = false; onChange { it.copy(title = t.trim()) } }, enabled = t.isNotBlank()) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton({ renaming = false }) { Text(stringResource(R.string.cancel)) } })
    }
    if (deleting) AlertDialog({ deleting = false }, text = { Text(stringResource(R.string.report_delete_ask)) },
        confirmButton = { TextButton({ deleting = false; onDelete() }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ deleting = false }) { Text(stringResource(R.string.cancel)) } })
}

/** الملاحظة قد تأتي من الملخص أو من لقطة؛ نحذفها من مكانها حتى لا تعود. */
fun dropNote(s: Session, n: String) = s.copy(
    notes = s.notes - n,
    shots = s.shots.map { x -> x.copy(result = x.result?.let { it.copy(notes = it.notes - n) }) },
)
