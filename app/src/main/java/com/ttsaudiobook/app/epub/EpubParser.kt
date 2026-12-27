package com.ttsaudiobook.app.epub

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipFile

enum class EpubErrorCode {
    CANNOT_OPEN_FILE,
    EMPTY_FILE,
    FILE_TOO_LARGE,
    MISSING_CONTAINER,
    MISSING_OPF_PATH,
    MISSING_OPF_FILE,
    EMPTY_SPINE,
    NO_CHAPTERS,
    ENTRY_TOO_LARGE
}

class EpubImportException(
    val code: EpubErrorCode,
    message: String
) : IllegalArgumentException(message)

data class ParsedChapter(
    val index: Int,
    val title: String,
    val contentFilePath: String,
    val paragraphCount: Int
)

data class ParsedBook(
    val title: String,
    val author: String,
    val language: String,
    val coverPath: String?,
    val chapters: List<ParsedChapter>
)

object EpubParser {

    private const val MAX_TEXT_ENTRY_BYTES = 10L * 1024L * 1024L
    private const val MAX_COVER_BYTES = 15L * 1024L * 1024L

    private data class ManifestItem(
        val id: String,
        val href: String,
        val mediaType: String,
        val properties: String
    )

    fun parse(
        epubFile: File,
        outputBookDir: File,
        fallbackTitle: String = "",
        chapterTitleFormatter: (Int) -> String = { "Chapter $it" }
    ): ParsedBook {
        val chaptersDir = File(outputBookDir, "chapters").apply { mkdirs() }
        ZipFile(epubFile).use { zip ->
            val containerDoc = readZipDocument(zip, "META-INF/container.xml", Parser.xmlParser())
                ?: throw EpubImportException(
                    EpubErrorCode.MISSING_CONTAINER,
                    "Invalid EPUB: missing META-INF/container.xml"
                )
            val opfPathRaw = containerDoc.select("rootfile[full-path]").first()?.attr("full-path")
                ?: throw EpubImportException(
                    EpubErrorCode.MISSING_OPF_PATH,
                    "Invalid EPUB: missing OPF path"
                )
            val opfPath = normalizeZipPath(opfPathRaw)
            val opfDir = parentDir(opfPath)

            val opfDoc = readZipDocument(zip, opfPath, Parser.xmlParser())
                ?: throw EpubImportException(
                    EpubErrorCode.MISSING_OPF_FILE,
                    "Invalid EPUB: OPF file not found ($opfPath)"
                )

            val title = firstNonBlankText(opfDoc, listOf("dc|title", "title"))
                ?.takeIf { it.isNotBlank() }
                ?: fallbackTitle
            val author = firstNonBlankText(opfDoc, listOf("dc|creator", "creator"))
                ?.takeIf { it.isNotBlank() }
                ?: ""
            val language = firstNonBlankText(opfDoc, listOf("dc|language", "language"))
                ?.takeIf { it.isNotBlank() }
                ?: "vi"

            val manifest = linkedMapOf<String, ManifestItem>()
            for (el in opfDoc.select("manifest > item")) {
                val id = el.attr("id")
                val href = el.attr("href")
                val mediaType = el.attr("media-type")
                val properties = el.attr("properties")
                if (id.isNotBlank() && href.isNotBlank()) {
                    manifest[id] = ManifestItem(id, href, mediaType, properties)
                }
            }

            // Cover extraction
            val coverItem = findCoverItem(opfDoc, manifest)
            val coverPath = coverItem?.let { item ->
                val entryPath = resolveZipPath(opfDir, item.href)
                extractZipEntry(zip, entryPath, File(outputBookDir, "cover.img"))
            }

            // TOC map: normalized zip path -> title
            val tocTitles = mutableMapOf<String, String>()
            parseEpub3Nav(zip, opfDir, manifest, tocTitles)
            if (tocTitles.isEmpty()) {
                parseEpub2Ncx(zip, opfDir, opfDoc, manifest, tocTitles)
            }

            val spineIdRefs = opfDoc.select("spine > itemref").mapNotNull {
                val idref = it.attr("idref")
                if (idref.isBlank()) null else idref
            }
            if (spineIdRefs.isEmpty()) {
                throw EpubImportException(
                    EpubErrorCode.EMPTY_SPINE,
                    "Invalid EPUB: empty spine"
                )
            }

            val parsedChapters = mutableListOf<ParsedChapter>()
            for (idref in spineIdRefs) {
                val item = manifest[idref] ?: continue
                if (!item.mediaType.contains("html", ignoreCase = true) &&
                    !item.mediaType.contains("xml", ignoreCase = true)
                ) {
                    continue
                }
                if (item.properties.split(" ").any { it == "nav" } && spineIdRefs.size > 1) {
                    continue
                }

                val entryPath = resolveZipPath(opfDir, item.href)
                val chapterDoc = readZipDocument(zip, entryPath, Parser.htmlParser()) ?: continue
                val (headingTitle, paragraphs) = extractChapterContent(chapterDoc)
                if (paragraphs.isEmpty()) continue

                val chIndex = parsedChapters.size
                val chTitle = tocTitles[entryPath]
                    ?: tocTitles[entryPath.lowercase()]
                    ?: headingTitle
                    ?: chapterTitleFormatter(chIndex + 1)

                val chFile = File(chaptersDir, "ch_${chIndex}.txt")
                chFile.writeText(paragraphs.joinToString("\n"), Charsets.UTF_8)
                parsedChapters.add(
                    ParsedChapter(
                        index = chIndex,
                        title = chTitle.trim().take(200),
                        contentFilePath = chFile.absolutePath,
                        paragraphCount = paragraphs.size
                    )
                )
            }

            if (parsedChapters.isEmpty()) {
                throw EpubImportException(
                    EpubErrorCode.NO_CHAPTERS,
                    "No readable text chapters found in EPUB"
                )
            }

            return ParsedBook(
                title = title.trim(),
                author = author.trim(),
                language = language.trim(),
                coverPath = coverPath,
                chapters = parsedChapters
            )
        }
    }

