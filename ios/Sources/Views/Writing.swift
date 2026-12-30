import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

// MARK: - The text field

/// What's being written, with SerikaCord's emojis as pictures between the letters.
@MainActor @Observable
final class Writing {
    /// As it's sent: emojis as SerikaCord's tokens.
    fileprivate(set) var text = ""
    /// The name being typed after an @, for suggestions.
    fileprivate(set) var typing: String?
    fileprivate(set) var focused = false
    @ObservationIgnored fileprivate weak var view: UITextView?
    @ObservationIgnored fileprivate var start: (text: String, emojis: [CustomEmoji])?

    init(_ text: String = "", emojis: [CustomEmoji] = []) { self.text = text; start = (text, emojis) }

    /// Puts an emoji where the cursor is.
    func insert(_ emoji: CustomEmoji) {
        guard let view else { return }
        let at = view.selectedRange
        view.textStorage.replaceCharacters(in: at, with: EmojiTextView.picture(emoji, view))
        view.selectedRange = NSRange(location: at.location + 1, length: 0)
        view.delegate?.textViewDidChange?(view)
    }
    /// Finishes the @name that's being typed.
    func mention(_ username: String) {
        guard let view, let name = typing else { return }
        let end = view.selectedRange.location, length = (name as NSString).length + 1
        guard end >= length else { return }
        let word = "@\(username) "
        view.textStorage.replaceCharacters(in: NSRange(location: end - length, length: length), with: NSAttributedString(string: word, attributes: view.typingAttributes))
        view.selectedRange = NSRange(location: end - length + (word as NSString).length, length: 0)
        view.delegate?.textViewDidChange?(view)
    }
    func clear() {
        text = ""
        start = nil
        guard let view else { return }
        view.text = ""
        view.delegate?.textViewDidChange?(view)
    }
    func focus() { view?.becomeFirstResponder() }
}

/// An emoji of SerikaCord in a text that's being written.
private final class EmojiPicture: NSTextAttachment {
    let emoji: CustomEmoji
    init(_ emoji: CustomEmoji, height: CGFloat) {
        self.emoji = emoji
        super.init(data: nil, ofType: nil)
        bounds = CGRect(x: 0, y: -height * 0.24, width: height, height: height)
        image = UIImage()
    }
    required init?(coder: NSCoder) { nil }
}

struct EmojiTextView: UIViewRepresentable {
    let writing: Writing
    let names: EmojiNames
    var size: CGFloat = 15
    var maxHeight: CGFloat = .infinity
    var onChange: () -> Void = {}

    static func font(_ size: CGFloat) -> UIFont { UIFontMetrics(forTextStyle: .body).scaledFont(for: UIFont(name: "Inter", size: size) ?? .systemFont(ofSize: size)) }
    private var attributes: [NSAttributedString.Key: Any] { [.font: Self.font(size), .foregroundColor: UIColor(C.text)] }

    fileprivate static func picture(_ emoji: CustomEmoji, _ view: UITextView) -> NSAttributedString {
        let high = (view.font?.pointSize ?? 15) * 1.4, a = EmojiPicture(emoji, height: high)
        let s = NSMutableAttributedString(attachment: a)
        s.addAttributes(view.typingAttributes, range: NSRange(location: 0, length: s.length))
        if let url = URL(string: emoji.url) {
            Task { @MainActor [weak view] in
                guard let p = await ImageStore.shared.load(url, side: high * 3) else { return }
                a.image = p.still
                guard let view else { return }
                view.layoutManager.invalidateDisplay(forCharacterRange: NSRange(location: 0, length: view.textStorage.length))
                view.setNeedsDisplay()
            }
        }
        return s
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }
    func makeUIView(context: Context) -> UITextView {
        // TextKit 1, which redraws one letter's picture without laying everything out again.
        let v = UITextView(usingTextLayoutManager: false)
        v.backgroundColor = .clear
        v.textContainerInset = .zero
        v.textContainer.lineFragmentPadding = 0
        v.tintColor = UIColor(C.accentBright)
        v.keyboardAppearance = .dark
        v.font = Self.font(size)
        v.typingAttributes = attributes
        v.delegate = context.coordinator
        v.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        fill(v, context.coordinator)
        return v
    }
    func updateUIView(_ v: UITextView, context: Context) {
        context.coordinator.parent = self
        // Another text to write, such as a post that's being edited.
        if writing.view !== v { fill(v, context.coordinator) }
    }
    private func fill(_ v: UITextView, _ coordinator: Coordinator) {
        writing.view = v
        guard let s = writing.start, !s.text.isEmpty else { return }
        v.attributedText = shown(s.text, s.emojis, v)
        v.selectedRange = NSRange(location: v.textStorage.length, length: 0)
        coordinator.colour(v)
        coordinator.read(v)
    }
    func sizeThatFits(_ proposal: ProposedViewSize, uiView v: UITextView, context: Context) -> CGSize? {
        guard let width = proposal.width, width.isFinite else { return nil }
        let high = v.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        v.isScrollEnabled = high > maxHeight
        return CGSize(width: width, height: min(max(high, Self.font(size).lineHeight), maxHeight))
    }

