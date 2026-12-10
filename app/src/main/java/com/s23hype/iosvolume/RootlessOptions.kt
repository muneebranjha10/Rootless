package com.s23hype.iosvolume
import android.content.Context
internal object RootlessOptions {
    private fun prefs(c:Context)=c.getSharedPreferences("rootless",Context.MODE_PRIVATE)
    fun replaceKeys(c:Context)=runCatching{prefs(c).getBoolean("replaceKeys",true)}.getOrDefault(true)
    fun capture(c:Context)=false
    fun nativeBlur(c:Context)=runCatching{prefs(c).getBoolean("nativeBlur",false)}.getOrDefault(false)
    fun blurRadius(c:Context)=runCatching{prefs(c).getInt("nativeBlurRadius",24)}.getOrDefault(24).coerceIn(8,48)
    fun setBlurRadius(c:Context,dp:Int){prefs(c).edit().putInt("nativeBlurRadius",dp.coerceIn(8,48)).apply()}
    fun set(c:Context,key:String,value:Boolean){if(key in setOf("replaceKeys","nativeBlur"))prefs(c).edit().putBoolean(key,value).apply()}
}
