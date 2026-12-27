import Foundation

let now = ISO8601DateFormatter().date(from: "2026-12-27T07:40:00+09:00")!
let ms = now.timeIntervalSince1970 * 1000
func service(_ time: Int, _ delay: Int?, cancelled: Bool = false) -> Call {
    Call(time: time, end: "新宿", number: String(time), kind: "快速", loc: "巣鴨 → 大塚",
         delay: delay, at: ms, until: ms + 120000, cancelled: cancelled)
}
let feed = Feed(ts: ms, rows: [service(471,nil),service(468,2),service(469,0),
                              service(470,0,cancelled: true), service(461,0)],unavailable: nil,legacy: false)
let trains = feed.trains(at: now,walk: 10)
precondition(trains.map(\.departure) == [470,471])
precondition(trains[0].confirmed && trains[0].position == "巣鴨 → 大塚")
precondition(!trains[1].confirmed)
precondition(feed.trains(at: now,walk: 10,offline: true).map(\.departure) == [471])
precondition(feed.trains(at: now.addingTimeInterval(120),walk: 0).allSatisfy { !$0.confirmed && $0.position == nil })
precondition(feed.trains(at: now.addingTimeInterval(86400),walk: 0).isEmpty)
let times = feed.changes(after: now,walk: 10)
precondition(times.contains(now.addingTimeInterval(60)) && times.contains(now.addingTimeInterval(120)))
let midnight = RailClock.date(1443,on: now)
precondition(RailClock.time(RailClock.minute(midnight)) == "00:03")
precondition(RailClock.day(now) == RailClock.day(midnight))
precondition(RailClock.day(now)+1 == RailClock.day(RailClock.date(1620,on: now)))
let line = Line(id: "JR-East.Test",name: "線",color: nil,code: "X",asc: nil,desc: nil,
                stops: [["A","十条"],["B","板橋"],["C","池袋"]])
precondition(line.boards.count == 4 && line.boards[0].targets == [1,2])
precondition(line.boards[0].matches("十条駅") && line.boards[0].link?.host == "station")
print("Rail - OK")
