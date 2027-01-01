import SwiftUI
import CoreMotion

enum TVGestures {
    static func direction(_ delta: CGSize) -> TVKey {
        if max(abs(delta.width),abs(delta.height)) < 18 { return .ok }
        if abs(delta.width) > abs(delta.height) { return delta.width > 0 ? .right : .left }
        return delta.height > 0 ? .down : .up
    }
}

@MainActor private final class TVMotion: ObservableObject {
    private let manager = CMMotionManager()
    var available: Bool { manager.isDeviceMotionAvailable }
    private var generation = UUID()
    func start(_ tv:TVClient) {
        stop()
        let id = generation
        manager.deviceMotionUpdateInterval = 1.0/45
        var last:TimeInterval?
        var x = 0.0, y = 0.0
        manager.startDeviceMotionUpdates(to:.main) { [weak self,weak tv] data,_ in
            guard let self, self.generation == id, let tv, let data else { return }
            defer { last = data.timestamp }
            guard let last, data.timestamp > last, data.timestamp-last < 0.1 else { return }
            let scale = 1300*(data.timestamp-last)
            var a = -data.rotationRate.y, b = -data.rotationRate.x
            switch (UIApplication.shared.connectedScenes.first as? UIWindowScene)?.interfaceOrientation {
            case .landscapeLeft: (a,b) = (-b,a)
            case .landscapeRight: (a,b) = (b,-a)
            case .portraitUpsideDown: (a,b) = (-a,-b)
            default: break
            }
            x += a*scale
            y += b*scale
            if abs(x) >= 1 || abs(y) >= 1 {
                tv.move(x,y)
                x -= x.rounded()
                y -= y.rounded()
            }
        }
    }
    func stop() { generation = UUID(); manager.stopDeviceMotionUpdates() }
}

struct TVPad: View {
    @ObservedObject var tv: TVClient
    let pointer: Bool
    let haptics: Bool
    @StateObject private var motion = TVMotion()
    @Environment(\.scenePhase) private var phase
    @GestureState private var aiming = false
    @State private var prev = CGSize.zero
    @State private var dragged = false

    private var gesture: some Gesture {
        DragGesture(minimumDistance:0).onChanged { v in
            if pointer {
                let t = v.translation
                if hypot(t.width,t.height) > 4 { dragged = true }
                if dragged {
                    tv.move(Double(t.width-prev.width)*2,Double(t.height-prev.height)*2)
                    prev = t
                }
            }
        }.onEnded { v in
            if pointer {
                if !dragged { tv.click() }
            } else { tv.key(TVGestures.direction(v.translation)) }
            if haptics && !dragged { UISelectionFeedbackGenerator().selectionChanged() }
            prev = .zero
            dragged = false
        }
    }

    var body: some View {
        VStack(spacing:4) {
            VStack {
                Image(systemName:pointer ? "cursorarrow":"arrow.up.and.down.and.arrow.left.and.right")
                Text(pointer ? "Tap to click":"Swipe · Tap OK").font(.caption)
            }.frame(maxWidth:.infinity,maxHeight:.infinity)
                .background(Color.white.opacity(0.09),in:RoundedRectangle(cornerRadius:20))
                .contentShape(Rectangle()).highPriorityGesture(gesture)
                .accessibilityElement(children:.combine).accessibilityAddTraits(.isButton)
                .accessibilityAction { if pointer { tv.click() } else { tv.key(.ok) } }
            if pointer {
                HStack(spacing:0) {
                    Button { tv.scroll(-1) } label: { Image(systemName:"arrow.up").frame(width:44,height:44) }
                        .buttonRepeatBehavior(.enabled).accessibilityLabel("Scroll up")
                    if motion.available {
                        Text(aiming ? "Aiming":"Hold to aim").font(.caption.bold()).multilineTextAlignment(.center)
                            .foregroundStyle(aiming ? Color.black : Color.mint)
                            .frame(maxWidth:.infinity,minHeight:44)
                            .background(aiming ? Color.mint : Color.white.opacity(0.1),in:RoundedRectangle(cornerRadius:12))
                            .highPriorityGesture(DragGesture(minimumDistance:0).updating($aiming) { _,state,_ in state = true })
                    }
                    Button { tv.scroll(1) } label: { Image(systemName:"arrow.down").frame(width:44,height:44) }
                        .buttonRepeatBehavior(.enabled).accessibilityLabel("Scroll down")
                }
            }
        }.frame(maxWidth:200,minHeight:170,maxHeight:170)
        .onChange(of:aiming) { _,value in
            if value && phase == .active { motion.start(tv) } else { motion.stop() }
        }
        .onChange(of:phase) { _,p in if p != .active { motion.stop() } }
        .onDisappear { motion.stop() }
    }
}
