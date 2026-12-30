import ImageIO
import SwiftUI
import UIKit

/// Pictures from the network, kept small in memory and whole on disk.
final class ImageStore: @unchecked Sendable {
    static let shared = ImageStore()

    /// A picture, or the frames of one that moves.
    final class Picture {
        let frames: [CGImage]
        /// When each frame ends, in seconds.
        let ends: [Double]
        let size: CGSize
        var still: UIImage { UIImage(cgImage: frames[0]) }
        var moves: Bool { frames.count > 1 }
        init(frames: [CGImage], ends: [Double]) { self.frames = frames; self.ends = ends; size = CGSize(width: frames[0].width, height: frames[0].height) }
        var cost: Int { frames.reduce(0) { $0 + $1.bytesPerRow * $1.height } }
        func frame(at time: Double) -> CGImage {
            guard moves, let all = ends.last, all > 0 else { return frames[0] }
            let t = time.truncatingRemainder(dividingBy: all)
            return frames[ends.firstIndex { t < $0 } ?? 0]
        }
    }

    private let memory = NSCache<NSString, Picture>()
    private let session: URLSession
    private let lock = NSLock()
    private var loading: [String: Task<Picture?, Never>] = [:]
    /// Shapes of pictures seen so far, so they have their real size at once the next time.
    private var shapes: [String: CGFloat] = [:]

    private init() {
        memory.totalCostLimit = 160 * 1024 * 1024
        let c = URLSessionConfiguration.default
        c.urlCache = URLCache(memoryCapacity: 8 << 20, diskCapacity: 400 << 20)
        c.requestCachePolicy = .returnCacheDataElseLoad
        c.httpShouldSetCookies = false
        c.httpCookieStorage = nil
        session = URLSession(configuration: c)
    }

    private func key(_ url: URL, _ side: CGFloat) -> String { "\(Int(side))|\(url.absoluteString)" }
    func known(_ url: URL, side: CGFloat) -> Picture? { memory.object(forKey: key(url, side) as NSString) }
    func shape(_ url: String) -> CGFloat? { lock.withLock { shapes[url] } }
    func learn(_ url: String, _ size: CGSize) { if size.width > 0, size.height > 0 { lock.withLock { if shapes.count > 3_000 { shapes = [:] }; shapes[url] = size.width / size.height } } }

    /// `side`: the longest side it's shown at, in pixels. Asked for twice at once, it's loaded once.
    func load(_ url: URL, side: CGFloat) async -> Picture? {
        let key = key(url, side)
        if let p = memory.object(forKey: key as NSString) { return p }
        let task: Task<Picture?, Never> = lock.withLock {
            if let t = loading[key] { return t }
            let t = Task.detached(priority: .userInitiated) { [self] () -> Picture? in
                defer { lock.withLock { loading[key] = nil } }
                guard let (data, response) = try? await session.data(from: url), (response as? HTTPURLResponse).map({ (200..<300).contains($0.statusCode) }) ?? true, let p = Self.decode(data, side: side) else { return nil }
                memory.setObject(p, forKey: key as NSString, cost: p.cost)
                learn(url.absoluteString, p.size)
                return p
            }
            loading[key] = t
            return t
        }
        return await task.value
    }

    private static func decode(_ data: Data, side: CGFloat) -> Picture? {
        guard let source = CGImageSourceCreateWithData(data as CFData, [kCGImageSourceShouldCache: false] as CFDictionary) else { return nil }
        let options = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceShouldCacheImmediately: true, kCGImageSourceThumbnailMaxPixelSize: side] as CFDictionary
        let count = CGImageSourceGetCount(source)
        // A very long one would fill the memory: it stays still.
        guard count > 1, count <= 400 else { return CGImageSourceCreateThumbnailAtIndex(source, 0, options).map { Picture(frames: [$0], ends: [0]) } }
        var frames: [CGImage] = [], ends: [Double] = [], at = 0.0
        for i in 0..<count {
            guard let image = CGImageSourceCreateThumbnailAtIndex(source, i, options) else { continue }
            at += delay(source, i)
            frames.append(image)
            ends.append(at)
        }
        return frames.isEmpty ? nil : Picture(frames: frames, ends: ends)
    }

    private static func delay(_ source: CGImageSource, _ i: Int) -> Double {
        guard let all = CGImageSourceCopyPropertiesAtIndex(source, i, nil) as? [CFString: Any] else { return 0.1 }
        for (kind, real, rounded) in [(kCGImagePropertyGIFDictionary, kCGImagePropertyGIFUnclampedDelayTime, kCGImagePropertyGIFDelayTime), (kCGImagePropertyWebPDictionary, kCGImagePropertyWebPUnclampedDelayTime, kCGImagePropertyWebPDelayTime), (kCGImagePropertyPNGDictionary, kCGImagePropertyAPNGUnclampedDelayTime, kCGImagePropertyAPNGDelayTime)] {
            if let d = all[kind] as? [CFString: Any], let s = (d[real] as? Double) ?? (d[rounded] as? Double) { return s < 0.02 ? 0.1 : s }
        }
        return 0.1
    }
}

