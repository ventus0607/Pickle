package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v1.7 pen strokes burned into PDF copies (PDF로 / 공유 / 인쇄). */
class PdfStrokeAnnotatorTest {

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

    @Test
    fun annotatesThePageWithPenStrokesAndKeepsTheOriginalText() {
        val source = resource("sample-korean.pdf")
        val originalLen = source.length()
        val out = File(tmp.root, "annotated.pdf")
        val stroke = PenStroke(
            page = 1,
            color = "#D32F2F",
            width = 0.008f,
            points = listOf(
                PenPoint(0.12f, 0.47f), PenPoint(0.30f, 0.47f), PenPoint(0.55f, 0.475f)
            )
        )
        val pages = listOf(emptyList(), listOf(stroke, PenStroke(1, "#1565C0", 0.004f, listOf(PenPoint(0.2f, 0.3f)))))
        val result = PdfStrokeAnnotator.annotate(source, pages, out)
        assertNotNull(result)
        assertTrue(out.isFile && out.length() > 0)
        // The source is never modified.
        assertEquals(originalLen, source.length())

        PDDocument.load(out).use { doc ->
            assertEquals(2, doc.numberOfPages)
        }
        // Text stays searchable after the strokes were appended.
        val layout = out.inputStream().use { PdfTextExtractor.extractLayout(it) }
        assertEquals(2, layout.size)
        assertTrue(layout[1].text.contains("담양군 담양읍 무정로 251-38"))
    }

    @Test
    fun brokenSourceReturnsNullInsteadOfCrashing() {
        val bad = File(tmp.root, "broken.pdf").apply { writeText("not a pdf") }
        val out = File(tmp.root, "out.pdf")
        assertNull(PdfStrokeAnnotator.annotate(bad, listOf(listOf(PenStroke(0, "#1565C0", 0.004f, listOf(PenPoint(0f, 0f))))), out))
        assertTrue(!out.exists() || out.length() == 0L)
    }
}
