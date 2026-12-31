package com.languagechat.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okio.Path.Companion.toPath
import kotlin.io.encoding.Base64

// Small stand-ins for the Android/Java tools the original Parley used (org.json, java.io.File,
// IOException, Base64), so the shared code reads almost the same as Parley's.

// ---------- Errors ----------

// A network problem (no connection, timeout, ...).
open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)

// ---------- JSON (like org.json) ----------

class JSONException(message: String) : Exception(message)

class JSONObject() {
    private val map = LinkedHashMap<String, Any?>()

    constructor(text: String) : this() {
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw JSONException("Not JSON: ${e.message}")
        }
        if (element !is JsonObject) throw JSONException("Not a JSON object")
        element.forEach { (key, value) -> map[key] = fromElement(value) }
    }

    fun put(name: String, value: Any?): JSONObject {
        map[name] = value
        return this
    }

    fun has(name: String): Boolean = map.containsKey(name)
    fun isNull(name: String): Boolean = map[name] == null
    fun opt(name: String): Any? = map[name]
    fun remove(name: String): Any? = map.remove(name)
    fun length(): Int = map.size
    fun keys(): Iterator<String> = map.keys.iterator()

    fun optString(name: String, fallback: String = ""): String =
        when (val value = map[name]) {
            null -> fallback
            is String -> value
            else -> value.toString()
        }

    fun optBoolean(name: String, fallback: Boolean = false): Boolean =
        when (val value = map[name]) {
            is Boolean -> value
            is String -> value.toBooleanStrictOrNull() ?: fallback
            else -> fallback
        }

    fun optLong(name: String, fallback: Long = 0L): Long =
        when (val value = map[name]) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull() ?: fallback
            else -> fallback
        }

    fun optInt(name: String, fallback: Int = 0): Int = optLong(name, fallback.toLong()).toInt()

    fun optJSONObject(name: String): JSONObject? = map[name] as? JSONObject
    fun optJSONArray(name: String): JSONArray? = map[name] as? JSONArray

    fun getString(name: String): String =
        map[name] as? String ?: throw JSONException("No text value for $name")

    fun getLong(name: String): Long =
        when (val value = map[name]) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        } ?: throw JSONException("No number value for $name")

    fun getInt(name: String): Int = getLong(name).toInt()
    fun getJSONObject(name: String): JSONObject =
        optJSONObject(name) ?: throw JSONException("No object value for $name")
    fun getJSONArray(name: String): JSONArray =
        optJSONArray(name) ?: throw JSONException("No array value for $name")

    internal fun toElement(): JsonObject = JsonObject(map.mapValues { toElement(it.value) })

    override fun toString(): String = toElement().toString()
}

class JSONArray() {
    private val list = ArrayList<Any?>()

    constructor(text: String) : this() {
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            throw JSONException("Not JSON: ${e.message}")
        }
        if (element !is JsonArray) throw JSONException("Not a JSON array")
        element.forEach { list.add(fromElement(it)) }
    }

    constructor(items: Collection<*>) : this() {
        list.addAll(items)
    }

    fun put(value: Any?): JSONArray {
        list.add(value)
        return this
    }

    fun length(): Int = list.size
    fun opt(index: Int): Any? = list.getOrNull(index)
    fun optJSONObject(index: Int): JSONObject? = list.getOrNull(index) as? JSONObject
    fun optJSONArray(index: Int): JSONArray? = list.getOrNull(index) as? JSONArray
    fun optString(index: Int, fallback: String = ""): String =
        when (val value = list.getOrNull(index)) {
            null -> fallback
            is String -> value
            else -> value.toString()
        }

    fun getString(index: Int): String =
        list.getOrNull(index) as? String ?: throw JSONException("No text value at $index")
    fun getJSONObject(index: Int): JSONObject =
        optJSONObject(index) ?: throw JSONException("No object value at $index")

    internal fun toElement(): JsonArray = JsonArray(list.map { toElement(it) })

    override fun toString(): String = toElement().toString()
}

private fun fromElement(element: JsonElement): Any? = when (element) {
    is JsonNull -> null
    is JsonObject -> JSONObject().also { obj -> element.forEach { (k, v) -> obj.put(k, fromElement(v)) } }
    is JsonArray -> JSONArray().also { array -> element.forEach { array.put(fromElement(it)) } }
    is JsonPrimitive -> when {
        element.isString -> element.content
        element.booleanOrNull != null -> element.booleanOrNull
        element.longOrNull != null -> element.longOrNull
        else -> element.doubleOrNull ?: element.content
    }
}

