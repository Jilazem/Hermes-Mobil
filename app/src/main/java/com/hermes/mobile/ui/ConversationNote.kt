package com.hermes.mobile.ui

enum class ConversationNoteKind { Context, BackgroundTask }

/** Display classification only: preserve the original record, exports, search and message order. */
fun conversationNoteKind(text: String): ConversationNoteKind? {
    val start = text.trimStart()
    return when {
        start.startsWith("[PRIOR CONTEXT") || start.startsWith("[END OF PRIOR CONTEXT") ||
            start.startsWith("[CONTEXT COMPACTION") -> ConversationNoteKind.Context
        start.startsWith("[ASYNC DELEGATION COMPLETE") -> ConversationNoteKind.BackgroundTask
        else -> null
    }
}
