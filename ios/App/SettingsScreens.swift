import ContactsUI
import MessageUI
import SimaCore
import SwiftUI

/// The three steps, in pictures and a line each. Shown at first start and in "How it works".
struct HowSteps: View {
    var body: some View {
        Panel {
            Step(icon: nil, colour: Signal.sos, title: tr("Ζητάς βοήθεια", "You ask for help"),
                 text: tr("Πατάς SOS. Το κινητό σου το στέλνει με Bluetooth στα κινητά γύρω σου που έχουν SIMA.",
                          "You press SOS. Your phone sends it over Bluetooth to the phones around you that have SIMA."))
            Step(icon: "point.3.connected.trianglepath.dotted", colour: Palette.ink, title: tr("Περνά από κινητό σε κινητό", "It hops from phone to phone"),
                 text: tr("Κάθε κινητό που το λαμβάνει το δίνει στο επόμενο. Έτσι φτάνει πιο μακριά, χωρίς ίντερνετ.",
                          "Every phone that gets it passes it on. That is how it travels further, without internet."))
            Step(icon: "mappin.and.ellipse", colour: Signal.safe, title: tr("Σε βρίσκουν", "They find you"),
                 text: tr("Όσοι είναι κοντά βλέπουν στον χάρτη πού είσαι και πόσο μακριά, και μπορούν να έρθουν.",
                          "People nearby see on the map where you are and how far, and can come."))
        }
    }

    private struct Step: View {
        let icon: String?, colour: Color, title: String, text: String
        var body: some View {
            HStack(alignment: .top, spacing: 16) {
                ZStack {
                    Circle().fill(colour).frame(width: 48, height: 48)
                    if let icon { Image(systemName: icon).foregroundStyle(.white).font(.system(size: 20, weight: .semibold)) }
                    else { Text("SOS").font(.system(size: 14, weight: .black)).foregroundStyle(.white) }
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline).foregroundStyle(Palette.ink)
                    Text(text).font(.callout).foregroundStyle(Palette.soft)
                }
            }.padding(.vertical, 6)
        }
    }
}

/// What SIMA needs, answered plainly, with the state of this phone right now.
struct HowView: View {
    @EnvironmentObject var engine: Engine
    let go: (Route) -> Void
    @State private var notifications = true

