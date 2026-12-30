import Foundation

/// A regular expression with matches as plain strings and ranges.
public struct Pattern {
    let re: NSRegularExpression
    public init(_ p: String, _ options: NSRegularExpression.Options = []) { re = try! NSRegularExpression(pattern: p, options: options) }

    public struct Match {
        public let range: Range<String.Index>
        public let groups: [Substring?]
        public subscript(i: Int) -> String? { groups.indices.contains(i) ? groups[i].map(String.init) : nil }
    }
    public func matches(in text: String) -> [Match] {
        re.matches(in: text, range: NSRange(text.startIndex..., in: text)).compactMap { m in
            guard let range = Range(m.range, in: text) else { return nil }
            return Match(range: range, groups: (0..<m.numberOfRanges).map { Range(m.range(at: $0), in: text).map { text[$0] } })
        }
    }
    public func first(in text: String) -> Match? { matches(in: text).first }
    /// The whole text, not a part of it.
    public func fits(_ text: String) -> Bool { first(in: text).map { $0.range == text.startIndex..<text.endIndex } ?? false }
    public func replace(in text: String, _ with: (Match) -> String) -> String {
        var out = "", last = text.startIndex
        for m in matches(in: text) { out += text[last..<m.range.lowerBound]; out += with(m); last = m.range.upperBound }
        return out + text[last...]
    }
}

let emojiPattern = "<a?:([A-Za-z0-9_-]{1,32}):([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}|\\d{15,21})>"
let linkPattern = "https?://[^\\s<>\"]+[^\\s<>\".,:;!?'\")\\]]"
public let emojiToken = Pattern(emojiPattern)
public let links = Pattern(linkPattern, .caseInsensitive)

/// SerikaCord emoji as `:name:`, for places that only show text.
public func plain(_ text: String) -> String { text.contains(":") ? emojiToken.replace(in: text) { ":\($0[1] ?? ""):" } : text }

public let maxPost = 280

/// Length as people see it on the server: every emoji of SerikaCord counts once, anything else per code point.
public func visibleLength(_ text: String) -> Int { emojiToken.replace(in: text) { _ in "*" }.unicodeScalars.count }

// MARK: - What a text is made of

public enum Piece: Equatable {
    case text(String)
    case emoji(CustomEmoji)
    case link(String, shown: String)
    case mention(String)
    case tag(String)
    case bold([Piece]), struck([Piece]), italic([Piece])
}

// Same rules as the website's RichText.tsx: emoji, links, @people, #tags, **bold**, ~~strike~~, *italic*.
private let tokens = Pattern(
    emojiPattern + "|(" + linkPattern + ")|(?<![\\w@#&])([@#])([A-Za-z0-9_]{1,50})|\\*\\*([^*\\n]+?)\\*\\*|~~([^~\\n]+?)~~|(?<![*\\w])\\*([^*\\n]+?)\\*(?![*\\w])",
    .caseInsensitive
)
private let scheme = Pattern("^https?://(www\\.)?", .caseInsensitive)

public func pieces(_ text: String, emojis: [CustomEmoji]) -> [Piece] {
    var out: [Piece] = [], last = text.startIndex
    func say(_ s: Substring) { if !s.isEmpty { out.append(.text(String(s))) } }
    for m in tokens.matches(in: text) {
        say(text[last..<m.range.lowerBound])
        last = m.range.upperBound
        if let id = m[2] {
            if let e = emojis.first(where: { $0.id.lowercased() == id.lowercased() }) { out.append(.emoji(e)) } else { out.append(.text(":\(m[1] ?? ""):")) }
        } else if let url = m[3] {
            let bare = scheme.replace(in: url) { _ in "" }
            out.append(.link(url, shown: bare.count > 42 ? bare.prefix(40) + "…" : bare))
        } else if let sign = m[4], let word = m[5] {
            out.append(sign == "@" ? .mention(word) : .tag(word))
        } else if let s = m[6] { out.append(.bold(pieces(s, emojis: emojis)))
        } else if let s = m[7] { out.append(.struck(pieces(s, emojis: emojis)))
        } else if let s = m[8] { out.append(.italic(pieces(s, emojis: emojis))) }
    }
    say(text[last...])
    return out
}

/// How many emojis a text is made of when it's nothing else (up to 12), or 0. Those are shown big.
public func emojiOnly(_ text: String) -> Int {
    if text.count > 1_200 { return 0 }
    let custom = emojiToken.matches(in: text).count
    let rest = emojiToken.replace(in: text) { _ in "" }.filter { !$0.isWhitespace }
    if rest.count > 12 { return 0 }
    for c in rest {
        guard let first = c.unicodeScalars.first else { return 0 }
        let v = first.value
        guard first.properties.isEmoji, v > 0xFF || c.unicodeScalars.contains(where: { $0.value == 0x20E3 }) else { return 0 }
        // "™" and friends are only emojis when asked for.
        if !first.properties.isEmojiPresentation && !c.unicodeScalars.contains(where: { $0.value == 0xFE0F || $0.value == 0x200D || $0.value == 0x20E3 }) { return 0 }
    }
    let n = custom + rest.count
    return n <= 12 ? n : 0
}

