package io.n1lex.hermes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun PortalFrame(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Portal.window)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.Center) {
            content()
        }
    }
}

@Composable
private fun Wordmark() {
    Text("Hermes", fontFamily = Portal.display, fontSize = 40.sp, lineHeight = 48.sp, color = Portal.ink(.9f))
    Text("// NOUS RESEARCH", fontFamily = Portal.mono, fontSize = 11.sp, color = Portal.ink(.4f))
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(3.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Portal.blue, contentColor = androidx.compose.ui.graphics.Color.White),
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
    ) { Text(text, fontFamily = Portal.sans, fontSize = 15.sp) }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(3.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Portal.ink(.85f)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
    ) { Text(text, fontFamily = Portal.sans, fontSize = 15.sp) }
}

@Composable
fun LoadingScreen(label: String) {
    PortalFrame {
        Wordmark()
        Spacer(Modifier.height(32.dp))
        CircularProgressIndicator(color = Portal.blueInkDark, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(12.dp))
        Text(label, fontFamily = Portal.mono, fontSize = 12.sp, color = Portal.ink(.6f))
    }
}

@Composable
fun ConnectScreen(initialUrl: String, error: String?, busy: Boolean, onConnect: (String) -> Unit) {
    var url by remember { mutableStateOf(initialUrl) }
    PortalFrame {
        Wordmark()
        Spacer(Modifier.height(40.dp))
        Text("Адрес машины", fontFamily = Portal.sans, fontSize = 14.sp, color = Portal.ink(.8f))
        Text(
            "HTTPS-адрес Hermes Webapp (hermes webapp, v1.0.0+)",
            fontFamily = Portal.mono, fontSize = 11.sp, color = Portal.ink(.5f),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            singleLine = true,
            enabled = !busy,
            placeholder = { Text("https://hermes.example.com") },
            textStyle = TextStyle(fontFamily = Portal.mono, fontSize = 16.sp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onConnect(url) }),
            shape = RoundedCornerShape(3.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Portal.blueInkDark,
                unfocusedBorderColor = Portal.ink(.14f),
                cursorColor = Portal.blueInkDark,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            Text(error, fontFamily = Portal.sans, fontSize = 13.sp, color = Portal.danger)
        }
        Spacer(Modifier.height(20.dp))
        PrimaryButton(if (busy) "Проверяю…" else "Подключиться", enabled = !busy) { onConnect(url) }
    }
}

@Composable
fun ErrorScreen(title: String, message: String, onRetry: () -> Unit, onChangeMachine: () -> Unit) {
    PortalFrame {
        Wordmark()
        Spacer(Modifier.height(40.dp))
        Text(title, fontFamily = Portal.display, fontSize = 24.sp, color = Portal.ink(.9f))
        Spacer(Modifier.height(8.dp))
        Text(message, fontFamily = Portal.sans, fontSize = 14.sp, lineHeight = 20.sp, color = Portal.ink(.7f))
        Spacer(Modifier.height(24.dp))
        PrimaryButton("Повторить", onClick = onRetry)
        Spacer(Modifier.height(10.dp))
        SecondaryButton("Сменить машину", onClick = onChangeMachine)
    }
}
