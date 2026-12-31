package com.languagechat.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import okio.FileSystem
import platform.AVFAudio.*
import platform.CoreFoundation.*
import platform.Foundation.*
import platform.SafariServices.*
import platform.Security.*
import platform.Speech.*
import platform.UIKit.*
import platform.darwin.*

// The iPhone versions of everything in Platform.kt.

actual val isIos: Boolean = true

actual val systemFileSystem: FileSystem = FileSystem.SYSTEM

// The app's private "Application Support" folder.
actual fun appFilesDir(): File {
    val manager = NSFileManager.defaultManager
    val url = manager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).first() as NSURL
    val path = url.path ?: error("No app folder")
    manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    return File(path)
}

// ---------- Time ----------

actual fun nowMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

private fun format(millis: Long, pattern: String): String {
    val formatter = NSDateFormatter()
    formatter.locale = NSLocale(localeIdentifier = "en_US_POSIX")
    formatter.timeZone = NSTimeZone.localTimeZone
    formatter.dateFormat = pattern
    return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(millis / 1000.0))
}

actual fun todayIso(): String = format(nowMillis(), "yyyy-MM-dd")

actual fun nowIsoMinutes(): String = format(nowMillis(), "yyyy-MM-dd'T'HH:mm")

actual fun isoDate(millis: Long): String = format(millis, "yyyy-MM-dd")

actual fun localEpochDay(millis: Long): Long {
    val date = NSDate.dateWithTimeIntervalSince1970(millis / 1000.0)
    val offsetMillis = NSTimeZone.localTimeZone.secondsFromGMTForDate(date) * 1000L
    return (millis + offsetMillis).floorDiv(86_400_000L)
}

actual fun formatDateTime(millis: Long): String {
    val formatter = NSDateFormatter()
    formatter.locale = NSLocale.currentLocale
    formatter.setLocalizedDateFormatFromTemplate("EEEMMMdjmm")
    return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(millis / 1000.0))
}

// ---------- Storage ----------

private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.convert()) }

private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    val bytes = ByteArray(size)
    bytes.usePinned { platform.posix.memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}

