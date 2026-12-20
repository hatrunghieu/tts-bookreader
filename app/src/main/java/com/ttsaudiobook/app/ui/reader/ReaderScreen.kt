package com.ttsaudiobook.app.ui.reader

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttsaudiobook.app.R
import com.ttsaudiobook.app.data.ReaderTheme
import com.ttsaudiobook.app.ui.i18n.labelRes
import com.ttsaudiobook.app.ui.theme.palette
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val palette = prefs.readerTheme.palette()
    val context = LocalContext.current

    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showTocSheet by remember { mutableStateOf(false) }
    var showAppearanceSheet by remember { mutableStateOf(false) }
    var showVoiceSheet by remember { mutableStateOf(false) }

    var pendingParagraphIndex by remember { mutableStateOf<Int?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val pending = pendingParagraphIndex
        pendingParagraphIndex = null
        if (pending != null) {
            viewModel.playFromParagraph(pending)
        } else {
            viewModel.togglePlayPause()
        }
    }

    fun requestPlayWithPermission(paragraphIndex: Int? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                pendingParagraphIndex = paragraphIndex
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        if (paragraphIndex != null) {
            viewModel.playFromParagraph(paragraphIndex)
        } else {
            viewModel.togglePlayPause()
        }
    }

    val isThisBookActive = playbackState.bookId != null && playbackState.bookId == uiState.book?.id
    val highlightedParagraph = if (
        isThisBookActive && playbackState.chapterIndex == uiState.currentChapterIndex
    ) {
        playbackState.paragraphIndex
    } else -1

    // Auto-scroll to currently spoken paragraph
    LaunchedEffect(highlightedParagraph, uiState.currentChapterIndex, uiState.paragraphs.size) {
        if (highlightedParagraph in uiState.paragraphs.indices) {
            listState.animateScrollToItem(index = highlightedParagraph + 1, scrollOffset = -140)
        }
    }

    // Scroll to top when chapter changes manually
    LaunchedEffect(uiState.currentChapterIndex) {
        if (highlightedParagraph < 0) {
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg.resolve(context))
            viewModel.clearToast()
        }
    }

    Scaffold(
        containerColor = palette.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = palette.surface,
                    titleContentColor = palette.text,
                    navigationIconContentColor = palette.text,
                    actionIconContentColor = palette.text
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = uiState.book?.title ?: stringResource(R.string.reader_loading),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = uiState.currentChapter?.title
                                ?: stringResource(R.string.mini_player_chapter_fallback, uiState.currentChapterIndex + 1),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showTocSheet = true }) {
                        Icon(
                            Icons.AutoMirrored.Filled.FormatListBulleted,
                            contentDescription = stringResource(R.string.reader_toc_cd)
                        )
                    }
                    IconButton(onClick = { showAppearanceSheet = true }) {
                        Icon(
                            Icons.Filled.FontDownload,
                            contentDescription = stringResource(R.string.reader_appearance_cd)
                        )
                    }
                    IconButton(onClick = {
                        viewModel.loadVoicesIfNeeded()
                        showVoiceSheet = true
                    }) {
                        Icon(
                            Icons.Filled.RecordVoiceOver,
                            contentDescription = stringResource(R.string.reader_voice_cd)
                        )
                    }
                }
            )
        },
        bottomBar = {
            AudioControlBar(
                palette = palette,
                isActive = isThisBookActive,
                isPlaying = isThisBookActive && playbackState.isPlaying,
                isBuffering = isThisBookActive && playbackState.isBuffering && !playbackState.isPlaying,
                bufferedAheadCount = if (isThisBookActive) playbackState.bufferedAheadCount else 0,
                errorMessage = if (isThisBookActive) playbackState.errorMessage else null,
                voiceShortName = prefs.voiceShortName,
                speechRate = prefs.speechRate,
                sleepRemainingMs = playbackState.sleepTimerRemainingMs,
                sleepEndOfChapter = playbackState.sleepAtEndOfChapter,
                paragraphIndex = if (highlightedParagraph >= 0) highlightedParagraph else 0,
                totalParagraphs = uiState.paragraphs.size,
                onPlayPause = { requestPlayWithPermission() },
                onPrev = { viewModel.previousParagraph() },
                onNext = { viewModel.nextParagraph() },
                onRetry = { viewModel.retryPlayback() },
                onStop = { viewModel.stopPlayback() },
                onOpenVoiceSheet = {
                    viewModel.loadVoicesIfNeeded()
                    showVoiceSheet = true
                }
            )
        }
    ) { padding ->
        if (uiState.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = palette.highlightBorder)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Chapter title header
                item(key = "chapter_header") {
                    Column(modifier = Modifier.padding(bottom = 8.dp)) {
                        Text(
                            text = uiState.currentChapter?.title
                                ?: stringResource(R.string.mini_player_chapter_fallback, uiState.currentChapterIndex + 1),
                            color = palette.text,
                            fontSize = (prefs.fontSizeSp + 4).sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = (prefs.fontSizeSp * 1.4f + 4f).sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.reader_tap_hint),
                            color = palette.mutedText,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = palette.divider)
                    }
                }

                itemsIndexed(
                    items = uiState.paragraphs,
                    key = { idx, _ -> "${uiState.currentChapterIndex}_$idx" }
                ) { index, paragraph ->
                    val isHighlighted = index == highlightedParagraph
                    val shape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (isHighlighted) palette.highlightBg else Color.Transparent)
                            .then(
                                if (isHighlighted) {
                                    Modifier.border(1.dp, palette.highlightBorder.copy(alpha = 0.6f), shape)
                                } else {
                                    Modifier
                                }
                            )
                            .clickable {
                                requestPlayWithPermission(index)
                            }
                            .padding(
                                horizontal = if (isHighlighted) 10.dp else 2.dp,
                                vertical = if (isHighlighted) 8.dp else 4.dp
                            )
                    ) {
                        Text(
                            text = paragraph,
                            color = palette.text,
                            fontSize = prefs.fontSizeSp.sp,
                            lineHeight = (prefs.fontSizeSp * prefs.lineHeightMultiplier).sp
                        )
                    }
                }

                // Chapter navigation footer
                item(key = "chapter_nav") {
                    Column {
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider(color = palette.divider)
                        Spacer(Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OutlinedButton(
                                onClick = { viewModel.selectChapter(uiState.currentChapterIndex - 1) },
                                enabled = uiState.currentChapterIndex > 0,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.reader_prev_chapter))
                            }
                            Button(
                                onClick = { viewModel.selectChapter(uiState.currentChapterIndex + 1) },
                                enabled = uiState.currentChapterIndex < uiState.chapters.lastIndex,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.reader_next_chapter))
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    if (showTocSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            TocSheetContent(
                chapters = uiState.chapters,
                currentIndex = uiState.currentChapterIndex,
                onSelect = { idx ->
                    viewModel.selectChapter(idx)
                    showTocSheet = false
                }
            )
        }
    }

    if (showAppearanceSheet) {
        ModalBottomSheet(onDismissRequest = { showAppearanceSheet = false }) {
            AppearanceSheetContent(
                currentTheme = prefs.readerTheme,
                fontSizeSp = prefs.fontSizeSp,
                lineHeight = prefs.lineHeightMultiplier,
                onThemeChange = viewModel::setTheme,
                onFontSizeChange = viewModel::setFontSize,
                onLineHeightChange = viewModel::setLineHeight
            )
        }
    }

    if (showVoiceSheet) {
        ModalBottomSheet(
            onDismissRequest = { showVoiceSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            VoiceAndTimerSheetContent(
                voices = uiState.voices,
                isLoadingVoices = uiState.isLoadingVoices,
                selectedVoice = prefs.voiceShortName,
                speechRate = prefs.speechRate,
                pitchHz = prefs.pitchHz,
                sleepRemainingMs = playbackState.sleepTimerRemainingMs,
                sleepEndOfChapter = playbackState.sleepAtEndOfChapter,
                onSelectVoice = viewModel::setVoice,
                onPreviewVoice = viewModel::previewVoice,
                onRateChange = viewModel::setSpeechRate,
                onPitchChange = viewModel::setPitchHz,
                onSetSleepTimer = viewModel::setSleepTimer
            )
        }
    }
}

