package com.s23hype.iosvolume

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/** Presentation-only crossfade. Does not synthesize motion or request extra screenshots.
 * Both inputs share the same pixel dimensions and screen crop. */
internal class BackdropTransition(private val view:View){
    private var previous:Bitmap?=null
    private var animation:ValueAnimator?=null
    private fun texture(b:Bitmap)=BitmapShader(b,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply{
        setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
    }
    fun update(next:Bitmap?,smooth:Boolean):Shader?{
        animation?.cancel();animation=null
        val old=previous
        previous=next
        if(next==null)return null
        val fresh=texture(next)
        if(!smooth||old==null||old===next||old.isRecycled||old.width!=next.width||old.height!=next.height||!AppMotion.enabled())return fresh
        return try{
            val blend=RuntimeShader("""
                uniform shader oldFrame;
                uniform shader newFrame;
                uniform float fraction;
                half4 main(float2 p) {
                    return mix(oldFrame.eval(p), newFrame.eval(p), fraction);
                }
            """.trimIndent())
            blend.setInputShader("oldFrame",texture(old))
            blend.setInputShader("newFrame",fresh)
            blend.setFloatUniform("fraction",0f)
            animation=ValueAnimator.ofFloat(0f,1f).apply{
                duration=220L
                interpolator=LinearInterpolator()
                addUpdateListener{
                    blend.setFloatUniform("fraction",it.animatedValue as Float)
                    view.postInvalidateOnAnimation()
                }
                start()
            }
            blend
        }catch(_:Exception){fresh}
    }
    fun clear(){animation?.cancel();animation=null;previous=null}
}
