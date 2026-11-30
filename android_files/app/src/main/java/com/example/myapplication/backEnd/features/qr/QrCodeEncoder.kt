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
 * Citations:
 * - ZXing ("Zebra Crossing") library, Apache License 2.0, https://github.com/zxing/zxing
 * - Written with help from Claude (Anthropic), November 2026.
 */
object QrCodeEncoder {

    /**
     * Encodes text as a square QR code.
     *
     * @param text The text to encode.
     * @param size Width and height of the result, in squares (pixels when drawn 1:1).
     * @throws IllegalArgumentException if the text is empty or the size isn't positive.
     *
     * major role - central part
     * implements - contains logic for story
     * The user stories this file works with are:
     *
     * US 02.02.01 (system generates a unique QR code that links to the campsite details) | implements
     * US 01.12.01 (view campsite details by scanning the promotional QR code) | major role
     *
     */
    fun encode(text: String, size: Int = 512): BitMatrix {
        require(text.isNotEmpty()) { "Nothing to encode." }
        require(size > 0) { "Size must be positive." }

        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            // Medium error correction: still scans if a corner is slightly damaged
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            // Quiet border around the code, in squares
            EncodeHintType.MARGIN to 2
        )
        return QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    }
}