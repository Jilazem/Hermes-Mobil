package com.hermes.mobile

import com.hermes.mobile.data.*
import org.junit.Assert.*
import org.junit.Test

class HermesWebSwipeTest {
    @Test fun edgePullOpensEachPanelOnce(){
        val g=HermesWebSwipe(24f,72f)
        g.start(10f,120f);assertEquals(WebPanelSwipe.OPEN_LEFT,g.move(100f,128f,360f));assertNull(g.move(180f,130f,360f))
        g.start(350f,120f);assertEquals(WebPanelSwipe.OPEN_RIGHT,g.move(250f,120f,360f))
    }
    @Test fun codeScrollingAndSmallMovementAreNotClaimed(){
        val g=HermesWebSwipe(24f,72f)
        g.start(120f,120f);assertNull(g.move(230f,122f,360f))
        g.start(10f,120f);assertNull(g.move(50f,122f,360f))
    }
    @Test fun verticalScrollAndCancelledMultitouchNeverOpenPanel(){
        val g=HermesWebSwipe(24f,72f)
        g.start(10f,120f);assertNull(g.move(20f,200f,360f));assertNull(g.move(120f,200f,360f))
        g.start(10f,120f);g.cancel();assertNull(g.move(120f,120f,360f))
    }
    @Test fun reverseSwipeClosesOnlyAnActuallyOpenPanel(){
        val g=HermesWebSwipe(24f,72f)
        g.start(200f,120f);assertEquals(WebPanelSwipe.CLOSE_LEFT,g.move(90f,120f,360f,leftOpen=true))
        g.start(120f,120f);assertEquals(WebPanelSwipe.CLOSE_RIGHT,g.move(230f,120f,360f,rightOpen=true))
    }
}
