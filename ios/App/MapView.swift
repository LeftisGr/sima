import MapLibre
import SimaCore
import SwiftUI

/// The offline map of Greece that ships inside the app (the same greece.pmtiles and fonts as on Android), with every
/// signal as a coloured dot and our own position as a blue one.
struct SignalMap: UIViewRepresentable {
    let incidents: [Incident]
    let me: Position?
    /// Changes to it move the camera to our position.
    var recentre: Int = 0
    var onTap: (Incident) -> Void = { _ in }
    @Environment(\.colorScheme) var scheme

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MLNMapView {
        let map = MLNMapView(frame: .zero, styleURL: MapStyle.file(dark: scheme == .dark))
        map.delegate = context.coordinator
        map.logoView.isHidden = true
        map.attributionButton.isHidden = true
        map.minimumZoomLevel = 4
        map.maximumZoomLevel = 16
        map.setCenter(CLLocationCoordinate2D(latitude: 38.6, longitude: 23.6), zoomLevel: 5.3, animated: false)
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let c = context.coordinator
        c.parent = self
        if c.dark != (scheme == .dark) {
            c.dark = scheme == .dark
            map.styleURL = MapStyle.file(dark: c.dark)
        }
        c.draw(map)
        if let me, !c.centred || c.recentre != recentre {
            c.centred = true
            c.recentre = recentre
            map.setCenter(CLLocationCoordinate2D(latitude: me.lat, longitude: me.lon), zoomLevel: 14, animated: true)
        }
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        var parent: SignalMap
        var dark = false
        var centred = false
        var recentre = 0
        private var shown: [String: MLNPointAnnotation] = [:]
        private var byId: [String: Incident] = [:]

        init(_ parent: SignalMap) { self.parent = parent }

        func draw(_ map: MLNMapView) {
            var wanted: [String: (CLLocationCoordinate2D, String)] = [:]
            byId = [:]
            for i in parent.incidents where i.cancelled == nil {
                guard let p = i.position else { continue }
                wanted[i.id.description] = (CLLocationCoordinate2D(latitude: p.lat, longitude: p.lon), kind(i))
                byId[i.id.description] = i
            }
            if let me = parent.me { wanted["me"] = (CLLocationCoordinate2D(latitude: me.lat, longitude: me.lon), "me") }
            for (key, a) in shown where wanted[key] == nil || a.subtitle != wanted[key]!.1 {
                map.removeAnnotation(a)
                shown[key] = nil
            }
            for (key, (at, kind)) in wanted {
                if let a = shown[key] { a.coordinate = at; continue }
                let a = MLNPointAnnotation()
                a.coordinate = at
                a.title = key
                a.subtitle = kind
                shown[key] = a
                map.addAnnotation(a)
            }
        }

        private func kind(_ i: Incident) -> String {
            switch i.root.type {
            case .safe: "safe"
            case .hazard: "hazard"
            default: i.root.priority == .p0 ? "sos" : "assist"
            }
        }

        func mapView(_ map: MLNMapView, viewFor annotation: MLNAnnotation) -> MLNAnnotationView? {
            guard let kind = annotation.subtitle ?? nil else { return nil }
            let view = map.dequeueReusableAnnotationView(withIdentifier: kind) ?? Dot(kind)
            return view
        }

        func mapView(_ map: MLNMapView, didSelect annotation: MLNAnnotation) {
            map.deselectAnnotation(annotation, animated: false)
            if let key = annotation.title ?? nil, let i = byId[key] { parent.onTap(i) }
        }

        func mapView(_ map: MLNMapView, annotationCanShowCallout annotation: MLNAnnotation) -> Bool { false }
    }

    final class Dot: MLNAnnotationView {
        init(_ kind: String) {
            super.init(reuseIdentifier: kind)
            let size: CGFloat = kind == "me" ? 18 : 22
            frame = CGRect(x: 0, y: 0, width: size, height: size)
            let colour: UIColor = switch kind {
            case "me": UIColor(Signal.me)
            case "safe": UIColor(Signal.safe)
            case "hazard": UIColor(Signal.hazard)
            case "assist": UIColor(Signal.assist)
            default: UIColor(Signal.sos)
            }
            backgroundColor = colour
            layer.cornerRadius = size / 2
            layer.borderWidth = 3
            layer.borderColor = UIColor.white.cgColor
            layer.shadowColor = UIColor.black.cgColor
            layer.shadowOpacity = 0.25
            layer.shadowRadius = 3
            layer.shadowOffset = CGSize(width: 0, height: 1)
            if kind == "me" {
                let halo = CALayer()
                halo.frame = bounds.insetBy(dx: -15, dy: -15)
                halo.cornerRadius = halo.frame.width / 2
                halo.backgroundColor = colour.withAlphaComponent(0.18).cgColor
                layer.insertSublayer(halo, at: 0)
            }
        }

        required init?(coder: NSCoder) { fatalError() }
    }
}

