import PhotosUI
import SwiftUI
import UserNotifications

struct SignInView: View {
    @Environment(Store.self) private var store
    @State private var email = ""
    @State private var password = ""
    @State private var code = ""
    @State private var needsCode = false
    @State private var error: String?
    @State private var busy = false
    @State private var page: WebPage?
    @FocusState private var focus: Spot?
    private enum Spot { case email, password, code }
    private var ready: Bool { !email.trimmingCharacters(in: .whitespaces).isEmpty && !password.isEmpty && (!needsCode || code.count >= 6) }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                HStack { Image("Logo").resizable().frame(width: 58, height: 58); Spacer(); if store.guest { GlassButton(icon: "xmark", label: "Not now") { store.asking = false } } }
                Text("Say what’s on\nyour mind.").font(.custom("Space Grotesk", size: 38, relativeTo: .largeTitle).weight(.bold)).foregroundStyle(C.text).padding(.top, 26)
                Text("Sign in with your Serika account.").font(T.body).foregroundStyle(C.muted).padding(.top, 10).padding(.bottom, 30)
                if needsCode {
                    Text("Enter the code from your authenticator app.").font(T.body).foregroundStyle(C.text).padding(.bottom, 12)
                    field { TextField("", text: $code, prompt: prompt("6-digit code")).textContentType(.oneTimeCode).keyboardType(.asciiCapable).textInputAutocapitalization(.never).focused($focus, equals: .code) }
                        .onChange(of: code) { _, v in code = String(v.filter { $0.isLetter || $0.isNumber }.prefix(12)) }
                } else {
                    field { TextField("", text: $email, prompt: prompt("Email")).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled().submitLabel(.next).focused($focus, equals: .email).onSubmit { focus = .password } }
                    field { SecureField("", text: $password, prompt: prompt("Password")).textContentType(.password).submitLabel(.go).focused($focus, equals: .password).onSubmit(submit) }.padding(.top, 12)
                }
                if let error { Text(error).font(T.body).foregroundStyle(C.danger).padding(.top, 14) }
                Button { page = web("/terms") } label: { Text("By signing in you agree to Toka’s terms and privacy policy.").font(T.small).foregroundStyle(C.muted) }.padding(.top, 22).padding(.bottom, 14)
                Btn(needsCode ? "Verify" : "Sign in", tall: true, wide: true, busy: busy, action: submit).disabled(!ready)
                if needsCode { Btn("Back", look: .outline, tall: true, wide: true) { needsCode = false; code = ""; error = nil }.padding(.top, 12) } else {
                    Btn("Create a Serika account", look: .outline, tall: true, wide: true) { page = web("\(store.config.accounts)/register") }.padding(.top, 12)
                    Button("Look around first") { store.lookAround() }.font(T.name).foregroundStyle(C.text).frame(maxWidth: .infinity).padding(.top, 20)
                    Button("Forgot your password?") { page = web("\(store.config.accounts)/forgot-password") }.font(T.body).foregroundStyle(C.accentBright).frame(maxWidth: .infinity).padding(.top, 18)
                }
            }
            .frame(maxWidth: 460).padding(.horizontal, 26).padding(.vertical, 40).frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize).scrollDismissesKeyboard(.interactively).background(C.bg).sheet(item: $page) { Browser(url: $0.url).ignoresSafeArea() }
    }
    private func web(_ s: String) -> WebPage? { absolute(s).map { WebPage(url: $0) } }
    private func prompt(_ s: String) -> Text { Text(s).foregroundStyle(C.faint) }
    private func field(@ViewBuilder _ inside: () -> some View) -> some View { inside().font(T.body).foregroundStyle(C.text).padding(.horizontal, 16).frame(height: 54).background(C.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous)) }
    private func submit() {
        guard ready, !busy else { return }
        busy = true
        error = nil
        Task {
            do { try await store.signIn(email: email, password: password, code: code) } catch {
                if (error as? ApiError)?.code == "TWO_FACTOR_REQUIRED" { needsCode = true; focus = .code } else { self.error = error.friendly() }
            }
            busy = false
        }
    }
}

