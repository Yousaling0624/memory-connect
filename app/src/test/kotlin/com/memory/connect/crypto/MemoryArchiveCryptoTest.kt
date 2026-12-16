package com.memory.connect.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MemoryArchiveCryptoTest {
    private val fastIterations = 10_000
    private val smallChunk = 4_096

    @Test
    fun roundTripMultiChunkPayload() {
        val plain = ByteArray(50_000) { index -> (index * 31 + 7).toByte() }
        val password = "correct horse battery staple".toCharArray()
        val encrypted = encrypt(plain, password)
        assertTrue(encrypted.size > plain.size)

        val decrypted = decrypt(encrypted, password)

        assertArrayEquals(plain, decrypted)
        assertEquals(108 + 13 * (4 + 16) + plain.size, encrypted.size)
    }

    @Test
    fun roundTripEmptyPayload() {
        val password = "password123".toCharArray()
        val encrypted = encrypt(ByteArray(0), password)
        assertEquals(108, encrypted.size)
        assertArrayEquals(ByteArray(0), decrypt(encrypted, password))
    }

    @Test
    fun emptyPayloadStillAuthenticatesPassword() {
        val encrypted = encrypt(ByteArray(0))
        assertThrows(ArchivePasswordException::class.java) {
            decrypt(encrypted, "wrong-password".toCharArray())
        }
    }

    @Test
    fun roundTripExactChunkBoundary() {
        val plain = ByteArray(smallChunk * 3) { it.toByte() }
        val password = "boundary-password".toCharArray()
        val encrypted = encrypt(plain, password)
        assertArrayEquals(plain, decrypt(encrypted, password))
    }

    @Test
    fun wrongPasswordIsRejected() {
        val encrypted = encrypt("secret memory".toByteArray())
        assertThrows(ArchivePasswordException::class.java) {
            decrypt(encrypted, "wrong-password".toCharArray())
        }
    }

    @Test
    fun tamperedCiphertextIsRejectedByGcm() {
        val encrypted = encrypt("secret memory".toByteArray())
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex - 20] = (tampered[tampered.lastIndex - 20].toInt() xor 0x20).toByte()
        assertThrows(ArchivePasswordException::class.java) {
            decrypt(tampered, "test-password".toCharArray())
        }
    }

    @Test
    fun truncatedPayloadIsRejected() {
        val encrypted = encrypt("truncated payload".toByteArray())
        assertThrows(ArchiveFormatException::class.java) {
            decrypt(encrypted.copyOf(encrypted.size - 7), "test-password".toCharArray())
        }
    }

    @Test
    fun trailingBytesAreRejected() {
        val encrypted = encrypt("payload".toByteArray())
        assertThrows(ArchiveFormatException::class.java) {
            decrypt(encrypted + byteArrayOf(1, 2, 3), "test-password".toCharArray())
        }
    }

    @Test
    fun tamperedHeaderIsRejected() {
        val encrypted = encrypt("payload".toByteArray())
        val tampered = encrypted.copyOf()
        val buffer = ByteBuffer.wrap(tampered).order(ByteOrder.BIG_ENDIAN)
        buffer.putInt(12, fastIterations + 1)
        assertThrows(ArchivePasswordException::class.java) {
            decrypt(tampered, "test-password".toCharArray())
        }
    }

    @Test
    fun bogusMagicIsRejected() {
        val notArchive = ByteArray(108)
        assertThrows(ArchiveFormatException::class.java) {
            decrypt(notArchive, "test-password".toCharArray())
        }
    }

    @Test
    fun weakKdfParametersAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            MemoryArchiveCrypto.encrypt(
                input = ByteArrayInputStream(ByteArray(1)),
                inputSize = 1,
                output = ByteArrayOutputStream(),
                password = "password".toCharArray(),
                iterations = 1_000,
                chunkSize = smallChunk,
            )
        }
    }

    private fun encrypt(
        plain: ByteArray,
        password: CharArray = "test-password".toCharArray(),
    ): ByteArray {
        val output = ByteArrayOutputStream()
        MemoryArchiveCrypto.encrypt(
            input = ByteArrayInputStream(plain),
            inputSize = plain.size.toLong(),
            output = output,
            password = password,
            iterations = fastIterations,
            chunkSize = smallChunk,
        )
        return output.toByteArray()
    }

    private fun decrypt(encrypted: ByteArray, password: CharArray): ByteArray {
        val output = ByteArrayOutputStream()
        MemoryArchiveCrypto.decrypt(ByteArrayInputStream(encrypted), output, password)
        return output.toByteArray()
    }
}
