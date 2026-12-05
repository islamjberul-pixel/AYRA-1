package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.NoteAlt
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.data.local.MemoryEntity
import com.example.data.local.NoteEntity
import com.example.data.local.ReminderEntity
import com.example.ui.components.AyraGlassCard
import com.example.ui.components.AyraMidnightBackdrop
import com.example.ui.theme.AyraCyanHighlight
import com.example.ui.theme.AyraGlassBorder
import com.example.ui.theme.AyraGraphite
import com.example.ui.theme.AyraMetallicPurple
import com.example.ui.theme.AyraSuccess
import com.example.ui.theme.AyraWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ProductivityScreen(
    notes: List<NoteEntity>,
    reminders: List<ReminderEntity>,
    memories: List<MemoryEntity>,
    hasPostNotificationsPermission: Boolean,
    isCloudSyncConnected: Boolean,
    onSaveNote: (title: String, content: String, existingId: String?) -> Unit,
    onDeleteNote: (String) -> Unit,
    onAddReminder: (title: String, notes: String, triggerAtMillis: Long) -> Unit,
    onToggleReminderComplete: (ReminderEntity) -> Unit,
    onCancelReminder: (ReminderEntity) -> Unit,
    onDeleteReminder: (ReminderEntity) -> Unit,
    onAddMemory: (content: String, category: String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var editingNote by remember { mutableStateOf<NoteEntity?>(null) }
    var showNoteDialog by remember { mutableStateOf(false) }
    var showReminderDialog by remember { mutableStateOf(false) }
    var showMemoryDialog by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        showReminderDialog = true
    }

    AyraMidnightBackdrop(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            floatingActionButton = {
                FloatingActionButton(
                    onClick = {
                        when (selectedTab) {
                            0 -> {
                                editingNote = null
                                showNoteDialog = true
                            }
                            1 -> {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasPostNotificationsPermission) {
                                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    showReminderDialog = true
                                }
                            }
                            else -> showMemoryDialog = true
                        }
                    },
                    containerColor = AyraMetallicPurple,
                    modifier = Modifier.testTag("add_productivity_fab")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = when (selectedTab) {
                            0 -> "নতুন নোট যোগ করুন"
                            1 -> "নতুন রিমাইন্ডার যোগ করুন"
                            else -> "নতুন স্মৃতি যোগ করুন"
                        }
                    )
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)
                        .padding(horizontal = 16.dp)
                ) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "কাজ, নোট ও স্মৃতি",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isCloudSyncConnected) {
                            "ফোনে নিরাপদভাবে সংরক্ষিত ও ক্লাউড সিঙ্ক সক্রিয়"
                        } else {
                            "ফোনের লোকাল স্টোরেজে নিরাপদভাবে সংরক্ষিত"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                            modifier = Modifier.testTag("notes_tab_button")
                        ) {
                            Text("নোট (${notes.size})")
                        }
                        SegmentedButton(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                            modifier = Modifier.testTag("reminders_tab_button")
                        ) {
                            Text("রিমাইন্ডার (${reminders.size})")
                        }
                        SegmentedButton(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                            modifier = Modifier.testTag("memories_tab_button")
                        ) {
                            Text("স্মৃতি (${memories.size})")
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    when (selectedTab) {
                        0 -> {
                            if (notes.isEmpty()) {
                                EmptyProductivityState(
                                    icon = Icons.Filled.NoteAlt,
                                    title = "এখনো কোনো নোট নেই",
                                    subtitle = "নতুন নোট লিখতে + ট্যাপ করুন অথবা AYRA-কে বলুন।"
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(bottom = 84.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(notes, key = { it.id }) { note ->
                                        NoteCard(
                                            note = note,
                                            onEdit = {
                                                editingNote = note
                                                showNoteDialog = true
                                            },
                                            onDelete = { onDeleteNote(note.id) }
                                        )
                                    }
                                }
                            }
                        }

                        1 -> {
                            if (reminders.isEmpty()) {
                                EmptyProductivityState(
                                    icon = Icons.Filled.Alarm,
                                    title = "কোনো রিমাইন্ডার সেট করা নেই",
                                    subtitle = "রিমাইন্ডার যোগ করতে + ট্যাপ করুন অথবা AYRA-কে বলুন।"
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(bottom = 84.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(reminders, key = { it.id }) { reminder ->
                                        ReminderCard(
                                            reminder = reminder,
                                            onToggleComplete = { onToggleReminderComplete(reminder) },
                                            onCancel = { onCancelReminder(reminder) },
                                            onDelete = { onDeleteReminder(reminder) }
                                        )
                                    }
                                }
                            }
                        }

                        else -> {
                            if (memories.isEmpty()) {
                                EmptyProductivityState(
                                    icon = Icons.Filled.Psychology,
                                    title = "কোনো স্মৃতি সংরক্ষিত নেই",
                                    subtitle = "AYRA-কে আপনার নাম বা পছন্দ মনে রাখতে বলুন, বা + ট্যাপ করে যোগ করুন।"
                                )
                            } else {
                                LazyColumn(
                                    contentPadding = PaddingValues(bottom = 84.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(memories, key = { it.id }) { mem ->
                                        MemoryCard(
                                            memory = mem,
                                            onDelete = { onDeleteMemory(mem.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNoteDialog) {
        NoteEditorDialog(
            initial = editingNote,
            onDismiss = { showNoteDialog = false },
            onSave = { title, content ->
                onSaveNote(title, content, editingNote?.id)
                showNoteDialog = false
            }
        )
    }

    if (showReminderDialog) {
        ReminderCreatorDialog(
            onDismiss = { showReminderDialog = false },
            onCreate = { title, notesText, delayMin ->
                val triggerAt = System.currentTimeMillis() + delayMin * 60_000L
                onAddReminder(title, notesText, triggerAt)
                showReminderDialog = false
            }
        )
    }

    if (showMemoryDialog) {
        MemoryCreatorDialog(
            onDismiss = { showMemoryDialog = false },
            onAdd = { text ->
                onAddMemory(text, "preference")
                showMemoryDialog = false
            }
        )
    }
}

@Composable
private fun EmptyProductivityState(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = AyraMetallicPurple, modifier = Modifier.padding(8.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NoteCard(
    note: NoteEntity,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
    AyraGlassCard(cornerRadius = 18.dp, borderColor = AyraGlassBorder) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(note.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${formatter.format(Date(note.updatedAt))} • ${if (note.syncedToCloud) "সিঙ্কড" else "লোকাল"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (note.syncedToCloud) AyraSuccess else AyraCyanHighlight
                    )
                }
                IconButton(onClick = onEdit, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Filled.Edit, contentDescription = "নোট সম্পাদনা করুন")
                }
                IconButton(onClick = onDelete, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Filled.Delete, contentDescription = "নোট মুছুন")
                }
            }
            if (note.content.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(note.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ReminderCard(
    reminder: ReminderEntity,
    onToggleComplete: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("EEE, MMM d • HH:mm", Locale.getDefault()) }
    AyraGlassCard(
        cornerRadius = 18.dp,
        borderColor = if (reminder.isCancelled) AyraGlassBorder else AyraMetallicPurple.copy(alpha = 0.55f)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = reminder.isCompleted,
                onCheckedChange = { onToggleComplete() }
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = reminder.title,
                    style = MaterialTheme.typography.titleMedium,
                    textDecoration = if (reminder.isCompleted || reminder.isCancelled) TextDecoration.LineThrough else null
                )
                Text(
                    text = formatter.format(Date(reminder.triggerAtMillis)),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (reminder.isCancelled) AyraWarning else AyraCyanHighlight
                )
                if (reminder.notes.isNotBlank()) {
                    Text(
                        text = reminder.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (reminder.isCancelled) {
                    Text("বাতিল", style = MaterialTheme.typography.labelSmall, color = AyraWarning)
                }
            }
            if (!reminder.isCompleted && !reminder.isCancelled) {
                IconButton(onClick = onCancel, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Filled.Cancel, contentDescription = "রিমাইন্ডার বাতিল করুন")
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(Icons.Filled.Delete, contentDescription = "রিমাইন্ডার মুছুন")
            }
        }
    }
}

@Composable
private fun MemoryCard(
    memory: MemoryEntity,
    onDelete: () -> Unit
) {
    AyraGlassCard(cornerRadius = 18.dp, borderColor = AyraGlassBorder) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Psychology, contentDescription = null, tint = AyraMetallicPurple)
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(memory.content, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = memory.category,
                    style = MaterialTheme.typography.labelSmall,
                    color = AyraCyanHighlight
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(Icons.Filled.Delete, contentDescription = "স্মৃতি মুছুন")
            }
        }
    }
}

@Composable
private fun NoteEditorDialog(
    initial: NoteEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var content by remember { mutableStateOf(initial?.content.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AyraGraphite,
        shape = RoundedCornerShape(22.dp),
        title = { Text(if (initial == null) "নতুন নোট" else "নোট সম্পাদনা") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("শিরোনাম") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("note_title_input")
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("বিস্তারিত") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth().testTag("note_content_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, content) },
                modifier = Modifier.testTag("save_note_button")
            ) {
                Text("সংরক্ষণ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("বাতিল") }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderCreatorDialog(
    onDismiss: () -> Unit,
    onCreate: (title: String, notes: String, delayMinutes: Int) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var delayMinutes by remember { mutableIntStateOf(15) }
    val presets = listOf(5 to "৫ মি.", 15 to "১৫ মি.", 30 to "৩০ মি.", 60 to "১ ঘ.", 180 to "৩ ঘ.")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AyraGraphite,
        shape = RoundedCornerShape(22.dp),
        title = { Text("রিমাইন্ডার সেট করুন") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("রিমাইন্ডারের বিষয়") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("reminder_title_input")
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("অতিরিক্ত তথ্য (ঐচ্ছিক)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("কতক্ষণ পর মনে করিয়ে দেব?", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { (mins, label) ->
                        FilterChip(
                            selected = delayMinutes == mins,
                            onClick = { delayMinutes = mins },
                            label = { Text(label) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(title, notes, delayMinutes) },
                enabled = title.isNotBlank(),
                modifier = Modifier.testTag("save_reminder_button")
            ) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text("সেট করুন")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("বাতিল") }
        }
    )
}

@Composable
private fun MemoryCreatorDialog(
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit
) {
    var content by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AyraGraphite,
        shape = RoundedCornerShape(22.dp),
        title = { Text("নতুন স্মৃতি যোগ করুন") },
        text = {
            OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                label = { Text("AYRA কী মনে রাখবে?") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("add_memory_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onAdd(content) },
                enabled = content.isNotBlank(),
                modifier = Modifier.testTag("add_memory_button")
            ) {
                Text("সংরক্ষণ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("বাতিল") }
        }
    )
}
