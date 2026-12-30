import SwiftUI
import UIKit

/// How far a list has been pushed aside on its way to the one next to it.
@MainActor @Observable final class Slide {
    var x: CGFloat = 0
    /// For lists with nothing next to them.
    static let none = Slide()
    /// When something last moved that needs the whole finger, like a video's position.
    static var held = Date.distantPast

    fileprivate func end(_ at: Binding<Int>, count: Int, width: CGFloat, speed: CGFloat) {
        let step = x < 0 ? 1 : -1, to = at.wrappedValue + step
        let far = abs(x) > width * 0.28 && speed * CGFloat(step) < 300, flicked = speed * CGFloat(step) < -450
        guard x != 0, far || flicked, (0..<count).contains(to) else { return withAnimation(Move.page) { x = 0 } }
        withAnimation(.easeOut(duration: 0.12)) { x = -CGFloat(step) * width } completion: {
            // The new list waits on the other side, and comes in once it's there. Swapped at once,
            // without the usual fade: the old one is out of sight already.
            self.x = CGFloat(step) * width
            at.wrappedValue = to
            Task { try? await Task.sleep(for: .milliseconds(20)); withAnimation(Move.page) { self.x = 0 } }
        }
    }
}

extension View {
    /// Swiping sideways anywhere on this page goes to the next choice. What should move along gets `slides`.
    func swipes(_ at: Binding<Int>, count: Int, _ slide: Slide) -> some View { background(SwipePan(at: at, count: count, slide: slide)) }
    func slides(_ slide: Slide) -> some View { modifier(Sliding(slide: slide)) }
}

/// On its own, so only this is worked out again while a finger moves, not the whole list.
private struct Sliding: ViewModifier {
    let slide: Slide
    func body(content: Content) -> some View { content.offset(x: slide.x) }
}

/// UIKit's own pan, because it gets along with scrolling, buttons and going back.
private struct SwipePan: UIViewRepresentable {
    @Binding var at: Int
    let count: Int, slide: Slide

    func makeCoordinator() -> Pan { Pan() }
    func makeUIView(context: Context) -> Anchor { Anchor(pan: context.coordinator) }
    func updateUIView(_ v: Anchor, context: Context) { context.coordinator.now = self }
    static func dismantleUIView(_ v: Anchor, coordinator: Pan) { coordinator.leave() }

    /// Finds the page it's on, and listens there.
    final class Anchor: UIView {
        let pan: Pan
        init(pan: Pan) { self.pan = pan; super.init(frame: .zero); isUserInteractionEnabled = false }
        required init?(coder: NSCoder) { nil }
        override func didMoveToWindow() {
            super.didMoveToWindow()
            guard window != nil else { return pan.leave() }
            var next: UIResponder? = self.next
            while let n = next, !(n is UIViewController) { next = n.next }
            if let page = next as? UIViewController { pan.listen(on: page) }
        }
    }

    @MainActor final class Pan: NSObject, UIGestureRecognizerDelegate {
        var now: SwipePan?
        private weak var page: UIViewController?
        private lazy var recognizer: UIPanGestureRecognizer = {
            let g = UIPanGestureRecognizer(target: self, action: #selector(moved))
            g.maximumNumberOfTouches = 1
            g.delegate = self
            return g
        }()

        func listen(on page: UIViewController) { leave(); self.page = page; page.view.addGestureRecognizer(recognizer) }
        func leave() { recognizer.view?.removeGestureRecognizer(recognizer) }

        @objc private func moved(_ g: UIPanGestureRecognizer) {
            guard let now, let view = g.view else { return }
            let width = max(view.bounds.width, 1)
            switch g.state {
            case .changed:
                let x = g.translation(in: view).x
                now.slide.x = min(max(x, now.at + 1 < now.count ? -width : 0), now.at > 0 ? width : 0)
            case .ended: now.slide.end(now.$at, count: now.count, width: width, speed: g.velocity(in: view).x)
            case .cancelled, .failed: withAnimation(Move.page) { now.slide.x = 0 }
            default: break
            }
        }

        /// Only sideways, only where there is something, and never from a row that scrolls sideways itself.
        func gestureRecognizerShouldBegin(_ g: UIGestureRecognizer) -> Bool {
            guard let g = g as? UIPanGestureRecognizer, let view = g.view, let now, Slide.held.timeIntervalSinceNow < -0.3, now.slide.x == 0 else { return false }
            let v = g.velocity(in: view), start = g.location(in: view)
            guard abs(v.x) > abs(v.y) * 1.2, v.x < 0 ? now.at + 1 < now.count : now.at > 0 else { return false }
            if v.x > 0, start.x - g.translation(in: view).x < 24 { return false } // the edge goes back
            var under = view.hitTest(start, with: nil)
            while let u = under, u !== view {
                if let s = u as? UIScrollView, s.isScrollEnabled, s.contentSize.width > s.bounds.width + 1 { return false }
                under = u.superview
            }
            return true
        }
        /// iOS 26 goes back with a swipe anywhere. That waits for this one.
        func gestureRecognizer(_ g: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            other is UIPanGestureRecognizer && !(other is UIScreenEdgePanGestureRecognizer) && other.view != nil && other.view === page?.navigationController?.view
        }
    }
}
