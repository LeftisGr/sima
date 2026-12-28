import SimaCore
import SwiftUI

/// The map fills the screen; over it only what a person needs: how things stand, SOS, "I am safe", 112.
struct HomeView: View {
    @EnvironmentObject var engine: Engine
    let go: (Route) -> Void
    @State private var sheetHeight: CGFloat = 360
    @State private var recentre = 0

    private var others: [Incident] {
        engine.incidents.filter { !$0.mine && $0.cancelled == nil && $0.root.type == .incident }
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            SignalMap(incidents: engine.incidents, me: engine.position, recentre: recentre) { go(.incident($0.id)) }
                .padding(.bottom, max(0, sheetHeight - 28))
                .ignoresSafeArea(edges: .top)
            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    Button { go(.how) } label: { StatusPill() }
                    Spacer()
                    RoundIcon(system: "questionmark") { go(.how) }.accessibilityLabel(tr("Πώς δουλεύει", "How it works"))
                    RoundIcon(system: "gearshape") { go(.settings) }.accessibilityLabel(tr("Ρυθμίσεις", "Settings"))
                }
                HStack {
                    if engine.prefs.drill { Chip(text: tr("Άσκηση: τα σήματα είναι δοκιμαστικά", "Exercise: signals are a test")) }
                    if engine.position == nil, engine.locator.permitted { Chip(text: tr("Ψάχνω πού βρίσκεσαι…", "Finding where you are…")) }
                    Spacer()
                }
                Spacer()
                HStack(alignment: .bottom) {
                    Attribution()
                    Spacer()
                    RoundIcon(system: "location.fill") { recentre += 1; engine.lookAround() }
                        .accessibilityLabel(tr("Πού είμαι", "Where I am"))
                }
            }
            .padding(.horizontal, 14).padding(.top, 6)
            .padding(.bottom, sheetHeight + 4)
            sheet
                .background(GeometryReader { g in Color.clear.onAppear { sheetHeight = g.size.height }
                    .onChange(of: g.size.height) { _, h in sheetHeight = h } })
        }
        .background(Palette.page)
        .toolbar(.hidden, for: .navigationBar)
    }

    private var sheet: some View {
        VStack(spacing: 14) {
            Capsule().fill(Palette.soft.opacity(0.35)).frame(width: 40, height: 5)
            if let sos = engine.prefs.sos {
                let own = engine.incidents.first { $0.id.value == sos.incidentId }
                Button { go(.active) } label: {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(tr("Το σήμα σου εκπέμπεται", "Your signal is going out")).font(.title3.weight(.heavy))
                        Text(receiptsText(own?.receipts ?? 0)).font(.callout)
                        Text(tr("Πάτα για τις επιλογές", "Tap for options")).font(.footnote).opacity(0.85)
                    }.foregroundStyle(.white).frame(maxWidth: .infinity, alignment: .leading).padding(20)
                        .background(Signal.sos).clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                }
                BigButton(text: tr("Είμαι καλά, σταμάτα το σήμα", "I am fine, stop my signal"), colour: Signal.safe) {
                    engine.cancelSos(.resolved)
                }
            } else {
                if let problem = BluetoothProblem.of(engine) { ProblemCard(problem: problem) }
                SosButton(diameter: 172, tap: { go(.choices) }, hold: { engine.sendSos(); go(.active) })
                Text(tr("Κράτα το πατημένο για SOS · πάτα το για επιλογές", "Hold for SOS · tap for choices"))
                    .font(.footnote).foregroundStyle(Palette.soft)
            }
            if !others.isEmpty {
                Button { others.count == 1 ? go(.incident(others[0].id)) : go(.calls) } label: {
                    HStack {
                        Circle().fill(Signal.sos).frame(width: 12, height: 12)
                        Text(others.count == 1 ? tr("1 σήμα βοήθειας κοντά σου", "1 call for help near you")
                             : tr("\(others.count) σήματα βοήθειας κοντά σου", "\(others.count) calls for help near you"))
                            .font(.headline).foregroundStyle(Palette.ink)
                        Spacer()
                        Image(systemName: "chevron.right").foregroundStyle(Palette.soft)
                    }.card()
                }
            }
            HStack(spacing: 12) {
                if engine.prefs.sos == nil {
                    SoftButton(text: tr("Είμαι ασφαλής", "I am safe"), icon: "checkmark.shield.fill", tint: Signal.safe) { go(.safe) }
                }
                SoftButton(text: tr("Κλήση 112", "Call 112"), icon: "phone.fill", tint: Signal.sos) { call112() }
            }
        }
        .padding(.horizontal, 18).padding(.top, 10).padding(.bottom, 8)
        .frame(maxWidth: .infinity)
        .background(Palette.page.clipShape(UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28)).ignoresSafeArea(edges: .bottom)
            .shadow(color: .black.opacity(0.12), radius: 14, y: -2))
    }
}