struct SettingsView: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Environment(\.scenePhase) private var phase
    @State private var push = false
    @State private var email: EmailPrefs?
    @State private var signOut = false
    @State private var opening = false
    @State private var choosing = false

    var body: some View {
        Page(title: "Settings") {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    if let me = store.me {
                        Button { nav.profile(me.username) } label: {
                            HStack(spacing: 14) { Avatar(me.avatar, me.name, 54); VStack(alignment: .leading) { Text(me.name).font(T.heading).foregroundStyle(C.text).lineLimit(1); Text("@\(me.username)").font(T.small).foregroundStyle(C.muted) }; Spacer(); Image(systemName: "chevron.right").foregroundStyle(C.faint) }
                                .padding(16).background(C.panel, in: Card())
                        }
                        .buttonStyle(Press(scale: 0.98))
                    } else { Btn("Sign in", tall: true, wide: true) { store.asking = true } }
                    if store.me?.isPremium == true { group("Serika+") { item("sparkles", "Serika+ is active", "No ads on Toka. Thank you for supporting Serika.") {} } }
                    if store.me != nil {
                        group("Push notifications") { toggle("bell", "Push notifications", push ? "On" : "Off", push) { on in Task { if on, await Push.start(ask: true) { push = true } else { openSystem() } } } }
                        if let e = email { emails(e) }
                        if let me = store.me { privacy(me) }
                        group("Account") {
                            item("bookmark", "Bookmarks") { nav.go(.bookmarks) }
                            item("lock.shield", "Password, passkeys and two-factor", "In Serika Accounts") { nav.web("\(store.config.accounts)/settings?tab=security") }
                            item("nosign", "Blocked and muted people") { nav.go(.peopleLists) }
                            item("trash", "Delete Toka profile", "Or your whole Serika account") { nav.go(.deleteProfile) }
                        }
                    }
                    group("About") {
                        item("questionmark.circle", "Help") { nav.web("/help") }
                        item("lock", "Privacy policy") { nav.web("/privacy") }
                        item("doc.text", "Terms of service") { nav.web("/terms") }
                        item("shield", "Child safety standards") { nav.web("/child-safety") }
                        item("envelope", "Contact", "support@serika.dev") { nav.web("mailto:support@serika.dev") }
                    }
                    if store.me != nil { group(nil) { item("rectangle.portrait.and.arrow.right", "Sign out", color: C.danger) { signOut = true } } }
                    Text("Toka \(Api.version)").font(T.small).foregroundStyle(C.faint).frame(maxWidth: .infinity)
                }
                .padding(16).padding(.bottom, 30)
            }
        }
        .task { if store.signedIn, let r: EmailPrefsBody = try? await store.api.get("/api/profile/email-settings") { email = r.emailNotifications } }
        .task(id: phase) { push = await Push.allowed() }
        .confirmationDialog("Sign out?", isPresented: $signOut, titleVisibility: .visible) { Button("Sign out", role: .destructive) { Task { await store.signOut() } } } message: { Text("You can sign back in with your Serika account any time.") }
    }
    private func privacy(_ me: Profile) -> some View {
        group("Privacy") {
            toggle("lock", "Private profile", "You approve who follows you, and only they see your posts. People who follow you now stay until you remove them.", me.isPrivate) { on in if on { store.attempt { try await store.privacy("isPrivate", true) { $0.isPrivate = true } } } else { opening = true } }
                .confirmationDialog("Make your profile public?", isPresented: $opening, titleVisibility: .visible) { Button("Make public") { store.attempt { try await store.privacy("isPrivate", false) { $0.isPrivate = false; $0.followRequests = 0 } } } } message: { Text("Everyone can see your posts and replies, also the ones from before. Everyone who asked to follow you is accepted.") }
            if me.isPrivate { item("person.badge.plus", "Follow requests", me.followRequests > 0 ? "\(me.followRequests) waiting" : "Nobody is waiting") { nav.go(.followRequests) } }
            item("bubble.left", "Who can reply", "\(audienceName(me.replyAudience ?? "everyone", me.isPrivate)). You can choose something else for each post.") { choosing = true }
                .confirmationDialog("Who can reply?", isPresented: $choosing, titleVisibility: .visible) { AudienceChoices(now: me.replyAudience ?? "everyone", isPrivate: me.isPrivate) { who in store.attempt { try await store.privacy("replyAudience", who) { $0.replyAudience = who } } } } message: { Text("For new posts. People you mention can always reply.") }
            toggle("heart", "Private likes", "Only you can open the Likes tab on your profile. People still see when you like their post.", me.likesPrivate) { on in store.attempt { try await store.privacy("likesPrivate", on) { $0.likesPrivate = on } } }
            toggle("person.2", "Private follower lists", "Only you can see who follows you and whom you follow. Others see how many.", me.followsPrivate) { on in store.attempt { try await store.privacy("followsPrivate", on) { $0.followsPrivate = on } } }
            toggle("magnifyingglass", "Let people discover you", "Toka can suggest you under Who to follow, and search engines can show your profile.", !me.unlisted) { on in store.attempt { try await store.privacy("unlisted", !on) { $0.unlisted = !on } } }
        }
    }
    private func openSystem() { if let url = URL(string: UIApplication.openNotificationSettingsURLString) { UIApplication.shared.open(url) } }

    private func emails(_ e: EmailPrefs) -> some View {
        group("Email notifications") {
            toggle("envelope", "Email me", nil, e.enabled) { save(\.enabled, $0) }
            if e.enabled {
                toggle("bubble.left", "Replies", nil, e.replies) { save(\.replies, $0) }
                toggle("at", "Mentions", nil, e.mentions) { save(\.mentions, $0) }
                toggle("person.badge.plus", "New followers", nil, e.follows) { save(\.follows, $0) }
                toggle("heart", "Likes", nil, e.likes) { save(\.likes, $0) }
                toggle("arrow.2.squarepath", "Reposts and quotes", nil, e.retweets) { save(\.retweets, $0) }
            }
        }
    }
    private func save(_ key: WritableKeyPath<EmailPrefs, Bool>, _ on: Bool) {
        guard let before = email else { return }
        var next = before
        next[keyPath: key] = on
        withAnimation { email = next }
        Task {
            do { try await store.api.call("PUT", "/api/profile/email-settings", ["emailNotifications": ["enabled": next.enabled, "mentions": next.mentions, "replies": next.replies, "follows": next.follows, "likes": next.likes, "retweets": next.retweets]]) } catch { email = before; store.say(error.friendly()) }
        }
    }

    private func group(_ title: String?, @ViewBuilder _ inside: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            if let title { Text(title).font(T.smallBold).foregroundStyle(C.muted).padding(.leading, 6) }
            VStack(spacing: 0) { inside() }.background(C.panel, in: Card()).clipShape(Card())
        }
    }
    private func line(_ icon: String, _ title: String, _ text: String?, _ color: Color) -> some View {
        HStack(spacing: 14) { Image(systemName: icon).font(.system(size: 18)).foregroundStyle(color == C.text ? C.muted : color).frame(width: 24); VStack(alignment: .leading, spacing: 1) { Text(title).font(T.body).foregroundStyle(color); if let text { Text(text).font(T.small).foregroundStyle(C.muted) } }; Spacer(minLength: 0) }.multilineTextAlignment(.leading)
    }
    private func item(_ icon: String, _ title: String, _ text: String? = nil, color: Color = C.text, _ run: @escaping () -> Void) -> some View {
        Button(action: run) { HStack { line(icon, title, text, color); if color == C.text { Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(C.faint) } }.padding(.horizontal, 16).padding(.vertical, 13).contentShape(Rectangle()) }.buttonStyle(Press(scale: 0.98))
    }
    private func toggle(_ icon: String, _ title: String, _ text: String?, _ on: Bool, _ change: @escaping (Bool) -> Void) -> some View {
        Toggle(isOn: Binding { on } set: { change($0) }) { line(icon, title, text, C.text) }.tint(C.accent).padding(.horizontal, 16).padding(.vertical, 9)
    }
}

