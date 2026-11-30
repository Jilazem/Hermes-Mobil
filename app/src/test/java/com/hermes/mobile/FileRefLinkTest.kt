package com.hermes.mobile

import com.hermes.mobile.ui.extractFileRefs
import org.junit.Assert.*
import org.junit.Test

class FileRefLinkTest {
    @Test fun aFileInsideAShareLinkOpensThroughTheLink() {
        val text = "İndir: https://host.example/dl/zFQQq8/Selcuk_Gorevden_Cekilme.udf?indir=1 hazır."
        val ref = extractFileRefs(text).single()
        assertEquals("Selcuk_Gorevden_Cekilme.udf", ref.name)
        assertEquals("https://host.example/dl/zFQQq8/Selcuk_Gorevden_Cekilme.udf?indir=1", ref.url)
    }

    @Test fun aPlainServerPathStaysAServerFile() {
        val refs = extractFileRefs("Rapor yazıldı: /Users/u/rapor/son.pdf ve `/tmp/x/kare.png`")
        assertEquals(listOf("/Users/u/rapor/son.pdf", "/tmp/x/kare.png"), refs.map { it.path })
        assertTrue(refs.all { it.url == null })
    }

    @Test fun relativePathsAreNotOffered() {
        assertTrue(extractFileRefs("Çıktılar kanit/blender/s12.png içinde").isEmpty())
    }

    @Test fun mediaLineStillYieldsTheFile() {
        assertEquals("/out/klip.pdf", extractFileRefs("MEDIA:/out/klip.pdf").single().path)
    }
}
