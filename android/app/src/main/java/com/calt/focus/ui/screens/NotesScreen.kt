package com.calt.focus.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.calt.focus.data.CaltHubClient
import com.calt.focus.data.ImportedNotesStore
import com.calt.focus.data.StudyShortsStore
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import com.calt.focus.data.NoteFile
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calt.focus.data.MdBlock
import com.calt.focus.data.NoteFormat
import com.calt.focus.data.NoteRenderers
import com.calt.focus.data.NoteTopic
import com.calt.focus.ui.CaltUiState
import com.calt.focus.ui.theme.FocusLine
import com.calt.focus.ui.theme.FocusTeal
import com.calt.focus.ui.theme.LimeAccent
import com.calt.focus.ui.theme.MutedText
import com.calt.focus.ui.theme.PaperNote
import com.calt.focus.ui.theme.SurfaceCard
import com.calt.focus.ui.theme.SurfaceElevated
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalTime
import java.util.Locale

private data class LocalPickedNote(
    val name: String,
    val ext: String,
    val text: String = "",
    val base64: String = "",
)

private enum class NoteKind(val label: String) {
    ALL("All"), NOTES("Notes"), DIAGRAMS("Diagrams"), PDF("PDF"), DOCS("Docs"), CODE("Code"), DATA("Data"), IMAGES("Images"),
}

private val diagramExts = setOf("mmd", "mermaid")

private fun kindOf(ext: String): NoteKind = when (ext.lowercase(Locale.US)) {
    in NoteRenderers.markdownExts, "txt" -> NoteKind.NOTES
    in diagramExts -> NoteKind.DIAGRAMS
    "pdf" -> NoteKind.PDF
    "docx", "pptx", "html", "htm" -> NoteKind.DOCS
    "csv", "tsv", "json", "ipynb" -> NoteKind.DATA
    in NoteRenderers.imageExts -> NoteKind.IMAGES
    else -> NoteKind.CODE
}

private fun extColor(ext: String): Color = when (kindOf(ext)) {
    NoteKind.NOTES -> FocusTeal
    NoteKind.DIAGRAMS -> Color(0xFF36C2B4)
    NoteKind.PDF -> Color(0xFFE5484D)
    NoteKind.DOCS -> Color(0xFF3E7BFA)
    NoteKind.DATA -> Color(0xFFF5A524)
    NoteKind.IMAGES -> Color(0xFFB46CFF)
    NoteKind.CODE, NoteKind.ALL -> Color(0xFF8A96A8)
}

private fun folderOf(path: String): String =
    path.replace('\\', '/').substringBeforeLast('/', "").ifBlank { "Top level" }

/** Recent and starred notes, kept on the phone only. Shared with Study Shorts overlay. */
internal object NotesPrefs {
    private const val PREF = "calt_notes_ui"
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun recent(ctx: Context): List<String> =
        p(ctx).getString("recent", "").orEmpty().split('\n').filter { it.isNotBlank() }

    fun pushRecent(ctx: Context, path: String): List<String> {
        val list = (listOf(path) + recent(ctx).filterNot { it == path }).take(8)
        p(ctx).edit().putString("recent", list.joinToString("\n")).apply()
        return list
    }

    fun starred(ctx: Context): Set<String> = p(ctx).getStringSet("starred", emptySet()).orEmpty().toSet()

    fun toggleStar(ctx: Context, path: String): Set<String> {
        val cur = starred(ctx)
        val next = if (path in cur) cur - path else cur + path
        p(ctx).edit().putStringSet("starred", next).apply()
        return next
    }

    fun readerStyle(ctx: Context): ReaderStyle {
        val sp = p(ctx)
        return ReaderStyle(
            fontScale = sp.getFloat("r_font_scale", 1.05f).coerceIn(0.75f, 1.65f),
            lineSpacing = sp.getInt("r_line_spacing", 1).coerceIn(0, 2),
            paragraphSpacing = sp.getInt("r_para_spacing", 1).coerceIn(0, 2),
            justifyText = sp.getBoolean("r_justify", false),
            fontKind = sp.getInt("r_font_kind", 0).coerceIn(0, 2),
            surfaceKind = sp.getInt("r_surface_kind", 0).coerceIn(0, ReaderPaperThemes.lastIndex),
            accentKind = sp.getInt("r_accent_kind", 0).coerceIn(0, ReaderAccents.lastIndex),
            borderColorKind = sp.getInt("r_border_color", 0).coerceIn(0, 3),
            borderWidthKind = sp.getInt("r_border_width", 1).coerceIn(0, 2),
            cardStyleKind = sp.getInt("r_card_style", 1).coerceIn(0, 2),
            swipeVertical = sp.getBoolean("r_swipe_vertical", true),
            keepAwake = sp.getBoolean("r_keep_awake", true),
        )
    }

    fun saveReaderStyle(ctx: Context, s: ReaderStyle) {
        p(ctx).edit()
            .putFloat("r_font_scale", s.fontScale)
            .putInt("r_line_spacing", s.lineSpacing)
            .putInt("r_para_spacing", s.paragraphSpacing)
            .putBoolean("r_justify", s.justifyText)
            .putInt("r_font_kind", s.fontKind)
            .putInt("r_surface_kind", s.surfaceKind)
            .putInt("r_accent_kind", s.accentKind)
            .putInt("r_border_color", s.borderColorKind)
            .putInt("r_border_width", s.borderWidthKind)
            .putInt("r_card_style", s.cardStyleKind)
            .putBoolean("r_swipe_vertical", s.swipeVertical)
            .putBoolean("r_keep_awake", s.keepAwake)
            .apply()
    }
}

