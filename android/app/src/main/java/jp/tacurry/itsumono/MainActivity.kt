package jp.tacurry.itsumono

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.*
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

object Prefs {
    private fun store(c:Context)=c.getSharedPreferences("board-v2",Context.MODE_PRIVATE)
    fun read(c:Context):Config? {
        val p=store(c)
        val data=p.getString("line",null)?:return null
        return Config(Line(JSONObject(data)),p.getInt("from",0),p.getInt("dir",1),
            p.getInt("walk",0),p.getLong("ready",0).takeIf { it>System.currentTimeMillis()-3600000 }?:0L,p.getInt("to",-1).takeIf { it>=0 },
            p.getInt("mode",2),p.getStringSet("kinds",emptySet())!!.toSet(),
            p.getBoolean("paid",false),p.getInt("limit",2))
    }
    fun save(c:Context,s:Config) {
        store(c).edit().putString("line",s.line.obj.toString()).putInt("from",s.from)
            .putInt("dir",s.dir).putInt("walk",s.walk).putLong("ready",s.ready)
            .putInt("to",s.to?:-1).putInt("mode",s.mode).putStringSet("kinds",s.kinds)
            .putBoolean("paid",s.noPaid).putInt("limit",s.limit).apply()
    }
}

class MainActivity : Activity() {
    private lateinit var web:WebView
    private lateinit var walking:Button
    private var catalog=listOf<Line>()
    private var settingsDialog:AlertDialog?=null
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun button(label:String,action:()->Unit)=Button(this).apply {
        text=label;textSize=13f;setTextColor(Color.WHITE);setBackgroundColor(Color.TRANSPARENT)
        setPadding(dp(10),0,dp(10),0);minimumWidth=0;minWidth=0
        setOnClickListener { action() }
    }
    private fun updateWalk() {
        val s=Prefs.read(this)
        walking.visibility=if(s!=null&&s.walk>0)View.VISIBLE else View.GONE
        if(s!=null)walking.text=if(s.ready==0L)"駅に向かう" else "徒歩設定に戻す"
    }
    private fun leave(){
        val s=Prefs.read(this)?:return
        val ready=if(s.ready>0)0L else System.currentTimeMillis()+60000L*s.walk
        Prefs.save(this,s.copy(ready=ready))
        updateWalk()
        TrainWidgetProvider.refreshAll(this)
        toast(if(ready==0L)"徒歩${s.walk}分に戻しました" else hm(minute(ready))+" 駅着で固定。到着1時間後に解除します")
    }
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_SHORT).show()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(0xff10483e.toInt())
            setOnApplyWindowInsetsListener { view,insets ->
                view.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,insets.systemWindowInsetBottom)
                insets
            }
        }
        val bar=LinearLayout(this)
        bar.addView(button("ウィジェット設定"){ edit() })
        bar.addView(Space(this),LinearLayout.LayoutParams(0,1,1f))
        walking=button("駅に向かう"){ leave() }
        bar.addView(walking)
        bar.addView(button("更新"){ web.reload();TrainWidgetProvider.refreshAll(this) })
        root.addView(bar)
        updateWalk()
        web=WebView(this).apply {
            settings.javaScriptEnabled=true
            settings.domStorageEnabled=true
            settings.allowFileAccess=false
            webChromeClient=WebChromeClient()
            webViewClient=object:WebViewClient(){
                override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
                    val u=r.url
                    if(u.scheme!="https"||u.host!="train-analyzer.tacurry.workers.dev"||u.port!=-1||r.method!="GET")return null
                    val file=when(val p=u.path){"/"->"route.html";else->p?.removePrefix("/")?:return null}
                    if(!file.matches(Regex("[a-zA-Z0-9.-]+\\.(js|html|css|webmanifest|png)")))return null
                    val mime=when(file.substringAfterLast('.')){
                        "js"->"text/javascript";"css"->"text/css";"png"->"image/png"
                        "webmanifest"->"application/manifest+json";else->"text/html"
                    }
                    return runCatching {
                        val data=if(mime=="image/png")assets.open("$file.b64").use {
                            Base64.decode(it.readBytes(),Base64.DEFAULT).inputStream()
                        } else assets.open(file)
                        WebResourceResponse(mime,if(mime=="image/png")null else "utf-8",data)
                    }.getOrNull()
                }
            }
            loadUrl("$SITE/route.html")
        }
        root.addView(web,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        TrainWidgetProvider.refreshAll(this)
        if(intent.getBooleanExtra("settings",false)&&Prefs.read(this)==null)edit()
    }

    override fun onResume(){
        super.onResume()
        updateWalk()
    }
    private fun edit(){
        if(settingsDialog?.isShowing==true)return
        if(catalog.isNotEmpty()){ form();return }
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
                if(lines.isEmpty())toast("路線を取得できません。再度お試しください") else form()
            }
        }
    }
    private fun form(){
        val old=Prefs.read(this)
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(4),dp(20),dp(10)) }
        val scroll=ScrollView(this).apply {addView(form)}
        fun title(s:String)=TextView(this).apply {
            text=s;setTextColor(0xff1b544d.toInt());textSize=14f
            setPadding(0,dp(10),0,dp(4));form.addView(this)
        }
        fun Spinner.items(values:List<String>,index:Int=0){
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,values)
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
            setAdapter(ArrayAdapter(this@MainActivity,android.R.layout.simple_dropdown_item_1line,catalog.flatMap { it.stops }.distinct().sorted()))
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
        title("設定は全ウィジェット共通です。徒歩時間を設定すると「駅に向かう」で到着時刻を固定できます。区間検索は一部の便が対象外です。").textSize=12f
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
        val dlg=AlertDialog.Builder(this).setTitle("ウィジェット設定").setView(scroll)
            .setNegativeButton("キャンセル",null).setPositiveButton("保存",null).show()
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
            Prefs.save(this,s);updateWalk();TrainWidgetProvider.refreshAll(this);dlg.dismiss();toast("発車標を保存しました")
        }
    }
    @Deprecated("Legacy Android back navigation")
    override fun onBackPressed(){if(web.canGoBack())web.goBack() else super.onBackPressed()}
}
