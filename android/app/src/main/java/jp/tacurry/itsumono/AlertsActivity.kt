package jp.tacurry.itsumono

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.widget.*
import java.time.LocalDate

class AlertsActivity:BoardActivity(){
    private var current="main"
    private var requested:(()->Unit)?=null
    private val white=Color.WHITE
    private val yellow=0xffffd566.toInt()
    private val grey=0xff172330.toInt()
    private fun LinearLayout.tile():LinearLayout{
        val v=stack().apply{background=panel(grey,14);setPadding(dp(14),dp(13),dp(14),dp(14))}
        addView(v,-1,-2);gap()
        return v
    }
    private fun LinearLayout.caption(s:String){
        addView(label(s,13,mint,true));gap(6)
    }
    private fun LinearLayout.wide(text:String,primary:Boolean=false,click:()->Unit){
        addView(button(text,primary,click),-1,-2)
    }
    private fun LinearLayout.pair(a:String,one:()->Unit,b:String,two:()->Unit){
        val line=row()
        line.fill(button(a,false,one));line.gap(8);line.fill(button(b,false,two))
        addView(line)
    }
    private fun settings(key:String?=null){
        val i=Intent(if(key==null)Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE,packageName)
        if(key!=null)i.putExtra(Settings.EXTRA_CHANNEL_ID,key)
        runCatching{startActivity(i)}.onFailure{startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName")))}
    }
    private fun ask(block:()->Unit){
        if(RailNotice.enabled(this)){block();return}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requested=block
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),14)
        }else settings()
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,permissions,results)
        if(code!=14)return
        val after=requested
        requested=null
        if(results.firstOrNull()==PackageManager.PERMISSION_GRANTED){
            AlertTimer.reschedule(this);after?.invoke()
        }else AlertDialog.Builder(this).setTitle("通知がオフです")
            .setMessage("通知を受け取るには、端末の設定から Train Analyzer の通知を許可してください。")
            .setNegativeButton("閉じる",null).setPositiveButton("設定を開く"){_,_->settings()}.show()
    }

    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        Boards.migrate(this)
        RailNotice.createChannels(this)
        val widget=intent.getIntExtra("widgetId",0)
        val ride=intent.getIntExtra("rideWidget",0)
        val profile=Profile.decode(intent.getStringExtra("boardProfile"))
        when{
            profile!=null->editor(AlertPlan(0,profile.label,listOf(profile.main)))
            widget>0->widgetPlan(widget)?.let{editor(it)}?:main()
            ride>0->{
                main()
                widgetPlan(ride)?.let{track(it)}
            }
            else->main()
        }
    }
    private val changed=SharedPreferences.OnSharedPreferenceChangeListener{_,key->
        if(current=="diagnostics"&&key in setOf("cloudStatus","received","lastPost")&&!isFinishing)diagnostics()
    }
    override fun onStart(){
        super.onStart()
        AlertStore.prefs(this).registerOnSharedPreferenceChangeListener(changed)
    }
    override fun onStop(){
        AlertStore.prefs(this).unregisterOnSharedPreferenceChangeListener(changed)
        super.onStop()
    }
    override fun onResume(){
        super.onResume()
        when(current){"main"->main();"diagnostics"->diagnostics()}
    }
    override fun back(){if(current=="main")finish() else main()}
    @Deprecated("Internal navigation")
    override fun onBackPressed()=back()

    private fun widgetPlan(id:Int):AlertPlan?{
        val w=Boards.profile(this,id)?:return null
        val c=w.active(System.currentTimeMillis()).copy(ready=0)
        return AlertPlan(0,w.label.ifBlank{c.station+"駅"},listOf(c),widget=id)
    }
    private fun routePlan(option:RouteOption)=AlertPlan(0,option.title,option.legs,transfer=RouteChoices.minimum,route=true,morning=Morning(alt=option.alternate))
    private fun track(p:AlertPlan,pins:List<String> = emptyList())=ask {
        if(!RailNotice.allowed(this,RailNotice.LIVE)){settings(RailNotice.LIVE);return@ask}
        runCatching{RideService.start(this,p,pins)}.onSuccess{
            toast("通知欄で案内を開始しました")
            window.decorView.postDelayed({if(!isFinishing&&!isDestroyed&&current=="main")main()},350)
        }.onFailure{toast("追跡を開始できません。通知設定をご確認ください")}
    }
    private fun main(){
        current="main"
        val body=page("通知センター")
        val now=System.currentTimeMillis()
        val all=AlertStore.all(this)
        if(!RailNotice.enabled(this)){
            val msg=body.tile()
            msg.addView(label("通知を許可してください",17,white,true));msg.gap(6)
            msg.addView(label("発車案内や遅れをロック画面と通知欄に表示します。",13));msg.gap()
            msg.wide("通知を許可",true){ask{main()}}
        }
        if(RideService.running){
            val tile=body.tile()
            tile.caption("●　移動中の案内")
            tile.wide("追跡を終了"){stopService(Intent(this,RideService::class.java));body.postDelayed({main()},250)}
        }
        RouteChoices.available.firstOrNull()?.takeIf{RouteChoices.hasCurrent}?.let{r->
            val card=body.tile()
            card.caption("表示中の経路")
            card.addView(label(r.title,21,white,true))
            card.addView(label(r.legs.joinToString("  ›  "){it.line.name},13))
            card.gap()
            card.pair("今から追跡",{track(routePlan(r),r.pins)},"通知を作成",{editor(routePlan(r))})
        }
        body.wide("＋  通知を追加",true){sources()}
        body.gap(8)
        body.addView(label("お出かけ前の見守りは、先行列車の遅れと到着への影響を調べます。",13))
        body.gap(20)
        body.caption("通知の予定　"+all.size)
        if(all.isEmpty()){
            body.addView(label("ウィジェットや保存した経路から通知を作れます。駅と方面だけでも設定できます。",14));body.gap(18)
        }
        for(original in all){
            val p=AlertStore.resolve(this,original,now)
            val card=body.tile()
            val header=row()
            val on=Switch(this).apply{
                isChecked=p.enabled
                contentDescription=p.title+"の通知"
                setOnClickListener{
                    val updated=original.copy(enabled=isChecked,pauseThrough=0)
                    AlertStore.put(this@AlertsActivity,updated)
                    if(isChecked)ask{main()}
                    main()
                }
            }
            val top=stack()
            top.addView(label(p.title,18,white,true))
            top.addView(label(p.type.label+"　"+p.dayLabel,13,muted))
            header.fill(top);header.addView(on)
            card.addView(header);card.gap(6)
            val at=p.next(now)
            val paused=p.pauseThrough>=dayKey(now)
            val timeLabel=if(p.type==AlertKind.LEAVE)" 発の便" else ""
            val timing=row()
            timing.addView(label(hm(p.time),30,if(p.enabled&&!paused)mint else muted,true))
            timing.fill(label(timeLabel+"　"+when{
                !p.enabled->"オフ"
                paused->"休止中"
                p.inWindow(now)?.let{AlertStore.state(this,p,it).optBoolean("departed")}==true->"本日終了"
                p.inWindow(now)!=null->"監視中"
                at!=null->"次回  "+timestamp(at)
                else->""
            },12,if(paused)yellow else muted))
            card.addView(timing)
            if(p.type==AlertKind.MORNING){
                card.addView(label("〜 "+hm(p.time+p.duration)+"　いつもの出発 "+hm(p.morning.leave)+
                    (if(p.morning.deadline>=0)"　希望 "+hm(p.morning.deadline)+"着" else ""),14,white,true))
                p.inWindow(now)?.let{
                    val s=AlertStore.state(this,p,it)
                    if(s.has("status"))card.addView(label(s.getString("status")+"　"+clock(maxOf(s.optLong("checked"),s.optLong("eventAt")))+" 時点",13,mint))
                }
            }
            card.addView(label(if(p.route)p.legs.joinToString(" ・ "){it.line.code+" "+it.destination()+"まで"} else p.first.boardTitle()+"\n"+p.first.line.direction(p.first.from,p.first.dir),13))
            card.gap()
            val buttons=row()
            buttons.fill(button("編集"){editor(original)})
            buttons.gap(6);buttons.fill(button("追跡"){track(p)})
            buttons.gap(6);buttons.fill(button("その他"){actions(original)})
            card.addView(buttons)
        }
        body.pair("通知履歴",{history()},"テスト・設定",{diagnostics()})
        body.gap()
        body.addView(label("時刻は日本時間です。通知の音と振動は「テスト・設定」から種類別に変更できます。",12))
    }
    private fun sources(){
        current="sources"
        val body=page("通知を追加")
        body.wide("駅・路線・方面から作成",true){
            startActivityForResult(Intent(this,WidgetActivity::class.java).setAction(Intent.ACTION_PICK),81)
        }
        body.gap(18)
        val ws=Boards.ids(this).toList().mapNotNull{widgetPlan(it)}
        if(ws.isNotEmpty()){
            body.caption("ウィジェット")
            for(p in ws){body.wide(p.title+"　"+p.first.line.name+"\n"+p.first.line.direction(p.first.from,p.first.dir)){editor(p)};body.gap(8)}
        }
        val routes=RouteChoices.available
        if(routes.isNotEmpty()){
            body.gap()
            body.caption(if(RouteChoices.hasCurrent)"表示中の経路" else "保存した経路")
            for((i,r) in routes.withIndex()){
                if(i==1&&RouteChoices.hasCurrent){body.gap();body.caption("保存した経路")}
                body.wide(r.title+"\n"+r.legs.joinToString(" › "){it.line.name}){editor(routePlan(r))}
                body.gap(8)
            }
        }else{body.addView(label("発車案内で経路を表示し、右上のベルから開くと経路を選べます。",13))}
    }
    @Deprecated("Widget station picker")
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(request==81&&result==RESULT_OK){
            Profile.decode(data?.getStringExtra("selection"))?.let{editor(AlertPlan(0,it.main.station+"駅",listOf(it.main)))}
        }
    }
    private fun actions(p:AlertPlan){
        val paused=p.pauseThrough>=dayKey(System.currentTimeMillis())
        val choices=arrayOf(if(p.type==AlertKind.MORNING)"今の状況を確認" else "今すぐ発車案内を確認",if(paused)"休止を解除" else "今日は通知しない","指定日まで休止","複製","削除")
        AlertDialog.Builder(this).setTitle(p.title).setItems(choices){_,i->
            when(i){
                0->ask{sendBroadcast(Intent(this,AlertReceiver::class.java).setAction("manual").putExtra("id",p.id));toast("運行状況を確認しています")}
                1->{AlertStore.put(this,p.copy(pauseThrough=if(paused)0 else dayKey(System.currentTimeMillis())));main()}
                2->{
                    val d=japan(System.currentTimeMillis()).toLocalDate()
                    val dialog=DatePickerDialog(this,{_,y,m,day->
                        AlertStore.put(this,p.copy(pauseThrough=LocalDate.of(y,m+1,day).toEpochDay()));main()
                    },d.year,d.monthValue-1,d.dayOfMonth)
                    dialog.datePicker.minDate=System.currentTimeMillis()-1000;dialog.show()
                }
                3->editor(p.copy(id=0,label=p.title+" コピー",pauseThrough=0),true)
                4->AlertDialog.Builder(this).setTitle("この通知を削除しますか？").setMessage(p.title)
                    .setNegativeButton("キャンセル",null).setPositiveButton("削除"){_,_->AlertStore.remove(this,p.id);main()}.show()
            }
        }.show()
    }
    private fun editor(input:AlertPlan,duplicate:Boolean=false){
        val p=if(input.id==0&&input.type==AlertKind.BOARD&&!duplicate)
            input.copy(type=AlertKind.MORNING,time=390,duration=80) else input
        current="edit"
        val body=page(if(p.id==0)"新しい通知" else "通知の編集")
        val top=body.tile()
        top.caption(if(p.widget!=0)"ウィジェットと連携" else if(p.route)"経路" else "発車標")
        for(c in p.legs)top.addView(label(c.line.code+"　"+c.legTitle(),16,white,true))
        val name=EditText(this).apply{setSingleLine();hint="通知名";setText(p.label)}
        top.addView(name)
        fun LinearLayout.select(label:String,choices:List<String>,index:Int):Spinner{
            caption(label)
            val selector=Spinner(this@AlertsActivity).apply{
                adapter=ArrayAdapter(this@AlertsActivity,android.R.layout.simple_spinner_dropdown_item,choices)
                setSelection(index.coerceIn(0,choices.lastIndex))
            }
            addView(selector,-1,dp(46));gap(8)
            return selector
        }
        fun LinearLayout.check(s:String,checked:Boolean):CheckBox{
            val cb=CheckBox(this@AlertsActivity).apply{text=s;isChecked=checked;textSize=14f}
            addView(cb);return cb
        }
        val schedule=body.tile()
        val type=schedule.select("通知の種類",AlertKind.values().map{it.label},p.type.ordinal)
        val timeTitle=label("",13,mint,true)
        schedule.addView(timeTitle);schedule.gap(6)
        var time=p.time
        val timeBtn=button(hm(time)){}
        timeBtn.textSize=28f
        timeBtn.setOnClickListener{TimePickerDialog(this,{_,h,m->time=60*h+m;timeBtn.text=hm(time)},time/60,time%60,true).show()}
        schedule.addView(timeBtn,-1,-2)
        schedule.gap()
        val days=p.days.toMutableSet()
        val week=row()
        "月火水木金土日".forEachIndexed{ i,ch->
            val day=i+1
            val b=button(ch.toString()){}
            b.setPadding(0,0,0,0)
            fun display(){
                val checked=day in days
                b.background=panel(if(checked)mint else 0xff263645.toInt(),7)
                b.setTextColor(if(checked)ink else muted);b.isSelected=checked
            }
            b.setOnClickListener{if(!days.add(day))days.remove(day);display()}
            display();if(i>0)week.gap(4);week.fill(b)
        }
        schedule.addView(week);schedule.gap(4)
        val skip=schedule.check("祝日は除外する",p.skip)
        val watch=body.tile()
        val w=p.morning
        watch.caption("お出かけ前の見守り")
        fun clockButton(value:Int):Button{
            val btn=button(hm(value)){}
            btn.tag=value
            btn.textSize=21f
            btn.setOnClickListener{
                val old=btn.tag as Int
                TimePickerDialog(this,{_,h,m->btn.tag=60*h+m;btn.text=hm(60*h+m)},old/60,old%60,true).show()
            }
            return btn
        }
        val until=clockButton((p.time+p.duration)%1440)
        val usual=clockButton(w.leave)
        val span=row()
        val column=stack();val right=stack()
        column.caption("監視終了");right.caption("いつもの出発")
        column.addView(until,-1,-2);right.addView(usual,-1,-2)
        span.fill(column);span.gap(8);span.fill(right);watch.addView(span)
        val hasTarget=p.first.to!=null
        val want=watch.check("到着希望時刻を設定",w.deadline>=0)
        val deadline=clockButton(if(w.deadline>=0)w.deadline else (w.leave+60)%1440)
        watch.addView(deadline,-1,-2)
        want.visibility=if(hasTarget)View.VISIBLE else View.GONE
        fun toggleDeadline(){deadline.visibility=if(hasTarget&&want.isChecked)View.VISIBLE else View.GONE}
        want.setOnClickListener{toggleDeadline()};toggleDeadline()
        if(w.alt.isNotEmpty())watch.addView(label("比較する別経路　"+w.alt.joinToString(" → "){it.line.name},13))
        watch.gap()
        val sense=watch.select("通知の感度",listOf("少しの遅れでも","標準","影響が大きいときだけ"),w.sensitivity)
        val more=stack()
        val expand=button("詳細設定　⌄"){}
        more.visibility=View.GONE
        expand.setOnClickListener{
            val open=more.visibility!=View.VISIBLE
            more.visibility=if(open)View.VISIBLE else View.GONE
            expand.text=if(open)"詳細設定　⌃" else "詳細設定　⌄"
        }
        watch.addView(expand,-1,-2);watch.addView(more)
        val thresholds=listOf(1,3,5,10)
        val trigger=more.select("遅れ始め",thresholds.map{it.toString()+"分以上"},thresholds.indexOf(p.threshold))
        val step=more.select("遅れの変化",thresholds.map{it.toString()+"分以上"},thresholds.indexOf(w.step))
        val sample=more.select("先行列車の分析",listOf("直近3本","直近5本","直近7本"),listOf(3,5,7).indexOf(w.count))
        val recover=more.check("回復したときも知らせる",w.recovery)
        val advance=more.check("早めの出発を提案",w.advance)
        val urgent=more.check("到着希望時刻を過ぎるときに警告",w.urgent)
        val normal=more.check("平常時も一度だけ知らせる",w.normal)
        if(!hasTarget){advance.visibility=View.GONE;urgent.visibility=View.GONE}
        var currentSense=w.sensitivity
        sense.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(a:AdapterView<*>?,v:View?,i:Int,id:Long){
                if(currentSense==i)return
                currentSense=i
                trigger.setSelection(listOf(0,1,3)[i]);step.setSelection(listOf(0,1,2)[i])
            }
            override fun onNothingSelected(a:AdapterView<*>?)=Unit
        }
        watch.gap(6)
        watch.addView(label(if(hasTarget)"乗れる便を比較して出発目安をお知らせします。先行便を使った試算は見込みと区別します。" else "先行列車の遅れを見守ります。出発の前倒し提案は経路から設定できます。",13))
        val condition=body.tile()
        val walk=EditText(this).apply{
            inputType=InputType.TYPE_CLASS_NUMBER
            setText(p.first.walk.toString());setSelectAllOnFocus(true)
        }
        condition.caption("駅までの時間（分）")
        condition.addView(walk)
        val leave=stack()
        val margins=listOf(0,1,2,3,5,10)
        val margin=leave.select("駅での余裕",margins.map{it.toString()+"分"},margins.indexOf(p.margin))
        val allow=leave.check("遅れを考慮して出発を遅らせる",p.allowDelay)
        leave.addView(label("遅れが回復すると予定より早く発車する場合があります。",12,yellow))
        condition.addView(leave)
        val regular=stack()
        condition.addView(regular)
        val counts=listOf(1,2,3)
        val count=regular.select("表示本数",counts.map{it.toString()+"本"},p.first.limit-1)
        val durations=listOf(15,30,60,90,120)
        val duration=regular.select("遅れを確認する時間",durations.map{it.toString()+"分間"},durations.indexOf(p.duration))
        val delay=regular.select("遅れのお知らせ",thresholds.map{it.toString()+"分以上"},thresholds.indexOf(p.threshold))
        val buffers=(listOf(0,3,5,10)+p.transfer).distinct().sorted()
        val transfer=if(p.legs.size>1)condition.select("最低乗り換え時間",buffers.map{it.toString()+"分"},buffers.indexOf(p.transfer)) else null
        val modes=listOf(0,1,2,5)
        val alarm=if(p.first.to!=null)condition.select("乗車中の降車・乗り換えアラーム",listOf("オフ","1駅前","2駅前","到着見込みの5分前"),modes.indexOf(p.alight)) else null
        val vib=if(alarm!=null)condition.check("降車アラームは振動のみ",p.vibrationOnly) else null
        if(alarm!=null)condition.addView(label("列車位置を確認できない場合は到着見込みを使います。停車駅の情報がない場合、途中の通過駅も数えます。",12))
        else condition.addView(label("降車アラームを使うには降車駅のある経路を選択してください。",12))
        fun update(){
            val mode=AlertKind.values()[type.selectedItemPosition.coerceAtLeast(0)]
            watch.visibility=if(mode==AlertKind.MORNING)View.VISIBLE else View.GONE
            regular.visibility=if(mode==AlertKind.MORNING)View.GONE else View.VISIBLE
            leave.visibility=if(mode==AlertKind.LEAVE)View.VISIBLE else View.GONE
            timeTitle.text=when(mode){
                AlertKind.MORNING->"監視を開始する時刻"
                AlertKind.BOARD->"発車案内を受け取る時刻"
                AlertKind.WATCH->"監視を開始する時刻"
                AlertKind.LEAVE->"乗りたい列車の発車時刻（以降の最初の便）"
            }
        }
        type.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(a:AdapterView<*>?,v:View?,i:Int,id:Long)=update()
            override fun onNothingSelected(a:AdapterView<*>?)=Unit
        }
        update()
        body.wide("保存して通知を有効にする",true){
            val minutes=walk.text.toString().toIntOrNull()?.takeIf{it in 0..60}?:return@wide toast("駅までの時間は0〜60分です")
            if(days.isEmpty())return@wide toast("曜日を選択してください")
            val c=p.first.copy(walk=minutes,ready=0,limit=counts[count.selectedItemPosition])
            val early=type.selectedItemPosition==AlertKind.MORNING.ordinal
            val length=((until.tag as Int)-time+1440)%1440
            val home=usual.tag as Int
            val by=if(hasTarget&&want.isChecked)deadline.tag as Int else -1
            if(early&&(length !in 1..240||(home-time+1440)%1440>=length))return@wide toast("監視は4時間以内で、いつもの出発時刻を含めてください")
            if(early&&((time-180+1440)%1440)+length>1440)return@wide toast("午前3時の営業日切り替えをまたがないように設定してください")
            if(early&&by>=0&&(by-home+1440)%1440 !in 1..720)return@wide toast("出発後12時間以内の到着希望時刻を指定してください")
            val morning=Morning(home,by,listOf(3,5,7)[sample.selectedItemPosition],thresholds[step.selectedItemPosition],
                sense.selectedItemPosition,recover.isChecked,advance.isChecked,urgent.isChecked,normal.isChecked,w.alt)
            val result=p.copy(id=if(p.id==0)AlertStore.newId(this) else p.id,label=name.text.toString().trim().take(40),
                enabled=true,pauseThrough=0,legs=listOf(c)+p.legs.drop(1),time=time,days=days.toSet(),skip=skip.isChecked,
                type=AlertKind.values()[type.selectedItemPosition],duration=if(early)length else durations[duration.selectedItemPosition],morning=morning,
                threshold=thresholds[if(early)trigger.selectedItemPosition else delay.selectedItemPosition],margin=margins[margin.selectedItemPosition],
                allowDelay=allow.isChecked,transfer=if(transfer!=null)buffers[transfer.selectedItemPosition] else p.transfer,
                alight=if(alarm!=null)modes[alarm.selectedItemPosition] else 0,vibrationOnly=vib?.isChecked?:true)
            AlertStore.put(this,result)
            main()
            ask{AlertTimer.reschedule(this);toast("通知を保存しました")}
        }
    }
    private fun history(){
        current="history"
        val body=page("通知履歴")
        val entries=AlertStore.history(this)
        if(entries.isEmpty())body.addView(label("まだ通知はありません"))
        for(o in entries){
            val card=body.tile()
            card.caption(timestamp(o.optLong("at")))
            card.addView(label(o.optString("title"),16,white,true));card.gap(6)
            card.addView(label(o.optString("body"),14))
        }
        if(entries.isNotEmpty())body.wide("履歴を消去"){
            AlertDialog.Builder(this).setMessage("履歴をすべて消去しますか？").setNegativeButton("キャンセル",null)
                .setPositiveButton("消去"){_,_->AlertStore.prefs(this).edit().remove("history").apply();history()}.show()
        }
    }
    private fun diagnostics(){
        current="diagnostics"
        val body=page("テスト・設定")
        val status=body.tile()
        val ok=RailNotice.enabled(this)
        status.caption("端末の設定")
        status.addView(label(if(ok)"●　通知はオンです" else "通知がオフです",17,if(ok)white else yellow,true))
        val db=AlertStore.prefs(this)
        val last=db.getLong("lastPost",0)
        val receipt=db.getLong("received",0)
        val exact=AlertTimer.exact(this)
        status.addView(label(if(exact)"時刻指定のアラームは有効です" else "アラームの許可がないため通知が遅れる場合があります。",13))
        status.addView(label("最終表示　"+if(last>0)timestamp(last) else "未表示",13))
        status.gap()
        status.pair("今すぐテスト",{ask{if(!RailNotice.test(this))settings(RailNotice.TEST) else diagnostics()}},"30秒後にテスト",{
            ask{AlertTimer.test(this);toast("テスト通知を予約しました")}
        })
        status.gap(8)
        status.wide("見守り通知の表示例"){ask{if(!RailNotice.previewMorning(this))settings(RailNotice.TEST)}}
        status.gap(8)
        status.wide("Android の通知設定"){settings()}
        if(!exact&&Build.VERSION.SDK_INT>=31){
            status.gap(8);status.wide("アラームの許可設定"){
                runCatching{startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))}.onFailure{toast("端末の設定でアラームを許可してください")}
            }
        }
        val display=body.tile()
        display.caption("移動中の通知")
        val native=db.getBoolean("nativeRide",false)
        display.addView(label(if(native)"Android 標準" else "駅の発車標",17,white,true))
        display.addView(label("発車標では接近図と乗り継ぎを表示します。ライブ アップデートを使う場合は Android 標準を選んでください。",13))
        display.gap(8)
        display.wide(if(native)"発車標に切り替える" else "Android 標準に切り替える"){
            db.edit().putBoolean("nativeRide",!native).apply()
            diagnostics()
        }
        val remote=body.tile()
        remote.caption("配信方法")
        remote.addView(label(CloudAlerts.status(this),15,white,true))
        remote.addView(label("最終プッシュ受信　"+if(receipt>0)timestamp(receipt) else "未受信",13))
        remote.addView(label("端末の予約通知はサーバー配信がオフでも動作します。通信や省電力設定により通知が遅れる場合があります。",12))
        remote.gap()
        val cloud=db.getBoolean("cloud",false)
        remote.wide(if(cloud)"サーバー配信をオフにする" else "サーバー配信を設定"){
            if(cloud){CloudAlerts.enable(this,false);diagnostics()}
            else AlertDialog.Builder(this).setTitle("遅延情報を受け取る")
                .setMessage("有効にすると、配信識別子、対象経路・別経路、曜日、出発・希望時刻、駅までの時間などをサーバーに登録します。列車の観測履歴は最大60分間、分析に使用します。端末の位置情報は使用しません。")
                .setNegativeButton("閉じる",null).setPositiveButton("有効にする"){_,_->ask{CloudAlerts.enable(this,true);diagnostics()}}.show()
        }
        remote.gap(8)
        if(cloud)remote.wide("配信状態を再確認"){
            db.edit().remove("cloudStatus").apply()
            CloudAlerts.sync(this,true)
        }
        body.caption("音・振動の変更")
        for((key,title) in RailNotice.names){
            body.wide(title+if(RailNotice.allowed(this,key))"　›" else "　オフ"){settings(key)}
            body.gap(6)
        }
    }
}
