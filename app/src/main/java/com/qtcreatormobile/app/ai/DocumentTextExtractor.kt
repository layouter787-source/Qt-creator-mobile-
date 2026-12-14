package com.qtcreatormobile.app.ai

import android.content.Context
import android.net.Uri
import android.util.Xml
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.util.zip.ZipInputStream

data class ExtractedDocument(
    val name: String,
    val text: String,
    val format: String,
    val characters: Int,
    val truncated: Boolean,
)

/** Extrator local e limitado para documentos anexados ao chat. */
object DocumentTextExtractor {
    private const val MAX_INPUT_BYTES = 15L * 1024L * 1024L
    private const val MAX_EXPANDED_BYTES = 24L * 1024L * 1024L
    private const val MAX_TEXT_CHARS = 72_000
    private const val MAX_PDF_PAGES = 80
    private const val MAX_ZIP_ENTRIES = 500

    fun extract(context: Context, uri: Uri, displayName: String): ExtractedDocument {
        val suffix = displayName.substringAfterLast('.', "").lowercase()
        require(suffix in SUPPORTED_EXTENSIONS) {
            "Formato não suportado. Aceito PDF, DOCX, XLSX, PPTX, TXT, MD, CSV, JSON, XML, HTML e código."
        }
        val cached = File(context.cacheDir, "doc-${System.nanoTime()}.$suffix")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                cached.outputStream().buffered().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_INPUT_BYTES) { "O documento excede o limite de 15 MB." }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: throw IllegalArgumentException("Não foi possível abrir o documento selecionado.")
            require(cached.isFile && cached.length() > 0L) { "O documento está vazio." }

