package com.unidown.app.engine.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Streaming AES-256-GCM file encryption for Private Vault blobs using Android Keystore.
 * Format (UVLT2): [5 bytes MAGIC "UVLT2"] + repeated frames of [4-byte ctLen][12-byte iv][ctBytes]
 * with AAD binding (4-byte chunkIndex + 1-byte isFinal). Also reads legacy UVLT1.
 */
object VaultCryptoHelper {

    private const val KEYSTORE_ALIAS = "unidown_vault_blob_aes256"
    private const val MAGIC_V1 = "UVLT1"
    private const val MAGIC_V2 = "UVLT2"
    private const val CHUNK_SIZE = 64 * 1024
    private const val MAX_CT_LEN = CHUNK_SIZE + 64
    const val VAULT_EXT = ".uvault"

    fun isEncryptedVaultFile(file: File): Boolean = file.name.endsWith(VAULT_EXT, ignoreCase = true)

    fun displayName(file: File): String =
        if (isEncryptedVaultFile(file)) file.name.dropLast(VAULT_EXT.length) else file.name

    fun encryptIntoVault(source: File, vaultDir: File): File {
        vaultDir.mkdirs()
        val targetName = if (isEncryptedVaultFile(source)) source.name else "${source.name}$VAULT_EXT"
        val dest = uniqueFile(vaultDir, targetName)
        val tmp = File(vaultDir, "${dest.name}.tmp")
        val key = getOrCreateKey()
        val buf = ByteArray(CHUNK_SIZE)

        try {
            DataOutputStream(FileOutputStream(tmp).buffered()).use { out ->
                out.writeBytes(MAGIC_V2)
                FileInputStream(source).buffered().use { input ->
                    var chunkIdx = 0
                    var pending = input.read(buf)
                    while (pending > 0) {
                        val nextBuf = ByteArray(CHUNK_SIZE)
                        val nextLen = input.read(nextBuf)
                        val isFinal = nextLen <= 0
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, key)
                        cipher.updateAAD(buildChunkAad(chunkIdx, isFinal))
                        val iv = cipher.iv
                        val ct = cipher.doFinal(buf, 0, pending)
                        out.writeInt(ct.size)
                        out.write(iv)
                        out.write(ct)
                        chunkIdx++
                        if (nextLen > 0) {
                            System.arraycopy(nextBuf, 0, buf, 0, nextLen)
                        }
                        pending = nextLen
                    }
                }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            source.delete()
            return dest
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    fun decryptFile(vaultFile: File, destDir: File, deleteSource: Boolean): File {
        destDir.mkdirs()
        val origName = displayName(vaultFile)
        val dest = uniqueFile(destDir, origName)
        val tmp = File(destDir, "${dest.name}.tmp")
        val key = getOrCreateKey()

        try {
            DataInputStream(FileInputStream(vaultFile).buffered()).use { input ->
                val magicBytes = ByteArray(MAGIC_V2.length)
                input.readFully(magicBytes)
                val magic = String(magicBytes, Charsets.US_ASCII)
                if (magic != MAGIC_V1 && magic != MAGIC_V2) {
                    throw IllegalStateException("Not a valid UNI-Down vault file")
                }
                val useAad = magic == MAGIC_V2
                FileOutputStream(tmp).buffered().use { out ->
                    var chunkIdx = 0
                    while (true) {
                        val ctLen = try {
                            input.readInt()
                        } catch (_: EOFException) {
                            break
                        }
                        if (ctLen <= 0 || ctLen > MAX_CT_LEN) {
                            throw IllegalStateException("Corrupt vault chunk length: $ctLen")
                        }
                        val iv = ByteArray(12)
                        input.readFully(iv)
                        val ct = ByteArray(ctLen)
                        input.readFully(ct)
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                        if (useAad) {
                            val isLastGuess = input.available() == 0
                            // Try non-final first when more bytes follow, otherwise final
                            try {
                                cipher.updateAAD(buildChunkAad(chunkIdx, isLastGuess))
                                out.write(cipher.doFinal(ct))
                            } catch (e: javax.crypto.AEADBadTagException) {
                                if (!isLastGuess) throw e
                                val retry = Cipher.getInstance("AES/GCM/NoPadding")
                                retry.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                                retry.updateAAD(buildChunkAad(chunkIdx, false))
                                out.write(retry.doFinal(ct))
                            }
                        } else {
                            out.write(cipher.doFinal(ct))
                        }
                        chunkIdx++
                    }
                }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            if (deleteSource) vaultFile.delete()
            return dest
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    private fun buildChunkAad(chunkIndex: Int, isFinal: Boolean): ByteArray =
        ByteBuffer.allocate(5).putInt(chunkIndex).put(if (isFinal) 1 else 0).array()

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
