import Foundation

/// A video link that plays in the app. The same places and rules as the website's src/lib/embeds.ts.
public struct VideoEmbed: Equatable {
    public var provider: String, label: String, id: String
    /// The normal page, and the player that goes in a frame.
    public var page: String, player: String
    public var thumbnail: String?
    public var vertical = false
    public var live = false
}

private let site = "toka.serika.dev"
private let twitchPages: Set = ["directory", "videos", "settings", "subscriptions", "inventory", "wallet", "drops", "search", "downloads", "jobs", "p", "turbo", "login", "signup", "friends", "messages", "payments", "prime", "store", "broadcast", "moderator", "u", "team"]
private let kickPages: Set = ["browse", "categories", "following", "search", "dashboard", "login", "signup", "video"]

private func fits(_ p: String, _ s: String?) -> String? { s.flatMap { Pattern("^(?:" + p + ")$").first(in: $0) != nil ? $0 : nil } }

/// "90", "1m30s", "1:30" as seconds.
func seconds(_ raw: String?) -> Int? {
    guard let v = raw?.trimmingCharacters(in: .whitespaces).lowercased(), !v.isEmpty else { return nil }
    var total: Int?
    if fits("\\d{1,9}", v) != nil { total = Int(v) }
    else if fits("(\\d{1,6}h)?(\\d{1,6}m)?(\\d{1,6}s)?", v) != nil {
        total = Pattern("(\\d+)([hms])").matches(in: v).reduce(0) { $0 + (Int($1[1]!) ?? 0) * ($1[2] == "h" ? 3600 : $1[2] == "m" ? 60 : 1) }
    } else if fits("\\d{1,2}(:\\d{1,2}){1,2}", v) != nil { total = v.split(separator: ":").reduce(0) { $0 * 60 + (Int($1) ?? 0) } }
    guard let total, total >= 1, total < 7 * 86_400 else { return nil }
    return total
}

public func findVideo(_ text: String) -> VideoEmbed? {
    guard text.contains("http") else { return nil }
    for m in links.matches(in: text) { if let v = parseVideo(String(text[m.range])) { return v } }
    return nil
}

