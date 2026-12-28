import SimaCore
import SwiftUI

/// "What is happening?": the kind of help, then SOS. A plain SOS by holding the button needs none of this.
struct ChoicesView: View {
    @EnvironmentObject var engine: Engine
    let done: () -> Void
    @State private var chosen: Category = .sos
    @State private var people: Int?

    private struct Group: Identifiable {
        let name: String
        let kinds: [Category]
        var id: String { name }
    }

    private let groups = [
        Group(name: tr("Υγεία", "Health"), kinds: [.cardiac, .unconscious, .injury, .medicalHelp]),
        Group(name: tr("Καταστροφή", "Disaster"), kinds: [.trapped, .collapse, .fire, .flood, .earthquake, .evacuation]),
        Group(name: tr("Άλλο", "Other"), kinds: [.roadAccident, .missingPerson, .water, .food, .shelter, .other]),
    ]

    var body: some View {
        Page(title: tr("Τι συμβαίνει;", "What is happening?")) {
            Text(tr("Διάλεξε, αν προλαβαίνεις. Αλλιώς στείλε σκέτο SOS.", "Choose if you have time. Otherwise just send SOS."))
                .foregroundStyle(Palette.soft)
            Panel { Choice(text: Category.sos.label, selected: chosen == .sos) { chosen = .sos } }
            ForEach(groups) { group in
                SectionTitle(group.name)
                Panel { ForEach(group.kinds, id: \.self) { c in Choice(text: c.label, selected: chosen == c) { chosen = c } } }
            }
            SectionTitle(tr("Πόσοι χρειάζεστε βοήθεια;", "How many of you need help?"))
            HStack { ForEach(1...6, id: \.self) { n in Pill(text: n == 6 ? "6+" : "\(n)", on: people == n) { people = people == n ? nil : n } } }
            Notice(text: tr("Η SIMA δεν ειδοποιεί το 112. Αν έχεις σήμα κινητής, κάλεσε το 112.",
                            "SIMA does not alert 112. If you have mobile signal, call 112."))
            BigButton(text: tr("Στείλε SOS", "Send SOS"), colour: Signal.sos) {
                engine.sendSos(chosen, people: people)
                done()
            }
        }
    }
}

struct Pill: View {
    let text: String
    let on: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(text).font(.headline).frame(maxWidth: .infinity, minHeight: 48)
                .foregroundStyle(on ? Palette.page : Palette.ink)
                .background(on ? Palette.ink : Palette.card).clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .shadow(color: .black.opacity(0.06), radius: 3, y: 1)
        }.buttonStyle(.plain)
    }
}

/// Our own open call: how far it got, stop it, then what helps people find you.
struct ActiveView: View {
    @EnvironmentObject var engine: Engine
    let close: () -> Void
    @State private var sms: SmsDraft?

