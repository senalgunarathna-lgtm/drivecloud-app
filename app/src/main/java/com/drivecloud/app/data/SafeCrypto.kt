package com.drivecloud.app.data

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption for the Safe: AES-256-GCM, in pieces so that a film does not have to fit in memory.
 *
 * A file is "DCS1", 8 random bytes, then the pieces. Each piece is sealed with a number made of
 * those bytes and its position, and is told whether it is the last one, so pieces can't be
 * changed, reordered or cut off the end without being noticed. The key comes from the Safe's
 * password and never leaves the phone.
 */
object SafeCrypto {
    private val MAGIC = "DCS1".toByteArray()
    private const val PIECE = 1 shl 20
    private const val TAG = 16

    fun newSalt() = ByteArray(16).also { SecureRandom().nextBytes(it) }

    /** Deliberately slow, so that guessing the password takes a very long time. */
    fun key(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 210_000, 256)).encoded

    private fun cipher(mode: Int, key: ByteArray, prefix: ByteArray, index: Int, last: Boolean): Cipher {
        val nonce = ByteBuffer.allocate(12).put(prefix).putInt(index).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
            updateAAD(ByteBuffer.allocate(5).putInt(index).put(if (last) 1 else 0).array())
        }
    }

    /** Reads until [buffer] is full or the stream ends. Returns how much was read. */
    private fun fill(input: InputStream, buffer: ByteArray): Int {
        var at = 0
        while (at < buffer.size) {
            val n = input.read(buffer, at, buffer.size - at)
            if (n < 0) break
            at += n
        }
        return at
    }

    fun encrypt(input: InputStream, output: OutputStream, key: ByteArray) {
        val prefix = ByteArray(8).also { SecureRandom().nextBytes(it) }
        output.write(MAGIC)
        output.write(prefix)
        // one piece is read ahead, to know which is the last
        var piece = ByteArray(PIECE)
        var length = fill(input, piece)
        var next = ByteArray(PIECE)
        var index = 0
        while (true) {
            val following = if (length == PIECE) fill(input, next) else 0
            val last = following == 0
            output.write(cipher(Cipher.ENCRYPT_MODE, key, prefix, index, last).doFinal(piece, 0, length))
            if (last) break
            piece = next.also { next = piece }
            length = following
            index++
        }
        output.flush()
    }

    /** Throws if the password is wrong or the file was damaged, changed or cut short. */
    fun decrypt(input: InputStream, output: OutputStream, key: ByteArray) {
        val data = DataInputStream(input)
        val header = ByteArray(12)
        data.readFully(header)
        if (!header.copyOf(4).contentEquals(MAGIC)) throw IOException("Not a Safe file")
        val prefix = header.copyOfRange(4, 12)
        var piece = ByteArray(PIECE + TAG)
        var length = fill(data, piece)
        var next = ByteArray(PIECE + TAG)
        var index = 0
        while (true) {
            val following = if (length == piece.size) fill(data, next) else 0
            val last = following == 0
            val plain = try {
                cipher(Cipher.DECRYPT_MODE, key, prefix, index, last).doFinal(piece, 0, length)
            } catch (e: java.security.GeneralSecurityException) {
                throw IOException("Wrong password, or the file is damaged")
            }
            output.write(plain)
            if (last) break
            piece = next.also { next = piece }
            length = following
            index++
        }
        output.flush()
    }
}
