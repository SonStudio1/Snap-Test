package com.example.data.pdf

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.formatByteSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

sealed interface PdfValidationResult {
    data class Valid(val info: PdfDocumentInfo) : PdfValidationResult
    data class Invalid(val message: String) : PdfValidationResult
}

class PdfDocumentInspector(
    private val context: Context,
) {
    companion object {
        const val MAX_FILE_SIZE_BYTES = 15L * 1024L * 1024L
        const val MAX_INLINE_UPLOAD_BYTES = 10L * 1024L * 1024L
        private const val MAX_INSPECT_BYTES = 3 * 1024 * 1024
    }

    suspend fun inspect(uri: Uri): PdfValidationResult = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri).orEmpty()
            var displayName = "study-document.pdf"
            var reportedSize = -1L

            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }

            val looksLikePdfMime = mimeType.isBlank() ||
                mimeType.equals("application/pdf", ignoreCase = true) ||
                mimeType.equals("application/x-pdf", ignoreCase = true) ||
                displayName.endsWith(".pdf", ignoreCase = true)

            if (!looksLikePdfMime) {
                return@withContext PdfValidationResult.Invalid(
                    "Unsupported file type ($mimeType). Please pick a .pdf document."
                )
            }

            if (reportedSize == 0L) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF file is empty (0 bytes). Please choose another study document."
                )
            }

            if (reportedSize > MAX_FILE_SIZE_BYTES) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF is ${formatByteSize(reportedSize)}, which exceeds the 15 MB limit for fast processing. Please upload a smaller PDF."
                )
            }

            val readBytes = resolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > MAX_FILE_SIZE_BYTES) {
                        return@withContext PdfValidationResult.Invalid(
                            "This PDF exceeds the 15 MB limit for fast processing. Please upload a smaller PDF."
                        )
                    }
                    if (out.size() < MAX_INSPECT_BYTES) {
                        val toWrite = minOf(read, MAX_INSPECT_BYTES - out.size())
                        out.write(buf, 0, toWrite)
                    } else if (reportedSize > 0L) {
                        // We already have reported size and enough bytes to inspect structure & preview text
                        break
                    }
                }
                if (reportedSize < 0L) reportedSize = total
                out.toByteArray()
            } ?: return@withContext PdfValidationResult.Invalid(
                "Could not open this file. Please try selecting it again."
            )

            if (reportedSize <= 0L || readBytes.isEmpty()) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF file is empty (0 bytes). Please choose a valid study PDF."
                )
            }

            val summary = PdfTextExtractor.inspectBytes(readBytes, fileNameHint = displayName)
            if (!summary.hasPdfHeader) {
                return@withContext PdfValidationResult.Invalid(
                    "This file isn't a valid PDF (missing %PDF header). Please choose an actual PDF."
                )
            }

            if (summary.isEncrypted) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF is password-protected. Please remove the password and upload an unlocked PDF."
                )
            }

            val pageCount = try {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        renderer.pageCount
                    }
                } ?: return@withContext PdfValidationResult.Invalid(
                    "Unable to read PDF pages from this file."
                )
            } catch (_: SecurityException) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF is password-protected or locked. Please unlock it first."
                )
            } catch (_: IOException) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF appears corrupted or unreadable. Please try a different file."
                )
            } catch (_: IllegalArgumentException) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF could not be parsed. Please choose another PDF."
                )
            }

            if (pageCount <= 0) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF contains 0 pages and cannot be used to build a quiz."
                )
            }

            if (summary.hasImageXObjects && !summary.hasTextOperators && !summary.hasFontObjects) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF appears to be scanned/image-only without selectable text. Please upload a text-based PDF."
                )
            }

            if (reportedSize > MAX_INLINE_UPLOAD_BYTES && summary.extractedText.length < 350) {
                return@withContext PdfValidationResult.Invalid(
                    "This PDF (${formatByteSize(reportedSize)}) is too large to send raw and has limited selectable text. Please use a PDF under 10 MB or with embedded text."
                )
            }

            PdfValidationResult.Valid(
                PdfDocumentInfo(
                    uriString = uri.toString(),
                    fileName = displayName,
                    fileSizeBytes = reportedSize,
                    pageCount = pageCount,
                    extractedPreviewText = summary.extractedText,
                    hasSelectableText = summary.hasTextOperators,
                    detectedLanguage = summary.detectedLanguage,
                )
            )
        } catch (_: SecurityException) {
            PdfValidationResult.Invalid("Access to this file was denied. Please pick the PDF again.")
        } catch (e: Exception) {
            PdfValidationResult.Invalid(
                e.localizedMessage ?: "Couldn't read that PDF. Please try another file."
            )
        }
    }

    /**
     * Reads raw PDF bytes (up to MAX_INLINE_UPLOAD_BYTES) only when needed for multimodal
     * Gemini document analysis (e.g. Arabic/CID-encoded PDFs where raw ASCII text extraction
     * didn't capture full content).
     */
    suspend fun readPdfBytesForUpload(uriString: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buf)
                    if (read == -1) break
                    total += read
                    if (total > MAX_INLINE_UPLOAD_BYTES) return@withContext null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        }
    }
}