    var body: some View {
        Page(title: tr("Σήμα ενεργό", "Signal on")) {
            if let sos = engine.prefs.sos {
                let own = engine.incidents.first { $0.id.value == sos.incidentId }
                if engine.prefs.drill { Notice(text: tr("Άσκηση: το σήμα σημειώνεται ως δοκιμή.", "Exercise: the signal is marked as a test.")) }
                VStack(alignment: .leading, spacing: 6) {
                    Text(receiptsText(own?.receipts ?? 0)).font(.title2.weight(.heavy))
                    Text(tr("Τα κινητά που το λαμβάνουν το δίνουν παρακάτω. Μείνε εκεί που είσαι αν είναι ασφαλές.",
                            "Phones that get it pass it on. Stay where you are if it is safe."))
                        .font(.callout)
                }.foregroundStyle(.white).card(Signal.sos)
                if let problem = BluetoothProblem.of(engine) { ProblemCard(problem: problem) }
                ForEach(Array((own?.reactions ?? []).enumerated()), id: \.offset) { _, r in
                    Notice(text: reactionText(r), colour: Signal.safe)
                }
                BigButton(text: tr("Είμαι καλά, σταμάτα το σήμα", "I am fine, stop my signal"), colour: Signal.safe) {
                    engine.cancelSos(.resolved); close()
                }
                Button(tr("Στάλθηκε κατά λάθος", "Sent by mistake")) { engine.cancelSos(.mistake); close() }
                    .frame(maxWidth: .infinity).padding(8).foregroundStyle(Palette.soft)

                SectionTitle(tr("Αν έχεις σήμα κινητής", "If you have mobile signal"))
                SoftButton(text: tr("Κλήση 112", "Call 112"), icon: "phone.fill", tint: Signal.sos) { call112() }
                if !engine.prefs.drill {
                    SoftButton(text: tr("SMS στο 112, με έτοιμο κείμενο", "Text 112, message ready"), icon: "message.fill") {
                        sms = SmsDraft(to: ["112"], body: engine.sms112Own())
                    }
                }
                if !engine.prefs.contacts.isEmpty {
                    SoftButton(text: tr("SMS στους δικούς μου", "Text my people"), icon: "person.2.fill") {
                        sms = SmsDraft(to: engine.prefs.contacts.map(\.number), body: engine.smsText())
                    }
                }
                ShareLink(item: engine.smsText()) {
                    Label(tr("Στείλε με άλλη εφαρμογή", "Send with another app"), systemImage: "square.and.arrow.up")
                        .font(.headline).frame(maxWidth: .infinity, minHeight: 56).foregroundStyle(Palette.ink)
                        .background(Palette.card).clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                }

                SectionTitle(tr("Βοήθησε να σε βρουν", "Help them find you"))
                Panel {
                    Text(tr("Σε ποιον όροφο είσαι;", "Which floor are you on?")).font(.headline)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack { ForEach(-2...10, id: \.self) { f in Pill(text: f == 0 ? tr("Ισόγ.", "G") : "\(f)", on: sos.floor == f) { engine.setFloor(f) }.frame(width: 64) } }
                    }
                    Text(tr("Πόσοι είστε;", "How many are you?")).font(.headline).padding(.top, 6)
                    HStack { ForEach(1...6, id: \.self) { n in Pill(text: n == 6 ? "6+" : "\(n)", on: sos.people == n) { engine.setPeople(n) } } }
                }
            } else {
                Notice(text: tr("Δεν έχεις ανοιχτό σήμα.", "You have no open signal."), colour: Signal.safe)
            }
        }
        .sheet(item: $sms) { d in MessageComposer(draft: d) }
    }

    private func reactionText(_ r: Reaction) -> String {
        switch r.status {
        case .onTheWay: tr("Κάποιος έρχεται", "Somebody is coming") + (r.etaMinutes.map { tr(", σε περίπου \($0) λεπτά", ", in about \($0) min") } ?? "")
        case .offering: tr("Κάποιος μπορεί να βοηθήσει", "Somebody can help")
        case .seen: tr("Κάποιος το είδε", "Somebody saw it")
        case .assisted: tr("Κάποιος λέει ότι βοήθησε", "Somebody says they helped")
        case .withdrawn: tr("Κάποιος δεν μπορεί τελικά να έρθει", "Somebody cannot come after all")
        }
    }
}

struct CallsView: View {
    @EnvironmentObject var engine: Engine
    let go: (Route) -> Void
    var body: some View {
        Page(title: tr("Σήματα κοντά", "Signals near")) {
            let list = engine.incidents.filter { !$0.mine && $0.cancelled == nil }
            if list.isEmpty { Text(tr("Κανένα σήμα αυτή τη στιγμή.", "No signals right now.")).foregroundStyle(Palette.soft) }
            ForEach(list, id: \.id) { i in
                Button { go(.incident(i.id)) } label: { IncidentRow(incident: i) }.buttonStyle(.plain)
            }
        }
    }
}

