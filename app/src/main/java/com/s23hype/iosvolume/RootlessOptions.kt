package com.s23hype.iosvolume
import android.content.Context
internal object RootlessOptions {
    private fun prefs(c:Context)=c.getSharedPreferences("rootless",Context.MODE_PRIVATE)
    fun replaceKeys(c:Context)=prefs(c).getBoolean("replaceKeys",true)
    fun capture(c:Context)=false
    fun nativeBlur(c:Context)=prefs(c).getBoolean("nativeBlur",false)
    fun blurRadius(c:Context)=prefs(c).getInt("nativeBlurRadius",24).coerceIn(8,48)
    fun setBlurRadius(c:Context,dp:Int){prefs(c).edit().putInt("nativeBlurRadius",dp.coerceIn(8,48)).apply()}
    fun set(c:Context,key:String,value:Boolean){if(key in setOf("replaceKeys","nativeBlur"))prefs(c).edit().putBoolean(key,value).apply()}
}
