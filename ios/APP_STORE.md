# SIMA στο App Store: τι χρειάζεται και με ποια σειρά

Δεν είναι νομική συμβουλή. **Ο κώδικας iPhone δεν έχει μεταγλωττιστεί ακόμα.** Το πρώτο τρέξιμο στους Mac του GitHub
θα βγάλει σίγουρα μερικά λάθη μεταγλώττισης, που διορθώνονται γρήγορα. Μόνο μετά από αυτό έχει νόημα το TestFlight.

## Χωρίς Mac: πώς φτάνει η εφαρμογή στο iPhone σου

Οι Mac του GitHub χτίζουν, υπογράφουν και ανεβάζουν την εφαρμογή στο TestFlight. Ρυθμίζεται μία φορά:

1. **Αποθετήριο στο GitHub**: υπάρχει, `github.com/LeftisGr/sima`, ιδιωτικό. Στις 28 Δεκ. το GitHub αρνήθηκε να
   τρέξει το χτίσιμο: «recent account payments have failed or your spending limit needs to be increased». Χρειάζεται
   διόρθωση στο github.com → Settings → Billing and plans, ή δημόσιο αποθετήριο (εκεί τα λεπτά είναι δωρεάν). Τα λεπτά Mac σε ιδιωτικό αποθετήριο είναι
   περιορισμένα (περίπου 200 τον μήνα στο δωρεάν πρόγραμμα· ένα χτίσιμο θέλει 10 με 15).
2. **App Store Connect → Users and Access → Integrations → App Store Connect API → Team Keys → +**. Όνομα «GitHub»,
   ρόλος **App Manager**. Κατέβασε το αρχείο `.p8`: κατεβαίνει **μόνο μία φορά**. Σημείωσε το **Key ID** και το
   **Issuer ID** που φαίνονται στην ίδια σελίδα.
3. **developer.apple.com → Account → Membership details**: σημείωσε το **Team ID** (10 χαρακτήρες).
4. **Certificates, Identifiers & Profiles → Identifiers → +**: App ID, Bundle ID `app.blacktree.sima`. Στις
   δυνατότητες (Capabilities) τσέκαρε **Time Sensitive Notifications**.
5. **App Store Connect → Apps → + → New App**: iOS, όνομα (δες παρακάτω), κύρια γλώσσα Ελληνικά, Bundle ID
   `app.blacktree.sima`, SKU `sima`.
6. **GitHub → Settings → Secrets and variables → Actions → New repository secret**, τέσσερα:
   `ASC_KEY_ID`, `ASC_ISSUER_ID`, `ASC_KEY_P8` (όλο το κείμενο του `.p8`), `DEVELOPMENT_TEAM` (το Team ID).
7. **GitHub → Actions → «iOS check»** τρέχει μόνο του σε κάθε ανέβασμα κώδικα και λέει αν χτίζεται.
   Όταν είναι πράσινο: **Actions → «iOS to TestFlight» → Run workflow**.
8. **App Store Connect → TestFlight**: σε 10 με 30 λεπτά εμφανίζεται η έκδοση. Πρόσθεσε τον εαυτό σου στους
   εσωτερικούς δοκιμαστές και εγκατέστησέ την από την εφαρμογή TestFlight. Οι εσωτερικοί δοκιμαστές δεν θέλουν
   έλεγχο από την Apple· οι εξωτερικοί (έως 10.000, με σύνδεσμο) θέλουν έναν σύντομο πρώτο έλεγχο.

Το κλειδί `.p8` δίνει πρόσβαση στον λογαριασμό: μόνο στα Secrets του GitHub και σε ένα ασφαλές σημείο, πουθενά αλλού.

## Τι κάνει η έκδοση iPhone (0.1.7)

| Λειτουργία | iPhone | Σημείωση |
|---|---|---|
| SOS με κράτημα, «Τι συμβαίνει;», άτομα, όροφος | ναι | |
| Αναμετάδοση από κινητό σε κινητό, με Android και iPhone | ναι | ίδιο πρωτόκολλο, ίδιοι έλεγχοι bytes |
| Διαβάζει το beacon της Android και καλεί μόνο όταν υπάρχουν νέα | ναι | |
| Κοινό Wi-Fi | ναι | το iOS ζητά άδεια «τοπικό δίκτυο» |
| Χάρτης Ελλάδας χωρίς ίντερνετ, με τα σήματα | ναι | μόνο ο βασικός χάρτης, όχι οι χάρτες δρόμων ανά περιοχή |
| Μπαταρία μέσα στο σήμα | ναι | |
| «Είμαι ασφαλής», αναφορά κινδύνου, «Έρχομαι», «Το είδα» | ναι | |
| SMS στο 112 και στους δικούς σου | ναι | ανοίγει τα Μηνύματα, το στέλνεις εσύ (το iOS δεν επιτρέπει αλλιώς) |
| «Ζεστό-κρύο» προς κινητό Android | ναι | ένα iPhone δεν μπορεί να εκπέμψει το δικό του, άρα δεν βρίσκεται έτσι |
| Σφυρίχτρα και φακός, διακριτική λειτουργία-αριθμομηχανή | όχι ακόμα | |
| Ειδοποίηση που χτυπά και στο αθόρυβο | όχι | θέλει ειδική άδεια «Critical Alerts» από την Apple, κατόπιν αίτησης |

