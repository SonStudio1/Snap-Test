package com.example.data.pdf

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * Pure-JVM PDF byte inspector for checking magic headers, encryption markers,
 * image-only scans, and extracting readable text operators from PDF streams.
 */
object PdfTextExtractor {

    private const val MAX_INFLATED_BYTES = 2 * 1024 * 1024
    private const val MAX_EXTRACTED_CHARS = 16_000

    data class InspectionSummary(
        val hasPdfHeader: Boolean,
        val isEncrypted: Boolean,
        val hasTextOperators: Boolean,
        val hasImageXObjects: Boolean,
        val hasFontObjects: Boolean,
        val extractedText: String,
    )

    fun inspectBytes(bytes: ByteArray): InspectionSummary {
        if (bytes.size < 5) {
            return InspectionSummary(
                hasPdfHeader = false,
                isEncrypted = false,
                hasTextOperators = false,
                hasImageXObjects = false,
                hasFontObjects = false,
                extractedText = "",
            )
        }

        // Allow leading UTF-8 BOM or whitespace before %PDF-
        val headerWindow = String(bytes, 0, minOf(bytes.size, 64), Charsets.ISO_8859_1)
        val hasPdfHeader = headerWindow.contains("%PDF-")
        if (!hasPdfHeader) {
            return InspectionSummary(
                hasPdfHeader = false,
                isEncrypted = false,
                hasTextOperators = false,
                hasImageXObjects = false,
                hasFontObjects = false,
                extractedText = "",
            )
        }

        val latin1 = String(bytes, Charsets.ISO_8859_1)
        val isEncrypted = latin1.contains("/Encrypt") &&
            (latin1.contains("/Filter") || latin1.contains("/O ") || latin1.contains("/U "))
        val hasImageXObjects = latin1.contains("/Subtype /Image") || latin1.contains("/Subtype/Image")
        val hasFontObjects = latin1.contains("/Type /Font") || latin1.contains("/Type/Font")

        val extracted = StringBuilder()
        var foundTextOp = false

        // 1. Check uncompressed literal text operators directly
        extractLiteralTextOperators(latin1, extracted).also { if (it) foundTextOp = true }

        // 2. Inflate FlateDecode streams safely to inspect compressed content streams
        if (extracted.length < MAX_EXTRACTED_CHARS) {
            var searchIndex = 0
            while (searchIndex < latin1.length && extracted.length < MAX_EXTRACTED_CHARS) {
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
                    val inflated = tryInflate(bytes, dataStart, streamEnd - dataStart)
                    if (inflated != null) {
                        val text = String(inflated, Charsets.ISO_8859_1)
                        if (extractLiteralTextOperators(text, extracted)) {
                            foundTextOp = true
                        }
                    }
                }
                searchIndex = streamEnd + 9
            }
        }

        val cleanedText = extracted
            .toString()
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_EXTRACTED_CHARS)

        return InspectionSummary(
            hasPdfHeader = true,
            isEncrypted = isEncrypted,
            hasTextOperators = foundTextOp || cleanedText.isNotBlank(),
            hasImageXObjects = hasImageXObjects,
            hasFontObjects = hasFontObjects,
            extractedText = cleanedText,
        )
    }

    private fun extractLiteralTextOperators(source: String, out: StringBuilder): Boolean {
        var found = false
        val tjRegex = Regex("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)\\s*Tj")
        tjRegex.findAll(source).forEach { match ->
            if (out.length >= MAX_EXTRACTED_CHARS) return@forEach
            val decoded = unescapePdfString(match.groupValues[1])
            if (decoded.any { it.isLetterOrDigit() }) {
                out.append(decoded).append(' ')
                found = true
            }
        }

        val arrayTjRegex = Regex("\\[(.*?)\\]\\s*TJ", setOf(RegexOption.DOT_MATCHES_ALL))
        val innerParenRegex = Regex("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)")
        arrayTjRegex.findAll(source).forEach { arrayMatch ->
            if (out.length >= MAX_EXTRACTED_CHARS) return@forEach
            val block = arrayMatch.groupValues[1]
            innerParenRegex.findAll(block).forEach { part ->
                val decoded = unescapePdfString(part.groupValues[1])
                if (decoded.isNotEmpty()) {
                    out.append(decoded)
                    found = true
                }
            }
            out.append(' ')
        }
        return found
    }

    private fun unescapePdfString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                when (val next = raw[i + 1]) {
                    'n' -> sb.append(' ')
                    'r' -> sb.append(' ')
                    't' -> sb.append(' ')
                    '(', ')', '\\' -> sb.append(next)
                    else -> sb.append(next)
                }
                i += 2
            } else {
                if (c.code in 32..126) sb.append(c) else sb.append(' ')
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
            while (!inflater.finished() && output.size() < MAX_INFLATED_BYTES) {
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
