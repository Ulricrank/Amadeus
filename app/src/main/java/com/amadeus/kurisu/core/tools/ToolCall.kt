package com.amadeus.kurisu.core.tools

import org.json.JSONObject

/**
 * Sealed hierarchy representing all local system tools supported by Amadeus Kurisu.
 */
sealed class ToolCall {
    abstract val name: String

    data class SetAlarm(
        val hour: Int,
        val minute: Int,
        val label: String
    ) : ToolCall() {
        override val name = "set_alarm"
    }

    data class SetTimer(
        val seconds: Int,
        val label: String
    ) : ToolCall() {
        override val name = "set_timer"
    }

    data class AddReminder(
        val text: String,
        val datetimeIso: String
    ) : ToolCall() {
        override val name = "add_reminder"
    }

    data class AddNoteOrList(
        val listName: String,
        val items: List<String>
    ) : ToolCall() {
        override val name = "add_note_or_list"
    }

    data class AddShoppingItem(
        val items: List<String>
    ) : ToolCall() {
        override val name = "add_shopping_item"
    }

    data class AddQuickNote(
        val title: String,
        val content: String
    ) : ToolCall() {
        override val name = "add_quick_note"
    }

    data class AddCalendarEvent(
        val title: String,
        val datetimeIso: String = "",
        val date: String = "",
        val time: String = "",
        val startMillis: Long? = null,
        val endMillis: Long? = null,
        val durationMinutes: Int = 60,
        val rawToolName: String = "add_calendar_event",
        val notes: String = "",
        val callReminder: Boolean = false,
        val callWindowStartIso: String = "",
        val callRandomMin: Int = 1,
        val callRandomMax: Int = 10
    ) : ToolCall() {
        override val name = rawToolName
    }

    data class OpenApp(
        val appName: String
    ) : ToolCall() {
        override val name = "open_app"
    }

    data class StartNavigation(
        val destination: String,
        val mode: String = "d"
    ) : ToolCall() {
        override val name = "start_navigation"
    }

    data class NavigateMaps(
        val query: String
    ) : ToolCall() {
        override val name = "navigate_maps"
    }

    data class SearchWeb(
        val query: String
    ) : ToolCall() {
        override val name = "search_web"
    }

    data class SearchYouTube(
        val query: String
    ) : ToolCall() {
        override val name = "search_youtube"
    }

    data class PlayYouTube(
        val query: String,
        val isMusic: Boolean = false
    ) : ToolCall() {
        override val name = "play_youtube"
    }

    data class GetWeather(
        val city: String = ""
    ) : ToolCall() {
        override val name = "get_weather"
    }

    data class ToggleFlashlight(
        val state: Boolean
    ) : ToolCall() {
        override val name = "toggle_flashlight"
    }

    data class SetVolume(
        val level: Int
    ) : ToolCall() {
        override val name = "set_volume"
    }

    data class ControlDevice(
        val action: String,
        val value: String
    ) : ToolCall() {
        override val name = "control_device"
    }

    data class ControlMedia(
        val action: String
    ) : ToolCall() {
        override val name = "control_media"
    }

    data class DraftCall(
        val phoneNumber: String
    ) : ToolCall() {
        override val name = "draft_call"
    }

    data class DraftSms(
        val phoneNumber: String,
        val message: String
    ) : ToolCall() {
        override val name = "draft_sms"
    }

    data class DraftEmail(
        val to: String,
        val subject: String,
        val body: String
    ) : ToolCall() {
        override val name = "draft_email"
    }

    data class DraftWhatsapp(
        val phoneNumber: String,
        val message: String
    ) : ToolCall() {
        override val name = "draft_whatsapp"
    }

    data class MakeCall(
        val contactName: String
    ) : ToolCall() {
        override val name = "make_call"
    }

    data class SendSms(
        val contactName: String,
        val message: String
    ) : ToolCall() {
        override val name = "send_sms"
    }

    data class ReplyNotification(
        val contactName: String,
        val app: String,
        val message: String
    ) : ToolCall() {
        override val name = "reply_notification"
    }

    data class GetDeviceStatus(
        val info: String
    ) : ToolCall() {
        override val name = "get_device_status"
    }

    data class Calculate(
        val expression: String
    ) : ToolCall() {
        override val name = "calculate"
    }

