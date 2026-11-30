package com.hermes.mobile

import com.hermes.mobile.data.clarifyAnswer
import com.hermes.mobile.data.clarifyRespondParams
import com.hermes.mobile.data.parseClarifyPrompt
import com.hermes.mobile.ui.htmlNeedsScript
import com.hermes.mobile.ui.mobileHtmlDocument
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class ClarifyAndHtmlPreviewTest {
    private fun payload(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun gatewayClarifyPayloadBecomesACard() {
        val p = parseClarifyPrompt(payload("""{"kind":"clarify","prompt_id":"c-1","execution_generation":3,
            "question":"Hangi rapor?","choices":["Taslak","Son", "Son", " "],"multi_select":false,"timeout_s":90}"""))!!
        assertEquals("c-1", p.promptId); assertEquals(3L, p.generation)
        assertEquals(listOf("Taslak", "Son"), p.choices)
        assertFalse(p.multiSelect); assertEquals(90L, p.timeoutS)
    }

    @Test fun unanswerablePayloadKeepsTheOldNotice() {
        assertNull(parseClarifyPrompt(null))
        assertNull(parseClarifyPrompt(payload("""{"question":"x"}""")))
        assertNull(parseClarifyPrompt(payload("""{"prompt_id":"c","question":"x"}""")))
    }

    @Test fun singleChoiceAnswerIsTheLabelOrTypedText() {
        val p = parseClarifyPrompt(payload("""{"prompt_id":"c","execution_generation":1,"question":"q","choices":["A","B"]}"""))!!
        assertNull(clarifyAnswer(p, emptySet(), ""))
        assertEquals("B", clarifyAnswer(p, setOf("B"), ""))
        assertEquals("kendi cevabım", clarifyAnswer(p, emptySet(), "  kendi cevabım "))
    }

    @Test fun multiChoiceJoinsInOnScreenOrderLikeTheGatewayAgent() {
        val p = parseClarifyPrompt(payload("""{"prompt_id":"c","execution_generation":1,"question":"q",
            "choices":["Kırmızı","Yeşil","Mavi"],"multi_select":true}"""))!!
        assertEquals("Kırmızı, Mavi", clarifyAnswer(p, setOf("Mavi", "Kırmızı"), ""))
        assertEquals("Yeşil, mor", clarifyAnswer(p, setOf("Yeşil"), "mor"))
    }

    @Test fun respondParamsMatchTheCanonicalContract() {
        val p = parseClarifyPrompt(payload("""{"prompt_id":"c-9","execution_generation":7,"question":"q"}"""))!!
        val params: JsonObject = clarifyRespondParams("sess", p, "evet")
        assertEquals(setOf("session_id", "execution_generation", "prompt_id", "answer"), params.keys)
        assertEquals("7", params["execution_generation"]!!.jsonPrimitive.content)
    }

    @Test fun scriptDetectionDecidesWhetherInteractiveModeIsOffered() {
        assertTrue(htmlNeedsScript("<p>x</p><script>1</script>"))
        assertTrue(htmlNeedsScript("<button onclick=\"go()\">x</button>"))
        assertFalse(htmlNeedsScript("<h1>Rapor</h1><p>online sonuç</p>"))
    }

    @Test fun mobileDocumentPreventsHorizontalOverflow() {
        val withHead = mobileHtmlDocument("<html><head><title>t</title></head><body>x</body></html>")
        assertTrue(withHead.indexOf("viewport") in 0 until withHead.indexOf("<title>"))
        assertTrue(withHead.contains("overflow-x:hidden"))
        assertTrue(mobileHtmlDocument("<p>no head</p>").startsWith("<meta name=\"viewport\""))
    }

    @Test fun styleNeverLandsInsideHeaderOrBeforeDoctype() {
        val header = mobileHtmlDocument("<body><header>Başlık</header></body>")
        assertTrue(header.startsWith("<meta name=\"viewport\""))
        assertTrue(header.contains("<header>Başlık</header>"))
        val doctype = mobileHtmlDocument("<!DOCTYPE html><body>x</body>")
        assertTrue(doctype.startsWith("<!DOCTYPE html><meta"))
    }
}
