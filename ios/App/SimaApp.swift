import SimaCore
import SwiftUI
import UserNotifications

enum Route: Hashable {
    case how, choices, active, safe, hazard, calls, settings, contacts, about
    case incident(MessageId)
    case find(MessageId)
}

/// Shows our notifications also while SIMA is open, and opens the call when one is tapped.
final class AppDelegate: NSObject, ObservableObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    @Published var opened: MessageId?

    func application(_ app: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        // Created at launch, also when iOS starts the app in the background for a Bluetooth event.
        _ = Engine.shared
        return true
    }

    func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification,
                                withCompletionHandler done: @escaping (UNNotificationPresentationOptions) -> Void) {
        done([.banner, .sound, .list])
    }

    func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse,
                                withCompletionHandler done: @escaping () -> Void) {
        if let value = UInt64(r.notification.request.identifier, radix: 16) {
            DispatchQueue.main.async { self.opened = MessageId(value) }
        }
        done()
    }
}

@main
struct SimaApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @ObservedObject private var engine = Engine.shared
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            Root().environmentObject(engine).environmentObject(delegate)
                .onChange(of: phase) { _, p in if p == .active { engine.pulse(); engine.lookAround() } }
        }
    }
}

struct Root: View {
    @EnvironmentObject var engine: Engine
    @EnvironmentObject var delegate: AppDelegate
    @State private var path: [Route] = []

    var body: some View {
        if !engine.prefs.onboarded {
            OnboardingView()
        } else {
            NavigationStack(path: $path) {
                HomeView(go: { path.append($0) })
                    .navigationDestination(for: Route.self) { route in
                        switch route {
                        case .how: HowView(go: { path.append($0) })
                        case .choices: ChoicesView(done: { path = [.active] })
                        case .active: ActiveView(close: { path = [] })
                        case .safe: SafeView(close: { path = [] })
                        case .hazard: HazardView(close: { path = [] })
                        case .calls: CallsView(go: { path.append($0) })
                        case .settings: SettingsView(go: { path.append($0) })
                        case .contacts: ContactsView()
                        case .about: AboutView()
                        case .incident(let id): IncidentView(id: id, go: { path.append($0) })
                        case .find(let id): FindView(id: id)
                        }
                    }
            }
            .tint(Palette.ink)
            .onChange(of: delegate.opened) { _, id in
                if let id { path = [.incident(id)]; delegate.opened = nil }
            }
        }
    }
}
