package com.memory.connect.crypto

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

class ArchivePasswordException(message: String = "密码错误或文件已损坏") : IOException(message)

class ArchiveFormatException(message: String) : IOException(message)

object MemoryArchiveCrypto {
    private val MAGIC = byteArrayOf(
        'M'.code.toByte(), 'E'.code.toByte(), 'M'.code.toByte(), 'O'.code.toByte(),
        'R'.code.toByte(), 'Y'.code.toByte(), '0'.code.toByte(), '1'.code.toByte(),
    )
    private const val VERSION = 1
    private const val KDF_PBKDF2_SHA256 = 1
    private const val SALT_LENGTH = 32
    private const val NONCE_PREFIX_LENGTH = 8
    private const val NONCE_LENGTH = 12
    private const val KEY_LENGTH = 32
    private const val MAC_KEY_LENGTH = 32
    private const val MAC_LENGTH = 32
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val HEADER_AUTH_LENGTH = 76
    private const val HEADER_LENGTH = HEADER_AUTH_LENGTH + MAC_LENGTH
    private const val MAX_CHUNK_SIZE = 4 * 1024 * 1024
    const val DEFAULT_ITERATIONS = 600_000
    const val DEFAULT_CHUNK_SIZE = 1024 * 1024

    fun encrypt(
        input: InputStream,
        inputSize: Long,
        output: OutputStream,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        secureRandom: SecureRandom = SecureRandom(),
    ) {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(inputSize >= 0) { "Input size must not be negative" }
        require(iterations >= 10_000) { "Iterations too low" }
        require(chunkSize in 4_096..MAX_CHUNK_SIZE) { "Invalid chunk size" }
        val totalChunksLong = if (inputSize == 0L) 0L else (inputSize + chunkSize - 1) / chunkSize
        require(totalChunksLong <= Int.MAX_VALUE) { "Archive is too large" }
        val totalChunks = totalChunksLong.toInt()
        val salt = ByteArray(SALT_LENGTH).also(secureRandom::nextBytes)
        val noncePrefix = ByteArray(NONCE_PREFIX_LENGTH).also(secureRandom::nextBytes)
        val keyMaterial = deriveKeyMaterial(password, salt, iterations)
        val encryptionKey = SecretKeySpec(keyMaterial, 0, KEY_LENGTH, "AES")
        val authenticationKey = SecretKeySpec(keyMaterial, KEY_LENGTH, MAC_KEY_LENGTH, "HmacSHA256")
        val header = buildHeader(iterations, chunkSize, inputSize, totalChunks, salt, noncePrefix)
        headerMac(authenticationKey, header, HEADER_AUTH_LENGTH)
            .copyInto(header, destinationOffset = HEADER_AUTH_LENGTH)
        try {
            output.write(header)
            val buffer = ByteArray(chunkSize)
            for (index in 0 until totalChunks) {
                val remaining = inputSize - index.toLong() * chunkSize
                val wanted = min(chunkSize.toLong(), remaining).toInt()
                readFully(input, buffer, wanted)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    encryptionKey,
                    GCMParameterSpec(TAG_BITS, nonceFor(noncePrefix, index)),
                )
                cipher.updateAAD(chunkAad(header, index, index == totalChunks - 1))
                val encrypted = cipher.doFinal(buffer, 0, wanted)
                output.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(encrypted.size).array())
                output.write(encrypted)
            }
            output.flush()
        } finally {
            keyMaterial.fill(0)
        }
    }

    fun decrypt(
        input: InputStream,
        output: OutputStream,
        password: CharArray,
        maxOutputBytes: Long = Long.MAX_VALUE,
    ): Long {
        require(password.isNotEmpty()) { "Password must not be empty" }
        require(maxOutputBytes >= 0) { "Output limit must not be negative" }
        val headerBytes = ByteArray(HEADER_LENGTH)
        readFullyOrThrow(input, headerBytes, HEADER_LENGTH, "加密文件头不完整")
        val header = parseHeader(headerBytes)
        if (header.originalSize > maxOutputBytes) {
            throw ArchiveFormatException("备份文件解压后大小超出限制")
        }
        val keyMaterial = deriveKeyMaterial(password, header.salt, header.iterations)
        val encryptionKey = SecretKeySpec(keyMaterial, 0, KEY_LENGTH, "AES")
        val authenticationKey = SecretKeySpec(keyMaterial, KEY_LENGTH, MAC_KEY_LENGTH, "HmacSHA256")
        var written = 0L
        try {
            val expectedMac = headerMac(authenticationKey, headerBytes, HEADER_AUTH_LENGTH)
            val storedMac = headerBytes.copyOfRange(HEADER_AUTH_LENGTH, HEADER_LENGTH)
            if (!MessageDigest.isEqual(expectedMac, storedMac)) {
                throw ArchivePasswordException()
            }
            for (index in 0 until header.totalChunks) {
                val lengthBuffer = ByteArray(4)
                readFullyOrThrow(input, lengthBuffer, 4, "加密分块不完整")
                val cipherLength = ByteBuffer.wrap(lengthBuffer).order(ByteOrder.BIG_ENDIAN).int
                val remaining = header.originalSize - index.toLong() * header.chunkSize
                val expectedPlainLength = min(header.chunkSize.toLong(), remaining).toInt()
                if (cipherLength != expectedPlainLength + TAG_BYTES) {
                    throw ArchiveFormatException("无效的加密分块长度")
                }
                val encrypted = ByteArray(cipherLength)
                readFullyOrThrow(input, encrypted, cipherLength, "加密分块不完整")
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    encryptionKey,
                    GCMParameterSpec(TAG_BITS, nonceFor(header.noncePrefix, index)),
                )
                cipher.updateAAD(chunkAad(headerBytes, index, index == header.totalChunks - 1))
                val plain = try {
                    cipher.doFinal(encrypted)
                } catch (_: AEADBadTagException) {
                    throw ArchivePasswordException()
                } catch (_: GeneralSecurityException) {
                    throw ArchivePasswordException()
                }
                if (plain.size != expectedPlainLength) {
                    throw ArchiveFormatException("分块明文长度不正确")
                }
                output.write(plain)
                written += plain.size
            }
            if (input.read() != -1) {
                throw ArchiveFormatException("加密文件末尾包含多余数据")
            }
            if (written != header.originalSize) {
                throw ArchiveFormatException("解密后的文件大小不正确")
            }
            output.flush()
            return written
        } finally {
            keyMaterial.fill(0)
        }
    }

    private data class Header(
        val iterations: Int,
        val chunkSize: Int,
        val originalSize: Long,
        val totalChunks: Int,
        val salt: ByteArray,
        val noncePrefix: ByteArray,
    )

    private fun buildHeader(
        iterations: Int,
        chunkSize: Int,
        originalSize: Long,
        totalChunks: Int,
        salt: ByteArray,
        noncePrefix: ByteArray,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER_LENGTH).order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAGIC)
        buffer.put(VERSION.toByte())
        buffer.put(KDF_PBKDF2_SHA256.toByte())
        buffer.putShort(0)
        buffer.putInt(iterations)
        buffer.put(SALT_LENGTH.toByte())
        buffer.put(NONCE_PREFIX_LENGTH.toByte())
        buffer.putShort(0)
        buffer.putInt(chunkSize)
        buffer.putLong(originalSize)
        buffer.putInt(totalChunks)
        buffer.put(salt)
        buffer.put(noncePrefix)
        return buffer.array()
    }

    private fun parseHeader(bytes: ByteArray): Header {
        if (!bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw ArchiveFormatException("不是 Memory Connect 加密备份")
        }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buffer.position(MAGIC.size)
        val version = buffer.get().toInt() and 0xff
        val kdf = buffer.get().toInt() and 0xff
        buffer.short
        val iterations = buffer.int
        val saltLength = buffer.get().toInt() and 0xff
        val nonceLength = buffer.get().toInt() and 0xff
        buffer.short
        val chunkSize = buffer.int
        val originalSize = buffer.long
        val totalChunks = buffer.int
        if (version != VERSION || kdf != KDF_PBKDF2_SHA256) {
            throw ArchiveFormatException("不支持的备份格式版本")
        }
        if (saltLength != SALT_LENGTH || nonceLength != NONCE_PREFIX_LENGTH) {
            throw ArchiveFormatException("备份头参数不受支持")
        }
        if (iterations !in 10_000..10_000_000 || chunkSize !in 4_096..MAX_CHUNK_SIZE || originalSize < 0) {
            throw ArchiveFormatException("备份头参数无效")
        }
        val expectedChunks = if (originalSize == 0L) 0L else (originalSize + chunkSize - 1) / chunkSize
        if (expectedChunks > Int.MAX_VALUE || totalChunks.toLong() != expectedChunks) {
            throw ArchiveFormatException("备份分块数量无效")
        }
        val saltStart = buffer.position()
        val salt = bytes.copyOfRange(saltStart, saltStart + SALT_LENGTH)
        val nonceStart = saltStart + SALT_LENGTH
        val noncePrefix = bytes.copyOfRange(nonceStart, nonceStart + NONCE_PREFIX_LENGTH)
        return Header(iterations, chunkSize, originalSize, totalChunks, salt, noncePrefix)
    }

    private fun deriveKeyMaterial(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, (KEY_LENGTH + MAC_KEY_LENGTH) * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun headerMac(key: SecretKeySpec, header: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        mac.update(header, 0, length)
        return mac.doFinal()
    }

    private fun nonceFor(prefix: ByteArray, index: Int): ByteArray {
        val nonce = ByteArray(NONCE_LENGTH)
        prefix.copyInto(nonce, destinationOffset = 0)
        nonce[8] = (index ushr 24).toByte()
        nonce[9] = (index ushr 16).toByte()
        nonce[10] = (index ushr 8).toByte()
        nonce[11] = index.toByte()
        return nonce
    }

    private fun chunkAad(header: ByteArray, index: Int, final: Boolean): ByteArray {
        val aad = ByteArray(header.size + 5)
        header.copyInto(aad)
        aad[header.size] = (index ushr 24).toByte()
        aad[header.size + 1] = (index ushr 16).toByte()
        aad[header.size + 2] = (index ushr 8).toByte()
        aad[header.size + 3] = index.toByte()
        aad[header.size + 4] = if (final) 1 else 0
        return aad
    }

    private fun readFully(input: InputStream, buffer: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read < 0) throw EOFException("Unexpected end of input")
            offset += read
        }
    }

    private fun readFullyOrThrow(input: InputStream, buffer: ByteArray, length: Int, message: String) {
        try {
            readFully(input, buffer, length)
        } catch (_: EOFException) {
            throw ArchiveFormatException(message)
        }
    }
}

