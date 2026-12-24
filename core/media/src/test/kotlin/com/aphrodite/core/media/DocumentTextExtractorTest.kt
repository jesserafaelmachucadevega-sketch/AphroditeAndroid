package com.aphrodite.core.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentTextExtractorTest {

    @Test
    fun extractsPlainTextAndStripsUtf8Bom() {
        val raw = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "Hello world\r\n\r\nSecond paragraph".toByteArray(StandardCharsets.UTF_8)
        val doc = DocumentTextExtractor.extract(raw, fileName = "notes.md", mimeType = "text/markdown")
        assertEquals("notes", doc.title)
        assertEquals("Hello world\n\nSecond paragraph", doc.text)
    }

    @Test
    fun stripsHtmlNoiseAndDecodesEntities() {
        val html = """
            <html><head><style>body{color:red}</style><script>alert(1)</script></head>
            <body><h1>Title &amp; Heading</h1><p>First &lt;paragraph&gt;</p><p>Second &#39;line&#39;</p></body></html>
        """.trimIndent()
        val doc = DocumentTextExtractor.extract(html.toByteArray(), fileName = "page.html", mimeType = "text/html")
        assertTrue(doc.text.contains("Title & Heading"))
        assertTrue(doc.text.contains("First <paragraph>"))
        assertTrue(doc.text.contains("Second 'line'"))
        assertTrue(!doc.text.contains("alert(1)"))
        assertTrue(!doc.text.contains("color:red"))
    }

    @Test
    fun extractsDocxWordprocessingMl() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            val xml = """
                <w:document><w:body>
                  <w:p><w:r><w:t>Quarterly Report</w:t></w:r></w:p>
                  <w:p><w:r><w:t>Revenue grew 20%.</w:t></w:r></w:p>
                </w:body></w:document>
            """.trimIndent()
            zip.write(xml.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
        val doc = DocumentTextExtractor.extract(baos.toByteArray(), fileName = "report.docx")
        assertEquals("report", doc.title)
        assertTrue(doc.text.contains("Quarterly Report"))
        assertTrue(doc.text.contains("Revenue grew 20%."))
    }

    @Test
    fun extractsFlateCompressedPdfTextStreams() {
        val streamContent = "BT /F1 12 Tf (Hello \\(PDF\\)) Tj T* [(Aphro) -150 (dite)] TJ ET"
        val deflated = deflate(streamContent.toByteArray(StandardCharsets.ISO_8859_1))

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n1 0 obj\n<< /Length ${deflated.size} /Filter /FlateDecode >>\nstream\n".toByteArray(StandardCharsets.ISO_8859_1))
        out.write(deflated)
        out.write("\nendstream\nendobj\n%%EOF".toByteArray(StandardCharsets.ISO_8859_1))

        val doc = DocumentTextExtractor.extract(out.toByteArray(), fileName = "spec.pdf", mimeType = "application/pdf")
        assertEquals("spec", doc.title)
        assertTrue("Expected literal text, got: ${doc.text}", doc.text.contains("Hello (PDF)"))
        assertTrue("Expected kerning array text, got: ${doc.text}", doc.text.contains("Aphro dite"))
    }

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }
}
