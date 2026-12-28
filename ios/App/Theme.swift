import SwiftUI

/// The look of the Android app (Ui.kt): white cards with a soft shadow on a pale grey, one colour per kind of signal.
enum Signal {
    static let sos = Color(hex: 0xE03131)
    static let assist = Color(hex: 0xEE7D1C)
    static let hazard = Color(hex: 0x7048E8)
    static let safe = Color(hex: 0x1F9D57)
    static let me = Color(hex: 0x1F6FD6)
}

enum Palette {
    static let ink = Color(light: 0x0F2536, dark: 0xE8EEF3)
    static let page = Color(light: 0xF1F4F7, dark: 0x0B1117)
    static let card = Color(light: 0xFFFFFF, dark: 0x151E26)
    static let soft = Color(light: 0x5B6B78, dark: 0x9AA8B4)
    static let chip = Color(light: 0xE3EAF1, dark: 0x22303B)
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 0xff) / 255, green: Double(hex >> 8 & 0xff) / 255, blue: Double(hex & 0xff) / 255)
    }

    init(light: UInt32, dark: UInt32) {
        self.init(UIColor { t in
            let h = t.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat(h >> 16 & 0xff) / 255, green: CGFloat(h >> 8 & 0xff) / 255, blue: CGFloat(h & 0xff) / 255, alpha: 1)
        })
    }
}

struct Card: ViewModifier {
    var colour: Color = Palette.card
    func body(content: Content) -> some View {
        content.padding(20).frame(maxWidth: .infinity, alignment: .leading)
            .background(colour).clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .shadow(color: .black.opacity(0.07), radius: 8, y: 3)
    }
}

extension View {
    func card(_ colour: Color = Palette.card) -> some View { modifier(Card(colour: colour)) }
}

struct Panel<Content: View>: View {
    var colour: Color = Palette.card
    @ViewBuilder var content: Content
    var body: some View { VStack(alignment: .leading, spacing: 8) { content }.card(colour) }
}

struct BigButton: View {
    let text: String
    var colour: Color = Palette.ink
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(text).font(.headline).multilineTextAlignment(.center).frame(maxWidth: .infinity, minHeight: 60)
                .foregroundStyle(colour == Palette.ink ? Palette.page : .white)
                .background(enabled ? colour : colour.opacity(0.35)).clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .shadow(color: colour.opacity(0.25), radius: 6, y: 3)
        }.disabled(!enabled)
    }
}

struct SoftButton: View {
    let text: String
    var icon: String? = nil
    var tint: Color = Palette.ink
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                if let icon { Image(systemName: icon).foregroundStyle(tint) }
                Text(text).font(.headline).foregroundStyle(Palette.ink)
            }.frame(maxWidth: .infinity, minHeight: 56).background(Palette.card)
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .shadow(color: .black.opacity(0.08), radius: 6, y: 2)
        }
    }
}

struct Notice: View {
    let text: String
    var colour: Color = Signal.assist
    var body: some View {
        Text(text).font(.callout).foregroundStyle(Palette.ink).padding(16).frame(maxWidth: .infinity, alignment: .leading)
            .background(colour.opacity(0.13)).clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

struct SectionTitle: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.title3.weight(.bold)).foregroundStyle(Palette.ink).padding(.top, 8) }
}

struct Fact: View {
    let name: String, value: String
    var body: some View {
        HStack(alignment: .top) {
            Text(name).foregroundStyle(Palette.soft)
            Spacer(minLength: 12)
            Text(value).multilineTextAlignment(.trailing).foregroundStyle(Palette.ink)
        }.font(.callout)
    }
}

/// A page with a round back button and a big title, scrolling, as on Android.
struct Page<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) { content }.padding(.horizontal, 18).padding(.bottom, 40)
        }
        .background(Palette.page.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.large)
    }
}

struct Choice: View {
    let text: String
    let selected: Bool
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack {
                Text(text).foregroundStyle(Palette.ink)
                Spacer()
                Image(systemName: selected ? "largecircle.fill.circle" : "circle").foregroundStyle(selected ? Palette.ink : Palette.soft)
            }.padding(.vertical, 10).contentShape(Rectangle())
        }.buttonStyle(.plain)
    }
}
