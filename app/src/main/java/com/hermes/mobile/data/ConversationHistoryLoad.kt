package com.hermes.mobile.data

import kotlinx.coroutines.CancellationException

data class ConversationHistoryLoad(val messages:List<SessionMessage>,val failure:Throwable?=null)

/** A transport/parse failure is not an empty conversation. Keep the distinction visible. */
fun conversationHistoryLoad(live:Result<List<SessionMessage>>?,stored:Result<List<SessionMessage>>?):ConversationHistoryLoad {
    for(result in listOfNotNull(live,stored)) {
        val error=result.exceptionOrNull()
        if(error is CancellationException)throw error
        val messages=result.getOrNull()
        if(!messages.isNullOrEmpty())return ConversationHistoryLoad(messages)
    }
    val failure=if(stored?.isSuccess==true) null else stored?.exceptionOrNull()?:live?.exceptionOrNull()
    return ConversationHistoryLoad(emptyList(),failure)
}
