package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

/**
 * v1.7.2 stamps burned into exported/shared/printed PDF copies by PdfStrokeAnnotator.
 *
 * The stamp PNG is normally decoded by PDFBox-Android through android.graphics.Bitmap, which
 * does not exist on the host JVM — so these tests inject a pure-PDFBox image loader that builds
 * a raw RGB PDImageXObject (the drawing/matrix path is exactly the production one).
 */
class PdfStampAnnotatorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun resource(name: String): File {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) {
            "missing test resource: $name"
        }
        val out = File(tmp.root, name)
        stream.use { input -> out.outputStream().use { o -> input.copyTo(o) } }
        return out
    }

    private fun fakeLoader(): (File, PDDocument) -> PDImageXObject? = { _, doc ->
        val rgb = ByteArray(4 * 4 * 3) { 0x40 }
        PDImageXObject(doc, ByteArrayInputStream(rgb), COSName.DEVICERGB, 4, 4, 8, PDDeviceRGB.INSTANCE)
    }

    private fun stampsDir(): File {
        val dir = File(tmp.root, "stamps").apply { mkdirs() }
        File(dir, "s1.png").writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5))
        return dir
    }

    @Test
    fun burnsStampImageIntoTheChosenPageAndKeepsOriginalText() {
        val source = resource("sample-korean.pdf")
        val originalLen = source.length()
        val out = File(tmp.root, "stamped.pdf")
        val placement = StampPlacement(page = 1, stampId = "s1", cx = 0.5f, cy = 0.5f, width = 0.26f)
        val stampPages = listOf(emptyList(), listOf(placement))

        val result = PdfStrokeAnnotator.annotate(
            source, emptyList(), out, stampPages, stampsDir(), fakeLoader()
        )
        assertNotNull(result)
        assertTrue(out.isFile && out.length() > 0)
        assertEquals(originalLen, source.length())

        PDDocument.load(out).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val page0Images = doc.getPage(0).resources?.xObjectNames?.count { true } ?: 0
            val page1Images = doc.getPage(1).resources?.xObjectNames?.count { true } ?: 0
            assertEquals("page 1 has no stamp", 0, page0Images)
            assertEquals("page 2 has the stamp image", 1, page1Images)
        }
        // Text stays searchable after the stamp was appended.
        val layout = out.inputStream().use { PdfTextExtractor.extractLayout(it) }
        assertEquals(2, layout.size)
        assertTrue(layout[1].text.contains("담양군 담양읍 무정로 251-38"))
    }

    @Test
    fun burnsStampsTogetherWithPenStrokes() {
        val source = resource("sample-korean.pdf")
        val out = File(tmp.root, "both.pdf")
        val stroke = PenStroke(0, "#D32F2F", 0.008f, listOf(PenPoint(0.1f, 0.1f), PenPoint(0.4f, 0.12f)))
        val stamps = listOf(listOf(StampPlacement(0, "s1", 0.8f, 0.9f, 0.2f)), emptyList())

        val result = PdfStrokeAnnotator.annotate(
            source, listOf(listOf(stroke)), out, stamps, stampsDir(), fakeLoader()
        )
        assertNotNull(result)
        PDDocument.load(out).use { doc ->
            assertEquals(2, doc.numberOfPages)
            val page0Images = doc.getPage(0).resources?.xObjectNames?.count { true } ?: 0
            assertEquals(1, page0Images)
        }
    }

    @Test
    fun skipsMissingStampFilesAndBrokenSourcesSafely() {
        val source = resource("sample-korean.pdf")
        val out = File(tmp.root, "missing.pdf")
        val placement = StampPlacement(page = 0, stampId = "s9", cx = 0.5f, cy = 0.5f, width = 0.2f)
        val result = PdfStrokeAnnotator.annotate(
            source, emptyList(), out, listOf(listOf(placement)), stampsDir(), fakeLoader()
        )
        assertNotNull(result)
        PDDocument.load(out).use { doc ->
            assertEquals(0, doc.getPage(0).resources?.xObjectNames?.count { true } ?: 0)
        }

        val bad = File(tmp.root, "broken.pdf").apply { writeText("not a pdf") }
        val out2 = File(tmp.root, "out2.pdf")
        assertNull(
            PdfStrokeAnnotator.annotate(
                bad, emptyList(), out2,
                listOf(listOf(StampPlacement(0, "s1", 0.5f, 0.5f, 0.2f))), stampsDir(), fakeLoader()
            )
        )
    }

    @Test
    fun stampIdWithPathTraversalIsIgnored() {
        val source = resource("sample-korean.pdf")
        val out = File(tmp.root, "safe.pdf")
        val bad = StampPlacement(0, "../evil", 0.5f, 0.5f, 0.2f)
        val result = PdfStrokeAnnotator.annotate(
            source, emptyList(), out, listOf(listOf(bad)), stampsDir(), fakeLoader()
        )
        assertNotNull(result)
        PDDocument.load(out).use { doc ->
            assertEquals(0, doc.getPage(0).resources?.xObjectNames?.count { true } ?: 0)
        }
    }
}