    /// Something that was sent, back as a draft.
    private func shown(_ text: String, _ own: [CustomEmoji], _ v: UITextView) -> NSAttributedString {
        let out = NSMutableAttributedString()
        var last = text.startIndex
        for m in emojiToken.matches(in: text) {
            out.append(NSAttributedString(string: String(text[last..<m.range.lowerBound]), attributes: attributes))
            if let e = own.first(where: { $0.id == m[2] }) { out.append(Self.picture(e, v)) } else { out.append(NSAttributedString(string: ":\(m[1] ?? ""):", attributes: attributes)) }
            last = m.range.upperBound
        }
        out.append(NSAttributedString(string: String(text[last...]), attributes: attributes))
        return out
    }

    @MainActor final class Coordinator: NSObject, UITextViewDelegate {
        var parent: EmojiTextView
        init(_ p: EmojiTextView) { parent = p }

        func textViewDidChange(_ v: UITextView) {
            // Not in the middle of a letter that's still being made (Japanese, for one).
            if v.markedTextRange == nil { emojis(v); colour(v) }
            read(v)
            parent.onChange()
        }
        func textViewDidChangeSelection(_ v: UITextView) { suggest(v) }
        func textViewDidBeginEditing(_ v: UITextView) { parent.writing.focused = true }
        func textViewDidEndEditing(_ v: UITextView) { parent.writing.focused = false }

        /// `:name:` becomes the emoji as soon as it's whole.
        private func emojis(_ v: UITextView) {
            let found = parent.names.find(in: v.textStorage.string)
            guard !found.isEmpty else { return }
            let text = v.textStorage.string
            var cursor = v.selectedRange.location
            for (range, emoji) in found.reversed() {
                let r = NSRange(range, in: text)
                v.textStorage.replaceCharacters(in: r, with: EmojiTextView.picture(emoji, v))
                if cursor >= r.location + r.length { cursor -= r.length - 1 }
            }
            v.selectedRange = NSRange(location: cursor, length: 0)
        }
        func colour(_ v: UITextView) {
            let all = NSRange(location: 0, length: v.textStorage.length), text = v.textStorage.string
            v.textStorage.beginEditing()
            v.textStorage.addAttributes(parent.attributes, range: all)
            for m in draftLinks.matches(in: text) { v.textStorage.addAttribute(.foregroundColor, value: UIColor(C.accentBright), range: NSRange(m.range, in: text)) }
            v.textStorage.endEditing()
            v.typingAttributes = parent.attributes
        }
        func read(_ v: UITextView) {
            var out = ""
            v.textStorage.enumerateAttribute(.attachment, in: NSRange(location: 0, length: v.textStorage.length)) { a, r, _ in
                if let e = a as? EmojiPicture { out += e.emoji.token } else { out += (v.textStorage.string as NSString).substring(with: r) }
            }
            let writing = parent.writing
            // Not while SwiftUI is in the middle of drawing.
            if writing.text != out { DispatchQueue.main.async { writing.text = out } }
            suggest(v)
        }
        private func suggest(_ v: UITextView) {
            let at = v.selectedRange, name = at.length == 0 ? mentionAt((v.textStorage.string as NSString).substring(to: at.location)) : nil
            let writing = parent.writing
            if writing.typing != name { DispatchQueue.main.async { writing.typing = name } }
        }
    }
}