/// Who the viewer blocked or muted. The lists are SerikaCord's, so changes count there too.
struct PeopleListsView: View {
    @Environment(Store.self) private var store
    @State private var data: Relationships?
    @State private var problem: String?
    var body: some View {
        Page(title: "Blocked and muted", subtitle: "Shared with SerikaCord") {
            ScrollView {
                if let data { VStack(alignment: .leading, spacing: 0) { list("block", "Blocked", data.blocked, "You haven’t blocked anyone."); list("mute", "Muted", data.muted, "You haven’t muted anyone.") }.padding(.bottom, 40) }
                else if let problem { Failed(message: problem) { Task { await load() } } } else { Spinner() }
            }
        }
        .task { await load() }
    }
    private func load() async {
        problem = nil
        do { data = try await store.api.get("/api/relationships") } catch { if !error.isCancelled { problem = error.friendly() } }
    }
    @ViewBuilder private func list(_ kind: String, _ title: String, _ people: [Related], _ none: String) -> some View {
        Text(title).font(T.heading).foregroundStyle(C.text).padding(.horizontal, 18).padding(.top, 16).padding(.bottom, 6)
        if people.isEmpty { Text(none).font(T.body).foregroundStyle(C.muted).padding(.horizontal, 18).padding(.vertical, 4) }
        ForEach(people) { r in
            HStack(spacing: 12) {
                Avatar(r.user?.avatar ?? r.avatar, r.name, 44)
                VStack(alignment: .leading) { Text(r.name).font(T.name).foregroundStyle(C.text).lineLimit(1); Text("@\(r.user?.username ?? r.cordUsername)").font(T.small).foregroundStyle(C.muted) }
                Spacer()
                Btn(kind == "block" ? "Unblock" : "Unmute", look: .outline) { undo(kind, r) }
            }
            .padding(.horizontal, 16).padding(.vertical, 9)
        }
    }
    private func undo(_ kind: String, _ r: Related) {
        guard let before = data else { return }
        withAnimation { if kind == "block" { data?.blocked.removeAll { $0.id == r.id } } else { data?.muted.removeAll { $0.id == r.id } } }
        Task {
            do {
                if let u = r.user { try await store.relate(u.username, kind, false) } else { try await store.api.call("DELETE", "/api/relationships/\(enc(r.cordId))/\(kind)"); store.say("\(kind == "block" ? "Unblocked" : "Unmuted") \(r.name)") }
            } catch { data = before; store.say(error.friendly()) }
        }
    }
}