func receiptsText(_ n: Int) -> String {
    n == 0 ? tr("Δεν έχει φτάσει ακόμα σε άλλο κινητό", "It has not reached another phone yet")
        : n == 1 ? tr("Το έλαβε 1 κινητό", "1 phone received it") : tr("Το έλαβαν \(n) κινητά", "\(n) phones received it")
}

func call112() {
    if let url = URL(string: "tel://112") { UIApplication.shared.open(url) }
}

struct StatusPill: View {
    @EnvironmentObject var engine: Engine
    private var text: String {
        if let problem = BluetoothProblem.of(engine) { return problem.title }
        if !engine.locator.permitted { return tr("Χωρίς άδεια θέσης", "No location permission") }
        if !engine.locator.precise { return tr("Η θέση είναι μόνο κατά προσέγγιση", "Location is approximate only") }
        return nearbyText(engine.nearby)
    }

    private var ok: Bool { BluetoothProblem.of(engine) == nil && engine.locator.permitted && engine.locator.precise }

    var body: some View {
        HStack(spacing: 8) {
            Circle().fill(ok ? Signal.safe : Signal.assist).frame(width: 10, height: 10)
            Text(text).font(.subheadline.weight(.semibold)).foregroundStyle(Palette.ink).lineLimit(1)
        }.padding(.horizontal, 14).frame(height: 44).background(Palette.card).clipShape(Capsule())
            .shadow(color: .black.opacity(0.12), radius: 6, y: 2)
    }
}

struct RoundIcon: View {
    let system: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Image(systemName: system).font(.system(size: 18, weight: .semibold)).foregroundStyle(Palette.ink)
                .frame(width: 44, height: 44).background(Palette.card).clipShape(Circle())
                .shadow(color: .black.opacity(0.12), radius: 6, y: 2)
        }
    }
}

struct Chip: View {
    let text: String
    var body: some View {
        Text(text).font(.footnote.weight(.semibold)).foregroundStyle(Palette.ink).padding(.horizontal, 12).padding(.vertical, 7)
            .background(Palette.card.opacity(0.95)).clipShape(Capsule()).shadow(color: .black.opacity(0.1), radius: 4, y: 1)
    }
}

/// The red button: hold it for SOS, tap it for choices. Rings keep pulsing outwards so it reads as live.
struct SosButton: View {
    var diameter: CGFloat = 236
    let tap: () -> Void
    let hold: () -> Void
    @State private var pressing = false
    @State private var pulse = false

