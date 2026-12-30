package dev.serika.toka.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.serika.toka.R
import dev.serika.toka.data.ApiException
import dev.serika.toka.data.friendly
import dev.serika.toka.ui.Btn
import dev.serika.toka.ui.C
import dev.serika.toka.ui.Field
import dev.serika.toka.ui.LocalNav
import dev.serika.toka.ui.LocalStore
import dev.serika.toka.ui.Look
import dev.serika.toka.ui.T
import dev.serika.toka.ui.tap
import kotlinx.coroutines.launch

@Composable
fun SignInScreen() {
    val store = LocalStore.current
    val nav = LocalNav.current
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var needsCode by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = email.isNotBlank() && password.isNotEmpty() && (!needsCode || code.length >= 6)

    fun submit() {
        if (!ready || busy) return
        busy = true
        error = null
        // The store's scope: signing in replaces this screen before it returns.
        store.scope.launch {
            try {
                store.signIn(email, password, code)
            } catch (e: Exception) {
                if (e is ApiException && e.code == "TWO_FACTOR_REQUIRED") needsCode = true else error = e.friendly()
            } finally {
                busy = false
            }
        }
    }

    BackHandler(store.guest) { store.asking = false }
    Box(Modifier.fillMaxSize().background(C.bg).systemBarsPadding().imePadding(), Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 26.dp, vertical = 32.dp), Arrangement.Center) {
            Image(painterResource(R.drawable.logo), null, Modifier.size(58.dp))
            Text("Say what’s on\nyour mind.", Modifier.padding(top = 26.dp), style = T.big.copy(fontSize = T.big.fontSize * 1.25f, lineHeight = T.big.lineHeight * 1.2f))
            Text("Sign in with your Serika account.", Modifier.padding(top = 10.dp, bottom = 30.dp), style = T.body, color = C.muted)
            if (!needsCode) {
                Field(
                    email, { email = it }, "Email", Modifier.semantics { contentType = ContentType.Username + ContentType.EmailAddress },
                    options = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                )
                Spacer(Modifier.height(12.dp))
                Field(
                    password, { password = it }, "Password", Modifier.semantics { contentType = ContentType.Password },
                    options = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go), actions = KeyboardActions(onGo = { submit() }),
                    transformation = PasswordVisualTransformation(),
                )
            } else {
                Text("Enter the code from your authenticator app.", Modifier.padding(bottom = 12.dp), style = T.body)
                Field(
                    code, { code = it.filter(Char::isLetterOrDigit).take(12) }, "6-digit code", Modifier.semantics { contentType = ContentType.SmsOtpCode },
                    options = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go), actions = KeyboardActions(onGo = { submit() }),
                )
            }
            if (error != null) Text(error!!, Modifier.padding(top = 14.dp), style = T.body, color = C.danger)
            Spacer(Modifier.height(22.dp))
            Text("By signing in you agree to Toka’s terms and privacy policy.", Modifier.tap { nav.web("${dev.serika.toka.BuildConfig.BASE_URL}/terms") }.padding(bottom = 14.dp), style = T.small)
            Btn(if (needsCode) "Verify" else "Sign in", Modifier.fillMaxWidth(), enabled = ready, busy = busy, tall = true) { submit() }
            Spacer(Modifier.height(12.dp))
            if (needsCode) Btn("Back", Modifier.fillMaxWidth(), Look.Outline, tall = true) { needsCode = false; code = ""; error = null }
            else {
                Btn("Create a Serika account", Modifier.fillMaxWidth(), Look.Outline, tall = true) { nav.web("${store.config.accountsUrl}/register") }
                Text("Look around first", Modifier.align(Alignment.CenterHorizontally).tap { store.lookAround() }.padding(18.dp, 18.dp, 18.dp, 6.dp), style = T.button.copy(fontSize = T.body.fontSize), color = C.text)
                Text("Forgot your password?", Modifier.align(Alignment.CenterHorizontally).tap { nav.web("${store.config.accountsUrl}/forgot-password") }.padding(12.dp), style = T.body, color = C.accentBright)
            }
        }
    }
}