/// People to mention, while an @name is being typed. Goes right above the keyboard.
struct MentionBar: View {
    let writing: Writing
    @Environment(Store.self) private var store
    @State private var people: [SearchUser] = []
    var body: some View {
        let name = writing.typing
        ZStack {
            if name != nil, !people.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(people) { p in
                            Button { Haptic.tap(); writing.mention(p.username) } label: {
                                HStack(spacing: 9) {
                                    Avatar(p.avatar, p.name, 32)
                                    VStack(alignment: .leading, spacing: 0) { Text(p.name).font(T.name).foregroundStyle(C.text); Text("@\(p.username)").font(T.small).foregroundStyle(C.muted) }.lineLimit(1).frame(maxWidth: 150, alignment: .leading).fixedSize(horizontal: true, vertical: false)
                                }
                                .padding(.leading, 8).padding(.trailing, 14).padding(.vertical, 7).background(C.raised, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                            }
                            .buttonStyle(Press()).accessibilityLabel("Mention \(p.name)")
                        }
                    }
                    .padding(.horizontal, 14)
                }
                .padding(.top, 6).transition(.opacity.combined(with: .move(edge: .bottom)))
            }
        }
        .animation(Move.page, value: people.map(\.id)).animation(Move.page, value: name == nil)
        .task(id: name) {
            guard let name else { return }
            // What's known narrows down at once; the answer replaces it.
            people = people.filter { $0.username.lowercased().hasPrefix(name.lowercased()) }
            try? await Task.sleep(for: .milliseconds(120))
            if !Task.isCancelled, let r: SearchResponse = try? await store.api.get("/api/search?type=users&q=\(enc("@" + name))") { people = rankMentions(r.users, typed: name) }
        }
    }
}

// MARK: - Pictures from the phone

/// A picture or video someone picked, ready to be sent.
struct Picked: Identifiable {
    let id = UUID()
    let upload: Api.Upload
    let preview: UIImage?

    /// Toka takes JPEG, PNG, GIF, WebP and MP4; anything else (HEIC, MOV) is made into one of those.
    static func load(_ item: PhotosPickerItem) async throws -> Picked? {
        if item.supportedContentTypes.contains(where: { $0.conforms(to: .movie) }) {
            guard let movie = try await item.loadTransferable(type: Movie.self) else { return nil }
            defer { try? FileManager.default.removeItem(at: movie.url) }
            let asset = AVURLAsset(url: movie.url), out = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).mp4")
            defer { try? FileManager.default.removeItem(at: out) }
            guard let export = AVAssetExportSession(asset: asset, presetName: AVAssetExportPreset1280x720) else { return nil }
            export.outputURL = out
            export.outputFileType = .mp4
            export.shouldOptimizeForNetworkUse = true
            export.fileLengthLimit = Int64(Api.maxVideo) - 500_000
            await export.export()
            guard export.status == .completed, let data = try? Data(contentsOf: out, options: .alwaysMapped) else { throw ApiError(status: 0, message: "That video can’t be used.") }
            if data.count > Api.maxVideo { throw ApiError(status: 413, message: "Videos can be 100 MB at most.") }
            let g = AVAssetImageGenerator(asset: asset)
            g.appliesPreferredTrackTransform = true
            g.maximumSize = CGSize(width: 600, height: 600)
            return Picked(upload: .init(data: data, type: "video/mp4", name: "video.mp4"), preview: (try? await g.image(at: .zero)).map { UIImage(cgImage: $0.image) })
        }
        guard let data = try await item.loadTransferable(type: Data.self) else { return nil }
        let type = item.supportedContentTypes.first
        if let type, type == .gif || type == .webP, data.count <= 5_000_000 { return Picked(upload: .init(data: data, type: type == .gif ? "image/gif" : "image/webp", name: type == .gif ? "picture.gif" : "picture.webp"), preview: UIImage(data: data)) }
        // Drawn again at a sensible size, which also leaves out where it was taken.
        guard let source = CGImageSourceCreateWithData(data as CFData, nil), let small = CGImageSourceCreateThumbnailAtIndex(source, 0, [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: 2560] as CFDictionary) else { throw ApiError(status: 0, message: "That picture can’t be used.") }
        let image = UIImage(cgImage: small)
        for quality in [0.88, 0.75, 0.55] { if let jpeg = image.jpegData(compressionQuality: quality), jpeg.count <= 5_000_000 { return Picked(upload: .init(data: jpeg, type: "image/jpeg", name: "picture.jpg"), preview: image) } }
        throw ApiError(status: 413, message: "Pictures can be 5 MB at most.")
    }
    private struct Movie: Transferable {
        let url: URL
        static var transferRepresentation: some TransferRepresentation {
            FileRepresentation(importedContentType: .movie) { got in
                let to = FileManager.default.temporaryDirectory.appending(path: "\(UUID().uuidString).\(got.file.pathExtension)")
                try FileManager.default.copyItem(at: got.file, to: to)
                return Movie(url: to)
            }
        }
    }
}

// MARK: - Compose

