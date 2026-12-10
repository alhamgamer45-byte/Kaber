package com.kabir.app.presentation

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kabir.app.engine.KabirEngine
import com.kabir.core.MemoryCategory
import com.kabir.core.MemoryItem

@Composable
fun MemoryScreen(engine: KabirEngine, onBack: () -> Unit) {
    val context = LocalContext.current
    val items by engine.memory.items.collectAsStateWithLifecycle()
    val settings by engine.settings.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<MemoryCategory?>(null) }
    var editing by remember { mutableStateOf<MemoryItem?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<MemoryItem?>(null) }
    var clearing by remember { mutableStateOf(false) }

    val shown = items.filter { (filter == null || it.category == filter) && (query.isBlank() || engine.memory.book.search(query).any { h -> h.id == it.id }) }

    PageFrame("Memory", onBack) {
        Text(
            "Kabir only remembers what you explicitly approve. It is stored encrypted on this phone only; there is no cloud sync. " +
                "Passwords, OTPs, card, bank and ID numbers are never stored. For each question, only memories related to it are sent to the AI.",
            color = Muted, fontSize = 12.sp,
        )
        Section("MEMORY") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Use memory")
                    Text(if (settings.memoryEnabled) "On" else "Off: Kabir won't save or use memories", color = Muted, fontSize = 12.sp)
                }
                Switch(settings.memoryEnabled, { engine.save(settings.copy(memoryEnabled = it)) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { adding = true }) { Text("Add") }
                OutlinedButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, engine.memory.export()).putExtra(Intent.EXTRA_SUBJECT, "Kabir memories")
                    context.startActivity(Intent.createChooser(send, "Export memories").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, enabled = items.isNotEmpty()) { Text("Export") }
                OutlinedButton(onClick = { clearing = true }, enabled = items.isNotEmpty()) { Text("Clear all") }
            }
        }
        OutlinedTextField(query, { query = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Search memories") }, singleLine = true)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("All") }) }
            items(MemoryCategory.entries.toList()) { c -> FilterChip(selected = filter == c, onClick = { filter = if (filter == c) null else c }, label = { Text(c.label) }) }
        }
        if (shown.isEmpty()) Text(if (items.isEmpty()) "Nothing saved yet. Say \"remember that …\" or tap Add." else "No matching memories.", color = Muted)
        shown.forEach { item ->
            Column(Modifier.fillMaxWidth().glass(14).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall)
                        Text("${item.category.label}${if (item.approved) "" else " · waiting for your approval"}", color = Cyan, fontSize = 11.sp)
                    }
                    if (!item.approved) TextButton(onClick = { engine.memory.approve(item.id) }) { Text("Approve") }
                    IconButton(onClick = { editing = item }) { Icon(Icons.Default.Edit, "Edit ${item.title}") }
                    IconButton(onClick = { deleting = item }) { Icon(Icons.Default.Delete, "Delete ${item.title}") }
                }
                Text(item.content)
                Text("Created ${stamp(item.createdAt)} · updated ${stamp(item.updatedAt)}", color = Muted, fontSize = 10.sp)
            }
        }
    }

    if (adding) MemoryDialog(null, { adding = false }) { cat, t, c -> engine.memory.add(cat, t, c).also { if (it == null) adding = false } }
    editing?.let { item -> MemoryDialog(item, { editing = null }) { cat, t, c -> engine.memory.update(item.id, t, c, cat).also { if (it == null) editing = null } } }
    deleting?.let { item ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this memory?") }, text = { Text("${item.title}: ${item.content}") },
            confirmButton = { TextButton(onClick = { engine.memory.delete(item.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } })
    }
    if (clearing) AlertDialog(onDismissRequest = { clearing = false }, title = { Text("Delete all memories?") }, text = { Text("This cannot be undone.") },
        confirmButton = { TextButton(onClick = { engine.memory.clear(); clearing = false }) { Text("Delete all") } },
        dismissButton = { TextButton(onClick = { clearing = false }) { Text("Keep") } })
}

/** Returns an error message to show, or null when saved. */
@Composable
private fun MemoryDialog(item: MemoryItem?, onClose: () -> Unit, onSave: (MemoryCategory, String, String) -> String?) {
    var category by remember { mutableStateOf(item?.category ?: MemoryCategory.NOTE) }
    var title by remember { mutableStateOf(item?.title.orEmpty()) }
    var content by remember { mutableStateOf(item?.content.orEmpty()) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (item == null) "Add memory" else "Edit memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var open by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { open = true }) { Text(category.label) }
                    DropdownMenu(open, { open = false }) { MemoryCategory.entries.forEach { c -> DropdownMenuItem(text = { Text(c.label) }, onClick = { category = c; open = false }) } }
                }
                OutlinedTextField(title, { title = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
                OutlinedTextField(content, { content = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("What to remember") })
                if (category == MemoryCategory.ALIAS) Text("Aliases: title = what you say (e.g. brother), content = the contact's name.", color = Muted, fontSize = 11.sp)
                if (error.isNotEmpty()) Text(error, color = Warn, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(enabled = title.isNotBlank() && content.isNotBlank(), onClick = { error = onSave(category, title.trim(), content.trim()).orEmpty() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
