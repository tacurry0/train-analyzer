package jp.tacurry.itsumono

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class AlertTest {
    private val line=Line(JSONObject("""{"id":"JR-East.SaikyoKawagoe","name":"埼京線","code":"JA",
        "stops":[["a","十条"],["b","板橋"],["c","池袋"],["d","新宿"]]}"""))
    private val start=Config(line,0,1,walk=10,to=3)
    private val now=Instant.parse("2026-12-25T07:40:00+09:00").toEpochMilli()
    private val date=LocalDate.parse("2026-12-25")
    private val plan=AlertPlan(101,"朝",listOf(start))
    private fun t(time:Int,delay:Int=0,number:String="123A")=Departure(time,time+delay,time+10+delay,
        "各駅停車","新宿","十条 → 板橋",false,true,now+120000,false,false,number)

    @Test fun missedConnectionChangesEtaOnce(){
        val p=plan.copy(route=true,legs=listOf(start,Config(line,3,-1,to=0)))
        val feeds=listOf(BoardFeed(emptyList()),BoardFeed(listOf(t(486),t(494))))
        val safe=tripImpact(p,feeds,t(472,1),now)!!
        assertFalse(safe.affected)
        val missed=tripImpact(p,feeds,t(472,2),now)!!
        assertEquals(496,missed.scheduled)
        assertEquals(504,missed.actual)
        val memory=JSONObject()
        assertNull(impactChange(missed,"first",memory))
        assertTrue(impactChange(missed,"first",memory,500)!!.important)
        assertNull(impactChange(missed,"first",memory))
        assertNull(impactChange(safe,"first",memory))
        assertNotNull(impactChange(missed.copy(actual=515),"first",memory))
        assertNull(tripImpact(p,feeds.take(1),t(472),now))
    }

    @Test fun progressRequiresCurrentPosition(){
        val train=t(472)
        assertEquals(0,journeyProgress(start,train,now))
        assertEquals(33,journeyProgress(start,train.copy(loc="板橋 → 池袋"),now))
        assertNull(journeyProgress(start,train.copy(loc="池袋 → 板橋"),now))
        assertNull(journeyProgress(start,train,now+3*MINUTE))
    }

    @Test fun rideSwitchesFocusOnBoarding(){
        val next=Config(line,3,-1,to=0)
        val impact=TripImpact("十条",496,499,true)
        val before=RideCard(start,t(465),false,next,t(480),impact,now,false)
        assertEquals("十条",before.station)
        assertEquals("あと5分",before.status)
        assertEquals(465,before.time)
        assertEquals(0,before.track?.from)
        assertTrue(before.body.indexOf("新宿で乗換")<before.body.indexOf("08:19着"))
        assertFalse(before.body.contains("徒歩"))
        val aboard=RideCard(start,t(465,2),true,next,t(481),impact,now,false)
        assertEquals("新宿",aboard.station)
        assertEquals(477,aboard.time)
        assertEquals("乗換",aboard.action)
        assertEquals(3,aboard.track?.from)
        // The title prioritizes the onward train. Keep the delayed arrival in the body.
        assertEquals("新宿　08:01発　余裕わずか",aboard.title)
        assertTrue(aboard.body.contains("新宿 07:55 → 07:57着"))
        assertTrue(aboard.body.contains("08:16 → 08:19着"))
        assertEquals(496,aboard.originalEta)
        assertEquals(499,aboard.eta)
    }

    @Test fun staleRideDoesNotShowOldDelayOrConnection(){
        val card=RideCard(start,t(465,2),true,Config(line,3,-1,to=0),t(480),
            TripImpact("十条",496,499,true),now+3*MINUTE,true)
        assertNull(card.track)
        assertNull(card.change)
        assertFalse(card.showFinal)
        assertEquals("再確認中",card.status)
        assertFalse(card.body.contains("08:19"))
        assertFalse(card.title.contains("→"))
        assertTrue(card.approx)
    }

    @Test fun morningUsesReachableAlternativeOnly(){
        val p=plan.copy(type=AlertKind.MORNING,time=390,duration=100,route=true,
            morning=Morning(leave=470,deadline=492))
        val feed=BoardFeed(listOf(t(468),t(474),t(480,8)))
        val state=JSONObject()
        val s=MorningCheck.assess(p,listOf(feed),now,state)
        assertEquals(498,s.getInt("arrival"))
        assertEquals(464,s.getJSONObject("option").getInt("leave"))
        assertEquals(484,s.getJSONObject("option").getInt("end"))
        assertEquals("deadline",MorningCheck.decide(p,s,state))
        assertNull(MorningCheck.decide(p,s,state))
        assertEquals(p.morning,AlertPlan.decode(p.encode())!!.morning)
        val old=JSONObject(p.encode()).apply{remove("morning");put("type","BOARD")}
        assertEquals(AlertKind.BOARD,AlertPlan.decode(old.toString())!!.type)
    }

    @Test fun morningForecastAndMissing(){
        val p=plan.copy(type=AlertKind.MORNING,time=390,duration=100,route=true,morning=Morning(470,492))
        val state=JSONObject()
        val feed=BoardFeed(listOf(t(480).copy(delayKnown=false,validUntil=0)),listOf(t(450,3),t(455,5),t(460,7)))
        val s=MorningCheck.assess(p,listOf(feed),now,state)
        assertEquals(listOf(3,5,7),s.series())
        assertTrue(s.getBoolean("projected"))
        assertEquals(495,s.getInt("arrival"))
        // Other trains' delays are not evidence that this train will miss a deadline.
        assertFalse(s.getBoolean("evidence"))
        assertFalse(s.has("option"))
        assertEquals("delay",MorningCheck.decide(p,s,state))
        assertNull(MorningCheck.decide(p,MorningCheck.assess(p,listOf(BoardFeed(emptyList())),now+4*MINUTE,state),state))
        assertNull(MorningCheck.decide(p,JSONObject("""{"series":[0,0]}"""),state))
        val recovered=JSONObject("""{"series":[0,0],"known":true,"arrival":490,"scheduled":490}""")
        assertEquals("recovery",MorningCheck.decide(p,recovered,state))
        assertNull(MorningCheck.decide(p,recovered,state))
    }

    @Test fun singleStationQuietGrowth(){
        val p=plan.copy(type=AlertKind.MORNING,legs=listOf(start.copy(to=null)))
        val state=JSONObject()
        fun check(a:Int,b:Int)=MorningCheck.decide(p,JSONObject().put("series",org.json.JSONArray(listOf(a,b))),state)
        assertNull(check(0,1))
        assertEquals("delay",check(3,4))
        assertNull(check(4,5))
        assertEquals("delay",check(4,7))
        assertEquals("recovery",check(0,1))
    }

    @Test fun boardNoWalk(){
        val rows=eligible(start,BoardFeed(listOf(t(461),t(468,2),t(469),t(471))),now)
        assertEquals(listOf(470,471),rows.map{it.depart})
        val msg=plan.boardText(rows)
        assertTrue(msg.contains("07:48 → 07:50"))
        assertFalse(msg.contains("徒歩"))
        assertFalse(msg.contains("10分"))
    }

    @Test fun repeatAndHoliday(){
        assertEquals(now,plan.next(now-1))
        assertEquals(now,plan.inWindow(now))
        assertEquals(null,plan.inWindow(now+30*MINUTE))
        assertEquals(date.plusDays(3).atMinute(460),plan.next(now))
        assertEquals(null,plan.copy(enabled=false).next(now))
        assertNull(plan.copy(pauseThrough=date.toEpochDay()).inWindow(now))
        assertEquals(now,plan.copy(pauseThrough=date.toEpochDay()-1).inWindow(now))
        val holiday=LocalDate.of(2027,1,1).atMinute(460)
        assertNull(plan.inWindow(holiday))
        assertEquals(holiday,plan.copy(skip=false).inWindow(holiday))
        val p=AlertPlan.decode(plan.encode())!!
        assertEquals(plan.first.walk,p.first.walk)
        assertEquals("十条",p.first.station)
        assertEquals(plan.days,p.days)
    }

    @Test fun night(){
        val evening=plan.copy(time=1435,days=setOf(5))
        assertEquals(date.atMinute(1435),evening.inWindow(date.plusDays(1).atMinute(3)))
        val night=plan.copy(type=AlertKind.LEAVE,time=5,days=setOf(6))
        assertEquals(date.atMinute(1433),night.next(now))
        assertEquals(date.atMinute(1433),night.inWindow(date.atMinute(1434)))
    }

    @Test fun leaveEarlyAndLate(){
        val p=plan.copy(type=AlertKind.LEAVE,time=472)
        assertEquals(now,p.due(date))
        val train=t(472,5)
        assertEquals(now,p.leaveDue(now,train))
        assertEquals(now+5*MINUTE,p.copy(allowDelay=true).leaveDue(now,train))
        assertEquals(472,p.leaveTarget(now,BoardFeed(listOf(t(471),train)),now)!!.time)
    }

    @Test fun noFalseRecoveryOrDuplicate(){
        val memory=JSONObject()
        fun note(d:Int)=changeFor(t(472,d),3,memory)
        assertNull(note(1));assertNull(note(0))
        assertNotNull(note(3));assertNull(note(3));assertNull(note(4));assertNotNull(note(6))
        assertNull(changeFor(t(472,6).at(now+140000),3,memory))
        assertNull(changeFor(t(472).copy(subMinute=true),3,memory))
        assertTrue(note(2)!!.title.contains("縮小"))
        assertTrue(note(0)!!.title.contains("定刻"))
        assertNull(note(0))
        assertTrue(changeFor(t(472).copy(cancelled=true),3,memory)!!.important)
        assertNull(changeFor(t(472).copy(cancelled=true),3,memory))
    }

    @Test fun noImpossibleConnection(){
        val p=plan.copy(legs=listOf(start,Config(line,3,-1,to=0)))
        val missed=t(489)
        val risk=chooseLink(p,listOf(BoardFeed(emptyList()),BoardFeed(listOf(missed))),0,t(478),missed,now)!!
        assertNull(risk.target)
        assertTrue(risk.warning!!.important)
        val expired=BoardFeed(listOf(t(472,7))).match(t(472),true,now+3*MINUTE)!!
        assertFalse(expired.delayKnown)
        assertEquals("",expired.loc)
    }

    @Test fun connectionAndAlight(){
        val p=plan.copy(legs=listOf(start,Config(line,3,-1,to=0)))
        val old=t(489)
        val new=t(497)
        val link=chooseLink(p,listOf(BoardFeed(emptyList()),BoardFeed(listOf(old,new))),0,t(478),old,now)!!
        assertEquals(497,link.target!!.depart)
        assertTrue(link.warning!!.body.contains("残り1分"))
        assertNull(transferWarning(486,old,new,3,"新宿"))
        assertEquals(1,stopsLeft(start,"池袋 → 新宿"))
        assertEquals(2,stopsLeft(start,"板橋付近"))
        assertNull(stopsLeft(start,"池袋 → 板橋"))
        assertTrue(alightDue(1,start,t(478).copy(loc="池袋 → 新宿"),now))
        assertFalse(alightDue(1,start,t(478).copy(loc="板橋付近"),now))
        assertTrue(alightDue(2,start,t(478).copy(loc="板橋付近"),now))
        assertTrue(alightDue(5,start,t(455),now))
        assertFalse(alightDue(0,start,t(455),now))
        assertTrue(alightDue(1,start,t(452).copy(loc="位置未確認"),now))
    }
}
