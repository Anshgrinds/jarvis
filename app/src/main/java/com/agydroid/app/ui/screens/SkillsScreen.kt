package com.agydroid.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.agydroid.app.data.model.MarkdownSkill
import com.agydroid.app.data.storage.MarkdownSkillStore
import com.agydroid.app.ui.theme.OledOutline
import com.agydroid.app.ui.theme.OledSurface

@Composable
fun SkillsScreen(
    skillStore: MarkdownSkillStore,
    onRunSkill: (MarkdownSkill) -> Unit
) {
    val skills by skillStore.skills.collectAsState()
    var editingSkill by remember { mutableStateOf<MarkdownSkill?>(null) }
    var creatingNew by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingSkill = MarkdownSkill(
                        fileName = "custom_skill.md",
                        title = "Custom Skill",
                        description = "",
                        content = "# Custom Skill\nDescribe what this workflow automates.\n\n## Workflow\n1. Step one"
                    )
                    creatingNew = true
                },
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "New Skill")
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Skills & Rules", style = MaterialTheme.typography.headlineMedium)
                Text(
                    text = "Storage: ${skillStore.skillsDir().absolutePath}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            items(skills, key = { it.fileName }) { skill ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = OledSurface),
                    border = BorderStroke(
                        1.dp,
                        if (skill.isGlobalRules) MaterialTheme.colorScheme.primary else OledOutline
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(skill.title, style = MaterialTheme.typography.titleLarge)
                                Text(
                                    text = skill.fileName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            Row {
                                if (!skill.isGlobalRules) {
                                    IconButton(onClick = { onRunSkill(skill) }) {
                                        Icon(
                                            Icons.Rounded.PlayArrow,
                                            contentDescription = "Run Skill",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                IconButton(onClick = {
                                    creatingNew = false
                                    editingSkill = skill
                                }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit")
                                }
                                if (!skill.isGlobalRules) {
                                    IconButton(onClick = { skillStore.deleteSkill(skill.fileName) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Delete")
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = skill.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    val activeEdit = editingSkill
    if (activeEdit != null) {
        var fileName by remember(activeEdit) { mutableStateOf(activeEdit.fileName) }
        var content by remember(activeEdit) { mutableStateOf(activeEdit.content) }

        AlertDialog(
            onDismissRequest = { editingSkill = null },
            title = { Text(if (creatingNew) "Create Markdown Skill" else "Edit ${activeEdit.fileName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (creatingNew) {
                        OutlinedTextField(
                            value = fileName,
                            onValueChange = { fileName = it },
                            label = { Text("Filename (.md)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        label = { Text("Markdown Content") },
                        minLines = 8,
                        maxLines = 14,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        skillStore.saveSkill(fileName, content)
                        editingSkill = null
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                OutlinedButton(onClick = { editingSkill = null }) { Text("Cancel") }
            }
        )
    }
}
