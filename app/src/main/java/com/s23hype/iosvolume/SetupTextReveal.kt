package com.s23hype.iosvolume
import android.animation.ValueAnimator
import android.graphics.RenderEffect
import android.graphics.Shader
import android.view.View
import android.widget.TextView
/** Reveal full accessible text without changing its measured layout or content. */
internal object SetupTextReveal {
    fun play(view:TextView,delay:Long=0){
        if(!AppMotion.enabled())return
        view.alpha=0f;view.translationY=8f*view.resources.displayMetrics.density
        val animator=ValueAnimator.ofFloat(0f,1f).apply{
            duration=420L;startDelay=delay;interpolator=AppMotion.enterCurve
            addUpdateListener{
                val t=it.animatedValue as Float
                view.alpha=t;view.translationY=(1f-t)*8f*view.resources.displayMetrics.density
                val radius=(1f-t)*9f
                view.setRenderEffect(if(radius>.6f)RenderEffect.createBlurEffect(radius,radius,Shader.TileMode.CLAMP)else null)
            }
            addListener(object:android.animation.AnimatorListenerAdapter(){
                override fun onAnimationEnd(animation:android.animation.Animator){view.alpha=1f;view.translationY=0f;view.setRenderEffect(null)}
            })
        }
        view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){animator.cancel();v.removeOnAttachStateChangeListener(this)}
        })
        animator.start()
    }
}
