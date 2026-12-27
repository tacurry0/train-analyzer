import AppIntents
import SwiftUI
import WidgetKit

struct Direction: AppEntity {
    static var typeDisplayRepresentation: TypeDisplayRepresentation = "駅・路線・方面"
    static var defaultQuery = DirectionQuery()
    let id: String
    let station: String
    let detail: String
    init(_ board: Board) {
        id = board.id
        station = board.station
        detail = board.name + "　" + board.direction
    }
    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(station)駅", subtitle: "\(detail)")
    }
}

struct DirectionQuery: EntityStringQuery {
    func entities(for identifiers: [String]) async throws -> [Direction] {
        let catalog = try await RailAPI.catalog()
        return identifiers.compactMap { id in catalog.first { $0.id == id }.map(Direction.init) }
    }
    func entities(matching string: String) async throws -> [Direction] {
        let all = try await RailAPI.catalog()
        let matches = all.filter { $0.matches(string) }
        return (matches.filter { $0.station == string } + matches.filter { $0.station != string })
            .prefix(80).map(Direction.init)
    }
    func suggestedEntities() async throws -> [Direction] {
        let all = try await RailAPI.catalog()
        let names = ["新宿","東京","池袋","渋谷","大宮","上野","横浜"]
        return names.flatMap { name in all.filter { $0.station == name }.prefix(4) }.map(Direction.init)
    }
}

enum SignMode: String, AppEnum {
    case timetable, approach, automatic
    static var typeDisplayRepresentation: TypeDisplayRepresentation = "案内表示"
    static var caseDisplayRepresentations: [SignMode: IntentDisplayRepresentation] = [
        .timetable: "時刻表", .approach: "接近案内", .automatic: "自動切替"
    ]
}

struct SignSettings: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "発車標を編集"
    @Parameter(title: "駅・路線・方面") var board: Direction?
    @Parameter(title: "表示", default: .automatic) var mode: SignMode
    @Parameter(title: "駅までの分数", default: 0, inclusiveRange: (0, 60)) var walk: Int
}

struct FlipBoard: AppIntent {
    static var title: LocalizedStringResource = "時刻表・接近案内を切り替える"
    static var isDiscoverable: Bool = false
    @Parameter(title: "表示対象") var key: String
    @Parameter(title: "接近案内") var approach: Bool
    init() {}
    init(key: String, approach: Bool) { self.key = key; self.approach = approach }
    func perform() async throws -> some IntentResult {
        if key.hasPrefix("mode:"), key.count < 400 {
            UserDefaults.standard.set(approach, forKey: key)
        }
        WidgetCenter.shared.reloadTimelines(ofKind: "DepartureSign")
        return .result()
    }
}

struct Entry: TimelineEntry {
    let date: Date
    var board: Board?
    var trains: [Train] = []
    var status = ""
    var key = ""
    var approach = false
}
struct Provider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> Entry { Entry(date: Date()) }
    func snapshot(for configuration: SignSettings, in context: Context) async -> Entry {
        if context.isPreview {
            let date = Date()
            let board = Board(line: "sample", name: "埼京線", code: "JA", color: "#00AA84", station: "十条",
                              stop: "", from: 0, dir: 1, direction: "池袋・新宿方面", targets: [])
            let trains = [3,10].map { offset -> Train in
                let t = RailClock.minute(date) + offset
                let call = Call(time: t, end: "新宿", number: nil, kind: "各駅停車", loc: nil, delay: nil, at: nil, until: nil, cancelled: nil)
                return Train(call: call, departure: t, confirmed: false, position: nil)
            }
            return Entry(date: date, board: board, trains: trains, status: "表示例")
        }
        return await entries(configuration).first ?? Entry(date: Date())
    }
    func timeline(for configuration: SignSettings, in context: Context) async -> Timeline<Entry> {
        let items = await entries(configuration)
        return Timeline(entries: items, policy: .after(Date().addingTimeInterval(15*60)))
    }
    private func entries(_ config: SignSettings) async -> [Entry] {
        guard let id = config.board?.id else { return [Entry(date: Date())] }
        guard let catalog = try? await RailAPI.catalog(), let board = catalog.first(where: { $0.id == id })
        else { return [Entry(date: Date(),status: "駅情報を取得できません")] }
        let (feed,offline) = await RailAPI.latest(board)
        let now = Date()
        let walk = min(60,max(0,config.walk))
        let key = "mode:\(id):\(config.mode.rawValue):\(walk)"
        let manual = UserDefaults.standard.object(forKey: key) as? Bool
        var dates = feed?.changes(after: now, walk: walk) ?? []
        if offline, let feed { dates.append(feed.observed.addingTimeInterval(900)) }
        return ([now] + dates.filter { $0 > now }.sorted()).map { date in
            let visible = feed.flatMap { f -> Feed? in
                guard RailClock.day(f.observed) == RailClock.day(date), !offline || date.timeIntervalSince(f.observed) < 900 else { return nil }
                return f
            }
            let rows = Array((visible?.trains(at: date, walk: walk, offline: offline) ?? []).prefix(2))
            let auto = config.mode == .automatic && rows.first?.position != nil
            return Entry(date: date,board: board,trains: rows,status: boardStatus(visible,offline: offline),
                         key: key,approach: manual ?? (auto || config.mode == .approach))
        }
    }
}

struct WidgetFace: View {
    @Environment(\.widgetFamily) var family
    let entry: Entry
    var body: some View {
        Group {
            if let board = entry.board {
                if family == .accessoryRectangular {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(board.station + "　" + board.direction).font(.caption)
                        if let row = entry.trains.first {
                            let late = row.departure != row.call.time
                            Text((late ? RailClock.time(row.call.time) + "→" : "") + RailClock.time(row.departure) + " " + row.destination)
                                .font(.headline).monospacedDigit()
                        } else { Text(entry.status == "取得失敗" ? "取得失敗" : "発車候補なし") }
                        Text(entry.status).font(.caption2)
                    }.lineLimit(1).minimumScaleFactor(0.66)
                } else {
                    let compact = family == .systemSmall
                    BoardSign(board: board, trains: entry.trains, approach: entry.approach,
                              status: entry.status, compact: compact, hasButton: !compact)
                        .overlay(alignment: .topTrailing) {
                            if !compact && !entry.key.isEmpty {
                                Button(intent: FlipBoard(key: entry.key, approach: !entry.approach)) {
                                    Image(systemName: entry.approach ? "list.bullet" : "tram.fill")
                                        .foregroundStyle(.white).frame(width: 40,height: 35)
                                }.buttonStyle(.plain).accessibilityLabel(entry.approach ? "時刻表に切替" : "接近案内に切替")
                            }
                        }
                }
            } else {
                VStack(spacing: 4) {
                    Label("Train Analyzer",systemImage: "tram.fill").bold()
                    Text(entry.status.isEmpty ? "長押しして駅を選択" : entry.status).font(.caption)
                }.minimumScaleFactor(0.7).padding(5)
            }
        }.widgetURL(entry.board?.link)
            .containerBackground(for: .widget) { Color(red: 0.05, green: 0.06, blue: 0.08) }
    }
}

@main struct DepartureWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "DepartureSign", intent: SignSettings.self, provider: Provider()) {
            WidgetFace(entry: $0)
        }
        .configurationDisplayName("駅発車標")
        .description("駅と方面を選び、次の電車と遅れを確認できます。")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular])
        .contentMarginsDisabled()
    }
}