Στο παρασκήνιο το iOS αφήνει την εφαρμογή να ακούει Bluetooth πιο αραιά, και ένα iPhone στο παρασκήνιο το βρίσκουν
μόνο άλλα iPhone ή ένα Android που το βρήκε πρώτο. Αυτό είναι κανόνας της Apple και το γράφουμε ανοιχτά στην
εφαρμογή («Πώς δουλεύει»). Λεπτομέρειες: `docs/PLATFORM_LIMITATIONS.md`.

## Κείμενα καταχώρησης

**Όνομα** (έως 30): `SIMA: Βοήθεια χωρίς δίκτυο` · English: `SIMA: Help without a network`
(Αν το «SIMA» είναι πιασμένο στο App Store, κράτα τον υπότιτλο και δοκίμασε `SIMA Mesh SOS`.)

**Υπότιτλος** (έως 30): `SOS από κινητό σε κινητό` · `SOS from phone to phone`

**Λέξεις-κλειδιά** (έως 100): `σεισμός,έκτακτη ανάγκη,SOS,bluetooth,χωρίς ίντερνετ,mesh,βοήθεια,112,φωτιά,πλημμύρα`

**Περιγραφή** (ελληνικά):

```
Όταν πέφτει το δίκτυο, τα κινητά της γειτονιάς γίνονται το δίκτυο.

Σε σεισμό, φωτιά ή πλημμύρα το δίκτυο κινητής συχνά πέφτει ή μπουκώνει. Η SIMA στέλνει ένα σήμα βοήθειας στα κινητά γύρω σου με Bluetooth, χωρίς σήμα κινητής και χωρίς ίντερνετ. Κάθε κινητό με SIMA, iPhone ή Android, το περνά στο επόμενο, ώσπου να το δει κάποιος που μπορεί να βοηθήσει.

ΠΩΣ ΔΟΥΛΕΥΕΙ
• Κρατάς πατημένο το SOS, ή πατάς μία φορά για να πεις τι συμβαίνει.
• Το σήμα περνά από κινητό σε κινητό. Αν υπάρχει κοινό Wi-Fi, πάει και από εκεί.
• Όποιος το λάβει βλέπει στον χάρτη τι χρειάζεσαι, πόσο μακριά είσαι και προς τα πού, και μπορεί να απαντήσει «Έρχομαι».

ΣΕ ΠΟΛΥΚΑΤΟΙΚΙΑ
• Όροφος και πόσα άτομα χρειάζονται βοήθεια.
• Η μπαταρία του κινητού σου φεύγει μαζί με το σήμα, για να ξέρουν πόσο χρόνο έχουν.

ΑΚΟΜΑ
• Χάρτης όλης της Ελλάδας χωρίς ίντερνετ.
• Έτοιμο SMS στους ανθρώπους που διάλεξες και στο 112. Το στέλνεις πάντα εσύ.

ΑΠΟΡΡΗΤΟ
Χωρίς λογαριασμό, χωρίς διαφημίσεις, χωρίς διακομιστή, χωρίς στατιστικά. Κάθε σήμα υπογράφεται με κλειδί μιας χρήσης και δεν κουβαλά όνομα ή τηλέφωνο. Εσύ αποφασίζεις αν στέλνεις ακριβή θέση, μόνο την περιοχή ή καθόλου.

ΣΗΜΑΝΤΙΚΟ
Η SIMA δεν ειδοποιεί το 112 ή άλλη υπηρεσία και δεν τις αντικαθιστά. Αν έχεις γραμμή, κάλεσε πρώτα το 112. Η εμβέλεια ανάμεσα σε δύο κινητά είναι συνήθως μερικές δεκάδες μέτρα. Στο iPhone η SIMA ακούει καλύτερα όσο είναι ανοιχτή. Κανείς δεν μπορεί να υποσχεθεί ότι κάποιος θα δει ένα σήμα.

Η SIMA δεν συνδέεται με το 112, την Πολιτική Προστασία ή την Ελληνική Αστυνομία. Χάρτες © συνεισφέροντες OpenStreetMap.
```

**Description** (English):

