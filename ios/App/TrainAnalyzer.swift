import SwiftUI
import WebKit
import UserNotifications

@main struct TrainAnalyzer: App {
    @State private var request: BoardRequest?

    var body: some Scene {
        WindowGroup {
            Guide(request: $request)
                .background(Color(white: 0.08))
                .onOpenURL { url in
                    guard url.scheme == "trainanalyzer", url.host == "station",
                          let key = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "board" })?.value,
                          key.count < 300 else { return }
                    request = BoardRequest(key: key)
                }
                .sheet(item: $request) { item in
                    BoardsView(initial: item.key)
                }
        }
    }
}

struct BoardRequest: Identifiable {
    let id = UUID()
    let key: String?
}

// Only the bundled guide may ask native code to read public timetable endpoints.
struct Guide: UIViewRepresentable {
    @Binding var request: BoardRequest?
    func makeCoordinator() -> Coordinator { Coordinator($request) }
    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.userContentController.addScriptMessageHandler(context.coordinator, contentWorld: .page, name: "rail")
        let web = WKWebView(frame: .zero, configuration: config)
        web.navigationDelegate = context.coordinator
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.isOpaque = false
        web.backgroundColor = .clear
        if let url = Bundle.main.url(forResource: "Guide", withExtension: "html") {
            web.loadFileURL(url, allowingReadAccessTo: url)
        }
        return web
    }
    func updateUIView(_ web: WKWebView, context: Context) {}
    static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) {
        web.configuration.userContentController.removeScriptMessageHandler(forName: "rail", contentWorld: .page)
        web.navigationDelegate = nil
    }
    @MainActor final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandlerWithReply {
        var request: Binding<BoardRequest?>
        init(_ binding: Binding<BoardRequest?>) { request = binding }
        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { webView.reload() }
        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url else { decisionHandler(.cancel); return }
            if url.isFileURL, url.path == Bundle.main.url(forResource: "Guide",withExtension: "html")?.path {
                decisionHandler(.allow)
            } else {
                if navigationAction.navigationType == .linkActivated, url.scheme == "https" {
                    UIApplication.shared.open(url)
                }
                decisionHandler(.cancel)
            }
        }
        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage,
                                   replyHandler: @escaping (Any?, String?) -> Void) {
            guard message.frameInfo.isMainFrame, message.webView?.url?.isFileURL == true,
                  let payload = message.body as? [String: String] else { replyHandler(nil,"invalid frame"); return }
            if payload["action"] == "preview" {
                request.wrappedValue = BoardRequest(key: payload["key"])
                replyHandler(true,nil)
                return
            }
            guard let path = payload["path"], path.count < 2048 else { replyHandler(nil,"invalid path"); return }
            Task {
                do {
                    let (data,status) = try await RailAPI.request(path)
                    replyHandler(["status":status,"body":String(decoding: data, as: UTF8.self)],nil)
                } catch { replyHandler(nil,"取得できません") }
            }
        }
    }
}

struct BoardsView: View {
    let initial: String?
    @Environment(\.dismiss) private var dismiss
    @State private var boards = [Board]()
    @State private var path = [Board]()
    @State private var query = ""
    @State private var failed = false
    @State private var loading = false
    @AppStorage("recentDirection") private var recent = ""

