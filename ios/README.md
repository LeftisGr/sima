# SIMA για iPhone

**Κατάσταση (28 Δεκ. 2026): χτίζεται, δεν έχει δοκιμαστεί.** Το `.github/workflows/ios.yml` περνά στους Mac του GitHub:
οι 8 έλεγχοι του πυρήνα και το χτίσιμο για τον προσομοιωτή (BUILD SUCCEEDED). Οι ίδιοι έλεγχοι τρέχουν και σε Linux
(`core-linux.yml`). Δεν έχει ανοίξει ποτέ σε προσομοιωτή ή iPhone, ούτε έχει μιλήσει με Android. Για το App
Store και το TestFlight χωρίς Mac: `APP_STORE.md`.

| Κομμάτι | Τι κάνει |
|---|---|
| `SimaCore/Wire.swift` | Μορφή μηνύματος, υπογραφές, όροφος, άτομα, μπαταρία, όπως PROTOCOL.md |
| `SimaCore/RelayNode.swift` | Αποθήκευση, αναμετάδοση, αποδείξεις, ενημερώσεις θέσης, ακύρωση, αποθήκευση σε bytes |
| `SimaCore/SyncSession.swift` | Ανταλλαγή μεταξύ δύο κινητών |
| `SimaCore/Beacon.swift` | Διαβάζει το beacon της Android (νέα και παλιά μορφή), μετρά κινητά, αποφασίζει πότε καλεί |
| `SimaCore/Tests` | Μηνύματα του Kotlin (`docs/vectors.json`), bytes του beacon, αλυσίδα 5 κινητών, ενημερώσεις, αποθήκευση |
| `App/Engine.swift` | Η εφαρμογή πίσω από τις οθόνες, όπως το Engine.kt |
| `App/BleTransport.swift` | Bluetooth, συμβατό με την Android |
| `App/LanTransport.swift` | Κοινό Wi-Fi (Bonjour `_sima._tcp`), συμβατό με την Android |
| `App/Store.swift` | Ρυθμίσεις και σήματα, κρυπτογραφημένα με κλειδί του keychain, εκτός αντιγράφων ασφαλείας |
| `App/Location.swift` | GPS, απόσταση και κατεύθυνση, τοπικές ειδοποιήσεις |
| `App/MapView.swift` | Χάρτης MapLibre με τον ίδιο χάρτη Ελλάδας και τις ίδιες γραμματοσειρές με την Android |
| `App/HomeView.swift`, `HelpScreens.swift`, `SettingsScreens.swift` | Όλες οι οθόνες, με την εμφάνιση της Android 0.1.6+ |
| `project.yml` | Το έργο Xcode (XcodeGen), άδειες, λειτουργίες παρασκηνίου |

Όλα τρέχουν στο κύριο νήμα: ο RelayNode δεν είναι ασφαλής για πολλά νήματα, και ο φόρτος είναι μικρός.

## Τι λείπει σε σχέση με την Android

Σφυρίχτρα και φακός, διακριτική λειτουργία, χάρτες δρόμων ανά περιοχή, ειδοποίηση νέας έκδοσης (στο App Store δεν
χρειάζεται). Ένα iPhone δεν μπορεί να εκπέμψει beacon, άρα δεν το βρίσκει κανείς με «ζεστό-κρύο», ούτε το καλούν όλα
τα Android στο παρασκήνιο (δες `docs/PLATFORM_LIMITATIONS.md`).

## Πρώτη δοκιμή, όταν χτιστεί

1. iPhone και Android δίπλα, και τα δύο ανοιχτά: «1 κινητό με SIMA κοντά» και στα δύο.
2. SOS από το iPhone, εμφανίζεται στο Android. Και αντίστροφα.
3. Το ίδιο με το iPhone κλειδωμένο, και μετά με το Android κλειδωμένο. Σημείωσε χρόνους.
4. Δύο iPhone, ένα στο παρασκήνιο.
5. Ίδιο Wi-Fi, χωρίς Bluetooth.
