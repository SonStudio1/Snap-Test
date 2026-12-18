package com.example.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.example.domain.model.LocalizedText
import com.example.domain.model.StudyImageInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

sealed interface ImageBatchValidationResult {
    data class Valid(val items: List<StudyImageInfo>) : ImageBatchValidationResult
    data class Invalid(val localizedMessage: LocalizedText) : ImageBatchValidationResult
}

/**
 * Reads, downscales, and JPEG-compresses one or more picked study photos purely in memory
 * so multi-page notes upload quickly even on weak networks and wipe cleanly on reset.
 */
class StudyImageInspector(
    private val context: Context,
) {
    companion object {
        const val MAX_IMAGES = 8
        const val MAX_RAW_IMAGE_BYTES = 20L * 1024L * 1024L
        const val MAX_DIMENSION_PX = 1280
        const val MAX_PER_IMAGE_COMPRESSED_BYTES = 450 * 1024
        const val MAX_TOTAL_BATCH_BYTES = 3_500_000L
        private const val THUMBNAIL_MAX_PX = 180
    }

    suspend fun inspectBatch(
        uris: List<Uri>,
        existingItems: List<StudyImageInfo> = emptyList(),
    ): ImageBatchValidationResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext ImageBatchValidationResult.Valid(existingItems)
        }

        val existingUris = existingItems.mapTo(mutableSetOf()) { it.uriString }
        val uniqueNewUris = uris.distinctBy { it.toString() }.filter { it.toString() !in existingUris }
        if (uniqueNewUris.isEmpty()) {
            return@withContext ImageBatchValidationResult.Valid(existingItems)
        }

        val remainingSlots = (MAX_IMAGES - existingItems.size).coerceAtLeast(0)
        if (remainingSlots == 0) {
            return@withContext ImageBatchValidationResult.Invalid(
                LocalizedText(
                    en = "You can attach up to $MAX_IMAGES images per quiz. Remove an image to add another.",
                    ar = "يمكنك إرفاق ما يصل إلى $MAX_IMAGES صور لكل اختبار. احذف صورة لإضافة أخرى.",
                )
            )
        }

        val toProcess = uniqueNewUris.take(remainingSlots)
        val processed = mutableListOf<StudyImageInfo>()
        var runningTotalBytes = existingItems.sumOf { it.compressedSizeBytes }

        for ((idx, uri) in toProcess.withIndex()) {
            when (val single = inspectSingle(uri, existingItems.size + idx + 1)) {
                is SingleImageResult.Error -> {
                    return@withContext ImageBatchValidationResult.Invalid(single.message)
                }
                is SingleImageResult.Success -> {
                    if (runningTotalBytes + single.info.compressedSizeBytes > MAX_TOTAL_BATCH_BYTES) {
                        return@withContext ImageBatchValidationResult.Invalid(
                            LocalizedText(
                                en = "The selected photos exceed the 3.5 MB fast-upload batch limit. Try selecting fewer images.",
                                ar = "تتجاوز الصور المحددة حد الرفع السريع (3.5 ميجابايت). يرجى اختيار عدد أقل من الصور.",
                            )
                        )
                    }
                    runningTotalBytes += single.info.compressedSizeBytes
                    processed.add(single.info)
                }
            }
        }

        ImageBatchValidationResult.Valid(existingItems + processed)
    }

    private sealed interface SingleImageResult {
        data class Success(val info: StudyImageInfo) : SingleImageResult
        data class Error(val message: LocalizedText) : SingleImageResult
    }

    private fun openImageStream(uri: Uri): InputStream? {
        val resolver = context.contentResolver
        val direct = runCatching { resolver.openInputStream(uri) }.getOrNull()
        if (direct != null) return direct

        val pfd: ParcelFileDescriptor? = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd != null) {
            return ParcelFileDescriptor.AutoCloseInputStream(pfd)
        }
        return null
    }

    private fun inspectSingle(uri: Uri, ordinal: Int): SingleImageResult {
        return try {
            val resolver = context.contentResolver
            val mimeType = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
            if (mimeType.isNotBlank() && !mimeType.startsWith("image/", ignoreCase = true)) {
                return SingleImageResult.Error(
                    LocalizedText(
                        en = "One of the selected files is not an image.",
                        ar = "أحد الملفات المحددة ليس صورة صالحة.",
                    )
                )
            }

            var displayName = "photo_$ordinal.jpg"
            var reportedSize = -1L
            runCatching {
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
            }

            if (reportedSize == 0L) {
                return SingleImageResult.Error(
                    LocalizedText(
                        en = "One of the selected images is empty (0 bytes).",
                        ar = "إحدى الصور المحددة فارغة (0 بايت).",
                    )
                )
            }
            if (reportedSize > MAX_RAW_IMAGE_BYTES) {
                return SingleImageResult.Error(
                    LocalizedText(
                        en = "One of the selected images is larger than 20 MB. Please pick a smaller photo.",
                        ar = "إحدى الصور المحددة أكبر من 20 ميجابايت. يرجى اختيار صورة أصغر.",
                    )
                )
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openImageStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return SingleImageResult.Error(
                LocalizedText(
                    en = "Could not open one of the selected images. Please pick it from your gallery or device storage.",
                    ar = "تعذر فتح إحدى الصور المحددة. جرّب اختيارها من المعرض أو ملفات الجهاز.",
                )
            )

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return SingleImageResult.Error(
                    LocalizedText(
                        en = "One of the selected images could not be decoded.",
                        ar = "تعذرت قراءة إحدى الصور المحددة أو أنها تالفة.",
                    )
                )
            }

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION_PX)
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }

            val decoded = openImageStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return SingleImageResult.Error(
                LocalizedText(
                    en = "Failed to load one of the selected images into memory.",
                    ar = "تعذر تحميل إحدى الصور المحددة.",
                )
            )

            var scaled: Bitmap? = null
            var thumb: Bitmap? = null
            try {
                scaled = scaleDownIfNeeded(decoded, MAX_DIMENSION_PX)
                val compressed = compressToBudget(scaled, MAX_PER_IMAGE_COMPRESSED_BYTES)

                thumb = scaleDownIfNeeded(scaled, THUMBNAIL_MAX_PX)
                val thumbStream = ByteArrayOutputStream()
                thumb.compress(Bitmap.CompressFormat.JPEG, 72, thumbStream)
                val thumbnailBytes = thumbStream.toByteArray()

                SingleImageResult.Success(
                    StudyImageInfo(
                        id = UUID.randomUUID().toString(),
                        uriString = uri.toString(),
                        fileName = displayName,
                        originalSizeBytes = if (reportedSize > 0L) reportedSize else compressed.size.toLong(),
                        compressedBytes = compressed,
                        width = scaled.width,
                        height = scaled.height,
                        thumbnailBytes = thumbnailBytes,
                    )
                )
            } finally {
                if (thumb != null && thumb !== scaled && !thumb.isRecycled) {
                    thumb.recycle()
                }
                if (scaled != null && scaled !== decoded && !scaled.isRecycled) {
                    scaled.recycle()
                }
                if (!decoded.isRecycled) {
                    decoded.recycle()
                }
            }
        } catch (_: SecurityException) {
            SingleImageResult.Error(
                LocalizedText(
                    en = "Permission to read one of the selected images was denied.",
                    ar = "تم رفض الإذن لقراءة إحدى الصور المحددة.",
                )
            )
        } catch (_: OutOfMemoryError) {
            SingleImageResult.Error(
                LocalizedText(
                    en = "One of the selected images has too high resolution. Try picking fewer or smaller photos.",
                    ar = "دقة إحدى الصور عالية جداً. جرّب اختيار صور أصغر أو عدداً أقل.",
                )
            )
        } catch (_: Exception) {
            SingleImageResult.Error(
                LocalizedText(
                    en = "Could not process one of the selected images. Please try another photo.",
                    ar = "تعذرت معالجة إحدى الصور المحددة. يرجى اختيار صورة أخرى.",
                )
            )
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var inSampleSize = 1
        val largest = max(width, height)
        if (largest > maxDim) {
            while ((largest / inSampleSize) > maxDim * 2) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val largest = max(bitmap.width, bitmap.height)
        if (largest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / largest.toFloat()
        val targetWidth = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val targetHeight = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
    }

    private fun compressToBudget(bitmap: Bitmap, maxBytes: Int): ByteArray {
        val qualities = intArrayOf(80, 68, 56, 44)
        var best = ByteArray(0)
        for (quality in qualities) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            best = out.toByteArray()
            if (best.size <= maxBytes) {
                return best
            }
        }
        return best
    }
}