@Composable
private fun AudioControlBar(
    palette: com.ttsaudiobook.app.ui.theme.ReaderPalette,
    isActive: Boolean,
    isPlaying: Boolean,
    isBuffering: Boolean,
    bufferedAheadCount: Int,
    errorMessage: String?,
    voiceShortName: String,
    speechRate: Float,
    sleepRemainingMs: Long?,
    sleepEndOfChapter: Boolean,
    paragraphIndex: Int,
    totalParagraphs: Int,
    onPlayPause: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onRetry: () -> Unit,
    onStop: () -> Unit,
    onOpenVoiceSheet: () -> Unit
) {
    Surface(
        color = palette.surface,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (errorMessage != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = onRetry, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.action_retry),
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            // Chips row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onOpenVoiceSheet,
                    leadingIcon = {
                        Icon(Icons.Filled.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = {
                        Text(
                            text = voiceShortName.substringAfterLast('-').removeSuffix("Neural"),
                            maxLines = 1
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(labelColor = palette.text)
                )
                AssistChip(
                    onClick = onOpenVoiceSheet,
                    leadingIcon = {
                        Icon(Icons.Filled.Speed, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    label = { Text(String.format(Locale.US, "%.2fx", speechRate).replace(".00", "")) },
                    colors = AssistChipDefaults.assistChipColors(labelColor = palette.text)
                )
                if (sleepRemainingMs != null || sleepEndOfChapter) {
                    AssistChip(
                        onClick = onOpenVoiceSheet,
                        leadingIcon = {
                            Icon(Icons.Filled.Bedtime, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        label = {
                            Text(
                                if (sleepEndOfChapter) stringResource(R.string.reader_sleep_end_chapter)
                                else stringResource(
                                    R.string.reader_sleep_chip_minutes,
                                    ((sleepRemainingMs ?: 0L) / 60000L) + 1
                                )
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(labelColor = palette.highlightBorder)
                    )
                }
                Spacer(Modifier.weight(1f))
                if (totalParagraphs > 0 && isActive) {
                    val aheadText = if (bufferedAheadCount > 0) " • +$bufferedAheadCount" else ""
                    Text(
                        text = "${paragraphIndex + 1}/$totalParagraphs$aheadText",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.mutedText
                    )
                }
            }

            // Transport controls row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrev, enabled = isActive) {
                    Icon(
                        Icons.Filled.SkipPrevious,
                        contentDescription = stringResource(R.string.reader_prev_paragraph_cd),
                        tint = if (isActive) palette.text else palette.mutedText
                    )
                }
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(palette.highlightBorder)
                        .clickable(onClick = onPlayPause),
                    contentAlignment = Alignment.Center
                ) {
                    if (isBuffering) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp,
                            color = Color.White
                        )
                    } else {
                        Icon(
                            imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.action_pause else R.string.reader_listen_cd
                            ),
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
                IconButton(onClick = onNext) {
                    Icon(
                        Icons.Filled.SkipNext,
                        contentDescription = stringResource(R.string.reader_next_paragraph_cd),
                        tint = palette.text
                    )
                }
                IconButton(onClick = onStop, enabled = isActive) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_stop),
                        tint = if (isActive) palette.text else palette.mutedText
                    )
                }
            }
        }
    }
}

@Composable
private fun TocSheetContent(
    chapters: List<com.ttsaudiobook.app.data.db.ChapterEntity>,
    currentIndex: Int,
    onSelect: (Int) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(chapters, query) {
        if (query.isBlank()) chapters
        else chapters.filter { it.title.contains(query.trim(), ignoreCase = true) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp)
    ) {
        Text(
            text = stringResource(R.string.reader_toc_title, chapters.size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(stringResource(R.string.reader_toc_search_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(filtered, key = { _, ch -> ch.id }) { _, ch ->
                val isCurrent = ch.chapterIndex == currentIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                            else Color.Transparent
                        )
                        .clickable { onSelect(ch.chapterIndex) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ch.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.reader_paragraph_count, ch.paragraphCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceSheetContent(
    currentTheme: ReaderTheme,
    fontSizeSp: Int,
    lineHeight: Float,
    onThemeChange: (ReaderTheme) -> Unit,
    onFontSizeChange: (Int) -> Unit,
    onLineHeightChange: (Float) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.reader_appearance_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ReaderTheme.entries.forEach { theme ->
                FilterChip(
                    selected = theme == currentTheme,
                    onClick = { onThemeChange(theme) },
                    label = { Text(stringResource(theme.labelRes())) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Column {
            Text(
                text = stringResource(R.string.reader_font_size, fontSizeSp),
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = fontSizeSp.toFloat(),
                onValueChange = { onFontSizeChange(it.roundToInt()) },
                valueRange = 14f..28f,
                steps = 13
            )
        }
        Column {
            Text(
                text = stringResource(R.string.reader_line_spacing, lineHeight),
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = lineHeight,
                onValueChange = { onLineHeightChange((it * 10f).roundToInt() / 10f) },
                valueRange = 1.3f..2.0f,
                steps = 6
            )
        }
    }
}

@Composable
private fun VoiceAndTimerSheetContent(
    voices: List<com.ttsaudiobook.app.tts.EdgeVoice>,
    isLoadingVoices: Boolean,
    selectedVoice: String,
    speechRate: Float,
    pitchHz: Int,
    sleepRemainingMs: Long?,
    sleepEndOfChapter: Boolean,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onRateChange: (Float) -> Unit,
    onPitchChange: (Int) -> Unit,
    onSetSleepTimer: (Int?) -> Unit
) {
    var search by remember { mutableStateOf("") }
    val filteredVoices = remember(voices, search) {
        if (search.isBlank()) voices
        else {
            val q = search.trim()
            voices.filter {
                it.friendlyName.contains(q, ignoreCase = true) ||
                    it.shortName.contains(q, ignoreCase = true) ||
                    it.locale.contains(q, ignoreCase = true)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.reader_voice_sheet_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )

        Column {
            Text(
                text = stringResource(R.string.reader_speed_label, speechRate),
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = speechRate,
                onValueChange = { onRateChange(((it * 20f).roundToInt() / 20f)) },
                valueRange = 0.5f..2.0f
            )
        }

        Column {
            val pitchText = if (pitchHz >= 0) "+$pitchHz" else pitchHz.toString()
            Text(
                text = stringResource(R.string.reader_pitch_label, pitchText),
                style = MaterialTheme.typography.bodyMedium
            )
            Slider(
                value = pitchHz.toFloat(),
                onValueChange = { onPitchChange(it.roundToInt()) },
                valueRange = -20f..20f
            )
        }

        Text(
            text = stringResource(R.string.reader_sleep_timer_title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val options = listOf(
                null to R.string.reader_sleep_off,
                15 to R.string.reader_sleep_15m,
                30 to R.string.reader_sleep_30m,
                60 to R.string.reader_sleep_60m,
                0 to R.string.reader_sleep_end_chapter
            )
            options.forEach { (minutes, labelResId) ->
                val isSelected = when (minutes) {
                    null -> sleepRemainingMs == null && !sleepEndOfChapter
                    0 -> sleepEndOfChapter
                    else -> sleepRemainingMs != null && !sleepEndOfChapter &&
                        ((sleepRemainingMs / 60_000L) in (minutes - 15)..minutes)
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { onSetSleepTimer(minutes) },
                    label = { Text(stringResource(labelResId), maxLines = 1, fontSize = 12.sp) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.reader_select_voice_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (isLoadingVoices) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }

        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            placeholder = { Text(stringResource(R.string.reader_search_voice_placeholder)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )

        LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
            itemsIndexed(filteredVoices, key = { _, v -> v.shortName }) { _, voice ->
                val selected = voice.shortName == selectedVoice
                val genderLabel = stringResource(
                    if (voice.gender.equals("Female", true)) {
                        R.string.reader_voice_female
                    } else {
                        R.string.reader_voice_male
                    }
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else Color.Transparent
                        )
                        .clickable { onSelectVoice(voice.shortName) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = voice.friendlyName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${voice.locale} • $genderLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onPreviewVoice(voice.shortName) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = stringResource(R.string.reader_voice_preview_cd)
                        )
                    }
                }
            }
        }
    }
}
