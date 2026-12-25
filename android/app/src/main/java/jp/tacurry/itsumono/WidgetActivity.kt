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

class WidgetActivity:Activity(){
    private val mint=0xff5ee5c0.toInt()
    private val muted=0xffb9c8d6.toInt()
    private val ink=0xff0b141d.toInt()
    private var catalog=listOf<Line>()
    private var settingsDialog:AlertDialog?=null
    private var target=0
    private var editing=false
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun panel(color:Int,r:Int=12)=GradientDrawable().also{it.setColor(color);it.cornerRadius=dp(r).toFloat()}
    private fun stack()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
    private fun LinearLayout.gap(n:Int=12){addView(Space(context),dp(n),dp(n))}
    private fun LinearLayout.fill(v:View){addView(v,LinearLayout.LayoutParams(0,-2,1f))}
    private fun button(label:String,primary:Boolean=false,action:()->Unit)=Button(this).apply{
        isAllCaps=false;text=label;textSize=14f;typeface=Typeface.DEFAULT_BOLD
        setTextColor(if(primary)ink else Color.WHITE)
        background=panel(if(primary)mint else 0xff263645.toInt(),9)
        setPadding(dp(8),dp(9),dp(8),dp(9));minHeight=dp(46);minimumWidth=0;minWidth=0
        setOnClickListener{action()}
    }
    private fun label(s:String,size:Int=14,col:Int=muted,bold:Boolean=false)=TextView(this).apply{
        text=s;textSize=size.toFloat();setTextColor(col)
        if(bold)typeface=Typeface.DEFAULT_BOLD
        setLineSpacing(dp(3).toFloat(),1f)
    }
    private fun page(title:String):LinearLayout{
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
    private fun Config.description()=station+"駅  "+line.code+"  "+line.name+"\n"+line.direction(from,dir)+"  ·  "+
        listOf("時刻表","接近案内","自動切替")[mode]+(if(walk>0)"  ·  徒歩"+walk+"分" else "")
    private fun back(){if(target>0||!editing)finish() else listBoards()}
    @Deprecated("Widget editor navigation")
    override fun onBackPressed()=back()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        Boards.migrate(this)
        if(intent.action==AppWidgetManager.ACTION_APPWIDGET_CONFIGURE){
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
    private fun listBoards(){
        editing=false
        val body=page("ウィジェット")
        body.addView(button("＋  ホーム画面に追加",true){editor(0,Boards.draft(this))},-1,-2)
        body.gap(20)
        val ids=Boards.ids(this)
        if(ids.isEmpty()){
            body.addView(label("ホーム画面の長押しからも「Train Analyzer」を追加できます。"))
            body.gap()
        }
        val now=System.currentTimeMillis()
        for(id in ids){
            val p=Boards.profile(this,id)
            val s=p?.active(now)
            val card=stack().apply{setPadding(dp(16),dp(14),dp(16),dp(16));background=panel(0xff18232f.toInt())}
            card.addView(label(p?.label?.ifBlank { s!!.station+"駅" }?:"未設定",19,Color.WHITE,true))
            card.gap(6)
            if(s!=null){
                card.addView(label(s.description(),14,mint,true));card.gap()
                if(p.alt!=null){card.addView(label("時間帯切替  "+hm(p.start)+" – "+hm(p.end)));card.gap()}
                if(Boards.cached(this,id,s,now)?.fallback==true){
                    card.addView(label("区間ごとのデータを使用中です。一部の便が表示されない場合があります。",12));card.gap()
                }
                if(s.walk>0){
                    card.addView(button(if(s.ready==0L)"駅に向かう" else hm(minute(s.ready))+" 駅着の固定を解除"){
                        val t=System.currentTimeMillis()
                        val current=p.active(t)
                        val ready=if(current.ready>0)0 else t+60000L*current.walk
                        Boards.save(this,id,p.change(t,current.copy(ready=ready)))
                        TrainWidgetProvider.refresh(this,id);listBoards()
                    },-1,-2);card.gap()
                }
            }
            val tools=row()
            tools.fill(button("編集"){editor(id,p?:Boards.draft(this))})
            if(p!=null){tools.gap(8);tools.fill(button("複製"){editor(0,p.duplicate())})}
            tools.gap(8);tools.fill(button("更新"){TrainWidgetProvider.refresh(this,id);toast("更新中…")})
            card.addView(tools)
            body.addView(card);body.gap()
        }
        body.addView(label("列車の行をタップすると時刻表と接近案内が切り替わります。駅名でアプリを開き、右上の矢印でそのウィジェットだけ更新します。"))
        body.gap()
        body.addView(label("自動切替では位置が確認できた便だけ発車5分前に接近案内へ切り替わります。タップした表示はその便の発車まで、最長10分間優先します。",13))
    }
    private fun editor(id:Int,base:Profile?){
        editing=true
        var main=base?.main
        var alt=base?.alt
        var start=base?.start?:1020
        var end=base?.end?:1320
        val days=(base?.days?:(1..5).toSet()).toMutableSet()
        val body=page(if(id==0)"発車標を追加" else "発車標の設定")
        body.addView(label("名前",14,mint,true))
        val name=EditText(this).apply{hint="例  朝の通学";setSingleLine();setText(base?.label?:"")}
        body.addView(name);body.gap()
        body.addView(label("駅・路線・方面",14,mint,true));body.gap(6)
        lateinit var regular:Button
        regular=button(main?.description()?:"駅と路線を選択"){
            edit(main){main=it;regular.text=it.description()}
        }
        body.addView(regular,-1,-2);body.gap(16)
        val op=base?.opacity?:100
        val display=label("背景の濃さ  "+op+"%",14,mint,true)
        body.addView(display)
        val slider=SeekBar(this).apply{
            min=35;max=100;progress=op
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(v:SeekBar,p:Int,user:Boolean){display.text="背景の濃さ  "+p+"%"}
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
            fun show(){b.setTextColor(if(day in days)ink else muted);b.background=panel(if(day in days)mint else 0xff263645.toInt(),7)}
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
            val p=Profile(s,name.text.toString().trim().take(32),slider.progress,if(timeMode.isChecked)alt else null,days,start,end)
            if(id<=0)pin(p) else {
                Boards.save(this,id,p)
                TrainWidgetProvider.refresh(this,id)
                if(target>0){
                    setResult(RESULT_OK,Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id));finish()
                } else listBoards()
            }
        },-1,-2)
        body.gap()
        body.addView(label("設定はこの発車標だけに適用します。時間帯は日本時間です。切替は指定時刻以降の最初の更新で反映されます。",13))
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
            text=s;setTextColor(mint);textSize=14f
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
            threshold=1;setSingleLine();setText(old?.station?:"国分寺")
            setAdapter(ArrayAdapter(this@WidgetActivity,android.R.layout.simple_dropdown_item_1line,catalog.flatMap { it.stops }.distinct().sorted()))
            setSelectAllOnFocus(true);form.addView(this)
        }
        val line=spinner("路線")
        val direction=spinner("方面")
        val mode=spinner("表示",listOf("時刻表","接近案内","自動切替（発車5分前から接近案内）"),old?.mode?:2)
        val count=spinner("時刻表の表示本数",listOf("1本","2本","3本"),(old?.limit?:2)-1)
        title("駅までの徒歩時間（0〜60分）")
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
        title("徒歩時間を設定すると「駅に向かう」で到着時刻を固定できます。区間検索は一部の便が対象外です。").textSize=12f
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
            return Config(l,l.stops.indexOf(stationName()),d,mins,0,to,mode.selectedItemPosition,kinds,paid.isChecked,count.selectedItemPosition+1)
        }
        val dlg=AlertDialog.Builder(this).setTitle("駅・路線・方面").setView(scroll)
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
                        .setNeutralButton("すべて"){_,_->kinds=emptySet();caption()}
                        .setPositiveButton("決定"){_,_->kinds=items.filterIndexed{i,_->checked[i]}.toSet();caption()}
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