    var body: some View {
        Page(title: tr("Πώς δουλεύει", "How it works")) {
            HowSteps()
            SectionTitle(tr("Τι χρειάζεται", "What it needs"))
            let problem = BluetoothProblem.of(engine)
            Need(icon: "antenna.radiowaves.left.and.right", name: "Bluetooth", verdict: tr("Απαραίτητο", "Required"), needed: true,
                 text: tr("Με αυτό μιλάνε τα κινητά μεταξύ τους. Χωρίς Bluetooth η SIMA δεν στέλνει ούτε ακούει σήματα.",
                          "Phones talk to each other with it. Without Bluetooth SIMA neither sends nor hears signals."),
                 ok: engine.bluetooth == .starting ? nil : problem == nil,
                 fix: bluetoothFix(problem))
            let loc = engine.locator
            Need(icon: "location.fill", name: tr("Θέση (GPS)", "Location (GPS)"), verdict: tr("Χρήσιμη", "Useful"), needed: true,
                 text: tr("Για να δουν οι άλλοι πού είσαι. Το GPS δουλεύει και χωρίς ίντερνετ, αλλά μέσα σε κτίρια αργεί.",
                          "So others can see where you are. GPS works without internet too, but is slow indoors."),
                 ok: loc.permitted && loc.precise,
                 fix: locationFix(),
                 off: loc.permitted && !loc.precise ? tr("Περίπου", "Approximate") : tr("Κλειστό", "Off"))
            Need(icon: "bell.fill", name: tr("Ειδοποιήσεις", "Notifications"), verdict: tr("Χρήσιμες", "Useful"), needed: true,
                 text: tr("Για να χτυπήσει το κινητό όταν κάποιος κοντά ζητά βοήθεια, και με κλειστή οθόνη.",
                          "So the phone rings when somebody nearby asks for help, even with the screen off."),
                 ok: notifications, fix: notificationFix())
            Need(icon: "globe", name: tr("Ίντερνετ", "Internet"), verdict: tr("Δεν χρειάζεται", "Not needed"), needed: false,
                 text: tr("Η SIMA δεν περνά από κανέναν διακομιστή. Αν δύο κινητά είναι στο ίδιο Wi-Fi, ανταλλάσσουν σήματα και από εκεί.",
                          "SIMA goes through no server. If two phones are on the same Wi-Fi, they also swap signals that way."), ok: nil, fix: nil)
            Need(icon: "cellularbars", name: tr("Σήμα κινητής", "Mobile signal"), verdict: tr("Δεν χρειάζεται", "Not needed"), needed: false,
                 text: tr("Αν όμως έχεις, κάλεσε πρώτα το 112. Η SIMA στέλνει και SMS στους δικούς σου, αν τους προσθέσεις.",
                          "If you do have it, call 112 first. SIMA can also text your people, if you add them."), ok: nil, fix: nil)
            SectionTitle(tr("Καλό να ξέρεις", "Good to know"))
            Panel {
                ForEach([
                    tr("Δουλεύει με κινητά που έχουν κι αυτά SIMA. Όσο περισσότεροι γύρω σου την έχουν, τόσο πιο μακριά φτάνει.",
                       "It works with phones that have SIMA too. The more people around you have it, the further it reaches."),
                    tr("Το Bluetooth φτάνει συνήθως μερικές δεκάδες μέτρα, λιγότερο μέσα από τοίχους.",
                       "Bluetooth usually reaches a few tens of metres, less through walls."),
                    tr("Στο iPhone, η SIMA ακούει καλύτερα όσο είναι ανοιχτή. Στο παρασκήνιο το iOS την αφήνει να ακούει πιο αραιά.",
                       "On iPhone, SIMA listens best while it is open. In the background iOS lets it listen less often."),
                    tr("Η SIMA δεν ειδοποιεί το 112.", "SIMA does not alert 112."),
                ], id: \.self) { line in
                    HStack(alignment: .top, spacing: 10) { Text("•"); Text(line) }.font(.callout).foregroundStyle(Palette.ink)
                }
            }
        }
        .onAppear { Notifier.allowed { notifications = $0 } }
    }

    private func bluetoothFix(_ problem: BluetoothProblem?) -> (String, () -> Void)? {
        guard let problem, let action = problem.action, problem != .off else { return nil }
        let e = engine
        return (action, { problem.fix(e) })
    }

    private func locationFix() -> (String, () -> Void)? {
        let loc = engine.locator
        if loc.status == .notDetermined { return (tr("Δώσε άδεια", "Allow it"), { loc.ask() }) }
        if !loc.permitted { return (tr("Άνοιξε τις ρυθμίσεις", "Open settings"), { openSettings() }) }
        if !loc.precise { return (tr("Δώσε ακριβή θέση", "Allow precise location"), { loc.askPrecise() }) }
        return nil
    }

    private func notificationFix() -> (String, () -> Void)? {
        if notifications { return nil }
        return (tr("Δώσε άδεια", "Allow them"), { Notifier.ask(); openSettings() })
    }
}

func openSettings() {
    if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
}

private struct Need: View {
    let icon: String, name: String, verdict: String, needed: Bool, text: String
    let ok: Bool?
    let fix: (String, () -> Void)?
    var off: String = tr("Κλειστό", "Off")