    private fun firstNonBlankText(doc: org.jsoup.nodes.Document, selectors: List<String>): String? {
        for (sel in selectors) {
            val txt = doc.select(sel).first()?.text()?.trim()
            if (!txt.isNullOrBlank()) return txt
        }
        // Fallback matching local tag names regardless of XML namespace prefix
        val targets = selectors.map { it.substringAfter('|').lowercase() }.toSet()
        for (el in doc.allElements) {
            val local = el.tagName().substringAfter(':').lowercase()
            if (local in targets) {
                val txt = el.text().trim()
                if (txt.isNotBlank()) return txt
            }
        }
        return null
    }

    private fun findCoverItem(
        opfDoc: org.jsoup.nodes.Document,
        manifest: Map<String, ManifestItem>
    ): ManifestItem? {
        // 1. EPUB 3 cover-image property
        manifest.values.firstOrNull {
            it.properties.split(Regex("\\s+")).contains("cover-image")
        }?.let { return it }

        // 2. EPUB 2 <meta name="cover" content="id" />
        val coverId = opfDoc.select("metadata meta[name=cover]").first()?.attr("content")
            ?: opfDoc.allElements.firstOrNull {
                it.tagName().substringAfter(':').equals("meta", ignoreCase = true) &&
                    it.attr("name").equals("cover", ignoreCase = true)
            }?.attr("content")
        if (!coverId.isNullOrBlank()) {
            manifest[coverId]?.let { if (it.mediaType.startsWith("image/")) return it }
        }

        // 3. Heuristic: image item whose id or href mentions "cover"
        return manifest.values.firstOrNull {
            it.mediaType.startsWith("image/", ignoreCase = true) &&
                (it.id.contains("cover", ignoreCase = true) || it.href.contains("cover", ignoreCase = true))
        }
    }