/// Write a post, a reply or a quote, or edit one.
struct ComposeView: View {
    let draft: Draft
    @Environment(Store.self) private var store
    @Environment(Nav.self) private var nav
    @Environment(\.dismiss) private var dismiss
    @State private var writing = Writing()
    @State private var files: [Picked] = []
    @State private var picked: [PhotosPickerItem] = []
    @State private var gif: Gif?
    @State private var poll: [String] = []
    @State private var pollHours = 24
    @State private var sensitive = false
    /// Who can reply to this one; what they always want until they choose.
    @State private var chosen: String?
    @State private var choosing = false
    private var audience: String { chosen ?? store.me?.replyAudience ?? "everyone" }
    @State private var busy = false
    /// How much of what's attached is up, once that takes a while.
    @State private var uploaded: Double?
    @State private var loading = false
    @State private var error: String?
    @State private var sheet: Sheet?
    @State private var discard = false
    /// Something private of theirs is in it: what, and the media that is up already.
    @State private var asking: (why: String, ids: [String])?
    @State private var original = ""
    /// Linked GIFs and pictures of a post that's edited: they show as themselves, not as their address.
    @State private var links: [String] = []
    private enum Sheet: String, Identifiable { case gif, emoji; var id: String { rawValue } }

    private var target: Post? { (draft.replyTo ?? draft.quote).flatMap(store.post) }
    private var editing: Post? { draft.edit.flatMap(store.post) }
    private var content: String { Self.joined(store.emojiNames.toTokens(writing.text.trimmingCharacters(in: .whitespacesAndNewlines)), links) }
    private static func joined(_ text: String, _ links: [String]) -> String { ([text] + links).filter { !$0.isEmpty }.joined(separator: " ") }
    private var media: Bool { !files.isEmpty || gif != nil }
    private var left: Int { maxPost - visibleLength(content) }
    private var ready: Bool {
        let keeps = editing.map { !$0.mediaFiles.isEmpty || $0.gifUrl != nil } ?? false
        let pollReady = poll.isEmpty || (poll.filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.count >= 2 && !content.isEmpty)
        return !busy && !loading && left >= 0 && (!content.isEmpty || media || keeps) && pollReady && (editing == nil || content != original)
    }
    private var dirty: Bool { content != original || media || poll.contains { !$0.isEmpty } }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                GlassButton(icon: "xmark", label: "Close") { if dirty, !busy { discard = true } else { dismiss() } }
                    .confirmationDialog("Discard this?", isPresented: $discard, titleVisibility: .visible) { Button("Discard", role: .destructive) { dismiss() } } message: { Text("It hasn’t been sent.") }
                    .alert("Are you sure you wish to post this?", isPresented: Binding { asking != nil } set: { if !$0 { asking = nil } }, presenting: asking) { a in
                        Button("Post anyway", role: .destructive) { send(confirmed: a.ids) }
                        Button("Cancel", role: .cancel) {}
                    } message: { Text($0.why) }
                Spacer()
                Btn(editing != nil ? "Save" : uploaded.map { "\(Int($0 * 100))%" } ?? (draft.replyTo != nil ? "Reply" : "Post"), busy: busy && uploaded == nil) { send() }.disabled(!ready)
            }
            .padding(.horizontal, 14).padding(.vertical, 8)
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if draft.replyTo != nil, let target {
                        HStack(alignment: .top, spacing: 12) {
                            Avatar(target.user.avatar, target.user.name)
                            VStack(alignment: .leading, spacing: 2) { Text("\(target.user.name)  @\(target.user.username)").font(T.name).foregroundStyle(C.text).lineLimit(1); RichText(target.content, emojis: target.customEmojis, color: C.muted).lineLimit(4) }
                        }
                    }
                    HStack(alignment: .top, spacing: 12) {
                        Avatar(store.me?.avatar, store.me?.name ?? "")
                        VStack(alignment: .leading, spacing: 14) {
                            EmojiTextView(writing: writing, names: store.emojiNames, size: 18)
                                .overlay(alignment: .topLeading) { if writing.text.isEmpty { Text(draft.replyTo != nil ? "Post your reply" : draft.quote != nil ? "Add a comment" : "What’s happening?").font(T.large).foregroundStyle(C.faint).allowsHitTesting(false) } }
                            if !files.isEmpty || loading {
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 10) {
                                        ForEach(files) { f in
                                            Color.clear.overlay { if let p = f.preview { Image(uiImage: p).resizable().scaledToFill() } }.frame(width: 150, height: 180).background(C.raised).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                                                .overlay(alignment: .topTrailing) { remove { withAnimation { files.removeAll { $0.id == f.id } } } }
                                        }
                                        if loading { ProgressView().tint(C.accentBright).frame(width: 150, height: 180).background(C.raised, in: RoundedRectangle(cornerRadius: 16)) }
                                    }
                                }
                            }
                            if let gif { GifMotion(url: gif.url).aspectRatio(gif.shape, contentMode: .fit).frame(maxHeight: 380).clipShape(Card()).overlay(alignment: .topTrailing) { remove { withAnimation { self.gif = nil } } } }
                            if let e = editing { attached(e) }
                            if !poll.isEmpty { pollEditor }
                            if draft.quote != nil, let target { QuoteCard(post: target, opens: false) }
                            if let error { Text(error).font(T.body).foregroundStyle(C.danger) }
                        }
                        .padding(.top, 8)
                    }
                }
                .padding(.horizontal, 16).padding(.bottom, 24).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle()).onTapGesture { writing.focus() }
            }
            .scrollDismissesKeyboard(.interactively)
            MentionBar(writing: writing)
            if draft.replyTo == nil, editing == nil {
                Button { choosing = true } label: { Label("\(audienceName(audience, store.me?.isPrivate == true)) can reply", systemImage: "bubble.left").font(T.smallBold).foregroundStyle(C.accentBright).padding(.horizontal, 18).padding(.vertical, 8).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle()) }
                    .confirmationDialog("Who can reply?", isPresented: $choosing, titleVisibility: .visible) { AudienceChoices(now: audience, isPrivate: store.me?.isPrivate == true) { chosen = $0 } } message: { Text("People you mention in the post can always reply.") }
            }
            tools
        }
        .background(C.bg).interactiveDismissDisabled(dirty)
        .onAppear {
            if let e = editing {
                let linked = e.mediaFiles.isEmpty && e.gifUrl == nil ? linkedImages(e.content) : [], text = withoutLinks(e.content, linked)
                writing = Writing(text, emojis: e.customEmojis)
                links = linked
                original = Self.joined(text.trimmingCharacters(in: .whitespacesAndNewlines), linked)
            } else if !draft.text.isEmpty { writing = Writing(draft.text); original = draft.text.trimmingCharacters(in: .whitespaces) }
        }
        .task {
            try? await Task.sleep(for: .milliseconds(350))
            writing.focus()
            await store.loadEmojis()
            if store.gifs["trending"] == nil { _ = try? await store.loadGifs("trending") }
        }
        .onChange(of: picked) { take() }
        .sheet(item: $sheet, onDismiss: writing.focus) { s in
            Group { if s == .gif { GifSheet { gif = $0; files = []; poll = [] } } else { EmojiSheet { writing.insert($0) } } }.environment(store)
        }
    }

    private func remove(_ run: @escaping () -> Void) -> some View { Button(action: run) { Image(systemName: "xmark").font(.system(size: 13, weight: .bold)).foregroundStyle(.white).frame(width: 30, height: 30).background(.black.opacity(0.7), in: Circle()).padding(8) }.accessibilityLabel("Remove") }

    /// What's in the post besides its text, while it's edited. Follows what's typed; linked pictures can be taken out.
    @ViewBuilder private func attached(_ p: Post) -> some View {
        let text = content, bare = p.mediaFiles.isEmpty && p.gifUrl == nil, linked = bare ? linkedImages(text) : []
        Group {
            if !p.mediaFiles.isEmpty { MediaGrid(items: p.mediaFiles) }
            if let gif = p.gifUrl { GifView(url: gif) }
            if bare, linked.isEmpty, let video = findVideo(text) { VideoCard(video: video) }
        }
        // The big viewer would open behind this sheet.
        .allowsHitTesting(false)
        ForEach(linked, id: \.self) { url in
            GifView(url: url, badge: url.lowercased().contains(".gif")).allowsHitTesting(false).overlay(alignment: .topTrailing) {
                remove {
                    withAnimation { links.removeAll { $0 == url } }
                    let left = withoutLinks(writing.text, [url])
                    if left != writing.text.trimmingCharacters(in: .whitespacesAndNewlines) { writing = Writing(left, emojis: p.customEmojis) }
                }
            }
        }
        if let quote = p.quotedTweet?.value { QuoteCard(post: quote, opens: false) }
    }

    private var tools: some View {
        HStack(spacing: 2) {
            if editing == nil {
                PhotosPicker(selection: $picked, maxSelectionCount: 4 - min(files.count, 3), matching: .any(of: [.images, .videos])) { Image(systemName: "photo").font(.system(size: 20)).foregroundStyle(files.count < 4 && poll.isEmpty ? C.accentBright : C.faint).frame(width: 44, height: 44) }.disabled(files.count >= 4 || !poll.isEmpty).accessibilityLabel("Add pictures or a video")
                Button { sheet = .gif } label: { let on = files.isEmpty && poll.isEmpty; Text("GIF").font(T.tiny).foregroundStyle(on ? C.accentBright : C.faint).padding(.horizontal, 4).padding(.vertical, 1).overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(on ? C.accentBright : C.faint, lineWidth: 1.6) }.frame(width: 44, height: 44) }.disabled(!files.isEmpty || !poll.isEmpty)
                if draft.replyTo == nil, draft.quote == nil { IconButton(icon: "chart.bar.xaxis", label: "Add a poll", tint: C.accentBright) { withAnimation { poll = poll.isEmpty ? ["", ""] : [] } }.disabled(media) }
            }
            IconButton(icon: "face.smiling", label: "SerikaCord emojis", tint: C.accentBright) { sheet = .emoji }
            if media { IconButton(icon: sensitive ? "exclamationmark.triangle.fill" : "exclamationmark.triangle", label: "Mark as sensitive (18+)", tint: sensitive ? C.warn : C.muted) { sensitive.toggle(); store.say(sensitive ? "Marked as sensitive (18+)" : "Not marked as sensitive") }.accessibilityAddTraits(sensitive ? .isSelected : []) }
            Spacer()
            if !writing.text.isEmpty {
                let tone = left < 0 ? C.danger : left <= 20 ? C.warn : C.accent
                HStack(spacing: 8) {
                    if left <= 20 { Text("\(left)").font(T.small).foregroundStyle(tone).monospacedDigit() }
                    Circle().stroke(C.lineStrong, lineWidth: 2.5).overlay { Circle().trim(from: 0, to: min(max(1 - Double(left) / Double(maxPost), 0), 1)).stroke(tone, style: .init(lineWidth: 2.5, lineCap: .round)).rotationEffect(.degrees(-90)) }.frame(width: 22, height: 22)
                }
                .padding(.trailing, 12).accessibilityElement().accessibilityLabel("\(left) characters left")
            }
        }
        .padding(.horizontal, 6).padding(.vertical, 4)
    }

    private var pollEditor: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(poll.indices, id: \.self) { i in
                HStack {
                    TextField("", text: Binding { poll.indices.contains(i) ? poll[i] : "" } set: { if poll.indices.contains(i) { poll[i] = String($0.prefix(25)) } }, prompt: Text("Choice \(i + 1)").foregroundStyle(C.faint)).font(T.body).foregroundStyle(C.text)
                    if i >= 2 { Button { withAnimation { _ = poll.remove(at: i) } } label: { Image(systemName: "xmark").foregroundStyle(C.muted) }.accessibilityLabel("Remove choice") }
                }
                .padding(.horizontal, 16).frame(height: 50).background(C.field, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
            HStack(spacing: 6) {
                if poll.count < 4 { Button("+ Add choice") { withAnimation { poll.append("") } }.font(T.button).foregroundStyle(C.accentBright) }
                Spacer()
                ForEach([(1, "1h"), (24, "1d"), (72, "3d"), (168, "7d")], id: \.0) { h, label in Button(label) { pollHours = h }.font(T.button).foregroundStyle(h == pollHours ? C.accentBright : C.muted).padding(.horizontal, 10).padding(.vertical, 6).background(h == pollHours ? C.accentSoft : .clear, in: Capsule()) }
            }
            Text("Your post is the question.").font(T.small).foregroundStyle(C.muted)
        }
    }

    private func take() {
        guard !picked.isEmpty else { return }
        let items = picked
        picked = []
        loading = true
        gif = nil
        Task {
            for item in items.prefix(4 - files.count) { do { if let f = try await Picked.load(item) { withAnimation { files.append(f) } } } catch { store.say(error.friendly("That file can’t be used")) } }
            loading = false
        }
    }

    private struct Created: Decodable { var tweet: Post?; var reply: Post?; var post: Post? }
    /// `confirmed`: they were asked and want to post it; the media that went up before that.
    private func send(confirmed: [String]? = nil) {
        guard ready else { return }
        busy = true
        error = nil
        let text = content
        Task {
            var ids = confirmed ?? []
            do {
                if let e = editing {
                    let r: Created = try await store.api.send("PUT", "\(e.api)/edit", ["content": text, "askPrivate": true, "confirmed": confirmed != nil])
                    if let p = r.post { store.put([p]) }
                    store.say("Post updated")
                } else {
                    if confirmed == nil { ids = try await store.api.upload(files.map(\.upload)) { uploaded = files.reduce(0) { $0 + $1.upload.data.count } > 10_000_000 && $0 < 1 ? $0 : nil }.map(\.id) }
                    let path = draft.replyTo.map { "\(target?.api ?? "/api/tweets/\($0)")/replies" } ?? draft.quote.map { "/api/tweets/\($0)/quote" } ?? "/api/tweets"
                    var fields: [String: Any?] = ["content": text, "relatedMedia": ids, "gifUrl": gif?.url, "sensitive": media && sensitive, "askPrivate": true, "confirmed": confirmed != nil]
                    if draft.replyTo == nil { fields["replyAudience"] = audience }
                    if !poll.isEmpty { fields["poll"] = ["options": poll.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }, "durationMinutes": pollHours * 60] as [String: Any] }
                    let r: Created = try await store.api.send("POST", path, fields)
                    if let p = r.reply ?? r.tweet { store.created(p) }
                    store.say(draft.replyTo != nil ? "Reply sent" : "Posted")
                }
                dismiss()
            } catch {
                if (error as? ApiError)?.code == "PRIVATE_INFO" { asking = (error.friendly(), ids) } else { self.error = error.friendly("Could not post. Try again.") }
                busy = false
                uploaded = nil
            }
        }
    }
}

