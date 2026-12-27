import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

enum RailClock {
    // Tokyo has no DST. Service-day minutes continue to 26:59.
    static func day(_ date: Date) -> Int { Int((date.timeIntervalSince1970 + 21600) / 86400) }
    static func minute(_ date: Date) -> Int { (Int(date.timeIntervalSince1970 / 60) + 360) % 1440 + 180 }
    static func time(_ minute: Int) -> String { String(format: "%02d:%02d", minute / 60 % 24, minute % 60) }
    static func date(_ minute: Int, on date: Date) -> Date {
        Date(timeIntervalSince1970: Double(day(date) * 86400 - 32400 + minute * 60))
    }
}

struct Line: Codable {
    let id: String
    let name: String
    let color: String?
    let code: String?
    let asc: String?
    let desc: String?
    let stops: [[String]]

    var boards: [Board] {
        let hubs = Set(["新宿","池袋","東京","八王子","立川","渋谷","大宮","横浜","上野","品川","小川","高尾","千葉","赤羽","高田馬場"])
        return stops.indices.flatMap { i -> [Board] in
            guard stops[i].count >= 2 else { return [] }
            return [1,-1].compactMap { dir -> Board? in
                let indices = Array(stride(from: i + dir, to: dir > 0 ? stops.count : -1, by: dir))
                guard let next = indices.first, let last = indices.last, stops[next].count > 1, stops[last].count > 1 else { return nil }
                let hub = indices.first { stops[$0].count > 1 && hubs.contains(stops[$0][1]) }
                let direction: String
                if id == "JR-East.Yamanote" {
                    let inner = (dir > 0 ? asc : desc)?.contains("Inner") == true
                    direction = (inner ? "内回り・" : "外回り・") + stops[next][1]
                } else {
                    let head = stops[hub ?? next][1], end = stops[last][1]
                    direction = head == end ? head : head + "・" + end
                }
                var targets = [next]
                if id != "JR-East.Yamanote" {
                    for j in [hub,last].compactMap({$0}) where !targets.contains(j) { targets.append(j) }
                }
                return Board(line: id, name: name, code: code ?? "鉄道", color: color ?? "#438BDD",
                             station: stops[i][1], stop: stops[i][0], from: i, dir: dir,
                             direction: direction + "方面", targets: targets)
            }
        }
    }
}

struct Board: Codable, Identifiable, Hashable {
    let line, name, code, color, station, stop: String
    let from, dir: Int
    let direction: String
    let targets: [Int]
    var id: String { "\(line)/\(stop)/\(dir)" }
    var link: URL? {
        var parts = URLComponents(string: "trainanalyzer://station")
        parts?.queryItems = [URLQueryItem(name: "board", value: id)]
        return parts?.url
    }
    func matches(_ query: String) -> Bool {
        let q = query.replacingOccurrences(of: "駅", with: "").trimmingCharacters(in: .whitespaces)
        return q.isEmpty || [station,stop,code,name].contains { $0.localizedCaseInsensitiveContains(q) }
    }
}

struct Call: Codable {
    let time: Int
    let end, number, kind, loc: String?
    let delay: Int?
    let at, until: Double?
    let cancelled: Bool?
    var key: String { "\(time)/\(number ?? "")/\(end ?? "")/\(kind ?? "")" }
    func live(at date: Date) -> Bool {
        let ms = date.timeIntervalSince1970 * 1000
        guard let at, let until else { return false }
        return at > 0 && at <= ms + 10000 && ms < min(until, at + 300000)
    }
}

struct Train: Identifiable {
    let call: Call
    let departure: Int
    let confirmed: Bool
    let position: String?
    var id: String { call.key }
    var destination: String {
        guard let end = call.end, !end.isEmpty else { return "行先未確認" }
        return ["行","回り","方面","行先不明"].contains(where: end.hasSuffix) ? end : end + "行"
    }
}

struct Feed: Codable {
    let ts: Double
    let rows: [Call]
    let unavailable: String?
    let legacy: Bool?
    var observed: Date { Date(timeIntervalSince1970: ts / 1000) }
    func trains(at date: Date, walk: Int, offline: Bool = false) -> [Train] {
        guard RailClock.day(observed) == RailClock.day(date), unavailable != "table" else { return [] }
        let threshold = RailClock.minute(date) + max(0,min(60,walk))
        return rows.compactMap { call -> Train? in
            guard call.cancelled != true, (180..<1620).contains(call.time) else { return nil }
            let live = !offline && unavailable != "live" && call.live(at: date)
            let known = live && (call.delay ?? -1) >= 0
            let departure = call.time + (known ? call.delay ?? 0 : 0)
            guard departure >= threshold else { return nil }
            let loc = live && call.loc != "位置未確認" && call.loc != "" ? call.loc : nil
            return Train(call: call, departure: departure, confirmed: known, position: loc)
        }.sorted { ($0.departure, $0.call.time) < ($1.departure, $1.call.time) }
    }
    // Rotate expired positions and departures locally, even between network reloads.
    func changes(after date: Date, walk: Int) -> [Date] {
        let end = min(date.addingTimeInterval(90*60), RailClock.date(1620, on: date))
        var times = Set([end])
        for call in rows {
            for delay in [0,max(0,call.delay ?? 0)] {
                times.insert(RailClock.date(call.time + delay - walk + 1, on: date))
            }
            if let until = call.until, let at = call.at {
                times.insert(Date(timeIntervalSince1970: min(until, at + 300000) / 1000))
            }
        }
        return times.filter { $0 > date && $0 <= end }.sorted()
    }
}

