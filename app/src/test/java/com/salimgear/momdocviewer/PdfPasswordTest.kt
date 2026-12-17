package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Password protected PDFs: the `/Encrypt` probe, wrong-password rejection and the decrypted copy
 * that Android's PdfRenderer can then open. Uses real PDFs (PyMuPDF generated, AES-256).
 */
class PdfPasswordTest {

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
    fun detectsTheEncryptDictionary() {
        assertTrue(PdfPassword.looksEncrypted(resource("encrypted.pdf")))
        assertFalse(PdfPassword.looksEncrypted(resource("plain.pdf")))
    }

    @Test
    fun rejectsAWrongPassword() {
        val input = resource("encrypted.pdf")
        val out = File.createTempFile("unlocked", ".pdf")
        out.deleteOnExit()
        var wrong = false
        try {
            PdfPassword.removePassword(input, "0000", out)
        } catch (_: PdfPassword.WrongPassword) {
            wrong = true
        }
        assertTrue("wrong password must raise WrongPassword", wrong)
    }

    @Test
    fun writesAnUnencryptedCopyWithTheRightPassword() {
        val input = resource("encrypted.pdf")
        val out = File.createTempFile("unlocked", ".pdf")
        out.deleteOnExit()
        PdfPassword.removePassword(input, "1234", out)
        assertTrue(out.isFile && out.length() > 0)
        assertFalse(PdfPassword.looksEncrypted(out))

        PDDocument.load(out).use { document ->
            assertFalse(document.isEncrypted)
            assertTrue(document.numberOfPages >= 1)
        }
        // The original stays encrypted; nothing was modified in place.
        assertTrue(PdfPassword.looksEncrypted(input))
    }

    @Test
    fun classifiesPasswordErrors() {
        assertTrue(PdfPassword.isPasswordError(PdfPassword.WrongPassword()))
        assertTrue(PdfPassword.isPasswordError(java.io.IOException("Cannot decrypt PDF, the password is incorrect")))
        assertFalse(PdfPassword.isPasswordError(IllegalArgumentException("broken file")))
    }
}
