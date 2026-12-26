package jp.tacurry.itsumono

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import kotlin.concurrent.thread

/** Used from the ongoing notification, the timetable, and saved journeys. */
internal class RidePicker(private val a:MainActivity){
    private fun dp(n:Int)=(a.resources.displayMetrics.density*n).toInt()
    private fun column()=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
    private fun label(value:String,size:Int=15)=TextView(a).apply{
        text=value;textSize=size.toFloat();setTextColor(0xffe8edf4.toInt())
        setPadding(dp(14),dp(8),dp(14),dp(8))
    }
    private fun button(value:String,click:()->Unit)=Button(a).apply{
        text=value;isAllCaps=false;textSize=14f;minHeight=dp(46)
        setTextColor(0xffaad0ff.toInt());setBackgroundColor(0xff222c39.toInt());setOnClickListener{click()}
    }
    private fun toast(s:String)=Toast.makeText(a,s,Toast.LENGTH_SHORT).show()
    fun active(pos:Int?=null){
        val saved=RideJournal.active(a)?:return toast("案内中の経路がありません")
        val plan=AlertPlan.decode(saved.optString("plan"))?:return
        val f=saved.getJSONObject("frame")
        val i=f.optInt("index")
        val focus=pos?:if(f.optBoolean("aboard")&&i<plan.legs.lastIndex)i+1 else i
        pick(plan,focus,minute(System.currentTimeMillis()),saved)
    }
    fun pick(plan:AlertPlan,start:Int,time:Int,saved:JSONObject?=null,seed:Departure?=null){
        val f=saved?.getJSONObject("frame")
        var pos=start.coerceIn(plan.legs.indices)
        var clock=time
        val main=column().apply{setBackgroundColor(0xff121921.toInt())}
        val tabs=LinearLayout(a)
        val list=column()
        val scroll=ScrollView(a).apply{addView(list)}
        val dialog=AlertDialog.Builder(a).setTitle(if(saved!=null)"便を変更" else "乗った電車を選択")
            .setView(main).setNegativeButton("閉じる",null).create()
        fun taken(i:Int)=f?.optJSONObject("rides")?.optJSONObject(i.toString())?.departure()
        fun submit(t:Departure,boarded:Boolean){
            val current=RideJournal.active(a)
            if(saved!=null&&current?.optString("plan")!=saved.optString("plan"))return toast("案内が変わりました。もう一度選んでください")
            val msg=buildList{
                add(plan.legs[pos].legTitle())
                add(t.timeText()+" 発　"+t.destination())
                if(saved!=null&&pos<f!!.optInt("index"))add("ここから先の乗車記録を取り消して再計算します。")
                if(saved==null&&current!=null)add("現在の案内は履歴に保存します。")
                val before=taken(pos-1)
                if(before?.arrival!=null&&t.depart<before.arrival+AlertStore.prefs(a).getInt("transfer:"+plan.legs[pos].station,plan.transfer))
                    add("前の便からの乗換時間が設定より短くなります。")
            }
            AlertDialog.Builder(a).setTitle(if(boarded)"この電車に乗りましたか？" else "この便に変更しますか？")
                .setMessage(msg.joinToString("\n")).setNegativeButton("戻る",null)
                .setPositiveButton(if(boarded)"乗車した" else "この便を選ぶ"){_,_->
                    val i=Intent(a,RideService::class.java).setAction(if(saved==null)"start" else "choose")
                        .putExtra("leg",pos).putExtra("train",t.record().toString()).putExtra("boarded",boarded)
                    if(saved==null)i.putExtra("plan",plan.encode())
                    a.beginRide(i);dialog.dismiss()
                }.show()
        }
        fun chooseTime(initial:Int,done:(Int)->Unit){
            TimePickerDialog(a,{_,h,m->done((if(h<3)h+24 else h)*60+m)},initial/60%24,initial%60,true).show()
        }
        fun manual(){
            chooseTime(minOf(clock,minute(System.currentTimeMillis()))){depart->
                val now=minute(System.currentTimeMillis())
                if(depart !in maxOf(180,now-180)..now)return@chooseTime toast("過去3時間以内の発車時刻を選んでください")
                val leg=plan.legs[pos]
                fun use(arrival:Int?){submit(Departure(depart,depart,arrival,"手入力",leg.destination(),"",true,number="manual"),true)}
                if(leg.to==null)use(null) else{
                    AlertDialog.Builder(a).setTitle(leg.destination()+"の到着見込み")
                        .setMessage(hm(depart)+"発　手入力の便は位置・遅れを取得できません。")
                        .setPositiveButton("到着時刻を入力"){_,_->chooseTime(depart+5){arr->
                            if(arr>=depart)use(arr) else toast("発車後の時刻を選んでください")
                        }}.setNegativeButton("戻る",null).show()
                }
            }
        }
        val tools=LinearLayout(a)
        val timeButton=button(""){}
        tools.addView(timeButton,LinearLayout.LayoutParams(0,-2,1f))
        val manualButton=button("時刻を手入力"){manual()}
        tools.addView(manualButton,LinearLayout.LayoutParams(0,-2,1f))
        val rail=HorizontalScrollView(a).apply{addView(tabs)}
        if(plan.legs.size>1)main.addView(rail)
        main.addView(tools);main.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        main.minimumHeight=dp(320)
        val title=label("",15)
        main.addView(title,0)
        var token=0
        fun display(){
            val leg=plan.legs[pos]
            val now=System.currentTimeMillis()
            val current=minute(now)
            val confirmed=taken(pos)
            val previous=taken(pos-1)
            val preferred=if(pos==start)seed else null
            val choices=RideJournal.candidates(a,leg,now).toMutableList()
            val records=listOfNotNull(confirmed,preferred,
                if(pos==f?.optInt("index"))f.optJSONObject("train")?.departure() else null,
                if(pos==f?.optInt("index")?.plus(1))f.optJSONObject("confirm")?.departure() else null)
            for(t in records)if(choices.none{it.first.key==t.key})choices.add(t to JSONObject())
            choices.sortBy{it.first.depart}
            title.text=leg.line.name+"　"+leg.legTitle()
            timeButton.text=hm(clock)+" 頃　変更"
            list.removeAllViews()
            if(choices.isEmpty())list.addView(label("記録がないときは発車時刻を手入力できます。"))
            val minimum=AlertStore.prefs(a).getInt("transfer:"+leg.station,plan.transfer)
            val suggestion=previous?.arrival?.let{arrival->choices.lastOrNull{it.first.depart in (arrival+minimum)..current&&
                it.first.validUntil>now&&it.first.validLocation()&&it.first.arrival?.let{end->end>=current}==true}?.first}
            var anchor:View?=null
            var divided=false
            for((t,raw)in choices){
                val past=t.depart<current||raw.optBoolean("leftStation")
                if(!divided&&!past){
                    list.addView(label("現在　"+hm(current),12).apply{setTextColor(0xffa6cbff.toInt())})
                    divided=true
                }
                val marked=t.key==confirmed?.key
                val highlight=marked||t.key==preferred?.key||t.key==suggestion?.key
                val row=column().apply{setBackgroundColor(if(highlight)0xff223b59.toInt() else if(past)0xff171e26.toInt() else 0xff0b0f14.toInt())}
                val prefix=when{marked->"乗車済　";t.key==suggestion?.key->"候補　";else->""}
                val mainTime=clockPair(t.time,t.depart)
                val heading=label(prefix+mainTime+"　"+t.destination(),18).apply{
                    typeface=Typeface.DEFAULT_BOLD
                    setTextColor(if(t.depart!=t.time)0xffffda66.toInt() else if(past&&!highlight)0xffcad1db.toInt() else Color.WHITE)
                }
                row.addView(heading)
                val detail=buildList{
                    add(t.kind)
                    if(t.arrival!=null)add(leg.destination()+" "+t.arrivalLabel())
                    if(past&&t.number!="manual")add(if(raw.has("pastDelay")||t.delayKnown)"記録" else "時刻表")
                }
                row.addView(label(detail.joinToString("　"),13).apply{setPadding(dp(14),0,dp(12),dp(9))})
                val log=raw.optJSONArray("log")?.objects().orEmpty()
                if(log.isNotEmpty()){
                    val more=label("位置・遅れの履歴　›",12)
                    more.setTextColor(0xffa6cbff.toInt())
                    more.setOnClickListener{
                        val lines=log.asReversed().map{x->hm(minute(x.getLong("at")))+"　"+x.optString("loc")+"　"+
                            when(val d=x.optInt("delay",-1)){-1->"未確認";0->"定刻";else->d.toString()+"分遅れ"}}
                        AlertDialog.Builder(a).setTitle(hm(t.time)+"発　観測履歴").setItems(lines.toTypedArray(),null)
                            .setNegativeButton("閉じる",null).show()
                    }
                    row.addView(more)
                }
                row.setOnClickListener{submit(t,past||t.depart<=minute(System.currentTimeMillis()))}
                list.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(1)})
                if(anchor==null&&t.depart>=clock)anchor=row
            }
            scroll.post{scroll.scrollTo(0,((anchor?.top?:list.height)-dp(88)).coerceAtLeast(0))}
        }
        fun load(){
            val leg=plan.legs[pos]
            val tag=++token
            for(i in plan.legs.indices)tabs.getChildAt(i).alpha=if(pos==i)1f else .65f
            val tab=tabs.getChildAt(pos)
            rail.post{rail.smoothScrollTo(tab.left,0)}
            display()
            thread{
                runCatching{AlertData.fetch(plan.copy(legs=listOf(leg),type=AlertKind.BOARD),true,a.applicationContext)}
                a.runOnUiThread{if(dialog.isShowing&&token==tag&&scroll.scrollY==0)display()}
            }
        }
        for((idx,leg)in plan.legs.withIndex()){
            tabs.addView(button((if(taken(idx)!=null)"✓ " else "")+leg.station){pos=idx;clock=taken(pos)?.depart?:minute(System.currentTimeMillis());load()})
        }
        timeButton.setOnClickListener{chooseTime(clock){clock=it;display()}}
        dialog.show()
        main.layoutParams=main.layoutParams.apply{height=(a.resources.displayMetrics.heightPixels*.55f).toInt()}
        load()
    }
    fun archive(){
        val active=RideJournal.active(a)
        val items=listOfNotNull(active)+RideJournal.archive(a)
        val labels=items.map{x->(if(x===active)"案内中　" else "")+timestamp(x.getLong("ts"))+"　"+AlertPlan.decode(x.getString("plan"))!!.title}
        val panel=AlertDialog.Builder(a).setTitle("移動履歴　7日間").setNegativeButton("閉じる",null)
        if(items.isEmpty())panel.setMessage("移動履歴はありません")
        else panel.setItems(labels.toTypedArray()){_,i->
            val x=items[i]
            val p=AlertPlan.decode(x.getString("plan"))?:return@setItems
            val f=x.getJSONObject("frame")
            val rows=p.legs.mapIndexed{j,l->
                val t=f.getJSONObject("rides").optJSONObject(j.toString())?.departure()
                l.legTitle()+"\n"+(t?.let{it.timeText()+"発　"+it.arrivalLabel()}?:"乗車未確認")
            }
            val detail=AlertDialog.Builder(a).setTitle(p.title).setMessage(rows.joinToString("\n\n")).setNegativeButton("閉じる",null)
            if(x===active)detail.setPositiveButton("便を変更"){_,_->this@RidePicker.active()}
            else if(active==null&&rideDay(x.getLong("ts"))==rideDay(System.currentTimeMillis())&&System.currentTimeMillis()-x.getLong("ts")<180*MINUTE)
                detail.setPositiveButton("案内を再開"){_,_->RideJournal.reopen(a,x);a.beginRide(Intent(a,RideService::class.java).setAction("resume"))}
            detail.show()
        }
        panel.setNeutralButton("履歴を消す"){_,_->AlertDialog.Builder(a).setMessage("終了した移動と列車の観測履歴を削除しますか？")
            .setPositiveButton("削除"){_,_->RideJournal.clear(a)}.setNegativeButton("戻る",null).show()}.show()
    }
}
