import CoreLocation
import SimaCore
import UserNotifications

/// GPS. Asked only "while using": an open call for help keeps it running in the background (the blue pill in the
/// status bar shows it), and nothing else ever does.
final class Locator: NSObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private(set) var last: Position?
    var onChange: () -> Void = {}
    private var stopAt: Date?

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.pausesLocationUpdatesAutomatically = false
    }

    var status: CLAuthorizationStatus { manager.authorizationStatus }
    var permitted: Bool { status == .authorizedWhenInUse || status == .authorizedAlways }
    var precise: Bool { manager.accuracyAuthorization == .fullAccuracy }
    var enabled: Bool { CLLocationManager.locationServicesEnabled() }

    func ask() { manager.requestWhenInUseAuthorization() }
    func askPrecise() { manager.requestTemporaryFullAccuracyAuthorization(withPurposeKey: "sos") }

    /// Looks for a position for a while. [following] keeps going in the background, for an open call for help.
    func request(seconds: TimeInterval, following: Bool = false) {
        guard permitted else { return }
        manager.allowsBackgroundLocationUpdates = following
        manager.showsBackgroundLocationIndicator = following
        stopAt = following ? nil : Date().addingTimeInterval(seconds)
        manager.startUpdatingLocation()
    }

    func stopFollowing() {
        manager.allowsBackgroundLocationUpdates = false
        manager.stopUpdatingLocation()
    }

    func locationManager(_ m: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let l = locations.last, l.horizontalAccuracy >= 0 else { return }
        let p = Position(lat: l.coordinate.latitude, lon: l.coordinate.longitude, accuracyM: Int(l.horizontalAccuracy.rounded()),
                         time: Int64(l.timestamp.timeIntervalSince1970))
        if last == nil || p.accuracyM <= (last!.accuracyM) * 2 || p.time - last!.time > 60 { last = p }
        if let stopAt, Date() > stopAt, l.horizontalAccuracy < 50 { m.stopUpdatingLocation() }
        onChange()
    }

    func locationManagerDidChangeAuthorization(_ m: CLLocationManager) {
        if permitted { request(seconds: 120) }
        onChange()
    }

    func locationManager(_ m: CLLocationManager, didFailWithError error: Error) {}
}

enum Geo {
    static func distanceM(_ a: Position, _ b: Position) -> Double {
        CLLocation(latitude: a.lat, longitude: a.lon).distance(from: CLLocation(latitude: b.lat, longitude: b.lon))
    }

    static func bearing(_ a: Position, _ b: Position) -> Double {
        let (f1, f2) = (a.lat * .pi / 180, b.lat * .pi / 180)
        let dl = (b.lon - a.lon) * .pi / 180
        let y = sin(dl) * cos(f2), x = cos(f1) * sin(f2) - sin(f1) * cos(f2) * cos(dl)
        return (atan2(y, x) * 180 / .pi + 360).truncatingRemainder(dividingBy: 360)
    }

    static func mapLink(_ p: Position) -> String { String(format: "https://osm.org/?mlat=%.5f&mlon=%.5f", p.lat, p.lon) }
}

/// Local notifications only: nothing goes through Apple's push servers.
enum Notifier {
    static func ask() { UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { _, _ in } }

    static func allowed(_ done: @escaping (Bool) -> Void) {
        UNUserNotificationCenter.current().getNotificationSettings { s in
            DispatchQueue.main.async { done(s.authorizationStatus == .authorized || s.authorizationStatus == .provisional) }
        }
    }

    static func callForHelp(_ i: Incident, distance: Double?) {
        let c = UNMutableNotificationContent()
        c.title = (i.root.drill ? tr("ΑΣΚΗΣΗ · ", "EXERCISE · ") : "") + tr("Κάποιος κοντά ζητά βοήθεια", "Somebody nearby asks for help")
        var body = i.root.category?.label ?? ""
        if let distance { body += (body.isEmpty ? "" : " · ") + tr("περίπου ", "about ") + distanceText(distance) }
        c.body = body
        // A critical alert would ring through silent mode, but needs a permission Apple grants case by case.
        c.sound = .default
        c.interruptionLevel = .timeSensitive
        c.threadIdentifier = "help"
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: i.id.description, content: c, trigger: nil))
    }

    static func withdraw(_ id: MessageId) {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [id.description])
    }
}
