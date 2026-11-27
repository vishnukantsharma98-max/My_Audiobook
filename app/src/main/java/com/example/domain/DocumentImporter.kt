package com.example.domain

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

data class ImportedDocument(
    val title: String,
    val text: String,
    val sourceType: SourceType
)

class DocumentImporter(private val context: Context) {

    @Volatile
    private var pdfBoxInitialized = false

    suspend fun importFromUri(uri: Uri): Result<ImportedDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = queryDisplayName(uri) ?: "Imported Document"
            val mimeType = context.contentResolver.getType(uri).orEmpty()
            val sourceType = detectSourceType(fileName, mimeType)

            val extractedText = when (sourceType) {
                SourceType.TXT -> extractTxt(uri)
                SourceType.PDF -> extractPdf(uri)
                SourceType.DOCX -> extractDocx(uri)
                SourceType.EPUB -> extractEpub(uri)
                SourceType.TEXT -> extractTxt(uri)
            }.trim()

            if (extractedText.isBlank()) {
                throw IllegalArgumentException("No readable text found inside this file.")
            }

            val cleanTitle = fileName
                .substringBeforeLast('.')
                .ifBlank { TextProcessor.deriveTitle(extractedText) }

            ImportedDocument(
                title = cleanTitle,
                text = extractedText,
                sourceType = sourceType
            )
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
    }

    private fun detectSourceType(fileName: String, mimeType: String): SourceType {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            ext == "pdf" || mimeType.contains("pdf", ignoreCase = true) -> SourceType.PDF
            ext == "docx" || mimeType.contains("wordprocessingml", ignoreCase = true) -> SourceType.DOCX
            ext == "epub" || mimeType.contains("epub", ignoreCase = true) -> SourceType.EPUB
            else -> SourceType.TXT
        }
    }

    private fun extractTxt(uri: Uri): String {
        return openStream(uri).use { stream ->
            val raw = stream.readBytes().toString(StandardCharsets.UTF_8)
            raw.removePrefix("\uFEFF")
        }
    }

    private fun extractPdf(uri: Uri): String {
        if (!pdfBoxInitialized) {
            PDFBoxResourceLoader.init(context.applicationContext)
            pdfBoxInitialized = true
        }
        return openStream(uri).use { stream ->
            PDDocument.load(stream).use { document ->
                val stripper = PDFTextStripper().apply {
                    sortByPosition = true
                }
                stripper.getText(document)
            }
        }
    }

    private fun extractDocx(uri: Uri): String {
        var documentXmlBytes: ByteArray? = null
        openStream(uri).use { stream ->
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                        documentXmlBytes = zis.readBytes()
                        break
                    }
                    entry = zis.nextEntry
                }
            }
        }
        val xmlBytes = documentXmlBytes
            ?: throw IllegalArgumentException("Invalid DOCX archive: missing word/document.xml")

        val parser = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }.newPullParser()
        parser.setInput(ByteArrayInputStream(xmlBytes), "UTF-8")

        val output = StringBuilder()
        val currentParagraph = StringBuilder()
        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "t" -> {
                            currentParagraph.append(parser.nextText())
                        }
                        "tab" -> currentParagraph.append(' ')
                        "br" -> currentParagraph.append('\n')
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "p") {
                        val line = currentParagraph.toString().trim()
                        if (line.isNotEmpty()) {
                            if (output.isNotEmpty()) output.append("\n\n")
                            output.append(line)
                        }
                        currentParagraph.clear()
                    }
                }
            }
            eventType = parser.next()
        }
        return output.toString()
    }

    private fun extractEpub(uri: Uri): String {
        val entries = linkedMapOf<String, ByteArray>()
        openStream(uri).use { stream ->
            ZipInputStream(stream).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name.lowercase()
                        if (name.endsWith(".xml") ||
                            name.endsWith(".opf") ||
                            name.endsWith(".xhtml") ||
                            name.endsWith(".html") ||
                            name.endsWith(".htm")
                        ) {
                            entries[entry.name] = zis.readBytes()
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        }

        val orderedChapterPaths = resolveEpubSpinePaths(entries)
        val htmlFilesToRead = if (orderedChapterPaths.isNotEmpty()) {
            orderedChapterPaths
        } else {
            entries.keys
                .filter {
                    val lower = it.lowercase()
                    lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")
                }
                .sorted()
        }

        val bookText = StringBuilder()
        for (path in htmlFilesToRead) {
            val bytes = entries[path] ?: entries.entries.firstOrNull {
                it.key.equals(path, ignoreCase = true)
            }?.value ?: continue
            val html = bytes.toString(StandardCharsets.UTF_8)
            val plain = stripHtmlToPlainText(html)
            if (plain.isNotBlank()) {
                if (bookText.isNotEmpty()) bookText.append("\n\n")
                bookText.append(plain)
            }
        }
        return bookText.toString()
    }

    private fun resolveEpubSpinePaths(entries: Map<String, ByteArray>): List<String> {
        val containerBytes = entries["META-INF/container.xml"] ?: return emptyList()
        val opfPath = parseContainerOpfPath(containerBytes) ?: return emptyList()
        val opfBytes = entries[opfPath] ?: entries.entries.firstOrNull {
            it.key.equals(opfPath, ignoreCase = true)
        }?.value ?: return emptyList()

        val opfBaseDir = if (opfPath.contains('/')) opfPath.substringBeforeLast('/') + "/" else ""
        val manifest = mutableMapOf<String, String>()
        val spineIds = mutableListOf<String>()

        runCatching {
            val parser = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = true
            }.newPullParser()
            parser.setInput(ByteArrayInputStream(opfBytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "item" -> {
                            val id = parser.getAttributeValue(null, "id")
                            val href = parser.getAttributeValue(null, "href")
                            if (!id.isNullOrBlank() && !href.isNullOrBlank()) {
                                manifest[id] = href
                            }
                        }
                        "itemref" -> {
                            val idref = parser.getAttributeValue(null, "idref")
                            if (!idref.isNullOrBlank()) spineIds.add(idref)
                        }
                    }
                }
                event = parser.next()
            }
        }

        return spineIds.mapNotNull { id ->
            val href = manifest[id] ?: return@mapNotNull null
            (opfBaseDir + href.substringBefore('#')).removePrefix("/")
        }
    }

    private fun parseContainerOpfPath(bytes: ByteArray): String? {
        return runCatching {
            val parser = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = true
            }.newPullParser()
            parser.setInput(ByteArrayInputStream(bytes), "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "rootfile") {
                    return@runCatching parser.getAttributeValue(null, "full-path")
                }
                event = parser.next()
            }
            null
        }.getOrNull()
    }

    private fun stripHtmlToPlainText(html: String): String {
        var cleaned = html
            .replace(Regex("(?is)<head.*?</head>"), " ")
            .replace(Regex("(?is)<script.*?</script>"), " ")
            .replace(Regex("(?is)<style.*?</style>"), " ")
            .replace(Regex("(?i)<(p|div|h[1-6]|li|blockquote|tr)[^>]*>"), "\n\n")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("<[^>]+>"), " ")

        cleaned = decodeHtmlEntities(cleaned)
        return cleaned
            .lines()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
    }

    private fun decodeHtmlEntities(input: String): String {
        val basic = input
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&lsquo;", "‘")
            .replace("&rsquo;", "’")
            .replace("&ldquo;", "“")
            .replace("&rdquo;", "”")

        return Regex("&#(x?[0-9a-fA-F]+);").replace(basic) { match ->
            val raw = match.groupValues[1]
            val codePoint = if (raw.startsWith("x", ignoreCase = true)) {
                raw.substring(1).toIntOrNull(16)
            } else {
                raw.toIntOrNull(10)
            }
            if (codePoint != null && Character.isValidCodePoint(codePoint)) {
                String(Character.toChars(codePoint))
            } else {
                match.value
            }
        }
    }

    private fun openStream(uri: Uri): InputStream {
        return context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open selected document.")
    }
}