struct IncidentRow: View {
    @EnvironmentObject var engine: Engine
    let incident: Incident
    var body: some View {
        HStack(spacing: 14) {
            Circle().fill(signalColour(incident)).frame(width: 14, height: 14)
            VStack(alignment: .leading, spacing: 3) {
                Text(signalTitle(incident)).font(.headline).foregroundStyle(Palette.ink)
                Text(summary).font(.subheadline).foregroundStyle(Palette.soft)
            }
            Spacer()
            Image(systemName: "chevron.right").foregroundStyle(Palette.soft)
        }.card()
    }

    private var summary: String {
        var parts = [ageText(engine.now - incident.root.createdAt)]
        if let d = engine.distanceTo(incident.position) { parts.append(tr("περίπου ", "about ") + distanceText(d)) }
        parts.append(incident.direct ? tr("απευθείας", "direct") : tr("μέσω \(incident.hop) κινητών", "via \(incident.hop) phones"))
        return parts.joined(separator: " · ")
    }
}

func signalTitle(_ i: Incident) -> String {
    let prefix = i.root.drill ? tr("ΑΣΚΗΣΗ · ", "EXERCISE · ") : ""
    switch i.root.type {
    case .safe: return prefix + tr("Κάποιος είναι ασφαλής", "Somebody is safe")
    case .hazard: return prefix + tr("Κίνδυνος: ", "Danger: ") + (i.root.category?.label ?? "")
    default: return prefix + (i.root.category?.label ?? tr("Ζητά βοήθεια", "Asks for help"))
    }
}

func signalColour(_ i: Incident) -> Color {
    switch i.root.type {
    case .safe: Signal.safe
    case .hazard: Signal.hazard
    default: i.root.priority == .p0 ? Signal.sos : Signal.assist
    }
}

/// Somebody else's signal: where, how far, what they said, and what you can do.
struct IncidentView: View {
    @EnvironmentObject var engine: Engine
    let id: MessageId
    let go: (Route) -> Void
    @State private var sms: SmsDraft?

    var body: some View {
        Page(title: tr("Σήμα", "Signal")) {
            if let i = engine.incidents.first(where: { $0.id == id }) {
                Text(signalTitle(i)).font(.title2.weight(.heavy)).foregroundStyle(signalColour(i))
                if i.cancelled != nil { Notice(text: tr("Το σήμα έκλεισε από τον αποστολέα.", "The sender closed this signal."), colour: Signal.safe) }
                Panel {
                    Fact(name: tr("Στάλθηκε", "Sent"), value: clockTime(i.root.createdAt) + ", " + ageText(engine.now - i.root.createdAt))
                    if let p = i.position {
                        if let d = engine.distanceTo(p) {
                            let direction = engine.position.map { ", " + compass(Geo.bearing($0, p)) } ?? ""
                            Fact(name: tr("Απόσταση", "Distance"), value: tr("περίπου ", "about ") + distanceText(d) + direction)
                        }
                        Fact(name: tr("Ακρίβεια θέσης", "Location accuracy"),
                             value: "±" + (p.accuracyM < 950 ? tr("\(p.accuracyM) μ", "\(p.accuracyM) m") : distanceText(Double(p.accuracyM)))
                                + (i.root.approximate ? tr(", σκόπιμα κατά προσέγγιση", ", approximate on purpose") : ""))
                        Fact(name: tr("Τελευταία θέση", "Last position"), value: ageText(engine.now - p.time))
                    } else {
                        Fact(name: tr("Θέση", "Location"), value: tr("δεν δόθηκε", "not given"))
                    }
                    if let f = i.floor { Fact(name: tr("Όροφος", "Floor"), value: floorText(f)) }
                    if let n = i.people { Fact(name: tr("Άτομα", "People"), value: peopleText(n)) }
                    if let b = i.battery {
                        Fact(name: tr("Μπαταρία του κινητού", "Phone battery"), value: "\(b)%" + (b <= 15 ? tr(", σχεδόν άδεια", ", almost empty") : ""))
                    }
                    Fact(name: tr("Πώς έφτασε", "How it arrived"),
                         value: i.direct ? tr("απευθείας από τον αποστολέα", "directly from the sender") : tr("μέσω άλλων κινητών, \(i.hop) άλματα", "through other phones, \(i.hop) hops"))
                    Fact(name: tr("Λήγει", "Expires"), value: clockTime(i.expiresAt))
                }
                switch i.root.type {
                case .hazard:
                    Notice(text: tr("Ανεπιβεβαίωτη αναφορά. Το έστειλε κάποιος κοντά, δεν το έχει ελέγξει καμία αρχή.",
                                    "Unverified report. Somebody nearby sent it; no authority has checked it."))
                case .safe:
                    Notice(text: tr("Ίσχυε τη στιγμή που στάλθηκε. Δεν αποδεικνύει ότι ισχύει τώρα.",
                                    "It was true when it was sent. It does not prove that it is true now."), colour: Signal.safe)
                default:
                    if i.cancelled == nil, !i.mine { actions(i) }
                }
            } else {
                Text(tr("Το σήμα δεν υπάρχει πια.", "This signal is gone.")).foregroundStyle(Palette.soft)
            }
        }
        .onAppear { engine.lookAround() }
        .sheet(item: $sms) { d in MessageComposer(draft: d) }
    }