    data class SaveEchoBuffer(
        val instruction: String
    ) : ToolCall() {
        override val name = "save_echo_buffer"
    }

    data class ToggleOpenEars(
        val state: Boolean
    ) : ToolCall() {
        override val name = "toggle_open_ears"
    }

    data class UpdateDossier(
        val contactName: String,
        val fact: String,
        val relationTarget: String,
        val relationType: String
    ) : ToolCall() {
        override val name = "update_dossier"
    }

    data class AddToBlacklist(
        val phoneNumber: String,
        val reason: String
    ) : ToolCall() {
        override val name = "add_to_blacklist"
    }

    data class CaptureScreenVision(
        val question: String
    ) : ToolCall() {
        override val name = "capture_screen_vision"
    }

    data class RunCustomTask(
        val taskName: String
    ) : ToolCall() {
        override val name = "run_custom_task"
    }

    object ForgetLastTurn : ToolCall() {
        override val name = "forget_last_turn"
    }

    data class RunRoutine(
        val routineName: String
    ) : ToolCall() {
        override val name = "run_routine"
    }

    data class Unknown(
        override val name: String,
        val rawJson: String
    ) : ToolCall()

    companion object {
        fun fromJsonObject(json: JSONObject): ToolCall? {
            val tool = json.optString("tool").trim().takeIf { it.isNotBlank() } ?: return null
            val p = json.optJSONObject("params") ?: json
            return when (tool.lowercase()) {
                "set_alarm" -> SetAlarm(
                    hour = p.optInt("hour", 7).coerceIn(0, 23),
                    minute = p.optInt("minute", 0).coerceIn(0, 59),
                    label = p.optString("label", "Sveglia")
                )
                "set_timer" -> {
                    val seconds = when {
                        p.has("seconds") -> p.optInt("seconds", 60)
                        p.has("minutes") -> (p.optDouble("minutes", 1.0) * 60.0).toInt()
                        else -> 60
                    }.coerceAtLeast(1)
                    SetTimer(
                        seconds = seconds,
                        label = p.optString("label", "Timer")
                    )
                }
                "add_reminder" -> AddReminder(
                    text = p.optString("text"),
                    datetimeIso = p.optString("datetime_iso").ifBlank { p.optString("datetime") }
                )
                "add_note_or_list" -> {
                    val items = mutableListOf<String>()
                    val arr = p.optJSONArray("items")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            items.add(arr.optString(i))
                        }
                    }
                    AddNoteOrList(
                        listName = p.optString("list_name", "Appunti"),
                        items = items
                    )
                }
                "add_shopping_item", "add_shopping_items" -> {
                    val items = mutableListOf<String>()
                    val arr = p.optJSONArray("items")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val v = arr.optString(i).trim()
                            if (v.isNotEmpty()) items.add(v)
                        }
                    } else {
                        val single = p.optString("item").ifBlank { p.optString("name") }.trim()
                        if (single.isNotEmpty()) items.add(single)
                    }
                    AddShoppingItem(items = items)
                }
                "add_quick_note" -> AddQuickNote(
                    title = p.optString("title", "Nota").ifBlank { "Nota" },
                    content = p.optString("content").ifBlank { p.optString("text") }
                )
                "create_calendar_event", "add_calendar_event" -> AddCalendarEvent(
                    title = p.optString("title", "Evento"),
                    datetimeIso = p.optString("datetime_iso")
                        .ifBlank { p.optString("start_iso") }
                        .ifBlank { p.optString("datetime") },
                    date = p.optString("date"),
                    time = p.optString("time"),
                    startMillis = if (p.has("start_millis")) p.optLong("start_millis") else null,
                    endMillis = if (p.has("end_millis")) p.optLong("end_millis") else null,
                    durationMinutes = p.optInt("duration_minutes", 60).coerceIn(5, 1440),
                    rawToolName = tool,
                    notes = p.optString("notes"),
                    callReminder = p.optBoolean("call_reminder", false),
                    callWindowStartIso = p.optString("call_window_start_iso")
                        .ifBlank { p.optString("call_window_start") },
                    callRandomMin = p.optInt("call_random_min", 1).coerceIn(0, 120),
                    callRandomMax = p.optInt("call_random_max", 10).coerceIn(1, 180)
                )
                "open_app" -> OpenApp(
                    appName = p.optString("app_name").ifBlank { p.optString("package") }
                )
                "start_navigation" -> StartNavigation(
                    destination = p.optString("destination")
                        .ifBlank { p.optString("query") }
                        .ifBlank { p.optString("address") },
                    mode = p.optString("mode", "d")
                )
                "navigate_maps", "open_maps" -> NavigateMaps(
                    query = p.optString("query")
                        .ifBlank { p.optString("destination") }
                        .ifBlank { p.optString("address") }
                )
                "search_web" -> SearchWeb(
                    query = p.optString("query")
                )
                "search_youtube" -> SearchYouTube(
                    query = p.optString("query")
                )
                "play_youtube" -> PlayYouTube(
                    query = p.optString("query"),
                    isMusic = p.optBoolean("music", false)
                )
                "get_weather" -> GetWeather(
                    city = p.optString("city")
                )
                "toggle_flashlight" -> ToggleFlashlight(
                    state = when {
                        p.has("state") -> p.optBoolean("state", true)
                        p.has("on") -> p.optBoolean("on", true)
                        else -> true
                    }
                )
                "set_volume" -> SetVolume(
                    level = p.optInt("level", p.optInt("value", 50)).coerceIn(0, 100)
                )
                "control_device" -> ControlDevice(
                    action = p.optString("action"),
                    value = p.optString("value").ifBlank { p.optInt("level", 50).toString() }
                )
                "control_media" -> ControlMedia(
                    action = p.optString("action", "pause")
                )
                "draft_call" -> DraftCall(
                    phoneNumber = p.optString("phone_number")
                        .ifBlank { p.optString("number") }
                        .ifBlank { p.optString("contact_name") }
                )
                "draft_sms" -> DraftSms(
                    phoneNumber = p.optString("phone_number")
                        .ifBlank { p.optString("number") }
                        .ifBlank { p.optString("contact_name") },
                    message = p.optString("message").ifBlank { p.optString("text") }
                )
                "draft_email" -> DraftEmail(
                    to = p.optString("to").ifBlank { p.optString("email") },
                    subject = p.optString("subject"),
                    body = p.optString("body").ifBlank { p.optString("message") }
                )
                "draft_whatsapp" -> DraftWhatsapp(
                    phoneNumber = p.optString("phone_number").ifBlank { p.optString("number") },
                    message = p.optString("message").ifBlank { p.optString("text") }
                )
                "make_call" -> MakeCall(
                    contactName = p.optString("contact_name").ifBlank { p.optString("number") }
                )
                "send_sms" -> SendSms(
                    contactName = p.optString("contact_name").ifBlank { p.optString("number") },
                    message = p.optString("message").ifBlank { p.optString("text") }
                )
                "reply_notification" -> ReplyNotification(
                    contactName = p.optString("contact_name"),
                    app = p.optString("app"),
                    message = p.optString("message")
                )
                "get_device_status" -> GetDeviceStatus(
                    info = p.optString("info").ifBlank { p.optString("type", "battery") }
                )
                "calculate" -> Calculate(
                    expression = p.optString("expression")
                )
                "save_echo_buffer" -> SaveEchoBuffer(
                    instruction = p.optString("instruction")
                )
                "toggle_open_ears" -> ToggleOpenEars(
                    state = p.optBoolean("state", true)
                )
                "update_dossier" -> UpdateDossier(
                    contactName = p.optString("contact_name"),
                    fact = p.optString("fact"),
                    relationTarget = p.optString("relation_target"),
                    relationType = p.optString("relation_type")
                )
                "add_to_blacklist" -> AddToBlacklist(
                    phoneNumber = p.optString("phone_number"),
                    reason = p.optString("reason", "Spam")
                )
                "capture_screen_vision" -> CaptureScreenVision(
                    question = p.optString("question")
                )
                "run_custom_task" -> RunCustomTask(
                    taskName = p.optString("task_name")
                )
                "forget_last_turn" -> ForgetLastTurn
                "run_routine" -> RunRoutine(
                    routineName = p.optString("name", "buongiorno")
                )
                else -> Unknown(tool, json.toString())
            }
        }
    }
}
