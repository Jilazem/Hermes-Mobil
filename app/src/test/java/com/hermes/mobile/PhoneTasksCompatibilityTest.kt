package com.hermes.mobile

import com.hermes.mobile.data.decodeCronJobs
import com.hermes.mobile.ui.bots.workspaceNeedsBotApi
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class PhoneTasksCompatibilityTest {
    @Test fun localPhoneAndCanonicalTasksDoNotRequireStudioApi(){
        assertFalse(workspaceNeedsBotApi(2));assertFalse(workspaceNeedsBotApi(3));assertFalse(workspaceNeedsBotApi(6))
        assertTrue(workspaceNeedsBotApi(0));assertTrue(workspaceNeedsBotApi(1))
    }
    @Test fun readsArrayAndWrappedCronLists(){
        val rows="""[{"id":"job-1","name":"Daily","enabled":false}]"""
        for(body in listOf(rows,"{\"jobs\":$rows}","{\"data\":$rows}")){
            val job=decodeCronJobs(body).single();assertEquals("job-1",job.id);assertFalse(job.enabled)
        }
    }
    @Test fun confirmedEmptyListIsEmpty(){assertTrue(decodeCronJobs("{\"jobs\":[]}").isEmpty())}
    @Test(expected=IOException::class) fun htmlIsNotAnEmptyTaskList(){decodeCronJobs("<!doctype html><html></html>")}
    @Test(expected=IOException::class) fun missingJobsIsNotAnEmptyTaskList(){decodeCronJobs("{\"error\":\"missing\"}")}
    @Test(expected=IOException::class) fun invalidRecordsAreNotAnEmptyTaskList(){decodeCronJobs("[true,{}]")}
}
