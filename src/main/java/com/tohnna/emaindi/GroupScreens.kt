package com.tohnna.emaindi

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch

/** A person you can put in a group. */
private data class Person(val phone: String, val name: String)

/** Tick people from your chats, or add someone by number. */
@Composable
private fun PeoplePicker(
    c: AppColors,
    exclude: Set<String>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<Person>>(emptyList()) }
    var number by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val fromChats = LocalDb.get(context).recentChats()
            .filter { !Groups.isGroup(it.chatId) }
            .map { Person(it.chatId, it.name) }
        people = (people + fromChats).distinctBy { it.phone }
    }

    fun addNumber() {
        scope.launch {
            val me = FirebaseAuth.getInstance().currentUser?.uid
            var found: Person? = null
            for (id in AccountIds.candidates(number)) {
                val result = ProfileStore.lookupNow(id)
                if (result is LookupResult.Found && id != me) {
                    found = Person(id, result.name)
                    break
                }
            }
            val person = found
            if (person == null || person.phone in exclude) {
                Toast.makeText(context, "No one to add with that number.", Toast.LENGTH_SHORT).show()
            } else {
                people = (listOf(person) + people).distinctBy { it.phone }
                if (person.phone !in selected) onToggle(person.phone)
                number = ""
            }
        }
    }

    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = number,
                onValueChange = { number = it.take(20) },
                placeholder = { Text("Add by phone number", color = c.soft) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { addNumber() }) { Text("Add", color = c.text) }
        }
        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
            items(people.filter { it.phone !in exclude }, key = { it.phone }) { p ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggle(p.phone) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(label = initials(p.name), seed = p.phone, size = 42.dp, photo = PeerProfiles.photo(context, p.phone))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = p.name.ifBlank { AccountIds.pretty(p.phone) },
                        color = c.text, fontSize = 16.sp, modifier = Modifier.weight(1f)
                    )
                    Checkbox(checked = p.phone in selected, onCheckedChange = { onToggle(p.phone) })
                }
            }
        }
    }
}

/** A full screen page over the current one. */
@Composable
private fun Page(
    title: String,
    c: AppColors,
    onBack: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(c.surface)) {
            ScreenTopBar(title = title, c = c, onBack = onBack)
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding().padding(16.dp),
                content = content
            )
        }
    }
}

@Composable
fun NewGroupScreen(c: AppColors, onClose: () -> Unit, onCreated: (id: String, name: String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }

    Page("New group", c, onClose) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(60) },
            label = { Text("Group name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        Text(text = "${selected.size} selected", color = c.soft, fontSize = 13.sp)
        PeoplePicker(
            c, emptySet(), selected,
            onToggle = {
                selected = if (it in selected) selected - it
                else if (selected.size < Groups.MAX_MEMBERS - 1) selected + it else selected
            },
            modifier = Modifier.weight(1f)
        )
        PillButton(text = "Create group", c = c) {
            if (busy) return@PillButton
            if (name.isBlank() || selected.isEmpty()) {
                Toast.makeText(context, "Add a name and at least one person.", Toast.LENGTH_SHORT).show()
                return@PillButton
            }
            busy = true
            scope.launch {
                val id = Groups.create(context, name, selected.toList())
                if (id != null) onCreated(id, name.trim()) else busy = false
            }
        }
    }
}

/** Members of a group. The admin can add and remove; anyone can leave. */
@Composable
fun GroupInfoScreen(group: GroupInfo, c: AppColors, nameOf: (String) -> String, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    val admin = group.admin == me && !group.left
    var adding by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }

    Page(if (adding) "Add members" else group.name, c, { if (adding) adding = false else onClose() }) {
        if (adding) {
            PeoplePicker(
                c, group.members.toSet(), selected,
                onToggle = { selected = if (it in selected) selected - it else selected + it },
                modifier = Modifier.weight(1f)
            )
            PillButton(text = "Add", c = c) {
                scope.launch {
                    if (Groups.setMembers(context, group.id, group.members + selected)) {
                        selected = emptySet()
                        adding = false
                    } else {
                        Toast.makeText(context, "A group can have up to 32 people.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            Text(text = "${group.members.size} members", color = c.soft, fontSize = 13.sp)
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(group.members, key = { it }) { phone ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val name = if (phone == me) "You" else nameOf(phone)
                        Avatar(label = initials(name), seed = phone, size = 42.dp, photo = PeerProfiles.photo(context, phone))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = name, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            if (phone == group.admin) Text(text = "Admin", color = c.soft, fontSize = 12.sp)
                        }
                        if (admin && phone != me) {
                            TextButton(onClick = {
                                scope.launch { Groups.setMembers(context, group.id, group.members - phone) }
                            }) { Text("Remove", color = c.danger) }
                        }
                    }
                }
            }
            if (admin) PillButton(text = "Add members", c = c) { adding = true }
            if (!group.left) {
                PillButton(text = "Exit group", c = c, filled = false, danger = true) {
                    scope.launch {
                        Groups.leave(context, group.id)
                        onClose()
                    }
                }
            }
        }
    }
}
