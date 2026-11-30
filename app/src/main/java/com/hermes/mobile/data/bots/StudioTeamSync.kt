package com.hermes.mobile.data.bots

import com.hermes.mobile.data.*
import kotlinx.serialization.json.*

/** Confirm server membership before changing the local presentation. Never starts work. */
class StudioTeamSync(private val request:suspend (String,String,JsonElement?)->JsonObject) {
    suspend fun groups():Map<String,String> = teamGroups(request("GET","/api/studio/teams",null))
    suspend fun save(name:String,members:Set<String>) {
        require(name.isNotBlank() && members.isNotEmpty())
        val teams=request("GET","/api/studio/teams",null).rows("teams")
        val existing=teams.firstOrNull{it.text("name")==name}
        val reply=request("POST","/api/studio/teams",buildJsonObject {
            existing?.let{put("id",it.text("id"))}
            put("name",name);put("members",JsonArray(members.sorted().map(::JsonPrimitive)))
        })["team"] as? JsonObject ?: error("Sunucu ekip kaydını doğrulamadı.")
        check(reply.text("name")==name && reply["members"]?.jsonArray?.map{it.jsonPrimitive.content}?.toSet()==members){"Ekip üyeleri sunucu tarafından doğrulanmadı. Yenilemeden tekrar kaydetmeyin."}
    }
    suspend fun remove(botId:String){request("DELETE","/api/studio/teams/member/${botApiSegment(botId)}",null)}
}

internal fun teamGroups(response:JsonObject):Map<String,String> {
    val rows=response["teams"] as? JsonArray ?: error("Sunucu ekip listesini doğrulamadı.")
    val result=mutableMapOf<String,String>()
    rows.forEach {raw->
        val team=raw as? JsonObject ?: error("Ekip kaydı geçersiz.")
        val name=team.text("name");check(name.isNotBlank())
        val members=team["members"] as? JsonArray ?: error("Ekip üyeleri doğrulanmadı.")
        members.forEach{member->val id=(member as? JsonPrimitive)?.content.orEmpty();check(id.isNotBlank() && id !in result);result[id]=name}
    }
    return result
}
