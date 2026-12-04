package io.github.mchany.comciganneo.comcigan

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Base64
import kotlin.random.Random
import kotlin.test.*

class ResponsePlaintextTest {
    private val codes = ComciganParser.serviceCodes(TokenFixtures.page())

    @Test fun `preserves valid characters and trims only trailing NULs`() {
        for (text in listOf("", "\u0000", "ASCII", "한글", "🌙", "\uFEFFx", "\uFFFD", "a\u0000한글\u0000\u0000")) {
            val bytes = text.encodeToByteArray()
            val expected = text.trimEnd('\u0000')
            assertEquals(expected, ComciganResponseDecoder.decodePlaintext(bytes))
            assertEquals(expected, ComciganResponseDecoder.decode(
                TokenFixtures.encrypt(bytes), codes.responseKeyHex, codes.responseFormat,
            ))
        }
    }

    @Test fun `plaintext decoder agrees with strict UTF-8 on generated and boundary inputs`() {
        val random = Random(120)
        val invalid = listOf(
            byteArrayOf(0x80.toByte()), byteArrayOf(0xc0.toByte(), 0x80.toByte()),
            byteArrayOf(0xed.toByte(), 0xa0.toByte(), 0x80.toByte()),
            byteArrayOf(0xf4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte()),
            byteArrayOf(0xf0.toByte(), 0x9f.toByte(), 0x8c.toByte(), 0),
        )
        val boundaries = listOf(0x7f, 0x80, 0x7ff, 0x800, 0xd7ff, 0xe000, 0xffff, 0x10000, 0x10ffff)
            .map { String(Character.toChars(it)).encodeToByteArray() }
        val samples = invalid + boundaries + List(500) { random.nextBytes(random.nextInt(1, 33)) } +
            List(250) { "한글-${random.nextInt()}-🌙-\uFFFD".encodeToByteArray() }
        for (bytes in samples) {
            val expected = runCatching {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString().trimEnd('\u0000')
            }
            if (expected.isSuccess) {
                assertEquals(expected.getOrThrow(), ComciganResponseDecoder.decodePlaintext(bytes))
            } else {
                assertFailsWith<CharacterCodingException> { ComciganResponseDecoder.decodePlaintext(bytes) }
            }
        }
    }

    @Test fun `authenticates before reporting invalid plaintext`() {
        val body = TokenFixtures.encrypt(byteArrayOf(0xf0.toByte(), 0x9f.toByte()))
        fun decode(text: String) = ComciganResponseDecoder.decode(text, codes.responseKeyHex, codes.responseFormat)
        val invalidText = assertFailsWith<StructureChanged> { decode(body) }
        assertEquals(StructureSource.PARSE, invalidText.source)
        assertIs<CharacterCodingException>(invalidText.cause)

        val tag = Base64.getDecoder().decode(body.substringAfterLast(':'))
        tag[0] = (tag[0].toInt() xor 1).toByte()
        val invalidTag = assertFailsWith<StructureChanged> {
            decode(body.substringBeforeLast(':') + ":" + Base64.getEncoder().encodeToString(tag))
        }
        assertEquals(StructureSource.PARSE, invalidTag.source)
        assertEquals("시간표 응답의 무결성 검증에 실패했어요.", invalidTag.message)
    }

    @Test fun `base64 rejects the same noncanonical spellings as reencoding`() {
        val encoder = Base64.getEncoder()
        val decoder = Base64.getDecoder()
        val random = Random(121)
        val canonical = List(200) { encoder.encodeToString(random.nextBytes(it + 1)) }
        val mutations = canonical.flatMap {
            listOf(it.trimEnd('='), "$it=", " $it", it.replaceRange(0, 1, "-"))
        }
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val paddingBits = alphabet.flatMap { char -> listOf("A$char==", "AA$char=") }
        for (value in canonical + mutations + paddingBits + listOf("", "A===", "éAAA", "AA\nA", "ＡＡＡＡ")) {
            val expected = runCatching { decoder.decode(value) }.getOrNull()
                ?.takeIf { value.isNotEmpty() && encoder.encodeToString(it) == value }
            if (expected == null) {
                assertFailsWith<IllegalArgumentException> { ComciganResponseDecoder.decodeCanonicalBase64(value) }
            } else {
                assertContentEquals(expected, ComciganResponseDecoder.decodeCanonicalBase64(value))
            }
        }
    }
}