/// Players are built from checked ids only, never from the link itself.
public func parseVideo(_ link: String) -> VideoEmbed? {
    guard let url = URLComponents(string: link), ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.user == nil, url.port == nil || url.port == 80 || url.port == 443, var host = url.host?.lowercased() else { return nil }
    for start in ["www.", "m."] where host.hasPrefix(start) { host = String(host.dropFirst(start.count)) }
    let path = url.path.split(separator: "/").map(String.init)
    let part = { (i: Int) -> String? in path.indices.contains(i) ? path[i] : nil }
    let q = { (name: String) -> String? in url.queryItems?.first { $0.name == name }?.value }
    let one = part(0), two = part(1)

    switch host {
    case "video.serika.dev", "serika.video", "serika.app":
        let make = { (id: String, page: String, player: String, short: Bool, live: Bool) in
            VideoEmbed(provider: "serika", label: "Serika Video", id: id, page: "https://video.serika.dev/\(page)", player: "https://video.serika.dev/embed/\(player)", thumbnail: live ? nil : "https://f003.backblazeb2.com/file/serika-app-media/thumbnails/\(id).jpg", vertical: short, live: live)
        }
        let ok = "[\\w-]{4,64}"
        let t = seconds(q("t")).map { "?t=\($0)" } ?? ""
        if one == "watch", two == "live" { return fits(ok, part(2)).map { make($0, "watch/live/\($0)", "live/\($0)", false, true) } }
        if one == "watch" || one == "embed", let id = fits(ok, two) { return make(id, "watch/\(id)\(t)", id + t, false, false) }
        if one == "shorts" { return fits(ok, q("v")).map { make($0, "shorts?v=\($0)", $0, true, false) } }
        return nil
    case "youtube.com", "music.youtube.com", "youtu.be", "youtube-nocookie.com":
        let found = host == "youtu.be" ? one : one == "watch" ? q("v") : ["shorts", "live", "embed", "v"].contains(one ?? "") ? two : nil
        guard let id = fits("[\\w-]{11}", found) else { return nil }
        let short = one == "shorts", start = seconds(q("t") ?? q("start"))
        return VideoEmbed(
            provider: "youtube", label: "YouTube", id: id,
            page: short ? "https://www.youtube.com/shorts/\(id)" : "https://www.youtube.com/watch?v=\(id)" + (start.map { "&t=\($0)s" } ?? ""),
            player: "https://www.youtube-nocookie.com/embed/\(id)?autoplay=1&rel=0&playsinline=1" + (start.map { "&start=\($0)" } ?? ""),
            thumbnail: "https://i.ytimg.com/vi/\(id)/hqdefault.jpg", vertical: short, live: one == "live"
        )
    case "vimeo.com", "player.vimeo.com":
        guard let at = path.firstIndex(where: { fits("\\d{5,12}", $0) != nil }) else { return nil }
        let id = path[at], hash = fits("[0-9a-fA-F]{6,20}", q("h") ?? part(at + 1))
        return VideoEmbed(provider: "vimeo", label: "Vimeo", id: id, page: "https://vimeo.com/\(id)" + (hash.map { "/\($0)" } ?? ""), player: "https://player.vimeo.com/video/\(id)?autoplay=1&dnt=1" + (hash.map { "&h=\($0)" } ?? ""))
    case "twitch.tv", "clips.twitch.tv":
        if let clip = fits("[\\w-]{3,100}", host == "clips.twitch.tv" ? one : two == "clip" ? part(2) : nil) {
            return VideoEmbed(provider: "twitch", label: "Twitch", id: clip, page: "https://clips.twitch.tv/\(clip)", player: "https://clips.twitch.tv/embed?clip=\(clip)&parent=\(site)&autoplay=true")
        }
        if one == "videos", let vod = fits("\\d{5,15}", two) {
            return VideoEmbed(provider: "twitch", label: "Twitch", id: vod, page: "https://www.twitch.tv/videos/\(vod)", player: "https://player.twitch.tv/?video=v\(vod)&parent=\(site)&autoplay=true")
        }
        guard path.count == 1, let name = fits("\\w{3,25}", one?.lowercased()), !twitchPages.contains(name) else { return nil }
        return VideoEmbed(provider: "twitch", label: "Twitch", id: name, page: "https://www.twitch.tv/\(name)", player: "https://player.twitch.tv/?channel=\(name)&parent=\(site)&autoplay=true", live: true)
    case "tiktok.com":
        guard let at = path.firstIndex(of: "video"), let id = fits("\\d{8,25}", part(at + 1)) else { return nil }
        return VideoEmbed(provider: "tiktok", label: "TikTok", id: id, page: "https://www.tiktok.com/\(fits("@[\\w.]{1,40}", one) ?? "@")/video/\(id)", player: "https://www.tiktok.com/player/v1/\(id)?autoplay=1&rel=0", vertical: true)
    case "streamable.com":
        return fits("[a-zA-Z0-9]{3,12}", one == "e" || one == "o" ? two : one).map { VideoEmbed(provider: "streamable", label: "Streamable", id: $0, page: "https://streamable.com/\($0)", player: "https://streamable.com/e/\($0)?autoplay=1") }
    case "dailymotion.com", "dai.ly":
        let raw = host == "dai.ly" ? one : one == "video" ? two.map { String($0.prefix { $0 != "_" }) } : nil
        return fits("x[a-zA-Z0-9]{4,12}", raw).map { VideoEmbed(provider: "dailymotion", label: "Dailymotion", id: $0, page: "https://www.dailymotion.com/video/\($0)", player: "https://www.dailymotion.com/embed/video/\($0)?autoplay=1", thumbnail: "https://www.dailymotion.com/thumbnail/video/\($0)") }
    case "kick.com":
        guard path.count == 1, let name = fits("[\\w-]{3,25}", one?.lowercased()), !kickPages.contains(name) else { return nil }
        return VideoEmbed(provider: "kick", label: "Kick", id: name, page: "https://kick.com/\(name)", player: "https://player.kick.com/\(name)?autoplay=true", live: true)
    default: return nil
    }
}

// MARK: - Links into the app

/// A page of Toka, from a link, a notification or a tap.
public enum Route: Hashable {
    case post(kind: String, id: String), profile(String), search(String), conversation(kind: String, id: String)
    case notifications, messages, settings, bookmarks, followRequests, editProfile, peopleLists, deleteProfile, home
    /// Who follows someone, or whom they follow.
    case people(String, following: Bool)
    /// Who is part of an organisation.
    case members(String)
}

/// The page behind a path of toka.serika.dev; nil when the app doesn't have it.
public func route(_ address: String) -> Route? {
    guard let c = URLComponents(string: address) else { return nil }
    if let host = c.host, host.lowercased() != site { return nil }
    let path = c.path.split(separator: "/").map(String.init)
    switch path.first {
    case nil: return .home
    case "tweet", "reply": return path.count == 2 && fits("[0-9a-f]{24}", path[1]) != nil ? .post(kind: path[0], id: path[1]) : nil
    case "notifications": return .notifications
    case "messages": return path.count == 3 && ["dm", "group"].contains(path[1]) ? .conversation(kind: path[1], id: path[2]) : .messages
    case "explore", "search": return .search(c.queryItems?.first { $0.name == "q" }?.value ?? "")
    case "settings": return .settings
    case "bookmarks": return .bookmarks
    case "follow-requests": return .followRequests
    case let name? where name.hasPrefix("@") && path.count == 2 && path[1] == "members": return fits("[A-Za-z0-9_.-]{1,40}", String(name.dropFirst())).map(Route.members)
    case let name? where name.hasPrefix("@") && path.count == 2 && ["followers", "following"].contains(path[1]): return fits("[A-Za-z0-9_.-]{1,40}", String(name.dropFirst())).map { .people($0, following: path[1] == "following") }
    case let name? where name.hasPrefix("@") && path.count == 1: return fits("[A-Za-z0-9_.-]{1,40}", String(name.dropFirst())).map(Route.profile)
    default: return nil
    }
}