struct EditProfileView: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var name = ""
    @State private var bio = ""
    @State private var avatar: String?
    @State private var banner: String?
    @State private var pickedAvatar: PhotosPickerItem?
    @State private var pickedBanner: PhotosPickerItem?
    @State private var uploading = false
    @State private var saving = false
    @State private var ready = false

    var body: some View {
        Page(title: "Edit profile") {
            Btn("Save", busy: saving, action: save).disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || uploading)
        } content: {
            ScrollView {
                VStack(alignment: .leading, spacing: 8) {
                    PhotosPicker(selection: $pickedBanner, matching: .images) { ZStack { bannerFill; if let banner { RemoteImage(absolute(banner), side: 900) }; camera(46) }.frame(maxWidth: .infinity).frame(height: 170).clipped() }.accessibilityLabel("Change banner")
                    PhotosPicker(selection: $pickedAvatar, matching: .images) { ZStack { Avatar(avatar, name, 88); camera(38) }.padding(4).background(C.bg, in: Circle()) }.accessibilityLabel("Change picture").padding(.leading, 16).padding(.top, -48)
                    Group {
                        Text("Name").font(T.small).foregroundStyle(C.muted)
                        field(TextField("", text: $name, prompt: Text("Your name").foregroundStyle(C.faint)))
                        Text("Bio  \(bio.unicodeScalars.count)/160").font(T.small).foregroundStyle(C.muted).padding(.top, 8)
                        field(TextField("", text: $bio, prompt: Text("Say something about yourself").foregroundStyle(C.faint), axis: .vertical).lineLimit(2...6))
                        Text("Your @username comes from your Serika account.").font(T.small).foregroundStyle(C.muted).padding(.top, 8)
                    }
                    .padding(.horizontal, 16)
                    if uploading { Spinner() }
                }
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .onAppear { if !ready, let me = store.me { name = me.name; bio = me.bio; avatar = me.avatar; banner = me.banner; ready = true } }
        .onChange(of: name) { name = String(name.prefix(50)) }
        .onChange(of: bio) { while bio.unicodeScalars.count > 160 { bio.removeLast() } }
        .onChange(of: pickedAvatar) { upload(pickedAvatar) { avatar = $0 } }.onChange(of: pickedBanner) { upload(pickedBanner) { banner = $0 } }
    }
    private func camera(_ size: CGFloat) -> some View { Image(systemName: "camera.fill").font(.system(size: size * 0.4)).foregroundStyle(.white).frame(width: size, height: size).background(.black.opacity(0.6), in: Circle()) }
    private func field(_ f: some View) -> some View { f.font(T.body).foregroundStyle(C.text).padding(16).background(C.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous)) }
    private func upload(_ item: PhotosPickerItem?, _ done: @escaping (String) -> Void) {
        guard let item else { return }
        uploading = true
        Task {
            do { if let file = try await Picked.load(item), let url = try await store.api.upload([file.upload]).first?.url { done(url) } } catch { store.say(error.friendly("Upload failed")) }
            uploading = false
        }
    }
    private func save() {
        guard let me = store.me else { return }
        saving = true
        let n = name.trimmingCharacters(in: .whitespacesAndNewlines), b = bio.trimmingCharacters(in: .whitespacesAndNewlines)
        var changes: [String: Any?] = [:]
        if n != me.name { changes["name"] = n }
        if b != me.bio { changes["bio"] = b }
        if avatar != me.avatar { changes["avatar"] = avatar }
        if banner != me.banner { changes["banner"] = banner }
        Task {
            do {
                if !changes.isEmpty { try await store.api.call("PATCH", "/api/profile/update", changes) }
                var p = me
                p.name = n; p.bio = b; p.avatar = avatar; p.banner = banner
                store.updateMe(p)
                nav.back()
            } catch { store.say(error.friendly("Could not save your profile")) }
            saving = false
        }
    }
}

