package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.TutorialProgressEntity
import com.example.data.repository.TutorialCatalog
import com.example.data.repository.TutorialLesson
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalVioColors
import com.example.ui.theme.VioGlassCard
import com.example.ui.theme.VioStatusPill

@Composable
fun TutorialsScreen(
    progressList: List<TutorialProgressEntity>,
    onBack: () -> Unit,
    onUpdateProgress: (String, Boolean, Boolean, String) -> Unit,
    onTryCommand: (String) -> Unit
) {
    BackHandler(onBack = onBack)
    val vio = LocalVioColors.current
    var selectedCategory by remember { mutableStateOf("All") }
    var favoritesOnly by remember { mutableStateOf(false) }
    var activeLesson by remember { mutableStateOf<TutorialLesson?>(null) }

    val progressMap = remember(progressList) { progressList.associateBy { it.lessonId } }
    val completedCount = remember(progressList) { progressList.count { it.completed } }
    val filtered = remember(selectedCategory, favoritesOnly, progressMap) {
        TutorialCatalog.lessons.filter { lesson ->
            val catMatch = selectedCategory == "All" || lesson.category == selectedCategory
            val favMatch = !favoritesOnly || (progressMap[lesson.id]?.isFavorite == true)
            catMatch && favMatch
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = vio.glassSurface, tonalElevation = 2.dp) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tutorial Center", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "$completedCount / ${TutorialCatalog.lessons.size} completed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    FilterChip(
                        selected = favoritesOnly,
                        onClick = { favoritesOnly = !favoritesOnly },
                        label = { Text("Favorites") },
                        leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null, modifier = Modifier.size(16.dp)) }
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { completedCount.toFloat() / TutorialCatalog.lessons.size.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(TutorialCatalog.categories) { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(filtered, key = { it.id }) { lesson ->
                val prog = progressMap[lesson.id]
                val completed = prog?.completed == true
                val favorite = prog?.isFavorite == true

                VioGlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { activeLesson = lesson }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(lesson.title, style = MaterialTheme.typography.titleMedium)
                            Text("${lesson.category} • ${lesson.difficulty} • ${lesson.estimatedMinutes} min", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { onUpdateProgress(lesson.id, completed, !favorite, prog?.lastAttemptOutput.orEmpty()) }) {
                            Icon(
                                if (favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                                contentDescription = "Toggle favorite",
                                tint = if (favorite) vio.amber else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (completed) {
                            VioStatusPill("Done", vio.emerald)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(lesson.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    activeLesson?.let { lesson ->
        val prog = progressMap[lesson.id]
        var practiceCheckInput by remember(lesson.id) { mutableStateOf("") }
        var checkResult by remember(lesson.id) { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { activeLesson = null },
            title = { Text(lesson.title) },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Text(lesson.explanation, style = MaterialTheme.typography.bodyMedium)
                    }
                    item {
                        Text("Steps", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        lesson.steps.forEach { st ->
                            Text(st, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    item {
                        Surface(color = vio.codeBackground, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                            Text(lesson.sampleCommand, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                        }
                    }
                    item {
                        Text("Common Mistakes", style = MaterialTheme.typography.labelMedium, color = vio.amber)
                        Text(lesson.commonMistakes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item {
                        Text("Practice Check: ${lesson.verificationHint}", style = MaterialTheme.typography.labelMedium)
                        OutlinedTextField(
                            value = practiceCheckInput,
                            onValueChange = { practiceCheckInput = it },
                            label = { Text("Paste command or output to verify") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        checkResult?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall, color = vio.emerald)
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val cmd = lesson.sampleCommand
                        activeLesson = null
                        onTryCommand(cmd)
                    }) { Text("Try in Terminal") }
                    Button(onClick = {
                        val matched = practiceCheckInput.isBlank() ||
                            lesson.expectedKeywords.any { practiceCheckInput.contains(it, ignoreCase = true) }
                        if (matched) {
                            onUpdateProgress(lesson.id, true, prog?.isFavorite == true, practiceCheckInput)
                            checkResult = "Lesson verified & marked complete!"
                        } else {
                            checkResult = "Hint: expected keywords like ${lesson.expectedKeywords.joinToString(", ")}"
                        }
                    }) { Text("Verify & Complete") }
                }
            },
            dismissButton = {
                TextButton(onClick = { activeLesson = null }) { Text("Close") }
            }
        )
    }
}
