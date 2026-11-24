package com.unidown.app.engine.instagram

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class IgSession(
    val sessionId: String,
    val csrfToken: String?,
    val dsUserId: String?
) {
    fun toCookieHeader(): String = buildList {
        add("sessionid=$sessionId")
        if (!csrfToken.isNullOrBlank()) add("csrftoken=$csrfToken")
        if (!dsUserId.isNullOrBlank()) add("ds_user_id=$dsUserId")
    }.joinToString("; ")
}

/**
 * Persists Instagram session cookies encrypted at rest using Android Keystore (AES-256-GCM).
 */
class InstagramSessionStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("unidown_ig_session_v2", Context.MODE_PRIVATE)

    private val _session = MutableStateFlow(loadFromPrefs())
    val session: StateFlow<IgSession?> = _session.asStateFlow()

    fun current(): IgSession? = _session.value ?: loadFromPrefs().also { _session.value = it }

    fun save(sessionId: String, csrfToken: String?, dsUserId: String?) {
        prefs.edit()
            .putString(KEY_SESSION, encrypt(sessionId))
            .putString(KEY_CSRF, csrfToken?.let { encrypt(it) })
            .putString(KEY_UID, dsUserId?.let { encrypt(it) })
            .apply()
        _session.value = IgSession(sessionId, csrfToken, dsUserId)
    }

    fun clear() {
        prefs.edit().clear().apply()
        // Clear legacy unencrypted store if present from earlier builds
        appContext.getSharedPreferences("unidown_ig_session", Context.MODE_PRIVATE).edit().clear().apply()
        runCatching {
            CookieManager.getInstance().apply {
                removeAllCookies(null)
                flush()
            }
        }
        _session.value = null
    }

    private fun loadFromPrefs(): IgSession? {
        val encSid = prefs.getString(KEY_SESSION, null) ?: return null
        val sid = decrypt(encSid)?.takeIf { it.isNotBlank() } ?: return null
        val csrf = prefs.getString(KEY_CSRF, null)?.let { decrypt(it) }
        val uid = prefs.getString(KEY_UID, null)?.let { decrypt(it) }
        return IgSession(sessionId = sid, csrfToken = csrf, dsUserId = uid)
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    private fun encrypt(plain: String): String {
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(ct, Base64.NO_WRAP)
            "$ENC_PREFIX$ivB64:$ctB64"
        } catch (_: Throwable) {
            // Do not store plaintext if Keystore is unavailable
            ""
        }
    }

    private fun decrypt(stored: String): String? {
        if (!stored.startsWith(ENC_PREFIX)) return null
        return try {
            val payload = stored.removePrefix(ENC_PREFIX)
            val sep = payload.indexOf(':')
            if (sep <= 0) return null
            val iv = Base64.decode(payload.substring(0, sep), Base64.NO_WRAP)
            val ct = Base64.decode(payload.substring(sep + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val KEYSTORE_ALIAS = "unidown_ig_keystore_v1"
        private const val ENC_PREFIX = "v2:"
        private const val KEY_SESSION = "enc_sessionid"
        private const val KEY_CSRF = "enc_csrftoken"
        private const val KEY_UID = "enc_ds_user_id"
    }
}
