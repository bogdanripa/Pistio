package app.pistio.android.ui

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.credentials.exceptions.GetCredentialCancellationException
import app.pistio.android.AppViewModel
import app.pistio.android.BuildConfig
import app.pistio.android.R
import kotlinx.coroutines.launch

/** Pistio only offers Sign in with Google. */
@Composable
fun SignInScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.drawable.pistio_logo), contentDescription = "Pistio", Modifier.height(64.dp))
            Text("Your crew, your runs, the whole mountain.", style = MaterialTheme.typography.titleMedium, color = Brand.Navy)
            Spacer(Modifier.height(24.dp))
            Text("Sign in to meet your friends on the mountain and help improve the map.",
                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            if (busy) {
                CircularProgressIndicator()
            } else {
                // Google's guidelines: white button, Google "G", "Sign in with Google".
                OutlinedButton(
                    onClick = {
                        error = null
                        busy = true
                        scope.launch {
                            vm.account.signIn(context as Activity).onFailure { e ->
                                if (e !is GetCredentialCancellationException) error = e.message
                            }
                            busy = false
                        }
                    },
                    border = BorderStroke(1.dp, Color(0xFF747775)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GoogleG()
                        Spacer(Modifier.width(10.dp))
                        Text("Sign in with Google", color = Color(0xFF1F1F1F), fontWeight = FontWeight.Medium)
                    }
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
            TextButton(onClick = { vm.account.continueAsGuest() }, enabled = !busy) {
                Text("Continue without an account", fontWeight = FontWeight.Medium)
            }
            if (BuildConfig.DEBUG && !vm.account.isConfigured) {
                Text("Google sign-in isn't configured in this build. See docs/google-sign-in.md.",
                    style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
        }
    }
}

/** The four-colour Google "G" mark, drawn so no extra asset is needed. */
@Composable
private fun GoogleG() {
    androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
        val stroke = size.minDimension * 0.22f
        val inset = stroke / 2
        val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
        val tl = androidx.compose.ui.geometry.Offset(inset, inset)
        val style = androidx.compose.ui.graphics.drawscope.Stroke(stroke)
        drawArc(Color(0xFFEA4335), -150f, 105f, false, tl, arc, style = style)   // red, top
        drawArc(Color(0xFFFBBC05), 150f, 60f, false, tl, arc, style = style)     // yellow, left
        drawArc(Color(0xFF34A853), 45f, 105f, false, tl, arc, style = style)     // green, bottom
        drawArc(Color(0xFF4285F4), -45f, 90f, false, tl, arc, style = style)     // blue, right
        drawRect(Color(0xFF4285F4), androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2 - stroke / 2),
            androidx.compose.ui.geometry.Size(size.width / 2, stroke))
    }
}
