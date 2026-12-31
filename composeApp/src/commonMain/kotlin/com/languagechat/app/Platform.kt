package com.languagechat.app

import androidx.compose.runtime.Composable
import okio.FileSystem

// Everything that works differently on iPhone and Android. Each "expect" here has an
// "actual" version in androidMain (Platform.android.kt) and iosMain (Platform.ios.kt).

// True on iPhone.
expect val isIos: Boolean

// The phone's file system, and the app's private folder in it.
expect val systemFileSystem: FileSystem
expect fun appFilesDir(): File

// ---------- Time ----------

expect fun nowMillis(): Long

// Today's date on the phone, e.g. "2026-12-31".
expect fun todayIso(): String

// Now, to the minute, e.g. "2026-12-31T21:38".
expect fun nowIsoMinutes(): String

// The local date of a moment, e.g. "2026-12-31".
expect fun isoDate(millis: Long): String

// Days since 1970 on the phone's calendar (to compare dates).
expect fun localEpochDay(millis: Long): Long

// A short date and time for the chat, e.g. "Thu, Dec 31, 21:38".
expect fun formatDateTime(millis: Long): String

// ---------- Storage ----------

// Secrets (sign-in tokens, API key): Android Keystore / iPhone Keychain.
expect class SecureStore() {
    fun get(name: String): String?
    fun put(name: String, value: String)
    fun remove(name: String)
}

// Simple settings (not secret).
expect class Settings() {
    fun getBoolean(name: String, fallback: Boolean): Boolean
    fun putBoolean(name: String, value: Boolean)
    fun getInt(name: String, fallback: Int): Int
    fun putInt(name: String, value: Int)
}

// ---------- Security ----------

expect fun secureRandomBytes(size: Int): ByteArray

// Checks an RS256 signature (used to verify OpenAI's sign-in token).
expect fun verifyRs256(modulus: ByteArray, exponent: ByteArray, data: ByteArray, signature: ByteArray): Boolean

// ---------- Browser ----------

// Opens a web page for signing in (iPhone: a browser sheet inside the app, so the app keeps
// running while you sign in).
expect fun openSignInPage(url: String)

// Closes the sign-in page again (iPhone); does nothing on Android.
expect fun closeSignInPage()

// ---------- Screens ----------

// The Android back gesture/button. Nothing on iPhone (screens have a back arrow).
@Composable
expect fun PlatformBackHandler(onBack: () -> Unit)

// Microphone (and on iPhone, speech recognition) permission.
interface MicPermission {
    fun isGranted(): Boolean

    // Asks, then calls the result handler given to rememberMicPermission.
    fun request()
}

@Composable
expect fun rememberMicPermission(onResult: (granted: Boolean) -> Unit): MicPermission
