package com.example.myapplication.backEnd.features.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * Turns text into a QR code pattern using the ZXing core library.
 *
 * Returns a [BitMatrix] (a grid of dark and light squares) rather than an Android image,
 * so it has no Android dependency and can be unit-tested. The UI converts the matrix
 * into an image (see CampsiteQrCode).
 *
 * Uses [ZXing Core 3.5.3](https://github.com/zxing/zxing/releases/tag/zxing-3.5.3) by the ZXing contributors,
 * released January 31, 2024, under the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).
 *
 * Claude (Anthropic) assisted with implementing the campsite QR encoder in November 2026.
 */
object QrCodeEncoder {

    /**
     * Encodes text as a square QR code.
     *
     * @param text The text to encode.
     * @param size Requested width and height in pixels. ZXing can return a larger matrix if needed.
     * @return A square matrix of dark and light modules, including a quiet border.
     * @throws IllegalArgumentException if the text is empty or the size isn't positive.
     */
    fun encode(text: String, size: Int = 512): BitMatrix {
        require(text.isNotEmpty()) { "Nothing to encode." }
        require(size > 0) { "Size must be positive." }

        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            // Medium error correction lets the scanner recover from some data damage.
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            // Quiet border around the code, in squares
            EncodeHintType.MARGIN to 2
        )
        return QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    }
}