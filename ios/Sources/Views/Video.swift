import AVKit
import SwiftUI
import WebKit

/// Draws a player's picture and nothing else.
private struct PlayerSurface: UIViewRepresentable {
    let player: AVPlayer
    var gravity = AVLayerVideoGravity.resizeAspect
    final class Surface: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var video: AVPlayerLayer { layer as! AVPlayerLayer }
    }
    func makeUIView(context: Context) -> Surface { let v = Surface(); v.video.player = player; v.video.videoGravity = gravity; v.isUserInteractionEnabled = false; return v }
    func updateUIView(_ v: Surface, context: Context) { if v.video.player !== player { v.video.player = player } }
}

/// The one video that's playing in a list. Starting another stops it.
@MainActor @Observable
final class FeedVideo {
    static let shared = FeedVideo()
    private(set) var owner: UUID?
    private(set) var player: AVPlayer?
    private(set) var now = 0.0
    private(set) var length = 0.0
    private(set) var playing = false
    private(set) var failed = false
    @ObservationIgnored private var clock: Any?
    @ObservationIgnored private var end: NSObjectProtocol?
    @ObservationIgnored private var watch: NSKeyValueObservation?
    @ObservationIgnored private var rate: NSKeyValueObservation?

    func start(_ url: URL, _ id: UUID) {
        stop()
        // Asked for with a tap, so it has sound, also with the phone on silent.
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        let item = AVPlayerItem(url: url), p = AVPlayer(playerItem: item)
        owner = id
        player = p
        clock = p.addPeriodicTimeObserver(forInterval: CMTime(value: 1, timescale: 5), queue: .main) { [weak self] t in
            MainActor.assumeIsolated {
                self?.now = t.seconds
                if let d = p.currentItem?.duration.seconds, d.isFinite { self?.length = d }
            }
        }
        watch = item.observe(\.status) { [weak self] i, _ in Task { @MainActor in if i.status == .failed { self?.failed = true } } }
        rate = p.observe(\.timeControlStatus) { [weak self] p, _ in Task { @MainActor in self?.playing = p.timeControlStatus != .paused } }
        end = NotificationCenter.default.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { _ in p.seek(to: .zero); p.play() }
        p.play()
    }
    func stop(_ id: UUID? = nil) {
        guard id == nil || id == owner else { return }
        player?.pause()
        if let clock { player?.removeTimeObserver(clock) }
        if let end { NotificationCenter.default.removeObserver(end) }
        clock = nil; end = nil; watch = nil; rate = nil; player = nil; owner = nil
        now = 0; length = 0; playing = false; failed = false
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
    func toggle() { if playing { player?.pause() } else { player?.play() } }
    func seek(_ part: Double) { player?.seek(to: CMTime(seconds: length * min(max(part, 0), 1), preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero) }
}

/// A video in a list: it plays right there, and stops when it's scrolled away.
struct InlineVideo: View {
    let url: URL?
    var onSize: (CGSize) -> Void = { _ in }
    @State private var id = UUID()
    @State private var frame: UIImage?
    @State private var controls = true
    @State private var full = false
    @Environment(\.scenePhase) private var phase

    var body: some View {
        let v = FeedVideo.shared, here = v.owner == id
        ZStack {
            Color.black
            if here, let p = v.player {
                PlayerSurface(player: p)
                Color.clear.contentShape(Rectangle()).onTapGesture { v.toggle(); controls = true }.accessibilityLabel(v.playing ? "Pause" : "Play").accessibilityAddTraits(.isButton)
                if v.failed { Text("This video can’t be played.").font(T.small).foregroundStyle(C.muted) }
                else if !v.playing { Image(systemName: "play.fill").font(.system(size: 30)).foregroundStyle(.white).allowsHitTesting(false) }
                VStack { Spacer(); if controls || !v.playing { bar(v) } else { GeometryReader { g in Rectangle().fill(.white).frame(width: v.length > 0 ? g.size.width * v.now / v.length : 0) }.frame(height: 3).allowsHitTesting(false) } }
            } else {
                if let frame { Image(uiImage: frame).resizable().scaledToFill().frame(minWidth: 0, minHeight: 0).allowsHitTesting(false) } else { C.raised }
                Button { if let url { controls = true; v.start(url, id) } } label: { Image(systemName: "play.fill").font(.system(size: 21)).foregroundStyle(.white).offset(x: 1.5).frame(width: 56, height: 56).glass(Circle(), interactive: true).frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle()) }
                    .buttonStyle(Press()).accessibilityLabel("Play video")
            }
        }
        .clipped()
        .task(id: url) { if frame == nil, let url, let image = await Frames.shared.first(of: url) { frame = image; onSize(image.size) } }
        // Out of the way while it plays.
        .task(id: Hide(on: controls, playing: v.playing && here)) { if controls, v.playing, here { try? await Task.sleep(for: .seconds(2.5)); if !Task.isCancelled { withAnimation { controls = false } } } }
        .onGeometryChange(for: Bool.self) { g in
            let f = g.frame(in: .global)
            return f.intersection(UIScreen.main.bounds).height > f.height * 0.35
        } action: { if !$0, !full { v.stop(id) } }
        .onDisappear { if !full { v.stop(id) } }
        .onChange(of: phase) { if phase == .background, here { v.player?.pause() } }
        .fullScreenCover(isPresented: $full) { if let p = v.player { FullVideo(player: p).ignoresSafeArea() } }
    }
    private struct Hide: Equatable { let on: Bool, playing: Bool }

    private func bar(_ v: FeedVideo) -> some View {
        HStack(spacing: 10) {
            Text(countdown(v.length - v.now)).font(T.small).monospacedDigit().foregroundStyle(.white)
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Capsule().fill(.white.opacity(0.3)).frame(height: 4)
                    Capsule().fill(.white).frame(width: max(v.length > 0 ? g.size.width * v.now / v.length : 0, 4), height: 4)
                }
                .frame(maxHeight: .infinity).contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { Slide.held = .now; controls = true; v.seek($0.location.x / max(g.size.width, 1)) })
            }
            .frame(height: 40).accessibilityElement().accessibilityLabel("Position").accessibilityValue(countdown(v.now))
            // The same player carries on there, at the same moment.
            IconButton(icon: "arrow.up.left.and.arrow.down.right", label: "Full screen", tint: .white, size: 15) { full = true }
        }
        .padding(.leading, 14).padding(.trailing, 2).background { LinearGradient(colors: [.clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom).allowsHitTesting(false) }
    }
}

