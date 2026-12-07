package com.s23hype.iosvolume
import android.view.View
import android.view.MotionEvent
import android.graphics.*
import android.media.AudioManager
// No privileged per-app audio access in rootless builds.
internal class AppVolumePage(host:View,audio:AudioManager,activity:()->Unit,right:Boolean) {
    var horizontalLayout=false
    var drawOpticalTrack:((Canvas,Paint,RectF,Float,Int,Int)->Boolean)?=null
    fun configure(on:Boolean,packages:Set<String>,style:Int,theme:Int){}
    fun setPalette(settings:VolumeSettings){}
    fun show(on:Boolean){}
    fun refresh(){}
    fun draw(c:Canvas,box:RectF,alpha:Float){}
    fun touch(e:MotionEvent){}
    fun dispose(){}
}