// MARK: - Pickers

/// Serika GIFs, all moving. Trending is there the moment it opens; searches keep what's on screen until the new ones are in.
struct GifSheet: View {
    let pick: (Gif) -> Void
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var mine = false
    @State private var list: Store.GifsSeen?
    @State private var shown = ""
    @State private var problem: String?
    @State private var more = false
    @State private var tries = 0
    @State private var stars = Set<String>()
    private static let moods = ["Happy", "Love", "Funny", "Dance", "Crying", "Angry", "Shocked", "Blush", "Smile", "Cute", "Cat", "Meme", "Yes", "Hug", "Wave", "Sad"]
    private var word: String { query.trimmingCharacters(in: .whitespaces) }
    private var key: String { word.isEmpty ? mine ? "favorites" : "trending" : "q:\(word.lowercased())" }

    var body: some View {
        VStack(spacing: 0) {
            SearchField(text: $query, prompt: "Search Serika GIFs").padding(.horizontal, 14).padding(.top, 22)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 7) {
                    chip("Trending", "chart.line.uptrend.xyaxis", key == "trending") { query = ""; mine = false }
                    chip("Starred", "star.fill", key == "favorites") { query = ""; mine = true }
                    ForEach(Self.moods, id: \.self) { m in chip(m, nil, word.lowercased() == m.lowercased()) { query = word.lowercased() == m.lowercased() ? "" : m } }
                }
                .padding(.horizontal, 14).padding(.vertical, 10)
            }
            ScrollView {
                if let problem { Failed(message: problem) { tries += 1 } }
                else if let list {
                    if list.gifs.isEmpty, shown == key { Empty(icon: mine && word.isEmpty ? "star" : "magnifyingglass", title: mine && word.isEmpty ? "No starred GIFs yet" : "No GIFs found", text: mine && word.isEmpty ? "Press and hold a GIF to keep it here and in SerikaCord." : "Try another word.") }
                    // Two columns, each GIF in the shorter one.
                    let sides = split(list.gifs)
                    HStack(alignment: .top, spacing: 7) { ForEach(0..<2, id: \.self) { s in LazyVStack(spacing: 7) { ForEach(sides[s]) { cell($0, last: $0.id == list.gifs.last?.id) } } } }.padding(.horizontal, 10).padding(.bottom, 20).opacity(shown == key ? 1 : 0.45)
                } else { Spinner() }
            }
            .scrollDismissesKeyboard(.immediately)
        }
        .presentationDetents([.large]).presentationDragIndicator(.visible).modifier(SheetLook())
        .task(id: "\(key)#\(tries)") {
            problem = nil
            let known = store.gifs[key]
            if let known { list = known; shown = key; if key != "favorites", Date().timeIntervalSince(known.at) < 300 { return } } else if !word.isEmpty { try? await Task.sleep(for: .milliseconds(200)) }
            if Task.isCancelled { return }
            do { list = try await store.loadGifs(key); shown = key } catch { if known == nil, !error.isCancelled { problem = error.friendly() } }
        }
        .task { if let f = try? await store.loadGifs("favorites") { stars = Set(f.gifs.map(\.id)) } }
    }
    private func split(_ all: [Gif]) -> [[Gif]] {
        var out: [[Gif]] = [[], []], high = [0.0, 0.0]
        for g in all { let s = high[0] <= high[1] ? 0 : 1; out[s].append(g); high[s] += 1 / g.shape }
        return out
    }
    private func cell(_ g: Gif, last: Bool) -> some View {
        GifMotion(url: g.url, side: 260).aspectRatio(g.shape, contentMode: .fit).background(C.raised).clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(alignment: .topTrailing) { if stars.contains(g.id) { Image(systemName: "star.fill").font(.system(size: 11)).foregroundStyle(Color(0xFCD34D)).padding(6).background(.black.opacity(0.6), in: Circle()).padding(8) } }
            .contentShape(Rectangle()).onTapGesture { pick(g); dismiss() }.onLongPressGesture { star(g) }
            .onAppear { if last { next() } }.accessibilityLabel(g.title.isEmpty ? "GIF" : g.title).accessibilityAddTraits(.isButton).accessibilityAction(named: stars.contains(g.id) ? "Remove star" : "Star") { star(g) }
    }
    private func next() {
        guard let now = list, now.next != nil, !more, shown == key else { return }
        more = true
        let k = key
        Task { if let r = try? await store.loadGifs(k, after: now), shown == k { list = r }; more = false }
    }
    private func star(_ g: Gif) {
        Haptic.hold()
        let on = !stars.contains(g.id)
        withAnimation { if on { stars.insert(g.id) } else { stars.remove(g.id) } }
        Task { do { try await store.star(g, on); store.say(on ? "Starred" : "Removed from starred") } catch { if on { stars.remove(g.id) } else { stars.insert(g.id) }; store.say(error.friendly()) } }
    }
    private func chip(_ label: String, _ icon: String?, _ on: Bool, _ run: @escaping () -> Void) -> some View {
        Button(action: run) { HStack(spacing: 6) { if let icon { Image(systemName: icon).font(.system(size: 12, weight: .semibold)) }; Text(label).font(T.button) }.foregroundStyle(on ? .white : C.text).padding(.horizontal, 14).padding(.vertical, 9).background(on ? C.accent : .white.opacity(0.08), in: Capsule()) }.buttonStyle(Press())
    }
}