private struct FullVideo: UIViewControllerRepresentable {
    let player: AVPlayer
    func makeUIViewController(context: Context) -> AVPlayerViewController { let v = AVPlayerViewController(); v.player = player; return v }
    func updateUIViewController(_ v: AVPlayerViewController, context: Context) {}
}

/// First pictures of videos, one or two at a time.
private actor Frames {
    static let shared = Frames()
    private var known: [URL: UIImage] = [:]
    private var asked: [URL: Task<UIImage?, Never>] = [:]
    func first(of url: URL) async -> UIImage? {
        if let k = known[url] { return k }
        let t = asked[url] ?? Task {
            let g = AVAssetImageGenerator(asset: AVURLAsset(url: url))
            g.appliesPreferredTrackTransform = true
            g.maximumSize = CGSize(width: 1000, height: 1000)
            return (try? await g.image(at: .zero)).map { UIImage(cgImage: $0.image) }
        }
        asked[url] = t
        let image = await t.value
        asked[url] = nil
        if known.count > 80 { known = [:] }
        known[url] = image
        return image
    }
}

/// A GIF that moves: as Serika GIFs' small video where there is one.
struct GifMotion: View {
    let url: String
    var mode = ContentMode.fill
    var side: CGFloat = 420
    var onSize: (CGSize) -> Void = { _ in }
    @Environment(\.accessibilityReduceMotion) private var calm
    @State private var broken = false
    var body: some View {
        if let video = gifVideo(url).flatMap(URL.init), !calm, !broken {
            Color.clear.overlay { RemoteImage(gifStill(url).flatMap(URL.init), side: side, mode: mode, onSize: onSize) }.overlay { Loop(url: video, fill: mode == .fill, onSize: onSize) { broken = true } }.clipped()
        } else { Color.clear.overlay { RemoteImage(absolute(url), side: side, mode: mode, onSize: onSize) }.clipped() }
    }
}

