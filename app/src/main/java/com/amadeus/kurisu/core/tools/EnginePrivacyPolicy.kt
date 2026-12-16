package com.amadeus.kurisu.core.tools

import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.llm.LlmPromptBuilder

/**
 * Enforces strict privacy boundaries when [AiEngineMode.CLOUD_API] is active:
 * - Disables sensitive offline-only tools (third-party dossier/gossip, third-party notification reading/reply,
 *   automatic 90s ambient Echo Buffer, continuous Open Ears ambient capture, private contact calls/SMS,
 *   local screen vision capture).
 * - Strips private contact/dossier context before sending prompts to Cloud LLMs.
 * - Keeps safe local commands enabled (calculator, alarms, timers, flashlight, volume/brightness,
 *   app launch, buongiorno/buonanotte routines, local reminders/notes).
 */
object EnginePrivacyPolicy {

    val CLOUD_DISABLED_TOOL_NAMES: Set<String> = setOf(
        "update_dossier",
        "reply_notification",
        "save_echo_buffer",
        "toggle_open_ears",
        "capture_screen_vision",
        "make_call",
        "send_sms"
    )

    val CLOUD_SAFE_TOOL_NAMES: Set<String> = setOf(
        "set_alarm",
        "set_timer",
        "add_reminder",
        "add_note_or_list",
        "add_shopping_item",
        "add_quick_note",
        "add_calendar_event",
        "create_calendar_event",
        "open_app",
        "start_navigation",
        "navigate_maps",
        "search_web",
        "search_youtube",
        "play_youtube",
        "get_weather",
        "toggle_flashlight",
        "set_volume",
        "control_device",
        "control_media",
        "draft_call",
        "draft_sms",
        "draft_email",
        "draft_whatsapp",
        "get_device_status",
        "calculate",
        "add_to_blacklist",
        "run_custom_task",
        "forget_last_turn",
        "run_routine"
    )

    fun isToolAllowed(toolCall: ToolCall, mode: AiEngineMode): Boolean {
        if (mode == AiEngineMode.LOCAL_GGUF) return true
        return when (toolCall) {
            is ToolCall.UpdateDossier,
            is ToolCall.ReplyNotification,
            is ToolCall.SaveEchoBuffer,
            is ToolCall.ToggleOpenEars,
            is ToolCall.CaptureScreenVision,
            is ToolCall.MakeCall,
            is ToolCall.SendSms -> false
            is ToolCall.Unknown -> false
            else -> true
        }
    }

    fun isToolNameAllowed(toolName: String, mode: AiEngineMode): Boolean {
        if (mode == AiEngineMode.LOCAL_GGUF) return true
        return toolName.lowercase().trim() !in CLOUD_DISABLED_TOOL_NAMES
    }

    fun allowAmbientEchoCapture(mode: AiEngineMode): Boolean =
        mode == AiEngineMode.LOCAL_GGUF

    fun allowContactsAndDossierToLlm(mode: AiEngineMode): Boolean =
        mode == AiEngineMode.LOCAL_GGUF

    fun allowThirdPartyNotifications(mode: AiEngineMode): Boolean =
        mode == AiEngineMode.LOCAL_GGUF

    fun sanitizeSpeakerName(speakerName: String?, mode: AiEngineMode): String? =
        if (mode == AiEngineMode.CLOUD_API) null else speakerName

    fun sanitizeDynamicContext(
        context: LlmPromptBuilder.DynamicContext,
        mode: AiEngineMode
    ): LlmPromptBuilder.DynamicContext {
        if (mode == AiEngineMode.LOCAL_GGUF) return context
        return context.copy(
            activeDossierContext = null
        )
    }

    fun blockedToolMessage(toolName: String): String =
        "Comando '$toolName' disabilitato in modalità Cloud API per privacy (riservato alla modalità Offline)."
}
