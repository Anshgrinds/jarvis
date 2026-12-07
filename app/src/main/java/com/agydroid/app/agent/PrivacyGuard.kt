package com.agydroid.app.agent

import android.app.KeyguardManager
import android.content.Context
import com.agydroid.app.data.model.MarkdownSkill
import com.agydroid.app.data.model.ToolCallSpec

enum class PrivacyTier {
    PUBLIC,
    PRIVATE
}

data class PrivacyAssessment(
    val tier: PrivacyTier,
    val hideScreenPreview: Boolean,
    val reason: String
)

/**
 * Sensitivity Classification Engine.
 * Enforces Lock-Screen Privacy Rules using KeyguardManager.isKeyguardLocked / isDeviceLocked.
 */
object PrivacyGuard {

    private val privateKeywords = listOf(
        "read notification", "notifications", "messages", "sms", "whatsapp",
        "gmail", "email", "inbox", "calendar", "gallery", "photos", "files",
        "call ", "dial ", "phone ", "text ", "send ", "termux", "exec ",
        "uninstall", "delete ", "list files", "list apps", "open ", "launch ",
        "click ", "tap ", "scroll", "inspect", "screen"
    )

    private val publicOverrideKeywords = listOf(
        "set alarm", "alarm ", "set timer", "timer ", "time", "battery",
        "device status", "device state", "dnd", "do not disturb", "volume", "sound"
    )

    fun isDeviceLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked || km.isDeviceLocked
    }

    fun assessCommand(
        prompt: String,
        matchedSkill: MarkdownSkill?
    ): PrivacyAssessment {
        if (matchedSkill != null) {
            return PrivacyAssessment(
                tier = if (matchedSkill.requiresUnlock) PrivacyTier.PRIVATE else PrivacyTier.PUBLIC,
                hideScreenPreview = matchedSkill.hideScreenPreview,
                reason = if (matchedSkill.requiresUnlock) {
                    "Skill '${matchedSkill.title}' requires device unlock."
                } else {
                    "Skill '${matchedSkill.title}' is marked public."
                }
            )
        }

        val lower = prompt.trim().lowercase()
        val isExplicitPublic = publicOverrideKeywords.any { lower.contains(it) } &&
            !lower.contains("whatsapp") && !lower.contains("gmail") && !lower.contains("call ")

        if (isExplicitPublic) {
            return PrivacyAssessment(
                tier = PrivacyTier.PUBLIC,
                hideScreenPreview = false,
                reason = "Public device utility command."
            )
        }

        val isPrivate = privateKeywords.any { lower.contains(it) }
        if (isPrivate) {
            return PrivacyAssessment(
                tier = PrivacyTier.PRIVATE,
                hideScreenPreview = true,
                reason = "Personal data, app launch, call, or shell command requires unlock."
            )
        }

        // General Q&A is PUBLIC
        return PrivacyAssessment(
            tier = PrivacyTier.PUBLIC,
            hideScreenPreview = false,
            reason = "General Q&A allowed while locked."
        )
    }

    fun classifyToolCalls(calls: List<ToolCallSpec>): PrivacyTier {
        if (calls.isEmpty()) return PrivacyTier.PUBLIC
        for (call in calls) {
            val isPublicTool = when (call.tool) {
                "set_timer", "set_alarm", "read_device_state", "wait_ms" -> true
                "open_settings" -> {
                    val panel = call.args.optString("panel", "").lowercase()
                    panel == "dnd" || panel == "do_not_disturb" || panel == "sound"
                }
                else -> false
            }
            if (!isPublicTool) return PrivacyTier.PRIVATE
        }
        return PrivacyTier.PUBLIC
    }
}
