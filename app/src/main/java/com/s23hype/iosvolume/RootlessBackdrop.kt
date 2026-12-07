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
    private val mixerVisible:()->Boolean,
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
    private var lastWindowId=-1
    private var lastBounds=Rect()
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
    fun pause(){running=false;generation++;main.removeCallbacks(tick)}
    fun stop(){pause();lastWindowId=-1;lastBounds.setEmpty();clear()}
    fun close(){stop();closed=true;worker.shutdownNow()}
    private fun next(){if(running && !closed){main.removeCallbacks(tick);main.postDelayed(tick,if(settings().batteryGlass || settings().extra(HudExtras.ECO))650L else 350L)}}
    private fun window():AccessibilityWindowInfo?=runCatching{
        service.windows.firstOrNull{it.type==AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive && it.displayId==android.view.Display.DEFAULT_DISPLAY}
    }.getOrNull()
    private fun capture(){
        if(closed || !running || !visible() || !RootlessOptions.capture(service)){stop();return}
        if(Build.VERSION.SDK_INT<34){stop();return}
        if(settings().exactLandscapeMode && !mixerVisible() && !settings().landscapeLiveBlur){clear();next();return}
        if(busy){next();return}
        val win=window()
        if(win==null){stop();if(visible() && RootlessOptions.capture(service)){running=true;next()};return}
        val id=win.id;val bounds=Rect();win.getBoundsInScreen(bounds)
        if(bounds.width()<=1 || bounds.height()<=1){stop();if(visible() && RootlessOptions.capture(service)){running=true;next()};return}
        if(lastWindowId!=id || lastBounds!=bounds){clear();lastWindowId=id;lastBounds.set(bounds)}
        val epoch=generation
        val radius=settings().blurRadiusDp.toFloat()*service.resources.displayMetrics.density
        busy=true
        try{
            service.takeScreenshotOfWindow(id,service.mainExecutor,object:AccessibilityService.TakeScreenshotCallback{
                override fun onFailure(errorCode:Int){
                    busy=false
                    // Secure/invalid window must never retain an old sample. Rate limiting is transient.
                    if(epoch==generation && errorCode!=AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)clear()
                    if(running)next()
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
                            val source=sharp!!
                            val bf=sqrt(120000.0/(source.width.toDouble()*source.height)).coerceAtMost(1.0)
                            val small=Bitmap.createScaledBitmap(source,(source.width*bf).toInt().coerceAtLeast(2),(source.height*bf).toInt().coerceAtLeast(2),true)
                            try{blurred=blur.apply(small,(radius*small.width/bounds.width()).coerceAtLeast(1f))}finally{if(small!==source)small.recycle()}
                        }catch(_:Exception){}finally{hardware.recycle()}
                        val a=sharp;val b=blurred
                        main.post{
                            busy=false
                            if(a!=null && b!=null && epoch==generation && running && visible() && RootlessOptions.capture(service) && window()?.id==id){
                                publish(a,b,bounds,a.width.toFloat()/bounds.width(),a.height.toFloat()/bounds.height())
                            }else{a?.recycle();b?.recycle();if(epoch==generation && running && window()?.id!=id)clear()}
                            if(running)next()
                        }
                    }}catch(_:Exception){hardware.recycle();busy=false;if(running)next()}
                }
            })
        }catch(_:Exception){busy=false;next()}
    }
}
