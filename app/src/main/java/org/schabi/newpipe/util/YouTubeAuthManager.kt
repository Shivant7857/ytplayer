package org.schabi.newpipe.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject
import org.schabi.newpipe.BuildConfig

object YouTubeAuthManager {

    private const val PREFS_NAME = "yt_google_auth_prefs"
    private const val KEY_CLIENT_ID = "oauth_client_id"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at_ms"
    private const val KEY_CODE_VERIFIER = "pkce_code_verifier"
    private const val KEY_USER_NAME = "user_name"
    private const val KEY_USER_EMAIL = "user_email"
    private const val KEY_USER_AVATAR = "user_avatar"

    const val DEFAULT_CLIENT_ID =
        "567328938708-6juks36g6o66u432i8l5tdci21b2i2o6.apps.googleusercontent.com"
    const val REDIRECT_URI = "${BuildConfig.APPLICATION_ID}:/oauth2redirect"
    private const val SCOPES =
        "https://www.googleapis.com/auth/youtube.readonly " +
            "https://www.googleapis.com/auth/userinfo.profile " +
            "https://www.googleapis.com/auth/userinfo.email"

    data class ProfileInfo(
        val isConnected: Boolean,
        val name: String,
        val email: String,
        val avatarUrl: String?
    )

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getClientId(context: Context): String {
        val saved = prefs(context).getString(KEY_CLIENT_ID, "")?.trim().orEmpty()
        return saved.ifEmpty { DEFAULT_CLIENT_ID }
    }

    fun saveClientId(context: Context, clientId: String) {
        prefs(context).edit().putString(KEY_CLIENT_ID, clientId.trim()).apply()
    }

    fun isConnected(context: Context): Boolean = !prefs(context).getString(KEY_ACCESS_TOKEN, null).isNullOrEmpty()

    fun getProfileInfo(context: Context): ProfileInfo {
        val p = prefs(context)
        val connected = isConnected(context)
        return ProfileInfo(
            isConnected = connected,
            name = p.getString(KEY_USER_NAME, null) ?: "Local Profile",
            email = p.getString(KEY_USER_EMAIL, null) ?: "@guest",
            avatarUrl = p.getString(KEY_USER_AVATAR, null)
        )
    }

    fun disconnect(context: Context) {
        val clientId = getClientId(context)
        prefs(context).edit().clear().putString(KEY_CLIENT_ID, clientId).apply()
    }

    fun startBrowserLogin(context: Context, clientId: String) {
        saveClientId(context, clientId)
        val verifierBytes = ByteArray(32)
        SecureRandom().nextBytes(verifierBytes)
        val codeVerifier = Base64.encodeToString(
            verifierBytes,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        val codeChallenge = Base64.encodeToString(
            digest,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )

        prefs(context).edit().putString(KEY_CODE_VERIFIER, codeVerifier).apply()

        val authUri = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("client_id", clientId.trim())
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent")
            .build()

        val intent = Intent(Intent.ACTION_VIEW, authUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun handleRedirectUri(context: Context, uri: Uri): Single<ProfileInfo> {
        return Single.fromCallable {
            val error = uri.getQueryParameter("error")
            if (!error.isNullOrEmpty()) {
                throw IllegalStateException("Google login cancelled: $error")
            }
            val code = uri.getQueryParameter("code")
                ?: throw IllegalStateException("Missing OAuth authorization code")

            val p = prefs(context)
            val clientId = getClientId(context)
            val verifier = p.getString(KEY_CODE_VERIFIER, null)
                ?: throw IllegalStateException("Missing PKCE verifier")

            val params = mapOf(
                "code" to code,
                "client_id" to clientId,
                "redirect_uri" to REDIRECT_URI,
                "grant_type" to "authorization_code",
                "code_verifier" to verifier
            )
            val tokenJson = postForm("https://oauth2.googleapis.com/token", params)
            val accessToken = tokenJson.getString("access_token")
            val refreshToken = tokenJson.optString("refresh_token", "")
            val expiresIn = tokenJson.optLong("expires_in", 3600L)

            p.edit()
                .putString(KEY_ACCESS_TOKEN, accessToken)
                .apply {
                    if (refreshToken.isNotEmpty()) {
                        putString(KEY_REFRESH_TOKEN, refreshToken)
                    }
                }
                .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + (expiresIn - 60) * 1000L)
                .apply()

            fetchAndSaveUserInfo(context, accessToken)
        }.subscribeOn(Schedulers.io())
    }

    fun getValidAccessToken(context: Context): String {
        val p = prefs(context)
        val token = p.getString(KEY_ACCESS_TOKEN, null)
            ?: throw IllegalStateException("Not connected to Google")
        val expiresAt = p.getLong(KEY_EXPIRES_AT, 0L)
        if (System.currentTimeMillis() < expiresAt) {
            return token
        }
        val refreshToken = p.getString(KEY_REFRESH_TOKEN, null)
            ?: return token
        val clientId = getClientId(context)
        val refreshed = postForm(
            "https://oauth2.googleapis.com/token",
            mapOf(
                "client_id" to clientId,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token"
            )
        )
        val newToken = refreshed.getString("access_token")
        val expiresIn = refreshed.optLong("expires_in", 3600L)
        p.edit()
            .putString(KEY_ACCESS_TOKEN, newToken)
            .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + (expiresIn - 60) * 1000L)
            .apply()
        return newToken
    }

    private fun fetchAndSaveUserInfo(context: Context, accessToken: String): ProfileInfo {
        val conn = (URL("https://www.googleapis.com/oauth2/v2/userinfo").openConnection() as HttpURLConnection)
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val name = json.optString("name", "YouTube User")
        val email = json.optString("email", "")
        val picture = json.optString("picture", "")

        prefs(context).edit()
            .putString(KEY_USER_NAME, name)
            .putString(KEY_USER_EMAIL, email)
            .putString(KEY_USER_AVATAR, picture)
            .apply()

        return ProfileInfo(true, name, email, picture.ifEmpty { null })
    }

    private fun postForm(urlString: String, params: Map<String, String>): JSONObject {
        val bodyStr = params.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(bodyStr) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val response = BufferedReader(InputStreamReader(stream)).use { it.readText() }
        val json = JSONObject(response)
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException(json.optString("error_description", response))
        }
        return json
    }
}
