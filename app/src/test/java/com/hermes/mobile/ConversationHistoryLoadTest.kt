package com.hermes.mobile

import com.hermes.mobile.data.*
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ConversationHistoryLoadTest {
    private val rows = listOf(SessionMessage(role="user",content="hello"))
    @Test fun liveHistoryWins() {
        assertEquals(rows,conversationHistoryLoad(Result.success(rows),Result.failure(IOException())).messages)
    }
    @Test fun durableHistoryRecoversUnavailableSocket() {
        val result=conversationHistoryLoad(Result.failure(IOException()),Result.success(rows))
        assertEquals(rows,result.messages);assertNull(result.failure)
    }
    @Test fun failedReadsAreNotAnEmptyConversation() {
        val failure=IOException("unavailable")
        assertSame(failure,conversationHistoryLoad(Result.success(emptyList()),Result.failure(failure)).failure)
    }
    @Test fun confirmedEmptyDurableHistoryIsEmpty() {
        val result=conversationHistoryLoad(Result.failure(IOException()),Result.success(emptyList()))
        assertTrue(result.messages.isEmpty());assertNull(result.failure)
    }
    @Test(expected=CancellationException::class) fun cancelledReadIsNotFallback() {
        conversationHistoryLoad(Result.failure(CancellationException()),Result.success(rows))
    }
}