/// A short silent video, over and over, while it's on screen.
private struct Loop: UIViewRepresentable {
    let url: URL, fill: Bool
    let onSize: (CGSize) -> Void
    let onError: () -> Void
    final class Surface: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var video: AVPlayerLayer { layer as! AVPlayerLayer }
        let player = AVQueuePlayer()
        var looper: AVPlayerLooper?
        var watches: [NSKeyValueObservation] = []
        var url: URL?
        override func didMoveToWindow() { super.didMoveToWindow(); if window == nil { player.pause() } else { player.play() } }
    }
    func makeUIView(context: Context) -> Surface {
        let v = Surface()
        v.isUserInteractionEnabled = false
        v.player.isMuted = true
        v.player.preventsDisplaySleepDuringVideoPlayback = false
        v.video.player = v.player
        v.video.videoGravity = fill ? .resizeAspectFill : .resizeAspect
        load(v)
        // Leaving the app pauses it; coming back has to start it again.
        NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak v] _ in MainActor.assumeIsolated { if v?.window != nil { v?.player.play() } } }
        return v
    }
    func updateUIView(_ v: Surface, context: Context) { if v.url != url { load(v) } }
    private func load(_ v: Surface) {
        v.url = url
        v.watches = []
        v.looper?.disableLooping()
        v.player.removeAllItems()
        let item = AVPlayerItem(url: url)
        v.looper = AVPlayerLooper(player: v.player, templateItem: item)
        if let l = v.looper { v.watches.append(l.observe(\.status) { l, _ in if l.status == .failed { Task { @MainActor in onError() } } }) }
        v.watches.append(v.player.observe(\.currentItem?.presentationSize) { p, _ in if let s = p.currentItem?.presentationSize, s.width > 0 { Task { @MainActor in onSize(s) } } })
        v.player.play()
    }
    static func dismantleUIView(_ v: Surface, coordinator: ()) { v.player.pause(); v.looper?.disableLooping(); v.watches = [] }
}

// MARK: - YouTube and the like

/// A link to a video: what it is, and the player in its place once it's tapped.
struct VideoCard: View {
    let video: VideoEmbed
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var info: EmbedInfo?
    @State private var playing = false
    @MainActor private static var known: [String: EmbedInfo] = [:]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ZStack {
                Color.black
                if playing { EmbedPlayer(address: video.player) } else {
                    if let thumb = video.thumbnail ?? info?.thumbnail, let url = URL(string: thumb) { Color.clear.overlay { RemoteImage(url, side: 480) }.clipped() }
                    Button { FeedVideo.shared.stop(); playing = true } label: { Image(systemName: "play.fill").font(.system(size: 22)).foregroundStyle(.white).offset(x: 1.5).frame(width: 58, height: 58).glass(Circle(), interactive: true).frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle()) }.buttonStyle(Press()).accessibilityLabel("Play \(info?.title ?? video.label)")
                    if video.live { Text("LIVE").font(T.tiny).foregroundStyle(.white).padding(.horizontal, 7).padding(.vertical, 3).background(Color(0xDC2626), in: Capsule()).padding(10).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading).allowsHitTesting(false) }
                }
            }
            .aspectRatio(video.vertical ? 0.75 : 16 / 9, contentMode: .fit)
            Button { nav.web(video.page) } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 1) { Text(info?.title ?? video.label).font(T.name).foregroundStyle(C.text).lineLimit(1); Text([info?.author, video.label].compactMap { $0 }.joined(separator: " · ")).font(T.small).foregroundStyle(C.muted).lineLimit(1) }
                    Spacer()
                    Image(systemName: "arrow.up.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(C.muted)
                }
                .padding(.horizontal, 14).padding(.vertical, 10).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .background(C.panel).clipShape(Card()).overlay { Card().strokeBorder(C.line).allowsHitTesting(false) }
        .task(id: video.page) {
            if let k = Self.known[video.page] { info = k; return }
            info = try? await store.api.get("/api/embeds?url=\(enc(video.page))")
            Self.known[video.page] = info
        }
        .onDisappear { playing = false }
    }
}

