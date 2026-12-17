package com.example.data.pdf

import com.example.domain.model.StudyLanguage
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Fast, non-backtracking PDF byte inspector for header verification, encryption
 * checks, scan detection, bounded text extraction, and Arabic/English detection.
 */
object PdfTextExtractor {

    private const val MAX_STREAMS_TO_INFLATE = 48
    private const val MAX_SINGLE_STREAM_INFLATED_BYTES = 256 * 1024
    private const val MAX_TOTAL_INFLATED_BYTES = 1536 * 1024
    private const val MAX_EXTRACTED_CHARS = 20_000
    private const val MAX_INSPECT_TIME_MS = 450L

    data class InspectionSummary(
        val hasPdfHeader: Boolean,
        val isEncrypted: Boolean,
        val hasTextOperators: Boolean,
        val hasImageXObjects: Boolean,
        val hasFontObjects: Boolean,
        val extractedText: String,
        val detectedLanguage: StudyLanguage,
        val hasCleanReadableText: Boolean = isCleanReadableText(extractedText),
    )

    fun inspectBytes(bytes: ByteArray, fileNameHint: String = ""): InspectionSummary {
        if (bytes.size < 5) {
            return InspectionSummary(
                hasPdfHeader = false,
                isEncrypted = false,
                hasTextOperators = false,
                hasImageXObjects = false,
                hasFontObjects = false,
                extractedText = "",
                detectedLanguage = StudyLanguage.AUTO,
            )
        }

        val headerWindow = String(bytes, 0, minOf(bytes.size, 64), Charsets.ISO_8859_1)
        if (!headerWindow.contains("%PDF-")) {
            return InspectionSummary(
                hasPdfHeader = false,
                isEncrypted = false,
                hasTextOperators = false,
                hasImageXObjects = false,
                hasFontObjects = false,
                extractedText = "",
                detectedLanguage = StudyLanguage.AUTO,
            )
        }

        val latin1 = String(bytes, Charsets.ISO_8859_1)
        val isEncrypted = latin1.contains("/Encrypt") &&
            (latin1.contains("/Filter") || latin1.contains("/O ") || latin1.contains("/U "))
        val hasImageXObjects = latin1.contains("/Subtype /Image") || latin1.contains("/Subtype/Image")
        val hasFontObjects = latin1.contains("/Type /Font") || latin1.contains("/Type/Font")

        val extracted = StringBuilder(4096)
        var foundTextOp = false
        val startTime = System.currentTimeMillis()

        // 1. Scan uncompressed literal/hex text operators linearly (bounded to first 512 KB of raw latin1)
        val rawScanSlice = if (latin1.length > 512 * 1024) latin1.substring(0, 512 * 1024) else latin1
        if (scanPdfContentLinear(rawScanSlice, extracted)) {
            foundTextOp = true
        }

        // 2. Inflate bounded FlateDecode streams with strict stream, byte, and time budgets
        var streamsInspected = 0
        var totalInflatedBytes = 0
        var searchIndex = 0

        while (
            searchIndex < latin1.length &&
            streamsInspected < MAX_STREAMS_TO_INFLATE &&
            totalInflatedBytes < MAX_TOTAL_INFLATED_BYTES &&
            extracted.length < MAX_EXTRACTED_CHARS &&
            (System.currentTimeMillis() - startTime) < MAX_INSPECT_TIME_MS
        ) {
            val streamStart = latin1.indexOf("stream", searchIndex)
            if (streamStart == -1) break
            val streamEnd = latin1.indexOf("endstream", streamStart + 6)
            if (streamEnd == -1) break

            val headerSnippetStart = (streamStart - 220).coerceAtLeast(0)
            val dictSnippet = latin1.substring(headerSnippetStart, streamStart)
            val dataStart = when {
                streamStart + 7 < bytes.size && bytes[streamStart + 6] == '\r'.code.toByte() && bytes[streamStart + 7] == '\n'.code.toByte() -> streamStart + 8
                streamStart + 6 < bytes.size && bytes[streamStart + 6] == '\n'.code.toByte() -> streamStart + 7
                else -> streamStart + 6
            }

            if (dataStart < streamEnd && dictSnippet.contains("FlateDecode")) {
                streamsInspected++
                val inflated = tryInflate(bytes, dataStart, streamEnd - dataStart)
                if (inflated != null) {
                    totalInflatedBytes += inflated.size
                    val content = String(inflated, Charsets.ISO_8859_1)
                    if (scanPdfContentLinear(content, extracted)) {
                        foundTextOp = true
                    }
                }
            }
            searchIndex = streamEnd + 9
        }

        val cleanedText = extracted
            .toString()
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_EXTRACTED_CHARS)

