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
    private val day=a.lightSurface()
    private val paper=if(day)Color.WHITE else 0xff111923.toInt()
    private val ink=if(day)0xff142438.toInt() else Color.WHITE
    private val muted=if(day)0xff506074.toInt() else 0xffafbecf.toInt()
    private val blue=if(day)0xff105bc5.toInt() else 0xff90bbff.toInt()
    private fun dp(n:Int)=(a.resources.displayMetrics.density*n).toInt()
    private fun column()=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
    private fun label(value:String,size:Int=15)=TextView(a).apply{
        text=value;textSize=size.toFloat();setTextColor(ink)
        setPadding(dp(14),dp(8),dp(14),dp(8))
    }
    private fun button(value:String,click:()->Unit)=Button(a).apply{
        text=value;isAllCaps=false;textSize=14f;minHeight=dp(46)
        setTextColor(blue);stateListAnimator=null;elevation=0f;setBackgroundColor(Color.TRANSPARENT);setOnClickListener{click()}
    }
    private fun toast(s:String)=Toast.makeText(a,s,Toast.LENGTH_SHORT).show()
    fun active(pos:Int?=null){
        val saved=RideJournal.active(a)?:return toast("案内中の経路がありません")
        val plan=AlertPlan.decode(saved.optString("plan"))?:return
        val f=saved.getJSONObject("frame")
        val i=f.optInt("index")
        val focus=pos?:if(f.optBoolean("aboard")&&i<plan.legs.lastIndex)i+1 else i
        val now=System.currentTimeMillis()
        val leg=plan.legs.getOrNull(focus)?:return
        val target=when(focus){
            i->f.optJSONObject("train")
            i+1->f.optJSONObject("confirm")?:f.optJSONArray("choices")?.optJSONObject(0)
            else->f.optJSONObject("rides")?.optJSONObject(focus.toString())
        }?.departure()
        val min=AlertStore.prefs(a).getInt("transfer:"+leg.station,plan.transfer)
        val after=if(focus==i+1&&f.optBoolean("aboard"))f.optJSONObject("train")?.departure()?.arrival?.plus(min) else null
        val candidates=RideJournal.candidates(a,leg,now).toMutableList()
        for(t in listOfNotNull(target)+f.optJSONArray("choices")?.objects().orEmpty().filter{focus==i+1}.map{it.departure()}){
            if(!t.cancelled&&t.depart>=minute(now)-180&&candidates.none{it.first.key==t.key})
                candidates.add(t.onBoardAt(now) to JSONObject())
        }
        val trains=candidates.sortedBy{it.first.depart}
        val rows=org.json.JSONArray()
        trains.forEachIndexed{j,(t,x)->
            val past=t.depart<minute(now)||x.optBoolean("leftStation")||t.key==target?.key&&focus==i+1&&f.has("confirm")
            rows.put(t.record().put("index",j).put("past",past).put("selected",t.key==target?.key)
                .put("blocked",!past&&after!=null&&t.depart<after)
                .put("recorded",x.has("pastDelay")).put("historyLoc",x.optString("historyLoc"))
                .put("historyAt",x.optLong("historyAt")))
        }
        val data=JSONObject().put("title",leg.station+"駅").put("subtitle",leg.line.name+"　"+leg.legTitle())
            .put("rows",rows).put("clock",minute(now))
        a.showChoices(data){idx->
            if(idx<0)pick(plan,focus,minute(System.currentTimeMillis()),saved,manualOnly=true)
            else if(rideDay(now)==rideDay(System.currentTimeMillis())&&idx in trains.indices){
                val t=trains[idx].first
                val past=rows.getJSONObject(idx).getBoolean("past")
                if(!past&&t.depart<minute(System.currentTimeMillis()))active(focus)
                else selectTrain(plan,focus,saved,t,past)
            }
        }
    }
    fun selectTrain(plan:AlertPlan,pos:Int,saved:JSONObject?,t:Departure,boarded:Boolean){
        val now=System.currentTimeMillis()
        val live=RideJournal.active(a)
        if(saved!=null&&(live?.optString("plan")!=saved.optString("plan")||
            live.getJSONObject("frame").optInt("index")!=saved.getJSONObject("frame").optInt("index")))
            return toast("案内が変わりました。もう一度選んでください")
        if(t.cancelled||t.depart<minute(now)-180||boarded&&t.depart>minute(now))return toast("時刻を確認してください")
        fun send(){
            val intent=Intent(a,RideService::class.java).setAction(if(saved==null)"start" else "choose")
                .putExtra("leg",pos).putExtra("train",t.record().toString()).putExtra("boarded",boarded)
            if(saved==null)intent.putExtra("plan",plan.encode())
            a.beginRide(intent)
        }
        if(saved==null&&live!=null)AlertDialog.Builder(a).setTitle("案内を切り替えますか？")
            .setMessage("現在の案内は移動履歴に残ります。").setPositiveButton("切り替える"){_,_->send()}
            .setNegativeButton("戻る",null).show()
        else send()
    }
    @JvmOverloads fun pick(plan:AlertPlan,start:Int,time:Int,saved:JSONObject?=null,seed:Departure?=null,manualOnly:Boolean=false){
        val f=saved?.getJSONObject("frame")
        var pos=start.coerceIn(plan.legs.indices)
        var clock=time
        val main=column().apply{setBackgroundColor(paper)}
        val tabs=LinearLayout(a)
        val list=column()
        val scroll=ScrollView(a).apply{addView(list)}
        val dialog=AlertDialog.Builder(a).setTitle("前後の便")
            .setView(main).setNegativeButton("閉じる",null).create()
        fun taken(i:Int)=f?.optJSONObject("rides")?.optJSONObject(i.toString())?.departure()
        fun submit(t:Departure,boarded:Boolean){
            dialog.dismiss()
            selectTrain(plan,pos,saved,t,boarded)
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
        if(manualOnly){manual();return}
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
        var choicesEmpty=false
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
            choicesEmpty=choices.isEmpty()
            if(choicesEmpty)list.addView(label("記録がないときは発車時刻を手入力できます。"))
            val minimum=AlertStore.prefs(a).getInt("transfer:"+leg.station,plan.transfer)
            val suggestion=previous?.arrival?.let{arrival->choices.lastOrNull{it.first.depart in (arrival+minimum)..current&&
                it.first.validUntil>now&&it.first.validLocation()&&it.first.arrival?.let{end->end>=current}==true}?.first}
            var anchor:View?=null
            var divided=false
            for((t,raw)in choices){
                val past=t.depart<current||raw.optBoolean("leftStation")
                if(!divided&&!past){
                    list.addView(label("現在　"+hm(current),12).apply{setTextColor(blue)})
                    divided=true
                }
                val marked=t.key==confirmed?.key
                val highlight=marked||t.key==preferred?.key||t.key==suggestion?.key
                val row=column().apply{setBackgroundColor(paper)}
                val prefix=when{marked->"乗車済　";t.key==suggestion?.key->"候補　";else->""}
                val mainTime=clockPair(t.time,t.depart)
                val heading=label(prefix+mainTime+"　"+t.destination(),18).apply{
                    typeface=Typeface.DEFAULT_BOLD
                    setTextColor(when{highlight||t.depart!=t.time->blue;past->muted;else->ink})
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
                    more.setTextColor(blue)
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
                a.runOnUiThread{if(dialog.isShowing&&token==tag&&choicesEmpty)display()}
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
            if(x===active)detail.setPositiveButton("前後の便"){_,_->this@RidePicker.active()}
            else if(active==null&&rideDay(x.getLong("ts"))==rideDay(System.currentTimeMillis())&&System.currentTimeMillis()-x.getLong("ts")<180*MINUTE)
                detail.setPositiveButton("案内を再開"){_,_->RideJournal.reopen(a,x);a.beginRide(Intent(a,RideService::class.java).setAction("resume"))}
            detail.show()
        }
        panel.setNeutralButton("履歴を消す"){_,_->AlertDialog.Builder(a).setMessage("終了した移動と列車の観測履歴を削除しますか？")
            .setPositiveButton("削除"){_,_->RideJournal.clear(a)}.setNegativeButton("戻る",null).show()}.show()
    }
}
