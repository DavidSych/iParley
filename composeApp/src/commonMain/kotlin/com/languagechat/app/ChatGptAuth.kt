package com.languagechat.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// What we keep after signing in with ChatGPT (stored encrypted via SecureStore).
data class ChatGptCredentials(
    val clientId: String,
    val subject: String,
    val email: String?,
    val idToken: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMillis: Long,
    val scopes: List<String>
) {
    fun toJson(): String = JSONObject()
        .put("client_id", clientId)
        .put("subject", subject)
        .put("email", email ?: "")
        .put("id_token", idToken)
        .put("access_token", accessToken)
        .put("refresh_token", refreshToken)
        .put("expires_at_millis", expiresAtMillis)
        .put("scopes", JSONArray(scopes))
        .toString()

    companion object {
        fun fromJson(text: String): ChatGptCredentials? = try {
            val json = JSONObject(text)
            val scopes = json.optJSONArray("scopes")
            ChatGptCredentials(
                clientId = json.getString("client_id"),
                subject = json.getString("subject"),
                email = json.str("email"),
                idToken = json.getString("id_token"),
                accessToken = json.getString("access_token"),
                refreshToken = json.getString("refresh_token"),
                expiresAtMillis = json.getLong("expires_at_millis"),
                scopes = if (scopes == null) emptyList()
                else (0 until scopes.length()).map { scopes.getString(it) }
            )
        } catch (e: Exception) {
            null
        }
    }
}

// "Sign in with ChatGPT" for open-source / locally run apps, following
// https://developers.openai.com/siwc/token-sharing-open-source
//
// How it works:
// 1. The app opens OpenAI's sign-in page (on iPhone in a browser sheet inside the app).
// 2. You sign in and approve. The browser is then sent to http://127.0.0.1:1455/auth/callback,
//    which is a tiny web server this app runs on the phone for the duration of the sign-in.
// 3. The app swaps the one-time code it received for tokens and checks them.
// 4. Requests then use your ChatGPT plan instead of a paid API key.
class ChatGptAuth(private val store: SecureStore) {

    companion object {
        const val APP_NAME = "iParley"
        private const val AUTHORIZE_URL = "https://auth.openai.com/api/accounts/authorize"
        private const val TOKEN_URL = "https://auth.openai.com/api/accounts/oauth/token"
        private const val RESOURCE = "https://api.openai.com/v1"
        private const val SCOPES =
            "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
        private const val PLAN_SCOPE = "chatgpt.tokens.use.direct"
        private const val DYNAMIC_CLIENT = "dynamic_agent_client"
        private const val CALLBACK_PORT = 1455
        private const val CALLBACK_PATH = "/auth/callback"
        private const val SIGN_IN_TIMEOUT_MS = 10 * 60 * 1000L
        private const val REFRESH_MARGIN_MS = 2 * 60 * 1000L
        private const val OFFLINE_RETRY_MS = 5 * 60 * 1000L

        // Names used in SecureStore.
        private const val KEY_CREDENTIALS = "chatgpt_credentials"
        private const val KEY_CLIENT_ID = "chatgpt_client_id"
        private const val KEY_HOST_ID = "chatgpt_host_id"
    }

    // The screens watch this: null means "not signed in with ChatGPT".
    var credentials by mutableStateOf(
        store.get(KEY_CREDENTIALS)?.let { ChatGptCredentials.fromJson(it) }
    )
        private set

    private val refreshMutex = Mutex()

    // ---------- Sign in ----------

    // Runs the whole sign-in. openBrowser is called with the address to open.
    // Throws BackendException with a readable message if anything goes wrong.
    suspend fun signIn(openBrowser: (String) -> Unit) {
        val newCredentials = withContext(Dispatchers.IO) {
            try {
                runSignIn(openBrowser)
            } catch (e: AuthHttpError) {
                throw BackendException("Sign-in failed: ${e.description ?: e.error ?: "error ${e.httpCode}"}")
            } catch (e: IOException) {
                throw BackendException("Couldn't reach OpenAI. Check your internet connection.")
            } finally {
                withContext(Dispatchers.Main) { closeSignInPage() }
            }
        }
        setCredentials(newCredentials)
    }

