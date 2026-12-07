package com.agydroid.app.data.storage

import android.content.Context
import android.os.Environment
import com.agydroid.app.data.model.MarkdownSkill
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class MarkdownSkillStore(private val context: Context) {

    private val _skills = MutableStateFlow<List<MarkdownSkill>>(emptyList())
    val skills: StateFlow<List<MarkdownSkill>> = _skills.asStateFlow()

    private val _agentsRules = MutableStateFlow("")
    val agentsRules: StateFlow<String> = _agentsRules.asStateFlow()

    init {
        ensureSeededAndReload()
    }

    fun storageRootDir(): File {
        val publicDocs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val preferred = File(publicDocs, "AgyDroid")
        val canWritePublic = runCatching {
            preferred.mkdirs() || preferred.exists()
        }.getOrDefault(false) && preferred.canWrite()

        return if (canWritePublic) {
            preferred
        } else {
            File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir, "AgyDroid")
        }
    }

    fun skillsDir(): File = File(storageRootDir(), "skills").apply { mkdirs() }

    fun modelsDir(): File = File(storageRootDir(), "models").apply { mkdirs() }

    fun listOfflineModels(): List<File> =
        modelsDir().listFiles { file ->
            file.isFile && (file.extension.equals("task", true) || file.extension.equals("litertlm", true))
        }?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun agentsFile(): File = File(storageRootDir(), "AGENTS.md")

    fun ensureSeededAndReload() {
        val root = storageRootDir().apply { mkdirs() }
        val sDir = skillsDir()
        val agents = File(root, "AGENTS.md")

        if (!agents.exists()) {
            agents.writeText(DEFAULT_AGENTS_MD)
        }
        val studyFile = File(sDir, "study_mode.md")
        if (!studyFile.exists()) {
            studyFile.writeText(DEFAULT_STUDY_MODE_SKILL)
        }
        val braveFile = File(sDir, "brave_search.md")
        if (!braveFile.exists()) {
            braveFile.writeText(DEFAULT_BRAVE_SEARCH_SKILL)
        }

        reload()
    }

    fun reload() {
        val agentsContent = runCatching { agentsFile().readText() }.getOrDefault(DEFAULT_AGENTS_MD)
        _agentsRules.value = agentsContent

        val list = mutableListOf<MarkdownSkill>()
        list.add(
            MarkdownSkill(
                fileName = "AGENTS.md",
                title = "Global Agent Rules",
                description = "Persistent system directives loaded into every prompt",
                content = agentsContent,
                isGlobalRules = true
            )
        )

        skillsDir().listFiles { file -> file.isFile && file.extension.equals("md", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?.forEach { file ->
                val raw = runCatching { file.readText() }.getOrDefault("")
                list.add(parseSkill(file.name, raw))
            }

        _skills.value = list
    }

    fun saveSkill(fileName: String, content: String) {
        val safeName = fileName.trim().let {
            if (it.equals("AGENTS.md", ignoreCase = true)) "AGENTS.md"
            else if (it.endsWith(".md", ignoreCase = true)) it
            else "$it.md"
        }

        if (safeName == "AGENTS.md") {
            agentsFile().writeText(content)
        } else {
            File(skillsDir(), safeName).writeText(content)
        }
        reload()
    }

    fun deleteSkill(fileName: String) {
        if (fileName.equals("AGENTS.md", ignoreCase = true)) return
        File(skillsDir(), fileName).delete()
        reload()
    }

    fun matchSkillForQuery(query: String): MarkdownSkill? {
        val q = query.lowercase()
        return _skills.value.firstOrNull { skill ->
            !skill.isGlobalRules && (
                q.contains(skill.title.lowercase()) ||
                    q.contains(skill.fileName.removeSuffix(".md").replace("_", " ").lowercase())
                )
        }
    }

    private fun parseSkill(fileName: String, raw: String): MarkdownSkill {
        var requiresUnlock = true
        var hideScreenPreview = false
        var body = raw

        // Parse optional YAML-style frontmatter:
        // ---
        // requires_unlock: false
        // hide_screen_preview: true
        // ---
        val trimmed = raw.trimStart()
        if (trimmed.startsWith("---")) {
            val endIdx = trimmed.indexOf("\n---", startIndex = 3)
            if (endIdx != -1) {
                val frontmatter = trimmed.substring(3, endIdx)
                body = trimmed.substring(endIdx + 4).trimStart()
                frontmatter.lines().forEach { line ->
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim().lowercase()
                        when (key) {
                            "requires_unlock" -> requiresUnlock = value != "false"
                            "hide_screen_preview" -> hideScreenPreview = value == "true"
                        }
                    }
                }
            }
        }

        val lines = body.lines()
        val title = lines.firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")?.trim()
            ?: fileName.removeSuffix(".md").replace("_", " ")
        val desc = lines.firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()
            ?: "Custom Markdown workflow skill"

        return MarkdownSkill(
            fileName = fileName,
            title = title,
            description = desc,
            content = raw,
            isGlobalRules = false,
            requiresUnlock = requiresUnlock,
            hideScreenPreview = hideScreenPreview
        )
    }

    companion object {
        private val DEFAULT_AGENTS_MD = """
            # AgyDroid Global Rules (AGENTS.md)
            
            - Always prefer direct Android Intent execution before multi-step UI clicks.
            - Never send messages, delete files, or make purchases without Confirm Mode approval.
            - Keep tool-call plans concise and deterministic.
            - When opening web URLs, prefer Brave Browser if installed.
        """.trimIndent()

        private val DEFAULT_STUDY_MODE_SKILL = """
            # Study Mode
            Activates a 25-minute Pomodoro timer and opens focus resources.
            
            ## Workflow
            1. Set a 25 minute timer labeled "Study Mode Focus".
            2. Open Android Do Not Disturb / Sound settings if needed.
            3. Launch Brave to https://scholar.google.com
        """.trimIndent()

        private val DEFAULT_BRAVE_SEARCH_SKILL = """
            # Brave Search
            Launches Brave Browser directly to a web search query.
            
            ## Workflow
            1. Open URL `https://search.brave.com/search?q=<query>` in Brave.
        """.trimIndent()
    }
}