// Links that show as a picture under the post instead of as text (same hosts as the website).
private let mediaHost = Pattern("^(?:[a-z0-9-]+\\.)*(?:ado\\.wtf|ado\\.ink|serika\\.dev|serika\\.chat)$|^cdn\\.serika\\.art$|^f003\\.backblazeb2\\.com$|^(?:media\\d{0,2}|c)\\.tenor\\.com$|^(?:media\\d{0,2}|i)\\.giphy\\.com$")
private let imageEnd = Pattern("\\.(gif|png|jpe?g|webp|avif)$", .caseInsensitive)

private func secure(_ url: String) -> String { url.hasPrefix("http://") ? "https://" + url.dropFirst(7) : url }

public func linkedImages(_ content: String) -> [String] {
    guard content.contains("http") else { return [] }
    var out: [String] = []
    for m in links.matches(in: content) {
        let url = secure(String(content[m.range]))
        guard let c = URLComponents(string: url), let host = c.host?.lowercased(), mediaHost.first(in: host) != nil, imageEnd.first(in: c.path) != nil, !out.contains(url) else { continue }
        out.append(url)
    }
    return Array(out.prefix(4))
}

/// The text without those links, when showing the picture makes them redundant.
public func withoutLinks(_ content: String, _ urls: [String]) -> String {
    urls.isEmpty ? content : links.replace(in: content) { let u = $0[0] ?? ""; return urls.contains(secure(u)) ? "" : u }.trimmingCharacters(in: .whitespacesAndNewlines)
}

/// A post that ends in the link of the video under it doesn't need to show the link too.
public func withoutVideoLink(_ content: String) -> String {
    guard let last = links.matches(in: content).last, content[last.range.upperBound...].allSatisfy(\.isWhitespace), let video = findVideo(content), video == parseVideo(String(content[last.range])) else { return content }
    var text = String(content[..<last.range.lowerBound])
    while text.last?.isWhitespace == true { text.removeLast() }
    return text
}

// MARK: - Writing

private let mentioning = Pattern("(?:^|\\s)@([a-zA-Z0-9_]{1,30})$")

/// The name being typed after an @ at the end of `before`, the text up to the cursor.
public func mentionAt(_ before: String) -> String? { mentioning.first(in: before)?[1] }

/// Best guesses first: names that start with it, @serika before others, and nobody twice.
public func rankMentions(_ found: [SearchUser], typed: String) -> [SearchUser] {
    var seen = Set<String>()
    let worth = { (u: SearchUser) in (u.username.lowercased().hasPrefix(typed.lowercased()) ? 2 : 0) + (u.isAssistant ? 1 : 0) }
    let unique = found.filter { seen.insert($0.id).inserted }.enumerated()
    return unique.sorted { (worth($0.element), -$0.offset) > (worth($1.element), -$1.offset) }.prefix(6).map(\.element)
}

/// What's shown in colour in a draft: mentions, hashtags and links.
public let draftLinks = Pattern("(?<![\\w@#/])[@#][A-Za-z0-9_]{1,32}|https?://\\S+")

/// The emojis someone can use, by the name they type: `name`, or `name~1` when another already has it.
public final class EmojiNames {
    private var byName: [String: CustomEmoji] = [:]
    private var nameById: [String: String] = [:]
    public init() {}

    public func learn(_ groups: [EmojiGroup]) { for g in groups { for e in g.emojis { _ = name(of: e) } } }
    public func name(of emoji: CustomEmoji) -> String {
        if let n = nameById[emoji.id] { return n }
        var name = emoji.name, n = 1
        while byName[name] != nil { name = "\(emoji.name)~\(n)"; n += 1 }
        byName[name] = emoji
        nameById[emoji.id] = name
        return name
    }

