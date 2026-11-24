package com.unidown.app.engine.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Streaming AES-256-GCM file encryption for Private Vault blobs using Android Keystore.
 * Format: [5 bytes MAGIC "UVLT1"] + repeated frames of [4-byte ctLen][12-byte iv][ctBytes].
 */
object VaultCryptoHelper {

    private const val KEYSTORE_ALIAS = "unidown_vault_blob_aes256"
    private const val MAGIC = "UVLT1"
    private const val CHUNK_SIZE = 64 * 1024
    const val VAULT_EXT = ".uvault"

    fun isEncryptedVaultFile(file: File): Boolean = file.name.endsWith(VAULT_EXT, ignoreCase = true)

    fun displayName(file: File): String =
        if (isEncryptedVaultFile(file)) file.name.dropLast(VAULT_EXT.length) else file.name

    fun encryptIntoVault(source: File, vaultDir: File): File {
        vaultDir.mkdirs()
        val targetName = if (isEncryptedVaultFile(source)) source.name else "${source.name}$VAULT_EXT"
        val dest = uniqueFile(vaultDir, targetName)
        val key = getOrCreateKey()
        val buf = ByteArray(CHUNK_SIZE)

        DataOutputStream(FileOutputStream(dest).buffered()).use { out ->
            out.writeBytes(MAGIC)
            FileInputStream(source).buffered().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.ENCRYPT_MODE, key)
                    val iv = cipher.iv
                    val ct = cipher.doFinal(buf, 0, read)
                    out.writeInt(ct.size)
                    out.write(iv)
                    out.write(ct)
                }
            }
        }
        source.delete()
        return dest
    }

    fun decryptFile(vaultFile: File, destDir: File, deleteSource: Boolean): File {
        destDir.mkdirs()
        val origName = displayName(vaultFile)
        val dest = uniqueFile(destDir, origName)
        val key = getOrCreateKey()

        DataInputStream(FileInputStream(vaultFile).buffered()).use { input ->
            val magicBytes = ByteArray(MAGIC.length)
            input.readFully(magicBytes)
            if (String(magicBytes, Charsets.US_ASCII) != MAGIC) {
                throw IllegalStateException("Not a valid UNI-Down vault file")
            }
            FileOutputStream(dest).buffered().use { out ->
                while (input.available() > 0) {
                    val ctLen = input.readInt()
                    val iv = ByteArray(12)
                    input.readFully(iv)
                    val ct = ByteArray(ctLen)
                    input.readFully(ct)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                    out.write(cipher.doFinal(ct))
                }
            }
        }
        if (deleteSource) vaultFile.delete()
        return dest
    }

    fun decryptToEphemeralCache(context: Context, vaultFile: File): File {
        val cacheDir = File(context.cacheDir, "vault_preview").apply { mkdirs() }
        val existing = File(cacheDir, displayName(vaultFile))
        if (existing.exists()) existing.delete()
        return decryptFile(vaultFile, cacheDir, deleteSource = false)
    }

    fun clearEphemeralPreviewCache(context: Context) {
        runCatching { File(context.cacheDir, "vault_preview").deleteRecursively() }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_($i)$ext")
            i++
        }
        return candidate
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
}
