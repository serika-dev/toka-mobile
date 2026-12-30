import SwiftUI

/// Instead of the message field while an encrypted chat is closed: the PIN, or why it can't be opened here.
struct UnlockPanel: View {
    let webUrl: String
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            switch store.e2ee.phase {
            case .checking, .ready: HStack(spacing: 12) { ProgressView().tint(C.accentBright); Text("Checking encryption…").font(T.body).foregroundStyle(C.muted) }.frame(maxWidth: .infinity).padding(.vertical, 10)
            case .locked: PinEntry()
            case .off: note("Encryption is off on SerikaCord", "Encrypted chats can’t be opened right now.")
            case .notSetUp: note("Set up encryption in SerikaCord first", "Your account has no encryption keys yet. Open SerikaCord once to create them and a 6-digit PIN.")
            case .noPin: note("Create a PIN in SerikaCord", "Toka opens encrypted chats with your 6-digit SerikaCord PIN. Set one in SerikaCord → Settings → Encryption.")
            case .pinReset: note("Your PIN backup was reset", "Too many wrong PINs were entered. Set a new PIN in SerikaCord, then come back.")
            case .error: note("Couldn’t check encryption", store.e2ee.problem ?? "Try again in a moment.")
            }
        }
        .padding(18).frame(maxWidth: 460).background(C.panel, in: RoundedRectangle(cornerRadius: 26, style: .continuous)).overlay { RoundedRectangle(cornerRadius: 26, style: .continuous).strokeBorder(C.line) }
        .padding(.horizontal, 12).padding(.vertical, 8)
    }
    @ViewBuilder private func note(_ title: String, _ text: String) -> some View {
        Text(title).font(T.name).foregroundStyle(C.text)
        Text(text).font(T.small).foregroundStyle(C.muted).fixedSize(horizontal: false, vertical: true).padding(.top, 4)
        HStack(spacing: 8) { Btn("Try again", look: .soft, wide: true) { store.e2ee.again() }; Btn("Open SerikaCord", look: .outline, wide: true) { nav.web(webUrl) } }.padding(.top, 14)
    }
}

private struct PinEntry: View {
    @Environment(Store.self) private var store
    @State private var pin = ""
    @State private var busy = false
    @State private var error: String?
    @State private var ask = false
    @FocusState private var typing: Bool

    var body: some View {
        let e: E2ee = store.e2ee, left = e.triesLeft
        HStack(spacing: 12) {
            Image(systemName: "lock.fill").font(.system(size: 17)).foregroundStyle(C.accentBright).frame(width: 40, height: 40).background(C.accentSoft, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            VStack(alignment: .leading, spacing: 1) { Text("Unlock encrypted messages").font(T.name).foregroundStyle(C.text); Text("Enter your 6-digit SerikaCord PIN. It stays on this phone.").font(T.small).foregroundStyle(C.muted).fixedSize(horizontal: false, vertical: true) }
        }
        TimelineView(.periodic(from: .now, by: 0.5)) { t in
            let wait = max(0, Int(e.waitUntil.timeIntervalSince(t.date).rounded(.up)))
            VStack(spacing: 12) {
                ZStack {
                    HStack(spacing: 8) {
                        ForEach(0..<6, id: \.self) { i in
                            let here = typing && i == pin.count && !busy && wait == 0
                            RoundedRectangle(cornerRadius: 14, style: .continuous).fill(here ? C.accentSoft : C.field).overlay { RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(here ? C.accent : C.line, lineWidth: 1.5) }
                                .overlay { if i < pin.count { Circle().fill(busy ? C.muted : C.text).frame(width: 11, height: 11) } }.frame(width: 44, height: 52)
                        }
                    }
                    .accessibilityHidden(true)
                    // The real field, over the boxes: what's typed never shows.
                    // It keeps the keyboard while a PIN is checked, and takes nothing in then.
                    SecureField("", text: Binding { pin } set: { type($0) }).keyboardType(.numberPad).textContentType(nil).focused($typing).foregroundStyle(.clear).tint(.clear).opacity(0.02).frame(height: 52).accessibilityLabel("6-digit PIN")
                }
                .contentShape(Rectangle()).onTapGesture { typing = true }
                Group {
                    if busy { Text("Unlocking… this takes a few seconds").foregroundStyle(C.muted) }
                    else if let error { Text(error + (wait > 0 ? " Try again in \(wait)s." : "")).foregroundStyle(C.danger) }
                    else if wait > 0 { Text("Try again in \(wait)s").foregroundStyle(C.muted) }
                    else if let left, left <= 3 { Text("\(left) \(left == 1 ? "try" : "tries") left before your PIN backup is reset").foregroundStyle(C.warn) }
                    else { Text("Forgot it? You can change it in SerikaCord.").foregroundStyle(C.faint) }
                }
                .font(T.small).multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
        }
        .padding(.top, 16)
        .confirmationDialog("Only \(left ?? 0) \(left == 1 ? "try" : "tries") left", isPresented: $ask, titleVisibility: .visible) {
            Button("Try this PIN") { submit(sure: true) }
            Button("Cancel", role: .cancel) { pin = "" }
        } message: { Text("If this PIN is wrong too, SerikaCord resets your PIN backup after the last try. Your devices keep working, but you’ll need to set a new PIN in SerikaCord.") }
    }
    private func type(_ text: String) {
        guard !busy, Date() >= store.e2ee.waitUntil else { return }
        let before = pin.count
        pin = String(text.filter { "0123456789".contains($0) }.prefix(6))
        if pin.count == 6, before < 6 { submit() }
    }
    private func submit(sure: Bool = false) {
        guard !busy, pin.count == 6 else { return }
        // The last wrong one throws the backup away.
        if !sure, let left = store.e2ee.triesLeft, left <= 2 { ask = true; return }
        busy = true
        error = nil
        let tried = pin
        Task {
            error = await store.e2ee.unlock(tried)
            pin = ""
            busy = false
            if error == nil { store.say("Encrypted messages unlocked") }
        }
    }
}

/// Above the message field: that it's encrypted, and closing it again.
struct EncryptedLine: View {
    @Environment(Store.self) private var store
    @State private var ask = false
    var body: some View {
        HStack(spacing: 7) {
            Image(systemName: "lock.fill").font(.system(size: 11)).foregroundStyle(C.accentBright)
            Text("End-to-end encrypted").font(T.small).foregroundStyle(C.muted)
            Spacer()
            Button { ask = true } label: { Text("Lock").font(T.smallBold).foregroundStyle(C.accentBright).padding(.horizontal, 12).padding(.vertical, 6).contentShape(Rectangle()) }.accessibilityLabel("Lock encrypted messages")
        }
        .padding(.leading, 20).padding(.trailing, 10)
        .confirmationDialog("Lock encrypted messages?", isPresented: $ask, titleVisibility: .visible) { Button("Lock") { Task { await store.e2ee.lock(); store.say("Encrypted messages locked") } } } message: { Text("Toka forgets your encryption keys on this phone and removes it from your SerikaCord devices. You can unlock again with your PIN.") }
    }
}

/// Something about the keys that has to be looked at before anything is sent.
struct KeyWarning: View {
    let text: String, action: String, run: () -> Void
    init(text: String, action: String, run: @escaping () -> Void) { self.text = text; self.action = action; self.run = run }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(text).font(T.small).foregroundStyle(C.text).fixedSize(horizontal: false, vertical: true)
            Btn(action, look: .outline, action: run)
        }
        .padding(16).frame(maxWidth: .infinity, alignment: .leading).background(C.warn.opacity(0.12), in: RoundedRectangle(cornerRadius: 20, style: .continuous)).padding(.horizontal, 12).padding(.vertical, 6)
    }
}

