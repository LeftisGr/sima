import Foundation
import SimaCore
import UIKit

enum RadioState { case starting, on, off, unauthorized, unsupported }

/// The whole app behind the screens, the twin of Engine.kt. Everything runs on the main thread: RelayNode is not
/// thread safe, so the radios deliver their events there too, and so do the screens.
final class Engine: ObservableObject {
    static let shared = Engine()

    @Published private(set) var prefs: Prefs
    @Published private(set) var incidents: [Incident] = []
    @Published private(set) var nearby = 0
    @Published private(set) var position: Position?
    @Published private(set) var bluetooth: RadioState = .starting
    @Published private(set) var now = Engine.clock
    /// Smoothed signal strength of open calls for help heard nearby, by the low 32 bits of their id.
    @Published private(set) var sightings: [UInt32: (rssi: Double, at: Date)] = [:]

    let node = RelayNode()
    let locator = Locator()
    private var ble: BleTransport?
    private var lan: LanTransport?
    private var timer: Timer?
    private var saveDue = false
    private var notified = Set<MessageId>()
    private var lastShared: Position?
    private var lastSharedAt: Int64 = 0
    private var lastBattery: Int?
    private var lastBatteryAt: Int64 = 0

    static var clock: Int64 { Int64(Date().timeIntervalSince1970) }