@Composable
fun NotesScreen(
    state: CaltUiState,
    contentPadding: PaddingValues,
    onOpen: (String) -> Unit,
    onSelectTopic: (String) -> Unit,
    onAnswer: (Boolean) -> Unit,
    onDownloadAll: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onReadingChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var localNote by remember { mutableStateOf<LocalPickedNote?>(null) }
    var importedId by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf(ImportedNotesStore.list(context)) }
    var pendingDelete by remember { mutableStateOf<ImportedNotesStore.Entry?>(null) }
    var syncStatus by remember { mutableStateOf("") }
    var reading by rememberSaveable { mutableStateOf(state.openNotePath.isNotBlank()) }
    LaunchedEffect(reading) { onReadingChanged(reading) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onReadingChanged(false) } }
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf(NoteKind.ALL) }
    var recent by remember { mutableStateOf(NotesPrefs.recent(context)) }
    var starred by remember { mutableStateOf(NotesPrefs.starred(context)) }
    var requestedPath by remember { mutableStateOf("") }

    fun syncEntryToHub(entry: ImportedNotesStore.Entry) {
        scope.launch {
            syncStatus = "Syncing ${entry.name} to PC…"
            val bytes = ImportedNotesStore.readBytes(context, entry.id)
            if (bytes == null) {
                syncStatus = "Could not read imported file for sync"
                return@launch
            }
            val isBin = entry.ext in setOf("pdf", "docx", "pptx") || entry.ext in NoteRenderers.imageExts
            val hubPath = withContext(Dispatchers.IO) {
                CaltHubClient.uploadNoteFile(
                    state.hubConfig,
                    entry.hubPath.ifBlank { "phone_imports/${entry.id}_${entry.name}" },
                    text = if (isBin) null else bytes.toString(Charsets.UTF_8),
                    base64 = if (isBin) Base64.encodeToString(bytes, Base64.NO_WRAP) else null,
                )
            }
            if (hubPath != null) {
                ImportedNotesStore.markSynced(context, entry.id, hubPath)
                imported = ImportedNotesStore.list(context)
                syncStatus = "Synced to PC · $hubPath"
                onRefresh()
            } else {
                syncStatus = "Saved on phone — hub offline; will sync when connected (tap Refresh after hub is up)."
            }
        }
    }

    fun openImported(entry: ImportedNotesStore.Entry) {
        val bytes = ImportedNotesStore.readBytes(context, entry.id) ?: return
        val isBin = entry.ext in setOf("pdf", "docx", "pptx") || entry.ext in NoteRenderers.imageExts
        val text = if (isBin) "" else bytes.toString(Charsets.UTF_8)
        localNote = if (isBin) {
            LocalPickedNote(name = entry.name, ext = entry.ext, base64 = Base64.encodeToString(bytes, Base64.NO_WRAP))
        } else {
            LocalPickedNote(name = entry.name, ext = entry.ext, text = text)
        }
        importedId = entry.id
        requestedPath = ""
        if (!isBin && text.isNotBlank()) {
            val first = NoteFormat.cards(text).firstOrNull()?.id.orEmpty()
            StudyShortsStore.remember(context, entry.pathKey, entry.name, entry.ext, text, first)
        }
        reading = true
        if (!entry.synced) syncEntryToHub(entry)
    }

    val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "document"
            val ext = name.substringAfterLast('.', "txt").lowercase(Locale.US)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
            val entry = ImportedNotesStore.import(context, name, ext, bytes)
            imported = ImportedNotesStore.list(context)
            openImported(entry)
        }
    }

    fun openPc(path: String) {
        localNote = null
        importedId = null
        requestedPath = path
        recent = NotesPrefs.pushRecent(context, path)
        reading = true
        if (path != state.openNotePath) onOpen(path)
    }

    // Keep Study Shorts snapshot in sync with the open PC note body.
    LaunchedEffect(state.openNotePath, state.openNoteText, state.openNoteExt, state.openTopicId) {
        if (localNote != null) return@LaunchedEffect
        if (state.openNotePath.isBlank() || state.openNoteText.isBlank()) return@LaunchedEffect
        StudyShortsStore.remember(
            context,
            state.openNotePath,
            state.openNotePath.substringAfterLast('/'),
            state.openNoteExt,
            state.openNoteText,
            state.openTopicId,
        )
    }

    BackHandler(enabled = reading) { reading = false }

    val sortedFiles = remember(state.noteFiles) {
        state.noteFiles.sortedWith(
            compareBy<NoteFile>({ folderOf(it.path).lowercase(Locale.US) }, { it.name.lowercase(Locale.US) }),
        )
    }
    val visibleFiles = remember(sortedFiles, query, kind) {
        val q = query.trim()
        sortedFiles.filter { f ->
            (kind == NoteKind.ALL || kindOf(f.ext) == kind) && (q.isEmpty() || f.path.contains(q, ignoreCase = true))
        }
    }

    if (pendingDelete != null) {
        val victim = pendingDelete!!
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete imported note?") },
            text = {
                Text(
                    if (victim.synced && victim.hubPath.isNotBlank()) {
                        "Remove “${victim.name}” from this phone and delete ${victim.hubPath} on the PC."
                    } else {
                        "Remove “${victim.name}” from this phone. It was not synced to the PC yet."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val removed = ImportedNotesStore.delete(context, victim.id)
                        imported = ImportedNotesStore.list(context)
                        if (importedId == victim.id) {
                            localNote = null
                            importedId = null
                            reading = false
                        }
                        pendingDelete = null
                        val hubPath = removed?.hubPath.orEmpty()
                        if (removed?.synced == true && hubPath.startsWith("phone_imports/")) {
                            scope.launch {
                                val ok = CaltHubClient.deleteNoteFile(state.hubConfig, hubPath)
                                syncStatus = if (ok) "Deleted on phone + PC" else "Deleted on phone (PC delete failed — remove $hubPath manually)"
                                if (ok) onRefresh()
                            }
                        }
                    },
                ) { Text("Delete", color = Color(0xFFE5484D)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }

    if (reading) {
        NoteReader(
            state = state,
            contentPadding = contentPadding,
            localNote = localNote,
            requestedPath = requestedPath,
            navFiles = visibleFiles.ifEmpty { sortedFiles },
            starred = starred,
            onToggleStar = { starred = NotesPrefs.toggleStar(context, it) },
            onBack = { reading = false },
            onOpenPc = { openPc(it) },
            onSelectTopic = { id ->
                onSelectTopic(id)
                StudyShortsStore.updateTopic(context, id)
            },
            onAnswer = onAnswer,
        )
    } else {
        NoteLibrary(
            state = state,
            contentPadding = contentPadding,
            allFiles = sortedFiles,
            visibleFiles = visibleFiles,
            query = query,
            onQuery = { query = it },
            kind = kind,
            onKind = { kind = it },
            recent = recent,
            starred = starred,
            imported = imported,
            localName = localNote?.name,
            syncStatus = syncStatus,
            onToggleStar = { starred = NotesPrefs.toggleStar(context, it) },
            onOpenPc = { openPc(it) },
            onOpenImported = { openImported(it) },
            onDeleteImported = { pendingDelete = it },
            onContinue = { reading = true },
            onOpenPhone = { openDocLauncher.launch(arrayOf("*/*")) },
            onRefresh = onRefresh,
            onDownloadAll = onDownloadAll,
        )
    }
}

@Composable
private fun NoteLibrary(
    state: CaltUiState,
    contentPadding: PaddingValues,
    allFiles: List<NoteFile>,
    visibleFiles: List<NoteFile>,
    query: String,
    onQuery: (String) -> Unit,
    kind: NoteKind,
    onKind: (NoteKind) -> Unit,
    recent: List<String>,
    starred: Set<String>,
    imported: List<ImportedNotesStore.Entry>,
    localName: String?,
    syncStatus: String,
    onToggleStar: (String) -> Unit,
    onOpenPc: (String) -> Unit,
    onOpenImported: (ImportedNotesStore.Entry) -> Unit,
    onDeleteImported: (ImportedNotesStore.Entry) -> Unit,
    onContinue: () -> Unit,
    onOpenPhone: () -> Unit,
    onRefresh: () -> Unit,
    onDownloadAll: () -> Unit,
) {
    val byPath = remember(allFiles) { allFiles.associateBy { it.path } }
    val counts = remember(allFiles) { allFiles.groupingBy { kindOf(it.ext) }.eachCount() }
    val groups = remember(visibleFiles) { visibleFiles.groupBy { folderOf(it.path) } }
    val searching = query.isNotBlank() || kind != NoteKind.ALL
    var expanded by remember { mutableStateOf(setOf(folderOf(state.openNotePath))) }
    val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
    val block = state.currentBlock(nowMin)

    // Shared hierarchy navigation state (synced with PC NOTES_ROOT over Tailscale)
    val libScope = rememberCoroutineScope()
    var currentDir by remember { mutableStateOf("") }
    var dirHistory by remember { mutableStateOf(emptyList<String>()) }
    var hubDirs by remember { mutableStateOf(emptyList<String>()) }
    var fsMessage by remember { mutableStateOf("") }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // (relPath, isDir)
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // (relPath, isDir)

    fun refreshDirs() {
        libScope.launch {
            hubDirs = CaltHubClient.fetchNoteDirs(state.hubConfig)
        }
    }
    LaunchedEffect(state.noteFiles.size, state.hubConfig.baseUrl) { refreshDirs() }

    fun navigateTo(target: String, pushHistory: Boolean = true) {
        val clean = target.trim('/')
        if (clean == currentDir) return
        if (pushHistory) dirHistory = (dirHistory + currentDir).takeLast(32)
        currentDir = clean
    }
    fun navigateBack() {
        if (dirHistory.isNotEmpty()) {
            val prev = dirHistory.last()
            dirHistory = dirHistory.dropLast(1)
            currentDir = prev
        } else if (currentDir.isNotEmpty()) {
            currentDir = currentDir.substringBeforeLast('/', "")
        }
    }
    fun navigateUp() {
        if (currentDir.isEmpty()) return
        dirHistory = (dirHistory + currentDir).takeLast(32)
        currentDir = currentDir.substringBeforeLast('/', "")
    }

    BackHandler(enabled = !searching && (currentDir.isNotEmpty() || dirHistory.isNotEmpty())) {
        navigateBack()
    }

    // Direct child folders & files of currentDir (combining both file paths and empty hubDirs)
    val childFolders = remember(allFiles, hubDirs, currentDir) {
        val prefix = if (currentDir.isEmpty()) "" else "$currentDir/"
        val set = linkedSetOf<String>()
        allFiles.forEach { f ->
            val p = f.path.replace('\\', '/')
            if (p.startsWith(prefix)) {
                val rest = p.removePrefix(prefix)
                if ('/' in rest) set.add(rest.substringBefore('/'))
            }
        }
        hubDirs.forEach { d ->
            val p = d.replace('\\', '/').trim('/')
            if (p.startsWith(prefix) && p.length > prefix.length) {
                val rest = p.removePrefix(prefix)
                set.add(rest.substringBefore('/'))
            }
        }
        set.sortedBy { it.lowercase(Locale.US) }
    }
    val childFiles = remember(allFiles, currentDir) {
        val prefix = if (currentDir.isEmpty()) "" else "$currentDir/"
        allFiles.filter { f ->
            val p = f.path.replace('\\', '/')
            p.startsWith(prefix) && '/' !in p.removePrefix(prefix)
        }.sortedBy { it.name.lowercase(Locale.US) }
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("New folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    placeholder = { Text("Folder name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val clean = newFolderName.trim().replace('\\', '/').trim('/')
                        if (clean.isNotEmpty()) {
                            val rel = if (currentDir.isEmpty()) clean else "$currentDir/$clean"
                            showNewFolderDialog = false
                            newFolderName = ""
                            libScope.launch {
                                val ok = CaltHubClient.createNoteFolder(state.hubConfig, rel)
                                fsMessage = if (ok) "Created folder $rel" else "Failed to create folder (check PC hub)"
                                if (ok) { refreshDirs(); onRefresh() }
                            }
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("Cancel") } },
        )
    }

    renameTarget?.let { (srcPath, isDir) ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(if (isDir) "Rename / move folder" else "Rename / move note") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    placeholder = { Text("New path (e.g. Folder/name.md)") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val dst = renameInput.trim().replace('\\', '/').trim('/')
                        renameTarget = null
                        if (dst.isNotEmpty() && dst != srcPath) {
                            libScope.launch {
                                val ok = CaltHubClient.moveNoteItem(state.hubConfig, srcPath, dst)
                                fsMessage = if (ok) "Moved to $dst" else "Move failed (check PC hub)"
                                if (ok) { refreshDirs(); onRefresh() }
                            }
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }

    deleteTarget?.let { (delPath, isDir) ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(if (isDir) "Delete folder on PC?" else "Delete note on PC?") },
            text = { Text("Remove “$delPath” from the shared notes folder on your PC?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        libScope.launch {
                            val ok = CaltHubClient.deleteNoteFile(state.hubConfig, delPath)
                            fsMessage = if (ok) "Deleted $delPath" else "Delete failed (check PC hub)"
                            if (ok) { refreshDirs(); onRefresh() }
                        }
                    },
                ) { Text("Delete", color = Color(0xFFF87171)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
    val continueName = localName ?: state.openNotePath.takeIf { it.isNotBlank() }?.substringAfterLast('/')

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "now") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(SurfaceCard, RoundedCornerShape(16.dp))
                    .border(1.dp, FocusLine, RoundedCornerShape(16.dp))
                    .padding(14.dp),
            ) {
                Text("NOW", color = MutedText, fontSize = 11.sp, letterSpacing = 1.2.sp)
                Text(
                    block?.let { "${it.title} · ${it.startClock}–${it.endClock}" } ?: "No block running",
                    color = PaperNote,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (continueName != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(FocusTeal.copy(alpha = 0.22f))
                            .clickable(onClick = onContinue)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null, tint = LimeAccent, modifier = Modifier.size(18.dp))
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text("Continue reading", color = MutedText, fontSize = 11.sp)
                            Text(
                                continueName + if (localName == null && state.openTopicId.isNotBlank()) " · ${state.openTopicId}" else "",
                                color = PaperNote,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = PaperNote)
                    }
                }
            }
        }
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search ${allFiles.size} notes by name or folder", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, contentDescription = "Clear search") }
                    }
                },
                shape = RoundedCornerShape(14.dp),
            )
        }
        item(key = "kinds") {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NoteKind.entries.forEach { k ->
                    val n = if (k == NoteKind.ALL) allFiles.size else counts[k] ?: 0
                    if (k == NoteKind.ALL || n > 0) {
                        FilterChip(
                            selected = kind == k,
                            onClick = { onKind(k) },
                            label = { Text("${k.label}  $n", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = SurfaceCard,
                                labelColor = MutedText,
                                selectedContainerColor = FocusTeal.copy(alpha = 0.55f),
                                selectedLabelColor = PaperNote,
                            ),
                        )
                    }
                }
            }
        }
        item(key = "actions") {
            Column {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillAction(Icons.Default.FileOpen, "Import", filled = true, onClick = onOpenPhone)
                    PillAction(Icons.Default.CreateNewFolder, "New folder", onClick = {
                        newFolderName = ""
                        showNewFolderDialog = true
                    })
                    PillAction(Icons.Default.Refresh, "Refresh", onClick = {
                        refreshDirs()
                        onRefresh()
                    })
                    PillAction(Icons.Default.DownloadForOffline, "Save offline", onClick = onDownloadAll)
                }
                if (fsMessage.isNotBlank()) {
                    Text(fsMessage, color = LimeAccent, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
                Text(
                    "Import saves on this phone and syncs into PC notes/phone_imports when the hub is up. Blocking IG / Reddit / YouTube opens Study Shorts from your last-read note.",
                    color = MutedText,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (syncStatus.isNotBlank()) {
                    Text(syncStatus, color = LimeAccent, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
                if (state.noteStatus.isNotBlank()) {
                    Text(state.noteStatus, color = MutedText, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        if (!searching && imported.isNotEmpty()) {
            item(key = "h:phone") { SectionLabel("ON THIS PHONE") }
            items(imported, key = { "i:" + it.id }) { entry ->
                ImportedNoteRow(
                    entry = entry,
                    selected = localName == entry.name,
                    onClick = { onOpenImported(entry) },
                    onDelete = { onDeleteImported(entry) },
                )
            }
        }

        if (!searching) {
            val starFiles = allFiles.filter { it.path in starred }
            if (starFiles.isNotEmpty()) {
                item(key = "h:star") { SectionLabel("STARRED") }
                items(starFiles, key = { "s:" + it.path }) { f ->
                    NoteFileRow(f, f.path == state.openNotePath, true, { onOpenPc(f.path) }, { onToggleStar(f.path) })
                }
            }
            val recentFiles = recent.mapNotNull { byPath[it] }.filterNot { it.path in starred }.take(5)
            if (recentFiles.isNotEmpty()) {
                item(key = "h:recent") { SectionLabel("RECENT") }
                items(recentFiles, key = { "r:" + it.path }) { f ->
                    NoteFileRow(f, f.path == state.openNotePath, false, { onOpenPc(f.path) }, { onToggleStar(f.path) })
                }
            }
            item(key = "h:browser") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionLabel("SHARED FILES (TAILSCALE SYNC)")
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceCard)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val canBack = dirHistory.isNotEmpty()
                        val canUp = currentDir.isNotEmpty()
                        IconButton(
                            onClick = { navigateBack() },
                            enabled = canBack,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = if (canBack) PaperNote else MutedText.copy(alpha = 0.35f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(
                            onClick = { navigateUp() },
                            enabled = canUp,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Default.ArrowUpward,
                                contentDescription = "Up one level",
                                tint = if (canUp) PaperNote else MutedText.copy(alpha = 0.35f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Row(
                            Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Root",
                                color = if (currentDir.isEmpty()) LimeAccent else PaperNote,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { navigateTo("") }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                            val segs = if (currentDir.isEmpty()) emptyList() else currentDir.split('/')
                            segs.forEachIndexed { idx, seg ->
                                Text("›", color = MutedText, fontSize = 12.sp)
                                val target = segs.take(idx + 1).joinToString("/")
                                val isLast = idx == segs.lastIndex
                                Text(
                                    seg,
                                    color = if (isLast) LimeAccent else PaperNote,
                                    fontSize = 12.sp,
                                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { navigateTo(target) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!searching) {
            items(childFolders, key = { "dir:$currentDir/$it" }) { folderName ->
                val fullRel = if (currentDir.isEmpty()) folderName else "$currentDir/$folderName"
                val count = allFiles.count { f ->
                    val p = f.path.replace('\\', '/')
                    p.startsWith("$fullRel/")
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceCard)
                        .clickable { navigateTo(fullRel) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(folderName, color = PaperNote, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("$count ${if (count == 1) "file" else "files"}", color = MutedText, fontSize = 11.sp)
                    }
                    IconButton(
                        onClick = { renameInput = fullRel; renameTarget = fullRel to true },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename folder", tint = MutedText, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = { deleteTarget = fullRel to true },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete folder", tint = MutedText, modifier = Modifier.size(16.dp))
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MutedText, modifier = Modifier.size(18.dp))
                }
            }
            items(childFiles, key = { "cf:" + it.path }) { f ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        NoteFileRow(f, f.path == state.openNotePath, f.path in starred, { onOpenPc(f.path) }, { onToggleStar(f.path) })
                    }
                    IconButton(
                        onClick = { renameInput = f.path; renameTarget = f.path to false },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename/Move", tint = MutedText, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = { deleteTarget = f.path to false },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MutedText, modifier = Modifier.size(16.dp))
                    }
                }
            }
            if (childFolders.isEmpty() && childFiles.isEmpty()) {
                item(key = "empty_dir") {
                    Text(
                        "This folder is empty. Tap New folder or Import to add files.",
                        color = MutedText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                }
            }
        } else {
            if (visibleFiles.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No notes match your search.",
                        color = MutedText,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
            val autoOpen = searching || groups.size <= 3
            groups.forEach { (folder, files) ->
                val open = autoOpen || folder in expanded
                item(key = "g:$folder") {
                    FolderHeader(folder, files.size, open) {
                        if (!autoOpen) expanded = if (folder in expanded) expanded - folder else expanded + folder
                    }
                }
                if (open) {
                    items(files, key = { "f:" + it.path }) { f ->
                        NoteFileRow(f, f.path == state.openNotePath, f.path in starred, { onOpenPc(f.path) }, { onToggleStar(f.path) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NoteReader(
    state: CaltUiState,
    contentPadding: PaddingValues,
    localNote: LocalPickedNote?,
    requestedPath: String,
    navFiles: List<NoteFile>,
    starred: Set<String>,
    onToggleStar: (String) -> Unit,
    onBack: () -> Unit,
    onOpenPc: (String) -> Unit,
    onSelectTopic: (String) -> Unit,
    onAnswer: (Boolean) -> Unit,
) {
    val wantedPath = if (localNote != null) "" else requestedPath.ifBlank { state.openNotePath }
    val loading = localNote == null && state.noteStatus.startsWith("Opening ")
    val showContent = localNote != null || (wantedPath.isNotBlank() && wantedPath == state.openNotePath)
    val failed = localNote == null && !loading && !showContent && wantedPath.isNotBlank()

    val activeExt = (localNote?.ext ?: state.openNoteExt).lowercase(Locale.US)
    val activeText = localNote?.text ?: state.openNoteText
    val activeBase64 = localNote?.base64 ?: state.openNoteBase64
    val activePath = localNote?.name ?: state.openNotePath
    val title = localNote?.name ?: wantedPath.substringAfterLast('/').ifBlank { "Note" }
    val shownExt = if (showContent) activeExt else wantedPath.substringAfterLast('.', "")

    val topics = remember(activeText, activeExt) {
        if (activeExt in NoteRenderers.markdownExts) NoteFormat.cards(activeText) else emptyList()
    }
    val isSwipeDeck = showContent && activeExt in NoteRenderers.markdownExts && topics.isNotEmpty()
    val topicIndex = topics.indexOfFirst { it.id == state.openTopicId }.coerceAtLeast(0)
    val topic = if (showContent) topics.getOrNull(topicIndex) else null
    var showTopics by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    var readerStyle by remember { mutableStateOf(NotesPrefs.readerStyle(ctx)) }
    val hostView = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(readerStyle.keepAwake) {
        hostView.keepScreenOn = readerStyle.keepAwake
        onDispose { hostView.keepScreenOn = false }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(activePath) { listState.scrollToItem(0) }

    val fileIndex = if (localNote != null) -1 else navFiles.indexOfFirst { it.path == wantedPath }
    val prevFile = if (fileIndex > 0) navFiles[fileIndex - 1] else null
    val nextFile = if (fileIndex >= 0) navFiles.getOrNull(fileIndex + 1) else null

    val hdrBg = if (isSwipeDeck) {
        if (readerStyle.isLight) readerStyle.elevatedBg.copy(alpha = 0.72f) else Color.Transparent
    } else {
        SurfaceCard
    }
    val hdrChipBg = if (isSwipeDeck) readerStyle.cardBg else SurfaceElevated
    val hdrText = if (isSwipeDeck) readerStyle.textColor else PaperNote
    val hdrMuted = if (isSwipeDeck) readerStyle.mutedColor else MutedText
    val hdrAccent = if (isSwipeDeck) readerStyle.accentColor else LimeAccent
    val displayTitle = remember(title, isSwipeDeck) {
        if (!isSwipeDeck) title
        else title
            .replace(Regex("""\.(md|markdown|txt)$""", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(hdrBg)
            .padding(top = contentPadding.calculateTopPadding()),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (isSwipeDeck) hdrChipBg.copy(alpha = 0.7f) else Color.Transparent)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back to library",
                    tint = hdrText,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    displayTitle,
                    color = hdrText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!isSwipeDeck) {
                    Text(
                        buildString {
                            append(if (localNote != null) "Phone file" else folderOf(wantedPath))
                            if (shownExt.isNotBlank()) append(" · ").append(shownExt.uppercase(Locale.US))
                            if (fileIndex >= 0) append(" · ${fileIndex + 1}/${navFiles.size}")
                        },
                        color = hdrMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (isSwipeDeck) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(hdrChipBg)
                        .border(1.dp, readerStyle.borderBase.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                        .clickable { showTopics = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${topicIndex + 1}/${topics.size}", color = hdrAccent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "All cards", tint = hdrMuted, modifier = Modifier.size(15.dp))
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(hdrChipBg)
                        .border(1.dp, readerStyle.borderBase.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
                        .clickable { showTools = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Aa", color = hdrText, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            if (localNote == null && wantedPath.isNotBlank()) {
                val on = wantedPath in starred
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (isSwipeDeck && on) hdrAccent.copy(alpha = 0.16f) else Color.Transparent)
                        .clickable { onToggleStar(wantedPath) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (on) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = if (on) "Unstar" else "Star",
                        tint = if (on) hdrAccent else hdrMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (!isSwipeDeck) {
                IconButton(onClick = { prevFile?.let { onOpenPc(it.path) } }, enabled = prevFile != null) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "Previous file")
                }
                IconButton(onClick = { nextFile?.let { onOpenPc(it.path) } }, enabled = nextFile != null) {
                    Icon(Icons.Default.ChevronRight, contentDescription = "Next file")
                }
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = hdrAccent)

        if (isSwipeDeck) {
            NoteSwipeDeck(
                cards = topics,
                selectedTopicId = topic?.id.orEmpty(),
                noteTitle = displayTitle,
                nextFile = nextFile,
                bottomPadding = contentPadding.calculateBottomPadding(),
                onTopicChanged = onSelectTopic,
                onAnswer = onAnswer,
                onOpenNextFile = onOpenPc,
                onBack = onBack,
                onOpenTopicSheet = { showTopics = true },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                style = readerStyle,
                onFontScaleChanged = { newScale ->
                    val next = readerStyle.copy(fontScale = newScale.coerceIn(0.75f, 1.65f))
                    readerStyle = next
                    NotesPrefs.saveReaderStyle(ctx, next)
                },
            )
        } else {
            HorizontalDivider(color = FocusLine)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = 10.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    failed -> item {
                        Column(
                            Modifier.fillMaxWidth().background(SurfaceCard, RoundedCornerShape(16.dp)).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(state.noteStatus.ifBlank { "Could not open this note." }, color = Color(0xFFF87171), fontSize = 13.sp)
                            OutlinedButton(onClick = { onOpenPc(wantedPath) }) { Text("Try again") }
                        }
                    }
                    !showContent -> item {
                        Text(if (loading) "Opening…" else "Pick a note from the library.", color = MutedText, fontSize = 13.sp)
                    }
                    activeExt == "pdf" && activeBase64.isNotBlank() -> item { PdfNoteViewer(activeBase64) }
                    activeExt == "docx" && activeBase64.isNotBlank() -> item { DocxNoteViewer(activeBase64) }
                    activeExt == "pptx" && activeBase64.isNotBlank() -> item { PptxNoteViewer(activeBase64) }
                    activeExt in NoteRenderers.imageExts && activeBase64.isNotBlank() -> item { ImageNoteViewer(activeBase64) }
                    activeExt == "ipynb" && activeText.isNotBlank() -> item { NotebookViewer(activeText) }
                    (activeExt == "csv" || activeExt == "tsv") && activeText.isNotBlank() -> item {
                        CsvNoteViewer(activeText, if (activeExt == "tsv") '\t' else ',')
                    }
                    (activeExt == "html" || activeExt == "htm") && activeText.isNotBlank() -> item {
                        SelectionContainer { PlainTextCard("HTML", NoteRenderers.htmlToText(activeText)) }
                    }
                    activeExt in diagramExts && activeText.isNotBlank() -> item {
                        MermaidCodeBlock(activeText)
                    }
                    activeExt in NoteRenderers.markdownExts && activeText.isNotBlank() -> item {
                        SelectionContainer {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(SurfaceCard, RoundedCornerShape(16.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MarkdownBlocksView(activeText)
                            }
                        }
                    }
                    activeExt == "json" && activeText.isNotBlank() -> item {
                        SelectionContainer { CodeCard("JSON", NoteRenderers.prettyJson(activeText)) }
                    }
                    activeExt in NoteRenderers.codeExts && activeText.isNotBlank() -> item {
                        SelectionContainer { CodeCard(activeExt.uppercase(Locale.US), activeText) }
                    }
                    activeText.isNotBlank() -> item {
                        SelectionContainer { PlainTextCard(activeExt.uppercase(Locale.US).ifBlank { "TEXT" }, activeText) }
                    }
                    else -> item { Text("This note is empty.", color = MutedText, fontSize = 13.sp) }
                }
            }
        }
    }

    if (showTopics && topics.isNotEmpty()) {
        TopicSheet(
            topics = topics,
            currentId = topic?.id,
            style = readerStyle,
            onPick = {
                onSelectTopic(it)
                showTopics = false
            },
            onDismiss = { showTopics = false },
        )
    }

    if (showTools) {
        ReaderToolsSheet(
            style = readerStyle,
            onChange = { next ->
                readerStyle = next
                NotesPrefs.saveReaderStyle(ctx, next)
            },
            onCopyPage = {
                val text = buildString {
                    topic?.let {
                        appendLine(it.title)
                        appendLine()
                        append(it.body)
                    } ?: append(activeText)
                }.trim()
                if (text.isNotBlank()) {
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText(title, text))
                    android.widget.Toast.makeText(ctx, "Page copied to clipboard", android.widget.Toast.LENGTH_SHORT).show()
                }
                showTools = false
            },
            onDismiss = { showTools = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderToolsSheet(
    style: ReaderStyle,
    onChange: (ReaderStyle) -> Unit,
    onCopyPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accent = style.accentColor
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = style.elevatedBg,
        labelColor = style.mutedColor,
        selectedContainerColor = accent.copy(alpha = 0.22f),
        selectedLabelColor = accent,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = style.cardBg,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Reader & theme", color = style.textColor, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("${(style.fontScale * 100).toInt()}%", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }

            // Font size control (also adjustable by pinching with two fingers)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = { onChange(style.copy(fontScale = (style.fontScale - 0.1f).coerceIn(0.75f, 1.65f))) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) { Text("A−", fontWeight = FontWeight.Bold, color = style.textColor) }
                androidx.compose.material3.Slider(
                    value = style.fontScale,
                    onValueChange = { onChange(style.copy(fontScale = it)) },
                    valueRange = 0.75f..1.65f,
                    steps = 8,
                    colors = androidx.compose.material3.SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent,
                        inactiveTrackColor = style.borderBase,
                    ),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = { onChange(style.copy(fontScale = (style.fontScale + 0.1f).coerceIn(0.75f, 1.65f))) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) { Text("A+", fontWeight = FontWeight.Bold, color = style.textColor) }
            }

            // Paper theme swatches (7 dark + light themes)
            Text("Paper theme", color = style.mutedColor, fontSize = 11.sp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderPaperThemes.forEach { theme ->
                    val selected = style.surfaceKind == theme.id
                    Column(
                        modifier = Modifier
                            .width(74.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(theme.cardBg)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) accent else theme.borderColor,
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable { onChange(style.copy(surfaceKind = theme.id)) }
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            "Aa",
                            color = theme.textColor,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = style.fontFamily,
                        )
                        Text(
                            theme.label,
                            color = theme.mutedColor,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Accent color swatches
            Text("Accent color", color = style.mutedColor, fontSize = 11.sp)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ReaderAccents.forEach { acc ->
                    val selected = style.accentKind == acc.id
                    val dotColor = if (style.isLight) acc.onLight else acc.onDark
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onChange(style.copy(accentKind = acc.id)) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(dotColor)
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) style.textColor else Color.Transparent,
                                    shape = androidx.compose.foundation.shape.CircleShape,
                                ),
                        )
                        Text(
                            acc.label,
                            color = if (selected) style.textColor else style.mutedColor,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            // Card style (Flat / 3D Stack / 3D Neon)
            Text("Card style", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Flat", "3D Stack", "3D Neon").forEachIndexed { idx, lbl ->
                    val sel = style.cardStyleKind == idx
                    FilterChip(
                        selected = sel,
                        onClick = { onChange(style.copy(cardStyleKind = idx)) },
                        label = { Text(lbl, fontSize = 12.sp) },
                        colors = chipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = sel,
                            borderColor = style.borderBase,
                            selectedBorderColor = accent.copy(alpha = 0.75f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Border color
            Text("Card border", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Theme", "Accent", "Glow", "None").forEachIndexed { idx, lbl ->
                    val sel = style.borderColorKind == idx
                    FilterChip(
                        selected = sel,
                        onClick = { onChange(style.copy(borderColorKind = idx)) },
                        label = { Text(lbl, fontSize = 11.5.sp) },
                        colors = chipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = sel,
                            borderColor = style.borderBase,
                            selectedBorderColor = accent.copy(alpha = 0.75f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Border thickness
            if (style.borderColorKind != 3) {
                Text("Border thickness", color = style.mutedColor, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Thin", "Normal", "Bold").forEachIndexed { idx, lbl ->
                        val sel = style.borderWidthKind == idx
                        FilterChip(
                            selected = sel,
                            onClick = { onChange(style.copy(borderWidthKind = idx)) },
                            label = { Text(lbl, fontSize = 12.sp) },
                            colors = chipColors,
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = sel,
                                borderColor = style.borderBase,
                                selectedBorderColor = accent.copy(alpha = 0.75f),
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Card navigation gesture
            Text("Card navigation", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = style.swipeVertical,
                    onClick = { onChange(style.copy(swipeVertical = true)) },
                    label = { Text("↑↓ Swipe at end", fontSize = 12.sp) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = style.swipeVertical,
                        borderColor = style.borderBase,
                        selectedBorderColor = accent.copy(alpha = 0.75f),
                    ),
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = !style.swipeVertical,
                    onClick = { onChange(style.copy(swipeVertical = false)) },
                    label = { Text("←→ Side swipe", fontSize = 12.sp) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = !style.swipeVertical,
                        borderColor = style.borderBase,
                        selectedBorderColor = accent.copy(alpha = 0.75f),
                    ),
                    modifier = Modifier.weight(1f),
                )
            }

            // Text alignment (Left vs Justify)
            Text("Text alignment", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !style.justifyText,
                    onClick = { onChange(style.copy(justifyText = false)) },
                    label = { Text("Left aligned", fontSize = 12.sp) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = !style.justifyText,
                        borderColor = style.borderBase,
                        selectedBorderColor = accent.copy(alpha = 0.75f),
                    ),
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = style.justifyText,
                    onClick = { onChange(style.copy(justifyText = true)) },
                    label = { Text("Justify", fontSize = 12.sp) },
                    colors = chipColors,
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = style.justifyText,
                        borderColor = style.borderBase,
                        selectedBorderColor = accent.copy(alpha = 0.75f),
                    ),
                    modifier = Modifier.weight(1f),
                )
            }

            // Line spacing
            Text("Line spacing", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Compact", "Comfort", "Airy").forEachIndexed { idx, lbl ->
                    val sel = style.lineSpacing == idx
                    FilterChip(
                        selected = sel,
                        onClick = { onChange(style.copy(lineSpacing = idx)) },
                        label = { Text(lbl, fontSize = 12.sp) },
                        colors = chipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = sel,
                            borderColor = style.borderBase,
                            selectedBorderColor = accent.copy(alpha = 0.75f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Paragraph spacing
            Text("Paragraph spacing", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Tight", "Normal", "Relaxed").forEachIndexed { idx, lbl ->
                    val sel = style.paragraphSpacing == idx
                    FilterChip(
                        selected = sel,
                        onClick = { onChange(style.copy(paragraphSpacing = idx)) },
                        label = { Text(lbl, fontSize = 12.sp) },
                        colors = chipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = sel,
                            borderColor = style.borderBase,
                            selectedBorderColor = accent.copy(alpha = 0.75f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Typeface
            Text("Typeface", color = style.mutedColor, fontSize = 11.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Sans", "Serif", "Mono").forEachIndexed { idx, lbl ->
                    val sel = style.fontKind == idx
                    FilterChip(
                        selected = sel,
                        onClick = { onChange(style.copy(fontKind = idx)) },
                        label = { Text(lbl, fontSize = 12.sp) },
                        colors = chipColors,
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = sel,
                            borderColor = style.borderBase,
                            selectedBorderColor = accent.copy(alpha = 0.75f),
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Keep screen awake + Copy page
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Keep screen awake", color = style.textColor, fontSize = 13.sp, modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(
                    checked = style.keepAwake,
                    onCheckedChange = { onChange(style.copy(keepAwake = it)) },
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = style.cardBg,
                        checkedTrackColor = accent,
                        uncheckedBorderColor = style.borderBase,
                    ),
                )
            }
            OutlinedButton(onClick = onCopyPage, modifier = Modifier.fillMaxWidth()) {
                Text("Copy current page text", color = accent)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicSheet(
    topics: List<NoteTopic>,
    currentId: String?,
    style: ReaderStyle = ReaderStyle(),
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val accent = style.accentColor
    val initialIndex = remember(topics, currentId) {
        topics.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
    }
    val itemHeight = 52.dp
    val dialHeight = itemHeight * 5
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val snapFling = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(lazyListState = listState)
    val centeredIndex by remember {
        androidx.compose.runtime.derivedStateOf {
            val info = listState.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { kotlin.math.abs((it.offset + it.size / 2) - center) }?.index
                ?: initialIndex
        }
    }
    var lastTick by remember { mutableIntStateOf(initialIndex) }
    LaunchedEffect(centeredIndex) {
        if (centeredIndex != lastTick) {
            lastTick = centeredIndex
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val focusedTopic = topics.getOrNull(centeredIndex)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = style.cardBg,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Jump to topic",
                    color = style.textColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${centeredIndex + 1} / ${topics.size}",
                    color = accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Box(
                modifier = Modifier.fillMaxWidth().height(dialHeight),
                contentAlignment = Alignment.Center,
            ) {
                // Center highlight band for the wheel dial
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accent.copy(alpha = 0.16f))
                        .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(14.dp)),
                )

                LazyColumn(
                    state = listState,
                    flingBehavior = snapFling,
                    contentPadding = PaddingValues(vertical = itemHeight * 2),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(topics.size, key = { topics[it].id }) { idx ->
                        val t = topics[idx]
                        val dist = kotlin.math.abs(idx - centeredIndex)
                        val rowAlpha = when (dist) {
                            0 -> 1f
                            1 -> 0.58f
                            else -> 0.28f
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(itemHeight)
                                .clickable {
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    if (idx == centeredIndex) {
                                        onPick(t.id)
                                    } else {
                                        scope.launch { listState.animateScrollToItem(idx) }
                                    }
                                }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${idx + 1}",
                                color = if (dist == 0) accent else style.mutedColor.copy(alpha = rowAlpha),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .background(style.elevatedBg.copy(alpha = rowAlpha), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                            Text(
                                t.title,
                                color = style.textColor.copy(alpha = rowAlpha),
                                fontSize = if (dist == 0) 15.sp else 13.sp,
                                fontWeight = if (dist == 0) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 10.dp),
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { focusedTopic?.let { onPick(it.id) } },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = style.cardBg,
                ),
            ) {
                Text(
                    focusedTopic?.let { "Open ${centeredIndex + 1} · ${it.title}" } ?: "Open",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ImportedNoteRow(
    entry: ImportedNotesStore.Entry,
    selected: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = extColor(entry.ext)
    val kb = (entry.bytes / 1024.0).coerceAtLeast(0.1)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) FocusTeal.copy(alpha = 0.22f) else SurfaceCard)
            .border(1.dp, if (selected) FocusTeal else FocusLine, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(c.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(entry.ext.uppercase(Locale.US).take(4), color = c, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(entry.name, color = PaperNote, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                buildString {
                    append(if (entry.synced) "Synced to PC" else "On phone")
                    append(" · ")
                    append("%.0f".format(kb))
                    append(" KB")
                },
                color = if (entry.synced) LimeAccent else MutedText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Delete imported note", tint = Color(0xFFE5484D).copy(alpha = 0.9f))
        }
    }
}

@Composable
private fun NoteFileRow(file: NoteFile, selected: Boolean, starred: Boolean, onClick: () -> Unit, onStar: () -> Unit) {
    val c = extColor(file.ext)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) FocusTeal.copy(alpha = 0.22f) else SurfaceCard)
            .border(1.dp, if (selected) FocusTeal else FocusLine, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(c.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(file.ext.uppercase(Locale.US).take(4), color = c, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(file.name, color = PaperNote, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(folderOf(file.path), color = MutedText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onStar) {
            Icon(
                if (starred) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (starred) "Unstar" else "Star",
                tint = if (starred) LimeAccent else MutedText,
            )
        }
    }
}

@Composable
private fun FolderHeader(name: String, count: Int, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (open) Icons.Default.FolderOpen else Icons.Default.Folder, contentDescription = null, tint = LimeAccent, modifier = Modifier.size(18.dp))
        Text(
            name,
            color = PaperNote,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        Text("$count", color = MutedText, fontSize = 12.sp)
        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = MutedText)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, color = MutedText, fontSize = 11.sp, letterSpacing = 1.2.sp, modifier = Modifier.padding(top = 6.dp, start = 4.dp))
}

@Composable
private fun PillAction(icon: ImageVector, label: String, filled: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (filled) FocusTeal.copy(alpha = 0.55f) else SurfaceCard)
            .border(1.dp, FocusLine, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (filled) PaperNote else LimeAccent, modifier = Modifier.size(16.dp))
        Text(label, color = PaperNote, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
    }
}

private fun queryDisplayName(ctx: android.content.Context, uri: Uri): String? = runCatching {
    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()

@Composable
internal fun MarkdownBlocksView(markdown: String, style: ReaderStyle = ReaderStyle()) {
    val blocks = remember(markdown) { NoteRenderers.parseMarkdown(markdown) }
    val s = style.fontScale
    val lh = style.lineMultiplier
    val ff = style.fontFamily
    val txt = style.textColor
    val accent = style.accentColor
    blocks.forEach { block ->
        when (block) {
            is MdBlock.Heading -> Text(
                inlineMarkdown(block.text, style),
                color = if (block.level == 1) accent else txt,
                fontFamily = ff,
                fontWeight = FontWeight.SemiBold,
                fontSize = when (block.level) {
                    1 -> (19f * s).sp
                    2 -> (16.5f * s).sp
                    else -> (14.5f * s).sp
                },
                lineHeight = when (block.level) {
                    1 -> (19f * s * 1.35f).sp
                    2 -> (16.5f * s * 1.35f).sp
                    else -> (14.5f * s * 1.4f).sp
                },
                modifier = Modifier.padding(top = 6.dp),
            )
            is MdBlock.Paragraph -> Text(
                inlineMarkdown(block.text, style),
                color = txt.copy(alpha = 0.92f),
                fontFamily = ff,
                fontSize = (14.5f * s).sp,
                lineHeight = (14.5f * s * lh).sp,
                textAlign = style.textAlign,
                modifier = Modifier.fillMaxWidth(),
            )
            is MdBlock.Bullet -> Row(Modifier.fillMaxWidth().padding(start = 6.dp)) {
                Text("${block.marker} ", color = accent, fontSize = (14.5f * s).sp, fontWeight = FontWeight.Bold)
                Text(
                    inlineMarkdown(block.text, style),
                    color = txt.copy(alpha = 0.92f),
                    fontFamily = ff,
                    fontSize = (14.5f * s).sp,
                    lineHeight = (14.5f * s * lh).sp,
                    textAlign = style.textAlign,
                    modifier = Modifier.weight(1f),
                )
            }
            is MdBlock.Quote -> Row(
                Modifier
                    .fillMaxWidth()
                    .background(style.elevatedBg, RoundedCornerShape(8.dp))
                    .padding(10.dp),
            ) {
                Box(Modifier.width(3.dp).height(20.dp).background(accent))
                Spacer(Modifier.width(8.dp))
                Text(
                    inlineMarkdown(block.text, style),
                    color = style.mutedColor,
                    fontFamily = ff,
                    fontSize = (13.5f * s).sp,
                    lineHeight = (13.5f * s * lh).sp,
                    fontStyle = FontStyle.Italic,
                    textAlign = style.textAlign,
                    modifier = Modifier.weight(1f),
                )
            }
            is MdBlock.Code -> if (block.lang.equals("mermaid", ignoreCase = true) || block.lang.equals("mmd", ignoreCase = true)) {
                MermaidCodeBlock(block.code, style = style)
            } else if (block.lang.equals("figure", ignoreCase = true)) {
                FigureShortBlock(block.code, style = style)
            } else Column(
                Modifier
                    .fillMaxWidth()
                    .background(style.codeBg, RoundedCornerShape(10.dp))
                    .border(1.dp, style.borderBase, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            ) {
                if (block.lang.isNotBlank()) {
                    Text(block.lang.uppercase(Locale.US), color = accent, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    block.code,
                    color = txt.copy(alpha = 0.92f),
                    fontSize = (12.5f * s).sp,
                    lineHeight = (12.5f * s * 1.45f).sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }
            is MdBlock.Table -> TableCard(block.headers, block.rows, style = style)
            MdBlock.Divider -> HorizontalDivider(color = style.borderBase, modifier = Modifier.padding(vertical = 4.dp))
        }
    }
}

private fun inlineMarkdown(text: String, style: ReaderStyle = ReaderStyle()): AnnotatedString = buildAnnotatedString {
    val token = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\*(.+?)\*""")
    var cursor = 0
    token.findAll(text).forEach { m ->
        if (m.range.first > cursor) append(text.substring(cursor, m.range.first))
        when {
            m.groupValues[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = style.textColor)) {
                append(m.groupValues[1])
            }
            m.groupValues[2].isNotEmpty() -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, background = style.inlineCodeBg, color = style.accentColor),
            ) {
                append(" ${m.groupValues[2]} ")
            }
            m.groupValues[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                append(m.groupValues[3])
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

@Composable
private fun TableCard(
    headers: List<String>,
    rows: List<List<String>>,
    style: ReaderStyle = ReaderStyle(),
) {
    val fontScale = style.fontScale
    val fontFamily = style.fontFamily
    val textColor = style.textColor
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    // Tables with 3 or fewer columns fit cleanly inside the card width; 4+ column tables scroll horizontally.
    val fitsInline = colCount <= 3
    val containerMod = if (fitsInline) {
        Modifier
            .fillMaxWidth()
            .background(style.elevatedBg, RoundedCornerShape(12.dp))
            .border(1.dp, style.borderBase.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(10.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .background(style.elevatedBg, RoundedCornerShape(12.dp))
            .border(1.dp, style.borderBase.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .padding(10.dp)
    }
    Column(
        modifier = containerMod,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (headers.isNotEmpty()) {
            Row(
                modifier = if (fitsInline) Modifier.fillMaxWidth() else Modifier,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                headers.forEach { h ->
                    Text(
                        inlineMarkdown(h, style),
                        color = style.accentColor,
                        fontFamily = fontFamily,
                        fontSize = (12f * fontScale).sp,
                        fontWeight = FontWeight.Bold,
                        modifier = if (fitsInline) Modifier.weight(1f) else Modifier.width(136.dp),
                    )
                }
            }
            HorizontalDivider(color = style.borderBase)
        }
        rows.take(120).forEachIndexed { idx, r ->
            Row(
                modifier = (if (fitsInline) Modifier.fillMaxWidth() else Modifier)
                    .background(if (idx % 2 == 1) style.cardBg.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(6.dp))
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                for (c in 0 until colCount) {
                    val cell = r.getOrElse(c) { "" }
                    Text(
                        inlineMarkdown(cell, style),
                        color = textColor.copy(alpha = 0.92f),
                        fontFamily = fontFamily,
                        fontSize = (12f * fontScale).sp,
                        lineHeight = (16.5f * fontScale).sp,
                        modifier = if (fitsInline) Modifier.weight(1f) else Modifier.width(136.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfNoteViewer(base64: String) {
    val context = LocalContext.current
    var pageIndex by remember(base64) { mutableIntStateOf(0) }
    var zoom by remember(base64) { mutableFloatStateOf(1f) }
    val pdfInfo by produceState<Pair<Int, ImageBitmap?>>(0 to null, base64, pageIndex, zoom) {
        value = withContext(Dispatchers.IO) { renderPdfPage(context.cacheDir, base64, pageIndex, zoom) }
    }
    val totalPages = pdfInfo.first
    val pageBmp = pdfInfo.second

    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceCard, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                if (totalPages > 0) "PDF · Page ${pageIndex + 1} / $totalPages" else "PDF",
                color = LimeAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1f to "1×", 1.5f to "1.5×", 2f to "2×").forEach { (z, lbl) ->
                    Text(
                        lbl,
                        color = if (zoom == z) PaperNote else MutedText,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .background(if (zoom == z) FocusTeal else SurfaceElevated, RoundedCornerShape(6.dp))
                            .clickable { zoom = z }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (pageBmp != null) {
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Image(
                    bitmap = pageBmp,
                    contentDescription = "PDF page ${pageIndex + 1}",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.width((340 * zoom).dp),
                )
            }
        } else {
            Text("Rendering PDF page…", color = MutedText, fontSize = 12.sp)
        }
        if (totalPages > 1) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { if (pageIndex > 0) pageIndex-- },
                    enabled = pageIndex > 0,
                    modifier = Modifier.weight(1f),
                ) { Text("Prev") }
                OutlinedButton(
                    onClick = { if (pageIndex + 1 < totalPages) pageIndex++ },
                    enabled = pageIndex + 1 < totalPages,
                    modifier = Modifier.weight(1f),
                ) { Text("Next") }
            }
        }
    }
}

private fun renderPdfPage(cacheDir: File, base64: String, index: Int, zoom: Float): Pair<Int, ImageBitmap?> = try {
    val file = File(cacheDir, "calt-open-note.pdf")
    val bytes = Base64.decode(base64, Base64.DEFAULT)
    if (!file.exists() || file.length().toInt() != bytes.size) {
        file.writeBytes(bytes)
    }
    val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    PdfRenderer(pfd).use { renderer ->
        val count = renderer.pageCount
        if (count <= 0) return 0 to null
        val safeIdx = index.coerceIn(0, count - 1)
        renderer.openPage(safeIdx).use { page ->
            val scale = (2f * zoom).coerceAtMost(3.5f)
            val w = (page.width * scale).toInt().coerceAtLeast(1)
            val h = (page.height * scale).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawColor(AndroidColor.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            count to bitmap.asImageBitmap()
        }
    }
} catch (_: Exception) {
    0 to null
}

@Composable
private fun DocxNoteViewer(base64: String) {
    val paragraphs by produceState(emptyList<String>(), base64) {
        value = withContext(Dispatchers.IO) { NoteRenderers.extractDocxParagraphs(NoteRenderers.decodeBase64(base64)) }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceCard, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("DOCX · ${paragraphs.size} paragraphs", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        if (paragraphs.isEmpty()) {
            Text("No readable text found in this DOCX.", color = MutedText, fontSize = 13.sp)
        }
        paragraphs.forEach { p ->
            Text(p, color = PaperNote.copy(alpha = 0.92f), fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
}

@Composable
private fun PptxNoteViewer(base64: String) {
    val slides by produceState(emptyList<com.calt.focus.data.SlidePage>(), base64) {
        value = withContext(Dispatchers.IO) { NoteRenderers.extractPptxSlides(NoteRenderers.decodeBase64(base64)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("PPTX · ${slides.size} slides", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        if (slides.isEmpty()) {
            Text("No slides found in this PPTX.", color = MutedText, fontSize = 13.sp)
        }
        slides.forEach { slide ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(SurfaceCard, RoundedCornerShape(14.dp))
                    .border(1.dp, FocusLine, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("SLIDE ${slide.number}", color = LimeAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                slide.lines.forEachIndexed { idx, line ->
                    Text(
                        line,
                        color = PaperNote,
                        fontSize = if (idx == 0) 16.sp else 13.sp,
                        fontWeight = if (idx == 0) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun NotebookViewer(jsonText: String) {
    val cells = remember(jsonText) { NoteRenderers.parseNotebook(jsonText) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("JUPYTER NOTEBOOK · ${cells.size} cells", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        cells.forEachIndexed { idx, cell ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(SurfaceCard, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (cell.type == "markdown") {
                    MarkdownBlocksView(cell.source)
                } else {
                    Text("In [${idx + 1}]:", color = LimeAccent, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Text(
                        cell.source,
                        color = PaperNote,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0A0D12), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                            .horizontalScroll(rememberScrollState()),
                    )
                    if (cell.output.isNotBlank()) {
                        Text(
                            cell.output,
                            color = MutedText,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageNoteViewer(base64: String) {
    val bmp by produceState<ImageBitmap?>(null, base64) {
        value = withContext(Dispatchers.IO) {
            val bytes = NoteRenderers.decodeBase64(base64)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceCard, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("IMAGE", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        if (bmp != null) {
            Image(bmp!!, contentDescription = "Note image", contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
        } else {
            Text("Could not decode image.", color = MutedText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun CsvNoteViewer(text: String, delimiter: Char) {
    val (headers, rows) = remember(text) { NoteRenderers.parseCsv(text, delimiter) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceCard, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("TABLE · ${rows.size} rows", color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        TableCard(headers, rows)
    }
}

@Composable
private fun CodeCard(label: String, text: String) {
    val chunks = remember(text) { text.chunked(8_000) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceCard, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        chunks.forEach { chunk ->
            Text(
                chunk,
                color = PaperNote.copy(alpha = 0.92f),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun PlainTextCard(label: String, text: String) {
    val chunks = remember(text) { text.chunked(8_000) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(SurfaceCard, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(label, color = LimeAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        chunks.forEach { chunk ->
            Text(
                chunk,
                color = PaperNote.copy(alpha = 0.92f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}