    var body: some View {
        Panel {
            HStack(spacing: 14) {
                Image(systemName: icon).font(.system(size: 20, weight: .semibold)).foregroundStyle(Palette.ink)
                    .frame(width: 44, height: 44).background(Palette.chip).clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                VStack(alignment: .leading) {
                    Text(name).font(.headline).foregroundStyle(Palette.ink)
                    Text(verdict).font(.subheadline.weight(.semibold)).foregroundStyle(needed ? Palette.ink : Signal.safe)
                }
                Spacer()
                if let ok {
                    Label(ok ? tr("Εντάξει", "OK") : off, systemImage: ok ? "checkmark" : "xmark")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(ok ? Signal.safe : Signal.assist)
                        .padding(.horizontal, 10).padding(.vertical, 6)
                        .background((ok ? Signal.safe : Signal.assist).opacity(0.14)).clipShape(Capsule())
                }
            }
            Text(text).font(.callout).foregroundStyle(Palette.soft)
            if let fix { BigButton(text: fix.0, action: fix.1) }
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject var engine: Engine
    let go: (Route) -> Void
    @State private var confirmErase = false

    var body: some View {
        Page(title: tr("Ρυθμίσεις", "Settings")) {
            Panel {
                Toggle(isOn: Binding(get: { engine.prefs.meshOn }, set: { engine.setMesh($0) })) {
                    VStack(alignment: .leading) {
                        Text(tr("Δίκτυο SIMA", "SIMA network")).font(.headline)
                        Text(tr("Στέλνει, ακούει και αναμεταδίδει σήματα με Bluetooth και Wi-Fi.", "Sends, hears and relays signals over Bluetooth and Wi-Fi."))
                            .font(.footnote).foregroundStyle(Palette.soft)
                    }
                }
                Divider()
                Toggle(isOn: Binding(get: { engine.prefs.drill }, set: { engine.setDrill($0) })) {
                    VStack(alignment: .leading) {
                        Text(tr("Λειτουργία άσκησης", "Exercise mode")).font(.headline)
                        Text(tr("Κάθε σήμα σημειώνεται ως δοκιμή. Μένει ανοιχτή όσο η SIMA είναι σε δοκιμές.",
                                "Every signal is marked as a test. Stays on while SIMA is being tested."))
                            .font(.footnote).foregroundStyle(Palette.soft)
                    }
                }.disabled(true)
            }
            SectionTitle(tr("Θέση στα σήματά σου", "Location in your signals"))
            SharingChoices(sharing: Binding(get: { engine.prefs.sharing }, set: { engine.setSharing($0) }))
            SectionTitle(tr("Οι δικοί μου", "My people"))
            Button { go(.contacts) } label: {
                HStack {
                    Text(engine.prefs.contacts.isEmpty ? tr("Πρόσθεσε άτομα για SMS", "Add people to text")
                         : tr("\(engine.prefs.contacts.count) άτομα για SMS", "\(engine.prefs.contacts.count) people to text"))
                        .foregroundStyle(Palette.ink)
                    Spacer()
                    Image(systemName: "chevron.right").foregroundStyle(Palette.soft)
                }.card()
            }
            SectionTitle(tr("Γλώσσα", "Language"))
            Panel {
                Choice(text: tr("Όπως το κινητό", "Same as the phone"), selected: engine.prefs.language == nil) { engine.setLanguage(nil) }
                Choice(text: "Ελληνικά", selected: engine.prefs.language == "el") { engine.setLanguage("el") }
                Choice(text: "English", selected: engine.prefs.language == "en") { engine.setLanguage("en") }
            }
            SectionTitle(tr("Άλλα", "More"))
            SoftButton(text: tr("Ανάφερε κίνδυνο στην περιοχή", "Report a danger in the area"), icon: "exclamationmark.triangle.fill", tint: Signal.hazard) { go(.hazard) }
            SoftButton(text: tr("Σχετικά, απόρρητο, όροι", "About, privacy, terms"), icon: "info.circle") { go(.about) }
            Button(tr("Σβήσε όλα τα δεδομένα από αυτό το κινητό", "Erase all data from this phone"), role: .destructive) { confirmErase = true }
                .frame(maxWidth: .infinity).padding(10)
        }
        .confirmationDialog(tr("Σβήνονται ρυθμίσεις, επαφές και όλα τα σήματα. Δεν αναιρείται.", "Settings, contacts and all signals are erased. This cannot be undone."),
                            isPresented: $confirmErase, titleVisibility: .visible) {
            Button(tr("Σβήσε τα", "Erase"), role: .destructive) { engine.eraseAll() }
        }
    }
}

/// Trusted people for SMS. Picked from Contacts without SIMA reading the address book: iOS hands over only the
/// one person chosen.
struct ContactsView: View {
    @EnvironmentObject var engine: Engine
    @State private var picking = false
    var body: some View {
        Page(title: tr("Οι δικοί μου", "My people")) {
            Text(tr("Όταν στέλνεις SOS, η SIMA ετοιμάζει SMS προς αυτούς. Το στέλνεις εσύ, από την εφαρμογή Μηνύματα.",
                    "When you send SOS, SIMA prepares a text to them. You send it yourself, from Messages."))
                .foregroundStyle(Palette.soft)
            ForEach(engine.prefs.contacts) { c in
                HStack {
                    VStack(alignment: .leading) { Text(c.name).font(.headline); Text(c.number).font(.footnote).foregroundStyle(Palette.soft) }
                    Spacer()
                    Button { engine.removeContact(c) } label: { Image(systemName: "trash").foregroundStyle(Signal.sos) }
                        .accessibilityLabel(tr("Αφαίρεση", "Remove"))
                }.card()
            }
            if engine.prefs.contacts.count < 5 {
                BigButton(text: tr("Πρόσθεσε από τις Επαφές", "Add from Contacts")) { picking = true }
            }
        }
        .sheet(isPresented: $picking) {
            ContactPicker { name, number in engine.addContact(Contact(name: name, number: number)) }.ignoresSafeArea()
        }
    }
}

struct ContactPicker: UIViewControllerRepresentable {
    let picked: (String, String) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(picked) }

    func makeUIViewController(context: Context) -> CNContactPickerViewController {
        let p = CNContactPickerViewController()
        p.delegate = context.coordinator
        p.displayedPropertyKeys = [CNContactPhoneNumbersKey]
        p.predicateForSelectionOfProperty = NSPredicate(format: "key == 'phoneNumbers'")
        return p
    }

    func updateUIViewController(_ vc: CNContactPickerViewController, context: Context) {}

    final class Coordinator: NSObject, CNContactPickerDelegate {
        let picked: (String, String) -> Void
        init(_ picked: @escaping (String, String) -> Void) { self.picked = picked }

        func contactPicker(_ picker: CNContactPickerViewController, didSelect property: CNContactProperty) {
            guard let number = (property.value as? CNPhoneNumber)?.stringValue else { return }
            let name = CNContactFormatter.string(from: property.contact, style: .fullName) ?? number
            picked(name, number)
        }
    }
}

struct SmsDraft: Identifiable {
    let to: [String]
    let body: String
    var id: String { to.joined(separator: ",") + body }
}

/// iOS lets no app send an SMS by itself: this opens Messages with the text ready, and the person presses send.
struct MessageComposer: UIViewControllerRepresentable {
    let draft: SmsDraft
    @Environment(\.dismiss) var dismiss