    private suspend fun runSignIn(openBrowser: (String) -> Unit): ChatGptCredentials {
        val verifier = randomToken(32)
        val challenge = base64Url(sha256(verifier.encodeToByteArray()))
        val state = randomToken(16)
        val nonce = randomToken(16)
        val redirectUri = "http://127.0.0.1:$CALLBACK_PORT$CALLBACK_PATH"

        // First time: register this app ("dynamic" client). Later: reuse the issued client ID.
        val pendingClientId = store.get(KEY_CLIENT_ID) ?: DYNAMIC_CLIENT

        val authorizeUrl = URLBuilder(AUTHORIZE_URL).apply {
            parameters.append("client_id", pendingClientId)
            if (pendingClientId == DYNAMIC_CLIENT) parameters.append("agent_name_hint", APP_NAME)
            parameters.append("ext_agent_host_id", hostId())
            parameters.append("response_type", "code")
            parameters.append("redirect_uri", redirectUri)
            parameters.append("scope", SCOPES)
            parameters.append("resource", RESOURCE)
            parameters.append("state", state)
            parameters.append("nonce", nonce)
            parameters.append("code_challenge", challenge)
            parameters.append("code_challenge_method", "S256")
        }.buildString()

        // Start the local callback server before opening the browser.
        val selector = SelectorManager(Dispatchers.IO)
        val server = try {
            aSocket(selector).tcp().bind("127.0.0.1", CALLBACK_PORT) { reuseAddress = true }
        } catch (e: CancellationException) {
            selector.close()
            throw e
        } catch (e: Exception) {
            selector.close()
            throw BackendException(
                "Couldn't start sign-in (port $CALLBACK_PORT is busy). Close the app fully and try again."
            )
        }

        val params = try {
            withContext(Dispatchers.Main) { openBrowser(authorizeUrl) }
            waitForCallback(server)
        } finally {
            server.close()
            selector.close()
        }

        // Check the callback.
        if (params["state"] != state) throw BackendException("Sign-in failed (state mismatch). Please try again.")
        params["error"]?.let { error ->
            if (error == "access_denied") throw BackendException("Sign-in was cancelled.")
            throw BackendException("Sign-in failed: $error")
        }
        val code = params["code"] ?: throw BackendException("Sign-in failed: no code returned.")
        val returnedClientId = params["client_id"]?.takeIf { it.isNotBlank() }
        val clientId = when {
            pendingClientId == DYNAMIC_CLIENT ->
                returnedClientId ?: throw BackendException("Sign-in failed: no client ID returned.")
            returnedClientId != null && returnedClientId != pendingClientId ->
                throw BackendException("Sign-in failed (client mismatch). Please try again.")
            else -> pendingClientId
        }

        // Swap the one-time code for tokens.
        // This happens right after the browser callback, while the app is usually still in the
        // background, where Android may block internet access. So keep retrying until you're
        // back in the app and the network works again.
        val tokens = retryWhileOffline {
            postForm(
                TOKEN_URL,
                mapOf(
                    "grant_type" to "authorization_code",
                    "client_id" to clientId,
                    "code" to code,
                    "code_verifier" to verifier,
                    "redirect_uri" to redirectUri,
                    "resource" to RESOURCE
                )
            )
        }
        val idToken = tokens.str("id_token") ?: throw BackendException("Sign-in failed: no ID token.")
        val accessToken = tokens.str("access_token") ?: throw BackendException("Sign-in failed: no access token.")
        val refreshToken = tokens.str("refresh_token") ?: throw BackendException("Sign-in failed: no refresh token.")

        val claims = retryWhileOffline { IdTokenVerifier.verify(idToken, clientId, nonce) }

        val scopes = (tokens.str("scope") ?: params["scope"].orEmpty())
            .split(" ").filter { it.isNotBlank() }
        if (PLAN_SCOPE !in scopes) {
            throw BackendException(
                "ChatGPT didn't allow this app to use your plan. You need Plus or Pro, " +
                    "and you have to approve plan usage when signing in."
            )
        }

        store.put(KEY_CLIENT_ID, clientId)
        return ChatGptCredentials(
            clientId = clientId,
            subject = claims.subject,
            email = claims.email,
            idToken = idToken,
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAtMillis = nowMillis() + tokens.optLong("expires_in", 3600) * 1000,
            scopes = scopes
        )
    }

