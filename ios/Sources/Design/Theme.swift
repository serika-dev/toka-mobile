import SwiftUI

extension Color {
    init(_ hex: UInt32, _ alpha: Double = 1) {
        self.init(.sRGB, red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255, blue: Double(hex & 0xFF) / 255, opacity: alpha)
    }
}

/// Toka's colours, as in the website's globals.css.
enum C {
    static let bg = Color(0x0A0A0F), panel = Color(0x101018), raised = Color(0x16161F), field = Color(0x191923)
    static let line = Color.white.opacity(0.08), lineStrong = Color.white.opacity(0.14)
    static let text = Color(0xEDEDF2), muted = Color(0x8F8FA0), faint = Color(0x656575)
    static let accent = Color(0x8B5CF6), accentBright = Color(0xA78BFA), accentSoft = Color(0x8B5CF6, 0.15)
    static let like = Color(0xF43F73), repost = Color(0x34D399), danger = Color(0xF87171), warn = Color(0xFBBF24)
}

/// The website's fonts. They grow with the phone's text size.
enum T {
    private static func inter(_ size: CGFloat, _ weight: Font.Weight = .regular, _ like: Font.TextStyle = .body) -> Font { .custom("Inter", size: size, relativeTo: like).weight(weight) }
    private static func grotesk(_ size: CGFloat, _ weight: Font.Weight, _ like: Font.TextStyle) -> Font { .custom("Space Grotesk", size: size, relativeTo: like).weight(weight) }
    static let big = grotesk(30, .bold, .largeTitle), title = grotesk(20, .bold, .title3), heading = grotesk(17, .semibold, .headline)
    static let body = inter(15), large = inter(18), name = inter(15, .semibold), small = inter(13, .regular, .footnote), smallBold = inter(13, .semibold, .footnote)
    static let top = grotesk(24, .bold, .title2), line = inter(14, .regular, .callout), fine = inter(12, .regular, .caption)
    static let button = inter(14, .semibold, .callout), tiny = inter(11, .semibold, .caption2)
}

enum Move {
    static let lively = Animation.spring(response: 0.38, dampingFraction: 0.72)
    static let page = Animation.spring(response: 0.4, dampingFraction: 0.86)
}

enum Haptic {
    static func tap() { UIImpactFeedbackGenerator(style: .light).impactOccurred() }
    static func hold() { UIImpactFeedbackGenerator(style: .medium).impactOccurred() }
}

// MARK: - Glass

/// Toka's glass, the same as Musicy's. On iOS 26 this is Apple's own Liquid Glass;
/// before that it's a tinted material with a lit rim. With Reduce Transparency on
/// it's solid.
private struct Glass<S: InsettableShape>: ViewModifier {
    let shape: S
    let tint: Color
    let strength: Double
    let interactive: Bool
    @Environment(\.accessibilityReduceTransparency) private var solid

    func body(content: Content) -> some View {
        if solid { content.background { shape.fill(tint) }.overlay { rim } } else { glass(content) }
    }

    @ViewBuilder private func glass(_ content: Content) -> some View {
        // The compiler check keeps Xcode versions without the iOS 26 SDK building.
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) { content.glassEffect(.regular.tint(tint.opacity(strength)).interactive(interactive), in: shape) } else { material(content) }
        #else
        material(content)
        #endif
    }

    private func material(_ content: Content) -> some View {
        content.background {
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(tint.opacity(strength))
                shape.fill(LinearGradient(colors: [.white.opacity(0.1), .white.opacity(0.02)], startPoint: .top, endPoint: .bottom))
            }
        }
        .overlay { rim }
    }

    private var rim: some View {
        shape.strokeBorder(LinearGradient(stops: [.init(color: .white.opacity(0.4), location: 0), .init(color: .white.opacity(0.1), location: 0.35), .init(color: .white.opacity(0.06), location: 0.7), .init(color: .white.opacity(0.24), location: 1)], startPoint: .topLeading, endPoint: .bottomTrailing), lineWidth: 1)
            .allowsHitTesting(false)
    }
}

extension View {
    func glass<S: InsettableShape>(_ shape: S = Capsule(), tint: Color = C.panel, strength: Double = 0.42, interactive: Bool = false) -> some View {
        // The whole shape takes the touch. Without this only the icon in the middle would, and glass can keep even that.
        contentShape(shape).modifier(Glass(shape: shape, tint: tint, strength: strength, interactive: interactive))
    }
}

/// Lets neighbouring glass shapes blend into each other where the system can.
struct GlassGroup<Content: View>: View {
    var spacing: CGFloat = 10
    @ViewBuilder let content: () -> Content
    var body: some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) { GlassEffectContainer(spacing: spacing) { content() } } else { content() }
        #else
        content()
        #endif
    }
}

/// Shrinks a little under the finger and springs back.
struct Press: ButtonStyle {
    var scale: CGFloat = 0.92
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? scale : 1).animation(.spring(response: 0.3, dampingFraction: 0.6), value: configuration.isPressed)
    }
}

