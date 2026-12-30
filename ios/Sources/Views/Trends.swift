import SwiftUI

private let onPicture = Color(0xC4C4D0)

/// What's happening: the first story big, the others below it.
struct TrendList: View {
    let trends: [Trend]
    let open: (String) -> Void

    var body: some View {
        Text("What’s happening").font(T.title).foregroundStyle(C.text).padding(16)
        if trends.isEmpty { Empty(icon: "chart.line.uptrend.xyaxis", title: "No trends yet", text: "They show up when several people post about the same thing.") }
        ForEach(Array(trends.enumerated()), id: \.element.id) { i, t in
            Button { open(t.hashtag) } label: { if i == 0, !t.line.isEmpty { TopStory(t: t) } else { StoryRow(place: i + 1, t: t) } }
                .buttonStyle(Press(scale: 0.98))
        }
        if trends.contains(where: { !$0.line.isEmpty }) { ByAI().padding(.horizontal, 16).padding(.vertical, 18) }
    }
}

private struct TopStory: View {
    let t: Trend
    @State private var broken = false
    var body: some View {
        let picture = broken ? nil : t.picture.flatMap { absolute($0) }
        VStack(alignment: .leading, spacing: 6) {
            Above(t: t, place: 1, pictured: picture != nil)
            Text(t.hashtag).font(T.top).foregroundStyle(C.text)
            Text(t.line).font(T.body).foregroundStyle(picture == nil ? C.muted : Color(0xD3D3DD))
            Numbers(t: t, behind: picture == nil ? C.raised : Color(0x15151D), color: picture == nil ? C.muted : onPicture)
        }
        .multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true).padding(18)
        .frame(maxWidth: .infinity, minHeight: picture == nil ? 0 : 340, alignment: .bottomLeading)
        .background {
            if let picture {
                // The picture never decides how big the card is.
                Color.clear.overlay { RemoteImage(picture, side: 420, onError: { broken = true }) }.clipped()
                // Dark enough under the words, whatever the picture is.
                LinearGradient(stops: [.init(color: .clear, location: 0.25), .init(color: C.bg.opacity(0.72), location: 0.62), .init(color: C.bg.opacity(0.95), location: 1)], startPoint: .top, endPoint: .bottom)
            }
        }
        .background(C.raised).clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        .overlay { RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(C.line) }
        .contentShape(Rectangle()).padding(.horizontal, 14).padding(.bottom, 8)
    }
}

private struct StoryRow: View {
    let place: Int
    let t: Trend
    @State private var broken = false
    var body: some View {
        HStack(alignment: .top, spacing: 14) {
            VStack(alignment: .leading, spacing: 3) {
                Above(t: t, place: place, pictured: false)
                Text(t.hashtag).font(T.heading).foregroundStyle(C.text).lineLimit(2)
                if !t.line.isEmpty { Text(t.line).font(T.line).foregroundStyle(C.muted).lineLimit(3) }
                Numbers(t: t, behind: C.bg, color: C.muted)
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading)
            if !broken, let picture = t.picture.flatMap({ absolute($0) }) {
                RemoteImage(picture, side: 84, moves: false, onError: { broken = true }).frame(width: 84, height: 84).background(C.raised).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
        }
        .padding(16).contentShape(Rectangle()).overlay(alignment: .bottom) { Hairline() }
    }
}

private struct Above: View {
    let t: Trend, place: Int, pictured: Bool
    var body: some View {
        HStack(spacing: 8) {
            Text("\(place) · \(t.category.isEmpty ? "Trending" : t.category)").font(T.small).foregroundStyle(pictured ? onPicture : C.muted)
            if t.isNew { Text("New").font(T.tiny).foregroundStyle(pictured ? .white : C.accentBright).padding(.horizontal, 8).padding(.vertical, 2).background(pictured ? C.accent : C.accentSoft, in: Capsule()) }
        }
    }
}

private struct Numbers: View {
    let t: Trend, behind: Color, color: Color
    var body: some View {
        HStack(spacing: 8) {
            if !t.faces.isEmpty {
                // Some of who's in it, over each other.
                HStack(spacing: -9) { ForEach(Array(t.faces.prefix(3).enumerated()), id: \.offset) { _, f in Avatar(f.avatar, f.name, 22).padding(2).background(behind, in: Circle()) } }
            }
            Text("\(compact(t.count)) \(t.count == 1 ? "post" : "posts")" + (t.people > 0 ? " · \(compact(t.people)) \(t.people == 1 ? "person" : "people")" : "")).font(T.small).foregroundStyle(color).lineLimit(1)
        }
        .padding(.top, 5)
    }
}

private struct ByAI: View {
    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "sparkles").font(.system(size: 13)).accessibilityHidden(true)
            Text("Written by Serika, Toka’s AI, from public posts. It can be wrong.").font(T.fine)
        }
        .foregroundStyle(C.faint)
    }
}

/// Above the posts of a trend that was opened.
struct TrendHead: View {
    let story: TrendStory
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(story.category.isEmpty || story.category == "Trending" ? "Trending" : "\(story.category) · Trending").font(T.small).foregroundStyle(C.muted)
            Text(story.topic).font(T.top).foregroundStyle(C.text)
            Text(story.line).font(T.body).foregroundStyle(C.muted)
            ByAI().padding(.top, 4)
        }
        .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading).padding(16).overlay(alignment: .bottom) { Hairline() }
    }
}
