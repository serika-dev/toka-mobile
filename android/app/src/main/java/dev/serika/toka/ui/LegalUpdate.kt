package dev.serika.toka.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.serika.toka.BuildConfig
import dev.serika.toka.data.LegalUpdate
import dev.serika.toka.data.friendly
import kotlinx.coroutines.launch

/** New terms or a new privacy policy: nothing else until they're confirmed, or the person signs out. */
@Composable
fun LegalUpdateDialog(update: LegalUpdate) {
    val store = LocalStore.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var busy by remember(update.version) { mutableStateOf(false) }
    var problem by remember(update.version) { mutableStateOf<String?>(null) }
    Dialog({}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(18.dp), Alignment.Center) {
            Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(C.panel).padding(24.dp)) {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text("We updated our terms and privacy policy", Modifier.semantics { heading() }, style = T.title)
                    Text("Please have a look and confirm to keep using Toka.", Modifier.padding(top = 8.dp), style = T.body, color = C.muted)
                    if (update.changes.isNotEmpty()) Text("What’s new", Modifier.padding(top = 16.dp), style = T.name)
                    for (change in update.changes) Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
                        Text("•", style = T.body, color = C.accentBright)
                        Text(change, style = T.body, color = C.muted)
                    }
                    Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(20.dp)) {
                        for ((label, page) in listOf("Terms of service" to "/terms", "Privacy policy" to "/privacy")) {
                            Text(label, Modifier.tap { nav.web(BuildConfig.BASE_URL + page) }.padding(vertical = 10.dp), style = T.button, color = C.accentBright)
                        }
                    }
                }
                Text("By continuing you agree to the terms and confirm that you’ve seen the privacy policy.", Modifier.padding(bottom = 12.dp), style = T.small, color = C.faint)
                problem?.let { Text(it, Modifier.padding(bottom = 12.dp), style = T.small, color = Color(0xFFFF8A8A)) }
                Btn("Agree and continue", Modifier.fillMaxWidth(), enabled = !busy, busy = busy, tall = true) {
                    busy = true
                    problem = null
                    scope.launch {
                        runCatching { store.confirmLegal(update) }.onFailure { problem = it.friendly() }
                        busy = false
                    }
                }
                Btn("Sign out", Modifier.fillMaxWidth().padding(top = 8.dp), Look.Outline, enabled = !busy, tall = true) { store.scope.launch { store.signOut() } }
            }
        }
    }
}
