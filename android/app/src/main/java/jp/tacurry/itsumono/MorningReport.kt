package jp.tacurry.itsumono

import org.json.JSONObject

internal class MorningReport(val plan:AlertPlan,val data:JSONObject,val kind:String){
    val values=data.series()
    val suggestion=data.optJSONObject("option")?.takeIf{!it.optBoolean("early")||plan.morning.advance}
    val alternative=suggestion?.let{it.optBoolean("alternate",!it.optBoolean("early"))}==true
    val projected=data.optBoolean("projected")
    val previous=data.optInt("previous",-1)
    val last=maxOf(data.optInt("lag"),values.lastOrNull()?:0)
    val growing=data.optInt("trend")>0||previous>=0&&last-previous>=plan.morning.step
    val trend=when{
        data.optInt("trend")>0->"拡大傾向"
        data.optInt("trend")<0->"回復傾向"
        data.optBoolean("bunched")->"列車が接近"
        else->""
    }
    val heading=when{
        suggestion!=null->hm(suggestion.getInt("leave"))+" までに出発"+when{
            suggestion.optInt("advanceBy")>0->"（"+suggestion.optInt("advanceBy")+"分早く）"
            alternative->"・別経路"
            else->""
        }
        kind=="cancel"->"いつもの便が運休"
        kind=="deadline"->if(projected)"到着期限に注意" else "希望時刻を過ぎる見込み"
        kind=="impact"->"到着が遅れる見込み"
        kind=="normal"&&data.has("leaveBy")->hm(data.getInt("leaveBy"))+" までに出発"
        kind=="normal"->"大きな遅れは見られません"
        kind=="recovery"->"遅れが落ち着いてきました"
        kind=="missing"->"遅れを確認できません"
        data.optBoolean("stopped")->"同じ区間で遅れが増加"
        growing->"遅れが拡大しています"
        data.optInt("trend")<0&&last>0->"遅れが縮小しています"
        data.optBoolean("bunched")->"列車の間隔が詰まっています"
        data.optBoolean("gap")->"運転間隔に乱れ"
        else->"遅れが出ています"
    }
    val detail=when{
        data.optBoolean("stopped")->data.optString("spot")+"　位置に変化なし"
        data.optBoolean("cancel")->"予定の便が運休"
        data.has("catch")->hm(data.getInt("catch"))+"発に間に合う見込み"
        data.optString("spot").isNotEmpty()->data.optString("spot").removeSuffix("付近")+"付近で遅れ増加"
        data.optString("loc").isNotEmpty()->"予定の便　"+data.getString("loc")
        data.optBoolean("gap")->"発車間隔にばらつき"
        data.has("typical")->"同じ曜日・時間帯は通常 "+data.getInt("typical")+"分遅れ"
        else->plan.first.line.direction(plan.first.from,plan.first.dir)
    }
    val delayText=when{
        values.isEmpty()&&!data.optBoolean("known")->"遅れ未確認"
        previous>=0&&previous!=last&&kind!="normal"->"遅れ　"+previous+"分 → "+last+"分"
        data.optBoolean("known")&&data.optInt("lag")>(values.maxOrNull()?:0)->"予定の便　"+last+"分遅れ"
        values.size>1&&values.min()==values.max()->"直近"+values.size+"本　"+(if(last==0)"定刻" else last.toString()+"分遅れ")
        values.size>1->"直近"+values.size+"本　"+values.min()+"〜"+values.max()+"分遅れ"
        else->if(last==0)"定刻" else last.toString()+"分遅れ"
    }
    val target=plan.legs.last().destination()
    val summary=when{
        data.optBoolean("cancel")&&!data.has("arrival")->"いつもの便が運休"
        !data.has("arrival")->if(data.has("train"))hm(data.getInt("train"))+"発予定　"+detail else detail
        else->(if(projected)"先行便と同じ遅れなら " else "")+target+" "+
            (if(data.getInt("scheduled")!=data.getInt("arrival"))hm(data.getInt("scheduled"))+" → " else "")+
            hm(data.getInt("arrival"))+(if(data.optBoolean("uncertain"))"頃" else "着見込")
    }
    val better=suggestion?.let{
        val label=if(alternative)plan.morning.alt.joinToString("・"){c->c.line.code} else if(it.optBoolean("early"))"前の便" else "別の便"
        label+"　"+hm(it.getInt("depart"))+"発 → "+hm(it.getInt("end"))+"着見込"
    }
    val body=if(better!=null)listOfNotNull(better,if(data.has("arrival"))"いつも通りなら "+hm(data.getInt("arrival"))+"着見込み" else null).joinToString("\n")
        else listOfNotNull(summary,if(kind!="normal")delayText else null).joinToString("\n")
    val risk=kind in listOf("deadline","cancel","impact")
    val quiet=kind in listOf("normal","recovery","missing")||kind=="delay"&&(!growing||data.optBoolean("uncertain"))
}
