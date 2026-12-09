package com.hermes.mobile.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * V3 araçlarının tanımları (MCP/JSON-Schema biçimi).
 *
 * Köprü "hello" karesinde araç ADLARINA ek olarak bunları da `specs` alanında
 * gönderir: sunucudaki phone MCP bu alanı okuyup aracı kendiliğinden
 * kaydedebilir (eski sürüm alanı yok sayar, bir şey bozulmaz). Aynı metin
 * docs/PHONE-TOOLS.md'de — sunucuya elle eklemek için.
 */
object PhoneToolSpecs {

    private fun spec(description: String, required: List<String>, props: Map<String, String>): JsonObject =
        buildJsonObject {
            put("description", description)
            putJsonObject("parameters") {
                put("type", "object")
                putJsonObject("properties") {
                    props.forEach { (k, d) -> putJsonObject(k) { put("type", "string"); put("description", d) } }
                }
                put("required", buildJsonArray { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            }
        }

    val SPECS: Map<String, JsonObject> = mapOf(
        "phone_messages" to spec(
            "Read unread chat messages on the user's phone (WhatsApp, Telegram, SMS, Signal…) " +
                "from their notifications: app, chat name and the last lines of each conversation. " +
                "Use when the user asks what came in / what someone wrote.",
            emptyList(),
            mapOf(
                "app" to "Optional filter: whatsapp | telegram | sms | signal …",
                "chat" to "Optional chat/contact name filter (partial match).",
                "limit" to "Max conversations (default 10).",
            ),
        ),
        "phone_reply" to spec(
            "Send a reply in a chat on the user's phone through the chat's notification reply action " +
                "(same mechanism as Android Auto; works with the screen locked). ONLY when the user " +
                "explicitly asked to send this text to this person. If several chats match, nothing is " +
                "sent and the candidates are returned — ask the user which one.",
            listOf("chat", "text"),
            mapOf(
                "chat" to "Chat/contact name as shown in phone_messages.",
                "text" to "Exact message text to send.",
                "app" to "Optional: whatsapp | telegram | sms …",
            ),
        ),
        "phone_task" to spec(
            "Have Google Artemis operate the phone like a human (sees the screen, taps, types, " +
                "switches apps) for multi-step UI tasks no other phone tool covers. Slow (seconds per " +
                "step). Returns Artemis' result, or a task id if still running after ~4 minutes.",
            listOf("goal"),
            mapOf(
                "goal" to "Natural-language goal, e.g. 'Open Settings and read the battery level'.",
                "profile" to "Optional: flash (fast) | pro (plans and verifies).",
            ),
        ),
        "screenshot" to spec(
            "Capture the phone screen as JPEG. Result fields: image_base64 with size width×height " +
                "(may be scaled down from the real screen; scale = image/real), and screen_bounds = " +
                "[left, top, right, bottom] of the FULL screen in screen points — the same coordinate " +
                "system that tap/long_press x,y use. To tap an image pixel (px, py): " +
                "x = px * (screen_bounds[2] - screen_bounds[0]) / width, " +
                "y = py * (screen_bounds[3] - screen_bounds[1]) / height (equivalently px/scale, " +
                "py/scale when scale > 0).",
            emptyList(),
            emptyMap(),
        ),
        "phone_uyap_cases" to spec(
            "List active UYAP expert-witness (bilirkişi) cases from the UYAP Plus app (com.udfpro.mobil) on the user's phone, including court, case number (esasNo), deadline, and count of downloaded local documents.",
            emptyList(),
            mapOf(
                "query" to "Optional filter by esasNo, court name, or notes (e.g. '2025/167').",
                "limit" to "Max cases to return (default 30).",
            ),
        ),
        "phone_uyap_files" to spec(
            "List downloaded UYAP documents (.udf, .pdf, .tif, .zip, images) managed by UYAP Plus (com.udfpro.mobil) on the user's phone.",
            emptyList(),
            mapOf(
                "query" to "Optional filename/keyword filter (e.g. 'keşif', 'rapor', '2025_167').",
                "case_folder" to "Optional case folder filter from phone_uyap_cases.",
                "limit" to "Max files to return (default 40).",
            ),
        ),
        "phone_uyap_read_file" to spec(
            "Read UTF-8 text preview directly from a UYAP .udf or text document in UYAP Plus using its rel_path returned by phone_uyap_files.",
            listOf("rel_path"),
            mapOf(
                "rel_path" to "Relative path from phone_uyap_files (e.g. 'indirilenler/2025_167_12AH/Kesif.udf').",
                "max_chars" to "Optional max characters (default 14000).",
            ),
        ),
        "phone_uyap_request_files" to spec(
            "Open UYAP Plus (com.udfpro.mobil) on the user's phone filtered to a requested case so the user can download or send documents directly back to Hermes.",
            emptyList(),
            mapOf(
                "esas_no" to "Optional case number (e.g. '2025/167').",
                "note" to "Optional short note describing which files are needed.",
            ),
        ),
    )
}
