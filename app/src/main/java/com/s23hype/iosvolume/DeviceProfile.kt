package com.s23hype.iosvolume

import android.content.Context
import android.os.Build
import android.view.WindowManager
import java.util.Locale

/** User-confirmed setup profile. Hardware checks always use the actual device. */
internal object DeviceProfile {
    val brands=listOf("Samsung","Google Pixel","Xiaomi / Redmi / POCO","OnePlus","OPPO","realme","vivo / iQOO","Nothing","Motorola","Honor / Huawei","Other")
    private fun prefs(c:Context)=c.getSharedPreferences("device_setup",Context.MODE_PRIVATE)
    val detectedBrand:String get(){
        val value=(Build.MANUFACTURER+" "+Build.BRAND).lowercase(Locale.ROOT)
        return when {
            "samsung" in value->brands[0]
            "google" in value->brands[1]
            listOf("xiaomi","redmi","poco").any{it in value}->brands[2]
            "oneplus" in value->brands[3]
            "oppo" in value->brands[4]
            "realme" in value->brands[5]
            "vivo" in value || "iqoo" in value->brands[6]
            "nothing" in value->brands[7]
            "motorola" in value || "lenovo" in value->brands[8]
            "honor" in value || "huawei" in value->brands[9]
            else->brands[10]
        }
    }
    val detectedVersion:String get()="Android "+Build.VERSION.RELEASE
    val versions:List<String> get()=(listOf("Android 13","Android 14","Android 15","Android 16","Android 17")+detectedVersion).distinct()
    fun brand(c:Context)=prefs(c).getString("brand",null)?.takeIf{it in brands}?:detectedBrand
    fun version(c:Context)=prefs(c).getString("version",null)?.takeIf{it in versions}?:detectedVersion
    fun step(c:Context)=prefs(c).getInt("step",0).coerceIn(0,3)
    fun complete(c:Context)=prefs(c).getBoolean("complete",false)
    fun confirmBrand(c:Context,value:String){if(value in brands)prefs(c).edit().putString("brand",value).putInt("step",1).apply()}
    fun confirmVersion(c:Context,value:String){if(value in versions)prefs(c).edit().putString("version",value).putInt("step",2).apply()}
    fun confirmAccessibility(c:Context){if(VolumeHudService.isEnabled(c)&&VolumeHudService.isConnected())prefs(c).edit().putInt("step",3).apply()}
    fun finish(c:Context){if(step(c)==3&&VolumeHudService.isEnabled(c)&&VolumeHudService.isConnected())prefs(c).edit().putBoolean("complete",true).apply()}
    fun restart(c:Context){prefs(c).edit().putBoolean("complete",false).putInt("step",0).apply()}
    fun back(c:Context){prefs(c).edit().putInt("step",(step(c)-1).coerceAtLeast(0)).apply()}
    fun blurAvailable(c:Context)=Build.VERSION.SDK_INT>=31 && runCatching{(c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).isCrossWindowBlurEnabled}.getOrDefault(false)
    fun highRefresh(c:Context)=runCatching{(c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.supportedModes.any{it.refreshRate>=90f}}.getOrDefault(false)
    // Conservative starting values, not claims about firmware support.
    fun maxBlur(c:Context):Int=when(brand(c)){
        brands[2],brands[4],brands[5],brands[6],brands[9]->32
        else->48
    }.let{if(Build.VERSION.SDK_INT==33)minOf(it,32) else it}
    fun recommendedRadius(c:Context)=if(maxBlur(c)==32)18 else 24
    fun recommended(c:Context,previous:VolumeSettings):VolumeSettings=previous.copy(
        motion=0,glowStyle=0,stepHaptics=false,hudDuration=0
    ).rootlessLite()
    fun guidance(c:Context):String=when(brand(c)){
        brands[0]->"One UI: Accessibility > Installed apps. If the service stops, check Battery > Background usage limits."
        brands[2]->"HyperOS / MIUI: check Accessibility, app battery restrictions and background start settings if the service stops."
        brands[3],brands[4],brands[5]->"Check Accessibility and app battery / background activity settings if the service disconnects."
        brands[6],brands[9]->"Check Accessibility and background app management if the overlay stops."
        else->"Open Accessibility > Downloaded or installed apps. If the service stops, check the app's battery settings."
    }+" On Android 13 and newer, sideloaded apps may require Allow restricted settings in App info."
}