            val extracted = when (suffix) {
                "pdf" -> extractPdf(context, cached)
                "docx" -> extractDocx(cached)
                "xlsx" -> extractXlsx(cached)
                "pptx" -> extractPptx(cached)
                "html", "htm" -> stripHtml(cached.readText(Charsets.UTF_8))
                else -> cached.readText(Charsets.UTF_8)
            }
            val clean = normalize(extracted)
            require(clean.isNotBlank()) {
                "Não foi encontrado texto extraível. PDF digitalizado/imagem pode exigir OCR, ainda não integrado."
            }
            val truncated = clean.length > MAX_TEXT_CHARS
            return ExtractedDocument(
                name = displayName,
                text = clean.take(MAX_TEXT_CHARS),
                format = suffix.uppercase(),
                characters = clean.length,
                truncated = truncated,
            )
        } finally {
            cached.delete()
        }
    }

    private fun extractPdf(context: Context, file: File): String {
        PDFBoxResourceLoader.init(context.applicationContext)
        PDDocument.load(file).use { document ->
            require(!document.isEncrypted) { "O PDF está protegido por palavra-passe e não pode ser extraído." }
            require(document.numberOfPages <= MAX_PDF_PAGES) {
                "O PDF tem ${document.numberOfPages} páginas. O limite atual é $MAX_PDF_PAGES."
            }
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            return buildString {
                for (page in 1..document.numberOfPages) {
                    stripper.startPage = page
                    stripper.endPage = page
                    val pageText = stripper.getText(document).trim()
                    if (pageText.isNotBlank()) {
                        if (isNotEmpty()) appendLine().appendLine()
                        append("[PDF page $page]").appendLine()
                        append(pageText)
                    }
                }
            }
        }
    }

    private fun extractDocx(file: File): String {
        val parts = readZipTextEntries(file, setOf("word/document.xml", "word/footnotes.xml", "word/endnotes.xml"))
        return parts.entries.sortedBy { it.key }.joinToString("\n") { (name, xml) ->
            "[$name]\n" + extractXmlText(xml, paragraphTags = setOf("p"))
        }
    }

    private fun extractPptx(file: File): String {
        val parts = readZipTextEntries(file, emptySet(), prefix = "ppt/slides/slide", suffix = ".xml")
        return parts.entries.sortedBy { slideNumber(it.key) }.joinToString("\n\n") { (name, xml) ->
            "[${name.substringAfterLast('/').removeSuffix(".xml")}]\n" +
                extractXmlText(xml, paragraphTags = setOf("p"))
        }
    }

    private fun secureXmlParser(): XmlPullParser =
        Xml.newPullParser().apply {
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
            runCatching { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        }

    private fun extractXlsx(file: File): String {
        val all = readZipTextEntries(
            file,
            setOf("xl/sharedStrings.xml"),
            prefix = "xl/worksheets/sheet",
            suffix = ".xml",
        )
        val shared = all["xl/sharedStrings.xml"]?.let { extractXmlText(it, paragraphTags = setOf("si")) }
            ?.lineSequence()?.filter { it.isNotBlank() }?.toList().orEmpty()
        val sheets = all.filterKeys { it.startsWith("xl/worksheets/sheet") }
            .toSortedMap(compareBy { slideNumber(it) })
        return buildString {
            sheets.forEach { (name, xml) ->
                append("[").append(name.substringAfterLast('/').removeSuffix(".xml")).appendLine("]")
                val parser = secureXmlParser()
                parser.setInput(StringReader(xml))
                var event = parser.eventType
                var cellType = ""
                var cellValue = StringBuilder()
                var inCell = false
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            val tag = parser.name.substringAfter(':')
                            if (tag == "c") {
                                inCell = true
                                cellType = parser.getAttributeValue(null, "t").orEmpty()
                                cellValue = StringBuilder()
                            } else if (inCell && (tag == "v" || tag == "t")) {
                                cellValue.append(parser.nextText())
                            }
                        }
                        XmlPullParser.END_TAG -> if (parser.name.substringAfter(':') == "c" && inCell) {
                            val raw = cellValue.toString()
                            val value = if (cellType == "s") shared.getOrNull(raw.toIntOrNull() ?: -1) ?: raw else raw
                            if (value.isNotBlank()) append(value.replace('\n', ' ')).append('\t')
                            inCell = false
                        } else if (parser.name.substringAfter(':') == "row") {
                            appendLine()
                        }
                    }
                    event = parser.next()
                }
                appendLine()
            }
        }
    }

    private fun readZipTextEntries(
        file: File,
        exact: Set<String>,
        prefix: String = "",
        suffix: String = "",
    ): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var expanded = 0L
        var entries = 0
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= MAX_ZIP_ENTRIES) { "O pacote Office contém demasiadas entradas." }
                val name = entry.name.replace('\\', '/')
                val wanted = name in exact || (prefix.isNotEmpty() && name.startsWith(prefix) && name.endsWith(suffix))
                if (wanted && !entry.isDirectory) {
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    var entryBytes = 0L
                    while (true) {
                        val count = zip.read(buffer)
                        if (count < 0) break
                        entryBytes += count
                        expanded += count
                        require(entryBytes <= 8L * 1024L * 1024L && expanded <= MAX_EXPANDED_BYTES) {
                            "O documento comprimido excede o limite de extração segura."
                        }
                        out.write(buffer, 0, count)
                    }
                    result[name] = out.toString(Charsets.UTF_8.name())
                }
                zip.closeEntry()
            }
        }
        return result
    }

    private fun extractXmlText(xml: String, paragraphTags: Set<String>): String {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val out = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.substringAfter(':')
                    if (tag == "t") {
                        val text = parser.nextText()
                        if (text.isNotBlank()) out.append(text)
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.substringAfter(':') in paragraphTags) out.appendLine()
                }
            }
            event = parser.next()
        }
        return out.toString()
    }

    private fun stripHtml(source: String): String =
        source.replace(Regex("(?is)<(script|style)\\b.*?</\\1>"), " ")
            .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>"), "\n")
            .replace(Regex("(?s)<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&")
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'")

    private fun normalize(text: String): String =
        text.replace('\u0000', ' ')
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lineSequence()
            .map { it.replace(Regex("[\\t ]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    private fun slideNumber(path: String): Int =
        Regex("(?:slide|sheet)(\\d+)").find(path)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: Int.MAX_VALUE

    private val SUPPORTED_EXTENSIONS = setOf(
        "pdf", "docx", "xlsx", "pptx", "txt", "md", "csv", "json", "xml", "html", "htm",
        "kt", "kts", "java", "cpp", "cc", "c", "h", "hpp", "gradle", "properties", "yaml", "yml",
        "toml", "ini", "log",
    )
}
