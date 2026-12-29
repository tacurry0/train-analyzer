package jp.tacurry.itsumono

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.*
import android.widget.*

internal fun Activity.lightSurface():Boolean =
    when(getSharedPreferences("display",0).getString("theme","light")){
        "system"->resources.configuration.uiMode and 48 != 32
        "dark"->false
        else->true
    }

internal fun Activity.applyGuideTheme(){
    setTheme(if(lightSurface())R.style.TrainTheme else R.style.TrainDark)
}

abstract class BoardActivity:Activity(){
    protected abstract fun back()
    private val light by lazy { lightSurface() }
    override fun attachBaseContext(base:android.content.Context){
        val scale=base.getSharedPreferences("display",0).getInt("scale",100)
        val cfg=android.content.res.Configuration(base.resources.configuration)
        cfg.fontScale*=scale/100f
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }
    override fun onCreate(state:android.os.Bundle?){
        applyGuideTheme()
        super.onCreate(state)
    }
    protected val accent get()=if(light)0xff105bc5.toInt() else 0xff90bbff.toInt()
    protected val muted get()=if(light)0xff506074.toInt() else 0xffafbecf.toInt()
    protected val mainText get()=if(light)0xff142438.toInt() else Color.WHITE
    protected val surface get()=if(light)Color.WHITE else 0xff111923.toInt()
    protected val secondary get()=if(light)0xfff4f6f9.toInt() else 0xff1c2735.toInt()
    protected val onAccent get()=if(light)Color.WHITE else ink
    protected lateinit var toolbar:LinearLayout
    protected fun action(glyph:String,desc:String,click:()->Unit){
        toolbar.addView(button(glyph,false,click).apply{
            textSize=if(glyph.length>1)14f else 22f;contentDescription=desc;setTextColor(accent);setBackgroundColor(Color.TRANSPARENT)
            setPadding(0,0,0,0)
        },dp(if(glyph.length>2)64 else 48),dp(48))
    }
    protected val ink=0xff10233b.toInt()
    protected fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    protected fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    protected fun LinearLayout.divider(){
        val line=View(context)
        line.setBackgroundColor(if(light)0xffdce2e9.toInt() else 0xff324052.toInt())
        addView(line,-1,dp(1).coerceAtLeast(1))
    }
    protected fun markDay(b:Button,checked:Boolean) {
        b.isSelected=checked
        b.setTextColor(if(checked)accent else muted)
        b.paintFlags=if(checked)b.paintFlags or Paint.UNDERLINE_TEXT_FLAG
            else b.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
    }
    protected fun stack()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    protected fun row()=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
    protected fun LinearLayout.gap(n:Int=12){addView(Space(context),dp(n),dp(n))}
    protected fun LinearLayout.fill(v:View){addView(v,LinearLayout.LayoutParams(0,-2,1f))}
    protected fun button(label:String,primary:Boolean=false,action:()->Unit)=Button(this).apply{
        isAllCaps=false;text=label;textSize=15f;typeface=if(primary)Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setTextColor(if(primary)onAccent else accent)
        stateListAnimator=null
        elevation=0f
        background=RippleDrawable(ColorStateList.valueOf((accent and 0xffffff) or 0x21000000),
            ColorDrawable(if(primary)accent else Color.TRANSPARENT),ColorDrawable(Color.WHITE))
        setPadding(dp(8),dp(9),dp(8),dp(9));minHeight=dp(46);minimumWidth=0;minWidth=0
        setOnClickListener{action()}
    }
    protected fun label(s:String,size:Int=14,col:Int=muted,bold:Boolean=false)=TextView(this).apply{
        text=s;textSize=size.toFloat();setTextColor(col)
        if(bold)typeface=Typeface.DEFAULT_BOLD
        setLineSpacing(dp(3).toFloat(),1f)
    }
    protected fun LinearLayout.dockLast(){
        val scroll=parent as? ScrollView ?:return
        val root=scroll.parent as? LinearLayout ?:return
        val action=getChildAt(childCount-1)
        removeView(action)
        root.addView(action,LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(16),dp(6),dp(16),dp(10))})
    }
    private fun selectTab(key:String){
        if(callingPackage==packageName)setResult(RESULT_OK,android.content.Intent().putExtra("tab",key))
        else startActivity(android.content.Intent(this,MainActivity::class.java).putExtra("tab",key))
        finish()
    }
    protected fun page(title:String,tab:String?=null):LinearLayout{
        val root=stack().apply{insetSystemBars();setBackgroundColor(surface)}
        val top=row()
        top.setPadding(dp(4),dp(4),dp(8),dp(4))
        toolbar=top
        action("‹","戻る"){if(tab==null)back() else finish()}
        top.fill(label(title,18,mainText,true))
        root.addView(top)
        root.divider()
        val body=stack().apply{setPadding(dp(18),dp(18),dp(18),dp(24))}
        root.addView(ScrollView(this).apply{addView(body)},LinearLayout.LayoutParams(-1,0,1f))
        if(tab!=null){
            val mini=label("",14,mainText,true).apply{
                setPadding(dp(18),dp(8),dp(18),dp(8));setBackgroundColor(secondary)
                setOnClickListener{selectTab("trip")}
            }
            root.addView(mini,-1,-2)
            fun render(){
                val trip=RideService.snapshot
                mini.visibility=if(trip==null)View.GONE else View.VISIBLE
                if(trip!=null)mini.text=trip.optString("title")+"　⌃\n"+trip.optString("short")
            }
            render()
            root.post(object:Runnable{
                override fun run(){if(root.isAttachedToWindow){render();root.postDelayed(this,1500)}}
            })
            val bar=row().apply{setBackgroundColor(surface)}
            val titles=listOf("発車標","経路","お気に入り")
            listOf("byStation","byRoute","saved").forEachIndexed{i,id->
                val button=label(titles[i],12,if(tab==id)accent else muted,tab==id).apply{
                    gravity=Gravity.CENTER;minHeight=dp(60);maxLines=1
                    setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                    val icon=listOf(R.drawable.tab_home,R.drawable.tab_route,R.drawable.tab_saved)[i]
                    if(icon!=0){
                        val image=getDrawable(icon)?.mutate()
                        image?.setTint(currentTextColor)
                        setCompoundDrawablesWithIntrinsicBounds(null,image,null,null)
                        compoundDrawablePadding=dp(4)
                    }
                    isSelected=tab==id
                    setOnClickListener{if(id!=tab)selectTab(id)}
                }
                bar.fill(button)
            }
            root.divider()
            root.addView(bar,-1,-2)
        }
        setContentView(root)
        return body
    }
}
