package com.aphrodite.core.media

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

/** Extracted plain text and metadata from an imported file. */
data class ExtractedDocument(
    val title: String,
    val text: String,
    val mimeType: String,
    val sourceFileName: String?,
)

/**
 * Extracts searchable plain text from common document formats completely on-device.
 *
 * Handles plain text/markdown/code, HTML/XML, ZIP-packaged documents (DOCX, ODT, EPUB), and PDF
 * content streams (including FlateDecode-compressed text operators) without pulling heavy native
 * rendering libraries into the APK.
 */
object DocumentTextExtractor {

    private const val MAX_FILE_BYTES = 25 * 1024 * 1024 // 25 MiB safety bound

    /** Reads [uri] via the content resolver and extracts its textual content. */
    suspend fun extractFromUri(context: Context, uri: Uri): Result<ExtractedDocument> =
        withContext(Dispatchers.IO) {
            runCatching {
                val meta = MediaImportHelper.inspect(context, uri)
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_FILE_BYTES) {
                            error("File is larger than 25 MB and cannot be imported.")
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                } ?: error("Could not open the selected file.")

                extract(
                    bytes = bytes,
                    fileName = meta.displayName,
                    mimeType = meta.mimeType,
                )
            }
        }

    /** Pure-JVM extraction entry point, safe to invoke from unit tests without Android context. */
    fun extract(
        bytes: ByteArray,
        fileName: String? = null,
        mimeType: String? = null,
    ): ExtractedDocument {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val mime = mimeType?.lowercase().orEmpty()
        val title = fileName
            ?.substringBeforeLast('.')
            ?.trim()
            ?.ifBlank { fileName }
            ?: "Imported document"

        val rawText = when {
            ext == "pdf" || mime == "application/pdf" || isPdf(bytes) ->
                extractPdf(bytes)

            ext == "docx" || mime.contains("wordprocessingml") ->
                extractZipXml(bytes) { name -> name.equals("word/document.xml", ignoreCase = true) }

            ext == "odt" || mime.contains("opendocument.text") ->
                extractZipXml(bytes) { name -> name.equals("content.xml", ignoreCase = true) }

            ext == "epub" || mime == "application/epub+zip" ->
                extractZipXml(bytes) { name ->
                    val lower = name.lowercase()
                    lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")
                }

            ext in setOf("html", "htm", "xhtml", "xml") ||
                mime.contains("html") || mime.contains("xml") ->
                stripMarkup(decodeUtf8(bytes))

            else -> decodeUtf8(bytes)
        }

        val cleaned = normaliseWhitespace(rawText)
        if (cleaned.isBlank()) {
            error(
                if (ext == "pdf" || isPdf(bytes)) {
                    "No selectable text was found in this PDF (it may be scanned images)."
                } else {
                    "The selected file contained no readable text."
                },
            )
        }

        return ExtractedDocument(
            title = title,
            text = cleaned,
            mimeType = mime.ifBlank { guessMime(ext) },
            sourceFileName = fileName,
        )
    }

    private fun isPdf(bytes: ByteArray): Boolean =
        bytes.size >= 5 &&
            bytes[0] == '%'.code.toByte() &&
            bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'D'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[4] == '-'.code.toByte()

    private fun decodeUtf8(bytes: ByteArray): String {
        val start = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) 3 else 0
        return String(bytes, start, bytes.size - start, StandardCharsets.UTF_8)
    }

    /** Extracts text from XML/XHTML entries inside DOCX, ODT, or EPUB archives. */
    private fun extractZipXml(bytes: ByteArray, entryPredicate: (String) -> Boolean): String {
        val sections = mutableListOf<Pair<String, String>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && entryPredicate(entry.name)) {
                    val xml = zip.readBytes().toString(StandardCharsets.UTF_8)
                    val text = stripMarkup(xml)
                    if (text.isNotBlank()) sections += entry.name to text
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return sections.sortedBy { it.first }.joinToString("\n\n") { it.second }
    }

    /** Strips HTML/XML tags while preserving paragraph structure and decoding common entities. */
    internal fun stripMarkup(markup: String): String {
        val withoutNoise = markup
            .replace(Regex("(?is)<(script|style|noscript)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")
            // Preserve paragraph/line breaks for block elements and WordprocessingML paragraphs.
            .replace(Regex("(?i)</(p|div|h[1-6]|li|tr|blockquote|section|article|w:p|text:p|text:h)>"), "\n\n")
            .replace(Regex("(?i)<(br|w:br|w:cr)[^>]*/?>"), "\n")
            .replace(Regex("(?i)</(td|th|w:tc)>"), "\t")
            .replace(Regex("<[^>]+>"), "")

        return decodeEntities(withoutNoise)
    }

    private fun decodeEntities(input: String): String = input
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace(Regex("&#(\\d+);")) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
        }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
        }

    /**
     * Extracts text runs from PDF content streams (both uncompressed and FlateDecode streams).
     *
     * Handles standard literal strings `(text) Tj`, kerning arrays `[(a) -20 (b)] TJ`, quote
     * operators `'`, `"`, and hex strings `<48656c6c6f> Tj`.
     */
    internal fun extractPdf(bytes: ByteArray): String {
        val latin = String(bytes, StandardCharsets.ISO_8859_1)
        val extracted = StringBuilder()

        // Locate each stream ... endstream block and check its preceding dictionary for FlateDecode.
        var cursor = 0
        while (cursor < latin.length) {
            val streamIdx = latin.indexOf("stream", cursor)
            if (streamIdx < 0) break

            // Ensure "stream" is a standalone keyword, not part of "endstream" or another token.
            val prev = if (streamIdx > 0) latin[streamIdx - 1] else '\n'
            val afterKeyword = streamIdx + 6
            if (prev.isLetterOrDigit() || afterKeyword >= latin.length) {
                cursor = afterKeyword
                continue
            }

            var dataStart = afterKeyword
            if (latin[dataStart] == '\r') dataStart++
            if (dataStart < latin.length && latin[dataStart] == '\n') dataStart++
            else {
                // Not followed by EOL per PDF spec.
                cursor = afterKeyword
                continue
            }

            val endIdx = latin.indexOf("endstream", dataStart)
            if (endIdx < 0) break

            val dictWindowStart = (streamIdx - 512).coerceAtLeast(0)
            val dictHeader = latin.substring(dictWindowStart, streamIdx)
            val isFlate = dictHeader.contains("/FlateDecode")
            val isImage = dictHeader.contains("/Subtype /Image") || dictHeader.contains("/Subtype/Image")

            if (!isImage) {
                val rawSlice = bytes.copyOfRange(dataStart, endIdx)
                val streamBytes = if (isFlate) inflateQuietly(rawSlice) else rawSlice
                if (streamBytes != null) {
                    val content = String(streamBytes, StandardCharsets.ISO_8859_1)
                    if (content.contains("BT")) {
                        val pageText = parsePdfContentStream(content)
                        if (pageText.isNotBlank()) {
                            if (extracted.isNotEmpty()) extracted.append("\n\n")
                            extracted.append(pageText)
                        }
                    }
                }
            }

            cursor = endIdx + 9
        }

        // Fallback for simple uncompressed PDFs whose BT...ET operators sit outside stream blocks.
        if (extracted.isBlank() && latin.contains("BT")) {
            extracted.append(parsePdfContentStream(latin))
        }

        return extracted.toString()
    }

    private fun inflateQuietly(compressed: ByteArray): ByteArray? {
        // Trim leading/trailing whitespace that some producers place around stream data.
        var start = 0
        var end = compressed.size
        while (end > start && (compressed[end - 1] == '\n'.code.toByte() || compressed[end - 1] == '\r'.code.toByte())) {
            end--
        }
        if (end <= start) return null

        return runCatching {
            val inflater = Inflater()
            try {
                inflater.setInput(compressed, start, end - start)
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, count)
                    }
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** Parses `BT ... ET` text objects from a PDF content stream. */
    internal fun parsePdfContentStream(content: String): String {
        val out = StringBuilder()
        var i = 0
        var inText = false
        val len = content.length

        while (i < len) {
            if (!inText) {
                val bt = findKeyword(content, "BT", i)
                if (bt < 0) break
                inText = true
                i = bt + 2
                continue
            }

            when (val ch = content[i]) {
                '(' -> {
                    val (decoded, next) = readPdfLiteralString(content, i)
                    i = next
                    val op = peekNextToken(content, i)
                    if (op == "Tj" || op == "'" || op == "\"") {
                        if (op == "'" || op == "\"") out.append('\n')
                        out.append(decoded)
                    }
                }

                '<' -> {
                    if (i + 1 < len && content[i + 1] != '<') {
                        val (decoded, next) = readPdfHexString(content, i)
                        i = next
                        val op = peekNextToken(content, i)
                        if (op == "Tj" || op == "'" || op == "\"") {
                            if (op == "'" || op == "\"") out.append('\n')
                            out.append(decoded)
                        }
                    } else {
                        i += 2
                    }
                }

                '[' -> {
                    val (decoded, next) = readPdfTextArray(content, i)
                    i = next
                    if (peekNextToken(content, i) == "TJ") {
                        out.append(decoded)
                    }
                }

                'E' -> {
                    if (isKeywordAt(content, "ET", i)) {
                        inText = false
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        i += 2
                    } else {
                        i++
                    }
                }

                'T' -> {
                    when {
                        isKeywordAt(content, "T*", i) -> {
                            out.append('\n')
                            i += 2
                        }
                        isKeywordAt(content, "Td", i) || isKeywordAt(content, "TD", i) -> {
                            if (out.isNotEmpty() && !out.endsWith("\n") && !out.endsWith(" ")) {
                                out.append('\n')
                            }
                            i += 2
                        }
                        isKeywordAt(content, "Tm", i) -> {
                            if (out.isNotEmpty() && !out.endsWith("\n") && !out.endsWith(" ")) {
                                out.append(' ')
                            }
                            i += 2
                        }
                        else -> i++
                    }
                }

                else -> i++
            }
        }
        return out.toString()
    }

    private fun readPdfLiteralString(s: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = start + 1
        var depth = 1
        while (i < s.length && depth > 0) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length -> {
                    val next = s[i + 1]
                    when (next) {
                        'n' -> { sb.append('\n'); i += 2 }
                        'r' -> { sb.append('\r'); i += 2 }
                        't' -> { sb.append('\t'); i += 2 }
                        'b' -> { sb.append('\b'); i += 2 }
                        'f' -> { sb.append('\u000C'); i += 2 }
                        '(', ')', '\\' -> { sb.append(next); i += 2 }
                        '\r', '\n' -> {
                            i += 2
                            if (next == '\r' && i < s.length && s[i] == '\n') i++
                        }
                        in '0'..'7' -> {
                            var oct = 0
                            var digits = 0
                            var j = i + 1
                            while (j < s.length && digits < 3 && s[j] in '0'..'7') {
                                oct = oct * 8 + (s[j] - '0')
                                j++
                                digits++
                            }
                            sb.append(oct.toChar())
                            i = j
                        }
                        else -> { sb.append(next); i += 2 }
                    }
                }
                c == '(' -> { depth++; sb.append(c); i++ }
                c == ')' -> {
                    depth--
                    if (depth > 0) sb.append(c)
                    i++
                }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString() to i
    }

    private fun readPdfHexString(s: String, start: Int): Pair<String, Int> {
        val close = s.indexOf('>', start + 1)
        if (close < 0) return "" to s.length
        val hex = s.substring(start + 1, close).filter { !it.isWhitespace() }
        val padded = if (hex.length % 2 == 1) "${hex}0" else hex
        val bytes = ByteArray(padded.length / 2) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toIntOrNull(16)?.toByte() ?: 0
        }
        val decoded = if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        } else {
            String(bytes, StandardCharsets.ISO_8859_1)
        }
        return decoded to (close + 1)
    }

    private fun readPdfTextArray(s: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = start + 1
        val numBuf = StringBuilder()
        while (i < s.length) {
            val c = s[i]
            when {
                c == ']' -> return sb.toString() to (i + 1)
                c == '(' -> {
                    flushKerningSpace(numBuf, sb)
                    val (part, next) = readPdfLiteralString(s, i)
                    sb.append(part)
                    i = next
                }
                c == '<' -> {
                    flushKerningSpace(numBuf, sb)
                    val (part, next) = readPdfHexString(s, i)
                    sb.append(part)
                    i = next
                }
                c == '-' || c == '.' || c.isDigit() -> {
                    numBuf.append(c)
                    i++
                }
                else -> {
                    flushKerningSpace(numBuf, sb)
                    i++
                }
            }
        }
        return sb.toString() to i
    }

    /** Negative kerning values <= -120 in TJ arrays represent word spaces. */
    private fun flushKerningSpace(numBuf: StringBuilder, sb: StringBuilder) {
        if (numBuf.isEmpty()) return
        val value = numBuf.toString().toDoubleOrNull()
        numBuf.clear()
        if (value != null && value <= -120.0 && sb.isNotEmpty() && !sb.endsWith(" ")) {
            sb.append(' ')
        }
    }

    private fun findKeyword(s: String, keyword: String, fromIndex: Int): Int {
        var idx = fromIndex
        while (idx < s.length) {
            val found = s.indexOf(keyword, idx)
            if (found < 0) return -1
            if (isKeywordAt(s, keyword, found)) return found
            idx = found + 1
        }
        return -1
    }

    private fun isKeywordAt(s: String, keyword: String, pos: Int): Boolean {
        if (!s.regionMatches(pos, keyword, 0, keyword.length)) return false
        val beforeOk = pos == 0 || !s[pos - 1].isLetterOrDigit()
        val afterPos = pos + keyword.length
        val afterOk = afterPos >= s.length || !s[afterPos].isLetterOrDigit()
        return beforeOk && afterOk
    }

    private fun peekNextToken(s: String, from: Int): String {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        if (i >= s.length) return ""
        val c = s[i]
        if (c == '\'' || c == '"') return c.toString()
        val start = i
        while (i < s.length && !s[i].isWhitespace() && s[i] !in "()<>[]/") i++
        return s.substring(start, i)
    }

    private fun normaliseWhitespace(text: String): String = text
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .lines()
        .joinToString("\n") { line -> line.replace(Regex("[ \\t]+"), " ").trimEnd() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    private fun guessMime(ext: String): String = when (ext) {
        "md", "markdown" -> "text/markdown"
        "pdf" -> "application/pdf"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "odt" -> "application/vnd.oasis.opendocument.text"
        "epub" -> "application/epub+zip"
        "html", "htm" -> "text/html"
        "xml" -> "application/xml"
        "json" -> "application/json"
        "csv" -> "text/csv"
        else -> "text/plain"
    }
}
