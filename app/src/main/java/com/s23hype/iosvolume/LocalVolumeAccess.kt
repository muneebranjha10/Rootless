package com.s23hype.iosvolume
import android.media.AudioManager
internal class LocalVolumeAccess(private val audio:AudioManager) {
    data class Range(val min:Int,val max:Int,val fine:Boolean=false)
    fun range(stream:Int):Range {val max=runCatching{audio.getStreamMaxVolume(stream)}.getOrDefault(1).coerceAtLeast(1);return Range(runCatching{audio.getStreamMinVolume(stream)}.getOrDefault(0).coerceIn(0,max),max)}
    fun read(stream:Int):Int?=runCatching{audio.getStreamVolume(stream)}.getOrNull()
    fun write(stream:Int,index:Int){val r=range(stream);audio.setStreamVolume(stream,index.coerceIn(r.min,r.max),0)}
}
