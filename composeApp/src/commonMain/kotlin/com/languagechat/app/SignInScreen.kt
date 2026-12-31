package com.languagechat.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

// First screen: connect the app to your ChatGPT account.
@Composable
fun SignInScreen(
    signingIn: Boolean,
    error: String?,
    onSignIn: () -> Unit,
    onCancel: () -> Unit,
    onUseApiKey: () -> Unit
) {
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("iParley", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Sign in with your ChatGPT account to chat with your tutor. " +
                    "Messages count toward your ChatGPT plan (Plus or Pro), with no separate bill.",
                textAlign = TextAlign.Center
            )

            if (signingIn) {
                CircularProgressIndicator()
                Text(
                    if (isIos) {
                        "Finish signing in on the ChatGPT page. After you approve, the page " +
                            "closes by itself within a few seconds."
                    } else {
                        "Finish signing in in your browser. After you approve, tap \"Open iParley\" " +
                            "(or switch back to this app) and wait a few seconds."
                    },
                    textAlign = TextAlign.Center
                )
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            } else {
                Button(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                    Text("Sign in with ChatGPT")
                }
            }

            if (error != null) {
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
            }

            if (!signingIn) {
                TextButton(onClick = onUseApiKey) { Text("Use an OpenAI API key instead") }
            }
        }
    }
}
