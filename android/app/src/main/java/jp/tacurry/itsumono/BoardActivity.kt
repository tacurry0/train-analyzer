package jp.tacurry.itsumono

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*

abstract class BoardActivity:Activity(){
    protected abstract fun back()
    private val light by lazy {
        when(getSharedPreferences("display",0).getString("theme","system")){
            "dark"->false
            "light"->true
            else->resources.configuration.uiMode and 48 != 32
        }
    }
    override fun attachBaseContext(base:android.content.Context){
        val scale=base.getSharedPreferences("display",0).getInt("scale",100)
        val cfg=android.content.res.Configuration(base.resources.configuration)
        cfg.fontScale*=scale/100f
        super.attachBaseContext(base.createConfigurationContext(cfg))
    }
    override fun onCreate(state:android.os.Bundle?){
        if(light)setTheme(resources.getIdentifier("TrainLight","style",packageName).takeIf{it!=0}?:android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(state)
    }
    protected val accent get()=if(light)0xff145bbd.toInt() else 0xffffcd39.toInt()
    protected val muted get()=if(light)0xff535f70.toInt() else 0xffbcc2cb.toInt()
    protected val mainText get()=if(light)0xff141f2b.toInt() else Color.WHITE
    protected val surface get()=if(light)Color.WHITE else 0xff1e2025.toInt()
    protected val secondary get()=if(light)0xffe6edf6.toInt() else 0xff303238.toInt()
    protected val onAccent get()=if(light)Color.WHITE else ink
    protected lateinit var toolbar:LinearLayout
    protected fun action(glyph:String,desc:String,click:()->Unit){
        toolbar.addView(button(glyph,false,click).apply{
            textSize=if(glyph.length>1)14f else 22f;contentDescription=desc;setTextColor(accent);setBackgroundColor(Color.TRANSPARENT)
            setPadding(0,0,0,0)
        },dp(if(glyph.length>1)72 else 48),dp(48))
    }
    protected val ink=0xff0b141d.toInt()
    protected fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    protected fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    protected fun panel(color:Int,r:Int=12)=GradientDrawable().also{it.setColor(color);it.cornerRadius=dp(r).toFloat()}
    protected fun stack()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    protected fun row()=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
    protected fun LinearLayout.gap(n:Int=12){addView(Space(context),dp(n),dp(n))}
    protected fun LinearLayout.fill(v:View){addView(v,LinearLayout.LayoutParams(0,-2,1f))}
    protected fun button(label:String,primary:Boolean=false,action:()->Unit)=Button(this).apply{
        isAllCaps=false;text=label;textSize=14f;typeface=Typeface.DEFAULT_BOLD
        setTextColor(if(primary)onAccent else mainText)
        background=panel(if(primary)accent else secondary,9)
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
        val root=stack().apply{insetSystemBars();setBackgroundColor(if(light)0xfff3f5f8.toInt() else 0xff121316.toInt())}
        val top=row()
        top.setPadding(dp(12),dp(10),dp(16),dp(10))
        toolbar=top
        action("‹","戻る"){if(tab==null)back() else finish()}
        top.fill(label(title,21,mainText,true))
        if(tab!=null&&tab!="bell")action("⚙","設定"){selectTab("preferences")}
        top.setBackgroundColor(0xff162739.toInt())
        for(i in 0 until top.childCount)(top.getChildAt(i) as? TextView)?.setTextColor(Color.WHITE)
        root.addView(top)
        root.addView(View(this).apply{setBackgroundColor(0xffffcd39.toInt())},-1,dp(3))
        val body=stack().apply{setPadding(dp(16),dp(10),dp(16),dp(24))}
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
            val titles=listOf("発車標","経路","いつもの")
            listOf("byStation","byRoute","saved").forEachIndexed{i,id->
                val button=label(titles[i],11,if(tab==id)accent else muted,true).apply{
                    gravity=Gravity.CENTER;minHeight=dp(60);maxLines=1
                    setAutoSizeTextTypeUniformWithConfiguration(8,11,1,android.util.TypedValue.COMPLEX_UNIT_SP)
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
            root.addView(bar,-1,-2)
        }
        setContentView(root)
        return body
    }
}
