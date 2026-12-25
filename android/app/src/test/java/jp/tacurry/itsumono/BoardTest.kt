package jp.tacurry.itsumono

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class BoardTest {
    private val line=Line(JSONObject("""{"id":"JR-East.Saikyo","name":"埼京線","code":"JA",
        "stops":[["a","十条"],["b","板橋"],["c","池袋"]]}"""))
    private val base=Config(line,0,1)
    private val now=Instant.parse("2026-12-25T07:40:00+09:00").toEpochMilli()
    private fun row(time:Int,delay:Int?)=JSONObject().put("kind","各駅停車").put("end","大崎")
        .put("loc","赤羽 → 十条").put("time",time).put("arrival",time+9)
        .put("at",now).put("until",now+90000).put("delay",delay?:JSONObject.NULL)

    @Test fun walkAndDelay() {
        val rows=listOf(row(461,0),row(468,2),row(469,0),row(471,0))
        val found=select(base.copy(walk=10),rows,now)
        assertEquals(listOf(470,471),found.map{it.depart})
        assertTrue(found.first().delayed)
        assertTrue(found.last().onTime)
        assertEquals(479,found.first().arrival)
        assertEquals(470,select(base.copy(ready=now+600000),rows,now+60000).first().depart)
    }
    @Test fun expireObservations() {
        val entries=select(base.copy(limit=3),listOf(row(463,null),row(464,0).put("seconds",30),row(465,2)),now)
        assertFalse(entries[0].delayKnown)
        assertFalse(entries[1].onTime)
        assertTrue(entries[1].subMinute)
        assertTrue(entries[2].delayed)
        val data=Result(entries,emptyList(),stamp=now)
        assertTrue(automatic(base,data,now))
        val latest=cachedResult(data.encode(),base,now+90000)!!
        assertFalse(automatic(base,latest,now+90000))
        assertTrue(latest.trains.all { !it.onTime && !it.delayKnown && !it.subMinute && it.loc.isEmpty() })
        assertEquals(465,latest.trains.last().depart)
        assertEquals(474,latest.trains.last().arrival)
        assertNull(cachedResult(data.encode(),base,now+910000))
    }
    @Test fun independentProfiles() {
        val profile=Profile(base.copy(ready=now+600000),"朝",85,base.copy(from=2,dir=-1,mode=1),setOf(5),23*60,60)
        val p=Profile.decode(profile.encode())!!
        val midnight=Instant.parse("2026-12-26T00:00:00+09:00").toEpochMilli()
        assertFalse(p.alternate(now))
        assertTrue(p.alternate(midnight))
        assertFalse(p.alternate(midnight+3600000))
        assertEquals("池袋",p.active(midnight).station)
        assertEquals(0L,p.duplicate().main.ready)
        assertEquals(85,p.duplicate().opacity)
        val updated=p.change(midnight,p.active(midnight).copy(mode=0))
        assertEquals(1,p.active(midnight).mode)
        assertEquals(0,updated.active(midnight).mode)
        assertEquals(2,updated.main.mode)
        assertEquals(0L,p.active(now+4200000).ready)
    }
}
