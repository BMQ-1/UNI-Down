package com.unidown.app.engine.security

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores per-domain session cookies encrypted at rest using Android Keystore (AES-256-GCM)
 * so yt-dlp and direct extractors can authenticate against private/cookie-walled sites
 * without manual cookie pasting.
 */
class SiteCookieStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("unidown_site_cookies_v1", Context.MODE_PRIVATE)

    private val _domains = MutableStateFlow(loadDomains())
    val domains: StateFlow<Set<String>> = _domains.asStateFlow()

    fun normalizeDomain(rawUrlOrHost: String): String {
        val host = runCatching {
            val trimmed = rawUrlOrHost.trim()
            if (trimmed.contains("://")) Uri.parse(trimmed).host else trimmed.substringBefore('/')
        }.getOrNull().orEmpty().lowercase()
        return host.removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
    }

    fun saveCookies(domainOrUrl: String, cookieHeader: String) {
        val domain = normalizeDomain(domainOrUrl)
        if (domain.isBlank() || cookieHeader.isBlank()) return
        prefs.edit().putString(KEY_PREFIX + domain, encrypt(cookieHeader)).apply()
        _domains.value = loadDomains()
    }

    fun getCookieHeaderForUrl(url: String): String? {
        val domain = normalizeDomain(url)
        if (domain.isBlank()) return null
        // Exact match or parent domain suffix match (e.g. music.youtube.com -> youtube.com)
        val candidates = _domains.value.filter { stored ->
            domain == stored || domain.endsWith(".$stored")
        }.sortedByDescending { it.length }

        for (match in candidates) {
            val enc = prefs.getString(KEY_PREFIX + match, null) ?: continue
            val dec = decrypt(enc)?.takeIf { it.isNotBlank() }
            if (dec != null) return dec
        }
        return null
    }

    fun writeEphemeralNetscapeCookiesFile(url: String): File? {
        val domain = normalizeDomain(url)
        val header = getCookieHeaderForUrl(url) ?: return null
        val outFile = File(appContext.cacheDir, "ephemeral_cookies_${UUID.randomUUID()}.txt")
        val expiry = (System.currentTimeMillis() / 1000L) + 86400L * 30L
        val lines = buildString {
            appendLine("# Netscape HTTP Cookie File")
            header.split(';').forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val name = pair.substring(0, eq).trim()
                    val value = pair.substring(eq + 1).trim()
                    if (name.isNotBlank()) {
                        appendLine(".$domain\tTRUE\t/\tTRUE\t$expiry\t$name\t$value")
                    }
                }
            }
        }
        outFile.writeText(lines)
        return outFile
    }

    fun removeDomain(domain: String) {
        val norm = normalizeDomain(domain)
        prefs.edit().remove(KEY_PREFIX + norm).apply()
        _domains.value = loadDomains()
    }

    fun clearAll() {
        prefs.edit().clear().apply()
        _domains.value = emptySet()
    }

    private fun loadDomains(): Set<String> {
        return prefs.all.keys
            .filter { it.startsWith(KEY_PREFIX) }
            .map { it.removePrefix(KEY_PREFIX) }
            .toSet()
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
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String? = runCatching {
        val parts = encoded.split(":", limit = 2)
        if (parts.size != 2) return@runCatching null
        val iv = Base64.decode(parts[0], Base64.NO_WRAP)
        val ct = Base64.decode(parts[1], Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val KEYSTORE_ALIAS = "unidown_site_cookie_aes256"
        private const val KEY_PREFIX = "cookie_"
    }
}
