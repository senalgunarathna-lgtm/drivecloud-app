package com.drivecloud.app

import com.drivecloud.app.data.SafeCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.random.Random

class SafeCryptoTest {
    private val salt = SafeCrypto.newSalt()
    private val key = SafeCrypto.key("correct horse", salt)
    private val piece = 1 shl 20

    private fun seal(data: ByteArray) =
        ByteArrayOutputStream().also { SafeCrypto.encrypt(ByteArrayInputStream(data), it, key) }.toByteArray()

    private fun open(data: ByteArray, with: ByteArray = key) =
        ByteArrayOutputStream().also { SafeCrypto.decrypt(ByteArrayInputStream(data), it, with) }.toByteArray()

    @Test
    fun comesBackExactlyAtEverySize() {
        for (size in listOf(0, 1, piece - 1, piece, piece + 1, 2 * piece, 3 * piece + 777)) {
            val data = Random(size).nextBytes(size)
            assertArrayEquals("size $size", data, open(seal(data)))
        }
    }

    @Test
    fun refusesWrongPasswordAndAnyTampering() {
        val sealed = seal(Random(7).nextBytes(2 * piece + 100))
        assertThrows(IOException::class.java) { open(sealed, SafeCrypto.key("wrong", salt)) }
        val changed = sealed.copyOf().also { it[5000] = (it[5000] + 1).toByte() }
        assertThrows(IOException::class.java) { open(changed) }
        // cut off exactly after a whole piece, which only the "last piece" mark can catch
        assertThrows(IOException::class.java) { open(sealed.copyOf(12 + piece + 16)) }
        assertThrows(IOException::class.java) { open(sealed.copyOf(sealed.size - 1)) }
    }
}
