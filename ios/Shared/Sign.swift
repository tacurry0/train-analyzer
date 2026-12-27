import SwiftUI

extension Board {
    var tint: Color {
        let rgb = UInt64(color.trimmingCharacters(in: CharacterSet(charactersIn: "#")), radix: 16) ?? 0x3281CA
        return Color(red: Double(rgb >> 16 & 255)/255, green: Double(rgb >> 8 & 255)/255, blue: Double(rgb & 255)/255)
    }
}

struct BoardSign: View {
    let board: Board
    let trains: [Train]
    let approach: Bool
    let status: String
    let compact: Bool
    var hasButton = false

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Text(board.code).font(.system(size: 12, weight: .heavy)).foregroundStyle(.black)
                    .padding(3).background(.white).overlay(RoundedRectangle(cornerRadius: 4).stroke(board.tint, lineWidth: 3))
                Text(board.station).font(.system(size: 16, weight: .bold))
                if !compact {
                    Text(board.name).font(.system(size: 12, weight: .medium)).foregroundStyle(.white.opacity(0.84))
                }
                Spacer(minLength: 0)
                if hasButton { Color.clear.frame(width: 28, height: 27) }
            }.padding(.horizontal, 12).frame(height: 35).background(Color(white: 0.17))
            HStack {
                Text(board.direction).font(.system(size: 12, weight: .semibold))
                Spacer(minLength: 2)
                if !compact { Text(status).font(.system(size: 11)) }
            }.foregroundStyle(.white.opacity(0.79)).padding(.horizontal, 11).frame(height: 21)
            if let train = trains.first {
                row(train)
                if !compact {
                    Rectangle().fill(.white.opacity(0.23)).frame(height: 1)
                    if approach {
                        HStack(spacing: 7) {
                            Image(systemName: "tram.fill").foregroundStyle(board.tint)
                            Text(train.position ?? "位置未確認").font(.system(size: 15, weight: .bold))
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right").font(.caption2)
                            Text(board.station).font(.system(size: 13, weight: .bold)).padding(.horizontal, 6)
                                .padding(.vertical, 2).background(Color(red: 0.78,green: 0.12,blue: 0.18), in: RoundedRectangle(cornerRadius: 4))
                        }.padding(.horizontal, 12).frame(maxHeight: .infinity)
                    } else if trains.count > 1 { row(trains[1]) }
                }
            } else {
                Text(status == "取得失敗" ? "取得できません" : "発車候補なし").font(.footnote).frame(maxHeight: .infinity)
            }
            if compact {
                Text(status).font(.system(size: 10)).foregroundStyle(.white.opacity(0.7)).padding(.bottom, 9)
            }
        }.lineLimit(1).minimumScaleFactor(0.62).foregroundStyle(.white)
            .frame(maxWidth: .infinity,maxHeight: .infinity).background(Color(red: 0.038,green: 0.045,blue: 0.06))
    }

    @ViewBuilder private func row(_ train: Train) -> some View {
        let late = train.departure != train.call.time
        let digits = HStack(alignment: .firstTextBaseline, spacing: 4) {
            if late {
                Text(RailClock.time(train.call.time) + " →").font(.system(size: 14,weight: .medium)).foregroundStyle(.white.opacity(0.65))
            } else {
                Image(systemName: train.confirmed ? "checkmark.circle.fill" : "circle.dashed")
                    .font(.system(size: 12)).foregroundStyle(.white.opacity(0.72))
                    .accessibilityLabel(train.confirmed ? "定刻を確認" : "遅れ未確認")
            }
            Text(RailClock.time(train.departure)).font(.system(size: 27,weight: .bold)).monospacedDigit()
                .foregroundStyle(late ? Color.yellow : Color.white)
        }
        let info = VStack(alignment: compact ? .leading : .trailing, spacing: 0) {
            Text(train.destination).font(.system(size: 17,weight: .bold))
            Text(train.call.kind ?? "").font(.system(size: 11,weight: .medium)).foregroundStyle(.white.opacity(0.75))
        }
        if compact {
            VStack(alignment: .leading,spacing: 3) { digits; info }
                .frame(maxWidth: .infinity,maxHeight: .infinity,alignment: .leading).padding(.horizontal,10)
        } else {
            HStack(spacing: 6) { digits; Spacer(minLength: 0); info }
                .padding(.horizontal, 12).frame(maxHeight: .infinity)
        }
    }
}

func boardStatus(_ feed: Feed?, offline: Bool) -> String {
    guard let feed else { return "取得失敗" }
    let stamp = RailClock.time(RailClock.minute(feed.observed))
    return (offline ? "保存 " : feed.legacy == true ? "一部 " : "") + stamp + " 更新"
}