/// The site's own player in a frame on a page of ours, which is what they all expect.
private struct EmbedPlayer: UIViewRepresentable {
    let address: String
    func makeUIView(context: Context) -> WKWebView {
        let c = WKWebViewConfiguration()
        c.allowsInlineMediaPlayback = true
        c.mediaTypesRequiringUserActionForPlayback = []
        c.websiteDataStore = .nonPersistent()
        let v = WKWebView(frame: .zero, configuration: c)
        v.isOpaque = false
        v.backgroundColor = .black
        v.scrollView.isScrollEnabled = false
        v.navigationDelegate = context.coordinator
        let src = address.replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "\"", with: "&quot;")
        v.loadHTMLString("<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'><style>html,body{margin:0;height:100%;background:#000}iframe{border:0;width:100%;height:100%}</style><iframe src=\"\(src)\" allow=\"autoplay; encrypted-media; picture-in-picture; fullscreen\" allowfullscreen referrerpolicy=\"strict-origin-when-cross-origin\"></iframe>", baseURL: URL(string: "https://toka.serika.dev"))
        return v
    }
    func updateUIView(_ v: WKWebView, context: Context) {}
    static func dismantleUIView(_ v: WKWebView, coordinator: Coordinator) { v.stopLoading(); v.loadHTMLString("", baseURL: nil) }
    func makeCoordinator() -> Coordinator { Coordinator() }
    /// Links in a player open in the browser, not in its place.
    final class Coordinator: NSObject, WKNavigationDelegate {
        func webView(_ v: WKWebView, decidePolicyFor a: WKNavigationAction) async -> WKNavigationActionPolicy {
            guard a.navigationType == .linkActivated, let url = a.request.url else { return .allow }
            await UIApplication.shared.open(url)
            return .cancel
        }
    }
}

// MARK: - Pictures over the whole screen

struct Viewing: Equatable { let urls: [String]; let at: Int }

struct Viewer: View {
    let viewing: Viewing
    let close: () -> Void
    @State private var at: Int
    @State private var drag = CGSize.zero
    @State private var zoomed = false
    @State private var shown = false
    @Environment(Store.self) private var store

    init(viewing: Viewing, close: @escaping () -> Void) { self.viewing = viewing; self.close = close; _at = State(initialValue: viewing.at) }

