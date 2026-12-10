package com.s23hype.iosvolume
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import rikka.shizuku.Shizuku

internal object ShizukuAudio {
    private const val REQUEST=814
    @Volatile private var remote:IShizukuAudio?=null
    private var args:Shizuku.UserServiceArgs?=null
    private var binding=false
    private var lastBind=-10000L
    private var context:Context?=null
    private var initialized=false
    private val connection=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName,binder:IBinder){
            binding=false
            if(context?.let{RootlessOptions.shizukuAudio(it)}==true && authorized())remote=IShizukuAudio.Stub.asInterface(binder)
            else stop()
        }
        override fun onServiceDisconnected(name:ComponentName){remote=null;binding=false}
    }
    private val received=Shizuku.OnBinderReceivedListener{context?.let{refresh(it)}}
    private val dead=Shizuku.OnBinderDeadListener{remote=null;binding=false;args=null}
    private val permission=Shizuku.OnRequestPermissionResultListener{request,grant->
        if(request==REQUEST && grant==PackageManager.PERMISSION_GRANTED)context?.let{refresh(it)}
    }
    private fun alive()=runCatching{Shizuku.pingBinder() && !Shizuku.isPreV11()}.getOrDefault(false)
    private fun authorized()=alive() && runCatching{Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED && Shizuku.getUid()==2000}.getOrDefault(false)
    fun init(c:Context){
        context=c.applicationContext
        if(initialized)return
        initialized=true
        Shizuku.addBinderReceivedListener(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
    }
    fun request(c:Context):String{
        init(c)
        if(!alive())return "Start Shizuku via wireless debugging first."
        if(authorized()){refresh(c);return "Shizuku authorized."}
        return runCatching{
            if(Shizuku.getUid()!=2000)"Start Shizuku in ADB shell mode."
            else if(Shizuku.shouldShowRequestPermissionRationale())"Allow iOSVolume in Shizuku authorized apps."
            else{Shizuku.requestPermission(REQUEST);"Approve Shizuku permission."}
        }.getOrDefault("Shizuku unavailable; Accessibility remains active.")
    }
    fun status(c:Context):String{
        refresh(c)
        if(!alive())return "Shizuku not running · Accessibility fallback"
        if(!authorized())return "Shizuku not authorized for shell mode"
        if(!RootlessOptions.shizukuAudio(c))return "Shizuku authorized · media backend off"
        return if(remote?.asBinder()?.isBinderAlive==true)"Shizuku media backend connected" else "Connecting · Accessibility fallback"
    }
    fun refresh(c:Context){
        init(c)
        if(!RootlessOptions.shizukuAudio(c) || !authorized()){stop();return}
        if(remote?.asBinder()?.isBinderAlive==true)return
        val now=SystemClock.uptimeMillis()
        if(now-lastBind<3000L || (binding && now-lastBind<10000L))return
        lastBind=now;binding=true
        val a=Shizuku.UserServiceArgs(ComponentName(c,ShizukuAudioService::class.java)).daemon(false).processNameSuffix("volume").version(1)
        args=a
        runCatching{Shizuku.bindUserService(a,connection)}.onFailure{binding=false;args=null}
    }
    private fun stop(){
        remote=null;binding=false
        val old=args;args=null
        if(old!=null && alive())runCatching{Shizuku.unbindUserService(old,connection,true)}
    }
    // True means dispatched, not confirmed; the worker always reads actual Android volume.
    fun tryMediaTarget(c:Context,level:Int):Boolean{
        if(!RootlessOptions.shizukuAudio(c) || !authorized() || level !in 0..255)return false
        val service=remote ?: return false
        if(!service.asBinder().isBinderAlive)return false
        runCatching{service.setMediaVolume(level)}
        return true
    }
}