    private fun parseEpub3Nav(
        zip: ZipFile,
        opfDir: String,
        manifest: Map<String, ManifestItem>,
        outMap: MutableMap<String, String>
    ) {
        val navItem = manifest.values.firstOrNull {
            it.properties.split(Regex("\\s+")).contains("nav")
        } ?: return
        val navPath = resolveZipPath(opfDir, navItem.href)
        val navDir = parentDir(navPath)
        val doc = readZipDocument(zip, navPath, Parser.htmlParser()) ?: return
        val tocNav = doc.select("nav").firstOrNull {
            it.attr("epub:type").contains("toc", ignoreCase = true) ||
                it.attr("role").equals("doc-toc", ignoreCase = true)
        } ?: doc.select("nav").firstOrNull() ?: return

        for (a in tocNav.select("a[href]")) {
            val href = a.attr("href").substringBefore('#').trim()
            val label = a.text().trim()
            if (href.isBlank() || label.isBlank()) continue
            val resolved = resolveZipPath(navDir, href)
            outMap.putIfAbsent(resolved, label)
            outMap.putIfAbsent(resolved.lowercase(), label)
        }
    }

    private fun parseEpub2Ncx(
        zip: ZipFile,
        opfDir: String,
        opfDoc: org.jsoup.nodes.Document,
        manifest: Map<String, ManifestItem>,
        outMap: MutableMap<String, String>
    ) {
        val tocId = opfDoc.select("spine").first()?.attr("toc")
        val ncxItem = (tocId?.let { manifest[it] })
            ?: manifest.values.firstOrNull {
                it.mediaType.equals("application/x-dtbncx+xml", ignoreCase = true)
            }
            ?: return
        val ncxPath = resolveZipPath(opfDir, ncxItem.href)
        val ncxDir = parentDir(ncxPath)
        val doc = readZipDocument(zip, ncxPath, Parser.xmlParser()) ?: return
        val navPoints = doc.allElements.filter {
            it.tagName().substringAfter(':').equals("navPoint", ignoreCase = true)
        }
        for (np in navPoints) {
            val label = np.children().firstOrNull {
                it.tagName().substringAfter(':').equals("navLabel", ignoreCase = true)
            }?.text()?.trim() ?: continue
            val src = np.children().firstOrNull {
                it.tagName().substringAfter(':').equals("content", ignoreCase = true)
            }?.attr("src")?.substringBefore('#')?.trim() ?: continue
            if (label.isBlank() || src.isBlank()) continue
            val resolved = resolveZipPath(ncxDir, src)
            outMap.putIfAbsent(resolved, label)
            outMap.putIfAbsent(resolved.lowercase(), label)
        }
    }

    private val BLOCK_TAGS = setOf(
        "h1", "h2", "h3", "h4", "h5", "h6",
        "p", "blockquote", "li", "pre", "dd", "dt",
        "td", "th", "figcaption", "caption"
    )
    private val CONTAINER_TAGS = setOf(
        "div", "section", "article", "main", "header", "footer", "aside", "body",
        "ul", "ol", "dl", "table", "thead", "tbody", "tfoot", "tr", "figure", "center"
    )

    internal fun extractChapterContent(html: String): Pair<String?, List<String>> {
        return extractChapterContent(Jsoup.parse(html))
    }

    internal fun extractChapterContent(doc: Document): Pair<String?, List<String>> {
        doc.select("script, style, svg, noscript").remove()

        val htmlTitle = doc.title().trim().takeIf { it.isNotBlank() }
        val body = doc.body() ?: return htmlTitle to emptyList()

        val headingTitle = body.select("h1, h2, h3").firstOrNull()?.text()
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() && it.length <= 160 }

        val paragraphs = mutableListOf<String>()
        collectParagraphs(body, paragraphs)