    var body: some View {
        let gone = min(abs(drag.height) / 320, 1)
        ZStack {
            Color.black.opacity(shown ? 1 - gone * 0.8 : 0).ignoresSafeArea()
            TabView(selection: $at) {
                ForEach(Array(viewing.urls.enumerated()), id: \.offset) { i, url in Zoomable(zoomed: $zoomed) { GifMotion(url: url, mode: .fit, side: 1400) }.tag(i) }
            }
            .tabViewStyle(.page(indexDisplayMode: viewing.urls.count > 1 ? .automatic : .never)).ignoresSafeArea()
            .offset(y: drag.height).scaleEffect((shown ? 1 : 0.92) - gone * 0.12).opacity(shown ? 1 : 0)
            // Pull it away to close it.
            .simultaneousGesture(DragGesture(minimumDistance: 14).onChanged { v in if !zoomed, abs(v.translation.height) > abs(v.translation.width) || drag != .zero { drag = v.translation } }.onEnded { v in
                if !zoomed, abs(drag.height) > 110 || abs(v.predictedEndTranslation.height) > 420 && drag != .zero { leave() } else { withAnimation(Move.lively) { drag = .zero } }
            })
            HStack {
                GlassButton(icon: "xmark", label: "Close", action: leave)
                Spacer()
                if let url = absolute(viewing.urls[at]) { ShareLink(item: url) { Image(systemName: "square.and.arrow.up").font(.system(size: 17, weight: .semibold)).foregroundStyle(C.text).frame(width: 44, height: 44).glass(Circle(), interactive: true) }.accessibilityLabel("Share") }
            }
            .padding(.horizontal, 14).padding(.top, 6).frame(maxHeight: .infinity, alignment: .top).opacity(shown ? 1 - gone * 1.6 : 0)
        }
        .statusBarHidden().onAppear { FeedVideo.shared.stop(); withAnimation(Move.page) { shown = true } }.accessibilityAddTraits(.isModal).accessibilityAction(.escape, leave)
    }
    private func leave() {
        withAnimation(.easeOut(duration: 0.18)) { shown = false } completion: { close() }
    }
}

/// Pinch or double tap to look closer.
private struct Zoomable<Content: View>: UIViewRepresentable {
    @Binding var zoomed: Bool
    @ViewBuilder let content: () -> Content
    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIView(context: Context) -> UIScrollView {
        let s = UIScrollView(), host = context.coordinator.host
        s.maximumZoomScale = 5
        s.showsVerticalScrollIndicator = false
        s.showsHorizontalScrollIndicator = false
        s.contentInsetAdjustmentBehavior = .never
        s.delegate = context.coordinator
        host.view.backgroundColor = .clear
        host.view.translatesAutoresizingMaskIntoConstraints = false
        s.addSubview(host.view)
        NSLayoutConstraint.activate([host.view.widthAnchor.constraint(equalTo: s.frameLayoutGuide.widthAnchor), host.view.heightAnchor.constraint(equalTo: s.frameLayoutGuide.heightAnchor), host.view.leadingAnchor.constraint(equalTo: s.contentLayoutGuide.leadingAnchor), host.view.trailingAnchor.constraint(equalTo: s.contentLayoutGuide.trailingAnchor), host.view.topAnchor.constraint(equalTo: s.contentLayoutGuide.topAnchor), host.view.bottomAnchor.constraint(equalTo: s.contentLayoutGuide.bottomAnchor)])
        let twice = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.twice))
        twice.numberOfTapsRequired = 2
        s.addGestureRecognizer(twice)
        // At its normal size a drag moves between pictures or closes them.
        s.panGestureRecognizer.isEnabled = false
        return s
    }
    func updateUIView(_ s: UIScrollView, context: Context) { context.coordinator.parent = self }
    final class Coordinator: NSObject, UIScrollViewDelegate {
        var parent: Zoomable
        let host: UIHostingController<Content>
        init(_ p: Zoomable) { parent = p; host = UIHostingController(rootView: p.content()) }
        func viewForZooming(in s: UIScrollView) -> UIView? { host.view }
        func scrollViewDidZoom(_ s: UIScrollView) {
            let on = s.zoomScale > 1.01
            s.panGestureRecognizer.isEnabled = on
            if parent.zoomed != on { DispatchQueue.main.async { self.parent.zoomed = on } }
        }
        @objc func twice(_ g: UITapGestureRecognizer) {
            guard let s = g.view as? UIScrollView else { return }
            if s.zoomScale > 1 { s.setZoomScale(1, animated: true) } else {
                let p = g.location(in: host.view), w = s.bounds.width / 2.5, h = s.bounds.height / 2.5
                s.zoom(to: CGRect(x: p.x - w / 2, y: p.y - h / 2, width: w, height: h), animated: true)
            }
        }
    }
}