/// A picture that fades in, and moves if it can.
struct RemoteImage: View {
    let url: URL?
    /// The longest side it's shown at, in points.
    var side: CGFloat = 420
    var mode = ContentMode.fill
    var moves = true
    var onSize: (CGSize) -> Void = { _ in }
    var onError: () -> Void = {}
    @State private var picture: ImageStore.Picture?
    @Environment(\.displayScale) private var scale
    @Environment(\.accessibilityReduceMotion) private var calm

    init(_ url: URL?, side: CGFloat = 420, mode: ContentMode = .fill, moves: Bool = true, onSize: @escaping (CGSize) -> Void = { _ in }, onError: @escaping () -> Void = {}) {
        self.url = url; self.side = side; self.mode = mode; self.moves = moves; self.onSize = onSize; self.onError = onError
        // Already here: no flash of nothing.
        _picture = State(initialValue: url.flatMap { ImageStore.shared.known($0, side: side * UIScreen.main.scale) })
    }

    var body: some View {
        ZStack {
            if let picture {
                if picture.moves, moves, !calm {
                    TimelineView(.animation(minimumInterval: 1 / 30)) { t in Image(decorative: picture.frame(at: t.date.timeIntervalSinceReferenceDate), scale: scale).resizable().aspectRatio(contentMode: mode) }
                } else { Image(uiImage: picture.still).resizable().aspectRatio(contentMode: mode).transition(.opacity) }
            } else { Color.clear }
        }
        .task(id: url) {
            guard let url else { return onError() }
            let known = ImageStore.shared.known(url, side: side * scale)
            guard let p = known == nil ? await ImageStore.shared.load(url, side: side * scale) : known else { if !Task.isCancelled { onError() }; return }
            if picture !== p { withAnimation(known == nil ? .easeOut(duration: 0.15) : nil) { picture = p } }
            onSize(p.size)
        }
    }
}

struct Avatar: View {
    let url: String?, name: String
    var size: CGFloat = 42
    @State private var failed = false
    init(_ url: String?, _ name: String, _ size: CGFloat = 42) { self.url = url; self.name = name; self.size = size }
    var body: some View {
        ZStack {
            Circle().fill(Color(0x1B1B28))
            if let at = absolute(url), !failed { RemoteImage(at, side: size) { _ in } onError: { failed = true }.frame(width: size, height: size) }
            else { Text(name.trimmingCharacters(in: .whitespaces).first.map { String($0).uppercased() } ?? "?").font(.system(size: size * 0.38, weight: .semibold)).foregroundStyle(C.accentBright) }
        }
        .frame(width: size, height: size).clipShape(Circle()).accessibilityHidden(true).onChange(of: url) { failed = false }
    }
}

// MARK: - Text

/// Post text: emojis of SerikaCord, links, people, hashtags and a little markup.
struct RichText: View {
    let content: String
    var emojis: [CustomEmoji] = []
    var font = T.body
    var size: CGFloat = 15
    var color = C.text
    var link = C.accentBright
    @State private var pictures: [String: UIImage] = [:]

    init(_ content: String, emojis: [CustomEmoji] = [], font: Font = T.body, size: CGFloat = 15, color: Color = C.text, link: Color = C.accentBright) {
        self.content = content; self.emojis = emojis; self.font = font; self.size = size; self.color = color; self.link = link
    }