    var body: some View {
        ZStack {
            ForEach(0..<2) { k in
                Circle().stroke(Signal.sos.opacity(0.35), lineWidth: 3)
                    .scaleEffect(pulse ? 1.35 : 1).opacity(pulse ? 0 : 0.8)
                    .animation(.easeOut(duration: 2.2).repeatForever(autoreverses: false).delay(Double(k) * 1.1), value: pulse)
            }
            Circle().fill(RadialGradient(colors: [Color(hex: 0xFF5A52), Signal.sos, Color(hex: 0xB71C1C)],
                                         center: .init(x: 0.4, y: 0.35), startRadius: 0, endRadius: diameter * 0.6))
                .shadow(color: Signal.sos.opacity(0.4), radius: 14, y: 6)
            Circle().trim(from: 0, to: pressing ? 1 : 0).stroke(.white, style: StrokeStyle(lineWidth: 6, lineCap: .round))
                .rotationEffect(.degrees(-90)).padding(8)
                .animation(pressing ? .linear(duration: 1.2) : .easeOut(duration: 0.2), value: pressing)
            Text("SOS").font(.system(size: diameter * 0.24, weight: .black)).foregroundStyle(.white)
        }
        .frame(width: diameter, height: diameter)
        .scaleEffect(pressing ? 0.95 : 1)
        .contentShape(Circle())
        .onTapGesture(perform: tap)
        .onLongPressGesture(minimumDuration: 1.2, perform: {
            UIImpactFeedbackGenerator(style: .heavy).impactOccurred()
            hold()
        }, onPressingChanged: { pressing = $0 })
        .onAppear { pulse = true }
        .accessibilityElement()
        .accessibilityLabel(tr("Ζήτα βοήθεια, SOS", "Ask for help, SOS"))
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(named: tr("Στείλε SOS τώρα", "Send SOS now"), hold)
        .accessibilityAction { tap() }
    }
}

/// What stops SIMA from sending and hearing, with the one thing that fixes it.
enum BluetoothProblem {
    case unsupported, unauthorized, off, networkOff

    static func of(_ e: Engine) -> BluetoothProblem? {
        if !e.prefs.meshOn { return .networkOff }
        switch e.bluetooth {
        case .unsupported: return .unsupported
        case .unauthorized: return .unauthorized
        case .off: return .off
        default: return nil
        }
    }

    var title: String {
        switch self {
        case .unsupported: tr("Αυτό το κινητό δεν έχει Bluetooth LE", "This phone has no Bluetooth LE")
        case .unauthorized: tr("Η SIMA δεν έχει άδεια για Bluetooth", "SIMA has no Bluetooth permission")
        case .off: tr("Το Bluetooth είναι κλειστό", "Bluetooth is off")
        case .networkOff: tr("Το δίκτυο της SIMA είναι κλειστό", "SIMA's network is off")
        }
    }

    var action: String? {
        switch self {
        case .unsupported: nil
        case .unauthorized: tr("Άνοιξε τις ρυθμίσεις", "Open settings")
        case .off: tr("Άνοιξε το Bluetooth στο Κέντρο ελέγχου", "Turn Bluetooth on in Control Centre")
        case .networkOff: tr("Άνοιξέ το", "Turn it on")
        }
    }

    func fix(_ e: Engine) {
        switch self {
        case .unauthorized: if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
        case .networkOff: e.setMesh(true)
        default: break
        }
    }
}

struct ProblemCard: View {
    @EnvironmentObject var engine: Engine
    let problem: BluetoothProblem
    var body: some View {
        Panel {
            HStack(spacing: 12) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Signal.assist)
                Text(problem.title).font(.headline).foregroundStyle(Palette.ink)
            }
            Text(tr("Χωρίς αυτό η SIMA δεν στέλνει ούτε ακούει σήματα.", "Without it SIMA neither sends nor hears signals."))
                .font(.callout).foregroundStyle(Palette.soft)
            // iOS lets no app turn Bluetooth on: for "off" the line itself is the instruction.
            if let action = problem.action, problem != .off {
                BigButton(text: action, colour: Signal.assist) { problem.fix(engine) }
            } else if let action = problem.action {
                Text(action).font(.callout.weight(.semibold)).foregroundStyle(Signal.assist)
            }
        }
    }
}
