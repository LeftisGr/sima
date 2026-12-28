import Foundation
import SimaCore

/// The Objective-C runtime also has a type called Category; inside the app it always means the kind of call.
typealias Category = SimaCore.Category

/// Greek and English, side by side in the code as in the Android app (Lang.kt), so the two never drift apart.
enum Lang {
    /// nil follows the phone.
    static var choice: String? = nil
    static var greek: Bool {
        if let choice { return choice == "el" }
        return Locale.preferredLanguages.first?.hasPrefix("el") ?? true
    }
}

func tr(_ el: String, _ en: String) -> String { Lang.greek ? el : en }

extension Category {
    var label: String {
        switch self {
        case .none: ""
        case .sos: tr("Άμεση ανάγκη", "Urgent need")
        case .earthquake: tr("Σεισμός", "Earthquake")
        case .fire: tr("Φωτιά", "Fire")
        case .flood: tr("Πλημμύρα", "Flood")
        case .collapse: tr("Κατάρρευση κτιρίου", "Building collapse")
        case .trapped: tr("Εγκλωβισμός", "Trapped")
        case .evacuation: tr("Βοήθεια για εκκένωση", "Help to evacuate")
        case .cardiac: tr("Καρδιά ή αναπνοή", "Heart or breathing")
        case .injury: tr("Σοβαρός τραυματισμός", "Severe injury")
        case .unconscious: tr("Απώλεια αισθήσεων", "Unconscious")
        case .firstAid: tr("Πρώτες βοήθειες", "First aid")
        case .medicalHelp: tr("Ιατρική βοήθεια", "Medical help")
        case .domesticViolence: tr("Ενδοοικογενειακή βία", "Domestic violence")
        case .attack: tr("Επίθεση", "Attack")
        case .threat: tr("Απειλή", "Threat")
        case .danger: tr("Κίνδυνος", "Danger")
        case .stalking: tr("Παρακολούθηση", "Stalking")
        case .personalDanger: tr("Προσωπικός κίνδυνος", "Personal danger")
        case .missingPerson: tr("Αγνοούμενος", "Missing person")
        case .roadAccident: tr("Τροχαίο", "Road accident")
        case .water: tr("Νερό", "Water")
        case .food: tr("Τροφή", "Food")
        case .shelter: tr("Στέγη", "Shelter")
        case .other: tr("Κάτι άλλο", "Something else")
        }
    }
}

func floorText(_ f: Int) -> String {
    switch f {
    case ..<(-1): tr("Υπόγειο \(-f)", "Basement \(-f)")
    case -1: tr("Υπόγειο", "Basement")
    case 0: tr("Ισόγειο", "Ground floor")
    default: tr("\(f)ος όροφος", "Floor \(f)")
    }
}

func peopleText(_ n: Int) -> String {
    n >= 6 ? tr("6 ή περισσότερα άτομα", "6 or more people") : n == 1 ? tr("1 άτομο", "1 person") : tr("\(n) άτομα", "\(n) people")
}

func distanceText(_ m: Double) -> String {
    if m < 950 { let r = max(50, Int((m / 50).rounded()) * 50); return tr("\(r) μ", "\(r) m") }
    if m < 10_000 {
        let s = String(format: "%.1f", m / 1000)
        return (Lang.greek ? s.replacingOccurrences(of: ".", with: ",") : s) + tr(" χλμ", " km")
    }
    return "\(Int((m / 1000).rounded()))" + tr(" χλμ", " km")
}

func compass(_ bearing: Double) -> String {
    let i = Int((bearing + 22.5) / 45) % 8
    return (Lang.greek ? ["βόρεια", "βορειοανατολικά", "ανατολικά", "νοτιοανατολικά", "νότια", "νοτιοδυτικά", "δυτικά", "βορειοδυτικά"]
        : ["north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"])[i]
}

func ageText(_ seconds: Int64) -> String {
    switch seconds {
    case ..<60: tr("μόλις τώρα", "just now")
    case ..<3600: tr("πριν από \(seconds / 60) λεπ.", "\(seconds / 60) min ago")
    default: tr("πριν από \(seconds / 3600) ώρ.", "\(seconds / 3600) h ago")
    }
}

func clockTime(_ t: Int64) -> String {
    let f = DateFormatter()
    f.dateFormat = "HH:mm"
    return f.string(from: Date(timeIntervalSince1970: TimeInterval(t)))
}

func nearbyText(_ n: Int) -> String {
    n == 0 ? tr("Κανένα κινητό με SIMA κοντά", "No phone with SIMA near")
        : n == 1 ? tr("1 κινητό με SIMA κοντά", "1 phone with SIMA near") : tr("\(n) κινητά με SIMA κοντά", "\(n) phones with SIMA near")
}
