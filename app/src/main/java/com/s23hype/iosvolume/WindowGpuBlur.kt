package com.s23hype.iosvolume

import android.graphics.*
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader

/**
 * Adapted from GlassLayer 1.4.0, BackdropBlur.kt, by drdisagree.
 * Source archive revision bd2e7ceeace2ecf05703bf847901eecbf8b96ff5.
 * GPL-3.0; see repository LICENSE. Only the public Android GPU blur stage
 * is adapted, not the privileged display capture or Xposed hooks.
 * Called on one worker, never on the UI thread.
 */
internal class WindowGpuBlur {
    private val node=RenderNode("RootlessWindowBlur")
    private var renderer:HardwareRenderer?=null
    private var reader:ImageReader?=null
    private var w=0
    private var h=0
    private var radius=Float.NaN
    fun blur(source:Bitmap,r:Float):Bitmap?{
        if(source.isRecycled||r<=0f)return null
        return try{
            ensure(source.width,source.height)
            val canvas=node.beginRecording(w,h)
            try{canvas.drawBitmap(source,0f,0f,null)}finally{node.endRecording()}
            if(radius!=r){node.setRenderEffect(RenderEffect.createBlurEffect(r,r,Shader.TileMode.CLAMP));radius=r}
            val active=renderer?:return null
            // Drop an unconsumed image from the preceding render before drawing.
            reader?.acquireLatestImage()?.close()
            active.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            val image=reader?.acquireLatestImage()?:return null
            // Own a stable, small frame before the ImageReader buffer can be reused.
            // A GPU-to-CPU copy at the reduced resolution prevents flicker and stale texture reads.
            try{
                val buffer=image.hardwareBuffer?:return null
                val bitmap=try{Bitmap.wrapHardwareBuffer(buffer,ColorSpace.get(ColorSpace.Named.SRGB))}finally{buffer.close()}
                    ?:return null
                try{bitmap.copy(Bitmap.Config.ARGB_8888,false)}finally{bitmap.recycle()}
            }finally{image.close()}
        }catch(e:Exception){release();null}
    }
    private fun ensure(width:Int,height:Int){
        if(renderer!=null&&w==width&&h==height)return
        release()
        val ir=ImageReader.newInstance(width,height,PixelFormat.RGBA_8888,5,
            HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
        reader=ir
        node.setPosition(0,0,width,height)
        renderer=HardwareRenderer().apply{setSurface(ir.surface);setContentRoot(node);isOpaque=false}
        w=width;h=height
    }
    fun release(){
        runCatching{renderer?.destroy()};renderer=null
        runCatching{reader?.close()};reader=null
        runCatching{node.discardDisplayList()};w=0;h=0;radius=Float.NaN
    }
}
