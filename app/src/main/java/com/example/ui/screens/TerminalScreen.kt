package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.datastore.AppSettings
import com.example.data.local.LinuxEnvironmentEntity
import com.example.data.local.TerminalSessionEntity
import com.example.domain.terminal.AnsiParser
import com.example.domain.terminal.SessionRuntimeKind
import com.example.domain.terminal.TerminalSessionManager
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    terminalManager: TerminalSessionManager,
    settings: AppSettings,
    environments: List<LinuxEnvironmentEntity>,
    savedSessions: List<TerminalSessionEntity>,
    onFontSizeChange: (Float) -> Unit,
    onSaveSnapshot: (String) -> Unit,
    onExplainError: (String, Int?) -> Unit
) {
    val tabs by terminalManager.tabs.collectAsStateWithLifecycle()
    val activeTabId by terminalManager.activeTabId.collectAsStateWithLifecycle()
    val vio = LocalVioColors.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(environments, settings.activeDistroId) {
        val env = environments.firstOrNull { it.id == settings.activeDistroId }
        terminalManager.ensureDefaultSession(
            environmentId = settings.activeDistroId,
            envVarsJson = env?.envVarsJson ?: "{}",
            pathOverride = env?.pathOverride ?: ""
        )
    }

    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    var inputText by remember { mutableStateOf("") }
    var historyCursor by remember { mutableStateOf(-1) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var shiftArmed by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    LaunchedEffect(activeTab?.output?.length) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    val suggestions = remember(activeTab?.id, inputText) {
        activeTab?.let { terminalManager.autocompletePrefix(it.id, inputText) } ?: emptyList()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Multi-tab strip + toolbar
        Surface(
            color = vio.glassSurface,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(tabs, key = { it.id }) { tab ->
                            val selected = tab.id == activeTab?.id
                            FilterChip(
                                selected = selected,
                                onClick = { terminalManager.selectTab(tab.id) },
                                label = {
                                    Text("${tab.title} (${tab.environmentId.substringBefore('-')})", style = MaterialTheme.typography.labelMedium)
                                },
                                trailingIcon = if (tabs.size > 1) {
                                    {
                                        IconButton(
                                            onClick = { terminalManager.closeTab(tab.id) },
                                            modifier = Modifier.size(18.dp)
                                        ) {
                                            Icon(Icons.Filled.Close, contentDescription = "Close tab", modifier = Modifier.size(14.dp))
                                        }
                                    }
                                } else null
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            val env = environments.firstOrNull { it.id == settings.activeDistroId }
                            terminalManager.createSession(
                                settings.activeDistroId,
                                envVarsJson = env?.envVarsJson ?: "{}",
                                pathOverride = env?.pathOverride ?: ""
                            )
                        },
                        modifier = Modifier.testTag("add_terminal_tab")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "New terminal tab")
                    }
                    IconButton(onClick = { showHistorySheet = true }) {
                        Icon(Icons.Filled.History, contentDescription = "Session history")
                    }
                    IconButton(onClick = { activeTab?.let { onSaveSnapshot(it.id) } }) {
                        Icon(Icons.Filled.Save, contentDescription = "Save session snapshot")
                    }
                }

                // Controls & Honest Runtime Badge
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (badgeText, badgeColor) = when (activeTab?.runtimeKind) {
                        SessionRuntimeKind.VIO_NATIVE_ELF -> "Native ELF (\$PREFIX)" to vio.emerald
                        SessionRuntimeKind.OPTIONAL_PROOT -> "Optional PRoot" to vio.amber
                        else -> "Vio Userspace (\$PREFIX)" to vio.cyan
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        VioStatusPill(label = badgeText, color = badgeColor)
                        VioStatusPill(
                            label = if (activeTab?.ptyActive == true) "PTY ${activeTab.cols}x${activeTab.rows}" else "Pipe Fallback",
                            color = if (activeTab?.ptyActive == true) vio.emerald else vio.amber
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { onFontSizeChange(settings.terminalFontSizeSp - 1f) }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.TextDecrease, contentDescription = "Decrease font")
                        }
                        Text("${settings.terminalFontSizeSp.toInt()}sp", style = MaterialTheme.typography.labelSmall)
                        IconButton(onClick = { onFontSizeChange(settings.terminalFontSizeSp + 1f) }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.TextIncrease, contentDescription = "Increase font")
                        }
                        IconButton(onClick = {
                            activeTab?.let {
                                clipboard.setText(AnnotatedString(AnsiParser.stripAnsi(it.output)))
                            }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = "Copy output")
                        }
                        IconButton(onClick = { activeTab?.let { terminalManager.clearOutput(it.id) } }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.CleaningServices, contentDescription = "Clear terminal")
                        }
                    }
                }
            }
        }

        // Terminal Output Area (measures viewport for PTY TIOCSWINSZ resize)
        val density = LocalDensity.current
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(vio.codeBackground)
                .onSizeChanged { sz ->
                    activeTab?.let { tab ->
                        with(density) {
                            val charW = (settings.terminalFontSizeSp * 0.62f).sp.toPx().coerceAtLeast(6f)
                            val lineH = (settings.terminalFontSizeSp * 1.38f).sp.toPx().coerceAtLeast(10f)
                            val cols = (sz.width / charW).toInt()
                            val rows = (sz.height / lineH).toInt()
                            terminalManager.resizeSession(tab.id, cols, rows)
                        }
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            val defaultTextColor = MaterialTheme.colorScheme.onSurface
            val annotatedOutput = remember(activeTab?.output, defaultTextColor) {
                AnsiParser.parseToAnnotatedString(activeTab?.output.orEmpty(), defaultTextColor)
            }
            SelectionContainer {
                Text(
                    text = annotatedOutput,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = settings.terminalFontSizeSp.sp,
                        lineHeight = (settings.terminalFontSizeSp * 1.38f).sp
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                )
            }

            // Floating AI Error Explainer trigger when stderr exists
            if (!activeTab?.lastErrorSnippet.isNullOrBlank()) {
                FilledTonalButton(
                    onClick = {
                        activeTab?.let { onExplainError(it.lastErrorSnippet, it.lastExitCode) }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Explain Error")
                }
            }
        }

        // Autocomplete Bar
        if (suggestions.isNotEmpty() && inputText.isNotBlank()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(vio.glassSurface)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(suggestions) { word ->
                    SuggestionChip(
                        onClick = {
                            val prefix = inputText.substringBeforeLast(' ', "")
                            inputText = if (prefix.isEmpty() && !inputText.contains(' ')) word else "$prefix $word"
                        },
                        label = { Text(word, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp) }
                    )
                }
            }
        }

        // Command Input Prompt Bar
        Surface(color = vio.glassSurface, tonalElevation = 3.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$ ",
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                )
                BasicTextField(
                    value = inputText,
                    onValueChange = { newVal ->
                        if (ctrlArmed && newVal.isNotEmpty()) {
                            val ch = newVal.last().lowercaseChar()
                            ctrlArmed = false
                            if (ch == 'c') activeTab?.let { terminalManager.sendInterruptCtrlC(it.id) }
                            else if (ch == 'l') activeTab?.let { terminalManager.clearOutput(it.id) }
                            else if (ch == 'd') activeTab?.let { terminalManager.sendCommand(it.id, "exit") }
                            return@BasicTextField
                        }
                        inputText = if (shiftArmed && newVal.length > inputText.length) {
                            shiftArmed = false
                            inputText + newVal.last().uppercaseChar()
                        } else newVal
                    },
                    singleLine = true,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = settings.terminalFontSizeSp.sp
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("terminal_command_input")
                )
                IconButton(
                    onClick = {
                        val cmd = inputText
                        if (cmd.isNotBlank() && activeTab != null) {
                            terminalManager.sendCommand(activeTab.id, cmd)
                            inputText = ""
                            historyCursor = -1
                        }
                    },
                    modifier = Modifier.testTag("terminal_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Execute command", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // Extra Keyboard Bar: ESC, TAB, CTRL, ALT, SHIFT, arrows, HOME, END, PGUP, PGDN
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            ExtraKeyButton("ESC") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B") } }
            ExtraKeyButton("TAB") {
                val first = suggestions.firstOrNull()
                if (first != null) {
                    val prefix = inputText.substringBeforeLast(' ', "")
                    inputText = if (prefix.isEmpty() && !inputText.contains(' ')) first else "$prefix $first"
                } else {
                    inputText += "  "
                }
            }
            ExtraKeyButton("CTRL", active = ctrlArmed) { ctrlArmed = !ctrlArmed }
            ExtraKeyButton("ALT", active = altArmed) { altArmed = !altArmed }
            ExtraKeyButton("SHIFT", active = shiftArmed) { shiftArmed = !shiftArmed }
            ExtraKeyButton("↑") {
                val hist = activeTab?.history.orEmpty()
                if (hist.isNotEmpty()) {
                    historyCursor = if (historyCursor < 0) hist.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                    inputText = hist[historyCursor]
                }
            }
            ExtraKeyButton("↓") {
                val hist = activeTab?.history.orEmpty()
                if (historyCursor >= 0) {
                    historyCursor++
                    inputText = if (historyCursor >= hist.size) {
                        historyCursor = -1
                        ""
                    } else hist[historyCursor]
                }
            }
            ExtraKeyButton("←") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B[D") } }
            ExtraKeyButton("→") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B[C") } }
            ExtraKeyButton("HOME") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B[H") } }
            ExtraKeyButton("END") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B[F") } }
            ExtraKeyButton("PGUP") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B[5~") } }
            ExtraKeyButton("PGDN") { activeTab?.let { terminalManager.sendRawInput(it.id, "\u001B[6~") } }
            ExtraKeyButton("^C") { activeTab?.let { terminalManager.sendInterruptCtrlC(it.id) } }
        }
    }

    if (showHistorySheet) {
        ModalBottomSheet(onDismissRequest = { showHistorySheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Saved Session History", style = MaterialTheme.typography.titleLarge)
                if (savedSessions.isEmpty()) {
                    Text("No saved sessions yet. Tap the Save icon in the terminal bar to archive a transcript.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    savedSessions.take(8).forEach { s ->
                        VioGlassCard(modifier = Modifier.fillMaxWidth()) {
                            Text("${s.title} • ${s.distroId}", style = MaterialTheme.typography.titleMedium)
                            Text(s.transcript.takeLast(220), fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun ExtraKeyButton(label: String, active: Boolean = false, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Text(
                text = label,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
