package com.example.myapplication.features.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max

/** Encodes picked campsite and profile images for inline Firestore storage and decodes them for display. */
internal object PhotoCodec {
    private const val JPEG_QUALITY = 70
    /** Encoded size ceiling that leaves room for other fields in the Firestore document. */
    private const val MAX_ENCODED_LENGTH = 700_000

    /**
     * Reads a picked image, downscales it, and applies any supported EXIF orientation before JPEG compression.
     * Performs synchronous content I/O and decoding. Call it from a background dispatcher.
     *
     * @param context Context whose content resolver can open [uri].
     * @param uri Picker URI to read.
     * @param maxSide Positive maximum width or height in pixels. Smaller images retain their dimensions.
     * @return Single-line Base64 JPEG, or `null` on read or encoding failure or if the result exceeds [MAX_ENCODED_LENGTH].
     */
    fun encode(context: Context, uri: Uri, maxSide: Int): String? {
        return try {
            val resolver = context.contentResolver

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > maxSide * 2) sample *= 2

            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null

            val scale = maxSide.toFloat() / max(decoded.width, decoded.height)
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else decoded

            val orientation = try {
                resolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                }
            } catch (_: IOException) {
                null
            }
            val transform = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> {
                        setRotate(90f)
                        postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> {
                        setRotate(-90f)
                        postScale(-1f, 1f)
                    }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
                }
            }
            val bitmap = if (transform.isIdentity) scaled else {
                Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, transform, true)
            }
            val out = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) return null
            val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            if (encoded.length > MAX_ENCODED_LENGTH) null else encoded
        } catch (e: Exception) {
            null
        }
    }

    /** Turns a Base64 photo string back into a Bitmap, or null if empty or invalid. */
    fun decode(photo: String): Bitmap? {
        if (photo.isEmpty()) return null
        return try {
            val bytes = Base64.decode(photo, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        }
    }
}
