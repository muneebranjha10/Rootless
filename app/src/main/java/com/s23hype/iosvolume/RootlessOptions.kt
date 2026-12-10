package com.s23hype.iosvolume
import android.content.Context
internal object RootlessOptions {
    private fun prefs(c:Context)=c.getSharedPreferences("rootless",Context.MODE_PRIVATE)
    fun replaceKeys(c:Context)=prefs(c).getBoolean("replaceKeys",true)
    fun capture(c:Context)=android.os.Build.VERSION.SDK_INT>=34 && prefs(c).getBoolean("capture",false)
    fun shizukuAudio(c:Context)=prefs(c).getBoolean("shizukuAudio",false)
    fun set(c:Context,key:String,value:Boolean){prefs(c).edit().putBoolean(key,value).apply()}
}
