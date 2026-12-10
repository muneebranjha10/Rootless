package com.s23hype.iosvolume

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    private val gpu=WindowGpuBlur()
    @Volatile var status="Off"
        private set
    private var generation=0
    private var running=false
    private var busy=false
    private var requestSerial=0L
    private var callbackWatchdog:Runnable?=null
    private fun cancelWatchdog(){callbackWatchdog?.let{main.removeCallbacks(it)};callbackWatchdog=null}
    private val expiry=Runnable{if(running&&lastPublishedAt>0L&&SystemClock.uptimeMillis()-lastPublishedAt>=1000L){invalidateFrame();status="Frame expired · waiting for capture"}}
    private fun invalidateFrame(){main.removeCallbacks(expiry);lastPublishedAt=0L;averagePeriod=0.0;clear()}
    private var closed=false
    private var lastWindowId=-1
    private var lastBounds=Rect()
    private var lastRequestAt=0L
    private var lastPublishedAt=0L
    private var averagePeriod=0.0
    private var publishedCount=0
    private var pixelBudget=90000.0
    private fun resetMeter(){lastPublishedAt=0L;averagePeriod=0.0;publishedCount=0}
    private fun recordFrame(gpuUsed:Boolean,processingMs:Long){
        val now=SystemClock.uptimeMillis()
        if(lastPublishedAt>0){
            val dt=(now-lastPublishedAt).toDouble().coerceAtLeast(1.0)
            averagePeriod=if(averagePeriod==0.0)dt else averagePeriod*.7+dt*.3
        }
        lastPublishedAt=now;publishedCount++
        main.removeCallbacks(expiry);main.postDelayed(expiry,1000L)
        val fps=if(averagePeriod>0)String.format(java.util.Locale.US,"%.1f",1000.0/averagePeriod)else "measuring"
        status=(if(gpuUsed)"GPU" else "CPU")+" · "+fps+" real capture FPS · "+processingMs+" ms processing"
        android.util.Log.d("iOSVolumeBlur",status+" · frames "+publishedCount)
        pixelBudget=when{
            processingMs>100L->(pixelBudget*.8).coerceAtLeast(36000.0)
            processingMs<45L && publishedCount%8==0->(pixelBudget*1.1).coerceAtMost(90000.0)
            else->pixelBudget
        }
    }
    private val tick=Runnable{capture()}
    fun configure(){
        if(closed)return
        val info=service.serviceInfo ?: return
        val flag=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        val flags=if(RootlessOptions.capture(service))info.flags or flag else info.flags and flag.inv()
        if(flags!=info.flags){info.flags=flags;runCatching{service.serviceInfo=info}}
        if(!RootlessOptions.capture(service)){stop();status="Off"}
    }
    fun start(){
        if(closed || running || !RootlessOptions.capture(service) || !visible())return
        running=true;generation++;resetMeter();main.post(tick)
    }
    fun pause(){running=false;generation++;main.removeCallbacks(tick);main.removeCallbacks(expiry)}
    fun windowChanged(){
        // Overlay/IME events do not necessarily mean the underlying app changed.
        // Do not invalidate an in-flight initial capture before a source is known.
        if(lastWindowId<0)return
        val candidate=window()
        val bounds=Rect()
        candidate?.getBoundsInScreen(bounds)
        if(candidate?.id!=lastWindowId||bounds!=lastBounds){
            generation++;lastWindowId=-1;lastBounds.setEmpty();invalidateFrame()
        }
    }
    fun stop(){
        val hadSource=running||lastWindowId>=0
        pause();lastWindowId=-1;lastBounds.setEmpty();invalidateFrame()
        if(hadSource&&!closed)runCatching{worker.execute{gpu.release()}}
    }
    fun close(){stop();closed=true;cancelWatchdog();requestSerial++;busy=false;runCatching{worker.execute{gpu.release()}};worker.shutdown()}
    private fun next(){if(running && !closed){main.removeCallbacks(tick);val interval=if(settings().batteryGlass || settings().extra(HudExtras.ECO))650L else 340L;main.postDelayed(tick,(interval-(SystemClock.uptimeMillis()-lastRequestAt)).coerceAtLeast(16L))}}
    private fun window():AccessibilityWindowInfo?=runCatching{
        val windows=service.windows.filter{it.displayId==android.view.Display.DEFAULT_DISPLAY}
        val apps=windows.filter{it.type==AccessibilityWindowInfo.TYPE_APPLICATION}
        val active=windows.firstOrNull{it.isActive}
        // Never sample behind a different active system window or system dialog.
        if(active!=null&&active.type!=AccessibilityWindowInfo.TYPE_APPLICATION&&
            active.type!=AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY&&
            active.type!=AccessibilityWindowInfo.TYPE_INPUT_METHOD)return@runCatching null
        val top=apps.maxByOrNull{it.layer}
        apps.firstOrNull{it.isActive} ?: apps.firstOrNull{it.isFocused&&it.id==top?.id} ?: top?.takeIf{active!=null || it.id==lastWindowId}
    }.getOrNull()
    private fun capture(){
        if(closed || !running || !visible() || !RootlessOptions.capture(service)){stop();return}
        if(Build.VERSION.SDK_INT<34){stop();return}
        if(settings().exactLandscapeMode && !mixerVisible() && !settings().landscapeLiveBlur){clear();next();return}
        if(busy){main.removeCallbacks(tick);main.postDelayed(tick,80L);return}
        val wait=340L-(SystemClock.uptimeMillis()-lastRequestAt)
        if(wait>0){main.postDelayed(tick,wait);return}
        val win=window()
        if(win==null){status="No eligible app window";stop();if(visible() && RootlessOptions.capture(service)){running=true;next()};return}
        val id=win.id;val bounds=Rect();win.getBoundsInScreen(bounds)
        if(bounds.width()<=1 || bounds.height()<=1){stop();if(visible() && RootlessOptions.capture(service)){running=true;next()};return}
        if(lastWindowId!=id || lastBounds!=bounds){invalidateFrame();lastWindowId=id;lastBounds.set(bounds)}
        val epoch=generation
        val budget=pixelBudget
        val radius=RootlessOptions.blurRadius(service).coerceAtMost(DeviceProfile.maxBlur(service)).toFloat()*service.resources.displayMetrics.density
        busy=true;lastRequestAt=SystemClock.uptimeMillis()
        val serial=++requestSerial
        cancelWatchdog()
        callbackWatchdog=Runnable{
            if(serial==requestSerial&&busy){
                requestSerial++;busy=false;invalidateFrame();status="Capture timed out · retrying";if(running)next()
            }
        }.also{main.postDelayed(it,1200L)}
        try{
            service.takeScreenshotOfWindow(id,service.mainExecutor,object:AccessibilityService.TakeScreenshotCallback{
                override fun onFailure(errorCode:Int){
                    if(serial!=requestSerial||closed)return
                    cancelWatchdog();busy=false;status="Window capture unavailable (code "+errorCode+")"
                    // Secure/invalid window must never retain an old sample. Rate limiting is transient.
                    if(epoch==generation && errorCode!=AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT){
                        // Internal capture errors may be transient; retain only a recent frame
                        // of the same eligible window. Secure/invalid/permission errors clear immediately.
                        val candidate=window();val currentBounds=Rect();candidate?.getBoundsInScreen(currentBounds)
                        val recent=lastPublishedAt>0L&&SystemClock.uptimeMillis()-lastPublishedAt<=700L
                        if(errorCode!=AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR||candidate?.id!=id||currentBounds!=bounds||!recent)invalidateFrame()
                    }
                    if(epoch==generation && lastPublishedAt>0L && SystemClock.uptimeMillis()-lastPublishedAt>1000L)invalidateFrame()
                    if(running)next()
                }
                override fun onSuccess(result:AccessibilityService.ScreenshotResult){
                    val buffer=result.hardwareBuffer
                    if(serial!=requestSerial||closed){buffer.close();return}
                    cancelWatchdog()
                    val hardware=try{Bitmap.wrapHardwareBuffer(buffer,result.colorSpace)}catch(_:Exception){null}finally{buffer.close()}
                    if(hardware==null || closed || epoch!=generation || !visible()){
                        hardware?.recycle();busy=false;if(running)next();return
                    }
                    try{worker.execute{
                        val processingStart=SystemClock.uptimeMillis()
                        var blurred:Bitmap?=null
                        var usedGpu=false
                        try{
                            val bf=sqrt(budget/(hardware.width.toDouble()*hardware.height)).coerceAtMost(1.0)
                            val small=Bitmap.createScaledBitmap(hardware,(hardware.width*bf).toInt().coerceAtLeast(2),(hardware.height*bf).toInt().coerceAtLeast(2),true)
                            try{
                                val r=(radius*small.width/bounds.width()).coerceAtLeast(1f)
                                blurred=gpu.blur(small,r)
                                usedGpu=blurred!=null
                                if(blurred==null)blurred=blur.apply(small,r)
                            }finally{if(small!==hardware)small.recycle()}
                        }catch(_:Exception){}
                        finally{hardware.recycle()}
                        val result=blurred
                        val processingMs=SystemClock.uptimeMillis()-processingStart
                        main.post{
                            busy=false
                            val selected=window()
                            val selectedBounds=Rect();selected?.getBoundsInScreen(selectedBounds)
                            if(result!=null&&serial==requestSerial&&epoch==generation&&running&&visible()&&RootlessOptions.capture(service)&&selected?.id==id&&selectedBounds==bounds){
                                recordFrame(usedGpu,processingMs)
                                publish(result,result,bounds,result.width.toFloat()/bounds.width(),result.height.toFloat()/bounds.height())
                            }else{
                                result?.recycle()
                                if(epoch==generation&&running){
                                    // Preserve a recent, valid blurred frame only for a processing
                                    // failure on the same window; never across a window or secure error.
                                    val sameWindow=selected?.id==id&&selectedBounds==bounds
                                    if(!sameWindow||lastPublishedAt==0L||SystemClock.uptimeMillis()-lastPublishedAt>700L)invalidateFrame()
                                    status="Waiting for a valid window frame"
                                }
                            }
                            if(running)next()
                        }
                    }}catch(_:Exception){hardware.recycle();busy=false;if(running)next()}
                }
            })
        }catch(_:Exception){cancelWatchdog();busy=false;invalidateFrame();status="Window capture unavailable; re-enable Accessibility if needed";next()}
    }
}
