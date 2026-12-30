import Foundation

/// An answer from Toka that wasn't a success; `message` is fit to show.
struct ApiError: Error {
    let status: Int
    let message: String
    var code: String?
    /// After a wrong PIN.
    var attemptsLeft: Int?
}

extension Error {
    func friendly(_ fallback: String = "Something went wrong") -> String {
        if let e = self as? ApiError { return e.message }
        return self is URLError ? "No connection. Check your internet." : fallback
    }
    /// The screen that asked is gone, or a newer request took its place.
    var isCancelled: Bool { self is CancellationError || (self as? URLError)?.code == .cancelled }
}

func enc(_ s: String) -> String {
    s.addingPercentEncoding(withAllowedCharacters: CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~")) ?? ""
}

/// Media stored before Toka had a CDN is served from the site itself, as a path.
func absolute(_ url: String?) -> URL? {
    guard let url, !url.isEmpty else { return nil }
    return URL(string: url.hasPrefix("/") ? Api.base + url : url)
}

/// A blurred stand-in from Serika's image service: tiny, so nothing in it can be made out. As in the website's lib/blur.ts.
func blurred(_ url: String) -> URL? {
    absolute(url).flatMap { URL(string: "https://images.serika.chat/?url=\(enc($0.absoluteString))&w=64&blur=8&n=1&output=webp&q=50") }
}

/// Toka's API with its session cookies.
final class Api {
    static let base: String = {
        #if DEBUG
        // Another server for development: launch with -toka-url http://localhost:3177
        if let url = UserDefaults.standard.string(forKey: "toka-url") { return url }
        #endif
        return "https://toka.serika.dev"
    }()
    static let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
    static let agent = "TokaiOS/\(version)+\(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "0")"
    private static let host = URL(string: base)!.host()

    let session: URLSession
    /// Kept in the app's own container, which other apps can't read.
    private let cookies = HTTPCookieStorage.shared
    /// Called when Toka says the session is over.
    var onSignedOut: () -> Void = {}

    init() {
        let c = URLSessionConfiguration.default
        c.httpCookieStorage = cookies
        c.httpCookieAcceptPolicy = .always
        c.timeoutIntervalForRequest = 20
        c.urlCache = nil
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        session = URLSession(configuration: c)
        #if DEBUG
        // Tests start signed in at their own server: -session <value>
        if let value = UserDefaults.standard.string(forKey: "session"), let home = URL(string: Api.base), let cookie = HTTPCookie(properties: [.name: "toka_session", .value: value, .domain: home.host() ?? "", .path: "/"]) { cookies.setCookie(cookie) }
        #endif
    }

    private var own: [HTTPCookie] { cookies.cookies(for: URL(string: Api.base)!) ?? [] }
    var signedIn: Bool { own.contains { ["toka_session", "toka_refresh"].contains($0.name) && !$0.value.isEmpty } }
    func forgetSession() { own.forEach(cookies.deleteCookie) }

    func request(_ method: String, _ path: String, body: Data? = nil, type: String = "application/json") -> URLRequest {
        var r = URLRequest(url: URL(string: path.hasPrefix("http") ? path : Api.base + path)!)
        r.httpMethod = method
        if r.url?.host() == Api.host { r.setValue(Api.agent, forHTTPHeaderField: "User-Agent") }
        else { r.httpShouldHandleCookies = false }
        if method != "GET", method != "DELETE" || body != nil {
            r.httpBody = body ?? Data("{}".utf8)
            r.setValue(type, forHTTPHeaderField: "Content-Type")
        }
        return r
    }

    @discardableResult
    func call(_ method: String, _ path: String, _ fields: [String: Any?]? = nil) async throws -> Data {
        let body = try fields.map { try JSONSerialization.data(withJSONObject: $0.compactMapValues { $0 }) }
        return try await send(request(method, path, body: body), path: path)
    }

    private func send(_ r: URLRequest, path: String) async throws -> Data {
        let (data, response) = try await session.data(for: r)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        if (200..<300).contains(status) { return data }
        struct Problem: Decodable { var error: String?; var code: String?; var attemptsLeft: Int? }
        let p = try? JSONDecoder().decode(Problem.self, from: data)
        if status == 401, path == "/api/profile" { onSignedOut() }
        throw ApiError(status: status, message: p?.error ?? (status >= 500 ? "Toka is having trouble. Try again in a moment." : "Something went wrong (\(status))"), code: p?.code, attemptsLeft: p?.attemptsLeft)
    }

    func get<T: Decodable>(_ path: String) async throws -> T { try await read(call("GET", path)) }
    func send<T: Decodable>(_ method: String, _ path: String, _ fields: [String: Any?] = [:]) async throws -> T { try await read(call(method, path, fields)) }

    private func read<T: Decodable>(_ data: Data) async throws -> T {
        try await Task.detached(priority: .userInitiated) { try JSONDecoder().decode(T.self, from: data) }.value
    }

    struct Upload { let data: Data; let type: String; let name: String }

    static let maxVideo = 100 * 1024 * 1024

    /// Pictures and videos, one request each and videos in pieces. In the same order; `progress` goes from 0 to 1.
    func upload(_ files: [Upload], progress: @escaping @MainActor (Double) -> Void = { _ in }) async throws -> [Uploaded.File] {
        let total = Double(max(1, files.reduce(0) { $0 + $1.data.count }))
        var sent = 0.0, out: [Uploaded.File] = []
        for f in files {
            if f.type.hasPrefix("video/"), f.data.count > 5 * 1024 * 1024 {
                out.append(try await uploadVideo(f) { sent += Double($0); let part = sent / total; await progress(min(1, part)) })
            } else {
                out += try await uploadWhole(f)
                sent += Double(f.data.count)
                await progress(min(1, sent / total))
            }
        }
        return out
    }

    private func uploadWhole(_ f: Upload) async throws -> [Uploaded.File] {
        let edge = "toka-\(UUID().uuidString)"
        var body = Data("--\(edge)\r\nContent-Disposition: form-data; name=\"files\"; filename=\"\(f.name)\"\r\nContent-Type: \(f.type)\r\n\r\n".utf8)
        body.append(f.data)
        body.append(Data("\r\n--\(edge)--\r\n".utf8))
        var r = request("POST", "/api/upload", body: body, type: "multipart/form-data; boundary=\(edge)")
        r.timeoutInterval = 120
        let answer: Uploaded = try await read(send(r, path: "/api/upload"))
        return answer.media
    }

    /// Piece by piece, so a bad moment on the train costs one piece and not the whole video.
    private func uploadVideo(_ f: Upload, sent: (Int) async -> Void) async throws -> Uploaded.File {
        struct Start: Decodable { let id: String; let partSize: Int; let parts: Int }
        let start: Start = try await send("POST", "/api/upload/video", ["type": f.type, "size": f.data.count])
        let path = "/api/upload/video/\(start.id)"
        do {
            for n in 0..<start.parts {
                let from = f.data.startIndex + n * start.partSize, piece = Data(f.data[from..<min(from + start.partSize, f.data.endIndex)])
                try await patiently {
                    var r = self.request("PUT", "\(path)?part=\(n + 1)", body: piece, type: "application/octet-stream")
                    r.timeoutInterval = 120
                    _ = try await self.send(r, path: path)
                }
                await sent(piece.count)
            }
            let answer: Uploaded = try await patiently { try await self.send("POST", path) }
            guard let media = answer.media.first else { throw ApiError(status: 0, message: "The video didn’t arrive.") }
            return media
        } catch {
            Task { _ = try? await call("DELETE", path) }
            throw error
        }
    }

    /// Again when the connection or the server hiccups, not when the answer is no.
    private func patiently<T>(_ run: () async throws -> T) async throws -> T {
        var tries = 0
        while true {
            do { return try await run() } catch {
                let status = (error as? ApiError)?.status ?? 0
                if (error as? CancellationError) != nil || (error as? URLError)?.code == .cancelled || (400..<500).contains(status) && status != 408 && status != 429 || tries >= 4 { throw error }
                try await Task.sleep(for: .milliseconds(500 << tries))
                tries += 1
            }
        }
    }
}

/// Small JSON files for what should be on screen before the network answers.
struct DiskCache {
    private let folder: URL = {
        let f = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appending(path: "toka-v1")
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }()
    func read<T: Decodable>(_ name: String) -> T? { (try? Data(contentsOf: folder.appending(path: name))).flatMap { try? JSONDecoder().decode(T.self, from: $0) } }
    func write<T: Encodable>(_ name: String, _ value: T) {
        let to = folder.appending(path: name)
        Task.detached(priority: .utility) { try? JSONEncoder().encode(value).write(to: to, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication]) }
    }
    func clear() { for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] { try? FileManager.default.removeItem(at: f) } }
}
