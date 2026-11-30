package com.hermes.mobile

/** Complete-only replies and missed stream chunks still produce one visible final answer. */
internal fun settleAssistantText(items:List<ChatItem>,streamKey:String?,completion:String?,fallbackKey:String):Pair<List<ChatItem>,String> {
    val existing=items.filterIsInstance<ChatItem.Assistant>().firstOrNull{streamKey!=null&&it.key==streamKey}
    val finalText=completion?.takeIf{it.isNotBlank()} ?: existing?.text.orEmpty()
    var next=items.map{item->when {
        item is ChatItem.Assistant && existing!=null && item.key==existing.key -> item.copy(text=finalText,streaming=false)
        item is ChatItem.Thinking && item.live -> item.copy(live=false)
        else -> item
    }}
    if(existing==null && finalText.isNotBlank()) {
        val previous=next.lastOrNull() as? ChatItem.Assistant
        if(previous?.text!=finalText || previous.streaming)next=next+ChatItem.Assistant(fallbackKey,finalText,streaming=false)
    }
    return next to finalText
}