        val detectedLanguage = detectLanguage(cleanedText, fileNameHint)

        return InspectionSummary(
            hasPdfHeader = true,
            isEncrypted = isEncrypted,
            hasTextOperators = foundTextOp || cleanedText.isNotBlank(),
            hasImageXObjects = hasImageXObjects,
            hasFontObjects = hasFontObjects,
            extractedText = cleanedText,
            detectedLanguage = detectedLanguage,
        )
    }

    /**
     * Detects Arabic vs English based on Unicode script counts in extracted text
     * (and filename hint if text extraction was sparse due to CID font encoding).
     */
    fun detectLanguage(text: String, fileNameHint: String = ""): StudyLanguage {
        var arabicCount = 0
        var latinCount = 0

        fun countChars(source: String) {
            for (ch in source) {
                if (isArabicChar(ch)) {
                    arabicCount++
                } else if (ch in 'A'..'Z' || ch in 'a'..'z') {
                    latinCount++
                }
            }
        }

        countChars(text)
        if (arabicCount == 0 && latinCount < 20) {
            countChars(fileNameHint)
        }

        return when {
            arabicCount >= 8 && arabicCount * 2 >= latinCount -> StudyLanguage.ARABIC
            arabicCount > 0 && latinCount == 0 -> StudyLanguage.ARABIC
            latinCount >= 20 -> StudyLanguage.ENGLISH
            else -> StudyLanguage.AUTO
        }
    }

    fun isArabicChar(ch: Char): Boolean {
        val code = ch.code
        return code in 0x0600..0x06FF ||
            code in 0x0750..0x077F ||
            code in 0x08A0..0x08FF ||
            code in 0xFB50..0xFDFF ||
            code in 0xFE70..0xFEFF
    }

    fun isCleanReadableText(text: String): Boolean {
        if (text.length < 450) return false
        var letters = 0
        var weirdSymbols = 0
        for (ch in text) {
            when {
                ch.isLetter() || isArabicChar(ch) -> letters++
                ch.isDigit() || ch.isWhitespace() -> Unit
                ch in ".,;:?!-()[]'\"/%+=*&@#$<>«»،؛؟" -> Unit
                else -> weirdSymbols++
            }
        }
        return letters >= 320 && weirdSymbols * 10 <= text.length
    }

    /**
     * Single-pass linear scanner for PDF text operators `(..) Tj`, `[..] TJ`, and
     * UTF-16BE / Unicode `<..> Tj` without any backtracking regexes.
     */
    private fun scanPdfContentLinear(source: String, out: StringBuilder): Boolean {
        var found = false
        var i = 0
        val n = source.length

        while (i < n && out.length < MAX_EXTRACTED_CHARS) {
            when (source[i]) {
                '(' -> {
                    val end = findClosingParen(source, i + 1)
                    if (end == -1) break
                    val lookaheadEnd = (end + 12).coerceAtMost(n)
                    val trailing = source.substring(end + 1, lookaheadEnd)
                    if (trailing.contains("Tj") || trailing.contains("'")) {
                        val decoded = unescapePdfString(source.substring(i + 1, end))
                        if (decoded.any { it.isLetterOrDigit() || isArabicChar(it) }) {
                            out.append(decoded).append(' ')
                            found = true
                        }
                    }
                    i = end + 1
                }

                '[' -> {
                    val maxEnd = (i + 2048).coerceAtMost(n)
                    var closeBracket = -1
                    var k = i + 1
                    while (k < maxEnd) {
                        if (source[k] == ']') {
                            closeBracket = k
                            break
                        }
                        k++
                    }
                    if (closeBracket != -1) {
                        val lookaheadEnd = (closeBracket + 10).coerceAtMost(n)
                        val trailing = source.substring(closeBracket + 1, lookaheadEnd)
                        if (trailing.contains("TJ")) {
                            val block = source.substring(i + 1, closeBracket)
                            val beforeLen = out.length
                            extractStringsFromArrayBlock(block, out)
                            if (out.length > beforeLen) {
                                out.append(' ')
                                found = true
                            }
                        }
                        i = closeBracket + 1
                    } else {
                        // Skip ahead to avoid rescanning unclosed '[' sequences
                        i = maxEnd
                    }
                }

                '<' -> {
                    if (i + 1 < n && source[i + 1] != '<') {
                        val maxEnd = (i + 1024).coerceAtMost(n)
                        var end = -1
                        var k = i + 1
                        while (k < maxEnd) {
                            if (source[k] == '>') {
                                end = k
                                break
                            }
                            k++
                        }
                        if (end != -1) {
                            val lookaheadEnd = (end + 10).coerceAtMost(n)
                            val trailing = source.substring(end + 1, lookaheadEnd)
                            if (trailing.contains("Tj")) {
                                val decoded = decodeHexPdfString(source.substring(i + 1, end))
                                if (decoded.any { it.isLetterOrDigit() || isArabicChar(it) }) {
                                    out.append(decoded).append(' ')
                                    found = true
                                }
                            }
                            i = end + 1
                        } else {
                            i = maxEnd
                        }
                    } else {
                        i += 2
                    }
                }

                else -> i++
            }
        }
        return found
    }

    private fun extractStringsFromArrayBlock(block: String, out: StringBuilder) {
        var i = 0
        val n = block.length
        while (i < n && out.length < MAX_EXTRACTED_CHARS) {
            when (block[i]) {
                '(' -> {
                    val end = findClosingParen(block, i + 1)
                    if (end == -1) break
                    val decoded = unescapePdfString(block.substring(i + 1, end))
                    if (decoded.isNotEmpty()) out.append(decoded)
                    i = end + 1
                }
                '<' -> {
                    val end = block.indexOf('>', i + 1)
                    if (end == -1) break
                    val decoded = decodeHexPdfString(block.substring(i + 1, end))
                    if (decoded.isNotEmpty()) out.append(decoded)
                    i = end + 1
                }
                else -> i++
            }
        }
    }

    private fun findClosingParen(source: String, start: Int): Int {
        var depth = 1
        var i = start
        while (i < source.length) {
            when (source[i]) {
                '\\' -> i += 2
                '(' -> {
                    depth++
                    i++
                }
                ')' -> {
                    depth--
                    if (depth == 0) return i
                    i++
                }
                else -> i++
            }
        }
        return -1
    }

    private fun decodeHexPdfString(rawHex: String): String {
        val hex = rawHex.filter { !it.isWhitespace() }
        if (hex.length < 4 || hex.length % 2 != 0) return ""
        return try {
            val bytes = ByteArray(hex.length / 2) { idx ->
                hex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
            if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            } else {
                // Check if UTF-16BE without BOM (e.g. Arabic 06xx or Latin 00xx pairs)
                val looksUtf16 = bytes.size >= 4 && bytes.size % 2 == 0 &&
                    (0 until bytes.size step 2).count { bytes[it] == 0x06.toByte() || bytes[it] == 0x00.toByte() } >= bytes.size / 4
                if (looksUtf16) {
                    String(bytes, Charsets.UTF_16BE)
                } else {
                    ""
                }
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun unescapePdfString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n', 'r', 't' -> sb.append(' ')
                    '(', ')', '\\' -> sb.append(next)
                    else -> sb.append(next)
                }
                i += 2
            } else {
                if (c.code in 32..126 || isArabicChar(c)) sb.append(c) else sb.append(' ')
                i++
            }
        }
        return sb.toString()
    }

    private fun tryInflate(source: ByteArray, offset: Int, length: Int): ByteArray? {
        if (length <= 0 || offset + length > source.size) return null
        val inflater = Inflater()
        return try {
            inflater.setInput(source, offset, length)
            val buffer = ByteArray(4096)
            val output = ByteArrayOutputStream()
            while (!inflater.finished() && output.size() < MAX_SINGLE_STREAM_INFLATED_BYTES) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    output.write(buffer, 0, count)
                }
            }
            output.toByteArray()
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }
}