    // Runs a network step, retrying every couple of seconds while the network is unavailable
    // (e.g. Android blocking a background app), for up to a few minutes.
    private suspend fun <T> retryWhileOffline(block: suspend () -> T): T {
        val deadline = nowMillis() + OFFLINE_RETRY_MS
        while (true) {
            try {
                return block()
            } catch (e: IOException) {
                if (nowMillis() > deadline) throw e
                delay(1500)
            }
        }
    }

    // Waits until the browser is sent back to our local address, and returns its parameters.
    private suspend fun waitForCallback(server: ServerSocket): Map<String, String> {
        val params = withTimeoutOrNull(SIGN_IN_TIMEOUT_MS) {
            var result: Map<String, String>? = null
            while (result == null) {
                val socket = server.accept()
                result = try {
                    withTimeoutOrNull(5000) { handleBrowserRequest(socket) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } finally {
                    socket.close()
                }
            }
            result
        }
        return params ?: throw BackendException("Sign-in timed out. Please try again.")
    }

    // Reads one request from the browser. Returns the parameters if it's the sign-in callback.
    private suspend fun handleBrowserRequest(socket: Socket): Map<String, String>? {
        val reader = socket.openReadChannel()
        val writer = socket.openWriteChannel(autoFlush = true)
        val requestLine = reader.readUTF8Line() ?: return null
        while (true) {
            val line = reader.readUTF8Line() ?: break
            if (line.isEmpty()) break // end of the request headers
        }
        val path = requestLine.split(" ").getOrNull(1) ?: return null
        if (!path.startsWith(CALLBACK_PATH)) {
            respond(writer, "404 Not Found", "Not found")
            return null
        }

        val url = Url("http://127.0.0.1$path")
        val params = url.parameters.names().associateWith { url.parameters[it].orEmpty() }
        respond(writer, "200 OK", callbackPage(success = params["error"] == null))
        return params
    }

    private suspend fun respond(writer: ByteWriteChannel, status: String, html: String) {
        val body = html.encodeToByteArray()
        val head = "HTTP/1.1 $status\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        writer.writeStringUtf8(head)
        writer.writeFully(body)
        writer.flushAndClose()
    }

    // The page the browser shows after you approve. The button reopens the app.
    private fun callbackPage(success: Boolean): String {
        val title = if (success) "Almost done!" else "Sign-in cancelled"
        val text = if (success) "Go back to $APP_NAME to finish signing in." else "You can go back to $APP_NAME."
        return """
            <!DOCTYPE html>
            <html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>$APP_NAME</title></head>
            <body style="font-family: sans-serif; text-align: center; padding: 64px 24px;">
            <h2>$title</h2>
            <p>$text</p>
            <p><a href="iparley://signed-in"
                  style="display: inline-block; padding: 14px 28px; border-radius: 28px;
                         background: #3b5bdb; color: white; text-decoration: none;">
               Open $APP_NAME</a></p>
            </body></html>
        """.trimIndent()
    }

    // ---------- Using and refreshing the sign-in ----------

    // Returns a valid access token, refreshing it first if it's about to expire.
    suspend fun accessToken(forceRefresh: Boolean = false): String = refreshMutex.withLock {
        val current = credentials
            ?: throw BackendException("You're not signed in. Sign in with ChatGPT first.")
        if (!forceRefresh && current.expiresAtMillis - nowMillis() > REFRESH_MARGIN_MS) {
            return@withLock current.accessToken
        }

        val tokens = withContext(Dispatchers.IO) {
            try {
                postForm(
                    TOKEN_URL,
                    mapOf(
                        "grant_type" to "refresh_token",
                        "client_id" to current.clientId,
                        "refresh_token" to current.refreshToken,
                        "resource" to RESOURCE
                    )
                )
            } catch (e: AuthHttpError) {
                if (e.httpCode in 400..499) null // the sign-in is no longer valid
                else throw BackendException("Couldn't renew your ChatGPT sign-in. Try again in a moment.")
            } catch (e: IOException) {
                throw BackendException("Couldn't reach OpenAI. Check your internet connection.")
            }
        }

        if (tokens == null) {
            setCredentials(null)
            throw BackendException("Your ChatGPT sign-in has expired. Please sign in again.")
        }

        val updated = current.copy(
            accessToken = tokens.str("access_token")
                ?: throw BackendException("Couldn't renew your ChatGPT sign-in. Try again."),
            refreshToken = tokens.str("refresh_token") ?: current.refreshToken, // tokens rotate
            idToken = tokens.str("id_token") ?: current.idToken,
            expiresAtMillis = nowMillis() + tokens.optLong("expires_in", 3600) * 1000,
            scopes = tokens.str("scope")?.split(" ")?.filter { it.isNotBlank() } ?: current.scopes
        )
        setCredentials(updated)
        updated.accessToken
    }

    // Forgets the local sign-in (e.g. when OpenAI no longer accepts it).
    suspend fun forgetSignIn() = setCredentials(null)

    // Signs out: tells OpenAI to end this session, then forgets the tokens.
    // Returns false if OpenAI couldn't be told (the local sign-in is removed anyway).
    suspend fun signOut(): Boolean {
        val current = credentials ?: return true
        val revoked = withContext(Dispatchers.IO) {
            try {
                val endpoint = OpenAiAuthServer.discovery().str("revocation_endpoint")
                    ?: return@withContext false
                postForm(
                    endpoint,
                    mapOf(
                        "token" to current.refreshToken,
                        "token_type_hint" to "refresh_token",
                        "client_id" to current.clientId
                    )
                )
                true
            } catch (e: Exception) {
                false
            }
        }
        setCredentials(null)
        return revoked
    }

    // ---------- Helpers ----------

    private suspend fun setCredentials(newCredentials: ChatGptCredentials?) {
        withContext(Dispatchers.Main) {
            if (newCredentials == null) store.remove(KEY_CREDENTIALS)
            else store.put(KEY_CREDENTIALS, newCredentials.toJson())
            credentials = newCredentials
        }
    }

    // A random, stable ID for this phone, required by OpenAI. It contains no personal data.
    private fun hostId(): String =
        store.get(KEY_HOST_ID) ?: "urn:uuid:${randomUuid()}".also { store.put(KEY_HOST_ID, it) }

    private fun randomToken(bytes: Int): String = base64Url(secureRandomBytes(bytes))

    private class AuthHttpError(val httpCode: Int, val error: String?, val description: String?) :
        Exception("HTTP $httpCode: ${error.orEmpty()} ${description.orEmpty()}")

    // POSTs a form to OpenAI's sign-in server.
    private suspend fun postForm(url: String, fields: Map<String, String>): JSONObject {
        val response = Http.postForm(url, fields)
        val json = try {
            JSONObject(response.body)
        } catch (e: Exception) {
            JSONObject()
        }
        if (!response.isSuccessful) {
            throw AuthHttpError(response.code, json.str("error"), json.str("error_description"))
        }
        return json
    }
}
