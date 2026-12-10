package com.s23hype.iosvolume
import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect

/** Capture-free lifecycle adapter. Keep the original HUD timing but never sample another app. */
internal class RootlessBackdrop(
    service:AccessibilityService,
    visible:()->Boolean,
    settings:()->VolumeSettings,
    mixerVisible:()->Boolean,
    publish:(Bitmap,Bitmap,Rect,Float,Float)->Unit,
    private val clear:()->Unit
){
    fun configure(){clear()}
    fun start(){}
    fun pause(){}
    fun stop(){clear()}
    fun close(){clear()}
}
