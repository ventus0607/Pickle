package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v2.0.0 — PDF 합치기 · 페이지 골라 빼기 (PdfToolkit, PDFBox).
 * Each test page gets its own paper size so the page order can be verified after copying.
 */
class PdfToolkitTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun makePdf(name: String, sizes: List<Pair<Float, Float>>): File {
        val file = File(tmp.root, name)
        PDDocument().use { doc ->
            for ((w, h) in sizes) {
                doc.addPage(PDPage(PDRectangle(w, h)))
            }
            doc.save(file)
        }
        return file
    }

    private fun pageSizes(file: File): List<Pair<Int, Int>> =
        PDDocument.load(file).use { doc ->
            (0 until doc.numberOfPages).map {
                val box = doc.getPage(it).mediaBox
                box.width.toInt() to box.height.toInt()
            }
        }

    @Test
    fun mergesPdfsInTheGivenOrderKeepingEveryPage() {
        val a = makePdf("a.pdf", listOf(595f to 842f, 500f to 700f))
        val b = makePdf("b.pdf", listOf(842f to 595f))
        val c = makePdf("c.pdf", listOf(400f to 600f, 410f to 610f, 420f to 620f))
        val out = File(tmp.root, "merged.pdf")

        val result = PdfToolkit.merge(listOf(a, b, c), out)
        assertNotNull(result)
        assertEquals(
            listOf(595 to 842, 500 to 700, 842 to 595, 400 to 600, 410 to 610, 420 to 620),
            pageSizes(out)
        )
        // source files are untouched
        assertEquals(2, PdfToolkit.pageCount(a))
        assertEquals(1, PdfToolkit.pageCount(b))
        assertEquals(3, PdfToolkit.pageCount(c))
    }

    @Test
    fun mergeFollowsTheRearrangedOrder() {
        val a = makePdf("a.pdf", listOf(595f to 842f))
        val b = makePdf("b.pdf", listOf(300f to 400f))
        val out = File(tmp.root, "reordered.pdf")

        assertNotNull(PdfToolkit.merge(listOf(b, a), out))
        assertEquals(listOf(300 to 400, 595 to 842), pageSizes(out))
    }

    @Test
    fun extractKeepsOnlyTheCheckedPagesInOrder() {
        val src = makePdf(
            "src.pdf",
            listOf(100f to 200f, 110f to 210f, 120f to 220f, 130f to 230f)
        )
        val out = File(tmp.root, "extracted.pdf")

        // 0-based: pages 3 and 1 (unsorted on purpose) → output follows the requested order
        val result = PdfToolkit.extract(src, listOf(3, 1), out)
        assertNotNull(result)
        assertEquals(listOf(130 to 230, 110 to 210), pageSizes(out))
        assertEquals(4, PdfToolkit.pageCount(src))
    }

    @Test
    fun extractSkipsOutOfRangeAndDuplicatePages() {
        val src = makePdf("src.pdf", listOf(100f to 200f, 110f to 210f))
        val out = File(tmp.root, "safe.pdf")

        val result = PdfToolkit.extract(src, listOf(-1, 1, 1, 99, 0), out)
        assertNotNull(result)
        assertEquals(listOf(110 to 210, 100 to 200), pageSizes(out))
    }

    @Test
    fun emptyOrInvalidInputsFailCleanly() {
        val out = File(tmp.root, "out.pdf")
        assertNull(PdfToolkit.merge(emptyList(), out))
        assertTrue(!out.exists())

        val missing = File(tmp.root, "missing.pdf")
        assertNull(PdfToolkit.merge(listOf(missing), out))
        assertNull(PdfToolkit.extract(missing, listOf(0), out))

        val broken = File(tmp.root, "broken.pdf").apply { writeText("not a pdf") }
        assertEquals(0, PdfToolkit.pageCount(broken))
        assertNull(PdfToolkit.merge(listOf(broken), out))
        assertNull(PdfToolkit.extract(broken, listOf(0), out))

        val good = makePdf("good.pdf", listOf(100f to 100f))
        assertNull(PdfToolkit.extract(good, emptyList(), out))
        assertNull(PdfToolkit.extract(good, listOf(5), out))
    }

    @Test
    fun realSamplePdfCanBeSplitAndMerged() {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-korean.pdf"))
        val sample = File(tmp.root, "sample.pdf")
        stream.use { input -> sample.outputStream().use { out -> input.copyTo(out, 64 * 1024) } }
        assertEquals(2, PdfToolkit.pageCount(sample))

        val second = File(tmp.root, "second.pdf")
        assertNotNull(PdfToolkit.extract(sample, listOf(1), second))
        assertEquals(1, PdfToolkit.pageCount(second))

        val merged = File(tmp.root, "merged-sample.pdf")
        assertNotNull(PdfToolkit.merge(listOf(second, sample), merged))
        assertEquals(3, PdfToolkit.pageCount(merged))
        // text stays searchable after copying pages
        val layout = merged.inputStream().use { PdfTextExtractor.extractLayout(it) }
        assertEquals(3, layout.size)
        assertTrue(layout[2].text.contains("담양군 담양읍 무정로 251-38"))
    }
}
