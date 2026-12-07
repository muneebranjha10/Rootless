package com.s23hype.iosvolume

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors
import kotlin.math.sqrt

/** Explicit opt-in; samples the application window only, never the display or node tree. */
internal class RootlessBackdrop(
    private val service:AccessibilityService,
    private val visible:()->Boolean,
    private val settings:()->VolumeSettings,
    private val publish:(Bitmap,Bitmap,Rect,Float,Float)->Unit,
    private val clear:()->Unit
){
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val blur=MixerBackdropBlur()
    private var generation=0
    private var running=false
    private var busy=false
    private var closed=false
    private val tick=Runnable{capture()}
    fun configure(){
        if(closed)return
        val info=service.serviceInfo ?: return
        val flag=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        val flags=if(RootlessOptions.capture(service))info.flags or flag else info.flags and flag.inv()
        if(flags!=info.flags){info.flags=flags;runCatching{service.serviceInfo=info}}
        if(!RootlessOptions.capture(service))stop()
    }
    fun start(){
        if(closed || running || !RootlessOptions.capture(service) || !visible())return
        running=true;generation++;main.post(tick)
    }
    fun stop(){
        running=false;generation++;main.removeCallbacks(tick);clear()
    }
    fun close(){stop();closed=true;worker.shutdownNow()}
    private fun next(){if(running && !closed)main.postDelayed(tick,400L)}
    private fun window():AccessibilityWindowInfo?=runCatching{
        service.windows.firstOrNull{it.type==AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive && it.displayId==android.view.Display.DEFAULT_DISPLAY}
    }.getOrNull()
    private fun capture(){
        if(closed || !running || !visible() || !RootlessOptions.capture(service)){stop();return}
        if(Build.VERSION.SDK_INT<34){stop();return}
        if(busy){next();return}
        val win=window()
        if(win==null){clear();next();return}
        val id=win.id;val bounds=Rect();win.getBoundsInScreen(bounds)
        if(bounds.width()<=1 || bounds.height()<=1){clear();next();return}
        val epoch=generation
        val radius=settings().blurRadiusDp.toFloat()*service.resources.displayMetrics.density
        busy=true
        try{
            service.takeScreenshotOfWindow(id,service.mainExecutor,object:AccessibilityService.TakeScreenshotCallback{
                override fun onFailure(errorCode:Int){
                    busy=false;if(epoch==generation){clear();next()}else if(running)next()
                }
                override fun onSuccess(result:AccessibilityService.ScreenshotResult){
                    val buffer=result.hardwareBuffer
                    val hardware=try{Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)}finally{buffer.close()}
                    if(hardware==null || closed || epoch!=generation || !visible()){
                        hardware?.recycle();busy=false;if(running)next();return
                    }
                    try{worker.execute{
                        var sharp:Bitmap?=null
                        var blurred:Bitmap?=null
                        try{
                            val factor=sqrt(900000.0/(hardware.width.toDouble()*hardware.height)).coerceAtMost(1.0)
                            val sw=(hardware.width*factor).toInt().coerceAtLeast(2)
                            val sh=(hardware.height*factor).toInt().coerceAtLeast(2)
                            val copy=hardware.copy(Bitmap.Config.ARGB_8888,false) ?: error("No bitmap")
                            sharp=if(copy.width==sw && copy.height==sh)copy else Bitmap.createScaledBitmap(copy,sw,sh,true).also{if(it!==copy)copy.recycle()}
                            blurred=blur.apply(sharp!!,(radius*sw/bounds.width()).coerceAtLeast(1f))
                        }catch(_:Exception){}finally{hardware.recycle()}
                        val a=sharp;val b=blurred
                        main.post{
                            busy=false
                            if(a!=null && b!=null && epoch==generation && running && visible() && RootlessOptions.capture(service) && window()?.id==id){
                                publish(a,b,bounds,a.width.toFloat()/bounds.width(),a.height.toFloat()/bounds.height())
                            }else{a?.recycle();b?.recycle();if(epoch==generation)clear()}
                            if(running)next()
                        }
                    }}catch(_:Exception){hardware.recycle();busy=false;if(running)next()}
                }
            })
        }catch(_:Exception){busy=false;clear();next()}
    }
}
