package com.hermes.mobile.data

import kotlin.math.abs

internal enum class WebPanelSwipe { OPEN_LEFT, OPEN_RIGHT, CLOSE_LEFT, CLOSE_RIGHT }

/** Ordinary scrolling and gestures starting in message/code content remain with the web page. */
internal class HermesWebSwipe(private val edge:Float,private val threshold:Float) {
    private var x=0f;private var y=0f;private var finished=true
    fun start(x:Float,y:Float){this.x=x;this.y=y;finished=false}
    fun cancel(){finished=true}
    fun move(nextX:Float,nextY:Float,width:Float,leftOpen:Boolean=false,rightOpen:Boolean=false):WebPanelSwipe? {
        if(finished)return null
        val dx=nextX-x;val dy=nextY-y
        if(abs(dy)>threshold*.6f && abs(dy)>abs(dx)){finished=true;return null}
        if(abs(dx)<threshold || abs(dy)>abs(dx)*.5f)return null
        val result=when {
            leftOpen && dx<0->WebPanelSwipe.CLOSE_LEFT
            rightOpen && dx>0->WebPanelSwipe.CLOSE_RIGHT
            !leftOpen && x<=edge && dx>0->WebPanelSwipe.OPEN_LEFT
            !rightOpen && x>=width-edge && dx<0->WebPanelSwipe.OPEN_RIGHT
            else->null
        }
        if(result!=null)finished=true
        return result
    }
}
