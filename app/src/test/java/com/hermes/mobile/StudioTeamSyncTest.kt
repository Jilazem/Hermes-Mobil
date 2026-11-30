package com.hermes.mobile

import com.hermes.mobile.data.bots.*
import com.hermes.mobile.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class StudioTeamSyncTest {
    @Test fun serverRoundTripPreservesIdAndClearsRemovedMembership()=runBlocking {
        var team:JsonObject?=null
        val paths=mutableListOf<String>()
        val remote:suspend(String,String,JsonElement?)->JsonObject={method,path,body->
            paths+=path
            when(method){
                "POST"->{val row=body!!.jsonObject;team=JsonObject(row.toMutableMap().also{it["id"]=JsonPrimitive("team-1")});buildJsonObject{put("team",team!!)}}
                "DELETE"->{team=null;buildJsonObject{}}
                else->buildJsonObject{put("teams",JsonArray(listOfNotNull(team)))}
            }
        }
        val first=StudioTeamSync(remote);val second=StudioTeamSync(remote)
        first.save("Ekip",setOf("a","b"));assertEquals(mapOf("a" to "Ekip","b" to "Ekip"),second.groups())
        second.save("Ekip",setOf("a","b","c"));assertEquals("team-1",team!!.text("id"))
        second.remove("a");assertTrue(first.groups().isEmpty())
        assertTrue(paths.all{it.startsWith("/api/studio/teams")})
    }
    @Test fun correctedAddressInvalidatesConnectionButNameDoesNot(){
        val old=ServerProfile(id="test",name="Old",baseUrl="https://192.168.1.101:9150",remoteUrl="https://example.org",token="unit")
        assertFalse(serverConnectionChanged(old,old.copy(name="New")))
        assertTrue(serverConnectionChanged(old,old.copy(baseUrl="http://192.168.1.101:9120")))
        assertTrue(serverConnectionChanged(old,old.copy(token="changed")))
    }
    @Test(expected=IllegalStateException::class) fun duplicateMembershipIsRejected(){
        teamGroups(Json.parseToJsonElement("""{"teams":[{"name":"a","members":["bot"]},{"name":"b","members":["bot"]}]}""").jsonObject)
    }
}
