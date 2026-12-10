package com.s23hype.iosvolume

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

/** Explicit, revocable single-app screen sharing. Never writes or transmits pixels. */
class LiveBlurCaptureService:Service(){
    companion object{
        const val START="com.s23hype.iosvolume.BLUR_START"
        const val STOP="com.s23hype.iosvolume.BLUR_STOP"
        const val RESULT="result"
        const val DATA="data"
        @Volatile private var instance:LiveBlurCaptureService?=null
        @Volatile internal var status="Not connected"
            private set
        internal fun running()=instance!=null
        internal fun stop(c:Context){c.stopService(Intent(c,LiveBlurCaptureService::class.java))}
    }
    private val main=Handler(Looper.getMainLooper())
    private var thread:HandlerThread?=null
    private var worker:Handler?=null
    private var projection:MediaProjection?=null
    private var display:VirtualDisplay?=null
    private var reader:ImageReader?=null
    private val filter=MixerBackdropBlur()
    private var screenW=0;private var screenH=0
    private var imageW=0;private var imageH=0
    @Volatile private var contentW=0
    @Volatile private var contentH=0
    @Volatile private var contentVisible=false
    @Volatile private var closed=false
    private var lastFrame=0L
    private val pending=AtomicBoolean(false)
    private val callback=object:MediaProjection.Callback(){
        override fun onStop(){stopSelf()}
        override fun onCapturedContentResize(width:Int,height:Int){
            contentW=width;contentH=height
            // Full-display sharing includes our overlay and can create feedback.
            // Reject indistinguishable full-display-sized sources conservatively.
            if(width>=screenW && height>=screenH){
                contentVisible=false;status="Choose one app, not the entire screen";stopSelf()
            }else if(width<screenW*.90f || height<screenH*.78f || width>screenW || height>screenH){
                contentVisible=false;status="Use a full-screen app in the same orientation";stopSelf()
            }else status="Selected app ready · show volume HUD"
        }
        override fun onCapturedContentVisibilityChanged(isVisible:Boolean){
            contentVisible=isVisible
            if(!isVisible)VolumeHudService.clearProjectedBlur()
        }
    }
    private val screenOff=object:BroadcastReceiver(){override fun onReceive(c:Context?,i:Intent?){stopSelf()}}
    override fun onBind(i:Intent?)=null
    override fun onCreate(){
        super.onCreate()
        registerReceiver(screenOff,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==STOP){stopSelf();return START_NOT_STICKY}
        if(intent?.action!=START || Build.VERSION.SDK_INT<34 || projection!=null){if(projection==null)stopSelf();return START_NOT_STICKY}
        val data=intent.getParcelableExtra(DATA,Intent::class.java)
        if(data==null){stopSelf();return START_NOT_STICKY}
        try{
            val nm=requireNotNull(getSystemService(NotificationManager::class.java))
            nm.createNotificationChannel(NotificationChannel("live_blur","Live blur screen sharing",NotificationManager.IMPORTANCE_LOW))
            val stop=PendingIntent.getService(this,51,Intent(this,LiveBlurCaptureService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification=Notification.Builder(this,"live_blur").setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("iOSVolume live blur").setContentText("Selected app sharing · tap Stop to end")
                .setOngoing(true).addAction(Notification.Action.Builder(null,"Stop",stop).build()).build()
            startForeground(502,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val bounds=requireNotNull(getSystemService(WindowManager::class.java)).maximumWindowMetrics.bounds
            screenW=bounds.width();screenH=bounds.height()
            val ratio=(240f/min(screenW,screenH)).coerceAtMost(1f)
            imageW=(screenW*ratio).roundToInt().coerceAtLeast(2)
            imageH=(screenH*ratio).roundToInt().coerceAtLeast(2)
            thread=HandlerThread("LiveBlurPixels").apply{start()}
            worker=Handler(thread!!.looper)
            val mp=requireNotNull(getSystemService(MediaProjectionManager::class.java)).getMediaProjection(intent.getIntExtra(RESULT,Activity.RESULT_CANCELED),data)
                ?: error("Screen sharing unavailable")
            projection=mp;mp.registerCallback(callback,main)
            val ir=ImageReader.newInstance(imageW,imageH,PixelFormat.RGBA_8888,3)
            reader=ir
            ir.setOnImageAvailableListener({source->readFrame(source)},worker)
            instance=this;status="Waiting for selected app"
            display=mp.createVirtualDisplay("iOSVolume live blur",imageW,imageH,resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,ir.surface,null,worker)
        }catch(e:Exception){android.util.Log.w("iOSVolumeBlur","Screen sharing startup failed",e);status="Screen sharing unavailable";stopSelf()}
        return START_NOT_STICKY
    }
    private fun readFrame(source:ImageReader){
        if(closed)return
        val frame=runCatching{source.acquireLatestImage()}.getOrNull()?:return
        frame.use{
            val now=SystemClock.uptimeMillis()
            val cw=contentW;val ch=contentH
            if(closed||!contentVisible||cw<=0||ch<=0||!VolumeHudService.wantsProjectedBlur()||now-lastFrame<42L||!pending.compareAndSet(false,true))return
            lastFrame=now
            try{
                val plane=it.planes[0]
                val rowBytes=imageW*4
                require(plane.pixelStride==4 && plane.rowStride>=rowBytes)
                val packed=java.nio.ByteBuffer.allocate(rowBytes*imageH)
                val input=plane.buffer.duplicate()
                val row=ByteArray(rowBytes)
                for(y in 0 until imageH){input.position(y*plane.rowStride);input.get(row);packed.put(row)}
                packed.flip()
                val raw=Bitmap.createBitmap(imageW,imageH,Bitmap.Config.ARGB_8888)
                try{
                    raw.copyPixelsFromBuffer(packed)
                    val fit=min(imageW.toFloat()/cw,imageH.toFloat()/ch)
                    val w=(cw*fit).roundToInt().coerceIn(2,imageW)
                    val h=(ch*fit).roundToInt().coerceIn(2,imageH)
                    val cropped=Bitmap.createBitmap(raw,(imageW-w)/2,(imageH-h)/2,w,h)
                    try{
                        // Keep only the blurred pixels. No raw frame is published or stored.
                        val radius=RootlessOptions.blurRadius(this)*resources.displayMetrics.density*fit
                        val blurred=filter.apply(cropped,radius)
                        val left=(screenW-cw)/2;val top=(screenH-ch)/2
                        val rect=Rect(left,top,left+cw,top+ch)
                        main.post{
                            try{
                                if(!closed&&contentVisible&&VolumeHudService.wantsProjectedBlur()){
                                    VolumeHudService.publishProjectedBlur(blurred,rect)
                                    status="Live app blur · rendering frames"
                                }else blurred.recycle()
                            }finally{pending.set(false)}
                        }
                    }finally{if(cropped!==raw)cropped.recycle()}
                }finally{raw.recycle()}
            }catch(e:Exception){pending.set(false);android.util.Log.w("iOSVolumeBlur","Frame unavailable",e)}
        }
    }
    override fun onDestroy(){
        closed=true;contentVisible=false;instance=null
        VolumeHudService.clearProjectedBlur()
        runCatching{unregisterReceiver(screenOff)}
        runCatching{display?.release()};display=null
        runCatching{reader?.setOnImageAvailableListener(null,null);reader?.close()};reader=null
        runCatching{projection?.unregisterCallback(callback);projection?.stop()};projection=null
        thread?.quitSafely();thread=null;worker=null
        if(status.startsWith("Live")||status.startsWith("Selected")||status.startsWith("Waiting"))status="Not connected"
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