struct DeleteProfileView: View {
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @State private var typed = ""
    @State private var busy = false
    var body: some View {
        let me = store.me?.username ?? ""
        let same = typed.trimmingCharacters(in: .whitespaces).lowercased().replacingOccurrences(of: "@", with: "") == me.lowercased() && !me.isEmpty
        Page(title: "Delete profile") {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Delete your Toka profile").font(T.big).foregroundStyle(C.text)
                    Text("Your profile, posts, replies, pictures, likes, bookmarks and followers are erased at once. This can’t be undone.").font(T.body).foregroundStyle(C.text)
                    Text("Your Serika account and your other Serika apps stay. Reports you sent, and moderation decisions, are kept for up to two years to keep Toka safe.").font(T.body).foregroundStyle(C.muted)
                    Text("Type @\(me) to confirm").font(T.name).foregroundStyle(C.text).padding(.top, 10)
                    TextField("", text: $typed, prompt: Text("@\(me)").foregroundStyle(C.faint)).font(T.body).foregroundStyle(C.text).autocorrectionDisabled().textInputAutocapitalization(.never).padding(16).background(C.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                    Btn("Delete everything", look: .danger, tall: true, wide: true, busy: busy) {
                        busy = true
                        store.attempt { defer { busy = false }; try await store.deleteProfile(typed.trimmingCharacters(in: .whitespaces)); store.say("Your Toka profile is deleted") }
                    }
                    .disabled(!same)
                    Hairline().padding(.vertical, 10)
                    Text("Delete your whole Serika account").font(T.heading).foregroundStyle(C.text)
                    Text("That removes you from every Serika app. Delete your Toka profile first, so your posts go with it.").font(T.body).foregroundStyle(C.muted)
                    Btn("Continue in Serika Accounts", look: .outline, tall: true, wide: true) { nav.web("\(store.config.accounts)/settings?tab=privacy") }
                }
                .padding(20)
            }
            .scrollDismissesKeyboard(.interactively)
        }
    }
}