```
When the network goes down, the phones nearby become the network.

In an earthquake, fire or flood the mobile network often fails or jams. SIMA sends a call for help to the phones around you over Bluetooth, with no mobile signal and no internet. Every phone with SIMA, iPhone or Android, passes it on, until someone who can help sees it.

HOW IT WORKS
• Hold SOS, or tap once to say what is happening.
• The signal hops from phone to phone. On shared Wi-Fi it travels that way too.
• Whoever receives it sees on the map what you need, how far away you are and in which direction, and can answer "I am coming".

IN A BLOCK OF FLATS
• Your floor and how many people need help.
• Your battery level travels with the signal, so helpers know how much time there is.

ALSO
• A map of all of Greece that works offline.
• A ready text to the people you chose and to 112. You always send it yourself.

PRIVACY
No account, no ads, no server, no analytics. Every signal is signed with a one-time key and carries no name or phone number. You decide whether to send your exact location, only the area, or none.

IMPORTANT
SIMA does not alert 112 or any other service and does not replace them. If you have signal, call 112 first. The range between two phones is usually a few tens of metres. On iPhone, SIMA listens best while it is open. Nobody can promise that someone will see a signal.

SIMA is not affiliated with 112, Civil Protection or the Hellenic Police. Maps © OpenStreetMap contributors.
```

**Κατηγορία**: Utilities (κύρια), Navigation (δεύτερη). Όχι «Medical»: η SIMA δεν δίνει ιατρικές οδηγίες.
**Ηλικίες**: 4+ (καμία από τις κατηγορίες περιεχομένου). **Τιμή**: Δωρεάν. **Χώρες**: όλες, ή μόνο Ελλάδα και Κύπρος για αρχή.
**Support URL**: `https://blacktree.app/sima` · **Privacy Policy URL**: `https://blacktree.app/sima/privacy`
**Copyright**: `2026 BlackTree Software`

**Στιγμιότυπα**: χρειάζονται από iPhone 6,9″ (1320×2868 ή 1290×2796). Βγαίνουν από τον προσομοιωτή iPhone μόλις
χτιστεί η εφαρμογή· τα στιγμιότυπα της Android δεν γίνονται δεκτά για το App Store.

## App Privacy («ετικέτα διατροφής»)

Απάντηση: **Data Not Collected**. Η Apple ορίζει «συλλογή» ως μεταφορά δεδομένων από τη συσκευή με τρόπο που τα
βλέπει ο προγραμματιστής ή συνεργάτες του. Τα σήματα της SIMA πάνε μόνο σε κοντινά κινητά άλλων ανθρώπων· εμείς δεν
λαμβάνουμε τίποτα. Η πολιτική απορρήτου λέει ρητά τι περιέχει ένα σήμα και ποιος το βλέπει. Αν ο ελεγκτής ρωτήσει,
απάντησε με το παραπάνω. Αυτό το σημείο αξίζει να το δει και ο δικηγόρος που ήδη προτείνουμε για το Play.

**Encryption**: «Uses non-exempt encryption: No». Οι υπογραφές Ed25519 και η κρυπτογράφηση αποθήκευσης είναι
εξαιρέσεις (πιστοποίηση και προστασία δεδομένων στη συσκευή). Το `ITSAppUsesNonExemptEncryption` είναι ήδη `false`.

## Σημειώσεις για τον ελεγκτή της Apple (App Review Information → Notes)

```
SIMA lets people ask phones nearby for help over Bluetooth Low Energy when the mobile network is down (earthquakes, wildfires, floods). Messages hop from phone to phone; there is no server and no account.

Background modes:
- bluetooth-central / bluetooth-peripheral: to receive and relay calls for help from nearby phones while the app is in the background. This is the core function.
- location: used ONLY while the user's own call for help is open (started by holding the SOS button), so that people coming to help see where the user is if they move. It stops when the call ends. The blue status-bar indicator is shown.

SIMA never contacts emergency services by itself. "Call 112" opens the phone app; "Text 112" opens Messages with a ready text that the user sends. The app states on its first screen and in "How it works" that it does not alert 112.

Testing: the build is in exercise mode, so every signal is marked as a test. Two devices with SIMA open near each other show "1 phone with SIMA near" at the top; holding SOS on one makes the call appear on the other's map within seconds. No login is needed.

Data: nothing is sent to us. Signals go only to nearby phones and are described in the privacy policy.
```

## Κίνδυνοι που ξέρουμε

- **Ο κανόνας 5.1.1 / 2.5.4 (παρασκήνιο)**: η Apple ελέγχει αυστηρά τη θέση στο παρασκήνιο. Τη ζητάμε μόνο όσο είναι
  ανοιχτό το δικό σου SOS. Αν απορριφθεί, φεύγει το `location` από τα background modes και η θέση στέλνεται μόνο όσο
  η εφαρμογή είναι ανοιχτή.
- **«Εφαρμογές έκτακτης ανάγκης»**: ο ελεγκτής μπορεί να ρωτήσει αν η SIMA υπόσχεται κάτι που δεν μπορεί. Τα κείμενα
  είναι γραμμένα ώστε να μην το κάνουν.
- **Σε δύο iPhone στο παρασκήνιο** η ανταλλαγή είναι αργή και αβέβαιη. Πρέπει να μετρηθεί στη δοκιμή.