    /// A `:name:`. An emoji that's a token already is matched too, without a name, so it stays as it is:
    /// the text field gives those, and wrapping them again broke every emoji sent before build 23.
    private static let alias = Pattern("<a?:[\\w-]{1,32}:[0-9a-fA-F-]{15,36}>|:([A-Za-z0-9_-]{1,32}(?:~\\d+)?):")
    /// Every known `:name:` in a text. "10:30:45" is a time, even if some server has an emoji called 30.
    public func find(in text: String) -> [(range: Range<String.Index>, emoji: CustomEmoji)] {
        guard !byName.isEmpty, text.contains(":") else { return [] }
        var out: [(Range<String.Index>, CustomEmoji)] = [], from = text.startIndex
        while from < text.endIndex, let m = Self.alias.re.firstMatch(in: text, range: NSRange(from..., in: text)), let range = Range(m.range, in: text) {
            guard let nr = Range(m.range(at: 1), in: text) else { from = range.upperBound; continue }
            let name = String(text[nr])
            let before = range.lowerBound > text.startIndex ? text[text.index(before: range.lowerBound)] : " ", after = range.upperBound < text.endIndex ? text[range.upperBound] : " "
            let number = name.allSatisfy(\.isNumber) && (before.isNumber || after.isNumber)
            if let e = byName[name], !number { out.append((range, e)); from = range.upperBound } else { from = text.index(after: range.lowerBound) } // the closing colon may open the next one
        }
        return out
    }
    /// A text as it's sent.
    public func toTokens(_ text: String) -> String {
        var out = "", last = text.startIndex
        for (range, emoji) in find(in: text) { out += text[last..<range.lowerBound]; out += emoji.token; last = range.upperBound }
        return out + text[last...]
    }
}

// MARK: - Times and numbers

private let isoFraction: ISO8601DateFormatter = { let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]; return f }()
private let isoPlain = ISO8601DateFormatter()
public func parseTime(_ iso: String) -> Date { isoFraction.date(from: iso) ?? isoPlain.date(from: iso) ?? Date(timeIntervalSince1970: 0) }
public func isoNow() -> String { isoFraction.string(from: Date()) }

private func format(_ pattern: String, _ date: Date) -> String {
    let f = DateFormatter()
    f.dateFormat = pattern
    return f.string(from: date)
}

/// "now", "4m", "3h", "2d", then a date.
public func shortTime(_ iso: String, now: Date = Date()) -> String {
    let at = parseTime(iso), s = max(Int(now.timeIntervalSince(at)), 0)
    switch s {
    case ..<45: return "now"
    case ..<3600: return "\(max(s / 60, 1))m"
    case ..<86_400: return "\(s / 3600)h"
    case ..<(7 * 86_400): return "\(s / 86_400)d"
    default: return format(Calendar.current.component(.year, from: at) == Calendar.current.component(.year, from: now) ? "d MMM" : "d MMM yyyy", at)
    }
}
public func fullTime(_ iso: String) -> String { let f = DateFormatter(); f.dateStyle = .medium; f.timeStyle = .short; return f.string(from: parseTime(iso)) }
public func clock(_ iso: String) -> String { let f = DateFormatter(); f.dateStyle = .none; f.timeStyle = .short; return f.string(from: parseTime(iso)) }
public func monthYear(_ iso: String) -> String { format("MMMM yyyy", parseTime(iso)) }
public func timeLeft(_ iso: String, now: Date = Date()) -> String {
    let m = max(Int(parseTime(iso).timeIntervalSince(now) / 60), 0)
    return m < 1 ? "ending now" : m < 60 ? "\(m)m left" : m < 1440 ? "\(m / 60)h left" : "\(m / 1440)d left"
}
/// What's left of a video, like "1:05".
public func countdown(_ seconds: Double) -> String { let s = seconds.isFinite ? max(Int(seconds), 0) : 0; return "\(s / 60):" + (s % 60 < 10 ? "0" : "") + "\(s % 60)" }

public func compact(_ n: Int) -> String {
    func trim(_ v: Double) -> String { let cut = Double(Int(v * 10)) / 10; return v >= 100 || cut == cut.rounded() ? "\(Int(cut))" : "\(cut)" }
    return n < 1000 ? "\(n)" : n < 1_000_000 ? trim(Double(n) / 1000) + "K" : trim(Double(n) / 1_000_000) + "M"
}

private let serikaGif = Pattern("^https://cdn\\.ado\\.wtf/gifs/([\\w-]{1,64})/([\\w-]{1,64})\\.gif$")
/// The small video Serika GIFs keeps next to each of its GIFs.
public func gifVideo(_ url: String) -> String? { serikaGif.fits(url) ? url.dropLast(4) + ".mp4" : nil }
/// The still first frame it keeps next to each of its GIFs.
public func gifStill(_ url: String) -> String? { serikaGif.first(in: url).map { "https://cdn.ado.wtf/thumbnails/\($0[1]!)/\($0[2]!).webp" } }

/// How long to wait before trying again: longer each time, so a server that's down is left in peace.
public func retryAfter(_ failures: Int) -> Double { min(3 * pow(2, Double(min(max(failures, 0), 4))), 40) }