/// The emoji of the viewer's SerikaCord servers. (Standard ones are on the phone's own keyboard.)
struct EmojiSheet: View {
    let pick: (CustomEmoji) -> Void
    @Environment(Store.self) private var store
    @State private var query = ""
    @State private var waited = false
    var body: some View {
        let q = query.filter { !$0.isWhitespace && $0 != ":" }
        let shown = store.emojiGroups?.map { g in (g, q.isEmpty ? g.emojis : g.emojis.filter { $0.name.localizedCaseInsensitiveContains(q) }) }.filter { !$0.1.isEmpty }
        VStack(spacing: 0) {
            SearchField(text: $query, prompt: "Search SerikaCord emojis").padding(.horizontal, 14).padding(.top, 22).padding(.bottom, 6)
            ScrollView {
                if let shown {
                    if shown.isEmpty { Empty(icon: "face.smiling", title: q.isEmpty ? "No SerikaCord emojis yet" : "No emojis found", text: q.isEmpty ? "Join a SerikaCord server that has its own emojis." : nil) }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 46), spacing: 0)], alignment: .leading, spacing: 0) {
                        ForEach(shown, id: \.0.id) { group, emojis in
                            Section { ForEach(emojis) { e in Button { Haptic.tap(); pick(e) } label: { RemoteImage(URL(string: e.url), side: 30, mode: .fit).frame(width: 30, height: 30).frame(width: 46, height: 46).contentShape(Rectangle()) }.buttonStyle(Press(scale: 0.8)).accessibilityLabel(e.name) } } header: { Text(group.name).font(T.smallBold).foregroundStyle(C.muted).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 4).padding(.top, 12).padding(.bottom, 4) }
                        }
                    }
                    .padding(.horizontal, 14).padding(.bottom, 28)
                } else if waited { Empty(icon: "wifi.slash", title: "Couldn’t reach SerikaCord", text: "Try again in a moment.") } else { Spinner() }
            }
        }
        .presentationDetents([.medium, .large]).presentationDragIndicator(.visible).modifier(SheetLook()).task { await store.loadEmojis(); waited = true }
    }
}