/// The text "© OpenStreetMap", which the map data's licence requires wherever the map shows.
struct Attribution: View {
    var body: some View {
        Text("© OpenStreetMap").font(.caption2).padding(.horizontal, 6).padding(.vertical, 2)
            .background(.white.opacity(0.75)).clipShape(Capsule()).foregroundStyle(.black.opacity(0.7))
    }
}

/// A MapLibre style whose every source, font and layer lives in the app, the twin of MapStyle in Maps.kt (base map
/// only: the regional street maps are an Android feature for now).
enum MapStyle {
    static func file(dark: Bool) -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(dark ? "style-dark.json" : "style-light.json")
        if let data = try? JSONSerialization.data(withJSONObject: json(dark: dark)) { try? data.write(to: url) }
        return url
    }

    private struct Colours {
        let water, land, green, urban, road, mainRoad, highway, border, text, halo: String
    }

    private static let light = Colours(water: "#a9cbe0", land: "#f4f1ea", green: "#dbe7cf", urban: "#ebe6dc", road: "#ffffff",
                                       mainRoad: "#fbe3a5", highway: "#f2b85c", border: "#9a8f9f", text: "#33302c", halo: "#ffffff")
    private static let darkColours = Colours(water: "#16252f", land: "#22262a", green: "#263129", urban: "#2a2e33", road: "#454b52",
                                             mainRoad: "#6b5d3c", highway: "#8f6f35", border: "#7b7484", text: "#e8e4dc", halo: "#14171a")

    static func json(dark: Bool) -> [String: Any] {
        let c = dark ? darkColours : light
        let base = Bundle.main.path(forResource: "greece", ofType: "pmtiles") ?? ""
        func kinds(_ k: String...) -> [Any] {
            let head: [Any] = ["in", "kind"]
            return head + k.map { $0 as Any }
        }
        func widths(_ stops: Double...) -> [Any] {
            let head: [Any] = ["interpolate", ["exponential", 1.6] as [Any], ["zoom"]]
            return head + stops.map { $0 as Any }
        }
        func fill(_ id: String, _ from: String, _ colour: String, _ filter: [Any]? = nil) -> [String: Any] {
            var l: [String: Any] = ["id": id, "type": "fill", "source": "base", "source-layer": from, "paint": ["fill-color": colour]]
            if let filter { l["filter"] = filter }
            return l
        }
        func line(_ id: String, _ from: String, _ colour: String, _ width: Any, _ filter: [Any]? = nil, zoom: Double = 0) -> [String: Any] {
            var l: [String: Any] = ["id": id, "type": "line", "source": "base", "source-layer": from, "minzoom": zoom,
                                    "layout": ["line-cap": "round", "line-join": "round"],
                                    "paint": ["line-color": colour, "line-width": width]]
            if let filter { l["filter"] = filter }
            return l
        }
        let name: [Any] = ["coalesce", ["get", Lang.greek ? "name:el" : "name:en"], ["get", "name"]]
        func text(_ id: String, _ size: Any, _ filter: [Any], zoom: Double, font: String) -> [String: Any] {
            ["id": id, "type": "symbol", "source": "base", "source-layer": "places", "minzoom": zoom, "filter": filter,
             "layout": ["text-field": name, "text-font": [font], "text-size": size, "text-max-width": 8,
                        "symbol-sort-key": ["get", "min_zoom"]],
             "paint": ["text-color": c.text, "text-halo-color": c.halo, "text-halo-width": 1.4]]
        }
        let layers: [[String: Any]] = [
            ["id": "background", "type": "background", "paint": ["background-color": c.water]],
            fill("earth", "earth", c.land),
            fill("green", "landuse", c.green, kinds("park", "forest", "wood", "nature_reserve", "national_park", "grass", "garden", "protected_area")),
            fill("urban", "landuse", c.urban, kinds("residential", "industrial", "commercial", "hospital", "school", "university")),
            fill("water", "water", c.water, ["==", "$type", "Polygon"]),
            line("river", "water", c.water, widths(8, 0.5, 14, 2.5), ["==", "$type", "LineString"]),
            line("minor", "roads", c.road, widths(11, 0.5, 14, 2.5, 18, 14), kinds("minor_road"), zoom: 11),
            line("main", "roads", c.mainRoad, widths(7, 0.6, 12, 2.5, 18, 18), kinds("major_road")),
            line("highway", "roads", c.highway, widths(5, 0.8, 12, 4, 18, 22), kinds("highway")),
            line("border", "boundaries", c.border, 1.0, kinds("country")),
            text("place", widths(5, 11, 9, 14, 14, 19), kinds("locality"), zoom: 5, font: "m"),
            text("country", 13, kinds("country"), zoom: 3, font: "m").merging(["maxzoom": 7.0]) { $1 },
        ]
        return [
            "version": 8,
            "glyphs": "asset://glyphs/{fontstack}/{range}.pbf",
            "sources": ["base": ["type": "vector", "url": "pmtiles://file://" + base, "attribution": "© OpenStreetMap"]],
            "layers": layers,
        ]
    }
}