    func makeCoordinator() -> Coordinator { Coordinator(dismiss) }

    func makeUIViewController(context: Context) -> UIViewController {
        guard MFMessageComposeViewController.canSendText() else {
            let alert = UIAlertController(title: tr("Αυτό το κινητό δεν στέλνει SMS", "This device cannot send texts"),
                                          message: draft.body, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in context.coordinator.dismiss() })
            return alert
        }
        let vc = MFMessageComposeViewController()
        vc.recipients = draft.to
        vc.body = draft.body
        vc.messageComposeDelegate = context.coordinator
        return vc
    }

    func updateUIViewController(_ vc: UIViewController, context: Context) {}

    final class Coordinator: NSObject, MFMessageComposeViewControllerDelegate {
        let dismiss: DismissAction
        init(_ dismiss: DismissAction) { self.dismiss = dismiss }
        func messageComposeViewController(_ c: MFMessageComposeViewController, didFinishWith result: MessageComposeResult) {
            // "Sent" here means handed to Messages, not delivered: SIMA never claims more.
            dismiss()
        }
    }
}

struct AboutView: View {
    var body: some View {
        Page(title: tr("Σχετικά", "About")) {
            Panel {
                Text("SIMA").font(.title2.weight(.heavy))
                Text(tr("Δωρεάν, χωρίς λογαριασμό, χωρίς διαφημίσεις, χωρίς διακομιστή.", "Free, no account, no ads, no server."))
                    .foregroundStyle(Palette.soft)
                Text(tr("Έκδοση ", "Version ") + (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""))
                    .font(.footnote).foregroundStyle(Palette.soft)
            }
            Notice(text: tr("Η SIMA δεν αντικαθιστά το 112 και δεν ειδοποιεί καμία υπηρεσία. Δεν εγγυάται ότι ένα σήμα θα φτάσει σε κάποιον.",
                            "SIMA does not replace 112 and alerts no service. It cannot guarantee that a signal reaches anybody."))
            Link(destination: URL(string: "https://blacktree.app/sima/privacy")!) { Text(tr("Πολιτική απορρήτου", "Privacy policy")).card() }
            Link(destination: URL(string: "https://blacktree.app/sima/terms")!) { Text(tr("Όροι χρήσης", "Terms of use")).card() }
            Text(tr("Χάρτης © OpenStreetMap contributors (ODbL). MapLibre (BSD). Γραμματοσειρά Noto Sans (OFL).",
                    "Map © OpenStreetMap contributors (ODbL). MapLibre (BSD). Noto Sans font (OFL)."))
                .font(.footnote).foregroundStyle(Palette.soft)
        }
    }
}

