package com.example.myapplication.campsite

import com.example.myapplication.backEnd.features.qr.QrCodeEncoder
import com.example.myapplication.features.campsite.CampsiteQrLink
import com.example.myapplication.features.campsite.CampsiteScanResult
import com.example.myapplication.features.campsite.resolveCampsiteScan
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for campsite QR codes (US 02.02.01, US 01.12.01).
 *
 * Covers the link stored in a code, reading it back, deciding what a scan means,
 * and a full round trip: generate a real QR image, decode it with ZXing, and check
 * it leads to the right campsite. No device or camera needed.
 *
 * Claude (Anthropic) assisted with writing tests for QR payloads, encoding and decoding,
 * and scan outcomes in November 2026.
 */
class CampsiteQrLinkTest {

    /** Reads a QR pattern back to text, the same way a scanner would. */
    private fun decode(matrix: BitMatrix): String {
        val pixels = IntArray(matrix.width * matrix.height) { index ->
            if (matrix.get(index % matrix.width, index / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val source = RGBLuminanceSource(matrix.width, matrix.height, pixels)
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    // ---------------------------------------------------------------
    // The link inside a code
    // ---------------------------------------------------------------

    @Test
    fun linkHasPrefixAndEncodedName() {
        assertEquals("fidget://campsite/Pine%20Ridge", CampsiteQrLink.forCampsite("Pine Ridge"))
    }

    @Test
    fun differentCampsitesGetDifferentLinks() {
        assertNotEquals(CampsiteQrLink.forCampsite("Pine Ridge"), CampsiteQrLink.forCampsite("Lakeview"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankNameIsRejected() {
        CampsiteQrLink.forCampsite("   ")
    }

    @Test(expected = IllegalArgumentException::class)
    fun nameWithSlashIsRejected() {
        CampsiteQrLink.forCampsite("a/b")
    }

    @Test
    fun linkReadsBackToTheSameName() {
        for (name in listOf("Pine Ridge", "Lakeview", "Bow Valley #3", "Café & Co", "Name+Plus", "100% Wild")) {
            assertEquals(name, CampsiteQrLink.campsiteNameFrom(CampsiteQrLink.forCampsite(name)))
        }
    }

    @Test
    fun surroundingSpacesAreIgnored() {
        assertEquals("Lakeview", CampsiteQrLink.campsiteNameFrom("  fidget://campsite/Lakeview \n"))
    }

    /** Rejects unrelated schemes and authorities, blank names, malformed escapes, and IDs containing a literal or encoded slash. */
    @Test
    fun otherCodesAreNotCampsiteCodes() {
        assertNull(CampsiteQrLink.campsiteNameFrom(null))
        assertNull(CampsiteQrLink.campsiteNameFrom(""))
        assertNull(CampsiteQrLink.campsiteNameFrom("https://example.com"))
        assertNull(CampsiteQrLink.campsiteNameFrom("Lakeview"))
        assertNull(CampsiteQrLink.campsiteNameFrom("fidget://campsite/"))
        assertNull(CampsiteQrLink.campsiteNameFrom("fidget://campsite/a/b"))
        assertNull(CampsiteQrLink.campsiteNameFrom("fidget://campsite/a%2Fb"))
        assertNull(CampsiteQrLink.campsiteNameFrom("fidget://campsite/%20%20"))
        assertNull(CampsiteQrLink.campsiteNameFrom("fidget://campsite/%ZZ"))
        assertNull(CampsiteQrLink.campsiteNameFrom("fidget://lottery/Lakeview"))
    }

    // ---------------------------------------------------------------
    // Real QR images
    // ---------------------------------------------------------------

    /** Encodes real QR matrices, decodes them with ZXing, and checks the recovered campsite names. */
    @Test
    fun eachCodeOpensTheCorrectCampsite() {
        for (name in listOf("Pine Ridge", "Lakeview", "Café & Co")) {
            val scanned = decode(QrCodeEncoder.encode(CampsiteQrLink.forCampsite(name)))
            assertEquals(name, CampsiteQrLink.campsiteNameFrom(scanned))
        }
    }

    @Test
    fun differentCampsitesHaveDifferentCodes() {
        val first = QrCodeEncoder.encode(CampsiteQrLink.forCampsite("Pine Ridge"))
        val second = QrCodeEncoder.encode(CampsiteQrLink.forCampsite("Lakeview"))

        assertNotEquals(first, second)
    }

    @Test
    fun sameCampsiteAlwaysGetsTheSameCode() {
        val first = QrCodeEncoder.encode(CampsiteQrLink.forCampsite("Pine Ridge"))
        val second = QrCodeEncoder.encode(CampsiteQrLink.forCampsite("Pine Ridge"))

        assertEquals(first, second)
    }

    @Test
    fun codeHasRequestedSize() {
        val matrix = QrCodeEncoder.encode(CampsiteQrLink.forCampsite("Lakeview"), size = 300)

        assertEquals(300, matrix.width)
        assertEquals(300, matrix.height)
    }

    // ---------------------------------------------------------------
    // What a scan means
    // ---------------------------------------------------------------

    private val existing = setOf("Lakeview")
    private val exists: (String) -> Boolean = { it in existing }

    @Test
    fun validCodeForExistingCampsiteIsFound() {
        assertEquals(
            CampsiteScanResult.Found("Lakeview"),
            resolveCampsiteScan(CampsiteQrLink.forCampsite("Lakeview"), exists)
        )
    }

    @Test
    fun validCodeForDeletedCampsiteIsMissing() {
        assertEquals(
            CampsiteScanResult.CampsiteMissing("Old Camp"),
            resolveCampsiteScan(CampsiteQrLink.forCampsite("Old Camp"), exists)
        )
    }

    @Test
    fun otherQrCodeIsNotACampsiteCode() {
        assertEquals(CampsiteScanResult.NotACampsiteCode, resolveCampsiteScan("https://example.com", exists))
    }

    @Test
    fun nothingScannedIsCancelled() {
        assertEquals(CampsiteScanResult.Cancelled, resolveCampsiteScan(null, exists))
    }

    @Test
    fun refusedCameraPermissionIsReported() {
        assertEquals(
            CampsiteScanResult.CameraPermissionDenied,
            resolveCampsiteScan(null, exists, permissionDenied = true)
        )
    }

    /** A syntactically valid link can resolve before the caller has a campsite catalog. */
    @Test
    fun withoutExistenceCheckValidCodesAreFound() {
        val result = resolveCampsiteScan(CampsiteQrLink.forCampsite("Anything"), campsiteExists = null)

        assertTrue(result is CampsiteScanResult.Found)
    }
}