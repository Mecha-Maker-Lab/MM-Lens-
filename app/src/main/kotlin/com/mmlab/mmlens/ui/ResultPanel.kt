package com.mmlab.mmlens.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Analysis
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.Provider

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

/** لوحة النتيجة من أسفل الشاشة، والكاميرا ظاهرة خلفها. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultPanel(panel: Panel, onEvent: (CameraEvent) -> Unit) {
    if (panel == Panel.None) return
    ModalBottomSheet(onDismissRequest = { onEvent(CameraEvent.ClosePanel) }, scrimColor = Ink.copy(alpha = .25f)) {
        PanelBody(panel, onEvent)
    }
}

@Composable
fun PanelBody(panel: Panel, onEvent: (CameraEvent) -> Unit) = Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 22.dp, end = 22.dp, bottom = 22.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
) {
    when (panel) {
        Panel.None -> Unit
        Panel.Working -> Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator()
            Text(stringResource(R.string.analyzing), style = MaterialTheme.typography.titleMedium)
        }
        Panel.Queued -> Text(stringResource(R.string.queued), style = MaterialTheme.typography.bodyLarge)
        is Panel.Done -> {
            var more by rememberSaveable { mutableStateOf(false) }
            AnalysisBody(panel.a, more)
            if (!more && panel.a.hasMore()) TextButton({ more = true }) { Text(stringResource(R.string.more)) }
        }
        is Panel.Failed -> {
            Text(stringResource(failureText(panel.why)), style = MaterialTheme.typography.bodyLarge)
            when (panel.why) {
                Failure.NEEDS_KEY, Failure.BAD_KEY, Failure.NEEDS_MODEL, Failure.BUSY -> Wide(R.string.open_settings) { onEvent(CameraEvent.Settings) }
                Failure.NEEDS_SIGN_IN -> Wide(R.string.sign_in) { onEvent(CameraEvent.SignIn) }
                Failure.QUOTA -> Wide(R.string.watch_ad) { onEvent(CameraEvent.Reward) }
                else -> Unit
            }
        }
        is Panel.Consent -> {
            val uri = LocalUriHandler.current
            Text(stringResource(R.string.consent_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.consent_body, if (panel.provider == Provider.MMLENS) stringResource(R.string.consent_server) else panel.provider.title), style = MaterialTheme.typography.bodyLarge)
            if (panel.provider.policyUrl.isNotBlank()) TextButton({ uri.openUri(panel.provider.policyUrl) }) { Text(stringResource(R.string.consent_policy)) }
            Wide(R.string.consent_agree) { onEvent(CameraEvent.Agree) }
            TextButton({ onEvent(CameraEvent.ClosePanel) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
fun Wide(text: Int, enabled: Boolean = true, onClick: () -> Unit) = Button(onClick, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled) { Text(stringResource(text)) }

private fun Analysis.hasMore() = (details.isNotBlank() && details != summary) || items.isNotEmpty() || texts.isNotEmpty() || notes.isNotEmpty()

/** نص قد يكون بأي لغة: يتبع اتجاه أول حرف فيه. */
private val anyDir = TextStyle(textDirection = TextDirection.Content)

/** نتيجة التحليل: المختصر ودرجة الثقة والتنبيه دائمًا، والتفاصيل عند [full]. تُستخدم في اللوحة والتقرير. */
@Composable
fun AnalysisBody(a: Analysis, full: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val type = MaterialTheme.typography
    if (a.title.isNotBlank()) Text(a.title, style = type.titleLarge)
    Text(a.summary, style = type.bodyLarge)
    if (a.caution.isNotBlank()) Text("${stringResource(R.string.caution)}: ${a.caution}", color = MaterialTheme.colorScheme.error, style = type.bodyLarge, fontWeight = FontWeight.SemiBold)
    a.confidence?.let {
        Text(stringResource(if (it < 60) R.string.confidence_low else R.string.confidence, it), color = MaterialTheme.colorScheme.onSurfaceVariant, style = type.bodyMedium)
    }
    if (!full) return@Column
    if (a.details.isNotBlank() && a.details != a.summary) Text(a.details, style = type.bodyMedium)
    if (a.items.isNotEmpty()) {
        Text(stringResource(R.string.data), style = type.titleMedium)
        a.items.forEach {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(it.name, Modifier.weight(1f), style = type.bodyMedium.merge(anyDir))
                if (it.value.isNotBlank()) Text(it.value, Modifier.weight(1f), style = type.bodyMedium.merge(anyDir), fontWeight = FontWeight.SemiBold)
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