    var matches: [Board] {
        let all = boards.filter { $0.matches(query) }
        let first = all.filter { query.isEmpty ? $0.id == recent : $0.station == query }
        return Array((first + all.filter { query.isEmpty ? $0.id != recent : $0.station != query }).prefix(100))
    }
    func load() async {
        loading = true
        defer { loading = false }
        do {
            boards = try await RailAPI.catalog()
            failed = boards.isEmpty
            if let first = boards.first(where: { $0.id == initial }) { path = [first] }
        } catch { failed = true }
    }
    var body: some View {
        NavigationStack(path: $path) {
            List {
                if query.isEmpty {
                    Section("ホーム画面への追加") {
                        Label("ホーム画面を長押しし、ウィジェットから Train Analyzer を追加します。",systemImage: "plus.square")
                        Label("追加後に長押しし「ウィジェットを編集」で駅と方面を選びます。",systemImage: "slider.horizontal.3")
                    }.font(.subheadline)
                }
                Section("発車標をプレビュー") {
                    if loading { ProgressView() }
                    else if failed { Button("駅を再取得") { Task { await load() } } }
                    else if matches.isEmpty { Text("駅が見つかりません") }
                    ForEach(matches) { board in
                        NavigationLink(value: board) {
                            VStack(alignment: .leading,spacing: 3) {
                                Text(board.station + "駅").bold()
                                Text(board.name + "　" + board.direction).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "駅名・路線名")
            .navigationTitle("ウィジェット")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("閉じる") { dismiss() } } }
            .navigationDestination(for: Board.self) { board in
                BoardDetail(board: board).onAppear { recent = board.id }
            }
            .task { if boards.isEmpty { await load() } }
        }
    }
}

struct BoardDetail: View {
    let board: Board
    @Environment(\.dismiss) private var dismiss
    @State private var feed: Feed?
    @State private var offline = false
    @State private var loading = false
    @State private var approach = false
    @State private var walk = 0
    @State private var notice: String?
    @State private var pending = Set<String>()

    private func reload() async {
        guard !loading else { return }
        loading = true
        (feed, offline) = await RailAPI.latest(board)
        loading = false
        let all = await UNUserNotificationCenter.current().pendingNotificationRequests()
        pending = Set(all.map(\.identifier))
    }
    private func toggle(_ train: Train, _ date: Date, _ id: String) async {
        let center = UNUserNotificationCenter.current()
        if pending.contains(id) {
            center.removePendingNotificationRequests(withIdentifiers: [id])
            pending.remove(id)
            return
        }
        do {
            guard try await center.requestAuthorization(options: [.alert,.sound]) else {
                notice = "iPhoneの設定で通知を許可してください。"; return
            }
            let interval = date.timeIntervalSinceNow - 300
            guard interval > 1 else { notice = "発車まで5分を切っています。"; return }
            let content = UNMutableNotificationContent()
            content.title = board.station + "駅　" + RailClock.time(train.departure) + "発予定"
            content.body = board.name + "　" + train.destination + "（設定時の見込み）"
            content.sound = .default
            try await center.add(UNNotificationRequest(identifier: id, content: content,
                trigger: UNTimeIntervalNotificationTrigger(timeInterval: interval, repeats: false)))
            pending.insert(id)
        } catch { notice = "通知を設定できませんでした。" }
    }
    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { tick in
            let date = tick.date
            let rows = feed?.trains(at: date, walk: walk, offline: offline) ?? []
            List {
                Section {
                    BoardSign(board: board,trains: rows,approach: approach,
                              status: loading ? "更新中" : boardStatus(feed,offline: offline), compact: false)
                        .frame(height: 158).listRowInsets(EdgeInsets())
                        .onTapGesture { approach.toggle() }
                    Picker("表示",selection: $approach) {
                        Text("時刻表").tag(false)
                        Text("接近案内").tag(true)
                    }.pickerStyle(.segmented)
                    Stepper("駅まで \(walk) 分", value: $walk, in: 0...60)
                } footer: {
                    Text("この画面はプレビューです。ホーム画面の設定はウィジェットを長押しして変更します。")
                }
                if feed?.legacy == true { Text("区間のデータを使用中。一部の便は表示されません。").font(.footnote) }
                if offline { Button("再取得") { Task { await reload() } } }
                Section {
                    ForEach(Array(rows.prefix(12))) { train in
                        let id = "\(board.id)/\(RailClock.day(date))/\(train.id)"
                        let departure = RailClock.date(train.departure,on: date)
                        HStack {
                            if train.departure != train.call.time {
                                Text(RailClock.time(train.call.time) + "→").font(.caption).foregroundStyle(.secondary)
                            }
                            Text(RailClock.time(train.departure)).bold().monospacedDigit()
                            Text(train.destination).lineLimit(1)
                            Spacer()
                            Button { Task { await toggle(train,departure,id) } } label: {
                                Image(systemName: pending.contains(id) ? "bell.fill" : "bell")
                            }.buttonStyle(.borderless).disabled(!pending.contains(id) && departure.timeIntervalSince(date) <= 300)
                            .accessibilityLabel(pending.contains(id) ? "通知を解除" : "5分前に通知")
                        }
                    }
                } header: { Text("発車5分前に通知") }
                  footer: { Text("通知は設定時の発車見込みに基づきます。設定後の時刻変更には追従しません。") }
            }
        }
        .navigationTitle(board.station + "駅").navigationBarTitleDisplayMode(.inline)
        .refreshable { await reload() }
        .task {
            while !Task.isCancelled {
                await reload()
                do { try await Task.sleep(nanoseconds: 60_000_000_000) } catch { break }
            }
        }
        .alert("通知",isPresented: Binding(get: { notice != nil }, set: { if !$0 { notice = nil } })) {
            Button("閉じる") { notice = nil }
        } message: { Text(notice ?? "") }
    }
}
