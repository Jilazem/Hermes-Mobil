package com.hermes.mobile

import com.hermes.mobile.ui.MeMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MePhase4Test {
    @Test fun `ben listesi eski kontrol seridindeki her hedefi ve asistanlari tasir`() {
        val keys = MeMenu.items(0, "").map { it.key }
        // Eski çip şeridi: Ayarlar, Görevler, Telefon, Pano, Bildirimler, Takip, Web.
        // Alt çubuktan inen Asistanlar ve başka yoldan açılan Modüller, Sunucular da burada.
        val required = listOf(
            MeMenu.SETTINGS, MeMenu.TASKS, MeMenu.PHONE, MeMenu.PANEL, MeMenu.NOTIFICATIONS,
            MeMenu.FOLLOWING, MeMenu.WEB, MeMenu.BOTS, MeMenu.MODULES, MeMenu.SERVERS,
        )
        required.forEach { assertTrue("eksik hedef: $it", it in keys) }
        assertEquals("her satır bir kez", keys.size, keys.toSet().size)
    }

    @Test fun `bildirim rozeti yalniz bildirim satirinda ve negatif olmaz`() {
        val items = MeMenu.items(7, "Mac mini")
        assertEquals(7, items.first { it.key == MeMenu.NOTIFICATIONS }.badge)
        assertTrue(items.filter { it.key != MeMenu.NOTIFICATIONS }.all { it.badge == 0 })
        assertEquals(0, MeMenu.items(-3, "").first { it.key == MeMenu.NOTIFICATIONS }.badge)
        assertEquals("Mac mini", items.first { it.key == MeMenu.SERVERS }.subtitle)
    }

    @Test fun `alt ekran basligi satir adini kullanir`() {
        assertEquals("Botlar", MeMenu.titleOf(MeMenu.BOTS))
        assertEquals("", MeMenu.titleOf("yok"))
    }
}