// Small secrets, kept in the iPhone's Keychain (encrypted by iOS, only for this app).
actual class SecureStore actual constructor() {

    private fun query(name: String): CFDictionaryRef? {
        val dict = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(dict, kSecAttrService, CFBridgingRetain(SERVICE))
        CFDictionaryAddValue(dict, kSecAttrAccount, CFBridgingRetain(name))
        return dict
    }

    actual fun get(name: String): String? = memScoped {
        val dict = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(dict, kSecAttrService, CFBridgingRetain(SERVICE))
        CFDictionaryAddValue(dict, kSecAttrAccount, CFBridgingRetain(name))
        CFDictionaryAddValue(dict, kSecReturnData, kCFBooleanTrue)
        CFDictionaryAddValue(dict, kSecMatchLimit, kSecMatchLimitOne)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(dict, result.ptr)
        if (status != errSecSuccess) return@memScoped null
        val data = CFBridgingRelease(result.value) as? NSData ?: return@memScoped null
        data.toByteArray().decodeToString()
    }

    actual fun put(name: String, value: String) {
        SecItemDelete(query(name))
        val dict = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(dict, kSecAttrService, CFBridgingRetain(SERVICE))
        CFDictionaryAddValue(dict, kSecAttrAccount, CFBridgingRetain(name))
        CFDictionaryAddValue(dict, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        CFDictionaryAddValue(dict, kSecValueData, CFBridgingRetain(value.encodeToByteArray().toNSData()))
        SecItemAdd(dict, null)
    }

    actual fun remove(name: String) {
        SecItemDelete(query(name))
    }

    private companion object {
        const val SERVICE = "iParley"
    }
}

actual class Settings actual constructor() {
    private val defaults = NSUserDefaults.standardUserDefaults

    actual fun getBoolean(name: String, fallback: Boolean): Boolean =
        if (defaults.objectForKey(name) == null) fallback else defaults.boolForKey(name)

    actual fun putBoolean(name: String, value: Boolean) {
        defaults.setBool(value, forKey = name)
    }

    actual fun getInt(name: String, fallback: Int): Int =
        if (defaults.objectForKey(name) == null) fallback else defaults.integerForKey(name).toInt()

    actual fun putInt(name: String, value: Int) {
        defaults.setInteger(value.convert(), forKey = name)
    }
}

// ---------- Security ----------

actual fun secureRandomBytes(size: Int): ByteArray {
    val bytes = ByteArray(size)
    if (size > 0) {
        bytes.usePinned { SecRandomCopyBytes(kSecRandomDefault, size.convert(), it.addressOf(0)) }
    }
    return bytes
}

// DER encoding of an RSA public key (PKCS#1: SEQUENCE { INTEGER n, INTEGER e }), the form
// SecKeyCreateWithData expects.
private fun derLength(length: Int): ByteArray = when {
    length < 0x80 -> byteArrayOf(length.toByte())
    length < 0x100 -> byteArrayOf(0x81.toByte(), length.toByte())
    else -> byteArrayOf(0x82.toByte(), (length shr 8).toByte(), length.toByte())
}

private fun derInteger(value: ByteArray): ByteArray {
    val trimmed = value.dropWhile { it == 0.toByte() }.toByteArray()
    val body = if (trimmed.isEmpty() || trimmed[0] < 0) byteArrayOf(0) + trimmed else trimmed
    return byteArrayOf(0x02) + derLength(body.size) + body
}

private fun rsaPublicKeyDer(modulus: ByteArray, exponent: ByteArray): ByteArray {
    val body = derInteger(modulus) + derInteger(exponent)
    return byteArrayOf(0x30) + derLength(body.size) + body
}

@Suppress("UNCHECKED_CAST")
actual fun verifyRs256(modulus: ByteArray, exponent: ByteArray, data: ByteArray, signature: ByteArray): Boolean {
    val attributes = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
    CFDictionaryAddValue(attributes, kSecAttrKeyType, kSecAttrKeyTypeRSA)
    CFDictionaryAddValue(attributes, kSecAttrKeyClass, kSecAttrKeyClassPublic)
    val keyData = CFBridgingRetain(rsaPublicKeyDer(modulus, exponent).toNSData()) as platform.CoreFoundation.CFDataRef?
    val key = SecKeyCreateWithData(keyData, attributes, null) ?: return false
    return SecKeyVerifySignature(
        key,
        kSecKeyAlgorithmRSASignatureMessagePKCS1v15SHA256,
        CFBridgingRetain(data.toNSData()) as platform.CoreFoundation.CFDataRef?,
        CFBridgingRetain(signature.toNSData()) as platform.CoreFoundation.CFDataRef?,
        null
    )
}

// ---------- Browser ----------

private var signInPage: SFSafariViewController? = null

private fun topViewController(): UIViewController? {
    var controller = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (controller?.presentedViewController != null) {
        controller = controller.presentedViewController
    }
    return controller
}

// A Safari sheet inside the app: the app keeps running (and listening for the sign-in
// callback) while you sign in.
actual fun openSignInPage(url: String) {
    val nsUrl = NSURL.URLWithString(url) ?: return
    val safari = SFSafariViewController(uRL = nsUrl)
    signInPage = safari
    topViewController()?.presentViewController(safari, animated = true, completion = null)
}

actual fun closeSignInPage() {
    signInPage?.dismissViewControllerAnimated(true, completion = null)
    signInPage = null
}

// ---------- Screens ----------

@Composable
actual fun PlatformBackHandler(onBack: () -> Unit) {
    // iPhone screens use the back arrow at the top.
}

@Composable
actual fun rememberMicPermission(onResult: (granted: Boolean) -> Unit): MicPermission {
    val latestOnResult = rememberUpdatedState(onResult)
    return remember {
        object : MicPermission {
            // Always asks iOS: once you've allowed it, iOS answers at once without showing anything.
            override fun isGranted(): Boolean = false

            override fun request() {
                AVAudioSession.sharedInstance().requestRecordPermission { micGranted ->
                    if (!micGranted) {
                        dispatch_async(dispatch_get_main_queue()) { latestOnResult.value(false) }
                    } else {
                        // Speech recognition asks separately; if it's refused, listening reports it.
                        SFSpeechRecognizer.requestAuthorization { _ ->
                            dispatch_async(dispatch_get_main_queue()) { latestOnResult.value(true) }
                        }
                    }
                }
            }
        }
    }
}
