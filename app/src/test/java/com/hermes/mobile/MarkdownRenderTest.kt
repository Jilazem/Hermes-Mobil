package com.hermes.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.ComposeView
import com.hermes.mobile.ui.MarkdownText
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Yanıt parçaları gerçekten çizilebiliyor mu: tablo, dar/geniş hücre, dış görsel düğmesi. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkdownRenderTest {
    @Test fun `tables and external images are laid out without crashing`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val long = "çok uzun açıklama ".repeat(30)
        activity.setContent {
            MaterialTheme {
                MarkdownText("Özet\n\n| Parsel | Değer | Not |\n|---|---:|---|\n| **197/1** | 1.290.111 TL | $long |\n| x | | [bağ](https://example.com) |\n\n![resim](https://example.com/a.png)\n\nSon", onOpenLink = {})
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1080, 2400)
        shadowOf(Looper.getMainLooper()).idle()
        root.draw(Canvas(Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)))
        fun compose(v: View): ComposeView? = v as? ComposeView ?: (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { compose(g.getChildAt(it)) } }
        assertTrue(compose(root)!!.getChildAt(0).height > 200)
        controller.pause().stop().destroy()
    }
}
