package jp.tacurry.itsumono

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class RideLinkTest{
    @Test fun commuterTiming(){
        val c=a.copy(walk=10,clockMode=2)
        assertEquals(2,c.json().config().clockMode)
        assertEquals("今出発",departureLabel(train(656,667),2,10,0L,now))
        assertEquals("出発まで5分",departureLabel(train(660,674),2,10,0L,now))
        assertEquals("あと15分",departureLabel(train(660,674),1,10,0L,now))
    }
    @Test fun earlierAlternative(){
        val c=a.copy(walk=5)
        val plan=AlertPlan(1,"test",listOf(c),morning=Morning(655,680))
        val before=BoardFeed(listOf(train(660,678,8)))
        val alt=BoardFeed(listOf(train(656,677)))
        val s=MorningCheck.assess(plan,listOf(before,alt),now,JSONObject())
        val r=MorningReport(plan,s,"deadline")
        assertTrue(r.alternative)
        assertTrue(r.heading.contains("4分早く"))
        assertEquals(651,r.suggestion!!.getInt("leave"))
        assertEquals("deadline",MorningCheck.decide(plan,s,JSONObject()))
    }
    @Test fun onlyFreshSameTrain(){
        val p=AlertPlan(2,"test",listOf(a),morning=Morning(660))
        val state=JSONObject()
        fun read(lag:Int,n:Int):JSONObject{
            val t=train(660,678,lag).copy(validUntil=now+(n+2)*60000L)
            val old=train(658,675,12).copy(validUntil=now)
            return MorningCheck.assess(p,listOf(BoardFeed(listOf(old,t))),now+n*60000L,state)
        }
        assertEquals(listOf(1),read(1,0).series())
        assertEquals(1,read(4,1).getInt("trend"))
        assertEquals(-1,read(3,2).getInt("trend"))
    }
    private val now=Instant.parse("2026-12-25T01:45:00Z").toEpochMilli()
    private val line=Line(JSONObject("{id:'JR-East.Example',name:'テスト線',stops:[[0,'十条'],[1,'板橋'],[2,'池袋'],[3,'新宿']]}"))
    private val a=Config(line,0,1,to=2)
    private val b=Config(line,2,1,to=3)
    private fun train(time:Int,end:Int,lag:Int=0)=Departure(time,time+lag,end+lag,"普通","新宿","",false,true,now+1200000,number=time.toString())
    private val first=train(642,649,3)
    private val next=train(655,670,4)
    private val after=train(662,679)
    private val link=RideLink(listOf(next,after))
    private fun resolve(t:Departure,d:Departure=next,buffer:Int=3)=rideLink(b,BoardFeed(listOf(d,after)),t,link,buffer,now,true,null)
    @Test fun bothDelayed(){
        val r=resolve(first)
        assertEquals(7,r.target!!.depart-first.arrival!!)
        assertNull(r.missed)
        assertEquals(after,r.advance().target)
    }
    @Test fun displayTimes(){
        val card=RideCard(a,first,true,b,next,TripImpact("新宿",670,674,false),now,false,link)
        assertTrue(card.body.contains("10:49 → 10:52着"))
        assertTrue(card.body.contains("11:10 → 11:14着"))
        assertTrue(card.title.contains("10:55 → 10:59発"))
        assertEquals("10:49着",train(642,649).arrivalLabel())
        assertEquals("23:59 → 00:03",clockPair(1439,1443))
    }
    @Test fun insufficientAndCancelled(){
        assertEquals(after,resolve(first,buffer=8).target)
        assertEquals(next,resolve(first,buffer=8).missed)
        assertEquals(next,resolve(first,buffer=7).target)
        assertEquals(after,resolve(first,next.copy(cancelled=true)).target)
        assertNull(rideLink(b,BoardFeed(emptyList()),first,link,8,now,true,null).target)
    }
    @Test fun confirmationRequired(){
        val later=now+15*MINUTE
        val s=rideLink(b,BoardFeed(listOf(after),listOf(next)),first,link,3,later,true,null)
        assertEquals(next,s.confirm)
        assertEquals(after,s.target)
        assertNull(rideLink(b,BoardFeed(listOf(after)),first,link,3,later,false,null).confirm)
    }
    @Test fun missedTapSurvivesRefresh(){
        val later=now+25*MINUTE
        val result=rideLink(b,BoardFeed(emptyList()),first,link,3,later,true,null)
        assertEquals(659,result.confirm?.depart)
        val refreshed=rideLink(b,BoardFeed(listOf(after)),first,result,3,later+MINUTE,true,null)
        assertEquals(659,refreshed.confirm?.depart)
        assertFalse(refreshed.confirm!!.delayKnown)
        assertEquals(659,rideLink(b,BoardFeed(listOf(next)),first,result,3,later,true,null).confirm?.depart)
        val cancelled=next.copy(cancelled=true,validUntil=later+MINUTE)
        assertNull(rideLink(b,BoardFeed(listOf(cancelled)),first,result,3,later,true,null).confirm)
    }
    @Test fun noFalseLive(){
        val x=rideLink(b,BoardFeed(emptyList(),failed=true),first,link,3,now,true,null)
        val card=RideCard(a,first,true,b,next,null,now,false,x)
        assertNull(card.change)
        assertNull(card.eta)
        assertEquals("再確認中",card.changeText)
        assertFalse(next.at(now+45*MINUTE).delayKnown)
    }
    @Test fun callsBeforeExit(){
        val t=first.copy(loc="十条 → 板橋",stopsRemaining=1)
        assertTrue(alightDue(1,a,t,now))
        assertTrue(closeToStop(a,t,now))
        assertFalse(closeToStop(a,t.copy(stopsRemaining=2),now))
    }
    @Test fun impactAndDeadline(){
        val plan=AlertPlan(1,"テスト",listOf(a,b),route=true)
        val data=listOf(BoardFeed(listOf(first)),BoardFeed(listOf(next,after)))
        val v=tripImpact(plan,data,first,now,next)!!
        assertEquals(670,v.scheduled)
        assertEquals(674,v.actual)
        assertNull(impactChange(v,"test",JSONObject()))
        assertNotNull(impactChange(v,"test",JSONObject(),671))
        assertEquals(679,tripImpact(plan,data,first,now,null){8}!!.actual)
    }
    @Test fun historyKeepsObservedDelayOnly(){
        val row=JSONObject("{time:642,kind:'普通',number:'642',end:'新宿',arrival:649,delay:3,loc:'板橋'}")
            .put("at",now).put("until",now+MINUTE)
        val feed=JSONObject().put("ts",now).put("rows",org.json.JSONArray().put(row))
        val observed=mergeCalls(emptyList(),feed,now)
        val repeat=mergeCalls(observed,feed,now)
        assertEquals(1,repeat.single().getJSONArray("log").length())
        val timetable=JSONObject("{past:[{time:642,kind:'普通',number:'642',end:'新宿',arrival:649}]}")
        val saved=mergeCalls(repeat,timetable,now+20*MINUTE).single()
        assertEquals(3,saved.getInt("pastDelay"))
        assertFalse(saved.has("loc"))
        assertFalse(saved.has("delay"))
        assertTrue(mergeCalls(repeat,JSONObject(),now+181*MINUTE).isEmpty())
    }
    @Test fun restoreRiddenTrain(){
        val t=first.copy(loc="板橋",stopsRemaining=1)
        assertEquals(t,t.record().departure())
        val expired=t.onBoardAt(now+30*MINUTE)
        assertEquals(645,expired.depart)
        assertEquals(652,expired.arrival)
        assertFalse(expired.delayKnown)
        assertTrue(expired.estimated)
        assertNull(expired.stopsRemaining)
        assertEquals("",expired.loc)
    }
    @Test fun cutoffIsThreeAmInJapan(){
        val justBefore=Instant.parse("2026-12-25T17:59:00Z").toEpochMilli()
        assertEquals(rideDay(now),rideDay(justBefore))
        assertNotEquals(rideDay(now),rideDay(justBefore+MINUTE))
    }
    @Test fun changeBeforeForkOnly(){
        val main=Config(line,0,1,to=3)
        val plan=AlertPlan(1,"test",listOf(main),morning=Morning(alt=listOf(a,b)))
        val here=train(641,669,5).copy(loc="板橋 → 池袋")
        val via=train(641,646,5).copy(loc=here.loc)
        fun check(t:Departure,v:Departure,n:Departure)=branchAt(plan,t,listOf(
            BoardFeed(emptyList(),listOf(v)),BoardFeed(listOf(n))),now,4)
        val outgoing=train(658,668)
        assertEquals("池袋",check(here,via,outgoing)?.via)
        assertNull(check(here,via,outgoing.copy(estimated=true)))
        assertNull(check(here,via,train(658,673)))
        assertNull(check(here.copy(loc="池袋 → 新宿"),via,outgoing))
        assertNull(check(here,via.copy(number="other"),outgoing))
        assertNull(check(here.copy(validUntil=now),via,outgoing))
    }
    @Test fun catchTheEarlierTrain(){
        val start=Instant.parse("2026-12-25T07:30:00+09:00").toEpochMilli()
        val plan=AlertPlan(3,"通勤",listOf(a.copy(walk=10),b),transfer=4,route=true,morning=Morning(460,490))
        fun test(lag:Int,late:Int=0,estimate:Boolean=false):JSONObject{
            val data=listOf(BoardFeed(listOf(train(465,472),train(470,476,lag).copy(estimated=estimate),train(476,483))),
                BoardFeed(listOf(train(475,479),train(482,486,late),train(490,494))))
            return MorningCheck.assess(plan,data,start,JSONObject())
        }
        assertEquals(486,test(0).getInt("arrival"))
        val advice=test(3)
        assertEquals(494,advice.getInt("arrival"))
        assertEquals(455,advice.getJSONObject("option").getInt("leave"))
        assertEquals(486,advice.getJSONObject("option").getInt("end"))
        assertTrue(test(3,2).getBoolean("fragile"))
        assertFalse(test(3,0,true).has("option"))
    }
    @Test fun stopVerificationAndWidgetMigration(){
        val bad=JSONObject().put("time",660).put("arrival",673).put("approx",true)
        assertTrue(select(a,listOf(bad),now).isEmpty())
        assertEquals(1,select(a.copy(to=null),listOf(bad),now).size)
        val old=JSONObject(Profile(a).encode())
        old.remove("follow")
        assertFalse(Profile.decode(old.toString())!!.follow)
        assertTrue(Profile.decode(Profile(a,follow=true).encode())!!.follow)
    }
}
