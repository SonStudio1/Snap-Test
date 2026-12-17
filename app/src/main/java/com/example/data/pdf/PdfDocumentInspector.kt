package com.example.data.pdf

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.LocalizedText
import com.example.domain.model.PdfDocumentInfo
import com.example.domain.model.formatByteSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

sealed interface PdfValidationResult {
    data class Valid(val info: PdfDocumentInfo) : PdfValidationResult
    data class Invalid(val localizedMessage: LocalizedText) : PdfValidationResult
}

class PdfDocumentInspector(
    private val context: Context,
) {
    companion object {
        const val MAX_FILE_SIZE_BYTES = 15L * 1024L * 1024L
        const val MAX_INLINE_UPLOAD_BYTES = 10L * 1024L * 1024L
        private const val MAX_INSPECT_BYTES = 5 * 1024 * 1024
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
                    LocalizedText(
                        en = "Unsupported file type ($mimeType). Please pick a .pdf document.",
                        ar = "نوع الملف غير مدعوم. يرجى اختيار ملف PDF.",
                    )
                )
            }

            if (reportedSize == 0L) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF file is empty (0 bytes). Please choose another study document.",
                        ar = "ملف PDF هذا فارغ (0 بايت). يرجى اختيار ملف دراسة آخر.",
                    )
                )
            }

            if (reportedSize > MAX_FILE_SIZE_BYTES) {
                val formatted = formatByteSize(reportedSize)
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF is $formatted, which exceeds the 15 MB limit for fast processing. Please upload a smaller PDF.",
                        ar = "حجم ملف PDF هذا ($formatted) يتجاوز الحد المسموح 15 ميجابايت للمعالجة السريعة. يرجى اختيار ملف أصغر.",
                    )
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
                            LocalizedText(
                                en = "This PDF exceeds the 15 MB limit for fast processing. Please upload a smaller PDF.",
                                ar = "يتجاوز ملف PDF هذا الحد المسموح 15 ميجابايت للمعالجة السريعة. يرجى اختيار ملف أصغر.",
                            )
                        )
                    }
                    if (out.size() < MAX_INSPECT_BYTES) {
                        val toWrite = minOf(read, MAX_INSPECT_BYTES - out.size())
                        out.write(buf, 0, toWrite)
                    } else if (reportedSize > 0L) {
                        break
                    }
                }
                if (reportedSize < 0L) reportedSize = total
                out.toByteArray()
            } ?: return@withContext PdfValidationResult.Invalid(
                LocalizedText(
                    en = "Could not open this file. Please try selecting it again.",
                    ar = "تعذر فتح هذا الملف. يرجى إعادة اختياره.",
                )
            )

            if (reportedSize <= 0L || readBytes.isEmpty()) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF file is empty (0 bytes). Please choose a valid study PDF.",
                        ar = "ملف PDF هذا فارغ (0 بايت). يرجى اختيار ملف PDF صالح.",
                    )
                )
            }

            val summary = PdfTextExtractor.inspectBytes(readBytes, fileNameHint = displayName)
            if (!summary.hasPdfHeader) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This file isn't a valid PDF (missing %PDF header). Please choose an actual PDF.",
                        ar = "هذا الملف ليس مستند PDF صالحاً. يرجى اختيار ملف PDF حقيقي.",
                    )
                )
            }

            if (summary.isEncrypted) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF is password-protected. Please remove the password and upload an unlocked PDF.",
                        ar = "ملف PDF هذا محمي بكلمة مرور. يرجى إزالة كلمة المرور ورفع ملف غير مقفل.",
                    )
                )
            }

            val pageCount = try {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        renderer.pageCount
                    }
                } ?: return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "Unable to read PDF pages from this file.",
                        ar = "تعذر قراءة صفحات PDF من هذا الملف.",
                    )
                )
            } catch (_: SecurityException) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF is password-protected or locked. Please unlock it first.",
                        ar = "ملف PDF هذا مقفل أو محمي بكلمة مرور. يرجى فتح قفله أولاً.",
                    )
                )
            } catch (_: IOException) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF appears corrupted or unreadable. Please try a different file.",
                        ar = "يبدو أن ملف PDF هذا تالف أو غير قابل للقراءة. يرجى تجربة ملف آخر.",
                    )
                )
            } catch (_: IllegalArgumentException) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF could not be parsed. Please choose another PDF.",
                        ar = "تعذر تحليل ملف PDF هذا. يرجى اختيار ملف آخر.",
                    )
                )
            }

            if (pageCount <= 0) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF contains 0 pages and cannot be used to build a quiz.",
                        ar = "يحتوي ملف PDF هذا على 0 صفحة ولا يمكن إنشاء اختبار منه.",
                    )
                )
            }

            if (summary.hasImageXObjects && !summary.hasTextOperators && !summary.hasFontObjects) {
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF appears to be scanned/image-only without selectable text. Try taking photos of the pages and picking them as images, or upload a text-based PDF.",
                        ar = "يبدو أن ملف PDF هذا ممسوح ضوئياً (صور فقط) بدون نص قابل للتحديد. يمكنك التقاط صور للصفحات واختيارها كصور، أو رفع ملف PDF نصي.",
                    )
                )
            }

            if (reportedSize > MAX_INLINE_UPLOAD_BYTES && !summary.hasCleanReadableText) {
                val formatted = formatByteSize(reportedSize)
                return@withContext PdfValidationResult.Invalid(
                    LocalizedText(
                        en = "This PDF ($formatted) is too large to upload raw and has limited selectable text. Please use a PDF under 10 MB.",
                        ar = "ملف PDF هذا ($formatted) كبير جداً للرفع المباشر ولا يحتوي على نص كافٍ. يرجى استخدام ملف أصغر من 10 ميجابايت.",
                    )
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
                    hasCleanReadableText = summary.hasCleanReadableText,
                )
            )
        } catch (_: SecurityException) {
            PdfValidationResult.Invalid(
                LocalizedText(
                    en = "Access to this file was denied. Please pick the PDF again.",
                    ar = "تم رفض الوصول إلى هذا الملف. يرجى اختيار الملف مرة أخرى.",
                )
            )
        } catch (e: Exception) {
            PdfValidationResult.Invalid(
                LocalizedText(
                    en = e.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: "Couldn't read that PDF. Please try another file.",
                    ar = "تعذرت قراءة ملف PDF هذا. يرجى تجربة ملف آخر.",
                )
            )
        }
    }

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
