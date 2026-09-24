package de.ble1st.dateimanager.ui.viewer

import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.ble1st.dateimanager.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextEditorScreen(
    path: String,
    title: String,
    viewModel: TextEditorViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(path) { viewModel.load(path) }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbarHostState.showSnackbar(it); viewModel.consumeMessage() }
    }

    var showDiscardDialog by remember { mutableStateOf(false) }
    val goBack: () -> Unit = { if (state.dirty) showDiscardDialog = true else onBack() }
    BackHandler(onBack = goBack)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = { IconButton(onClick = goBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
                actions = {
                    if (state.isMarkdown && !state.tooLarge) {
                        IconButton(onClick = viewModel::togglePreview) {
                            Icon(if (state.showPreview) Icons.Filled.Edit else Icons.Filled.Visibility, contentDescription = stringResource(if (state.showPreview) R.string.editor_show_editor else R.string.editor_show_preview))
                        }
                    }
                    if (!state.tooLarge) {
                        IconButton(onClick = viewModel::save, enabled = state.dirty) {
                            Icon(Icons.Filled.Save, contentDescription = stringResource(R.string.action_save))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loading -> CircularProgressIndicator(modifier = Modifier.padding(32.dp))
                state.tooLarge -> Text(
                    stringResource(R.string.editor_too_large),
                    modifier = Modifier.padding(32.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.showPreview -> MarkdownPreview(state.text, modifier = Modifier.fillMaxSize().padding(16.dp))
                else -> TextField(
                    value = state.text,
                    onValueChange = viewModel::onTextChange,
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions.Default,
                )
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(stringResource(R.string.editor_discard_title)) },
            text = { Text(stringResource(R.string.editor_discard_message)) },
            confirmButton = { TextButton(onClick = { showDiscardDialog = false; onBack() }) { Text(stringResource(R.string.editor_discard)) } },
            dismissButton = { TextButton(onClick = { showDiscardDialog = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

// --- Eigener, sehr kleiner Markdown-Renderer für die Vorschau (Überschriften, Listen, Zitate, ---
// --- Codeblöcke, horizontale Linien sowie fett/kursiv/Inline-Code/Links im Fließtext). Bewusst ---
// --- ohne Markdown-Bibliothek, da der Umfang für eine Notiz-/README-Vorschau überschaubar ist. ---

private sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class BulletItem(val text: String) : MdBlock()
    data class OrderedItem(val number: String, val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Code(val lines: List<String>) : MdBlock()
    data object Rule : MdBlock()
}

private val HEADING_REGEX = Regex("^#{1,6}\\s.*")
private val ORDERED_REGEX = Regex("^(\\d+)\\.\\s(.*)")
private val INLINE_REGEX = Regex("(\\*\\*(.+?)\\*\\*)|(\\*(.+?)\\*)|(`(.+?)`)|(\\[(.+?)]\\((.+?)\\))")

private fun parseMarkdown(source: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val lines = source.lines()
    val paragraph = StringBuilder()
    fun flushParagraph() {
        if (paragraph.isNotEmpty()) {
            blocks += MdBlock.Paragraph(paragraph.toString().trim())
            paragraph.clear()
        }
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("```") -> {
                flushParagraph()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                blocks += MdBlock.Code(codeLines)
            }
            HEADING_REGEX.matches(line) -> {
                flushParagraph()
                val level = line.takeWhile { it == '#' }.length
                blocks += MdBlock.Heading(level, line.substring(level).trim())
            }
            trimmed == "---" || trimmed == "***" -> { flushParagraph(); blocks += MdBlock.Rule }
            trimmed.startsWith("> ") -> { flushParagraph(); blocks += MdBlock.Quote(trimmed.removePrefix("> ")) }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                flushParagraph()
                blocks += MdBlock.BulletItem(trimmed.drop(2))
            }
            ORDERED_REGEX.matches(trimmed) -> {
                flushParagraph()
                val match = ORDERED_REGEX.find(trimmed)!!
                blocks += MdBlock.OrderedItem(match.groupValues[1], match.groupValues[2])
            }
            line.isBlank() -> flushParagraph()
            else -> {
                if (paragraph.isNotEmpty()) paragraph.append(' ')
                paragraph.append(line.trim())
            }
        }
        i++
    }
    flushParagraph()
    return blocks
}

private fun inlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    var idx = 0
    for (match in INLINE_REGEX.findAll(text)) {
        if (match.range.first > idx) append(text.substring(idx, match.range.first))
        val groups = match.groupValues
        when {
            groups[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(groups[2]) }
            groups[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(groups[4]) }
            groups[5].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(groups[6]) }
            groups[7].isNotEmpty() -> {
                withLink(LinkAnnotation.Url(groups[9])) {
                    withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { append(groups[8]) }
                }
            }
        }
        idx = match.range.last + 1
    }
    if (idx < text.length) append(text.substring(idx))
}

@Composable
private fun MarkdownPreview(source: String, modifier: Modifier = Modifier) {
    val blocks = remember(source) { parseMarkdown(source) }
    LazyColumn(modifier = modifier) {
        items(blocks) { block ->
            when (block) {
                is MdBlock.Heading -> Text(
                    inlineMarkdown(block.text),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.headlineMedium
                        2 -> MaterialTheme.typography.headlineSmall
                        3 -> MaterialTheme.typography.titleLarge
                        else -> MaterialTheme.typography.titleMedium
                    },
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
                is MdBlock.Paragraph -> Text(inlineMarkdown(block.text), modifier = Modifier.padding(vertical = 4.dp))
                is MdBlock.BulletItem -> Row(modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 2.dp)) {
                    Text("•  ")
                    Text(inlineMarkdown(block.text))
                }
                is MdBlock.OrderedItem -> Row(modifier = Modifier.padding(start = 16.dp, top = 2.dp, bottom = 2.dp)) {
                    Text("${block.number}.  ")
                    Text(inlineMarkdown(block.text))
                }
                is MdBlock.Quote -> Row(modifier = Modifier.padding(vertical = 4.dp)) {
                    Box(modifier = Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outline))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(inlineMarkdown(block.text), fontStyle = FontStyle.Italic)
                }
                is MdBlock.Code -> Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    Text(block.lines.joinToString("\n"), fontFamily = FontFamily.Monospace, modifier = Modifier.padding(8.dp))
                }
                MdBlock.Rule -> HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            }
        }
    }
}
