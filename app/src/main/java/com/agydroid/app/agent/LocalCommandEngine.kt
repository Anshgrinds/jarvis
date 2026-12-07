package com.agydroid.app.agent

import com.agydroid.app.data.model.MarkdownSkill
import com.agydroid.app.data.model.ToolCallSpec
import org.json.JSONObject
import java.net.URLEncoder
import kotlin.math.pow

data class LocalRouteResult(
    val matched: Boolean,
    val replyText: String,
    val toolCalls: List<ToolCallSpec> = emptyList(),
    val showBrainSetupCard: Boolean = false,
    val openInBraveQuery: String? = null
)

/**
 * Tier 1 — Built-In Instant Offline Command Engine.
 * Works 100% offline with zero API key or model download required.
 */
object LocalCommandEngine {

    fun tryRoute(prompt: String, matchedSkill: MarkdownSkill?): LocalRouteResult {
        val trimmed = prompt.trim()
        val lower = trimmed.lowercase()

        // 1. Matched .md skill routing
        if (matchedSkill != null) {
            if (matchedSkill.fileName.equals("study_mode.md", ignoreCase = true)) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Tier 1 Skill: Activating Study Mode (25m focus timer + Google Scholar in Brave).",
                    toolCalls = listOf(
                        ToolCallSpec("set_timer", JSONObject().put("seconds", 1500).put("label", "Study Mode Focus")),
                        ToolCallSpec("open_url", JSONObject().put("url", "https://scholar.google.com").put("prefer_brave", true))
                    )
                )
            }
            if (matchedSkill.fileName.equals("brave_search.md", ignoreCase = true)) {
                val query = trimmed.replace(Regex("(?i)run|brave search|skill"), "").trim().ifBlank { "latest tech news" }
                val encoded = URLEncoder.encode(query, "UTF-8")
                return LocalRouteResult(
                    matched = true,
                    replyText = "Tier 1 Skill: Searching \"$query\" in Brave.",
                    toolCalls = listOf(
                        ToolCallSpec("open_url", JSONObject().put("url", "https://search.brave.com/search?q=$encoded").put("prefer_brave", true))
                    )
                )
            }
            // Extract URLs or app launches from arbitrary custom .md skills
            val urlMatch = Regex("https?://\\S+").find(matchedSkill.content)?.value
            if (urlMatch != null) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Tier 1 Skill (${matchedSkill.title}): Opening $urlMatch.",
                    toolCalls = listOf(
                        ToolCallSpec("open_url", JSONObject().put("url", urlMatch).put("prefer_brave", true))
                    )
                )
            }
        }

        // 2. Termux command execution
        if (lower.startsWith("termux ") || lower.startsWith("run in termux ") || lower.startsWith("exec ")) {
            val cmd = trimmed
                .replaceFirst(Regex("(?i)^(run in termux|termux|exec)\\s+"), "")
                .trim()
            if (cmd.isNotEmpty()) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Dispatching command to Termux: `$cmd`",
                    toolCalls = listOf(
                        ToolCallSpec("run_termux", JSONObject().put("command", cmd), sensitive = true)
                    )
                )
            }
        }

        // 3. Phone call / dial contact or number
        if (lower.startsWith("call ") || lower.startsWith("dial ") || lower.startsWith("phone ")) {
            val target = trimmed.replaceFirst(Regex("(?i)^(call|dial|phone)\\s+"), "").trim()
            if (target.isNotEmpty()) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Placing call to $target.",
                    toolCalls = listOf(
                        ToolCallSpec("call_contact", JSONObject().put("target", target), sensitive = true)
                    )
                )
            }
        }

        // 4. Uninstall app
        if (lower.startsWith("uninstall ") || lower.startsWith("delete app ") || lower.startsWith("remove app ")) {
            val target = trimmed.replaceFirst(Regex("(?i)^(uninstall|delete app|remove app)\\s+"), "").trim()
            if (target.isNotEmpty()) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Opening Android uninstall confirmation for \"$target\".",
                    toolCalls = listOf(
                        ToolCallSpec("uninstall_app", JSONObject().put("app", target), sensitive = true)
                    )
                )
            }
        }

        // 4. Alarms & Timers
        Regex("(?i)(?:set|create)?\\s*alarm\\s+(?:for|at)?\\s*(\\d{1,2}):(\\d{2})").find(trimmed)?.let { m ->
            val hour = m.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 7
            val min = m.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
            return LocalRouteResult(
                matched = true,
                replyText = "Setting alarm for %02d:%02d.".format(hour, min),
                toolCalls = listOf(
                    ToolCallSpec("set_alarm", JSONObject().put("hour", hour).put("minute", min).put("label", "AgyDroid Alarm"), sensitive = true)
                )
            )
        }

        if (lower.contains("timer")) {
            val num = Regex("(\\d+)").find(lower)?.groupValues?.get(1)?.toIntOrNull() ?: 5
            val isSeconds = lower.contains("sec")
            val seconds = if (isSeconds) num else num * 60
            return LocalRouteResult(
                matched = true,
                replyText = "Starting a ${if (isSeconds) "${num}s" else "${num}m"} timer.",
                toolCalls = listOf(
                    ToolCallSpec("set_timer", JSONObject().put("seconds", seconds).put("label", "AgyDroid Timer"))
                )
            )
        }

        // 5. Explicit Brave search ONLY ("open brave and search X" / "search in brave X")
        if (lower.contains("brave") && lower.contains("search")) {
            val query = trimmed.substringAfter("search", "").trim().ifBlank { trimmed }
            val encoded = URLEncoder.encode(query, "UTF-8")
            return LocalRouteResult(
                matched = true,
                replyText = "Opening Brave Search for \"$query\".",
                toolCalls = listOf(
                    ToolCallSpec("open_url", JSONObject().put("url", "https://search.brave.com/search?q=$encoded").put("prefer_brave", true))
                )
            )
        }

        // 6. System settings panels & explicit app/website launching
        if (lower.contains("wifi") || lower.contains("wi-fi")) {
            return LocalRouteResult(
                matched = true,
                replyText = "Opening Wi-Fi settings panel.",
                toolCalls = listOf(ToolCallSpec("open_settings", JSONObject().put("panel", "wifi")))
            )
        }
        if (lower.contains("bluetooth")) {
            return LocalRouteResult(
                matched = true,
                replyText = "Opening Bluetooth settings panel.",
                toolCalls = listOf(ToolCallSpec("open_settings", JSONObject().put("panel", "bluetooth")))
            )
        }
        if (lower.contains("dnd") || lower.contains("do not disturb")) {
            return LocalRouteResult(
                matched = true,
                replyText = "Opening Do Not Disturb settings.",
                toolCalls = listOf(ToolCallSpec("open_settings", JSONObject().put("panel", "dnd")))
            )
        }
        if (lower.startsWith("open website ") || lower.startsWith("open url ")) {
            val url = trimmed.replaceFirst(Regex("(?i)^(open website|open url)\\s+"), "").trim()
            if (url.isNotEmpty()) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Opening $url in Brave.",
                    toolCalls = listOf(ToolCallSpec("open_url", JSONObject().put("url", url).put("prefer_brave", true)))
                )
            }
        }
        if (lower.startsWith("open ") || lower.startsWith("launch ") || lower.startsWith("start ")) {
            val target = trimmed.replaceFirst(Regex("(?i)^(open|launch|start)\\s+"), "").trim()
            return when {
                target.contains("accessibility", true) -> LocalRouteResult(
                    matched = true,
                    replyText = "Opening Accessibility settings.",
                    toolCalls = listOf(ToolCallSpec("open_settings", JSONObject().put("panel", "accessibility")))
                )
                target.contains("battery", true) -> LocalRouteResult(
                    matched = true,
                    replyText = "Opening Battery Optimization settings.",
                    toolCalls = listOf(ToolCallSpec("open_settings", JSONObject().put("panel", "battery")))
                )
                target.contains("setting", true) -> LocalRouteResult(
                    matched = true,
                    replyText = "Opening Android Settings.",
                    toolCalls = listOf(ToolCallSpec("open_settings", JSONObject().put("panel", "main")))
                )
                target.startsWith("http", true) || Regex("^[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$").matches(target) -> LocalRouteResult(
                    matched = true,
                    replyText = "Opening $target in Brave.",
                    toolCalls = listOf(ToolCallSpec("open_url", JSONObject().put("url", target).put("prefer_brave", true)))
                )
                else -> LocalRouteResult(
                    matched = true,
                    replyText = "Launching $target.",
                    toolCalls = listOf(ToolCallSpec("launch_app", JSONObject().put("app", target)))
                )
            }
        }

        // 7. Device status, installed apps, files
        if (lower.contains("device status") || lower.contains("device state") || lower.contains("battery")) {
            return LocalRouteResult(
                matched = true,
                replyText = "Reading live device status.",
                toolCalls = listOf(ToolCallSpec("read_device_state", JSONObject()))
            )
        }
        if (lower.contains("list apps") || lower.contains("installed apps")) {
            val filter = trimmed.substringAfter("apps", "").trim()
            return LocalRouteResult(
                matched = true,
                replyText = "Listing installed apps.",
                toolCalls = listOf(ToolCallSpec("list_installed_apps", JSONObject().put("filter", filter)))
            )
        }
        if (lower.contains("list files")) {
            val path = trimmed.substringAfter("files", "").trim()
            return LocalRouteResult(
                matched = true,
                replyText = "Listing files in storage.",
                toolCalls = listOf(ToolCallSpec("list_files", JSONObject().put("path", path)))
            )
        }

        // 8. Basic Accessibility UI commands
        if (lower.contains("inspect") || lower == "screen") {
            return LocalRouteResult(
                matched = true,
                replyText = "Inspecting current screen Accessibility hierarchy.",
                toolCalls = listOf(ToolCallSpec("ui_inspect", JSONObject()))
            )
        }
        if (lower.contains("scroll")) {
            val dir = if (lower.contains("up")) "up" else "down"
            return LocalRouteResult(
                matched = true,
                replyText = "Scrolling $dir.",
                toolCalls = listOf(ToolCallSpec("ui_scroll", JSONObject().put("direction", dir)))
            )
        }
        if (lower == "go back" || lower == "back") {
            return LocalRouteResult(
                matched = true,
                replyText = "Navigating back.",
                toolCalls = listOf(ToolCallSpec("ui_global", JSONObject().put("action", "back")))
            )
        }
        if (lower == "go home" || lower == "home") {
            return LocalRouteResult(
                matched = true,
                replyText = "Going to Home screen.",
                toolCalls = listOf(ToolCallSpec("ui_global", JSONObject().put("action", "home")))
            )
        }
        if (lower.startsWith("click ") || lower.startsWith("tap ")) {
            val q = trimmed.replaceFirst(Regex("(?i)^(click|tap)\\s+"), "").trim()
            if (q.isNotEmpty()) {
                return LocalRouteResult(
                    matched = true,
                    replyText = "Tapping \"$q\".",
                    toolCalls = listOf(ToolCallSpec("ui_click", JSONObject().put("query", q), sensitive = true))
                )
            }
        }

        // 9. Basic offline math evaluator (e.g. "25 * 4 + 10", "what is 120 / 6")
        tryEvaluateMath(trimmed)?.let { mathAnswer ->
            return LocalRouteResult(
                matched = true,
                replyText = mathAnswer
            )
        }

        return LocalRouteResult(matched = false, replyText = "")
    }

    /**
     * Graceful in-app fallback when no instant answer, offline model, or cloud key resolved the query.
     * Never launches Brave automatically—offers a 1-tap "Open in Brave" chip instead.
     */
    fun buildHelpfulFallback(prompt: String, allSkills: List<MarkdownSkill>): LocalRouteResult {
        val available = allSkills.filter { !it.isGlobalRules }.joinToString(", ") { it.title }
        return LocalRouteResult(
            matched = true,
            replyText = buildString {
                append("I couldn't find an instant offline answer for \"$prompt\". ")
                append("You can tap \"Open in Brave\" below, or add a free Gemini key / offline model for full AI reasoning.")
                if (available.isNotBlank()) {
                    append("\n• Local skills: $available")
                }
            }.trim(),
            toolCalls = emptyList(),
            showBrainSetupCard = true,
            openInBraveQuery = prompt.trim()
        )
    }

    private fun tryEvaluateMath(input: String): String? {
        val cleaned = input.lowercase()
            .replace(Regex("^(what is|calculate|eval|solve)\\s+"), "")
            .replace("×", "*")
            .replace("÷", "/")
            .trim()
        if (!cleaned.matches(Regex("[0-9.+\\-*/^()\\s]+"))) return null
        if (!cleaned.any { it in charArrayOf('+', '-', '*', '/', '^') }) return null

        return runCatching {
            val value = SimpleMathParser(cleaned).parseExpression()
            val formatted = if (value % 1.0 == 0.0) value.toLong().toString() else "%.4f".format(value).trimEnd('0').trimEnd('.')
            "Offline Math Result: $cleaned = $formatted"
        }.getOrNull()
    }

    private class SimpleMathParser(private val str: String) {
        private var pos = -1
        private var ch = 0

        private fun nextChar() {
            ch = if (++pos < str.length) str[pos].code else -1
        }

        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }

        fun parseExpression(): Double {
            nextChar()
            val x = parseAddSub()
            if (pos < str.length) error("Unexpected char")
            return x
        }

        private fun parseAddSub(): Double {
            var x = parseMulDiv()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseMulDiv()
                    eat('-'.code) -> x - parseMulDiv()
                    else -> return x
                }
            }
        }

        private fun parseMulDiv(): Double {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> x / parseFactor()
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor()
            if (eat('-'.code)) return -parseFactor()
            var x: Double
            val startPos = pos
            if (eat('('.code)) {
                x = parseAddSub()
                eat(')'.code)
            } else if ((ch in '0'.code..'9'.code) || ch == '.'.code) {
                while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
                x = str.substring(startPos, pos).toDouble()
            } else {
                error("Unexpected token")
            }
            if (eat('^'.code)) x = x.pow(parseFactor())
            return x
        }
    }
}
