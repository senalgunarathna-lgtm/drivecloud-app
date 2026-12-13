package com.drivecloud.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Moving files in and out of the encrypted Safe. Every call blocks.
 *
 * The rule throughout: an original is only removed after the new copy has been read back from the
 * drive and found to hold exactly the same bytes.
 */
object SafeVault {
    private const val SETTINGS = "safe.json"
    private const val ENDING = ".dcs"
    private const val PROOF = "drivecloud"
    const val LIMIT = 2L shl 30  // the phone needs room for two temporary copies

    fun isEncrypted(name: String) = name.endsWith(ENDING)

    /** "beach.jpg.a1b2.dcs" is shown, and comes back, as "beach.jpg". */
    fun plainName(name: String) = if (isEncrypted(name)) name.dropLast(ENDING.length).substringBeforeLast('.') else name

    fun isHidden(name: String) = name == SETTINGS

    // ---- the password

    private fun temp(context: Context, name: String) =
        File(context.cacheDir, "safe").apply { mkdirs() }.resolve(name)

    /** Deletes every unencrypted copy left on the phone. */
    fun wipe(context: Context) {
        File(context.cacheDir, "safe").deleteRecursively()
    }

    /** What the drive keeps to recognise the password: never the password or the key. */
    fun settings(context: Context, api: CloudApi): JSONObject? {
        val file = temp(context, "settings")
        return try {
            api.download("$SAFE_FOLDER/$SETTINGS", 0, { FileOutputStream(file, it) }, { false }, { _, _ -> })
            JSONObject(file.readText())
        } catch (e: ApiException) {
            if (e.code == 404) null else throw e
        } finally {
            file.delete()
        }
    }

    fun create(context: Context, api: CloudApi, password: String): ByteArray {
        if (settings(context, api) != null) throw IOException("This Safe already has a password")
        val salt = SafeCrypto.newSalt()
        val key = SafeCrypto.key(password, salt)
        val proof = ByteArrayOutputStream()
        SafeCrypto.encrypt(ByteArrayInputStream(PROOF.toByteArray()), proof, key)
        val json = JSONObject().put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("proof", Base64.encodeToString(proof.toByteArray(), Base64.NO_WRAP))
        runCatching { api.newFolder("", SAFE_FOLDER) }  // there already is fine
        val file = temp(context, "settings")
        try {
            file.writeText(json.toString())
            api.uploadFile("$SAFE_FOLDER/$SETTINGS", file)
        } finally {
            file.delete()
        }
        return key
    }

    /** The key, if the password is right. */
    fun unlock(settings: JSONObject, password: String): ByteArray? {
        val key = SafeCrypto.key(password, Base64.decode(settings.getString("salt"), Base64.NO_WRAP))
        val proof = ByteArrayOutputStream()
        return try {
            SafeCrypto.decrypt(ByteArrayInputStream(Base64.decode(settings.getString("proof"), Base64.NO_WRAP)), proof, key)
            key.takeIf { proof.toString() == PROOF }
        } catch (e: IOException) {
            null
        }
    }

    // ---- remembering the key, so a fingerprint is enough next time

    private fun prefs(context: Context) = context.getSharedPreferences("drivecloud_safe", Context.MODE_PRIVATE)

    /** A key that lives inside the phone's secure hardware and can't be copied off it. */
    private fun wrapper(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("drivecloud-safe", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder("drivecloud-safe", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    fun remember(context: Context, id: String, key: ByteArray) {
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapper()) }
            val sealed = cipher.iv + cipher.doFinal(key)
            prefs(context).edit().putString(id, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
        }
    }

    fun remembered(context: Context, id: String): ByteArray? = runCatching {
        val sealed = Base64.decode(prefs(context).getString(id, null) ?: return null, Base64.NO_WRAP)
        Cipher.getInstance("AES/GCM/NoPadding")
            .apply { init(Cipher.DECRYPT_MODE, wrapper(), GCMParameterSpec(128, sealed, 0, 12)) }
            .doFinal(sealed, 12, sealed.size - 12)
    }.getOrNull()

    // ---- files

    private fun sha(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 18)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest()
    }

    private fun fetch(api: CloudApi, path: String, into: File) {
        into.delete()
        api.download(path, 0, { FileOutputStream(into, it) }, { false }, { _, _ -> })
    }

    private fun room(context: Context, size: Long) {
        if (size > LIMIT) throw IOException("Files over 2 GB can't go in the Safe yet")
        if (context.cacheDir.usableSpace < size * 2 + (100L shl 20)) throw IOException("Not enough free space on the phone")
    }

    /** Encrypts a file from anywhere on the drive into the Safe, then removes the original for good. */
    fun putIn(context: Context, api: CloudApi, key: ByteArray, path: String, size: Long, step: (String) -> Unit) {
        room(context, size)
        val name = path.substringAfterLast('/')
        val plain = temp(context, "plain")
        val sealed = temp(context, "sealed")
        try {
            step("Reading $name")
            fetch(api, path, plain)
            val original = sha(plain)
            step("Encrypting $name")
            plain.inputStream().use { input -> FileOutputStream(sealed).use { SafeCrypto.encrypt(input, it, key) } }
            plain.delete()
            val tag = ByteArray(3).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            step("Saving $name")
            val saved = api.uploadFile("$SAFE_FOLDER/$name.$tag$ENDING", sealed)
            step("Checking $name")
            fetch(api, saved, sealed)
            val digest = MessageDigest.getInstance("SHA-256")
            sealed.inputStream().use {
                SafeCrypto.decrypt(it, DigestOutputStream(OutputStream.nullOutputStream(), digest), key)
            }
            if (!digest.digest().contentEquals(original)) throw IOException("The check failed, so $name was left where it was")
            api.deleteForGood(path)
        } finally {
            plain.delete()
            sealed.delete()
        }
    }

    /** A readable copy on the phone, only for showing it. */
    fun open(context: Context, api: CloudApi, key: ByteArray, name: String, size: Long, step: (String) -> Unit): File {
        room(context, size)
        val sealed = temp(context, "sealed")
        val shown = temp(context, "open").apply { mkdirs() }.resolve(plainName(name))
        try {
            step("Opening ${plainName(name)}")
            fetch(api, "$SAFE_FOLDER/$name", sealed)
            sealed.inputStream().use { input -> FileOutputStream(shown).use { SafeCrypto.decrypt(input, it, key) } }
            return shown
        } catch (e: Exception) {
            shown.delete()
            throw e
        } finally {
            sealed.delete()
        }
    }

    /** Puts a file back on the drive as an ordinary one, then removes the encrypted copy. */
    fun takeOut(context: Context, api: CloudApi, key: ByteArray, name: String, size: Long, step: (String) -> Unit) {
        val shown = open(context, api, key, name, size, step)
        val check = temp(context, "check")
        try {
            step("Putting ${shown.name} back")
            val saved = api.uploadFile(shown.name, shown)
            fetch(api, saved, check)
            if (!sha(check).contentEquals(sha(shown))) throw IOException("The check failed, so it stays in the Safe")
            api.deleteForGood("$SAFE_FOLDER/$name")
        } finally {
            shown.delete()
            check.delete()
        }
    }
}