/// First start: what SIMA is, in one screen, then the permissions it needs, each with its reason.
struct OnboardingView: View {
    @EnvironmentObject var engine: Engine
    @State private var step = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if step == 0 {
                    Text(tr("Βοήθεια, ακόμα και χωρίς δίκτυο", "Help, even without a network")).font(.largeTitle.weight(.heavy))
                        .foregroundStyle(Palette.ink).padding(.top, 30)
                    Text(tr("Χωρίς ίντερνετ, χωρίς σήμα κινητής. Μόνο Bluetooth, από κινητό σε κινητό.",
                            "No internet, no mobile signal. Just Bluetooth, from phone to phone."))
                        .font(.title3).foregroundStyle(Palette.soft)
                    HowSteps()
                    Notice(text: tr("Η SIMA δεν ειδοποιεί το 112. Σε κίνδυνο, αν έχεις σήμα, κάλεσε πρώτα το 112.",
                                    "SIMA does not alert 112. In danger, if you have signal, call 112 first."), colour: Signal.sos)
                    Text(tr("Χωρίς λογαριασμό. Τίποτα δεν φεύγει από το κινητό σου αν δεν στείλεις σήμα.",
                            "No account. Nothing leaves your phone unless you send a signal."))
                        .font(.footnote).foregroundStyle(Palette.soft)
                    BigButton(text: tr("Συνέχεια", "Continue")) { step = 1 }
                } else {
                    Text(tr("Τρεις άδειες", "Three permissions")).font(.largeTitle.weight(.heavy)).foregroundStyle(Palette.ink).padding(.top, 30)
                    Panel {
                        Text("Bluetooth").font(.headline)
                        Text(tr("Για να μιλά με τα κινητά γύρω σου. Χωρίς αυτό η SIMA δεν δουλεύει.",
                                "To talk to the phones around you. Without it SIMA does not work.")).foregroundStyle(Palette.soft)
                    }
                    Panel {
                        Text(tr("Θέση", "Location")).font(.headline)
                        Text(tr("Για να δουν πού είσαι όταν ζητάς βοήθεια, και πόσο μακριά είναι όποιος ζητά. Στέλνεται μόνο με σήμα.",
                                "So people see where you are when you ask for help, and how far away whoever asks is. Sent only with a signal."))
                            .foregroundStyle(Palette.soft)
                    }
                    Panel {
                        Text(tr("Ειδοποιήσεις", "Notifications")).font(.headline)
                        Text(tr("Για να μάθεις όταν κάποιος κοντά ζητά βοήθεια.", "To hear when somebody nearby asks for help."))
                            .foregroundStyle(Palette.soft)
                    }
                    BigButton(text: tr("Ξεκίνα", "Start")) {
                        engine.locator.ask()
                        Notifier.ask()
                        engine.finishOnboarding()
                    }
                    HStack(spacing: 16) {
                        Link(tr("Απόρρητο", "Privacy"), destination: URL(string: "https://blacktree.app/sima/privacy")!)
                        Link(tr("Όροι", "Terms"), destination: URL(string: "https://blacktree.app/sima/terms")!)
                    }.font(.footnote).frame(maxWidth: .infinity)
                }
            }.padding(22)
        }.background(Palette.page.ignoresSafeArea())
    }
}
