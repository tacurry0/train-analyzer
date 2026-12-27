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
    private val white get()=mainText
    private val yellow get()=if(mainText==Color.WHITE)0xffffd566.toInt() else 0xff924900.toInt()
    private val grey get()=surface
    private fun LinearLayout.tile():LinearLayout{
        val v=stack().apply{background=panel(grey,14);setPadding(dp(14),dp(13),dp(14),dp(14))}
        addView(v,-1,-2);gap()
        return v
    }
    private fun LinearLayout.caption(s:String){
        addView(label(s,13,white,true));gap(6)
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
        val currentRoute=RouteChoices.available.firstOrNull()?.takeIf{RouteChoices.hasCurrent}
        when{
            intent.getStringExtra("entry")=="/android-ride"&&currentRoute!=null->{
                current="starting"
                page("移動案内").wide("案内を開始",true){track(routePlan(currentRoute),currentRoute.pins)}
                if(RideService.running)finish() else track(routePlan(currentRoute),currentRoute.pins)
            }
            intent.getStringExtra("entry")=="/android-plan"&&currentRoute!=null->{
                val kind=intent.getStringExtra("kind")
                if(kind==null)purpose(routePlan(currentRoute))
                else{requestedKind=AlertKind.valueOf(kind);create(routePlan(currentRoute))}
            }
            intent.getBooleanExtra("settings",false)->diagnostics()
            profile!=null->purpose(AlertPlan(0,profile.label,listOf(profile.main)))
            widget>0->widgetPlan(widget)?.let{purpose(it)}?:main()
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
    override fun back(){if(current=="main"||(current=="diagnostics"&&intent.getBooleanExtra("settings",false)))finish() else main()}
    @Deprecated("Internal navigation")
    override fun onBackPressed()=back()

    private fun widgetPlan(id:Int):AlertPlan?{
        val w=Boards.profile(this,id)?:return null
        val c=w.active(System.currentTimeMillis()).copy(ready=0)
        return AlertPlan(0,w.label.ifBlank{c.station+"駅"},listOf(c),widget=id)
    }
    private fun routePlan(option:RouteOption)=AlertPlan(0,option.title,option.legs,transfer=RouteChoices.minimum,route=true,morning=Morning(alt=option.alternate,deadline=option.deadline))
    private fun track(p:AlertPlan,pins:List<String> = emptyList())=ask {
        if(!RailNotice.allowed(this,RailNotice.LIVE)){settings(RailNotice.LIVE);return@ask}
        runCatching{RideService.start(this,p,pins)}.onSuccess{
            if(current=="starting"){finish();return@onSuccess}
            toast("通知欄で案内を開始しました")
            window.decorView.postDelayed({if(!isFinishing&&!isDestroyed&&current=="main")main()},350)
        }.onFailure{toast("追跡を開始できません。通知設定をご確認ください")}
    }
    private var requestedKind=AlertKind.MORNING
    private fun purpose(source:AlertPlan?=null){
        current="purpose"
        val body=page("新しい通知")
        if(source!=null){body.addView(label(source.title,18,mainText,true));body.gap(16)}
        fun choice(kind:AlertKind,name:String,detail:String){
            val tile=body.tile()
            tile.addView(label(name+"　›",18,mainText,true));tile.gap(4)
            tile.addView(label(detail))
            tile.setOnClickListener{
                requestedKind=kind
                if(source!=null)create(source) else sources()
            }
        }
        choice(AlertKind.MORNING,"朝の見守り","遅れの拡大や、いつもより早い出発が必要なとき")
        choice(AlertKind.LEAVE,"出発時間を知らせる","乗りたい電車に合わせて、家を出る時刻に通知")
        choice(AlertKind.BOARD,"発車案内を受け取る","指定した時刻に、次の電車を表示")
    }
    private fun create(p:AlertPlan){
        editor(if(requestedKind==AlertKind.MORNING)p.copy(type=requestedKind,time=(p.morning.leave+1380)%1440,duration=70,morning=p.morning.copy(sensitivity=if(p.route)2 else 1)) else p.copy(type=requestedKind))
    }
    private fun main(){
        current="main"
        val body=page("通知","bell")
        val all=AlertStore.all(this)
        val now=System.currentTimeMillis()
        action("＋","通知を追加"){purpose()}
        action("◷","通知履歴"){history()}
        action("⚙","通知設定"){diagnostics()}
        if(!RailNotice.enabled(this)){
            body.wide("通知を許可する"){ask{main()}};body.gap()
        }else if(all.any{it.enabled}){
            val off=all.any{it.enabled&&!RailNotice.allowed(this,if(it.type==AlertKind.BOARD)RailNotice.BOARD else RailNotice.DELAY)}
            val missing=all.any{it.enabled&&it.next(now)!=null&&!AlertStore.prefs(this).contains("alarm:"+it.id)}
            if(off||missing||!AlertTimer.exact(this)){
                body.wide(when{off->"一部の通知がオフです　›";missing->"未予約の通知があります　›";else->"通知が遅れる場合があります　›"}){diagnostics()}
                body.gap()
            }
        }
        if(all.isEmpty()){
            body.gap(30)
            body.addView(ImageView(this).apply{
                val icon=resources.getIdentifier("tab_bell","drawable",packageName)
                if(icon!=0)setImageResource(icon)
                setColorFilter(muted)
            },-1,dp(56))
            body.gap(16)
            val center=row().apply{gravity=Gravity.CENTER}
            center.addView(button("＋  通知を追加",true){purpose()},dp(192),-2)
            body.addView(center)
            body.gap(18)
            body.wide("朝の見守りを設定"){requestedKind=AlertKind.MORNING;sources()}
        }
        for(original in all){
            val p=AlertStore.resolve(this,original,now)
            val tile=body.tile()
            val paused=p.pauseThrough>=dayKey(now)
            val header=row()
            val top=stack()
            top.addView(label(p.title,18,mainText,true))
            val route=p.first.station+" → "+p.legs.last().destination()
            if(route!=p.title)top.addView(label(route,14))
            header.fill(top)
            header.addView(Switch(this).apply{
                isChecked=p.enabled
                contentDescription=p.title+"の通知"
                setOnClickListener{
                    val next=original.copy(enabled=isChecked,pauseThrough=0)
                    AlertStore.put(this@AlertsActivity,next)
                    if(next.enabled)ask{main()}
                    main()
                }
            })
            tile.addView(header);tile.gap(6)
            val range=when(p.type){
                AlertKind.MORNING,AlertKind.WATCH->hm(p.time)+" – "+hm((p.time+p.duration)%1440)
                AlertKind.LEAVE->hm(p.time)+" 発の便"
                else->hm(p.time)
            }
            tile.addView(label(range,26,if(p.enabled&&!paused)mainText else muted,true))
            tile.addView(label(p.type.label+"　"+p.dayLabel+if(p.skip)"（祝日を除く）" else ""))
            if(p.legs.size>1)tile.addView(label(p.legs.joinToString(" › "){it.line.code},13))
            if(paused)tile.addView(label(LocalDate.ofEpochDay(p.pauseThrough).toString()+" まで休止",13,yellow))
            if(p.type==AlertKind.MORNING){
                val w=p.morning
                tile.addView(label(hm(w.leave)+" 出発"+if(w.deadline<0)"" else "　"+p.legs.last().destination()+" "+hm(w.deadline)+" まで",15,mainText,true))
            }
            p.inWindow(now)?.let{
                val s=AlertStore.state(this,p,it)
                if(s.has("status"))tile.addView(label(s.getString("status"),13,accent))
                s.optJSONObject("report")?.let{info->
                    tile.wide("遅れと出発の目安"){
                        val report=MorningReport(p,info,info.optString("event"))
                        val samples=info.optJSONArray("samples")?.objects().orEmpty()
                        val text=buildString{
                            append(clock(info.getLong("at"))+" 時点\n")
                            if(System.currentTimeMillis()-info.getLong("at")>120000)append("過去の記録\n")
                            append(report.body)
                            for(t in samples){
                                append("\n\n"+hm(t.getInt("time"))+"発　"+t.getInt("d")+"分遅れ")
                                val gain=t.optInt("gain")
                                if(gain!=0)append("（前回比 "+(if(gain>0)"+" else "")+gain+"分）")
                                if(t.optString("loc").isNotEmpty())append("\n"+t.getString("loc"))
                            }
                        }
                        AlertDialog.Builder(this).setTitle(report.heading).setMessage(text).setPositiveButton("閉じる",null).show()
                    }
                }
            }
            tile.setOnClickListener{editor(original)}
            tile.setOnLongClickListener{actions(original);true}
            header.addView(button("⋮"){actions(original)}.apply{
                contentDescription="その他";background=null;textSize=23f
            },dp(46),dp(46))
        }
    }
    private fun sources(){
        current="sources"
        val body=page("通知する駅・経路")
        fun item(title:String,click:()->Unit){body.wide(title,click=click);body.gap(8)}
        val routes=RouteChoices.available
        if(RouteChoices.hasCurrent)routes.firstOrNull()?.let{r->body.caption("表示中の経路");item(r.title){create(routePlan(r))}}
        val saved=routes.drop(if(RouteChoices.hasCurrent)1 else 0)
        if(saved.isNotEmpty()||RouteChoices.favorites.isNotEmpty())body.caption("お気に入り")
        for(r in saved)item(r.title+"\n"+r.legs.joinToString(" › "){it.line.code}){create(routePlan(r))}
        fun choose(station:String=""){
            startActivityForResult(Intent(this,WidgetActivity::class.java).setAction(Intent.ACTION_PICK).putExtra("station",station),81)
        }
        for(s in RouteChoices.favorites)item(s+"駅　›"){choose(s)}
        body.gap()
        item("駅・路線・方面を指定"){choose()}
        item("経路を検索"){
            setResult(RESULT_OK,Intent().putExtra("tab","search").putExtra("kind",requestedKind.name));finish()
        }
        val ws=Boards.ids(this).toList().mapNotNull{widgetPlan(it)}
        if(ws.isNotEmpty())body.caption("ウィジェット")
        for(w in ws)item(w.first.boardTitle()+"　"+w.first.line.direction(w.first.from,w.first.dir)){create(w)}
    }
    @Deprecated("Widget station picker")
    override fun onActivityResult(request:Int,result:Int,data:Intent?){
        super.onActivityResult(request,result,data)
        if(request==81&&result==RESULT_OK){
            Profile.decode(data?.getStringExtra("selection"))?.let{create(AlertPlan(0,it.main.station+"駅",listOf(it.main)))}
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
                3->editor(p.copy(id=0,label=p.title+" コピー",pauseThrough=0))
                4->AlertDialog.Builder(this).setTitle("この通知を削除しますか？").setMessage(p.title)
                    .setNegativeButton("キャンセル",null).setPositiveButton("削除"){_,_->AlertStore.remove(this,p.id);main()}.show()
            }
        }.show()
    }
    private fun editor(input:AlertPlan){
        val p=input
        current="edit"
        val body=page(if(p.id==0)"新しい通知" else "通知の編集")
        val schedule=body.tile()
        schedule.caption(if(p.widget!=0)"通知名・ウィジェット連携" else "通知名")
        val name=EditText(this).apply{setSingleLine();hint="通知名";setText(p.label)}
        schedule.addView(name)
        val routeName=p.first.station+" → "+p.legs.last().destination()
        val lineNames=p.legs.joinToString(" › "){it.line.name}
        schedule.addView(label(if(p.label==routeName)lineNames else routeName+"　"+lineNames,13))
        schedule.gap()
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
        val type=schedule.select("通知の種類",AlertKind.values().map{it.label},p.type.ordinal)
        val timeTitle=label("",13,white,true)
        val period=row()
        val startBox=stack()
        period.fill(startBox)
        startBox.addView(timeTitle);startBox.gap(6)
        var time=p.time
        val timeBtn=button(hm(time)){}
        timeBtn.textSize=21f
        timeBtn.setOnClickListener{TimePickerDialog(this,{_,h,m->time=60*h+m;timeBtn.text=hm(time)},time/60,time%60,true).show()}
        startBox.addView(timeBtn,-1,-2)
        schedule.addView(period)
        schedule.gap()
        val days=p.days.toMutableSet()
        val week=row()
        "月火水木金土日".forEachIndexed{ i,ch->
            val day=i+1
            val b=button(ch.toString()){}
            b.setPadding(0,0,0,0)
            fun display(){
                val checked=day in days
                b.background=panel(if(checked)accent else secondary,7)
                b.setTextColor(if(checked)onAccent else muted);b.isSelected=checked
            }
            b.setOnClickListener{if(!days.add(day))days.remove(day);display()}
            display();if(i>0)week.gap(4);week.fill(b)
        }
        schedule.addView(week);schedule.gap(4)
        val skip=schedule.check("祝日は除外する",p.skip)
        val watch=body.tile()
        val w=p.morning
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
        val endBox=stack()
        endBox.caption("終了")
        endBox.addView(until,-1,-2)
        period.gap(8);period.fill(endBox)
        val homeRow=row()
        homeRow.fill(label("いつもの出発",15,white,true))
        homeRow.addView(usual,dp(116),-2)
        watch.addView(homeRow)
        val hasTarget=p.first.to!=null
        val want=watch.check("到着希望時刻",w.deadline>=0)
        val deadline=clockButton(if(w.deadline>=0)w.deadline else (w.leave+60)%1440)
        watch.addView(deadline,-1,-2)
        want.visibility=if(hasTarget)View.VISIBLE else View.GONE
        fun toggleDeadline(){deadline.visibility=if(hasTarget&&want.isChecked)View.VISIBLE else View.GONE}
        want.setOnClickListener{toggleDeadline()};toggleDeadline()
        if(w.alt.isNotEmpty())watch.addView(label("比較する別経路　"+w.alt.joinToString(" → "){it.line.name},13))
        watch.gap()
        val sense=watch.select("通知の感度",listOf("少しの遅れでも","標準","到着や行動が変わるとき"),w.sensitivity)
        val more=stack()
        val initial=more.check("遅れが発生したとき",w.initial)
        val growth=more.check("遅れが拡大したとき",w.growth)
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
        val advance=watch.check("早めの出発を提案",w.advance)
        val urgent=watch.check("到着希望時刻を過ぎるときに警告",w.urgent)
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
        val condition=body.tile()
        val walk=EditText(this).apply{
            inputType=InputType.TYPE_CLASS_NUMBER
            setText(p.first.walk.toString());setSelectAllOnFocus(true)
        }
        schedule.addView(row().apply{
            fill(label("駅までの時間（分）",14,white))
            addView(walk,dp(72),dp(48))
        })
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
        val buffers=(listOf(0,3,4,5,10)+p.transfer).distinct().sorted()
        val transfer=if(p.legs.size>1)condition.select("最低乗り換え時間",buffers.map{it.toString()+"分"},buffers.indexOf(p.transfer)) else null
        val modes=listOf(0,1,2,5)
        val onboard=stack().apply{visibility=View.GONE}
        val alarm=if(hasTarget){
            val modesText=listOf("オフ","1駅前","2駅前","到着見込みの5分前")
            val toggle=button("降車・乗り換えアラーム　⌄"){}
            toggle.setOnClickListener{
                val opening=onboard.visibility!=View.VISIBLE
                onboard.visibility=if(opening)View.VISIBLE else View.GONE
                toggle.text=if(opening)"降車・乗り換えアラーム　⌃" else "降車・乗り換えアラーム　⌄"
            }
            condition.addView(toggle,-1,-2)
            condition.addView(onboard)
            onboard.select("知らせるタイミング",modesText,modes.indexOf(p.alight))
        } else null
        val vib=if(alarm!=null)onboard.check("振動のみ",p.vibrationOnly) else null
        if(alarm!=null)onboard.addView(label("位置不明のときは到着見込みを使います。停車駅が不明な場合は通過駅も数えます。",12))
        fun update(){
            val mode=AlertKind.values()[type.selectedItemPosition.coerceAtLeast(0)]
            endBox.visibility=if(mode==AlertKind.MORNING)View.VISIBLE else View.GONE
            condition.visibility=if(mode==AlertKind.MORNING&&!hasTarget&&transfer==null)View.GONE else View.VISIBLE
            watch.visibility=if(mode==AlertKind.MORNING)View.VISIBLE else View.GONE
            regular.visibility=if(mode==AlertKind.MORNING)View.GONE else View.VISIBLE
            for(i in 0 until regular.childCount){
                val visible=i>=4||mode==AlertKind.BOARD
                regular.getChildAt(i).visibility=if(visible)View.VISIBLE else View.GONE
            }
            leave.visibility=if(mode==AlertKind.LEAVE)View.VISIBLE else View.GONE
            timeTitle.text=when(mode){
                AlertKind.MORNING->"見守り開始"
                AlertKind.BOARD->"通知時刻"
                AlertKind.WATCH->"見守り開始"
                AlertKind.LEAVE->"この時刻以降の最初の便"
            }
        }
        type.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(a:AdapterView<*>?,v:View?,i:Int,id:Long)=update()
            override fun onNothingSelected(a:AdapterView<*>?)=Unit
        }
        update()
        action("表示例","通知プレビュー"){
            val mode=AlertKind.values()[type.selectedItemPosition]
            val minutes=walk.text.toString().toIntOrNull()?:0
            val image=ImageView(this)
            val morning=mode==AlertKind.MORNING
            val height=if(morning)172 else 124
            val bmp=android.graphics.Bitmap.createBitmap(1080,height*3,android.graphics.Bitmap.Config.ARGB_8888)
            val lag=thresholds[trigger.selectedItemPosition]
            val row=Departure(time,time,null,"普通",p.first.destination(),"",false)
            val painter=BoardPainter(bmp,p.first,Result(listOf(row),emptyList()),360f,height.toFloat(),false,100,false)
            if(morning){
                val sample=org.json.JSONObject().put("series",org.json.JSONArray(listOf(0,1,lag,lag+3)))
                    .put("lag",lag+3).put("previous",lag)
                painter.morning(MorningReport(p,sample,"delay"),false)
            }else painter.notification(false,if(mode==AlertKind.LEAVE)hm(time-minutes-margins[margin.selectedItemPosition]+1440)+" に出発" else hm(time)+" の発車案内")
            image.setImageBitmap(bmp);image.adjustViewBounds=true
            AlertDialog.Builder(this).setTitle("通知の表示例").setView(image).setPositiveButton("閉じる",null).show()
        }
        body.wide("保存",true){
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
                sense.selectedItemPosition,recover.isChecked,advance.isChecked,urgent.isChecked,normal.isChecked,w.alt,initial.isChecked,growth.isChecked)
            val result=p.copy(id=if(p.id==0)AlertStore.newId(this) else p.id,label=name.text.toString().trim().take(40),
                enabled=p.id==0||p.enabled,pauseThrough=if(p.id==0)0 else p.pauseThrough,legs=listOf(c)+p.legs.drop(1),time=time,days=days.toSet(),skip=skip.isChecked,
                type=AlertKind.values()[type.selectedItemPosition],duration=if(early)length else durations[duration.selectedItemPosition],morning=morning,
                threshold=thresholds[if(early)trigger.selectedItemPosition else delay.selectedItemPosition],margin=margins[margin.selectedItemPosition],
                allowDelay=allow.isChecked,transfer=if(transfer!=null)buffers[transfer.selectedItemPosition] else p.transfer,
                alight=if(alarm!=null)modes[alarm.selectedItemPosition] else 0,vibrationOnly=vib?.isChecked?:true)
            AlertStore.put(this,result)
            main()
            if(result.enabled)ask{AlertTimer.reschedule(this);toast("通知を保存しました")} else toast("保存しました")
        }
        body.dockLast()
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
        val body=page("通知設定")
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
        status.wide("音・振動を変更（Android）"){settings()}
        if(!exact&&Build.VERSION.SDK_INT>=31){
            status.gap(8);status.wide("アラームの許可設定"){
                runCatching{startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))}.onFailure{toast("端末の設定でアラームを許可してください")}
            }
        }
        val display=body.tile()
        display.caption("移動中の通知")
        val native=db.getBoolean("nativeRide",false)
        display.addView(label(if(native)"Android 標準" else "駅の発車標",17,white,true))
        display.addView(label("ライブ アップデートを使う場合は Android 標準を選びます。",13))
        display.gap(8)
        display.wide(if(native)"発車標に切り替える" else "Android 標準に切り替える"){
            db.edit().putBoolean("nativeRide",!native).apply()
            diagnostics()
        }
        val remote=body.tile()
        remote.caption("配信方法")
        remote.addView(label(CloudAlerts.status(this),15,white,true))
        remote.addView(label("最終プッシュ受信　"+if(receipt>0)timestamp(receipt) else "未受信",13))
        remote.addView(label("サーバー配信がオフでも端末の予約は有効です。",12))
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