    var body: some View {
        let alone = emojiOnly(content)
        if alone > 0 { big(alone <= 3 ? 40 : 28) } else {
            text(pieces(content, emojis: emojis)).font(font).foregroundStyle(color).lineSpacing(3).fixedSize(horizontal: false, vertical: true)
                .task(id: content) { await load() }
        }
    }

    /// Nothing but emojis: big ones, and those of SerikaCord move.
    private func big(_ side: CGFloat) -> some View {
        Wrap(spacing: 5) {
            ForEach(Array(pieces(content, emojis: emojis).enumerated()), id: \.offset) { _, p in
                switch p {
                case .emoji(let e): RemoteImage(URL(string: e.url), side: side + 8, mode: .fit).frame(width: side + 8, height: side + 8).accessibilityLabel(":\(e.name):")
                case .text(let s): Text(s.trimmingCharacters(in: .whitespacesAndNewlines)).font(.system(size: side))
                default: EmptyView()
                }
            }
        }
    }

    private func load() async {
        let side = size * 1.5 * UIScreen.main.scale
        for e in emojis where pictures[e.id] == nil {
            guard let url = URL(string: e.url), let p = await ImageStore.shared.load(url, side: side) else { continue }
            pictures[e.id] = Self.fitted(p.frames[0], height: size * 1.35)
        }
    }
    /// Text places a picture at its own size, so it has to be made the size of a letter.
    private static func fitted(_ image: CGImage, height: CGFloat) -> UIImage {
        let ratio = CGFloat(image.width) / CGFloat(max(image.height, 1)), box = CGSize(width: height * min(ratio, 2.5), height: height)
        return UIGraphicsImageRenderer(size: box).image { _ in UIImage(cgImage: image).draw(in: CGRect(origin: .zero, size: box)) }
    }

    private func text(_ all: [Piece]) -> Text {
        all.reduce(Text(verbatim: "")) { so, p in
            switch p {
            case .text(let s): return so + Text(verbatim: s)
            case .emoji(let e):
                if let image = pictures[e.id] { return so + Text(Image(uiImage: image)).baselineOffset(-size * 0.28).accessibilityLabel(":\(e.name):") }
                return so + Text(verbatim: ":\(e.name):").foregroundStyle(C.faint)
            case .link(let url, let shown): return so + tappable(shown, url)
            case .mention(let who): return so + tappable("@\(who)", "toka:/@\(who)")
            case .tag(let tag): return so + tappable("#\(tag)", "toka:/explore?q=%23\(tag)")
            case .bold(let inner): return so + text(inner).fontWeight(.semibold)
            case .struck(let inner): return so + text(inner).strikethrough()
            case .italic(let inner): return so + text(inner).italic()
            }
        }
    }
    private func tappable(_ shown: String, _ to: String) -> Text {
        var a = AttributedString(shown)
        a.link = URL(string: to)
        a.foregroundColor = link
        return Text(a)
    }
}

/// One text with its emojis as words, where links and mentions aren't pressed.
struct EmojiLine: View {
    let content: String
    var emojis: [CustomEmoji] = []
    var body: some View { RichText(plainLinks, emojis: emojis).allowsHitTesting(false) }
    private var plainLinks: String { content }
}

/// Children side by side, on as many lines as they need.
struct Wrap: Layout {
    var spacing: CGFloat = 6
    private func rows(_ width: CGFloat, _ views: Subviews) -> [(CGRect, Int)] {
        var out: [(CGRect, Int)] = [], x: CGFloat = 0, y: CGFloat = 0, high: CGFloat = 0
        for (i, v) in views.enumerated() {
            let s = v.sizeThatFits(.unspecified)
            if x > 0, x + s.width > width { x = 0; y += high + spacing; high = 0 }
            out.append((CGRect(origin: CGPoint(x: x, y: y), size: s), i))
            x += s.width + spacing
            high = max(high, s.height)
        }
        return out
    }
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let all = rows(proposal.width ?? .infinity, subviews).map(\.0)
        return CGSize(width: all.map(\.maxX).max() ?? 0, height: all.map(\.maxY).max() ?? 0)
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (r, i) in rows(bounds.width, subviews) { subviews[i].place(at: CGPoint(x: bounds.minX + r.minX, y: bounds.minY + r.minY), proposal: .unspecified) }
    }
}