        if (paragraphs.isEmpty()) {
            val fallback = body.text().replace(Regex("\\s+"), " ").trim()
            if (fallback.isNotEmpty()) {
                paragraphs.add(fallback)
            }
        }
        return (headingTitle ?: htmlTitle) to paragraphs
    }

    private fun collectParagraphs(element: Element, out: MutableList<String>) {
        val tag = element.tagName().lowercase()
        if (tag in BLOCK_TAGS) {
            extractLinesSplittingBr(element, out)
            return
        }

        // Handle container elements that may contain direct text or <br>-separated paragraphs
        val hasBlockChild = element.children().any { child ->
            val cTag = child.tagName().lowercase()
            cTag in BLOCK_TAGS || cTag in CONTAINER_TAGS
        }

        if (!hasBlockChild && tag == "div") {
            extractLinesSplittingBr(element, out)
            return
        }

        val inlineBuffer = StringBuilder()
        fun flushBuffer() {
            val clean = normalizeWhitespace(inlineBuffer.toString())
            if (clean.isNotEmpty()) out.add(clean)
            inlineBuffer.clear()
        }

        for (node: Node in element.childNodes()) {
            when (node) {
                is TextNode -> inlineBuffer.append(node.text())
                is Element -> {
                    val cTag = node.tagName().lowercase()
                    when {
                        cTag == "br" -> flushBuffer()
                        cTag in BLOCK_TAGS || cTag in CONTAINER_TAGS -> {
                            flushBuffer()
                            collectParagraphs(node, out)
                        }
                        else -> inlineBuffer.append(node.text())
                    }
                }
            }
        }
        flushBuffer()
    }

    private fun extractLinesSplittingBr(element: Element, out: MutableList<String>) {
        val sb = StringBuilder()
        fun flush() {
            val clean = normalizeWhitespace(sb.toString())
            if (clean.isNotEmpty()) out.add(clean)
            sb.clear()
        }

        fun walk(node: Node) {
            when (node) {
                is TextNode -> sb.append(node.text())
                is Element -> {
                    val t = node.tagName().lowercase()
                    if (t == "br") {
                        flush()
                    } else if (t == "p" || t == "div") {
                        flush()
                        for (child in node.childNodes()) walk(child)
                        flush()
                    } else {
                        for (child in node.childNodes()) walk(child)
                    }
                }
            }
        }

        for (child in element.childNodes()) walk(child)
        flush()
    }

    private fun normalizeWhitespace(input: String): String {
        return input
            .replace('\u00A0', ' ')
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun readZipDocument(zip: ZipFile, path: String, parser: Parser): Document? {
        val entry = findZipEntry(zip, path) ?: return null
        val bytes = zip.getInputStream(entry).use { readBoundedBytes(it, MAX_TEXT_ENTRY_BYTES) }
        return ByteArrayInputStream(bytes).use { stream ->
            Jsoup.parse(stream, null, "", parser)
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Long): ByteArray {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw EpubImportException(
                    EpubErrorCode.ENTRY_TOO_LARGE,
                    "EPUB contains an oversized entry"
                )
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun extractZipEntry(zip: ZipFile, path: String, destFile: File): String? {
        val entry = findZipEntry(zip, path) ?: return null
        destFile.parentFile?.mkdirs()
        zip.getInputStream(entry).use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > MAX_COVER_BYTES) {
                        throw EpubImportException(
                            EpubErrorCode.ENTRY_TOO_LARGE,
                            "EPUB cover image is too large"
                        )
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        return if (destFile.exists() && destFile.length() > 0L) destFile.absolutePath else null
    }

    private fun findZipEntry(zip: ZipFile, rawPath: String): java.util.zip.ZipEntry? {
        val normalized = normalizeZipPath(rawPath)
        zip.getEntry(normalized)?.let { return it }
        val decoded = safeUrlDecode(normalized)
        zip.getEntry(decoded)?.let { return it }
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            if (normalizeZipPath(e.name).equals(decoded, ignoreCase = true)) {
                return e
            }
        }
        return null
    }

    private fun parentDir(path: String): String {
        val idx = path.lastIndexOf('/')
        return if (idx < 0) "" else path.substring(0, idx)
    }

    internal fun resolveZipPath(baseDir: String, relativeHref: String): String {
        val decoded = safeUrlDecode(relativeHref.replace('\\', '/').substringBefore('#'))
        val combined = if (baseDir.isBlank() || decoded.startsWith("/")) {
            decoded.trimStart('/')
        } else {
            "$baseDir/$decoded"
        }
        return normalizeZipPath(combined)
    }

    private fun normalizeZipPath(path: String): String {
        val parts = mutableListOf<String>()
        for (segment in path.replace('\\', '/').split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(segment)
            }
        }
        return parts.joinToString("/")
    }

    private fun safeUrlDecode(value: String): String {
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            value
        }
    }
}