private fun toElement(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JSONObject -> value.toElement()
    is JSONArray -> value.toElement()
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value)
    is Collection<*> -> JsonArray(value.map { toElement(it) })
    else -> JsonPrimitive(value.toString())
}

// ---------- Files (like java.io.File) ----------

// A file or folder in the app's private storage.
class File(val path: String) {
    constructor(parent: File, name: String) : this("${parent.path.trimEnd('/')}/$name")

    private val okioPath get() = path.toPath()

    val name: String get() = path.trimEnd('/').substringAfterLast('/')
    val nameWithoutExtension: String get() = name.substringBeforeLast('.')
    val parentFile: File?
        get() = path.trimEnd('/').substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let(::File)

    fun exists(): Boolean = systemFileSystem.exists(okioPath)
    val isFile: Boolean get() = systemFileSystem.metadataOrNull(okioPath)?.isRegularFile == true
    val isDirectory: Boolean get() = systemFileSystem.metadataOrNull(okioPath)?.isDirectory == true

    fun readText(): String = systemFileSystem.read(okioPath) { readUtf8() }

    fun writeText(text: String) {
        systemFileSystem.write(okioPath) { writeUtf8(text) }
    }

    fun renameTo(destination: File): Boolean = try {
        systemFileSystem.atomicMove(okioPath, destination.okioPath)
        true
    } catch (e: Exception) {
        false
    }

    fun delete(): Boolean = try {
        systemFileSystem.delete(okioPath, mustExist = false)
        true
    } catch (e: Exception) {
        false
    }

    fun mkdirs(): Boolean = try {
        systemFileSystem.createDirectories(okioPath)
        true
    } catch (e: Exception) {
        false
    }

    fun listFiles(filter: (File) -> Boolean = { true }): Array<File>? = try {
        systemFileSystem.list(okioPath).map { File(it.toString()) }.filter(filter).toTypedArray()
    } catch (e: Exception) {
        null
    }

    fun lastModified(): Long = systemFileSystem.metadataOrNull(okioPath)?.lastModifiedAtMillis ?: 0L

    fun <T> useLines(block: (Sequence<String>) -> T): T = block(readText().lineSequence())

    override fun toString(): String = path
}

// ---------- Base64 and random ----------

fun base64Url(bytes: ByteArray): String = Base64.UrlSafe.encode(bytes).trimEnd('=')

fun base64UrlDecode(text: String): ByteArray {
    val padded = text.replace('+', '-').replace('/', '_').let { it + "=".repeat((4 - it.length % 4) % 4) }
    return Base64.UrlSafe.decode(padded)
}

// A random UUID (version 4), e.g. for the ID OpenAI asks for at sign-in.
fun randomUuid(): String {
    val bytes = secureRandomBytes(16)
    bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
    val hex = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
        "${hex.substring(16, 20)}-${hex.substring(20)}"
}

// ---------- SHA-256 (for the sign-in's PKCE check) ----------

fun sha256(data: ByteArray): ByteArray {
    val k = intArrayOf(
        0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
        -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
        -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
        -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0xbf1ca7b, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e
    )
    val h = intArrayOf(
        0x6a09e667, -0x4498517b, 0x3c6ef372, -0x5ab00ac6, 0x510e527f, -0x64fa9774, 0x1f83d9ab, 0x5be0cd19
    )
    val bitLength = data.size.toLong() * 8
    val paddedLength = ((data.size + 9 + 63) / 64) * 64
    val message = ByteArray(paddedLength)
    data.copyInto(message)
    message[data.size] = 0x80.toByte()
    for (i in 0 until 8) message[paddedLength - 1 - i] = (bitLength ushr (8 * i)).toByte()

    val w = IntArray(64)
    for (chunk in 0 until paddedLength / 64) {
        for (i in 0 until 16) {
            val o = chunk * 64 + i * 4
            w[i] = ((message[o].toInt() and 0xff) shl 24) or ((message[o + 1].toInt() and 0xff) shl 16) or
                ((message[o + 2].toInt() and 0xff) shl 8) or (message[o + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
            val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
        var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
        for (i in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val ch = (e and f) xor (e.inv() and g)
            val t1 = hh + s1 + ch + k[i] + w[i]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + maj
            hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
    }
    val out = ByteArray(32)
    for (i in 0 until 8) {
        out[i * 4] = (h[i] ushr 24).toByte()
        out[i * 4 + 1] = (h[i] ushr 16).toByte()
        out[i * 4 + 2] = (h[i] ushr 8).toByte()
        out[i * 4 + 3] = h[i].toByte()
    }
    return out
}
