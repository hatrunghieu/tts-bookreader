package com.ttsaudiobook.app

import com.ttsaudiobook.app.epub.EpubParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseEpub2WithNcxAndCover() {
        val epubFile = tempFolder.newFile("sample_epub2.epub")
        val fakePng = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
        )

        writeZip(
            epubFile,
            mapOf(
                "mimetype" to "application/epub+zip".toByteArray(),
                "META-INF/container.xml" to """
                    <?xml version="1.0"?>
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                """.trimIndent().toByteArray(),
                "OEBPS/content.opf" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>Truyện Kiều Demo</dc:title>
                        <dc:creator>Nguyễn Du</dc:creator>
                        <dc:language>vi</dc:language>
                        <meta name="cover" content="cover-img"/>
                      </metadata>
                      <manifest>
                        <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                        <item id="cover-img" href="images/cover.png" media-type="image/png"/>
                        <item id="ch1" href="text/ch1.xhtml" media-type="application/xhtml+xml"/>
                        <item id="ch2" href="text/ch2.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine toc="ncx">
                        <itemref idref="ch1"/>
                        <itemref idref="ch2"/>
                      </spine>
                    </package>
                """.trimIndent().toByteArray(),
                "OEBPS/toc.ncx" to """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                      <navMap>
                        <navPoint id="n1"><navLabel><text>Chương 1: Khởi đầu</text></navLabel><content src="text/ch1.xhtml"/></navPoint>
                        <navPoint id="n2"><navLabel><text>Chương 2: Gặp gỡ</text></navLabel><content src="text/ch2.xhtml#top"/></navPoint>
                      </navMap>
                    </ncx>
                """.trimIndent().toByteArray(),
                "OEBPS/images/cover.png" to fakePng,
                "OEBPS/text/ch1.xhtml" to """
                    <html><body>
                      <h1>Mở đầu</h1>
                      <p>Trăm năm trong cõi người ta.</p>
                      <p>Chữ tài chữ mệnh khéo là ghét nhau.</p>
                    </body></html>
                """.trimIndent().toByteArray(),
                "OEBPS/text/ch2.xhtml" to """
                    <html><body>
                      <p>Đoạn một chương hai.</p>
                      <p>Đoạn hai chương hai.</p>
                    </body></html>
                """.trimIndent().toByteArray()
            )
        )

        val outDir = tempFolder.newFolder("out_epub2")
        val book = EpubParser.parse(epubFile, outDir)

        assertEquals("Truyện Kiều Demo", book.title)
        assertEquals("Nguyễn Du", book.author)
        assertEquals("vi", book.language)
        assertNotNull(book.coverPath)
        assertTrue(File(book.coverPath!!).exists())
        assertEquals(2, book.chapters.size)
        assertEquals("Chương 1: Khởi đầu", book.chapters[0].title)
        assertEquals("Chương 2: Gặp gỡ", book.chapters[1].title)
        assertEquals(3, book.chapters[0].paragraphCount)
        val ch1Lines = File(book.chapters[0].contentFilePath).readLines(Charsets.UTF_8)
        assertEquals("Trăm năm trong cõi người ta.", ch1Lines[1])
    }

    @Test
    fun parseEpub3WithNavAndBrSeparatedText() {
        val epubFile = tempFolder.newFile("sample_epub3.epub")
        writeZip(
            epubFile,
            mapOf(
                "META-INF/container.xml" to """
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="EPUB/package.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                """.trimIndent().toByteArray(),
                "EPUB/package.opf" to """
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:title>Truyện EPUB 3</dc:title>
                        <dc:creator>Tác giả A</dc:creator>
                        <dc:language>vi</dc:language>
                      </metadata>
                      <manifest>
                        <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                        <item id="ch1" href="chap%201.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="ch1"/>
                      </spine>
                    </package>
                """.trimIndent().toByteArray(),
                "EPUB/nav.xhtml" to """
                    <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                      <body>
                        <nav epub:type="toc">
                          <ol><li><a href="chap%201.xhtml">Hồi 1: Bắt đầu</a></li></ol>
                        </nav>
                      </body>
                    </html>
                """.trimIndent().toByteArray(),
                "EPUB/chap 1.xhtml" to """
                    <html><body>
                      <div>Dòng thứ nhất.<br/>Dòng thứ hai.<br/>Dòng thứ ba.</div>
                    </body></html>
                """.trimIndent().toByteArray()
            )
        )

        val outDir = tempFolder.newFolder("out_epub3")
        val book = EpubParser.parse(epubFile, outDir)

        assertEquals("Truyện EPUB 3", book.title)
        assertEquals(1, book.chapters.size)
        assertEquals("Hồi 1: Bắt đầu", book.chapters[0].title)
        val lines = File(book.chapters[0].contentFilePath).readLines(Charsets.UTF_8)
        assertEquals(listOf("Dòng thứ nhất.", "Dòng thứ hai.", "Dòng thứ ba."), lines)
    }

    @Test
    fun parseWithoutTitleUsesFallbackTitleAndPreservesPlusInPath() {
        val epubFile = tempFolder.newFile("source.epub")
        writeZip(
            epubFile,
            mapOf(
                "META-INF/container.xml" to """
                    <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                      <rootfiles>
                        <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                      </rootfiles>
                    </container>
                """.trimIndent().toByteArray(),
                "OEBPS/content.opf" to """
                    <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                      <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                        <dc:language>en</dc:language>
                      </metadata>
                      <manifest>
                        <item id="ch1" href="ch+1.xhtml" media-type="application/xhtml+xml"/>
                      </manifest>
                      <spine>
                        <itemref idref="ch1"/>
                      </spine>
                    </package>
                """.trimIndent().toByteArray(),
                "OEBPS/ch+1.xhtml" to """
                    <html><body>
                      <table><tr><td>One</td><td>Two</td></tr></table>
                    </body></html>
                """.trimIndent().toByteArray()
            )
        )

        val outDir = tempFolder.newFolder("out_fallback")
        val book = EpubParser.parse(epubFile, outDir, fallbackTitle = "My Display Name")

        assertEquals("My Display Name", book.title)
        assertEquals(1, book.chapters.size)
        val lines = File(book.chapters[0].contentFilePath).readLines(Charsets.UTF_8)
        assertEquals(listOf("One", "Two"), lines)
    }

    private fun writeZip(file: File, entries: Map<String, ByteArray>) {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }
}
