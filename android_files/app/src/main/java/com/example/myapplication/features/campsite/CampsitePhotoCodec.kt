package com.example.myapplication.features.campsite

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** Converts between a picker URI, the compact JPEG string stored in [Campsite.photo], and a display bitmap. */
object CampsitePhotoCodec {
    private const val MAX_SIDE = 800
    private const val JPEG_QUALITY = 70
    private const val MAX_ENCODED_LENGTH = 700_000 // well under Firestore's 1 MiB document limit

    /** Shrinks the picked image and returns it as a Base64 JPEG string, or null if it can't be used. */
    fun encode(context: Context, uri: Uri): String? {
        return try {
            val resolver = context.contentResolver

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE * 2) sample *= 2

            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: return null

            val scale = MAX_SIDE.toFloat() / max(decoded.width, decoded.height)
            val bitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded, (decoded.width * scale).toInt(), (decoded.height * scale).toInt(), true
                )
            } else decoded

            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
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