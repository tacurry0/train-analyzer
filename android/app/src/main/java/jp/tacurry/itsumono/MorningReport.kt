package jp.tacurry.itsumono

import org.json.JSONObject

internal class MorningReport(val plan:AlertPlan,val data:JSONObject,val kind:String){
    val values=data.series()
    val suggestion=data.optJSONObject("option")?.takeIf{!it.optBoolean("early")||plan.morning.advance}
    val alternative=suggestion?.optBoolean("early")==false
    val projected=data.optBoolean("projected")
    val previous=data.optInt("previous",-1)
    val last=maxOf(data.optInt("lag"),values.lastOrNull()?:0)
    val growing=previous>=0&&last-previous>=plan.morning.step
    val trend=when{
        values.size<3->""
        values.last()-values.first()>=plan.morning.step->"拡大傾向"
        values.first()-values.last()>=plan.morning.step->"縮小傾向"
        else->"横ばい"
    }
    val heading=when{
        kind=="cancel"->"いつもの便が運休"
        alternative->"別経路のほうが早く到着"
        suggestion!=null->hm(suggestion.getInt("leave"))+" までの出発がおすすめ"
        kind=="deadline"->if(projected)"到着期限に注意" else "希望時刻を過ぎる見込み"
        kind=="impact"->"到着が遅れる見込み"
        kind=="normal"->"大きな遅れは見られません"
        kind=="recovery"->"遅れが落ち着いてきました"
        kind=="missing"->"遅れを確認できません"
        data.optBoolean("stopped")->"同じ区間で遅れが増加"
        growing||trend=="拡大傾向"->"遅れが拡大しています"
        previous>last&&last>0->"遅れが縮小しています"
        data.optBoolean("gap")->"運転間隔に乱れ"
        else->"遅れが出ています"
    }
    val detail=when{
        data.optBoolean("stopped")->data.optString("spot")+"　位置に変化なし"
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
        !data.has("arrival")->if(data.has("train"))hm(data.getInt("train"))+"発予定　"+detail else detail
        else->(if(projected)"先行便と同じ遅れなら " else "")+target+" "+
            (if(data.getInt("scheduled")!=data.getInt("arrival"))hm(data.getInt("scheduled"))+" → " else "")+
            hm(data.getInt("arrival"))+"着見込"
    }
    val better=suggestion?.let{
        val label=if(alternative)plan.morning.alt.joinToString("・"){c->c.line.code} else "前の便"
        label+"　"+hm(it.getInt("depart"))+"発 → "+hm(it.getInt("end"))+"着見込"
    }
    val body=listOfNotNull(delayText,if(data.has("arrival"))detail else null,summary,better).joinToString("\n")
    val risk=kind in listOf("deadline","cancel","impact")
    val quiet=kind in listOf("normal","recovery","missing")||kind=="delay"&&!growing
}
