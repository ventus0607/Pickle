package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** CSV / TSV reader plus plain-text viewer, both including EUC-KR detection. */
class CsvAndTextParserTest {

    private fun resource(name: String): File {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) {
            "missing test resource: $name"
        }
        val tmp = File.createTempFile("fixture", "-$name")
        stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        tmp.deleteOnExit()
        return tmp
    }

    @Test
    fun parsesQuotedFieldsCommasAndNewlines() {
        val text = "이름,금액,비고\n\"김수용\",\"1,250,000\",\"대표 \"\"새빛\"\"\"\n\"이서연\",\"380,000\",\"줄바꿈\n포함\""
        val rows = CsvParser.parse(text, ',')
        assertEquals(3, rows.size)
        assertEquals(listOf("이름", "금액", "비고"), rows[0])
        assertEquals("1,250,000", rows[1][1])
        assertEquals("대표 \"새빛\"", rows[1][2])
        assertEquals("줄바꿈\n포함", rows[2][2])
    }

    @Test
    fun detectsTabSeparatedFiles() {
        val text = "항목\t값\n전기공사업\t등록 완료\n"
        assertEquals('\t', CsvParser.detectDelimiter(text))
    }

    @Test
    fun rendersQuotedCsvAsATable() {
        val result = CsvParser.toHtml(resource("sample-quoted.csv"), "sample-quoted.csv")
        assertEquals(3, result.rows)
        assertTrue(result.html.contains("<table class=\"sheet\">"))
        assertTrue(result.html.contains("1,250,000"))
        assertTrue(result.html.contains("김수용"))
    }

    @Test
    fun readsCp949TabFileWithoutMojibake() {
        val decoded = TextDecoder.decode(resource("sample-tab.tsv").readBytes())
        assertEquals("EUC-KR", decoded.charset)
        val rows = CsvParser.parse(decoded.text, '\t')
        assertEquals("전기공사업", rows[1][0])
        assertEquals("등록 완료", rows[1][1])
    }

    @Test
    fun readsUtf8AndEucKrTextFiles() {
        val utf8 = TxtParser.toHtml(resource("sample-utf8.txt"), "sample-utf8.txt")
        val eucKr = TxtParser.toHtml(resource("sample-euckr.txt"), "sample-euckr.txt")
        assertTrue(utf8.html.contains("새빛 뷰어 v1.6 텍스트 테스트입니다."))
        assertTrue(eucKr.html.contains("새빛 뷰어 v1.6 텍스트 테스트입니다."))
        assertTrue(utf8.html.contains("<div class=\"txt\">"))
        assertTrue(eucKr.html.contains("감사합니다."))
        assertTrue(utf8.html.contains("class=\"sheet\""))
    }

    @Test
    fun textDecoderKeepsLineBreaksAndDetectsUtf16() {
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "안녕".toByteArray(Charsets.UTF_16LE)
        val decoded = TextDecoder.decode(utf16)
        assertEquals("안녕", decoded.text)
        assertTrue(decoded.charset.startsWith("UTF-16"))
    }

    @Test
    fun textDecoderRecognisesBinaryData() {
        val binary = ByteArray(64) { 0 }
        assertTrue(!TextDecoder.looksLikeText(binary))
        assertTrue(TextDecoder.looksLikeText("안녕하세요".toByteArray(Charsets.UTF_8)))
    }
}
