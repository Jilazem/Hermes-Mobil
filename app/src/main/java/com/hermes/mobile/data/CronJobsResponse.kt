package com.hermes.mobile.data

import kotlinx.serialization.json.*
import java.io.IOException

internal fun decodeCronJobs(body:String):List<CronJob> {
    val json=Json{ignoreUnknownKeys=true}
    val root=try{json.parseToJsonElement(body)}catch(_:Exception){throw IOException("Hermes görev yanıtı doğrulanamadı.")}
    val rows=when(root){is JsonArray->root;is JsonObject->root["jobs"] as? JsonArray ?: root["data"] as? JsonArray;else->null}
        ?: throw IOException("Hermes görev listesi beklenen biçimde değil.")
    val jobs=rows.mapNotNull{runCatching{json.decodeFromJsonElement<CronJob>(it)}.getOrNull()}.filter{it.id.isNotBlank()}
    if(rows.isNotEmpty() && jobs.isEmpty())throw IOException("Hermes görev kayıtları doğrulanamadı.")
    return jobs
}
