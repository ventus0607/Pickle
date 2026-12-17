package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `.zip` listing and extraction, including Korean entry names written as CP949 without the
 * UTF-8 flag (the way Windows Explorer makes them) and both stored and deflated entries.
 */
class ZipArchiveTest {

    private fun sample(): File {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-korean.zip")) {
            "missing test resource: sample-korean.zip"
        }
        val tmp = File.createTempFile("sample-korean", ".zip")
        stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        tmp.deleteOnExit()
        return tmp
    }

    @Test
    fun decodesLegacyKoreanEntryNames() {
        val listing = ZipArchive.list(sample())
        val names = listing.entries.map { it.name }
        assertTrue("names were: $names", names.contains("보고서/계약서.hwp"))
        assertTrue(names.contains("사진.png"))
        assertTrue(names.contains("readme.txt"))
        assertEquals(3, listing.entries.size)
    }

    @Test
    fun readsStoredAndDeflatedEntries() {
        val file = sample()
        val listing = ZipArchive.list(file)
        val hwp = listing.entries.first { it.name.endsWith(".hwp") }
        val png = listing.entries.first { it.name.endsWith(".png") }
        val txt = listing.entries.first { it.name == "readme.txt" }

        val hwpBytes = ZipArchive.read(file, hwp)
        assertNotNull(hwpBytes)
        assertTrue(String(hwpBytes!!, 0, 17, Charsets.US_ASCII) == "HWP Document File")

        val pngBytes = ZipArchive.read(file, png)
        assertNotNull(pngBytes)
        assertEquals(0x89.toByte(), pngBytes!![0])
        assertEquals(0x50.toByte(), pngBytes[1])

        val txtBytes = ZipArchive.read(file, txt)
        assertEquals("메모", String(txtBytes!!, Charsets.UTF_8))
    }

    @Test
    fun mapsExtensionsToOpenableTypes() {
        assertEquals(DocType.PDF, ZipArchive.docTypeOf("계약서.pdf"))
        assertEquals(DocType.HWP, ZipArchive.docTypeOf("a/b/계약서.hwp"))
        assertEquals(DocType.HWPX, ZipArchive.docTypeOf("양식.hwpx"))
        assertEquals(DocType.XLSX, ZipArchive.docTypeOf("정산.xlsx"))
        assertEquals(DocType.XLS, ZipArchive.docTypeOf("정산.xls"))
        assertEquals(DocType.CSV, ZipArchive.docTypeOf("목록.csv"))
        assertEquals(DocType.DOCX, ZipArchive.docTypeOf("보고서.docx"))
        assertEquals(DocType.TXT, ZipArchive.docTypeOf("메모.txt"))
        assertEquals(null, ZipArchive.docTypeOf("실행.exe"))
        assertTrue(ZipArchive.isImage("사진.JPG"))
        assertTrue(ZipArchive.isOpenable("사진.png"))
        assertTrue(!ZipArchive.isOpenable("setup.exe"))
    }
}
