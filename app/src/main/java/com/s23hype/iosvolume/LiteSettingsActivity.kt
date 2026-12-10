package com.s23hype.iosvolume

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*

/** Lightweight settings dashboard. No legacy root-only or simulated live-glass controls. */
class LiteSettingsActivity:Activity(){
    private val ink=0xfff4f5f7.toInt()
    private val muted=0xffa5aab7.toInt()
    private val accent=0xffb6d4ff.toInt()
    private lateinit var content:LinearLayout
    private lateinit var scroll:ScrollView
    private lateinit var navigation:LinearLayout
    private var setupContinue:Button?=null
    private var setupConnection:TextView?=null
    private var invite:AlertDialog?=null
    private val navButtons=ArrayList<Button>()
    private lateinit var status:TextView
    private lateinit var blurStatus:TextView
    private lateinit var test:Button
    private var blurSwitch:Switch?=null
    private var windowBlurSwitch:Switch?=null
    private var syncingBlurSwitches=false
    private var captureStatus:TextView?=null
    private var cfg=VolumeSettings()
    private var page=0
    private val handler=Handler(Looper.getMainLooper())
    private var dashboardReady=false
    private val poll=object:Runnable{override fun run(){if(dashboardReady)runCatching{refresh()}.onFailure{android.util.Log.w("iOSVolumeLite","Status refresh failed",it)};handler.postDelayed(this,800)}}
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun card(color:Int=0xff101218.toInt(),radius:Int=26)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(radius).toFloat();setStroke(dp(1),0xff272a33.toInt())
    }
    private fun ripple(color:Int)=RippleDrawable(ColorStateList.valueOf(0x25ffffff),card(color,18),null)
    private fun text(s:String,size:Float=14f,color:Int=ink,bold:Boolean=false)=TextView(this).apply{
        text=s;textSize=size;setTextColor(color);setLineSpacing(dp(3).toFloat(),1f)
        if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    private fun stack()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun add(parent:LinearLayout,v:View,margin:Int=8,height:Int=-2){
        parent.addView(v,LinearLayout.LayoutParams(-1,if(height<0)height else dp(height)).apply{topMargin=dp(margin)})
    }
    private fun section(title:String,subtitle:String=""):LinearLayout{
        val box=stack().apply{background=card();setPadding(dp(18),dp(16),dp(18),dp(16))}
        val titleView=text(title,19f,ink,true);box.addView(titleView)
        if(!DeviceProfile.complete(this))SetupTextReveal.play(titleView)
        if(subtitle.isNotEmpty()){
            val subtitleView=text(subtitle,13f,muted);add(box,subtitleView,5)
            if(!DeviceProfile.complete(this))SetupTextReveal.play(subtitleView,90)
        }
        add(content,box,14)
        return box
    }
    private fun button(label:String,primary:Boolean=false,click:()->Unit)=Button(this).apply{
        text=label;isAllCaps=false;textSize=15f;setTextColor(if(primary)Color.BLACK else ink)
        background=ripple(if(primary)accent else 0xff232630.toInt())
        minHeight=dp(48);minimumHeight=dp(48);setPadding(dp(14),dp(8),dp(14),dp(8))
        setOnClickListener{click()};AppMotion.press(this,.96f)
    }
    private fun toggle(parent:LinearLayout,label:String,checked:Boolean,change:(Boolean)->Unit):Switch{
        return Switch(this).apply{
            text=label;textSize=15f;setTextColor(ink);isChecked=checked;minHeight=dp(52)
            AmoledGlass.styleSwitch(this);setOnCheckedChangeListener{_,value->change(value)}
            add(parent,this,4);AppMotion.press(this,.98f)
        }
    }
    private fun choice(parent:LinearLayout,title:String,labels:List<String>,selected:Int,change:(Int)->Unit){
        add(parent,text(title,13f,muted,true),14)
        val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        val buttons=ArrayList<Button>()
        fun mark(i:Int){buttons.forEachIndexed{j,btn->btn.background=ripple(if(i==j)accent else 0xff232630.toInt());btn.setTextColor(if(i==j)Color.BLACK else ink)}}
        labels.forEachIndexed{i,label->
            val btn=button(label){mark(i);change(i)};btn.textSize=12f;btn.setPadding(dp(4),0,dp(4),0)
            buttons.add(btn);row.addView(btn,LinearLayout.LayoutParams(0,dp(48),1f).apply{marginEnd=dp(if(i<labels.lastIndex)6 else 0)})
        }
        mark(selected.coerceIn(0,labels.lastIndex));add(parent,row,6)
    }
    private fun slider(parent:LinearLayout,title:String,lower:Int,upper:Int,current:Int,unit:String="",change:(Int)->Unit){
        val label=text(title+"  ·  "+current+unit,14f,ink,true);add(parent,label,12)
        val bar=SeekBar(this).apply{
            val span=(upper-lower).coerceAtLeast(0)
            this.min=0;this.max=span;this.progress=(current.coerceIn(lower,upper)-lower).coerceIn(0,span)
            progressTintList=ColorStateList.valueOf(accent);thumbTintList=ColorStateList.valueOf(accent)
            contentDescription=title
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(v:SeekBar?,p:Int,fromUser:Boolean){label.text=title+"  ·  "+(p+lower)+unit;if(fromUser)change(p+lower)}
                override fun onStartTrackingTouch(v:SeekBar?){}
                override fun onStopTrackingTouch(v:SeekBar?){}
            })
        };add(parent,bar,4,42)
    }
    private fun update(next:VolumeSettings){cfg=next.rootlessLite();VolumeSettings.save(this,cfg)}
    private fun refresh(){
        if(!DeviceProfile.complete(this)){
            val connected=VolumeHudService.isEnabled(this)&&VolumeHudService.isConnected()
            setupContinue?.isEnabled=connected
            setupConnection?.text=if(connected)"●  Accessibility connected" else "○  Waiting for Accessibility"
            setupConnection?.setTextColor(if(connected)0xff8ce6b2.toInt() else muted)
            return
        }
        if(!::status.isInitialized || !::blurStatus.isInitialized)return
        val enabled=VolumeHudService.isEnabled(this)
        val connected=enabled && VolumeHudService.isConnected()
        status.text=if(connected)"●  Accessibility connected" else if(enabled)"◌  Connecting to Android" else "○  Accessibility off"
        status.setTextColor(if(connected)0xff8ce6b2.toInt()else 0xffffcf86.toInt())
        val supported=DeviceProfile.blurAvailable(this)
        blurStatus.text=when{
            RootlessOptions.capture(this)->"GPU window blur selected · see status below"
            !RootlessOptions.nativeBlur(this)->if(supported)"System blur available · switched off" else "System blur unavailable · solid fallback"
            !supported->"Android reports blur unavailable · solid fallback"
            VolumeHudService.nativeBlurRequestedNow()->"Blur request accepted · visual result depends on Android"
            else->"Native blur enabled · press a volume key or test it"
        }
        syncingBlurSwitches=true
        try{
            blurSwitch?.isChecked=RootlessOptions.nativeBlur(this)
            windowBlurSwitch?.isChecked=RootlessOptions.capture(this)
        }finally{syncingBlurSwitches=false}
        blurStatus.setTextColor(if(supported)accent else muted)
        captureStatus?.text="Window blur: "+VolumeHudService.windowBlurStatus()
        if(::test.isInitialized)test.isEnabled=connected
    }
    private fun launch(action:String){runCatching{startActivity(Intent(action))}.onFailure{Toast.makeText(this,"Settings unavailable",Toast.LENGTH_SHORT).show()}}
    private fun showHud(){if(!VolumeHudService.testHud{ok->if(!ok)Toast.makeText(this,"HUD unavailable",Toast.LENGTH_SHORT).show()})launch(Settings.ACTION_ACCESSIBILITY_SETTINGS)}
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        cfg=VolumeSettings.read(this).rootlessLite()
        try { buildDashboard(state);dashboardReady=true;android.util.Log.i("iOSVolumeLite","Dashboard initialized") }
        catch(e:Exception){showRecovery(e)}
        catch(e:LinkageError){showRecovery(e)}
    }
    private fun buildDashboard(state:Bundle?){
        window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK
        val root=stack().apply{setBackgroundColor(Color.BLACK)}
        root.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout());v.setPadding(b.left,b.top,b.right,b.bottom);i}
        val top=stack().apply{setPadding(dp(22),dp(12),dp(22),dp(6))}
        add(top,text("S23_HYPE   /   DEVICE EDITION",11f,accent,true),0)
        add(top,text("iOSVolume",34f,ink,true),3)
        root.addView(top,LinearLayout.LayoutParams(-1,-2))
        scroll=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
        content=stack().apply{setPadding(dp(18),dp(2),dp(18),dp(24))}
        scroll.addView(content,FrameLayout.LayoutParams(-1,-2));root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val nav=LinearLayout(this).apply{gravity=Gravity.CENTER;setPadding(dp(12),dp(5),dp(12),dp(10));background=card(0xff0b0d12.toInt(),22)}
        navigation=nav
        listOf("Home","Style","Controls","About").forEachIndexed{i,label->
            val tab=button(label){renderPage(i)}.apply{textSize=12f;setPadding(dp(2),0,dp(2),0)}
            navButtons.add(tab);nav.addView(tab,LinearLayout.LayoutParams(0,dp(48),1f).apply{marginEnd=dp(4)})
        }
        root.addView(nav,LinearLayout.LayoutParams(-1,-2));setContentView(root);root.requestApplyInsets()
        // DecorView is installed by setContentView; query insets only after attachment.
        root.post{
            if(!isDestroyed)runCatching{
                root.windowInsetsController?.setSystemBarsAppearance(0,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            }.onFailure{android.util.Log.w("iOSVolumeLite","Optional system bar styling unavailable",it)}
        }
        if(DeviceProfile.complete(this))renderPage(state?.getInt("page")?.coerceIn(0,3)?:0) else renderSetup()
    }
    private fun select(parent:LinearLayout,items:List<String>,initial:String):Spinner{
        val spinner=Spinner(this).apply{
            adapter=ArrayAdapter(this@LiteSettingsActivity,android.R.layout.simple_spinner_item,items).apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
            setSelection(items.indexOf(initial).coerceAtLeast(0))
            background=card(0xff232630.toInt(),16)
            setPadding(dp(12),0,dp(12),0)
        }
        add(parent,spinner,14,56)
        return spinner
    }
    private fun renderSetup(){
        navigation.visibility=View.GONE;content.removeAllViews();blurSwitch=null;windowBlurSwitch=null;captureStatus=null;setupContinue=null;setupConnection=null
        val step=DeviceProfile.step(this)
        val heading=section("Set up your device","STEP "+(step+1)+" OF 4")
        val progress=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        repeat(4){i->progress.addView(View(this).apply{background=card(if(i<=step)accent else 0xff252833.toInt(),4)},LinearLayout.LayoutParams(0,dp(5),1f).apply{marginEnd=dp(5)})}
        add(heading,progress,14)
        when(step){
            0->{
                val box=section("Choose your phone brand","Detected: "+DeviceProfile.detectedBrand+" · "+android.os.Build.MODEL)
                val selected=select(box,DeviceProfile.brands,DeviceProfile.brand(this))
                add(box,button("Confirm brand",true){DeviceProfile.confirmBrand(this,selected.selectedItem.toString());renderSetup()},18)
            }
            1->{
                val box=section("Choose Android version","Detected: "+DeviceProfile.detectedVersion+". Actual system capabilities always take priority.")
                val selected=select(box,DeviceProfile.versions,DeviceProfile.version(this))
                add(box,button("Confirm Android version",true){DeviceProfile.confirmVersion(this,selected.selectedItem.toString());renderSetup()},18)
            }
            2->{
                val box=section("Enable Accessibility",DeviceProfile.guidance(this))
                setupConnection=text("",15f,ink,true);add(box,setupConnection!!,14)
                add(box,button("Open Accessibility settings",true){launch(Settings.ACTION_ACCESSIBILITY_SETTINGS)},14)
                add(box,text("Enable iOSVolume, then return here. The service must be connected before continuing. It listens for volume keys. Optional GPU blur uses window screenshots only after separate opt-in; no node-tree reading.",13f,muted),10)
                setupContinue=button("Continue to community"){DeviceProfile.confirmAccessibility(this);renderSetup()};add(box,setupContinue!!,12)
            }
            3->{
                val box=section("You're almost ready","Your device profile is saved locally.")
                add(box,text(DeviceProfile.brand(this)+" · "+DeviceProfile.version(this),17f,accent,true),10)
                add(box,button("Open community popup",true){showCommunity()},14)
                rootCommunityPopup()
            }
        }
        if(step>0)add(content,button("Back"){invite?.dismiss();DeviceProfile.back(this);renderSetup()},18)
        scroll.scrollTo(0,0);refresh()
        if(AppMotion.enabled()){content.animate().cancel();content.alpha=.6f;content.translationY=dp(10).toFloat();content.animate().alpha(1f).translationY(0f).setDuration(240).setInterpolator(AppMotion.enterCurve).start()}
    }
    private fun rootCommunityPopup(){content.post{if(!isDestroyed && !DeviceProfile.complete(this) && DeviceProfile.step(this)==3)showCommunity()}}
    private fun showCommunity(){
        if(invite?.isShowing==true || isFinishing)return
        val box=stack().apply{background=card(0xff151923.toInt(),28);setPadding(dp(22),dp(22),dp(22),dp(18))}
        add(box,text("S23_HYPE",12f,accent,true),0)
        val headline=text("Welcome to the community",26f,ink,true);add(box,headline,8);SetupTextReveal.play(headline,70)
        val details=text("Join @s23_hype on Telegram for updates, new builds and feedback. Joining is optional.",14f,muted);add(box,details,10);SetupTextReveal.play(details,180)
        add(box,button("Open Telegram channel",true){WelcomeFlow.openChannel(this)},16)
        add(box,button("Continue to iOSVolume"){
            if(!VolumeHudService.isEnabled(this)||!VolumeHudService.isConnected()){
                invite?.dismiss();DeviceProfile.back(this);renderSetup()
            }else{
                DeviceProfile.finish(this);invite?.dismiss();renderPage(0)
            }
        },8)
        invite=AlertDialog.Builder(this).setView(box).setCancelable(false).create().also{it.show();it.window?.setBackgroundDrawableResource(android.R.color.transparent)}
        if(AppMotion.enabled()){box.alpha=0f;box.scaleX=.94f;box.scaleY=.94f;box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(280).setInterpolator(AppMotion.enterCurve).start()}
    }
    private fun renderPage(index:Int){
        try{renderPageContent(index)}catch(e:Exception){if(!dashboardReady)throw e else showRecovery(e)}
    }
    private fun renderPageContent(index:Int){
        if(!DeviceProfile.complete(this)){renderSetup();return}
        navigation.visibility=View.VISIBLE
        navButtons.forEachIndexed{i,v->v.background=ripple(if(i==index)accent else 0xff171a21.toInt());v.setTextColor(if(i==index)Color.BLACK else ink)}
        page=index;blurSwitch=null;windowBlurSwitch=null;captureStatus=null;content.removeAllViews()
        when(index){
            0->{
                val box=section("Your volume, your style","Rootless  •  1.4.4  /  Public Beta")
                add(box,text(DeviceProfile.brand(this)+"  ·  "+DeviceProfile.version(this),18f,accent,true),10)
                add(box,text("Actual device: "+android.os.Build.MODEL+" · "+DeviceProfile.detectedVersion+" · "+if(DeviceProfile.highRefresh(this))"High-refresh display" else "Standard refresh",12f,muted),6)
                add(box,button("Reconfigure device"){DeviceProfile.restart(this);renderSetup()},8)
                status=text("Checking Accessibility…",15f,ink,true);add(box,status,14)
                blurStatus=text("",13f,muted);add(box,blurStatus,5)
                add(box,button("Manage Accessibility",true){launch(Settings.ACTION_ACCESSIBILITY_SETTINGS)},14)
                test=button("Test real volume HUD"){showHud()};add(box,test,8)
                val blur=section("Native background blur","Optional Android compositor effect. GPU window blur is a separate mode below.")
                if(DeviceProfile.blurAvailable(this)){
                blurSwitch=toggle(blur,"Native screen blur (experimental)",RootlessOptions.nativeBlur(this)){if(!syncingBlurSwitches){RootlessOptions.set(this,"nativeBlur",it);refresh()}}
                add(blur,button("Enable and test native blur",true){
                    RootlessOptions.set(this,"nativeBlur",true);refresh();showHud()
                },8)
                add(blur,text("Blurs the whole background while the HUD is visible. Some devices disable this effect. No capsule-only refraction.",13f,muted),6)
                slider(blur,"Blur strength",8,DeviceProfile.maxBlur(this),RootlessOptions.blurRadius(this).coerceAtMost(DeviceProfile.maxBlur(this))," dp"){RootlessOptions.setBlurRadius(this,it)}
                }else{
                    add(blur,text("Unavailable on this device right now. Solid background is used; no fake live blur.",14f,muted),10)
                    add(blur,button("Check again"){renderPage(0)},8)
                }
                if(android.os.Build.VERSION.SDK_INT>=34){
                    val capture=section("GPU window blur","Real app background, no screen-sharing session. Android 14+.")
                    add(capture,text("Optional: Accessibility captures the active app window only while the volume panel is visible. Frames are blurred in memory. Android limits updates to about 3 FPS. Protected windows are not captured. No screenshots are saved or sent.",13f,muted),8)
                    windowBlurSwitch=toggle(capture,"Enable GPU window blur",RootlessOptions.capture(this)){on->
                        if(syncingBlurSwitches)return@toggle
                        if(!on){RootlessOptions.set(this,"windowBlur",false);refresh()}
                        else AlertDialog.Builder(this).setTitle("Allow live window blur?")
                            .setMessage("Use the Accessibility screenshot capability only while the volume panel is visible, to blur the current app window. No recordings or uploads. You may disable this at any time.")
                            .setNegativeButton("Cancel"){_,_->renderPage(0)}
                            .setPositiveButton("Enable"){_,_->RootlessOptions.set(this,"windowBlur",true);renderPage(0);showHud()}
                            .setOnCancelListener{renderPage(0)}.show()
                    }
                    toggle(capture,"Smooth blur transitions",RootlessOptions.smoothBlur(this)){RootlessOptions.set(this,"smoothBlur",it)}
                    add(capture,text("Smooth mode targets 60 Hz or higher display-paced transitions between real frames; it does not increase capture FPS. The status below measures real incoming frames and processing time.",12f,muted),6)
                    add(capture,button("Test GPU window blur"){if(RootlessOptions.capture(this))showHud()else Toast.makeText(this,"Enable window blur first",Toast.LENGTH_SHORT).show()},8)
                    captureStatus=text("Window blur: "+VolumeHudService.windowBlurStatus(),13f,accent);add(capture,captureStatus!!,8)
                    slider(capture,"Window blur strength",8,DeviceProfile.maxBlur(this),RootlessOptions.blurRadius(this).coerceAtMost(DeviceProfile.maxBlur(this))," dp"){RootlessOptions.setBlurRadius(this,it)}
                    add(capture,text("After updating, turn Accessibility off and back on if window capture is unavailable.",12f,muted),6)
                }
                val quick=section("Quick setup","Choose a layout, set colors and adjust motion.")
                add(quick,button("Apply recommended device settings"){update(DeviceProfile.recommended(this,cfg));RootlessOptions.setBlurRadius(this,DeviceProfile.recommendedRadius(this));Toast.makeText(this,"Recommended motion and blur strength applied",Toast.LENGTH_SHORT).show();renderPage(0)},8)
                add(quick,button("Customize volume bar"){renderPage(1)},8)
                add(quick,button("Volume behavior"){renderPage(2)},8)
            }
            1->{
                val layout=section("Layout","Separate portrait and landscape styles.")
                choice(layout,"Portrait",listOf("Vertical","Horizontal","Classic"),cfg.portraitBarStyle){update(cfg.copy(portraitBarStyle=it))}
                choice(layout,"Landscape",listOf("Vertical","Horizontal","Classic"),if(!cfg.horizontalBar)0 else if(cfg.portraitLandscape)2 else 1){update(cfg.copy(horizontalBar=it!=0,portraitLandscape=it==2))}
                choice(layout,"Vertical side",listOf("Left","Right"),if(cfg.right)1 else 0){update(cfg.copy(right=it==1))}
                slider(layout,"Vertical position",0,100,(cfg.height*100).toInt(),"%"){update(cfg.copy(height=it/100f))}
                slider(layout,"Portrait horizontal X",0,100,(cfg.portraitX*100).toInt(),"%"){update(cfg.copy(portraitX=it/100f))}
                slider(layout,"Portrait horizontal Y",0,100,(cfg.portraitY*100).toInt(),"%"){update(cfg.copy(portraitY=it/100f))}
                slider(layout,"Landscape horizontal X",0,100,(cfg.landscapePositionX*100).toInt(),"%"){update(cfg.copy(landscapeX=it/100f))}
                slider(layout,"Landscape horizontal Y",0,100,(cfg.landscapeY*100).toInt(),"%"){update(cfg.copy(landscapeY=it/100f))}
                val motion=section("Motion and color","Original spring renderer; no simulated background capture.")
                choice(motion,"Animation",listOf("Classic","Wave","Particles"),cfg.motion){update(cfg.copy(motion=it))}
                choice(motion,"Edge glow",listOf("Off","Ice","Aurora"),cfg.glowStyle){update(cfg.copy(glowStyle=it))}
                slider(motion,"Glow intensity",0,100,cfg.glowIntensity,"%"){update(cfg.copy(glowIntensity=it))}
                add(motion,button("Bar color"){pickColor("Bar color",cfg.fillColor){update(cfg.copy(fillColor=it))}},10)
                add(motion,button("Icon color"){pickColor("Icon color",cfg.iconColor){update(cfg.copy(iconColor=it,cyan=false))}},8)
                add(motion,button("Glow color"){pickColor("Glow color",cfg.customGlow){update(cfg.copy(customGlow=it))}},8)
                add(motion,button("Test real HUD",true){showHud()},12)
            }
            2->{
                val keys=section("Volume keys",DeviceProfile.guidance(this))
                toggle(keys,"Replace hardware volume keys",RootlessOptions.replaceKeys(this)){RootlessOptions.set(this,"replaceKeys",it)}
                add(keys,text("Passive mode may show Android's stock panel as well.",13f,muted),4)
                val behavior=section("Panel behavior")
                toggle(behavior,"Start compact",cfg.thinFirst){update(cfg.copy(thinFirst=it))}
                toggle(behavior,"Always full",cfg.keepFull){update(cfg.copy(keepFull=it))}
                toggle(behavior,"Show percentage",cfg.showPercent){update(cfg.copy(showPercent=it))}
                toggle(behavior,"Step haptics",cfg.stepHaptics){update(cfg.copy(stepHaptics=it))}
                toggle(behavior,"System volume in mixer",cfg.showSystemVolume){update(cfg.copy(showSystemVolume=it))}
                choice(behavior,"Visibility time",listOf("Default","3 sec","5 sec"),cfg.hudDuration){update(cfg.copy(hudDuration=it))}
                add(behavior,button("System sound settings"){launch(Settings.ACTION_SOUND_SETTINGS)},10)
            }
            3->{
                val about=section("iOSVolume Rootless","Created by s23_hype  •  Android 13+")
                add(about,text("No root, Shizuku or network permission. Optional GPU window blur processes only the active app window while the HUD is visible, with explicit opt-in. No screen-sharing session, storage, network, or node-tree reading.",14f,muted),10)
                add(about,button("Language"){UiText.choose(this)},10)
                add(about,button("Telegram @s23_hype"){WelcomeFlow.openChannel(this)},8)
                add(about,button("Licenses"){val t=runCatching{assets.open("licenses/credits.txt").bufferedReader().use{it.readText()}}.getOrDefault("See source repository for licenses.");AlertDialog.Builder(this).setTitle("Open source licenses").setMessage(t).setPositiveButton("Close",null).show()},8)
                add(about,button("App info"){runCatching{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+packageName))) }},8)
            }
        }
        scroll.scrollTo(0,0)
        refresh()
        if(AppMotion.enabled()){content.alpha=.5f;content.translationY=dp(8).toFloat();content.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(AppMotion.enterCurve).start()}
    }
    private fun showRecovery(error:Throwable){
        dashboardReady=false
        handler.removeCallbacks(poll)
        android.util.Log.e("iOSVolumeLite","Dashboard failed",error)
        // UI initialization errors must not change audio or blur preferences.
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(24),dp(40),dp(24),dp(24));setBackgroundColor(Color.BLACK)}
        panel.addView(TextView(this).apply{text="iOSVolume recovery";textSize=24f;setTextColor(Color.WHITE)})
        panel.addView(TextView(this).apply{text="The dashboard encountered a device-specific error. Your saved settings, including blur, are retained.\n"+error.javaClass.simpleName;setTextColor(Color.WHITE);setPadding(0,dp(12),0,dp(12))})
        panel.addView(Button(this).apply{text="Open classic settings";setOnClickListener{startActivity(Intent(this@LiteSettingsActivity,MainActivity::class.java))}})
        panel.addView(Button(this).apply{text="Accessibility settings";setOnClickListener{launch(Settings.ACTION_ACCESSIBILITY_SETTINGS)}})
        panel.addView(Button(this).apply{text="Test volume HUD";setOnClickListener{showHud()}})
        setContentView(panel)
    }
    private fun pickColor(title:String,current:Int,apply:(Int)->Unit){
        val input=EditText(this).apply{setSingleLine();hint="#RRGGBB or auto";setText(if(current==0)"auto" else String.format(java.util.Locale.US,"#%06X",current and 0xffffff))}
        val dialog=AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel",null).setPositiveButton("Apply",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            val value=input.text.toString().trim()
            val parsed=runCatching{if(value.equals("auto",true))0 else Color.parseColor(value)}.getOrNull()
            if(parsed==null)input.error="Use #RRGGBB or auto" else{apply(parsed);dialog.dismiss()}
        }};dialog.show()
    }
    override fun onResume(){super.onResume();cfg=VolumeSettings.read(this,cfg).rootlessLite();handler.removeCallbacks(poll);if(dashboardReady)poll.run()}
    override fun onPause(){handler.removeCallbacks(poll);super.onPause()}
    override fun onDestroy(){handler.removeCallbacks(poll);invite?.dismiss();invite=null;super.onDestroy()}
    override fun onSaveInstanceState(out:Bundle){out.putInt("page",page);super.onSaveInstanceState(out)}
}
