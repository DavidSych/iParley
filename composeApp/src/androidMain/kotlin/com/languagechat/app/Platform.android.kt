package com.languagechat.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.format.DateUtils
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import okio.FileSystem
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyStore
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// The Android versions of everything in Platform.kt.

// Set by MainActivity when the app starts.
@SuppressLint("StaticFieldLeak") // the application context lives as long as the app
object AndroidPlatform {
    lateinit var context: Context
}

actual val isIos: Boolean = false

actual val systemFileSystem: FileSystem = FileSystem.SYSTEM

actual fun appFilesDir(): File = File(AndroidPlatform.context.filesDir.path)

// ---------- Time ----------

actual fun nowMillis(): Long = System.currentTimeMillis()

actual fun todayIso(): String = LocalDate.now().toString()

actual fun nowIsoMinutes(): String = LocalDateTime.now().withSecond(0).withNano(0).toString()

actual fun isoDate(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

actual fun localEpochDay(millis: Long): Long =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

actual fun formatDateTime(millis: Long): String =
    DateUtils.formatDateTime(
        AndroidPlatform.context,
        millis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or
            DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_SHOW_TIME
    )

// ---------- Storage ----------

// Small secrets, encrypted with a key in the Android Keystore.
actual class SecureStore actual constructor() {

    private val prefs = AndroidPlatform.context.getSharedPreferences("secure_settings", Context.MODE_PRIVATE)

    actual fun get(name: String): String? {
        val data = prefs.getString(name, null) ?: return null
        val iv = prefs.getString("${name}_iv", null) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    actual fun put(name: String, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString(name, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString("${name}_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    actual fun remove(name: String) {
        prefs.edit().remove(name).remove("${name}_iv").apply()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "iparley_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

actual class Settings actual constructor() {
    private val prefs = AndroidPlatform.context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    actual fun getBoolean(name: String, fallback: Boolean): Boolean = prefs.getBoolean(name, fallback)
    actual fun putBoolean(name: String, value: Boolean) {
        prefs.edit().putBoolean(name, value).apply()
    }
    actual fun getInt(name: String, fallback: Int): Int = prefs.getInt(name, fallback)
    actual fun putInt(name: String, value: Int) {
        prefs.edit().putInt(name, value).apply()
    }
}

// ---------- Security ----------

private val secureRandom = SecureRandom()

actual fun secureRandomBytes(size: Int): ByteArray = ByteArray(size).also { secureRandom.nextBytes(it) }

actual fun verifyRs256(modulus: ByteArray, exponent: ByteArray, data: ByteArray, signature: ByteArray): Boolean =
    try {
        val key = KeyFactory.getInstance("RSA").generatePublic(
            RSAPublicKeySpec(BigInteger(1, modulus), BigInteger(1, exponent))
        )
        Signature.getInstance("SHA256withRSA").run {
            initVerify(key)
            update(data)
            verify(signature)
        }
    } catch (e: Exception) {
        false
    }

// ---------- Browser ----------

actual fun openSignInPage(url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        AndroidPlatform.context.startActivity(intent)
    } catch (e: Exception) {
        Notices.show("No web browser found to sign in with.")
    }
}

actual fun closeSignInPage() {}

// ---------- Screens ----------

@Composable
actual fun PlatformBackHandler(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
}

@Composable
actual fun rememberMicPermission(onResult: (granted: Boolean) -> Unit): MicPermission {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onResult(granted)
    }
    return remember(launcher) {
        object : MicPermission {
            override fun isGranted(): Boolean =
                ContextCompat.checkSelfPermission(AndroidPlatform.context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED

            override fun request() {
                launcher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
}
