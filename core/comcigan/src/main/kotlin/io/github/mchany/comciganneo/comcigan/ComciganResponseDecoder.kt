package io.github.mchany.comciganneo.comcigan

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val SERVICE_RESPONSE_VERSION = "(?:enc)?[0-9]+"

/** Implements the public service page's authenticated response format without executing JavaScript. */
internal object ComciganResponseDecoder {
    private val version = Regex(SERVICE_RESPONSE_VERSION)

    fun decode(text: String, keyHex: String?, expectedFormat: String? = null): String {
        val clean = text.trim('\u0000', '\r', '\n', ' ', '\t', '\uFEFF')
        val format = clean.substringBefore(':')
        val encrypted = format.length < clean.length && version.matches(format)
        if (!encrypted) {
            if (keyHex != null) throw StructureChanged("암호화된 시간표 응답을 받지 못했어요.", source = StructureSource.PARSE)
            return clean
        }
        try {
            require(keyHex != null && keyHex.matches(Regex("[0-9a-fA-F]{64}")))
            val parts = clean.split(':')
            require(parts.size == 4)
            val key = hex(keyHex)
            val binary = parts.drop(1).map { value ->
                if (format != "enc1") {
                    decodeCanonicalBase64(value)
                } else {
                    require(value.matches(Regex("(?:[0-9a-f]{2})+")))
                    hex(value)
                }
            }
            val (iv, ciphertext, tag) = binary
            require(iv.size == 16 && ciphertext.isNotEmpty() && ciphertext.size % 16 == 0 && tag.size == 32)
            val authenticationKey = MessageDigest.getInstance("SHA-256").digest(key)
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(authenticationKey, "HmacSHA256")) }
            val separator = ':'.code.toByte()
            mac.update(format.toByteArray(Charsets.UTF_8))
            mac.update(separator)
            mac.update(parts[1].toByteArray(Charsets.UTF_8))
            mac.update(separator)
            val expected = mac.doFinal(parts[2].toByteArray(Charsets.UTF_8))
            if (!MessageDigest.isEqual(expected, tag)) throw StructureChanged("시간표 응답의 무결성 검증에 실패했어요.")
            // Authenticated legacy hex envelopes are still accepted by the service page.
            if (format != "enc1" && format != expectedFormat) throw StructureChanged("시간표 응답 버전이 변경됐어요.")
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            }
            return decodePlaintext(cipher.doFinal(ciphertext))
        } catch (e: StructureChanged) { throw e.asParseFailure() }
          catch (e: Exception) { throw StructureChanged("암호화된 시간표 응답을 읽을 수 없어요.", e, StructureSource.PARSE) }
    }

    internal fun decodePlaintext(plaintext: ByteArray): String {
        if (!isWellFormedUtf8(plaintext)) {
            // REPORT preserves the decoder's exception and rejects input some Android String constructors accept.
            return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(plaintext)).toString().trimEnd('\u0000')
        }
        var end = plaintext.size
        while (end > 0 && plaintext[end - 1] == 0.toByte()) end--
        return String(plaintext, 0, end, Charsets.UTF_8)
    }

    internal fun decodeCanonicalBase64(value: String): ByteArray {
        require(value.isNotEmpty() && value.length % 4 == 0)
        val decoded = Base64.getDecoder().decode(value)
        if (value.endsWith('=')) {
            val doublePadding = value[value.lastIndex - 1] == '='
            val dataIndex = value.lastIndex - if (doublePadding) 2 else 1
            val digit = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".indexOf(value[dataIndex])
            val unusedBits = if (doublePadding) 0x0f else 0x03
            // The basic decoder checks alphabet and padding placement. Canonical encoding also zeros pad bits.
            require(digit >= 0 && (digit and unusedBits) == 0)
        }
        return decoded
    }

    private fun isWellFormedUtf8(bytes: ByteArray): Boolean {
        var index = 0
        while (index < bytes.size) {
            val lead = bytes[index++].toInt()
            if (lead >= 0) continue
            val unsigned = lead and 0xff
            val continuations = when (unsigned) {
                in 0xc2..0xdf -> 1
                in 0xe0..0xef -> 2
                in 0xf0..0xf4 -> 3
                else -> return false
            }
            if (bytes.size - index < continuations) return false
            val second = bytes[index++].toInt() and 0xff
            // These bounds reject overlong encodings, surrogate code points and values above U+10FFFF.
            val minimum = when (unsigned) {
                0xe0 -> 0xa0
                0xf0 -> 0x90
                else -> 0x80
            }
            val maximum = when (unsigned) {
                0xed -> 0x9f
                0xf4 -> 0x8f
                else -> 0xbf
            }
            if (second !in minimum..maximum) return false
            repeat(continuations - 1) {
                if ((bytes[index++].toInt() and 0xc0) != 0x80) return false
            }
        }
        return true
    }

    private fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