enum RailAPI {
    static let origin = "https://train-analyzer.tacurry.workers.dev"
    static let allowed = Set(["/api/lines","/api/station","/api/departures","/api/train"])
    static func request(_ path: String) async throws -> (Data, Int) {
        guard let url = URL(string: origin + path), url.host == "train-analyzer.tacurry.workers.dev",
              allowed.contains(url.path), path.hasPrefix("/api/") else { throw URLError(.badURL) }
        var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 10)
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        let (bytes, response) = try await URLSession.shared.data(for: req)
        guard let http = response as? HTTPURLResponse, response.url?.host == url.host, bytes.count < 5_000_000
        else { throw URLError(.badServerResponse) }
        return (bytes, http.statusCode)
    }
    private static func file(_ key: String) -> URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("rail-" + key.replacingOccurrences(of: "/", with: "_") + ".json")
    }
    static func catalog() async throws -> [Board] {
        let url = file("lines")
        let cache = try? Data(contentsOf: url)
        let decoder = JSONDecoder()
        func decode(_ bytes: Data) throws -> [Board] {
            let boards = try decoder.decode([Line].self, from: bytes).flatMap(\.boards)
            var seen = Set<String>()
            return boards.filter { seen.insert($0.id).inserted }
        }
        if let cache, let modified = try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate,
           Date().timeIntervalSince(modified) < 6*3600, let boards = try? decode(cache), !boards.isEmpty { return boards }
        do {
            let (data,status) = try await request("/api/lines")
            guard status == 200 else { throw URLError(.badServerResponse) }
            let boards = try decode(data)
            guard !boards.isEmpty else { throw URLError(.cannotParseResponse) }
            try? data.write(to: url, options: .atomic)
            return boards
        } catch {
            if let cache { return try decode(cache) }
            throw error
        }
    }
    static func board(_ b: Board) async throws -> Feed {
        let q = "line=\(b.line)&from=\(b.from)"
        let (bytes,status) = try await request("/api/station?\(q)&dir=\(b.dir)")
        if status == 404 {
            let feeds = await withTaskGroup(of: Feed?.self) { group in
                for j in b.targets {
                    group.addTask {
                        guard let (data,code) = try? await request("/api/departures?\(q)&to=\(j)"), code == 200,
                              let feed = try? JSONDecoder().decode(Feed.self, from: data), feed.unavailable != "table"
                        else { return nil }
                        return feed
                    }
                }
                var results = [Feed]()
                for await part in group { if let part { results.append(part) } }
                return results
            }
            guard let newest = feeds.max(by: { $0.ts < $1.ts }) else { throw URLError(.badServerResponse) }
            var rows = [String:Call]()
            for part in feeds where RailClock.day(part.observed) == RailClock.day(newest.observed) {
                for call in part.rows where (rows[call.key]?.at ?? -1) < (call.at ?? 0) { rows[call.key] = call }
            }
            return Feed(ts: newest.ts, rows: Array(rows.values), unavailable: nil, legacy: true)
        }
        guard status == 200 else { throw URLError(.badServerResponse) }
        let feed = try JSONDecoder().decode(Feed.self, from: bytes)
        guard feed.unavailable != "table" else { throw URLError(.cannotLoadFromNetwork) }
        return feed
    }
    static func latest(_ board: Board) async -> (Feed?, Bool) {
        let url = file(board.id)
        let now = Date()
        if let feed = try? await self.board(board), RailClock.day(feed.observed) == RailClock.day(now),
           abs(now.timeIntervalSince(feed.observed)) < 900 {
            try? JSONEncoder().encode(feed).write(to: url, options: .atomic)
            return (feed, false)
        }
        if let data = try? Data(contentsOf: url), let old = try? JSONDecoder().decode(Feed.self, from: data),
           (0..<900).contains(now.timeIntervalSince(old.observed)), RailClock.day(old.observed) == RailClock.day(now) {
            return (old, true)
        }
        return (nil,true)
    }
}