// MARK: - Buttons and fields

struct GlassButton: View {
    let icon: String, label: String
    var size: CGFloat = 44
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: size * 0.38, weight: .semibold)).foregroundStyle(C.text).frame(width: size, height: size).contentShape(Circle()).glass(Circle(), interactive: true)
        }
        .buttonStyle(Press()).accessibilityLabel(label)
    }
}

struct IconButton: View {
    let icon: String, label: String
    var tint = C.text
    var size: CGFloat = 20
    let action: () -> Void
    @Environment(\.isEnabled) private var enabled
    var body: some View {
        Button(action: action) { Image(systemName: icon).font(.system(size: size)).foregroundStyle(enabled ? tint : C.faint).frame(width: 44, height: 44).contentShape(Circle()) }
            .buttonStyle(Press(scale: 0.84)).accessibilityLabel(label)
    }
}

struct Btn: View {
    enum Look { case primary, outline, light, danger, soft }
    let text: String
    var look = Look.primary
    var tall = false
    var wide = false
    var busy = false
    var icon: String?
    let action: () -> Void
    @Environment(\.isEnabled) private var enabled

    init(_ text: String, look: Look = .primary, tall: Bool = false, wide: Bool = false, busy: Bool = false, icon: String? = nil, action: @escaping () -> Void) {
        self.text = text; self.look = look; self.tall = tall; self.wide = wide; self.busy = busy; self.icon = icon; self.action = action
    }
    private var colors: (Color, Color) {
        switch look {
        case .primary: return (C.accent, .white)
        case .outline: return (.clear, C.text)
        case .light: return (C.text, C.bg)
        case .danger: return (Color(0xDC2626), .white)
        case .soft: return (C.accentSoft, C.accentBright)
        }
    }
    var body: some View {
        Button(action: action) {
            HStack(spacing: 7) {
                if busy { ProgressView().tint(colors.1).controlSize(.small) } else {
                    if let icon { Image(systemName: icon).font(.system(size: 15, weight: .semibold)) }
                    Text(text).font(tall ? T.name : T.button).lineLimit(1)
                }
            }
            .foregroundStyle(colors.1).padding(.horizontal, tall ? 24 : 18).frame(minHeight: tall ? 52 : 38).frame(maxWidth: wide ? .infinity : nil)
            .background(colors.0, in: Capsule()).overlay { if look == .outline { Capsule().strokeBorder(C.lineStrong) } }.contentShape(Capsule())
        }
        .buttonStyle(Press(scale: 0.95)).opacity(enabled || busy ? 1 : 0.45).allowsHitTesting(!busy)
    }
}

struct SearchField: View {
    @Binding var text: String
    let prompt: String
    var glassy = false
    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").font(.system(size: 16, weight: .medium)).foregroundStyle(C.muted)
            TextField("", text: $text, prompt: Text(prompt).foregroundStyle(C.faint)).font(T.body).foregroundStyle(C.text).autocorrectionDisabled().textInputAutocapitalization(.never).submitLabel(.search)
            if !text.isEmpty { Button { text = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(C.muted) }.accessibilityLabel("Clear") }
        }
        .padding(.horizontal, 16).frame(height: 44)
        .modifier(FieldBack(glassy: glassy))
    }
    private struct FieldBack: ViewModifier {
        let glassy: Bool
        func body(content: Content) -> some View { if glassy { content.glass() } else { content.background(C.field, in: Capsule()) } }
    }
}

struct Spinner: View { var body: some View { ProgressView().tint(C.accentBright).frame(maxWidth: .infinity).padding(24) } }