    private init() {
        prefs = Store.loadPrefs()
        Lang.choice = prefs.language
        if let saved = Store.loadNode() { node.restore(saved, now: Self.clock) }
        UIDevice.current.isBatteryMonitoringEnabled = true
        // Calls that were already here when the app started are not news.
        notified = Set(node.incidents(Self.clock).map(\.id))
        node.onChange = { [weak self] in self?.changed() }
        node.onNew = { [weak self] m, _ in self?.arrived(m) }
        locator.onChange = { [weak self] in self?.onPosition() }
        // Not before the first screen: creating the Bluetooth managers is what makes iOS ask for permission.
        if prefs.meshOn && prefs.onboarded { startRadios() }
        if prefs.sos != nil { locator.request(seconds: 0, following: true) }
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            self?.pulse()
        }
        refresh()
    }

    // MARK: time and state

    /// Once a second in the foreground, and on every radio event in the background.
    func pulse() {
        now = Self.clock
        node.tick(now)
        nearby = (ble?.nearby ?? 0) + (lan?.peers ?? 0)
        sightings = sightings.filter { Date().timeIntervalSince($0.value.at) < 60 }
        if saveDue { saveDue = false; Store.save(node: node.snapshot()) }
    }

    private func changed() {
        saveDue = true
        refresh()
        ble?.kick()
        lan?.kick()
    }

    private func refresh() {
        now = Self.clock
        incidents = node.incidents(now)
        position = locator.last
        // Our call was cancelled elsewhere, or expired: the screen must not keep saying it is out.
        if let id = prefs.sos?.incidentId, !incidents.contains(where: { $0.id.value == id && $0.cancelled == nil }) { endSos() }
    }

    private func arrived(_ m: Message) {
        guard m.type == .incident, !notified.contains(m.id) else { return }
        notified.insert(m.id)
        guard let i = node.incidents(Self.clock).first(where: { $0.id == m.id }), !i.mine, i.cancelled == nil else { return }
        Notifier.callForHelp(i, distance: distanceTo(i.position))
        UINotificationFeedbackGenerator().notificationOccurred(.warning)
    }

    var battery: Int {
        let level = UIDevice.current.batteryLevel
        return level < 0 ? 100 : Int((level * 100).rounded())
    }

    func distanceTo(_ p: Position?) -> Double? {
        guard let p, let me = locator.last else { return nil }
        return Geo.distanceM(me, p)
    }

    private func recentPosition() -> Position? {
        guard let p = locator.last, Self.clock - p.time < 600 else { return nil }
        return p
    }

    private func change(_ edit: (inout Prefs) -> Void) {
        var p = prefs
        edit(&p)
        guard p != prefs else { return }
        prefs = p
        Store.save(p)
    }

    // MARK: radios

    private func startRadios() {
        if ble == nil {
            ble = BleTransport(node: node, clock: { Engine.clock })
            ble?.onState = { [weak self] s in self?.bluetooth = s }
            ble?.onEvent = { [weak self] in self?.pulse() }
            ble?.onSighting = { [weak self] sos, rssi in self?.sighted(sos, rssi) }
            ble?.findable = { [weak self] in self?.findableSos() }
        }
        if lan == nil {
            lan = LanTransport(node: node, clock: { Engine.clock })
            lan?.onEvent = { [weak self] in self?.pulse() }
        }
        ble?.start()
        lan?.start()
    }

    private func stopRadios() {
        ble?.stop()
        lan?.stop()
        bluetooth = .off
        nearby = 0
    }

    func setMesh(_ on: Bool) {
        change { $0.meshOn = on }
        on ? startRadios() : stopRadios()
    }

    // MARK: asking for help

    func sendSos(_ category: Category = .sos, people: Int? = nil) {
        guard prefs.sos == nil else { return }
        let t = Self.clock
        guard let m = try? node.create(.incident, category, now: t, position: recentPosition(), sharing: prefs.sharing,
                                       drill: prefs.drill, people: people, battery: battery) else { return }
        lastShared = m.position
        lastSharedAt = m.position == nil ? 0 : t
        lastBattery = battery
        lastBatteryAt = t
        change { $0.sos = ActiveSos(incidentId: m.id.value, category: category.rawValue, sharing: $0.sharing, startedAt: t, people: people) }
        locator.request(seconds: 0, following: true)
        UINotificationFeedbackGenerator().notificationOccurred(.success)
    }

    func cancelSos(_ reason: CancelReason) {
        if let id = prefs.sos?.incidentId { _ = try? node.cancel(MessageId(id), reason, now: Self.clock) }
        endSos()
    }

    private func endSos() {
        guard prefs.sos != nil else { return }
        change { $0.sos = nil }
        locator.stopFollowing()
        lastShared = nil
        lastBattery = nil
    }

    func setFloor(_ floor: Int) {
        guard let sos = prefs.sos else { return }
        if let id = sos.incidentId { _ = try? node.update(MessageId(id), position: nil, sharing: sos.sharing, now: Self.clock, floor: floor) }
        change { $0.sos?.floor = floor }
    }

    func setPeople(_ people: Int) {
        guard let sos = prefs.sos else { return }
        if let id = sos.incidentId { _ = try? node.update(MessageId(id), position: nil, sharing: sos.sharing, now: Self.clock, people: people) }
        change { $0.sos?.people = people }
    }

    /// "I am safe" also ends an open call for help: the two must never disagree.
    func declareSafe(_ sharing: LocationSharing) {
        if prefs.sos != nil { cancelSos(.resolved) }
        if let old = prefs.safeId { _ = try? node.cancel(MessageId(old), .byAuthor, now: Self.clock) }
        let m = try? node.create(.safe, .none, now: Self.clock, position: recentPosition(), sharing: sharing, drill: prefs.drill)
        change { $0.safeId = m?.id.value }
    }

    func withdrawSafe() {
        if let old = prefs.safeId { _ = try? node.cancel(MessageId(old), .byAuthor, now: Self.clock) }
        change { $0.safeId = nil }
    }

    func reportHazard(_ category: Category) {
        _ = try? node.create(.hazard, category, now: Self.clock, position: recentPosition(), sharing: .exact, drill: prefs.drill)
    }

    /// A helper's answer. "On the way" carries where the helper is, and says so on the screen.
    func respond(_ i: Incident, _ status: ResponseStatus, eta: Int? = nil) {
        let p = status == .onTheWay ? recentPosition() : nil
        _ = try? node.respond(i.id, status, now: Self.clock, eta: eta, position: p)
    }

    /// Fresh position when someone opens another person's call or the map, for distance and direction.
    func lookAround() {
        guard prefs.sos == nil else { return }
        if locator.last == nil || Self.clock - locator.last!.time > 120 { locator.request(seconds: 60) }
    }

    // MARK: following our own call

    private func onPosition() {
        position = locator.last
        guard let sos = prefs.sos, let id = sos.incidentId else { return }
        let t = Self.clock
        if let p = locator.last, sos.sharing != .none, worthSending(p, t), let shared = p.shared(sos.sharing), shared != lastShared,
           (try? node.update(MessageId(id), position: p, sharing: sos.sharing, now: t, battery: battery)) != nil {
            lastShared = shared
            lastSharedAt = t
            lastBattery = battery
            lastBatteryAt = t
        }
        // Rescuers plan by the battery: tell them when it has dropped by ten points, at most every ten minutes.
        let told = lastBattery ?? battery
        if told - battery >= 10, t - lastBatteryAt >= 600,
           (try? node.update(MessageId(id), position: nil, sharing: sos.sharing, now: t, battery: battery)) != nil {
            lastBattery = battery
            lastBatteryAt = t
        }
    }

    private func worthSending(_ p: Position, _ t: Int64) -> Bool {
        guard let old = lastShared else { return true }
        if t - lastSharedAt < 60 { return false }
        let moved = Geo.distanceM(old, p)
        return moved > Double(max(100, old.accuracyM)) || p.accuracyM * 2 < old.accuracyM || (moved > 30 && t - lastSharedAt > 600)
    }

    // MARK: finding a phone by its signal

    /// Somebody in personal danger is never made findable: the person they fear may be the one looking.
    private func findableSos() -> UInt32? {
        guard let sos = prefs.sos, let id = sos.incidentId, Category(rawValue: sos.category)?.sensitive != true else { return nil }
        return UInt32(truncatingIfNeeded: id)
    }

    private func sighted(_ sos: UInt32, _ rssi: Int) {
        let old = sightings[sos].flatMap { Date().timeIntervalSince($0.at) < 10 ? $0.rssi : nil }
        // Single readings jump by 10 dB or more. A running average shows the trend a person can follow.
        sightings[sos] = (old.map { $0 * 0.7 + Double(rssi) * 0.3 } ?? Double(rssi), Date())
    }

    // MARK: texts

    /// The category worth naming in a text: not the general one, and never a sensitive one.
    private func specific(_ sos: ActiveSos?) -> Category? {
        guard let code = sos?.category, let c = Category(rawValue: code), c != .sos, !c.sensitive else { return nil }
        return c
    }

    func smsText() -> String {
        let sos = prefs.sos
        var s = prefs.drill ? tr("ΔΟΚΙΜΗ, δεν είναι πραγματικό. ", "TEST, not real. ") : ""
        let category = specific(sos)
        s += tr("Χρειάζομαι βοήθεια", "I need help") + (category.map { " (" + $0.label + ")" } ?? "") + "."
        if let f = sos?.floor { s += " " + floorText(f) + "." }
        if let n = sos?.people { s += " " + peopleText(n) + "." }
        if let p = locator.last, (sos?.sharing ?? prefs.sharing) != .none {
            s += " " + Geo.mapLink(p) + " ±\(p.accuracyM)" + tr("μ ", "m ") + clockTime(p.time)
        }
        return s
    }

    /// For an SMS to 112 that the person sends themselves. 112 in Greece takes SMS and locates the phone.
    func sms112Own() -> String {
        let sos = prefs.sos
        let category = specific(sos)
        var s = tr("Χρειάζομαι βοήθεια", "I need help") + (category.map { ": " + $0.label } ?? "") + ". "
        if let f = sos?.floor { s += floorText(f) + ". " }
        if let n = sos?.people { s += peopleText(n) + ". " }
        if let p = locator.last {
            s += tr("Θέση: ", "Location: ") + Geo.mapLink(p) + " ±\(p.accuracyM)" + tr("μ, ", "m, ") + clockTime(p.time) + ". "
        }
        return s + tr("Από την εφαρμογή SIMA.", "From the SIMA app.")
    }

    /// For a helper who tells 112 about someone else's call. Says plainly that it is second-hand.
    func sms112For(_ i: Incident) -> String {
        var s = tr("Η εφαρμογή SIMA μου έδειξε ότι κάποιος κοντά μου ζητά βοήθεια. Δεν μπορώ να το επιβεβαιώσω. ",
                   "The SIMA app showed me that somebody near me is asking for help. I cannot confirm it. ")
        if let c = i.root.category, c != .sos, !c.sensitive { s += tr("Τι: ", "What: ") + c.label + ". " }
        if let p = i.position {
            s += tr("Θέση του: ", "Their location: ") + Geo.mapLink(p)
            s += i.root.approximate ? tr(", περιοχή περίπου 1 χλμ", ", area of about 1 km") : " ±\(p.accuracyM)" + tr("μ", "m")
            s += ", " + clockTime(p.time) + ". "
        }
        if let f = i.floor { s += floorText(f) + ". " }
        if let n = i.people { s += peopleText(n) + ". " }
        return s + tr("Στάλθηκε ", "Sent at ") + clockTime(i.root.createdAt) + "."
    }

    // MARK: settings

    func finishOnboarding() {
        change { $0.onboarded = true }
        if prefs.meshOn { startRadios() }
    }
    func setDrill(_ on: Bool) { change { $0.drill = on } }
    func setSharing(_ s: LocationSharing) { change { $0.sharing = s } }
    func setLanguage(_ code: String?) {
        Lang.choice = code
        change { $0.language = code }
        objectWillChange.send()
    }
    func addContact(_ c: Contact) { change { p in if !p.contacts.contains(c) { p.contacts.append(c) } } }
    func removeContact(_ c: Contact) { change { $0.contacts.removeAll { $0 == c } } }

    /// Deletes everything on this phone: settings, contacts and every signal held, own calls included.
    func eraseAll() {
        Store.wipe()
        node.restore(RelayNode().snapshot(), now: Self.clock)
        locator.stopFollowing()
        prefs = Prefs()
        Lang.choice = nil
        notified = []
        refresh()
    }
}