    @ViewBuilder private func actions(_ i: Incident) -> some View {
        let mine = i.reactions.last { $0.mine }?.status
        if i.root.category?.sensitive == true || i.root.category == .sos {
            Notice(text: tr("Δεν ξέρουμε τι συμβαίνει. Κάλεσε το 112. Μην πας μόνος και μην αντιμετωπίσεις κανέναν.",
                            "We do not know what is happening. Call 112. Do not go alone and do not confront anybody."))
        }
        if i.position != nil {
            BigButton(text: mine == .onTheWay ? tr("Είπες ότι έρχεσαι", "You said you are coming") : tr("Έρχομαι", "I am coming"),
                      colour: Signal.safe, enabled: mine != .onTheWay) { engine.respond(i, .onTheWay) }
            Text(tr("Το «Έρχομαι» στέλνει και τη θέση σου στον αποστολέα και σε όσους έχουν το σήμα.",
                    "“I am coming” also sends your location to the sender and to whoever has the signal."))
                .font(.footnote).foregroundStyle(Palette.soft)
        }
        if mine == .onTheWay { SoftButton(text: tr("Δεν μπορώ τελικά", "I cannot after all")) { engine.respond(i, .withdrawn) } }
        if mine == nil { SoftButton(text: tr("Το είδα", "I saw it"), icon: "eye") { engine.respond(i, .seen) } }
        if engine.sightings[UInt32(truncatingIfNeeded: i.id.value)] != nil {
            SoftButton(text: tr("Βρες το κινητό του", "Find their phone"), icon: "dot.radiowaves.left.and.right") { go(.find(i.id)) }
        }
        SectionTitle(tr("Αν έχεις σήμα κινητής", "If you have mobile signal"))
        SoftButton(text: tr("Κλήση 112", "Call 112"), icon: "phone.fill", tint: Signal.sos) { call112() }
        if !i.root.drill {
            SoftButton(text: tr("SMS στο 112 για αυτό το σήμα", "Text 112 about this signal"), icon: "message.fill") {
                sms = SmsDraft(to: ["112"], body: engine.sms112For(i))
            }
        }
    }
}

/// Hot and cold: the signal strength of the caller's phone, smoothed, for walking towards it.
struct FindView: View {
    @EnvironmentObject var engine: Engine
    let id: MessageId
    var body: some View {
        Page(title: tr("Βρες το κινητό", "Find the phone")) {
            let s = engine.sightings[UInt32(truncatingIfNeeded: id.value)]
            let rssi = s?.rssi ?? -100
            let level = min(1, max(0, (rssi + 95) / 55))
            ZStack {
                Circle().fill(Color(hue: 0.6 - 0.6 * level, saturation: 0.8, brightness: 0.95)).frame(width: 220, height: 220)
                Text(level > 0.75 ? tr("Πολύ κοντά", "Very close") : level > 0.45 ? tr("Κοντά", "Close") : level > 0.2 ? tr("Μακριά", "Far") : tr("Δεν ακούγεται", "Not heard"))
                    .font(.title.weight(.heavy)).foregroundStyle(.white)
            }.frame(maxWidth: .infinity).animation(.easeInOut, value: level)
            Notice(text: tr("Περπάτα αργά. Αν ζεσταίνει, πας σωστά. Τοίχοι και σώματα κρύβουν το σήμα: σταμάτα λίγα δευτερόλεπτα σε κάθε σημείο.",
                            "Walk slowly. Warmer means the right way. Walls and bodies hide the signal: pause a few seconds at each spot."))
        }
    }
}