struct Empty<Action: View>: View {
    let icon: String, title: String
    var text: String?
    @ViewBuilder var action: () -> Action
    var body: some View {
        VStack(spacing: 0) {
            Image(systemName: icon).font(.system(size: 25)).foregroundStyle(C.accentBright).frame(width: 60, height: 60).background(C.accentSoft, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            Text(title).font(T.title).foregroundStyle(C.text).padding(.top, 18)
            if let text { Text(text).font(T.body).foregroundStyle(C.muted).padding(.top, 6) }
            action().padding(.top, 20)
        }
        .multilineTextAlignment(.center).frame(maxWidth: .infinity).padding(.horizontal, 36).padding(.vertical, 56)
    }
}
extension Empty where Action == EmptyView {
    init(icon: String, title: String, text: String? = nil) { self.init(icon: icon, title: title, text: text) { EmptyView() } }
}
struct Failed: View {
    let message: String
    let retry: () -> Void
    var body: some View { Empty(icon: "wifi.slash", title: "Couldn’t load this", text: message) { Btn("Try again", look: .outline, icon: "arrow.clockwise", action: retry) } }
}

/// Grey shapes while a list loads for the very first time.
struct Skeletons: View {
    var count = 6
    @State private var bright = false
    var body: some View {
        VStack(spacing: 0) {
            ForEach(0..<count, id: \.self) { i in
                HStack(alignment: .top, spacing: 12) {
                    Circle().fill(C.raised).frame(width: 42, height: 42)
                    VStack(alignment: .leading, spacing: 10) {
                        bone(0.42); bone(1); bone(i % 2 == 0 ? 0.7 : 0.5)
                        if i % 3 == 1 { RoundedRectangle(cornerRadius: 16).fill(C.raised).frame(height: 150) }
                    }
                }
                .padding(16)
                Rectangle().fill(C.line).frame(height: 0.5)
            }
        }
        .opacity(bright ? 1 : 0.45).onAppear { withAnimation(.easeInOut(duration: 0.75).repeatForever()) { bright = true } }
        .accessibilityElement(children: .ignore).accessibilityLabel("Loading")
    }
    private func bone(_ part: CGFloat) -> some View { Capsule().fill(C.raised).frame(height: 12).containerRelativeFrame(.horizontal) { w, _ in max((w - 86) * part, 20) } }
}

// MARK: - Badges

/// The website's seal, on a 24 unit square.
private struct SealShape: Shape {
    func path(in r: CGRect) -> Path {
        var p = Path()
        let n = 10, c = CGPoint(x: r.midX, y: r.midY), outer = r.width * 0.46, inner = r.width * 0.39
        for i in 0..<(n * 2) {
            let a = Double(i) * .pi / Double(n) - .pi / 2, d = i % 2 == 0 ? outer : inner
            let at = CGPoint(x: c.x + cos(a) * d, y: c.y + sin(a) * d)
            if i == 0 { p.move(to: at) } else { p.addLine(to: at) }
        }
        p.closeSubpath()
        return p.strokedPath(.init(lineWidth: r.width * 0.07, lineJoin: .round)).union(p)
    }
}

struct VerifiedBadge: View {
    let kind: String?
    var size: CGFloat = 16
    static func label(_ kind: String?) -> String? { ["brand": "Verified brand", "politics": "Verified political figure", "news": "Verified news outlet"][kind ?? ""] }
    private var look: (Color, String) {
        switch kind {
        case "brand": return (Color(0xF5B83D), "bag.fill")
        case "politics": return (Color(0x94A9C9), "building.columns.fill")
        case "news": return (Color(0x38BDF8), "newspaper.fill")
        default: return (C.accentBright, "checkmark")
        }
    }
    var body: some View {
        ZStack {
            SealShape().fill(look.0)
            Image(systemName: look.1).font(.system(size: size * (kind == nil || kind == "person" ? 0.48 : 0.42), weight: .heavy)).foregroundStyle(C.bg)
        }
        .frame(width: size, height: size).accessibilityLabel(Self.label(kind) ?? "Verified")
    }
}

/// Next to a name whose posts are written by AI, or come from a program.
struct Chip: View {
    let text: String
    var ai = true
    var body: some View {
        Text(text).font(T.tiny).foregroundStyle(ai ? C.accentBright : C.muted).padding(.horizontal, 5).padding(.vertical, 1.5).background(ai ? C.accentSoft : Color.white.opacity(0.08), in: RoundedRectangle(cornerRadius: 6)).fixedSize()
            .accessibilityLabel(ai ? "Written by AI" : "Bot")
    }
}

/// The logo of the organisation someone is part of. Square, so it isn't taken for a person.
struct OrgBadge: View {
    let org: Org
    var size: CGFloat = 16
    /// Opens the organisation, except where a tap already does something else.
    var opens = true
    @Environment(Nav.self) private var nav
    @State private var failed = false
    var body: some View {
        let shape = RoundedRectangle(cornerRadius: size * 0.27, style: .continuous)
        let logo = ZStack {
            Color(0x1B1B28)
            if let at = absolute(org.avatar), !failed { RemoteImage(at, side: size) { _ in } onError: { failed = true } }
            else { Text(org.name.prefix(1).uppercased()).font(.system(size: size * 0.55, weight: .bold)).foregroundStyle(C.muted) }
        }
        .frame(width: size, height: size).clipShape(shape).overlay { shape.strokeBorder(.white.opacity(0.16), lineWidth: 1) }
        if opens { Button { nav.profile(org.username) } label: { logo.contentShape(Rectangle()) }.buttonStyle(.plain).accessibilityLabel("Part of \(org.name)") }
        else { logo.accessibilityElement().accessibilityLabel("Part of \(org.name)") }
    }
}

/// Badge, AI and Bot labels after a name, and the logo of what they're part of.
struct Marks: View {
    var verified = false, kind: String? = nil, ai = false, bot = false
    var org: Org?
    var size: CGFloat = 16
    var opens = true
    /// Only their followers see their posts.
    var closed = false
    var body: some View {
        if verified { VerifiedBadge(kind: kind, size: size) }
        if ai { Chip(text: "AI") }
        if bot { Chip(text: "Bot", ai: false) }
        if closed { Image(systemName: "lock.fill").font(.system(size: size * 0.68)).foregroundStyle(C.muted).accessibilityLabel("Private profile") }
        if let org { OrgBadge(org: org, size: size, opens: opens) }
    }
}
