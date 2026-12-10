package com.s23hype.iosvolume

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/** Vsync-paced temporal crossfade, independent of Accessibility capture frequency.
 * No synthetic motion or additional screenshot requests. */
internal class BackdropTransition(private val view:View){
    private var previous:Bitmap?=null
    private var animation:ValueAnimator?=null
    private var runtime:RuntimeShader?=null
    private var shaderFailed=false
    private fun texture(b:Bitmap)=BitmapShader(b,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP).apply{
        setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
    }
    private fun program():RuntimeShader=runtime?:RuntimeShader("""
        uniform shader oldFrame;
        uniform shader newFrame;
        uniform float fraction;
        half4 main(float2 p) {
            return mix(oldFrame.eval(p), newFrame.eval(p), fraction);
        }
    """.trimIndent()).also{runtime=it}
    fun update(next:Bitmap?,smooth:Boolean):Shader?{
        animation?.cancel();animation=null
        val old=previous
        previous=next
        if(next==null){runtime=null;return null}
        val fresh=texture(next)
        if(!smooth||old===next||shaderFailed||!AppMotion.enabled()){runtime=null;return fresh}
        return try{
            val blend=program()
            // The outer view maps the new frame to screen space. Normalize the old
            // sample into the same coordinates even when adaptive quality changes.
            val start:Shader=if(old!=null&&!old.isRecycled){
                texture(old).apply{setLocalMatrix(Matrix().apply{
                    setScale(next.width.toFloat()/old.width,next.height.toFloat()/old.height)
                })}
            }else{
                LinearGradient(0f,0f,1f,0f,GlassMaterial.WINDOW_PENDING_COLOR,
                    GlassMaterial.WINDOW_PENDING_COLOR,Shader.TileMode.CLAMP)
            }
            blend.setLocalMatrix(null)
            blend.setInputShader("oldFrame",start)
            blend.setInputShader("newFrame",fresh)
            blend.setFloatUniform("fraction",0f)
            animation=ValueAnimator.ofFloat(0f,1f).apply{
                // Cover most of the ~340 ms capture interval with display-paced updates.
                duration=if(old==null)150L else 300L
                interpolator=LinearInterpolator()
                addUpdateListener{
                    blend.setFloatUniform("fraction",it.animatedValue as Float)
                    view.postInvalidateOnAnimation()
                }
                addListener(object:android.animation.AnimatorListenerAdapter(){
                    override fun onAnimationEnd(a:android.animation.Animator){
                        blend.setFloatUniform("fraction",1f)
                        blend.setInputShader("oldFrame",fresh)
                        view.postInvalidateOnAnimation()
                    }
                })
                start()
            }
            blend
        }catch(_:Exception){shaderFailed=true;runtime=null;fresh}
    }
    fun clear(){animation?.cancel();animation=null;previous=null;runtime=null}
}
