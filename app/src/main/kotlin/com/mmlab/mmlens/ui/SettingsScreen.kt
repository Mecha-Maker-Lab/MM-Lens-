package com.mmlab.mmlens.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.mmlab.mmlens.BuildConfig
import com.mmlab.mmlens.R
import com.mmlab.mmlens.domain.Failure
import com.mmlab.mmlens.domain.ModelInfo
import com.mmlab.mmlens.domain.Provider
import com.mmlab.mmlens.domain.ProviderApi
import com.mmlab.mmlens.domain.isolate

data class SettingsState(
    val provider: Provider,
    val serverReady: Boolean = false,
    val signedIn: Boolean = false,
    val hasKey: Boolean = false,
    val model: String = "",
    val models: List<ModelInfo>? = null,
    val loading: Boolean = false,
    val failure: Failure? = null,
    val adPrivacy: Boolean = false,
    /** المتبقي اليوم من التحليلات المجانية، وnull إن لم يُعرف. */
    val left: Int? = null,
    val lock: Boolean = false,
)

sealed interface SettingsEvent {
    data class Use(val p: Provider) : SettingsEvent
    data class SaveKey(val key: String) : SettingsEvent
    data object DeleteKey : SettingsEvent
    data object LoadModels : SettingsEvent
    data object CloseModels : SettingsEvent
    data class Model(val id: String) : SettingsEvent
    data object SignIn : SettingsEvent
    data object SignOut : SettingsEvent
    data class Language(val tag: String) : SettingsEvent
    data object AdPrivacy : SettingsEvent
    data class Lock(val on: Boolean) : SettingsEvent
}

@Composable
private fun Choice(title: String, note: String?, on: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(on, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(on, null)
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SettingsScreen(s: SettingsState, onBack: () -> Unit, onEvent: (SettingsEvent) -> Unit) = Page(stringResource(R.string.settings), onBack) { pad ->
    val uri = LocalUriHandler.current
    Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.model_section), style = MaterialTheme.typography.titleLarge)
        // خيار الخادم المجاني يظهر فقط عندما يكون الخادم مُعدًّا
        Provider.entries.filter { it != Provider.MMLENS || s.serverReady }.forEach { p ->
            val note = when (p) {
                Provider.MMLENS -> R.string.provider_free
                Provider.OPENROUTER -> R.string.recommended
                else -> R.string.provider_own_key
            }
            Choice(p.title, stringResource(note), p == s.provider) { onEvent(SettingsEvent.Use(p)) }
        }
        if (s.provider == Provider.MMLENS) {
            if (s.signedIn) {
                Text(stringResource(R.string.signed_in))
                Text(if (s.left == null) stringResource(R.string.left_none) else stringResource(R.string.left, "${s.left}"), style = MaterialTheme.typography.bodyLarge)
                TextButton({ onEvent(SettingsEvent.SignOut) }) { Text(stringResource(R.string.sign_out)) }
            } else {
                Wide(R.string.sign_in) { onEvent(SettingsEvent.SignIn) }
            }
        } else if (s.hasKey) {
            Text(stringResource(R.string.key_saved), style = MaterialTheme.typography.bodyLarge)
            val model = when {
                s.model == ProviderApi.OPENROUTER_FREE -> stringResource(R.string.model_auto_free)
                s.model.isBlank() -> stringResource(R.string.model_none)
                else -> s.model
            }
            Text(stringResource(R.string.model_current, isolate(model)), style = MaterialTheme.typography.bodyLarge)
            Wide(R.string.model_choose, !s.loading) { onEvent(SettingsEvent.LoadModels) }
            TextButton({ onEvent(SettingsEvent.DeleteKey) }) { Text(stringResource(R.string.key_delete), color = MaterialTheme.colorScheme.error) }
        } else {
            // المفتاح لا يُحفظ في حالة الشاشة حتى لا يُكتب على القرص دون تشفير
            var key by remember(s.provider) { mutableStateOf("") }
            TextButton({ uri.openUri(s.provider.keyUrl) }) { Text(stringResource(R.string.key_get)) }
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.key_label)) }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Wide(R.string.key_save, key.isNotBlank()) { onEvent(SettingsEvent.SaveKey(key)) }
        }
        s.failure?.let { Text(stringResource(failureText(it)), color = MaterialTheme.colorScheme.error) }

        Text(stringResource(R.string.language), Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge)
        val lang = stringResource(R.string.lang)
        LANGUAGES.forEach { (tag, name) -> Choice(name, null, tag == lang) { onEvent(SettingsEvent.Language(tag)) } }

        Text(stringResource(R.string.privacy), Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge)
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(s.lock, role = Role.Switch) { onEvent(SettingsEvent.Lock(it)) }, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lock), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(s.lock, null)
        }
        if (s.adPrivacy) TextButton({ onEvent(SettingsEvent.AdPrivacy) }) { Text(stringResource(R.string.ad_privacy)) }
        Text(stringResource(R.string.version, isolate(BuildConfig.VERSION_NAME)), Modifier.padding(top = 20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    s.models?.let { list ->
        AlertDialog({ onEvent(SettingsEvent.CloseModels) }, title = { Text(stringResource(R.string.model_choose)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    if (s.provider == Provider.OPENROUTER) item {
                        Choice(stringResource(R.string.model_auto_free), null, s.model == ProviderApi.OPENROUTER_FREE) { onEvent(SettingsEvent.Model(ProviderApi.OPENROUTER_FREE)) }
                    }
                    items(list.filter { it.id != ProviderApi.OPENROUTER_FREE }, key = { it.id }) { m ->
                        Choice(m.name, if (m.free) stringResource(R.string.model_free) else null, m.id == s.model) { onEvent(SettingsEvent.Model(m.id)) }
                    }
                }
            },
            confirmButton = { TextButton({ onEvent(SettingsEvent.CloseModels) }) { Text(stringResource(R.string.close)) } })
    }
}

/** أسماء اللغات تُكتب بلغتها دائمًا، فلا تُترجم. */
private val LANGUAGES = listOf("ar" to "العربية", "en" to "English")
