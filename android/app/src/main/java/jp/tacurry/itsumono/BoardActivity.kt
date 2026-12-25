package jp.tacurry.itsumono

import android.app.Activity
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*

abstract class BoardActivity:Activity(){
    protected abstract fun back()
    protected val mint=0xff5ee5c0.toInt()
    protected val muted=0xffb9c8d6.toInt()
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
        setTextColor(if(primary)ink else Color.WHITE)
        background=panel(if(primary)mint else 0xff263645.toInt(),9)
        setPadding(dp(8),dp(9),dp(8),dp(9));minHeight=dp(46);minimumWidth=0;minWidth=0
        setOnClickListener{action()}
    }
    protected fun label(s:String,size:Int=14,col:Int=muted,bold:Boolean=false)=TextView(this).apply{
        text=s;textSize=size.toFloat();setTextColor(col)
        if(bold)typeface=Typeface.DEFAULT_BOLD
        setLineSpacing(dp(3).toFloat(),1f)
    }
    protected fun page(title:String):LinearLayout{
        val root=stack().apply{insetSystemBars()}
        val top=row()
        top.setPadding(dp(12),dp(10),dp(16),dp(10))
        top.addView(button("‹  戻る"){back()});top.gap()
        top.fill(label(title,19,Color.WHITE,true))
        root.addView(top)
        val body=stack().apply{setPadding(dp(16),dp(10),dp(16),dp(24))}
        root.addView(ScrollView(this).apply{addView(body)},-1,-1)
        setContentView(root)
        return body
    }
}
