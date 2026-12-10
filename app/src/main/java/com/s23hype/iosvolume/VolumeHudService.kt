package com.s23hype.iosvolume

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class VolumeHudService : AccessibilityService() {

    companion object {
        private const val TAG = "iOSVolumeA11y"
        private const val FG_NOTIFICATION_ID = 1
        private const val FG_CHANNEL_ID = "hud_alive"
        private const val EXIT_MAX_MS = 900L
        private const val KEY_REPEAT_INITIAL_DELAY_MS = 350L
        private const val KEY_REPEAT_INTERVAL_MS = 100L
        private const val KEY_REPEAT_MAX_MS = 5000L
        private const val MAX_DRAG_REPOSTS = 8
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION"
        private const val EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        private const val EXTRA_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"

        @Volatile private var activeService:VolumeHudService?=null
        fun isConnected():Boolean=activeService!=null
        fun nativeBlurRequestedNow():Boolean=activeService?.nativeBlurActive==true
        fun windowBlurStatus():String=activeService?.backdrop?.status?:"Accessibility disconnected"
        fun testHud(onResult:((Boolean)->Unit)?=null):Boolean {
            val svc=activeService ?: return false
            svc.main.post{
                val ok=runCatching{
                    if(activeService!==svc)false
                    else if(svc.shown){svc.syncNativeBlur();svc.scheduleDismiss();svc.container?.visibility==View.VISIBLE}
                    else {svc.show(null);svc.shown && svc.container?.visibility==View.VISIBLE}
                }.getOrDefault(false)
                onResult?.invoke(ok)
            }
            return true
        }
        fun isEnabled(c: Context): Boolean {
            val enabled = Settings.Secure.getString(
                c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            return enabled.split(":").any {
                it == "${c.packageName}/.VolumeHudService" ||
                    it == "${c.packageName}/com.s23hype.iosvolume.VolumeHudService"
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val dragApplyThread = HandlerThread("VolumeApply").apply { start() }
    private val dragApplyHandler = Handler(dragApplyThread.looper)
    @Volatile private var dragTargetFraction = -1f
    @Volatile private var dragTargetStream = -1
    private val dragApplyScheduled = AtomicBoolean(false)
    private val dragApplyRunnable = Runnable { runDragApply() }
    @Volatile private var dragActive = false
    @Volatile private var dragApplyActive = false
    @Volatile private var dragReposts = 0
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }

    private var settings = VolumeSettings().rootlessLite()
    private var appliedSettings: VolumeSettings? = null
    @Volatile private var nativeBlurActive=false
    private val blurAvailability=java.util.function.Consumer<Boolean>{main.post{if(activeService===this)syncNativeBlur()}}
    private fun renderSettings():VolumeSettings{
        // Renderer-only timing profile; saved settings and original spring equations stay intact.
        val tuned=settings.copy(customMotion=true,fillSpeed=140,shrinkSpeed=135,expandSpeed=120,
            stretchSpeed=135,openSpeed=115,closeSpeed=130)
        return if(nativeBlurActive)tuned.copy(theme=0,volumeTheme=0,mixerTheme=0)else tuned
    }
    private fun syncNativeBlur(){
        runCatching{applyNativeBlur()}.onFailure{error->
            Log.w(TAG,"Native blur disabled after window error",error)
            nativeBlurActive=false
            runCatching{RootlessOptions.set(this,"nativeBlur",false)}
            params?.let{lp->runCatching{lp.flags=lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv();lp.blurBehindRadius=0;container?.let{wm.updateViewLayout(it,lp)}}}
            runCatching{capsule?.setStyle(renderSettings());mixer?.setAppSettings(renderSettings())}
        }
    }
    private fun applyNativeBlur(){
        val lp=params ?: return
        val root=container ?: return
        val requested=(shown || closing) && !isLocked() && !RootlessOptions.capture(this) && RootlessOptions.nativeBlur(this) &&
            runCatching{wm.isCrossWindowBlurEnabled}.getOrDefault(false)
        val radius=if(requested)dp(RootlessOptions.blurRadius(this).coerceAtMost(DeviceProfile.maxBlur(this)).toFloat()) else 0
        val flag=WindowManager.LayoutParams.FLAG_BLUR_BEHIND
        val desired=if(requested)lp.flags or flag else lp.flags and flag.inv()
        var active=requested
        if(lp.flags!=desired || lp.blurBehindRadius!=radius){
            lp.flags=desired;lp.blurBehindRadius=radius
            if(runCatching{wm.updateViewLayout(root,lp)}.isFailure){
                active=false;lp.flags=lp.flags and flag.inv();lp.blurBehindRadius=0
                runCatching{wm.updateViewLayout(root,lp)}
            }
        }
        if(nativeBlurActive!=active){
            nativeBlurActive=active
            capsule?.setStyle(renderSettings())
            mixer?.setAppSettings(renderSettings())
            Log.i(TAG,"Native blur requested/available: "+active)
        }
    }
    private var container: FrameLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var capsule: CapsuleView? = null
    private var mixer: GlassMixerView? = null
    private var shown = false
    private var mixerClosing=false
    private val mixerReturnSlot=android.graphics.Rect()
    private var layoutGeneration=0
    private var requestedHz=0f
    private fun refreshPreference():Float=runCatching{
        val display=wm.defaultDisplay;val mode=display.mode
        display.supportedModes.filter{it.physicalWidth==mode.physicalWidth && it.physicalHeight==mode.physicalHeight && it.refreshRate<=121f}.maxOfOrNull{it.refreshRate} ?: display.refreshRate
    }.getOrDefault(0f)
    private fun awaitLayout(root:FrameLayout, target:android.graphics.Rect, ready:()->Boolean, done:()->Unit){
        val token=++layoutGeneration
        val started=SystemClock.uptimeMillis()
        val listener=object:android.view.ViewTreeObserver.OnPreDrawListener{
            override fun onPreDraw():Boolean{
                if(token!=layoutGeneration || root!==container){if(root.viewTreeObserver.isAlive)root.viewTreeObserver.removeOnPreDrawListener(this);return true}
                val xy=IntArray(2);root.getLocationOnScreen(xy)
                val laidOut=root.width==target.width() && root.height==target.height() && kotlin.math.abs(xy[0]-target.left)<=dp(5f) && kotlin.math.abs(xy[1]-target.top)<=dp(5f) && ready()
                if(!laidOut && SystemClock.uptimeMillis()-started<450L){root.postInvalidateOnAnimation();return false}
                if(root.viewTreeObserver.isAlive)root.viewTreeObserver.removeOnPreDrawListener(this)
                if(laidOut){layoutGeneration++;done()} else main.post{if(token==layoutGeneration)resetOverlayState()}
                return laidOut
            }
        }
        root.viewTreeObserver.addOnPreDrawListener(listener);root.requestLayout();root.postInvalidateOnAnimation()
        main.postDelayed({if(token==layoutGeneration && root===container){if(root.viewTreeObserver.isAlive)root.viewTreeObserver.removeOnPreDrawListener(listener);resetOverlayState()}},650L)
    }
    private var closing=false
    private var exitStarted=0L
    private var lastSharp:android.graphics.Bitmap?=null
    private var lastBlur:android.graphics.Bitmap?=null
    private var lastCrop=android.graphics.Rect()
    private var lastSx=1f
    private var lastSy=1f
    private val backdrop by lazy { RootlessBackdrop(this, { shown && !isLocked() }, { settings }, { mixer!=null },
        { sharp,blur,rect,sx,sy ->
            if(shown && !isLocked()){lastSharp=sharp;lastBlur=blur;lastCrop.set(rect);lastSx=sx;lastSy=sy;capsule?.setBackdrop(blur,rect,sx,sy,sharp);mixer?.setBackdrop(sharp,rect,sx,sy,blur)}
        }, {lastSharp=null;lastBlur=null;capsule?.clearBackdrop();mixer?.clearBackdrop()}) }
    private fun readDisplaySettings():VolumeSettings {
        val size=screenSize()
        return VolumeSettings.read(this).rootlessLite().forDisplay(size.x>size.y)
    }
    private var overlayReady = false
    @Volatile private var stream = AudioManager.STREAM_MUSIC
    @Volatile private var maxVolume = 15
    @Volatile private var minVolume = 0
    private var lastObserved = -1
    private data class AudioSnapshot(val stream:Int,val level:Int,val min:Int,val max:Int)
    private val audioCache=java.util.concurrent.ConcurrentHashMap<Int,AudioSnapshot>()
    @Volatile private var keyGeneration=0
    private val dragRevision=java.util.concurrent.atomic.AtomicLong(0L)
    private var pendingKeys=0
    private val consumedKeys=mutableSetOf<Int>()
    private data class LocalChange(val level:Int,val at:Long)
    private val localChanges=java.util.concurrent.ConcurrentHashMap<Int,LocalChange>()
    private fun recordLocalChange(snapshot:AudioSnapshot){
        localChanges[snapshot.stream]=LocalChange(snapshot.level,SystemClock.uptimeMillis())
    }
    private fun recentLocalChange(which:Int,level:Int):Boolean{
        val change=localChanges[which]?:return false
        return change.level==level && SystemClock.uptimeMillis()-change.at<=700L
    }
    private fun sampleAudio(which:Int):AudioSnapshot{
        val max=audio.getStreamMaxVolume(which).coerceAtLeast(1)
        val min=runCatching{audio.getStreamMinVolume(which)}.getOrDefault(0).coerceIn(0,max)
        return AudioSnapshot(which,audio.getStreamVolume(which).coerceIn(min,max),min,max).also{audioCache[which]=it}
    }
    private fun warmAudio(){dragApplyHandler.post{for(which in intArrayOf(AudioManager.STREAM_MUSIC,AudioManager.STREAM_VOICE_CALL)){runCatching{sampleAudio(which)}}}}
    private fun queueKeyStep(down:Boolean){
        val generation=keyGeneration;val selected=stream
        if(pendingKeys==0 && mixer==null && capsule?.isCompact()==true){
            val previous=audioCache[selected]
            if(previous!=null){
                val expected=(previous.level+if(down)-1 else 1).coerceIn(previous.min,previous.max)
                capsule?.previewCompactStep(expected.toFloat()/previous.max.coerceAtLeast(1))
            }
        }
        pendingKeys++
        dragApplyHandler.post{
            if(activeService!==this)return@post
            var result:AudioSnapshot?=null
            var moved=false
            var handled=false
            var used=selected
            try{
                var before=sampleAudio(used)
                audio.adjustStreamVolume(used,if(down)AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE,0)
                var after=sampleAudio(used)
                moved=after.level!=before.level
                handled=moved || if(down)before.level<=before.min else before.level>=before.max
                if(!handled && used!=AudioManager.STREAM_MUSIC){
                    used=AudioManager.STREAM_MUSIC;before=sampleAudio(used)
                    audio.adjustStreamVolume(used,if(down)AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE,0)
                    after=sampleAudio(used);moved=after.level!=before.level
                    handled=moved || if(down)before.level<=before.min else before.level>=before.max
                }
                result=after
                if(handled)recordLocalChange(after)
            }catch(t:Throwable){Log.w(TAG,"Async volume step rejected",t)}
            // Do not issue a second adjustment on failure; show Android\u0027s real level instead.
            if(!handled)runCatching{audio.adjustStreamVolume(used,AudioManager.ADJUST_SAME,AudioManager.FLAG_SHOW_UI)}
            main.post{
                if(generation!=keyGeneration)return@post
                pendingKeys=(pendingKeys-1).coerceAtLeast(0)
                if(!shown || activeService!==this)return@post
                if(!handled){resetOverlayState();return@post}
                result?.let{state->
                    stream=state.stream;maxVolume=state.max;minVolume=state.min;lastObserved=state.level
                    if(mixer==null){capsule?.syncActualVolume(state.level.toFloat()/state.max);if(moved)capsule?.volumeStepHaptic()else capsule?.pulseAtLimit()}
                    else mixer?.refreshLevels(true)
                }
                scheduleDismiss()
            }
        }
    }

    private val dismissRunnable = Runnable { hide() }
    private val mixerTimeout = Runnable { closeMixer() }
    private val hideWindowRunnable = object:Runnable {
        override fun run(){
            if(shown || !closing)return
            if(capsule?.exitSettled()!=false || SystemClock.uptimeMillis()-exitStarted>=EXIT_MAX_MS){
                closing=false;container?.visibility=View.GONE;syncNativeBlur();backdrop.stop();Log.d(TAG,"HUD hidden")
            }else main.postDelayed(this,16L)
        }
    }
    private var repeatDown: Boolean? = null
    private var repeatStartedAt = 0L
    private val keyRepeatRunnable=object:Runnable{
        override fun run(){
            val down=repeatDown ?: return
            if(!shown || SystemClock.uptimeMillis()-repeatStartedAt>KEY_REPEAT_MAX_MS){stopKeyRepeat();return}
            if(pendingKeys==0)runCatching{step(down)}
            if(repeatDown!=null)main.postDelayed(this,KEY_REPEAT_INTERVAL_MS)
        }
    }
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if(intent==null)return
            if(intent.action==Intent.ACTION_SCREEN_OFF){resetOverlayState();return}
            if(audio.isVolumeFixed || (isLocked() && !settings.lockscreenBar) || dragApplyActive || pendingKeys>0)return
            val changedStream=intent.getIntExtra(EXTRA_STREAM_TYPE,-1)
            if(!shown){
                // A delayed duplicate broadcast from our own key adjustment must not reopen a closing HUD.
                if(closing && changedStream==stream && lastObserved>=0 &&
                    runCatching{audio.getStreamVolume(stream)==lastObserved}.getOrDefault(false))return
                if(changedStream>=0 && VolumeRoute.supported(changedStream) && !VolumeRoute.isRemote(changedStream)){
                    val current=runCatching{sampleAudio(changedStream)}.getOrNull()
                    if(current!=null && !recentLocalChange(changedStream,current.level))show(null,changedStream)
                }
                return
            }
            mixer?.refreshLevels()
            if(changedStream!=-1 && changedStream!=stream)return
            val state=runCatching{sampleAudio(stream)}.getOrNull()?:return
            val level=state.level;maxVolume=state.max;minVolume=state.min
            if(lastObserved==level)return
            lastObserved=level
            capsule?.setAudioGlyph(VolumeRoute.icon(audio,stream),VolumeRoute.isCall(stream))
            if(mixer==null)capsule?.syncActualVolume(level.toFloat()/maxVolume.coerceAtLeast(1))
            scheduleDismiss()
        }
    }
    private var volumeReceiverRegistered = false

    override fun onServiceConnected() {
        settings = readDisplaySettings()
        activeService=this
        runCatching{wm.addCrossWindowBlurEnabledListener(mainExecutor,blurAvailability)}
        backdrop.configure()
        startStayAlive()
        registerVolumeObserver()
        registerSettingsListener()
        warmAudio()
        runCatching { ensureOverlay() }.onFailure {
            Log.w(TAG, "Overlay pre-creation failed (will retry on first key press)", it)
        }
        Log.i(TAG,"Accessibility service ready")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if(isLocked()){if(shown||closing||mixer!=null)resetOverlayState() else backdrop.stop()}
        else if(RootlessOptions.capture(this))backdrop.windowChanged()
    }
    override fun onConfigurationChanged(newConfig:android.content.res.Configuration){
        super.onConfigurationChanged(newConfig)
        resetOverlayState();settings=readDisplaySettings()
        runCatching{ensureOverlay()};warmAudio()
    }

    override fun onInterrupt() {
        resetOverlayState()
    }

    override fun onDestroy() {
        if(activeService===this)activeService=null
        consumedKeys.clear();dragApplyHandler.removeCallbacksAndMessages(null)
        runCatching{wm.removeCrossWindowBlurEnabledListener(blurAvailability)}
        unregisterVolumeObserver()
        unregisterSettingsListener()
        tearDown()
        backdrop.close()
        runCatching { dragApplyThread.quitSafely() }
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    private fun startStayAlive() {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    FG_CHANNEL_ID, "iOSVolume HUD",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps the volume panel ready in the background"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
            val openApp = PendingIntent.getActivity(
                this, 0, Intent(this, LiteSettingsActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = Notification.Builder(this, FG_CHANNEL_ID)
                .setContentTitle("iOSVolume")
                .setContentText("Volume panel is ready")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    FG_NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(FG_NOTIFICATION_ID, notification)
            }
        }.onFailure { Log.w(TAG, "Foreground promotion failed", it) }
    }

    private fun registerVolumeObserver() {
        if (volumeReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_VOLUME_CHANGED)
            addAction(ACTION_STREAM_MUTE_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        runCatching {
            registerReceiver(volumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            volumeReceiverRegistered = true
        }.onFailure { Log.w(TAG, "Volume observer registration failed", it) }
    }

    private fun unregisterVolumeObserver() {
        if (!volumeReceiverRegistered) return
        volumeReceiverRegistered = false
        runCatching { unregisterReceiver(volumeReceiver) }
    }

    override fun onKeyEvent(event:KeyEvent):Boolean{
        val code=event.keyCode
        if(code!=KeyEvent.KEYCODE_VOLUME_DOWN&&code!=KeyEvent.KEYCODE_VOLUME_UP&&code!=KeyEvent.KEYCODE_VOLUME_MUTE)return false
        val down=code==KeyEvent.KEYCODE_VOLUME_DOWN
        // Always pair a consumed DOWN with its UP, even if the HUD was reset
        // or interception was disabled while the key was held.
        if(event.action==KeyEvent.ACTION_UP){
            val consumed=consumedKeys.remove(code)
            if(code!=KeyEvent.KEYCODE_VOLUME_MUTE&&repeatDown==down)stopKeyRepeat()
            return consumed
        }
        if(event.action!=KeyEvent.ACTION_DOWN)return false
        if(event.repeatCount>0)return code in consumedKeys
        if(audio.isVolumeFixed || !RootlessOptions.replaceKeys(this) || (isLocked()&&!settings.lockscreenBar))return false
        val consumed=if(code==KeyEvent.KEYCODE_VOLUME_MUTE)runCatching{onMuteKey()}.getOrDefault(false) else onVolumeKeySafe(down)
        if(consumed){
            consumedKeys.add(code)
            if(code!=KeyEvent.KEYCODE_VOLUME_MUTE)startKeyRepeat(down)
        }else consumedKeys.remove(code)
        return consumed
    }

    private fun startKeyRepeat(down: Boolean) {
        stopKeyRepeat()
        repeatDown = down
        repeatStartedAt = SystemClock.uptimeMillis()
        main.postDelayed(keyRepeatRunnable, KEY_REPEAT_INITIAL_DELAY_MS)
    }

    private fun stopKeyRepeat() {
        repeatDown = null
        main.removeCallbacks(keyRepeatRunnable)
    }
    private fun onVolumeKeySafe(down: Boolean): Boolean {
        return try {
            val ok = onVolumeKey(down)
            if (!ok) Log.w(TAG, "Volume key not consumed (show failed); passing to stock panel")
            ok
        } catch (t: Throwable) {
            Log.w(TAG, "Volume key handling failed; passing to stock panel", t)
            resetOverlayState()
            false
        }
    }

    private fun onVolumeKey(down:Boolean):Boolean{
        if(mixerClosing){resetOverlayState();return show(down)}
        if(!shown)return show(down)
        return step(down)
    }
    private fun onMuteKey():Boolean{
        if(!shown && !show(null))return false
        val before=runCatching{audio.isStreamMute(stream)}.getOrNull() ?: return false
        runCatching{audio.adjustStreamVolume(stream,AudioManager.ADJUST_TOGGLE_MUTE,0)}
        val changed=runCatching{audio.isStreamMute(stream)!=before}.getOrDefault(false)
        refreshFromAudio();scheduleDismiss()
        return changed
    }

private fun ensureOverlay() {
        if (overlayReady && container != null && capsule != null) return
        resetOverlayState()
        val fraction = runCatching {
            val s = chooseStream()
            val mx = audio.getStreamMaxVolume(s).coerceAtLeast(1)
            audio.getStreamVolume(s).toFloat() / mx
        }.getOrDefault(0f)
        val cap = CapsuleView(this, fraction, ::onCapsuleAdjust, {resetOverlayState();runCatching{audio.adjustStreamVolume(stream,AudioManager.ADJUST_SAME,AudioManager.FLAG_SHOW_UI)}}, {})
        cap.setStyle(renderSettings())
        cap.setAudioGlyph(VolumeRoute.icon(audio,stream), VolumeRoute.isCall(stream))
        appliedSettings = settings
        val rect = plannedCapsuleRect()
        requestedHz=refreshPreference()
        val lp = WindowManager.LayoutParams(
            rect.width(), rect.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = rect.left
            y = rect.top
            windowAnimations = 0
            preferredRefreshRate=requestedHz
            layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            softInputMode=WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            if (settings.lockscreenBar) {
                flags = flags or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            }
        }
        val root = object:FrameLayout(this){
            override fun dispatchTouchEvent(event:MotionEvent):Boolean{
                if(event.actionMasked==MotionEvent.ACTION_OUTSIDE && mixer!=null){closeMixer();return true}
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(cap, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            ))
            visibility = View.GONE
        }
        wm.addView(root, lp)
        RefreshTarget.request(root,requestedHz);RefreshTarget.request(cap,requestedHz)
        container = root
        params = lp
        capsule = cap
        overlayReady = true
    }

    private fun applySettingsIfChanged() {
        if (appliedSettings == settings) return
        val old = appliedSettings
        appliedSettings = settings
        capsule?.setStyle(renderSettings())
        mixer?.setAppSettings(renderSettings())
        val positionChanged = old == null ||
            old.right != settings.right || old.height != settings.height ||
            old.horizontalBar != settings.horizontalBar ||
            old.landscapeX != settings.landscapeX || old.landscapeY != settings.landscapeY ||
            old.portraitX != settings.portraitX || old.portraitY != settings.portraitY ||
            old.exactIosBar != settings.exactIosBar || old.compactSize != settings.compactSize || old.exactLandscapeMode!=settings.exactLandscapeMode || old.landscapeShowRouteButton!=settings.landscapeShowRouteButton || old.landscapeShowLabel!=settings.landscapeShowLabel
        if(positionChanged && mixer!=null){resetOverlayState();return}
        if (positionChanged && mixer == null && overlayReady) {
            val rect = plannedCapsuleRect()
            Log.d(TAG, "Position settings changed; moving overlay window to $rect")
            resizeWindow(rect)
        }
    }
    private val settingsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            main.post {
                runCatching {
                    settings = readDisplaySettings()
                    applySettingsIfChanged()
                    backdrop.configure()
                    if(shown)backdrop.start()
                    syncNativeBlur()
                }
            }
        }

    private fun registerSettingsListener() {
        runCatching {
            getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(settingsListener)
            getSharedPreferences("rootless",Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(settingsListener)
        }
    }

    private fun unregisterSettingsListener() {
        runCatching {
            getSharedPreferences("appearance", Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(settingsListener)
            getSharedPreferences("rootless",Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(settingsListener)
        }
    }

private fun show(firstStepDown: Boolean?,observedStream:Int?=null): Boolean {
        if(audio.isVolumeFixed || (isLocked()&&!settings.lockscreenBar))return false
        val fraction: Float
        var keyQueued=false
        try {
            ensureOverlay()
            applySettingsIfChanged()
            stream=observedStream ?: chooseStream()
            val state=if(firstStepDown!=null)audioCache[stream]?:sampleAudio(stream) else sampleAudio(stream)
            if(state!=null){maxVolume=state.max;minVolume=state.min;lastObserved=state.level}
            fraction=if(lastObserved>=0)lastObserved.toFloat()/maxVolume.coerceAtLeast(1) else capsule?.displayedLevel() ?: 0f
        } catch (t: Throwable) {
            Log.w(TAG, "Show failed at volume stage; passing key to stock panel", t)
            resetOverlayState()
            return false
        }
        return try {
            val cap = capsule ?: return false
            val root = container ?: return false
            main.removeCallbacks(hideWindowRunnable)
            root.alpha=1f;cap.alpha=1f
            root.visibility = View.VISIBLE
            cap.visibility = View.VISIBLE
            val reversing=closing
            closing=false
            cap.resetRootlessExit()
            if(reversing)cap.reopenWithVolume(fraction)else cap.prepareOpenLevel(fraction)
            cap.setAudioGlyph(VolumeRoute.icon(audio,stream), VolumeRoute.isCall(stream))
            cap.onLongPress = { if (mixer == null && !isLocked()) openMixer() }
            cap.onDoubleTapMute={if(!isLocked() && stream==AudioManager.STREAM_MUSIC)onMuteKey()}
            cap.onRouteClick={if(!isLocked()){val opened=Build.VERSION.SDK_INT>=34 && runCatching{android.media.MediaRouter2.getInstance(this).showSystemOutputSwitcher()}.getOrDefault(false);if(opened)hide()else openMixer()}}
            cap.onExpandedByTouch = { cancelDismiss() }
            cap.onAdjustmentFinished = { dragActive = false; scheduleDismiss() }
            if(!reversing)cap.open(settings.thinFirst)
            shown = true
            syncNativeBlur()
            if(firstStepDown!=null){cap.hardwarePress();cap.setPressCount(if(cap.isCompact())2 else 1,if(firstStepDown)-1 else 1);queueKeyStep(firstStepDown);keyQueued=true}
            Log.d(TAG,"HUD shown")
            backdrop.start()
            scheduleDismiss()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Show failed at UI stage after volume step; panel rebuilds next press", t)
            resetOverlayState()
            if(keyQueued)runCatching{audio.adjustStreamVolume(stream,AudioManager.ADJUST_SAME,AudioManager.FLAG_SHOW_UI)}
            keyQueued || firstStepDown==null
        }
    }

    private fun hide() {
        if(!shown || closing)return
        if(mixer==null && (capsule?.touchInProgress()==true||pendingKeys>0||dragApplyScheduled.get())){scheduleDismiss();return}
        if(mixer!=null){closeMixer();return}
        stopKeyRepeat()
        dragTargetFraction=-1f;dragTargetStream=-1
        dragActive=false;dragApplyActive=false
        main.removeCallbacks(dismissRunnable)
        main.removeCallbacks(mixerTimeout)
        main.removeCallbacks(hideWindowRunnable)
        // Freeze the last valid texture, rather than flashing the fallback while sliding out.
        backdrop.pause()
        capsule?.beginRootlessExit()
        shown=false;closing=true;exitStarted=SystemClock.uptimeMillis()
        capsule?.collapse()
        main.post(hideWindowRunnable)
    }

private fun tearDown() {
        main.removeCallbacks(dismissRunnable)
        main.removeCallbacks(mixerTimeout)
        main.removeCallbacks(hideWindowRunnable)
        resetOverlayState()
    }

    private fun resetOverlayState() {
        layoutGeneration++;keyGeneration++;dragRevision.incrementAndGet();pendingKeys=0
        main.removeCallbacks(dismissRunnable);main.removeCallbacks(mixerTimeout)
        backdrop.stop();closing=false;mixerClosing=false;mixerReturnSlot.setEmpty();dragTargetFraction=-1f;dragTargetStream=-1
        stopKeyRepeat()
        dragActive = false
        dragApplyActive = false
        main.removeCallbacks(hideWindowRunnable)
        val m = mixer
        if (m != null) {
            mixer = null
            runCatching { m.dispose() }
        }
        val root = container
        capsule?.let{runCatching{it.dispose()}}
        if (root != null) {
            root.animate().withEndAction(null).cancel()
            container = null
            runCatching { wm.removeView(root) }
        }
        nativeBlurActive=false
        capsule = null
        params = null
        overlayReady = false
        shown = false
    }

    private fun chooseStream(): Int {
        return if (audio.mode == AudioManager.MODE_IN_CALL ||
            audio.mode == AudioManager.MODE_IN_COMMUNICATION
        ) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC
    }

    private fun step(down:Boolean):Boolean{
        if(mixer==null && capsule?.touchInProgress()!=true){
            capsule?.shrinkToEdge();capsule?.hardwarePress();capsule?.setPressCount(2,if(down)-1 else 1)
        }
        queueKeyStep(down)
        scheduleDismiss()
        return true
    }

private fun useMusicStream() {
        stream = AudioManager.STREAM_MUSIC
        maxVolume = audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        minVolume = runCatching { audio.getStreamMinVolume(stream) }.getOrDefault(0)
            .coerceIn(0, maxVolume)
    }

private fun refreshFromAudio(haptic: Boolean = false): Float {
        val before = lastObserved
        val state=runCatching{sampleAudio(stream)}.getOrNull()
        if(state!=null){maxVolume=state.max;minVolume=state.min}
        val current=state?.level?:before.coerceAtLeast(0)
        lastObserved = current
        val fraction = (current.toFloat() / maxVolume.coerceAtLeast(1)).coerceIn(0f,1f)
        if (haptic && before >= 0 && before != current) capsule?.volumeStepHaptic()
        if (!dragApplyActive && mixer==null) capsule?.syncActualVolume(fraction)
        return fraction
    }

private fun onCapsuleAdjust(value: Float) {
        dragTargetStream = -1
        dragTargetFraction = value.coerceIn(0f, 1f)
        dragRevision.incrementAndGet()
        dragActive = true
        dragReposts = 0
        if (dragApplyScheduled.compareAndSet(false, true)) {
            dragApplyHandler.post(dragApplyRunnable)
        }
        scheduleDismiss()
    }

private fun onMixerAdjust(stream: Int, fraction: Float) {
        dragTargetStream = stream
        dragTargetFraction = fraction.coerceIn(0f, 1f)
        dragRevision.incrementAndGet()
        dragActive = true
        dragReposts = 0
        if (dragApplyScheduled.compareAndSet(false, true)) {
            dragApplyHandler.post(dragApplyRunnable)
        }
        scheduleDismiss()
    }

private fun onMixerAdjustFinished() {
        dragActive = false
    }

private fun releaseDragWorker(revision:Long,retry:Boolean=false){
        dragApplyScheduled.set(false)
        if(activeService===this&&dragTargetFraction>=0f&&(retry||dragRevision.get()!=revision)&&dragApplyScheduled.compareAndSet(false,true)){
            dragApplyHandler.post(dragApplyRunnable)
        }
    }

private fun runDragApply() {
        val revision=dragRevision.get();val generation=keyGeneration
        if(dragTargetFraction<0f||activeService!==this){releaseDragWorker(revision);return}
        dragApplyActive = true
        val runIsMixer = dragTargetStream >= 0
        var runStream = if (runIsMixer) dragTargetStream else stream
        var runMax = if (runIsMixer) runCatching { audio.getStreamMaxVolume(runStream) }.getOrDefault(1).coerceAtLeast(1) else maxVolume
        var runMin = if (runIsMixer) runCatching { audio.getStreamMinVolume(runStream) }.getOrDefault(0).coerceIn(0, runMax) else minVolume
        fun targetFor(f: Float) =
            (f.coerceIn(0f, 1f) * runMax).roundToInt().coerceIn(runMin, runMax)
        var current = runCatching { audio.getStreamVolume(runStream) }.getOrDefault(-1)
        if (current < 0) {
            main.post { if(generation==keyGeneration&&revision==dragRevision.get()){dragApplyActive = false; if(shown)refreshFromAudio()} }
            releaseDragWorker(revision)
            return
        }
        var fellBack = false
        var endedInert = false
        var steps = 0
        var target = targetFor(dragTargetFraction)
        while (steps < 64) {
            if(dragTargetFraction<0f||generation!=keyGeneration||revision!=dragRevision.get())break
            if (dragTargetStream >= 0 && dragTargetStream != runStream) break
            if (dragTargetStream < 0 && runIsMixer) break
            target = targetFor(dragTargetFraction)
            if (current == target) break
            steps++
            val down = target < current
            val before = current
            runCatching {
                audio.adjustStreamVolume(
                    runStream,
                    if (down) AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE,
                    0
                )
            }
            current = runCatching { audio.getStreamVolume(runStream) }.getOrDefault(before)
            if (current == before) {
                if (!runIsMixer && !fellBack && runStream != AudioManager.STREAM_MUSIC) {
                    Log.w(TAG, "Capsule step inert on stream $runStream (mode=${audio.mode}); falling back to STREAM_MUSIC")
                    fellBack = true
                    runStream = AudioManager.STREAM_MUSIC
                    runMax = audio.getStreamMaxVolume(runStream).coerceAtLeast(1)
                    runMin = runCatching { audio.getStreamMinVolume(runStream) }.getOrDefault(0)
                        .coerceIn(0, runMax)
                    current = runCatching { audio.getStreamVolume(runStream) }.getOrDefault(-1)
                    if (current < 0) break
                } else {
                    endedInert = true
                    break
                }
            }
        }
        val reached = current == targetFor(dragTargetFraction)
        if (!reached) {
            Log.w(TAG, "Capsule drag ended at $current, target was ${targetFor(dragTargetFraction)} (stream=$runStream mode=${audio.mode})")
        }
        val moved = steps > 0
        if(moved)runCatching{recordLocalChange(sampleAudio(runStream))}
        val endedOnMusic = runStream == AudioManager.STREAM_MUSIC
        main.post {
            if(generation!=keyGeneration || revision!=dragRevision.get())return@post
            dragApplyActive = false
            if(!shown || dragTargetFraction<0f)return@post
            if (!runIsMixer && endedOnMusic && stream != AudioManager.STREAM_MUSIC) useMusicStream()
            refreshFromAudio(haptic = moved && !runIsMixer)
            if (runIsMixer) mixer?.refreshLevels(force = true)
            if (runIsMixer && endedInert) mixer?.notifyWorkerInert(runStream)
            scheduleDismiss()
        }
        val retry=!reached&&!endedInert&&generation==keyGeneration&&revision==dragRevision.get()&&dragTargetFraction>=0f&&dragReposts<MAX_DRAG_REPOSTS
        if(retry)dragReposts++
        releaseDragWorker(revision,retry)
    }

    private fun openMixer() {
        if (mixer != null || capsule == null || mixerClosing) return
        if (isLocked()) return // Expanded mixer stays off while locked.
        val cap = capsule ?: return
        val root=container ?: return
        val view = GlassMixerView(
            this, audio,
            if (settings.horizontalBar) settings.landscapePositionX > .5f else settings.right,
            settings.cyan, { touchMixerTimeout() }, { closeMixer() },
            settings.motion, if(VolumeRoute.mixerPrimary(stream))stream else AudioManager.STREAM_MUSIC, renderSettings()
        )
        view.setAppSettings(renderSettings())
        view.setAudioGlyph(VolumeRoute.icon(audio,stream))
        val mixerRect = plannedMixerRect()
        val capRect=plannedCapsuleRect()
        // Keep the original physical capsule slot throughout the mixer session.
        mixerReturnSlot.set(capRect)
        val origin=cap.currentShape()
        if(origin.isEmpty)origin.set(cap.restingShape(cap.displayedLevel(),capRect.width(),capRect.height()))
        val capXY=IntArray(2);cap.getLocationOnScreen(capXY)
        val screenOrigin=android.graphics.RectF(origin).apply{offset(capXY[0].toFloat(),capXY[1].toFloat())}
        origin.offset((capXY[0]-mixerRect.left).toFloat(),(capXY[1]-mixerRect.top).toFloat())
        view.setOrigin(origin,cap.displayedLevel())
        lastSharp?.let{view.setBackdrop(it,lastCrop,lastSx,lastSy,lastBlur)}
        cap.layoutParams=FrameLayout.LayoutParams(capRect.width(),capRect.height()).apply{leftMargin=capRect.left-mixerRect.left;topMargin=capRect.top-mixerRect.top}
        view.onOpenSoundSettings = { openSoundSettings() }
        view.onMixerAdjust = { s, f -> onMixerAdjust(s, f) }
        view.onMixerAdjustFinished = { onMixerAdjustFinished() }
        view.onRenderFailure = { resetOverlayState() }
        mixer = view
        cap.cancelGesture()
        container?.addView(view, FrameLayout.LayoutParams(
            mixerRect.width(), mixerRect.height()
        ).apply {
            leftMargin = 0
            topMargin = 0
        })
        container?.setOnTouchListener { _, event ->
            if (mixer != null && event.actionMasked == MotionEvent.ACTION_DOWN) {
                closeMixer()
                true
            } else false
        }
        val target=mixerRect
        params?.let{it.flags=it.flags or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH}
        main.removeCallbacks(dismissRunnable)
        RefreshTarget.request(view,requestedHz)
        awaitLayout(root,target,{view.width==mixerRect.width() && view.height==mixerRect.height()}){
            if(mixer===view && !mixerClosing){
                val xy=IntArray(2);view.getLocationOnScreen(xy)
                view.setOrigin(android.graphics.RectF(screenOrigin).apply{offset(-xy[0].toFloat(),-xy[1].toFloat())},cap.displayedLevel())
                cap.visibility=View.INVISIBLE
                view.postOnAnimation{if(mixer===view && !mixerClosing)view.open()}
            }
        }
        resizeWindow(target)
        touchMixerTimeout()
    }
    private fun currentFraction(): Float = runCatching {
        audio.getStreamVolume(stream).toFloat() / maxVolume.coerceAtLeast(1)
    }.getOrDefault(
        if (lastObserved >= 0) lastObserved.toFloat() / maxVolume.coerceAtLeast(1)
        else capsule?.displayedLevel() ?: 0f
    ).coerceIn(0f, 1f)

    private fun closeMixer() {
        val view=mixer ?: return
        if(mixerClosing)return
        mixerClosing=true
        dragActive=false;dragApplyActive=false;dragRevision.incrementAndGet();dragTargetFraction=-1f;dragTargetStream=-1
        container?.setOnTouchListener(null)
        main.removeCallbacks(mixerTimeout)
        if(!settings.horizontalBar){
            // Release-safe portrait close: no return morph, no visible window resize,
            // and no second capsule appearing at another Y coordinate.
            val root=container ?: run{resetOverlayState();return}
            backdrop.pause()
            root.animate().cancel()
            root.animate().alpha(0f).setDuration(180L)
                .setInterpolator(android.view.animation.LinearInterpolator())
                .withEndAction{if(container===root&&mixer===view&&mixerClosing)resetOverlayState()}.start()
            main.postDelayed({if(container===root&&mixer===view&&mixerClosing)resetOverlayState()},450L)
            return
        }
        val cap=capsule
        val rect=if(mixerReturnSlot.isEmpty)plannedCapsuleRect() else android.graphics.Rect(mixerReturnSlot)
        val root=container ?: return
        val xy=IntArray(2);view.getLocationOnScreen(xy)
        val fraction=currentFraction()
        if(cap!=null && settings.horizontalBar){
            val origin=cap.restingShape(fraction,rect.width(),rect.height())
            origin.offset((rect.left-xy[0]).toFloat(),(rect.top-xy[1]).toFloat())
            view.setOrigin(origin,fraction)
        }
        // The horizontal mode retains the existing return morph.
        val finish:()->Unit=finish@{
            if(mixer!==view)return@finish
            // Do not draw the old large mixer after the window switches to capsule bounds.
            view.visibility=View.INVISIBLE
            cap?.layoutParams=FrameLayout.LayoutParams(rect.width(),rect.height())
            awaitLayout(root,rect,{cap==null || (cap.width==rect.width() && cap.height==rect.height())}){
                if(mixer===view){
                    mixer=null;mixerClosing=false
                    cap?.let{
                        it.translationY=0f;it.alpha=1f
                        it.resumeFromMixer(currentFraction())
                        lastBlur?.let{blur->it.setBackdrop(blur,lastCrop,lastSx,lastSy,lastSharp)}
                        it.setAudioGlyph(VolumeRoute.icon(audio,stream),VolumeRoute.isCall(stream))
                        it.visibility=View.VISIBLE
                    }
                    view.dispose();root.removeView(view);mixerReturnSlot.setEmpty()
                    scheduleDismiss()
                }
            }
            params?.let{it.flags=it.flags and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()}
            resizeWindow(rect)
        }
        view.closeAnimated(finish)
    }

    private fun openSoundSettings() {
        val intent = android.content.Intent(
            android.provider.Settings.ACTION_SOUND_SETTINGS
        ).apply { addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK) }
        resetOverlayState()
        runCatching { startActivity(intent) }
    }

    private fun scheduleDismiss() {
        main.removeCallbacks(dismissRunnable)
        if (mixer != null) {if(!mixerClosing)touchMixerTimeout();return} // Mixer owns its timeout.
        if(!shown||capsule?.touchInProgress()==true)return
        val delay = when (settings.hudDuration) {
            1 -> 3000L
            2 -> 5000L
            else -> if (capsule?.isCompact() == true) 1500L else 1800L
        }
        main.postDelayed(dismissRunnable, delay)
    }

    private fun cancelDismiss() {
        main.removeCallbacks(dismissRunnable)
    }

    private fun touchMixerTimeout() {
        main.removeCallbacks(mixerTimeout)
        val duration = when (settings.hudDuration) {
            1 -> 12000L
            2 -> 20000L
            else -> 8000L
        }
        main.postDelayed(mixerTimeout, duration)
    }

    private fun screenSize(): Point {
        val p = Point()
        wm.defaultDisplay.getRealSize(p)
        return p
    }

    private fun dp(v: Float): Int =
        (v * resources.displayMetrics.density + .5f).toInt()

    private fun screenBounds():android.graphics.Rect{
        val size=screenSize()
        return if(size.x>0 && size.y>0)android.graphics.Rect(0,0,size.x,size.y)else android.graphics.Rect(wm.currentWindowMetrics.bounds)
    }

    private fun hudBounds():android.graphics.Rect{
        val bounds=screenBounds()
        if(settings.horizontalBar && !isLocked())return bounds
        val insets=runCatching{wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
            android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
        )}.getOrDefault(android.graphics.Insets.NONE)
        val safe=android.graphics.Rect(bounds.left+insets.left,bounds.top+insets.top,bounds.right-insets.right,bounds.bottom-insets.bottom)
        return if(safe.width()>=dp(245f) && safe.height()>=dp(250f))safe else bounds
    }

    private fun plannedCapsuleRect(): android.graphics.Rect {
        val bounds=hudBounds()
        val w=bounds.width();val h=bounds.height()
        if(settings.exactLandscapeMode && !isLocked())return LandscapeGlassGeometry.slot(bounds,resources.displayMetrics.density,settings.landscapePositionX,settings.landscapeY,settings.landscapeShowRouteButton,settings.landscapeShowLabel)
        if(settings.horizontalBar){
            val sw=dp(if(settings.exactIosBar)ExactIosGeometry.SLOT_LONG else if(settings.portraitLandscape)230f else 204f).coerceAtMost(w)
            val sh=dp(if(settings.exactIosBar)ExactIosGeometry.SLOT_SHORT else if(settings.portraitLandscape)100f else 80f).coerceAtMost(h)
            val left=bounds.left+((w-sw)*settings.landscapePositionX).toInt()
            val top=bounds.top+((h-sh)*settings.landscapeY).toInt()
            return android.graphics.Rect(left,top,left+sw,top+sh)
        }
        val sw=dp(if(settings.exactIosBar)ExactIosGeometry.SLOT_SHORT else 100f).coerceAtMost(w)
        val sh=dp(if(settings.exactIosBar)ExactIosGeometry.SLOT_LONG else 230f).coerceAtMost(h)
        val minY=dp(36f).coerceAtMost((h-sh).coerceAtLeast(0))
        val maxY=(h-sh-dp(24f)).coerceAtLeast(minY)
        val top=bounds.top+(minY+(maxY-minY)*settings.height).toInt()
        val left=if(settings.right)bounds.right-sw else bounds.left
        return android.graphics.Rect(left,top,left+sw,top+sh)
    }

    private fun plannedMixerRect(): android.graphics.Rect {
        val bounds=hudBounds()
        val w=bounds.width();val h=bounds.height()
        val slot=plannedCapsuleRect()
        if(settings.horizontalBar){
            val mw=dp(300f).coerceAtMost(w);val mh=dp(430f).coerceAtMost(h)
            val left=(slot.left+(slot.width()-mw)/2).coerceIn(bounds.left,bounds.right-mw)
            val top=(slot.top+(slot.height()-mh)/2).coerceIn(bounds.top,bounds.bottom-mh)
            return android.graphics.Rect(left,top,left+mw,top+mh)
        }
        val landscape=w>h
        val mw=if(landscape)dp(340f).coerceAtMost(w)else (w*.76f).toInt().coerceAtLeast(dp(245f)).coerceAtMost(w)
        val mh=if(landscape)(h-dp(12f)).coerceIn(slot.height().coerceAtMost(h),dp(350f).coerceAtMost(h))else (h*.38f).toInt().coerceIn(dp(280f).coerceAtMost(h),dp(350f).coerceAtMost(h))
        val left=if(settings.right)bounds.right-mw else bounds.left
        val top=(slot.top-dp(24f)).coerceIn(maxOf(bounds.top,slot.bottom-mh),minOf(slot.top,bounds.bottom-mh))
        return android.graphics.Rect(left,top,left+mw,top+mh)
    }

    private fun resizeWindow(rect: android.graphics.Rect) {
        val lp = params ?: return
        lp.width = rect.width()
        lp.height = rect.height()
        lp.x = rect.left
        lp.y = rect.top
        val root = container ?: return
        runCatching { wm.updateViewLayout(root, lp) }.onFailure {
            Log.w(TAG, "updateViewLayout failed, resetting overlay", it)
            resetOverlayState()
        }
    }

    private fun isLocked(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        return km.isKeyguardLocked
    }
}