/// A file from an encrypted message: pictures and videos open by themselves, the rest when it's asked for.
struct EncryptedFile: View {
    let file: Seal.File
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var at: URL?
    @State private var failed = false
    @State private var busy = false
    @State private var shape: CGFloat = 1.33
    private static let most = 60 * 1024 * 1024
    private var picture: Bool { file.type.hasPrefix("image/") && !file.type.contains("svg") }
    private var video: Bool { ["video/mp4", "video/quicktime"].contains(file.type) }

    var body: some View {
        if picture || video, file.size <= Self.most {
            if failed { Text("Couldn’t open \(file.name)").font(T.small).foregroundStyle(C.danger).padding(.horizontal, 6) } else {
                Group {
                    if let at, video { InlineVideo(url: at) { if $0.height > 0 { shape = min(max($0.width / $0.height, 0.6), 2) } } }
                    else if let at { Color.clear.overlay { RemoteImage(at, side: 300, onSize: { if $0.height > 0 { shape = min(max($0.width / $0.height, 0.6), 2) } }) }.contentShape(Rectangle()).onTapGesture { nav.viewer = Viewing(urls: [at.absoluteString], at: 0) }.accessibilityLabel(file.name).accessibilityAddTraits(.isButton) }
                    else { ProgressView().tint(C.accentBright).frame(maxWidth: .infinity, maxHeight: .infinity) }
                }
                .aspectRatio(shape, contentMode: .fit).frame(maxWidth: 260).background(C.raised).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                .task(id: file.id) { do { at = try await store.e2ee.file(file) } catch { if !error.isCancelled { failed = true } } }
            }
        } else if let at { ShareLink(item: at) { label("Tap to save or share", "square.and.arrow.up") }.buttonStyle(Press(scale: 0.98)) } else {
            Button {
                guard file.size <= Self.most else { return store.say("This file is too big for the app. Open it in SerikaCord.") }
                busy = true
                Task {
                    do { at = try await store.e2ee.file(file) } catch { store.say(error.friendly("Couldn’t open this file")) }
                    busy = false
                }
            } label: { label("Encrypted file · tap to open", "arrow.down") }
                .buttonStyle(Press(scale: 0.98)).disabled(busy)
        }
    }
    private func label(_ text: String, _ icon: String) -> some View {
        HStack(spacing: 12) {
            if busy { ProgressView().tint(C.accentBright) } else { Image(systemName: icon).font(.system(size: 16, weight: .semibold)).foregroundStyle(C.accentBright) }
            VStack(alignment: .leading, spacing: 1) { Text(file.name).font(T.body).foregroundStyle(C.text).lineLimit(1); Text(text).font(T.small).foregroundStyle(C.muted) }
        }
        .padding(.horizontal, 14).padding(.vertical, 10).background(C.raised, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}
