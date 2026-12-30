package de.spule.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mozilla.components.concept.storage.Login
import mozilla.components.feature.prompts.concept.AutocompletePrompt
import mozilla.components.feature.prompts.concept.SelectablePromptView

/** Zugangsdaten, die zur Seite passen. Mozillas PromptFeature steuert, wann sie erscheinen. */
class LoginSuggestions : AutocompletePrompt<Login> {
    var logins by mutableStateOf<List<Login>>(emptyList())
        private set
    var visible by mutableStateOf(false)
        private set
    override var selectablePromptListener: SelectablePromptView.Listener<Login>? = null
    override val isPromptDisplayed get() = visible
    override fun populate(options: List<Login>) { logins = options }
    override fun showPrompt() { visible = true }
    override fun hidePrompt() { visible = false; logins = emptyList() }
}

@Composable
fun LoginBar(s: LoginSuggestions) {
    if (!s.visible || s.logins.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).heightIn(max = 190.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Gespeichertes Passwort verwenden", Modifier.weight(1f).padding(start = 20.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            TextButton({ s.selectablePromptListener?.onManageOptions() }) { Text("Verwalten") }
        }
        s.logins.forEach { l -> Entry(l.username.ifBlank { "Ohne Benutzername" }, hostOf(l.origin), R.drawable.ic_key) { s.selectablePromptListener?.onOptionSelect(l) } }
    }
}
