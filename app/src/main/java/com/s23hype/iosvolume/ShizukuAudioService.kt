package com.s23hype.iosvolume
import android.os.Process
import java.util.concurrent.TimeUnit
/** Only one fixed, bounded media operation; no arbitrary command or capture. */
class ShizukuAudioService : IShizukuAudio.Stub() {
    @Synchronized override fun setMediaVolume(level:Int):Boolean {
        if(Process.myUid()!=2000 || level !in 0..255)return false
        var child:java.lang.Process?=null
        return try {
            val running=ProcessBuilder("/system/bin/cmd","media_session","volume","--stream","3","--set",level.toString()).redirectErrorStream(true).start()
            child=running
            running.waitFor(800,TimeUnit.MILLISECONDS) && running.exitValue()==0
        } catch(_:Exception){false}
        finally {child?.let{if(it.isAlive)it.destroyForcibly();runCatching{it.inputStream.close()}}}
    }
    override fun destroy(){kotlin.system.exitProcess(0)}
}
