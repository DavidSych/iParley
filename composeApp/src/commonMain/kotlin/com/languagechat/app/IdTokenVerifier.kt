package com.languagechat.app

// OpenAI's sign-in server settings (addresses of its endpoints and signing keys).
object OpenAiAuthServer {
    const val ISSUER = "https://auth.openai.com"
    private const val DISCOVERY_URL = "$ISSUER/.well-known/openid-configuration"

    @kotlin.concurrent.Volatile
    private var cachedDiscovery: JSONObject? = null

    suspend fun discovery(): JSONObject =
        cachedDiscovery ?: getJson(DISCOVERY_URL).also { cachedDiscovery = it }

    suspend fun getJson(url: String): JSONObject {
        val response = Http.get(url)
        if (!response.isSuccessful) {
            throw BackendException("OpenAI's sign-in server returned an error (${response.code}).")
        }
        return JSONObject(response.body)
    }
}

// Checks that the ID token we got at sign-in really comes from OpenAI and is meant for us:
// signature (against OpenAI's published keys), issuer, audience, expiry and nonce.
object IdTokenVerifier {

    data class Claims(val subject: String, val email: String?)

    suspend fun verify(idToken: String, clientId: String, expectedNonce: String): Claims {
        val parts = idToken.split(".")
        if (parts.size != 3) fail("malformed token")

        val header = JSONObject(base64UrlDecode(parts[0]).decodeToString())
        val payload = JSONObject(base64UrlDecode(parts[1]).decodeToString())
        if (header.optString("alg") != "RS256") fail("unexpected algorithm")

        // Find the public key OpenAI used to sign this token.
        val discovery = OpenAiAuthServer.discovery()
        val jwksUri = discovery.str("jwks_uri") ?: fail("no key list")
        val keys = OpenAiAuthServer.getJson(jwksUri).optJSONArray("keys") ?: fail("no keys")
        val kid = header.optString("kid")
        val jwk = (0 until keys.length())
            .mapNotNull { keys.optJSONObject(it) }
            .firstOrNull { it.optString("kid") == kid } ?: fail("unknown signing key")

        val signedPart = "${parts[0]}.${parts[1]}".encodeToByteArray()
        val signatureOk = verifyRs256(
            modulus = base64UrlDecode(jwk.getString("n")),
            exponent = base64UrlDecode(jwk.getString("e")),
            data = signedPart,
            signature = base64UrlDecode(parts[2])
        )
        if (!signatureOk) fail("bad signature")

        val expectedIssuer = discovery.str("issuer") ?: OpenAiAuthServer.ISSUER
        if (payload.optString("iss") != expectedIssuer) fail("wrong issuer")

        val audienceOk = when (val aud = payload.opt("aud")) {
            is String -> aud == clientId
            is JSONArray -> (0 until aud.length()).any { aud.optString(it) == clientId }
            else -> false
        }
        if (!audienceOk) fail("wrong audience")

        val expiresAtMillis = payload.optLong("exp") * 1000
        if (expiresAtMillis < nowMillis() - 60_000) fail("expired")

        if (payload.optString("nonce") != expectedNonce) fail("nonce mismatch")

        val subject = payload.str("sub") ?: fail("no subject")
        return Claims(subject = subject, email = payload.str("email"))
    }

    private fun fail(reason: String): Nothing =
        throw BackendException("Sign-in failed: couldn't verify the sign-in token ($reason).")
}
