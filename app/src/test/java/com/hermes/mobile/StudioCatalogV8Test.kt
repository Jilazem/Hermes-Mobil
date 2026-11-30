package com.hermes.mobile

import android.content.Context
import org.robolectric.RuntimeEnvironment
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.hermes.mobile.data.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28])
class StudioCatalogV8Test {
    private fun catalog():JsonObject {
        val context:Context=RuntimeEnvironment.getApplication()
        return Json.parseToJsonElement(context.assets.open("bots/studio-catalog.json").bufferedReader().use { it.readText() }).jsonObject
    }
    @Test fun offlineCatalogContainsTheVerifiedContracts() {
        val c=catalog()
        assertEquals(49,c.rows("templates").size);assertEquals(47,c.rows("skills").size)
        assertEquals(10,c.rows("teams").size);assertEquals(8,c.rows("routines").size);assertEquals(12,c.rows("patterns").size)
    }
    @Test fun importingNeverSelectsAProviderOrEnablesTools() {
        catalog().rows("templates").forEach {
            assertEquals("inherit",it.text("model_binding"))
            assertEquals(JsonNull,it["provider_override"]);assertEquals(JsonNull,it["model_override"])
            assertEquals(JsonNull,it["reasoning_override"]);assertTrue(it["tools"]!!.jsonArray.isEmpty())
        }
    }
    @Test fun allTeamMembersResolveToPinnedTemplates() {
        val c=catalog();val ids=c.rows("templates").map { it.text("template_source_id") }.toSet()
        c.rows("teams").forEach { row -> row["contract"]!!.jsonObject["bots"]!!.jsonArray.forEach { assertTrue(it.jsonPrimitive.content in ids) } }
    }
    @Test fun templateIdsAreUniqueAndSourceIsPinned() {
        val c=catalog();val templates=c.rows("templates")
        assertEquals(49,templates.map { it.text("key") }.toSet().size)
        assertEquals("4f3f28b4e6578cd227ff7f4b78ec91d15fd091b5",c.text("commit"))
        templates.forEach { assertEquals(c.text("commit"),it.text("commit"));assertEquals(64,it.text("source_sha256").length) }
    }
}
