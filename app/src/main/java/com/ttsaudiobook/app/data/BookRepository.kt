package com.ttsaudiobook.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.db.AppDatabase
import com.ttsaudiobook.app.data.db.BookEntity
import com.ttsaudiobook.app.data.db.ChapterEntity
import com.ttsaudiobook.app.epub.EpubErrorCode
import com.ttsaudiobook.app.epub.EpubImportException
import com.ttsaudiobook.app.epub.EpubParser
import com.ttsaudiobook.app.ui.i18n.withAppLanguage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class BookRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val languageProvider: suspend () -> AppLanguage = { AppLanguage.SYSTEM }
) {
    companion object {
        private const val MAX_EPUB_BYTES = 100L * 1024L * 1024L
    }

    private val bookDao = database.bookDao()
    private val chapterDao = database.chapterDao()
    private val booksRootDir = File(context.filesDir, "books").apply { mkdirs() }

    fun observeBooks(): Flow<List<BookEntity>> = bookDao.observeAllBooks()

    fun observeBook(bookId: String): Flow<BookEntity?> = bookDao.observeBookById(bookId)

    suspend fun getBook(bookId: String): BookEntity? = withContext(Dispatchers.IO) {
        bookDao.getBookById(bookId)
    }

    suspend fun getChapters(bookId: String): List<ChapterEntity> = withContext(Dispatchers.IO) {
        chapterDao.getChaptersForBook(bookId)
    }

    suspend fun getChapter(bookId: String, chapterIndex: Int): ChapterEntity? =
        withContext(Dispatchers.IO) {
            chapterDao.getChapter(bookId, chapterIndex)
        }

    suspend fun loadChapterParagraphs(chapter: ChapterEntity): List<String> =
        withContext(Dispatchers.IO) {
            val file = File(chapter.contentFilePath)
            if (!file.exists()) return@withContext emptyList()
            file.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        }

    suspend fun importEpub(uri: Uri): Result<BookEntity> = withContext(Dispatchers.IO) {
        val bookId = UUID.randomUUID().toString()
        val bookDir = File(booksRootDir, bookId).apply { mkdirs() }
        val sourceFile = File(bookDir, "source.epub")

        try {
            val localizedContext = context.withAppLanguage(languageProvider())
            val displayName = queryDisplayName(uri)
            val input = context.contentResolver.openInputStream(uri)
                ?: throw EpubImportException(
                    EpubErrorCode.CANNOT_OPEN_FILE,
                    "Cannot open the selected file"
                )
            input.use { ins ->
                FileOutputStream(sourceFile).use { outs ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = ins.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > MAX_EPUB_BYTES) {
                            throw EpubImportException(
                                EpubErrorCode.FILE_TOO_LARGE,
                                "EPUB file exceeds maximum allowed size"
                            )
                        }
                        outs.write(buffer, 0, read)
                    }
                }
            }
            if (sourceFile.length() == 0L) {
                throw EpubImportException(
                    EpubErrorCode.EMPTY_FILE,
                    "EPUB file is empty"
                )
            }

            val fallbackTitle = displayName?.substringBeforeLast('.')?.trim().orEmpty()
            val parsed = EpubParser.parse(
                epubFile = sourceFile,
                outputBookDir = bookDir,
                fallbackTitle = fallbackTitle,
                chapterTitleFormatter = { num ->
                    localizedContext.getString(R.string.mini_player_chapter_fallback, num)
                }
            )
            val resolvedTitle = parsed.title.ifBlank {
                localizedContext.getString(R.string.book_untitled)
            }
            val resolvedAuthor = parsed.author.ifBlank {
                localizedContext.getString(R.string.book_unknown_author)
            }

            val now = System.currentTimeMillis()
            val bookEntity = BookEntity(
                id = bookId,
                title = resolvedTitle,
                author = resolvedAuthor,
                language = parsed.language,
                coverPath = parsed.coverPath,
                bookDirPath = bookDir.absolutePath,
                totalChapters = parsed.chapters.size,
                currentChapterIndex = 0,
                currentParagraphIndex = 0,
                addedAt = now,
                lastReadAt = now
            )

            val chapterEntities = parsed.chapters.map { ch ->
                ChapterEntity(
                    bookId = bookId,
                    chapterIndex = ch.index,
                    title = ch.title,
                    contentFilePath = ch.contentFilePath,
                    paragraphCount = ch.paragraphCount
                )
            }

            database.withTransaction {
                bookDao.insertBook(bookEntity)
                chapterDao.insertChapters(chapterEntities)
            }
            // No need to keep duplicate source.epub once extracted
            sourceFile.delete()
            Result.success(bookEntity)
        } catch (t: Throwable) {
            bookDir.deleteRecursively()
            Result.failure(t)
        }
    }

    suspend fun updateReadingProgress(bookId: String, chapterIndex: Int, paragraphIndex: Int) =
        withContext(Dispatchers.IO) {
            bookDao.updateProgress(bookId, chapterIndex, paragraphIndex)
        }

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        val book = bookDao.getBookById(bookId)
        bookDao.deleteBookById(bookId)
        if (book != null) {
            File(book.bookDirPath).deleteRecursively()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        } catch (_: Exception) {
            null
        }
    }
}