struct SafeView: View {
    @EnvironmentObject var engine: Engine
    let close: () -> Void
    @State private var sharing: LocationSharing = .approximate
    var body: some View {
        Page(title: tr("Είμαι ασφαλής", "I am safe")) {
            if engine.prefs.sos != nil {
                Notice(text: tr("Το σήμα βοήθειάς σου είναι ακόμα ανοιχτό. Με αυτό το κουμπί σταματά, και οι γύρω μαθαίνουν ότι είσαι καλά.",
                                "Your call for help is still open. This button stops it, and people around learn that you are fine."))
            }
            Text(tr("Τα κοντινά κινητά μαθαίνουν ότι κάποιος στην περιοχή είναι καλά. Δεν στέλνεται το όνομά σου. Ισχύει για 6 ώρες.",
                    "Nearby phones learn that somebody in the area is fine. Your name is not sent. It lasts 6 hours."))
                .foregroundStyle(Palette.soft)
            SectionTitle(tr("Να σταλεί η θέση σου;", "Send your location?"))
            SharingChoices(sharing: $sharing)
            BigButton(text: engine.prefs.sos != nil ? tr("Είμαι ασφαλής, σταμάτα το σήμα", "I am safe, stop my signal") : tr("Είμαι ασφαλής", "I am safe"),
                      colour: Signal.safe) { engine.declareSafe(sharing); close() }
            if engine.prefs.safeId != nil {
                SoftButton(text: tr("Απόσυρε το «ασφαλής» που έστειλες", "Withdraw the “safe” you sent")) { engine.withdrawSafe(); close() }
            }
        }
    }
}

struct SharingChoices: View {
    @Binding var sharing: LocationSharing
    var body: some View {
        Panel {
            Choice(text: tr("Ακριβής θέση", "Exact location"), selected: sharing == .exact) { sharing = .exact }
            Choice(text: tr("Περίπου (περιοχή 1 χλμ)", "Approximate (1 km area)"), selected: sharing == .approximate) { sharing = .approximate }
            Choice(text: tr("Καθόλου θέση", "No location"), selected: sharing == .none) { sharing = .none }
        }
    }
}

struct HazardView: View {
    @EnvironmentObject var engine: Engine
    let close: () -> Void
    @State private var chosen: Category?
    var body: some View {
        Page(title: tr("Ανάφερε κίνδυνο", "Report a danger")) {
            Text(tr("Στέλνεται στα κοντινά κινητά ως ανεπιβεβαίωτη αναφορά, με τη θέση που βρίσκεσαι τώρα.",
                    "Goes to nearby phones as an unverified report, with your position right now.")).foregroundStyle(Palette.soft)
            Panel {
                ForEach([Category.fire, .flood, .collapse, .earthquake, .roadAccident, .other], id: \.self) { c in
                    Choice(text: c.label, selected: chosen == c) { chosen = c }
                }
            }
            let usable = engine.position.map { engine.now - $0.time < 1800 } ?? false
            if !usable { Text(tr("Περιμένω τη θέση σου. Χωρίς θέση, η αναφορά δεν βοηθά κανέναν.", "Waiting for your position. Without it the report helps nobody.")).font(.footnote).foregroundStyle(Palette.soft) }
            BigButton(text: tr("Στείλε την αναφορά", "Send the report"), colour: Signal.hazard, enabled: chosen != nil && usable) {
                if let chosen { engine.reportHazard(chosen); close() }
            }
        }
        .onAppear { engine.locator.request(seconds: 60) }
    }
}
