package jp.tacurry.itsumono

import android.app.*
import android.appwidget.AppWidgetManager
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import org.json.JSONArray
import kotlin.concurrent.thread

class WidgetActivity:BoardActivity(){
    private var catalog=listOf<Line>()
    private var settingsDialog:AlertDialog?=null
    private var target=0
    private var editing=false
    private fun Config.description()=station+"駅  "+line.code+"  "+line.name+"\n"+line.direction(from,dir)+"  ·  "+
        listOf("時刻表","接近案内","自動切替")[mode]
    override fun back(){if(target>0||intent.action==Intent.ACTION_PICK||!editing)finish() else listBoards()}
    @Deprecated("Widget editor navigation")
    override fun onBackPressed()=back()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        Boards.migrate(this)
        val fromStation=if(callingPackage==packageName)Profile.decode(intent.getStringExtra("boardProfile")) else null
        suggested=intent.getStringExtra("station").orEmpty()
        if(fromStation!=null)editor(0,fromStation)
        else if(intent.action==Intent.ACTION_PICK&&callingPackage==packageName){
            editing=true
            val body=page("通知する駅")
            val pick=button("駅・路線・方面を選択",true){
                edit(if(suggested.isNotBlank())null else Boards.draft(this)?.main){s->
                    setResult(RESULT_OK,Intent().putExtra("selection",Profile(s).encode()))
                    finish()
                }
            }
            body.addView(pick,-1,-2)
            pick.performClick()
        }else if(intent.action==AppWidgetManager.ACTION_APPWIDGET_CONFIGURE){
            target=intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,0)
            setResult(RESULT_CANCELED)
            if(target<=0 || AppWidgetManager.getInstance(this).getAppWidgetInfo(target)?.provider!=Boards.component(this)){
                finish();return
            }
            editor(target,Boards.profile(this,target)?:Boards.draft(this))
        } else listBoards()
    }
    override fun onResume(){
        super.onResume()
        if(!editing)listBoards()
    }
    private val cacheListener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->
        if(key?.startsWith("cache:")==true&&!editing&&!isFinishing&&!isDestroyed)listeners[key.substringAfter(":").toIntOrNull()]?.invoke()
    }
    private val listeners=mutableMapOf<Int,()->Unit>()
    override fun onStart(){
        super.onStart()
        getSharedPreferences("widgets-v3",0).registerOnSharedPreferenceChangeListener(cacheListener)
    }
    override fun onStop(){
        getSharedPreferences("widgets-v3",0).unregisterOnSharedPreferenceChangeListener(cacheListener)
        super.onStop()
    }
    private fun boardImage()=ImageView(this).apply{
        adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER
        maxHeight=dp(160);setBackgroundColor(secondary)
    }
    private fun preview(view:ImageView,c:Config,d:Result?,opacity:Int,id:Int=0){
        val now=System.currentTimeMillis()
        val data=d?:Result(emptyList(),emptyList())
        val near=if(id>0)Boards.near(this,id,c,data,now) else c.mode==1||c.mode==2&&automatic(c,data,now)
        val height=if(c.limit==3&&!near)160 else 126
        val bitmap=Bitmap.createBitmap(1080,height*3,Bitmap.Config.ARGB_8888)
        BoardPainter(bitmap,c,data,360f,height.toFloat(),near,opacity,d==null).draw()
        view.setImageBitmap(bitmap)
        view.contentDescription=c.description()+"　"+data.trains.joinToString("、"){it.summary()}
    }
    private fun Profile.customName()=label.takeUnless{it.isBlank()||it.matches(Regex(Regex.escape(main.station)+"(駅|[0-9]+| コピー)*"))}
    private fun autoTitle(c:Config)=c.station+"駅　"+c.line.direction(c.from,c.dir)
    private fun add(){
        val templates=runCatching{JSONArray(AlertStore.prefs(this).getString("templates","[]")).strings().mapNotNull{Profile.decode(it)}}.getOrDefault(emptyList())
        val choices=mutableListOf("駅名から選ぶ")
        choices+=RouteChoices.favorites.map{"★　"+it+"駅"}
        choices+=templates.map{"復元　"+it.label.ifBlank{autoTitle(it.main)}}
        if(choices.size==1){editor(0,null);return}
        AlertDialog.Builder(this).setTitle("ウィジェットを追加").setItems(choices.toTypedArray()){_,i->
            val s=RouteChoices.favorites.getOrNull(i-1)
            when{
                i==0->editor(0,null)
                s!=null->{suggested=s;editor(0,null)}
                else->editor(0,templates[i-1-RouteChoices.favorites.size].duplicate().copy(label=templates[i-1-RouteChoices.favorites.size].label))
            }
        }.show()
    }
    private var suggested=""
    private fun listBoards(){
        editing=false;listeners.clear()
        val body=page("ウィジェット","widgets")
        action("＋","ウィジェットを追加"){add()}
        action("?","使い方"){
            AlertDialog.Builder(this).setTitle("発車標の操作")
                .setMessage("列車をタップ　時刻表・接近案内を切替\n駅名をタップ　アプリを開く\n右上の矢印　更新\n\n自動切替は位置を確認できた便で発車5分前から有効です。")
                .setPositiveButton("閉じる",null).show()
        }
        val ids=Boards.ids(this)
        if(ids.isEmpty()){
            body.gap(64)
            body.addView(button("＋  ホーム画面に追加",true){add()},-1,-2)
        }
        for(id in ids){
            val p=Boards.profile(this,id)
            val c=p?.active(System.currentTimeMillis())
            if(c==null){body.addView(button("駅を設定する"){editor(id,null)},-1,-2);continue}
            val title=p.customName()?:autoTitle(c)
            val header=row()
            header.fill(label(title,17,mainText,true))
            val more=button("⋮"){}.apply{background=null;textSize=22f;contentDescription=title+"のメニュー"}
            header.addView(button("編集"){editor(id,p)}.apply{background=null;textSize=14f;setTextColor(accent)},dp(68),dp(46))
            header.addView(more,dp(46),dp(46))
            body.addView(header)
            val view=boardImage()
            body.addView(view,-1,-2)
            view.contentDescription=title+"を編集"
            view.setOnClickListener{editor(id,p)}
            val foot=row()
            val status=label("",14)
            status.minWidth=dp(44);status.minHeight=dp(44);status.gravity=Gravity.CENTER
            val stamp=label("",13)
            foot.addView(status)
            foot.fill(label(listOf("時刻表","接近案内","自動切替")[c.mode],13))
            foot.addView(stamp)
            foot.addView(button("↻"){
                stamp.text="更新中…";TrainWidgetProvider.refresh(this,id)
            }.apply{contentDescription="更新";textSize=21f;background=null;setTextColor(accent)},dp(42),dp(44))
            body.addView(foot);body.gap(8)
            fun render(){
                val d=Boards.cached(this,id,c,System.currentTimeMillis())
                preview(view,c,d,p.opacity,id)
                stamp.text=if(d==null)"未取得" else clock(d.stamp)+" 更新"
                val live=d?.trains?.count{it.delayKnown}?:0
                val state=when{
                    d==null->Triple("○",muted,"データ未取得です。更新をタップしてください。")
                    d.failed->Triple("!",0xffef6666.toInt(),"最新情報を取得できません。前回の時刻表があれば表示します。")
                    d.fallback->Triple("◷",0xffd49a28.toInt(),"区間データによる表示です。一部の便が含まれない場合があります。")
                    live==0->Triple("○",muted,"時刻表のみ。遅れは未確認です。")
                    live<d.trains.size->Triple("◷",0xffd49a28.toInt(),"一部の列車の遅れを確認できました。")
                    else->Triple("●",0xff36ac73.toInt(),"最新の運行情報を取得しました。")
                }
                status.text=state.first;status.setTextColor(state.second);status.contentDescription=state.third
                status.setOnClickListener{AlertDialog.Builder(this).setTitle("データの状態").setMessage(state.third).setPositiveButton("閉じる",null).show()}
            }
            listeners[id]=::render;render()
            more.setOnClickListener{
                val options=mutableListOf("編集","複製","通知を作成")
                if(c.walk>0)options+=if(c.ready>0)"駅着の固定を解除" else "駅に向かう"
                AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()){_,i->
                    when(i){
                        0->editor(id,p)
                        1->editor(0,p.duplicate())
                        2->startActivity(Intent(this,AlertsActivity::class.java).putExtra("widgetId",id))
                        3->{
                            val t=System.currentTimeMillis()
                            val ready=if(c.ready>0)0L else t+60000L*c.walk
                            Boards.save(this,id,p.change(t,c.copy(ready=ready)))
                            TrainWidgetProvider.refresh(this,id)
                            if(ready>0)startActivity(Intent(this,AlertsActivity::class.java).putExtra("rideWidget",id))
                            listBoards()
                        }
                    }
                }.show()
            }
        }
    }
    private fun editor(id:Int,base:Profile?){
        editing=true
        var main=base?.main
        var alt=base?.alt
        var start=base?.start?:1020
        var end=base?.end?:1320
        val days=(base?.days?:(1..5).toSet()).toMutableSet()
        val body=page(if(id==0)"発車標を追加" else "発車標の設定")
        val board=boardImage()
        toolbar.post{if(board.isAttachedToWindow)board.requestLayout()}
        (toolbar.parent as LinearLayout).addView(board,1,LinearLayout.LayoutParams(-1,-2).apply{setMargins(dp(16),0,dp(16),dp(8))})
        var opacity=base?.opacity?:100
        var result:Result?=null
        var key=""
        fun render(){
            val s=main?:return
            if(s.cacheKey()!=key){
                key=s.cacheKey()
                result=Boards.cached(this,id,s,System.currentTimeMillis())
                if(result==null)thread{
                    val data=runCatching{RailApi.load(s)}.getOrElse{Result(emptyList(),emptyList(),error="データ未取得",failed=true)}
                    runOnUiThread{
                        val active=main
                        if(!isDestroyed&&board.isAttachedToWindow&&active?.cacheKey()==s.cacheKey()){
                            result=data
                            preview(board,active,data,opacity)
                        }
                    }
                }
            }
            preview(board,s,result,opacity)
        }
        render()
        body.addView(label("名前",14,mainText,true))
        val name=EditText(this).apply{hint=main?.let{autoTitle(it)}?:"駅と方面から自動設定";setSingleLine();setText(base?.customName().orEmpty())}
        body.addView(name);body.gap()
        body.addView(label("駅・路線・方面",14,mainText,true));body.gap(6)
        lateinit var regular:Button
        regular=button(main?.description()?:"駅と路線を選択"){
            edit(main){main=it;regular.text=it.description();name.hint=autoTitle(it);render()}
        }
        body.addView(regular,-1,-2);body.gap(16)
        val follow=CheckBox(this).apply{
            text="この駅・方面の移動案内を上段に表示"
            setTextColor(mainText);isChecked=base?.follow==true
        }
        body.addView(follow,-1,-2);body.gap()
        val op=base?.opacity?:100
        val display=label("背景の濃さ  "+op+"%",14,mainText,true)
        body.addView(display)
        val slider=SeekBar(this).apply{
            min=35;max=100;progress=op
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(v:SeekBar,p:Int,user:Boolean){opacity=p;display.text="背景の濃さ  "+p+"%";render()}
                override fun onStartTrackingTouch(v:SeekBar){}
                override fun onStopTrackingTouch(v:SeekBar){}
            })
        }
        body.addView(slider,-1,dp(44))
        val timeMode=CheckBox(this).apply{text="曜日・時間帯で別の発車標に切り替える";isChecked=alt!=null}
        body.addView(timeMode)
        val extra=stack()
        val week=row()
        "月火水木金土日".forEachIndexed { i,ch->
            val day=i+1
            val b=button(ch.toString()){ }
            fun show(){b.setTextColor(if(day in days)onAccent else muted);b.background=panel(if(day in days)accent else secondary,7)}
            b.setPadding(0,0,0,0)
            b.setOnClickListener {if(!days.add(day))days.remove(day);show()}
            show()
            if(i>0)week.gap(4)
            week.fill(b)
        }
        extra.addView(week);extra.gap()
        fun timeButton(initial:Int,update:(Int)->Unit):Button{
            var value=initial
            val b=button(hm(value)){}
            b.setOnClickListener {TimePickerDialog(this,{_,h,m->value=h*60+m;update(value);b.text=hm(value)},value/60,value%60,true).show()}
            return b
        }
        val times=row()
        times.fill(timeButton(start){start=it});times.addView(label("  〜  "));times.fill(timeButton(end){end=it})
        extra.addView(times);extra.gap()
        lateinit var other:Button
        other=button(alt?.description()?:"切替先の駅・方面を選択"){edit(alt?:main){alt=it;other.text=it.description()}}
        extra.addView(other,-1,-2);body.addView(extra)
        extra.visibility=if(timeMode.isChecked)View.VISIBLE else View.GONE
        timeMode.setOnCheckedChangeListener{_,v->extra.visibility=if(v)View.VISIBLE else View.GONE}
        body.gap(16)
        body.addView(button(if(id>0)"保存" else "ホーム画面に追加",true){
            val s=main?:return@button toast("駅と路線を選択してください")
            if(timeMode.isChecked&&(alt==null||days.isEmpty()||start==end))return@button toast("曜日・時間・切替先を確認してください")
            val p=Profile(s,name.text.toString().trim().take(32),slider.progress,if(timeMode.isChecked)alt else null,days,start,end,follow.isChecked)
            if(id<=0)pin(p) else {
                Boards.save(this,id,p)
                TrainWidgetProvider.refresh(this,id)
                if(target>0){
                    setResult(RESULT_OK,Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id));finish()
                } else listBoards()
            }
        },-1,-2)
        body.dockLast()
        if(main==null)regular.performClick()
    }
    private fun pin(p:Profile){
        val manager=AppWidgetManager.getInstance(this)
        val token=System.currentTimeMillis().toString()
        Boards.stage(this,token,p)
        val callback=Intent(this,TrainWidgetProvider::class.java).setAction(TrainWidgetProvider.PIN)
            .setData(Uri.parse("train://pin/"+token))
        val flags=PendingIntent.FLAG_ONE_SHOT or if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0
        val result=PendingIntent.getBroadcast(this,0,callback,flags)
        val ok=runCatching{manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(Boards.component(this),null,result)}.getOrDefault(false)
        listBoards()
        if(!ok)AlertDialog.Builder(this).setTitle("ホーム画面から追加")
            .setMessage("ホーム画面を長押しして「ウィジェット」から Train Analyzer を選び、設定を保存してください。入力内容は引き継がれます。")
            .setPositiveButton("閉じる",null).show()
    }
    private fun edit(old:Config?,done:(Config)->Unit){
        if(settingsDialog?.isShowing==true)return
        if(catalog.isNotEmpty()){ form(old,done);return }
        val dlg=AlertDialog.Builder(this).setMessage("路線を読み込んでいます…").setNegativeButton("閉じる",null).show()
        settingsDialog=dlg
        thread {
            val cache=java.io.File(cacheDir,"lines.json")
            val lines=runCatching {
                val raw=runCatching{RailApi.get("lines")}.getOrElse { cache.readText() }
                val list=JSONArray(raw).objects().map { Line(it) }
                if(list.isNotEmpty())runCatching { cache.writeText(raw) }
                list
            }.getOrDefault(emptyList())
            runOnUiThread {
                if(isDestroyed||!dlg.isShowing)return@runOnUiThread
                dlg.dismiss();catalog=lines
                if(lines.isEmpty())toast("路線を取得できません。再度お試しください") else form(old,done)
            }
        }
    }
    private fun form(old:Config?,done:(Config)->Unit){
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(10)) }
        val scroll=ScrollView(this).apply {addView(form)}
        fun title(s:String)=TextView(this).apply {
            text=s;setTextColor(mainText);textSize=14f
            setPadding(0,dp(10),0,dp(4));form.addView(this)
        }
        fun Spinner.items(values:List<String>,index:Int=0){
            adapter=ArrayAdapter(this@WidgetActivity,android.R.layout.simple_spinner_dropdown_item,values)
            setSelection(index.coerceAtLeast(0))
        }
        fun spinner(s:String,values:List<String> = emptyList(),index:Int=0):Spinner{
            title(s)
            return Spinner(this).apply {form.addView(this,-1,dp(44));if(values.isNotEmpty())items(values,index)}
        }
        fun Spinner.change(f:()->Unit){
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long){f()}
                override fun onNothingSelected(p:AdapterView<*>?){}
            }
        }
        title("乗車駅")
        val station=AutoCompleteTextView(this).apply{
            threshold=1;setSingleLine();setText(old?.station?:suggested.ifBlank{RouteChoices.favorites.firstOrNull().orEmpty()});suggested=""
            setAdapter(ArrayAdapter(this@WidgetActivity,android.R.layout.simple_dropdown_item_1line,catalog.flatMap { it.stops }.distinct().sorted()))
            setSelectAllOnFocus(true);form.addView(this)
        }
        val line=spinner("路線")
        val direction=spinner("方面")
        val mode=spinner("表示",listOf("時刻表","接近案内","自動切替（発車5分前から接近案内）"),old?.mode?:2)
        val count=spinner("時刻表の表示本数",listOf("1本","2本 ＋ 走行位置","3本"),(old?.limit?:2)-1)
        val clockMode=spinner("時刻の表示",listOf("発車時刻","発車まで","家を出るまで"),old?.clockMode?:0)
        title("駅までの時間（分）")
        val walk=EditText(this).apply {
            inputType=InputType.TYPE_CLASS_NUMBER;setText((old?.walk?:0).toString());setSelectAllOnFocus(true)
            form.addView(this)
        }
        val sort=spinner("並び順",listOf("発車が早い順","比較駅に早く着く順"),if(old?.to!=null)1 else 0)
        val compareLabel=title("到着比較駅（直通のみ）")
        val compare=Spinner(this).apply {form.addView(this,-1,dp(44))}
        val paid=CheckBox(this).apply {text="ライナーなど有料と判別できる便を除く";isChecked=old?.noPaid==true;form.addView(this)}
        var kinds=old?.kinds?:emptySet()
        val filter=Button(this).apply {form.addView(this)}
        fun caption(){filter.text="種別　"+if(kinds.isEmpty())"すべて" else kinds.joinToString("・")}
        var lines=listOf<Line>()
        var dirs=listOf<Int>()
        var ahead=listOf<Int>()
        var prev=old?.line?.id
        fun stationName()=station.text.toString().trim().removeSuffix("駅")
        fun updateTo(){
            val selected=lines.getOrNull(line.selectedItemPosition)?:return
            val d=dirs.getOrNull(direction.selectedItemPosition)?:return
            val from=selected.stops.indexOf(stationName())
            if(from<0)return
            ahead=selected.ahead(from,d)
            compare.items(ahead.map{selected.stops[it]},ahead.indexOf(old?.to))
        }
        fun updateDir(){
            val selected=lines.getOrNull(line.selectedItemPosition)?:return
            val from=selected.stops.indexOf(stationName())
            if(from<0)return
            if(prev!=selected.id){kinds=emptySet();caption();prev=selected.id}
            dirs=listOf(-1,1).filter {selected.ahead(from,it).isNotEmpty()}
            direction.items(dirs.map {selected.direction(from,it)},dirs.indexOf(old?.dir))
            updateTo()
        }
        fun updateLines(){
            lines=catalog.filter {stationName() in it.stops}
            line.items(lines.map {it.code+"　"+it.name},lines.indexOfFirst {it.id==(old?.line?.id?:"JR-East.ChuoRapid")})
            dirs=emptyList();ahead=emptyList();direction.items(emptyList());compare.items(emptyList())
            updateDir()
        }
        line.change{updateDir()};direction.change{updateTo()}
        fun visibility(){
            val v=if(sort.selectedItemPosition==1)View.VISIBLE else View.GONE
            compare.visibility=v;compareLabel.visibility=v
        }
        sort.change{visibility()};visibility()
        station.addTextChangedListener(object:android.text.TextWatcher{
            override fun afterTextChanged(e:android.text.Editable?){updateLines()}
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
        })
        updateLines();caption()
        fun config():Config? {
            val l=lines.getOrNull(line.selectedItemPosition)?:return null
            val d=dirs.getOrNull(direction.selectedItemPosition)?:return null
            val to=if(sort.selectedItemPosition==1)ahead.getOrNull(compare.selectedItemPosition)?:return null else null
            val mins=walk.text.toString().toIntOrNull()?.takeIf{it in 0..60}?:return null
            return Config(l,l.stops.indexOf(stationName()),d,mins,0,to,mode.selectedItemPosition,kinds,paid.isChecked,count.selectedItemPosition+1,clockMode.selectedItemPosition)
        }
        val holder=stack()
        val live=boardImage()
        if(intent.action!=Intent.ACTION_PICK)holder.addView(live,-1,dp(100))
        holder.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        var lastKey=""
        var last:Result?=null
        val pending=Runnable{
            val c=config()?:return@Runnable
            val key=c.cacheKey()
            if(key!=lastKey){
                lastKey=key;last=null
                thread{
                    val data=runCatching{RailApi.load(c)}.getOrElse{Result(emptyList(),emptyList(),error="データ未取得",failed=true)}
                    runOnUiThread{
                        val current=config()
                        if(!isDestroyed&&live.isAttachedToWindow&&current?.cacheKey()==key){last=data;preview(live,current,data,100)}
                    }
                }
            }
            preview(live,c,last,100)
        }
        fun redraw(){
            if(intent.action!=Intent.ACTION_PICK){live.removeCallbacks(pending);live.postDelayed(pending,380)}
        }
        line.change{updateDir();redraw()};direction.change{updateTo();redraw()}
        sort.change{visibility();redraw()};mode.change{redraw()};count.change{redraw()};clockMode.change{redraw()};compare.change{redraw()}
        paid.setOnCheckedChangeListener{_,_->redraw()}
        walk.addTextChangedListener(object:android.text.TextWatcher{
            override fun afterTextChanged(e:android.text.Editable?){redraw()}
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
        })
        redraw()
        val dlg=AlertDialog.Builder(this).setTitle("駅・路線・方面").setView(holder)
            .setNegativeButton("キャンセル",null).setPositiveButton("決定",null).show()
        settingsDialog=dlg
        filter.setOnClickListener {
            val c=config()?:return@setOnClickListener toast("駅・方面・徒歩時間をご確認ください")
            filter.isEnabled=false;filter.text="種別を確認中…"
            thread {
                val choices=runCatching{RailApi.load(c.copy(kinds=emptySet(),to=null)).kinds}.getOrDefault(emptyList())
                runOnUiThread {
                    if(isDestroyed||!dlg.isShowing)return@runOnUiThread
                    filter.isEnabled=true;caption()
                    if(c.line.id!=config()?.line?.id)return@runOnUiThread
                    val items=(choices+kinds).distinct()
                    if(items.isEmpty())return@runOnUiThread toast("現在の種別を取得できません")
                    val checked=BooleanArray(items.size){items[it] in kinds}
                    AlertDialog.Builder(this).setTitle("表示する種別（未選択ですべて）")
                        .setMultiChoiceItems(items.toTypedArray(),checked){_,i,v->checked[i]=v}
                        .setNeutralButton("すべて"){_,_->kinds=emptySet();caption();redraw()}
                        .setPositiveButton("決定"){_,_->kinds=items.filterIndexed{i,_->checked[i]}.toSet();caption();redraw()}
                        .setNegativeButton("キャンセル",null).show()
                }
            }
        }
        dlg.getButton(-1).setOnClickListener {
            val s=config()?:return@setOnClickListener toast("駅・方面・徒歩時間をご確認ください")
            dlg.dismiss();done(s)
        }
    }
}
