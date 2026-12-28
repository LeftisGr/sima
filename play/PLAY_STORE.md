# Η SIMA στο Google Play: όλα όσα χρειάζεσαι

Ετοιμάστηκε 22 Δεκεμβρίου 2026 για την έκδοση 0.1.3. Ό,τι γράφεται στο Play Console το κάνεις εσύ. Εδώ είναι έτοιμα τα
αρχεία, τα κείμενα και οι απαντήσεις, με τη σειρά που θα σου ζητηθούν.

## Τι υπάρχει στον φάκελο `play/`

| Αρχείο | Πού πάει |
|---|---|
| `release/sima-0.1.7-play.aab` | Το αρχείο της εφαρμογής (Release → δημιουργία νέας έκδοσης). Υπογεγραμμένο με το κλειδί της SIMA. Δεν ψάχνει για νέες εκδόσεις στο blacktree.app, γιατί αυτό το κάνει το Play |
| `graphics/icon-512.png` | Εικονίδιο εφαρμογής 512×512 |
| `graphics/feature-1024x500.png` | Εικόνα προβολής 1024×500 |
| `screenshots/01…07.png` (6 εικόνες, χωρίς 04) | Στιγμιότυπα τηλεφώνου 1080×1920, με ελληνικές λεζάντες (τουλάχιστον 2, έως 8) |

Αν ξαναχτιστεί: `sh tools/gradle.sh :app:bundleRelease -PsimaStore=play` και `python tools/make_images.py <φάκελος με στιγμιότυπα>`.

## Τρεις αποφάσεις πριν ξεκινήσεις

1. **Ποιος λογαριασμός.** Ο ίδιος λογαριασμός προγραμματιστή με το Ahoy. Αν είναι **προσωπικός** και φτιάχτηκε μετά τις
   13/11/2023, το Play ζητά πρώτα **κλειστή δοκιμή με 12 δοκιμαστές για 14 μέρες** πριν από τη δημόσια κυκλοφορία. Αν
   είναι λογαριασμός εταιρείας, όχι. [Google](https://support.google.com/googleplay/android-developer/answer/14151465)
2. **Ποιο κλειδί υπογράφει.** Πρόταση: στο «Υπογραφή εφαρμογών Play» διάλεξε να ανεβάσεις το **υπάρχον** κλειδί της SIMA
   (επιλογή «Export and upload a key from Java keystore»). Έτσι η έκδοση του Play και το αρχείο του blacktree.app
   ενημερώνουν το ένα το άλλο, και καταχωρείς ένα κλειδί στην επιβεβαίωση προγραμματιστή. Το εργαλείο της Google σου ζητά
   τον κωδικό του κλειδιού: τον πληκτρολογείς μόνο εσύ. Αν προτιμήσεις κλειδί της Google, όσοι έχουν το αρχείο από τη
   σελίδα θα πρέπει να την απεγκαταστήσουν για να πάρουν την έκδοση του Play.
3. **Ηλικίες.** Πρόταση: **18 και άνω** στο «Κοινό-στόχος». Μικρότερες ηλικίες φέρνουν τους κανόνες για παιδιά (Families)
   και περισσότερο έλεγχο. Η πολιτική απορρήτου δεν ζητά ηλικία και προτείνει για παιδιά κάτω των 15 ρύθμιση μαζί με γονέα· αυτό δεν συγκρούεται με το «18 και άνω», που λέει για ποιους σχεδιάστηκε.

## Βήματα στο Play Console, με τη σειρά

1. Create app → όνομα **SIMA: Βοήθεια χωρίς δίκτυο**, προεπιλεγμένη γλώσσα **Ελληνικά**, App, **Free**. Δέξου τις δηλώσεις.
2. Πακέτο: `app.blacktree.sima`. Καταχώρησέ το και στην **επιβεβαίωση προγραμματιστή Android** (Android Developer Console).
3. **App content** (Περιεχόμενο εφαρμογής): συμπλήρωσε τις φόρμες με τις απαντήσεις παρακάτω.
4. **Main store listing**: κείμενα και εικόνες παρακάτω.
5. **Testing → Internal testing**: ανέβασε το `.aab`, βάλε τον εαυτό σου ως δοκιμαστή, εγκατάστησε από το Play σε δύο
   κινητά και δοκίμασε. Μετά Closed testing (αν χρειάζεται) και στο τέλος Production.
6. Στείλε για έλεγχο. Οι δηλώσεις SMS και υπηρεσίας παρασκηνίου συνήθως παίρνουν μέρες.

## Κείμενα καταχώρησης

### Ελληνικά (προεπιλογή)

**Όνομα** (έως 30): `SIMA: Βοήθεια χωρίς δίκτυο`

**Σύντομη περιγραφή** (έως 80): `Ζήτα βοήθεια από τα κινητά γύρω σου με Bluetooth, ακόμα και χωρίς δίκτυο.`

**Πλήρης περιγραφή:**

```
Όταν πέφτει το δίκτυο, τα κινητά της γειτονιάς γίνονται το δίκτυο.

Σε σεισμό, φωτιά ή πλημμύρα το δίκτυο κινητής συχνά πέφτει ή μπουκώνει. Η SIMA στέλνει ένα σήμα βοήθειας στα κινητά γύρω σου με Bluetooth, χωρίς σήμα κινητής και χωρίς ίντερνετ. Κάθε κινητό με SIMA το περνά στο επόμενο, ώσπου να το δει κάποιος που μπορεί να βοηθήσει.

ΠΩΣ ΔΟΥΛΕΥΕΙ
• Κρατάς πατημένο το SOS, ή πατάς μία φορά για να πεις τι συμβαίνει: σεισμός, εγκλωβισμός, υγεία, φωτιά.
• Το σήμα περνά από κινητό σε κινητό, και με κλειστή οθόνη. Αν υπάρχει κοινό Wi-Fi, πάει και από εκεί.
• Όποιος το λάβει βλέπει τι χρειάζεσαι, πόσο μακριά είσαι και προς τα πού. Οι εθελοντές απαντούν «Έρχομαι».

ΣΕ ΠΟΛΥΚΑΤΟΙΚΙΑ
• Όροφος και πόσα άτομα χρειάζονται βοήθεια.
• Σφυρίχτρα και φακός, για να σε βρουν σε συντρίμμια ή πίσω από πόρτες.
• «Ζεστό-κρύο»: ο βοηθός βλέπει αν πλησιάζει το κινητό σου.

ΑΚΟΜΑ
• Χάρτης όλης της Ελλάδας χωρίς ίντερνετ.
• SMS στους ανθρώπους που διάλεξες, με τη θέση σου, όταν υπάρχει έστω λίγο σήμα κινητής.
• Κλήση στο 112 και SMS στο 112 με έτοιμο κείμενο. Το στέλνεις πάντα εσύ.
• Διακριτικό σήμα για προσωπικό κίνδυνο: η εφαρμογή μπορεί να μοιάζει με αριθμομηχανή. Μόνο αν το ενεργοποιήσεις εσύ.
• Λειτουργία άσκησης για να τη δοκιμάσεις με φίλους.

ΑΠΟΡΡΗΤΟ
Χωρίς λογαριασμό, χωρίς διαφημίσεις, χωρίς διακομιστή, χωρίς στατιστικά. Κάθε σήμα υπογράφεται με κλειδί μιας χρήσης και δεν κουβαλά όνομα ή τηλέφωνο. Εσύ αποφασίζεις αν στέλνεις ακριβή θέση, μόνο την περιοχή ή καθόλου. Ένα σήμα το βλέπει κάθε κινητό με SIMA που το λαμβάνει.

ΣΗΜΑΝΤΙΚΟ
Η SIMA δεν ειδοποιεί το 112 ή άλλη υπηρεσία και δεν τις αντικαθιστά. Αν έχεις γραμμή, κάλεσε πρώτα το 112. Η εμβέλεια ανάμεσα σε δύο κινητά είναι συνήθως μερικές δεκάδες μέτρα· πιο μακριά φτάνει μόνο αν υπάρχουν ενδιάμεσα κινητά με SIMA. Κανείς δεν μπορεί να υποσχεθεί ότι κάποιος θα δει ένα σήμα.

Η εφαρμογή είναι νέα και βελτιώνεται με τις δοκιμές σας. Γράψτε μας: info@blacktree.app

Η SIMA δεν συνδέεται με το 112, την Πολιτική Προστασία ή την Ελληνική Αστυνομία. Χάρτες © συνεισφέροντες OpenStreetMap.
```

### English (en-US)

**Name**: `SIMA: Help without a network`

**Short description**: `Ask the phones around you for help over Bluetooth, even with no network.`

**Full description:**

```
When the network goes down, the phones nearby become the network.

In an earthquake, fire or flood the mobile network often fails or jams. SIMA sends a call for help to the phones around you over Bluetooth, with no mobile signal and no internet. Every phone with SIMA passes it on to the next, until someone who can help sees it.

HOW IT WORKS
• Hold SOS, or tap once to say what is happening: earthquake, trapped, health, fire.
• The signal hops from phone to phone, even with the screen off. On shared Wi-Fi it travels that way too.
• Whoever receives it sees what you need, how far away you are and in which direction. Volunteers answer "I am coming".

IN A BLOCK OF FLATS
• Your floor and how many people need help.
• Whistle and torch, so you can be found in rubble or behind doors.
• "Hot and cold": the helper sees whether they are getting closer to your phone.

ALSO
• An offline map of all of Greece.
• SMS to the people you chose, with your location, when there is even a little mobile signal.
• Call 112, or text 112 with the message ready. You always send it yourself.
• A discreet signal for personal danger: the app can look like a calculator. Only if you turn it on.
• Exercise mode for trying it out with friends.

PRIVACY
No account, no ads, no server, no analytics. Each signal is signed with a one-time key and carries no name or phone number. You decide whether to send your exact location, only the area, or none. Every phone with SIMA that receives a signal can read it.

IMPORTANT
SIMA does not alert 112 or any other service and does not replace them. If you have a line, call 112 first. Range between two phones is usually a few tens of metres; it reaches further only with phones running SIMA in between. Nobody can promise that someone will see a signal.

The app is new and gets better with your tests. Write to us: info@blacktree.app

SIMA is not affiliated with 112, Civil Protection or the Hellenic Police. Maps © OpenStreetMap contributors.
```

### Υπόλοιπα στοιχεία καταχώρησης

- **Κατηγορία**: Εργαλεία (Tools). **Ετικέτες**: ασφάλεια, έκτακτη ανάγκη, εργαλεία.
- **Email επικοινωνίας**: info@blacktree.app · **Ιστότοπος**: https://blacktree.app/sima
- **Πολιτική απορρήτου**: https://blacktree.app/sima/privacy
- Τα αγγλικά μπορούν να χρησιμοποιήσουν τα ίδια στιγμιότυπα (το Play δείχνει της προεπιλεγμένης γλώσσας).

## Απαντήσεις στις φόρμες «Περιεχόμενο εφαρμογής»

- **Πολιτική απορρήτου**: https://blacktree.app/sima/privacy
- **Πρόσβαση στην εφαρμογή**: όλες οι λειτουργίες είναι διαθέσιμες χωρίς ειδική πρόσβαση (δεν υπάρχει σύνδεση).
- **Διαφημίσεις**: Όχι.
- **Κοινό-στόχος**: 18 και άνω. Δεν απευθύνεται σε παιδιά.
- **Εφαρμογή ειδήσεων**: Όχι. **Κυβερνητική εφαρμογή**: Όχι (δεν συνδέεται με καμία αρχή). **Οικονομικές λειτουργίες**: καμία.
- **Εφαρμογές υγείας**: η SIMA δεν μετρά, δεν καταγράφει και δεν συμβουλεύει για την υγεία. Αν η λίστα έχει επιλογή για
  έκτακτη ανάγκη ή πρώτες βοήθειες, διάλεξέ την, γιατί υπάρχουν κατηγορίες σήματος όπως «Καρδιά ή αναπνοή». Αλλιώς «καμία».
- **Αξιολόγηση περιεχομένου** (ερωτηματολόγιο IARC): κατηγορία «Όλοι οι άλλοι τύποι εφαρμογών». Βία, σεξ, γλώσσα,
  τυχερά παιχνίδια, ουσίες: Όχι. «Κοινοποιεί την τρέχουσα θέση του χρήστη σε άλλους χρήστες;» **Ναι**. «Μπορούν οι
  χρήστες να επικοινωνούν ή να ανταλλάσσουν περιεχόμενο;» **Όχι** (δεν υπάρχει ελεύθερο κείμενο, μόνο έτοιμα σήματα).
  «Αγορές ψηφιακών αγαθών;» Όχι.

### Ασφάλεια δεδομένων (Data safety)

Δεν υπάρχει δικός μας διακομιστής, αλλά η θέση φεύγει από το κινητό όταν στέλνεις σήμα, άρα η ειλικρινής απάντηση είναι
ότι **συλλέγεται**:

- **Συλλέγει ή κοινοποιεί δεδομένα;** Ναι.
- **Κρυπτογράφηση κατά τη μεταφορά;** **Όχι**. Τα σήματα υπογράφονται αλλά δεν κρυπτογραφούνται, για να τα διαβάζει κάθε
  κινητό που μπορεί να βοηθήσει.
- **Διαγραφή κατόπιν αιτήματος:** δεν υπάρχει λογαριασμός ή διακομιστής. Τα σήματα λήγουν μόνα τους σε 3 έως 24 ώρες, και
  το «Σβήσε τα πάντα» στις ρυθμίσεις σβήνει ό,τι υπάρχει στο κινητό.
- **Τύποι δεδομένων:**
  - Τοποθεσία → **Ακριβής** και **Κατά προσέγγιση**: συλλέγεται, δεν κοινοποιείται σε τρίτους (η αποστολή γίνεται με
    ενέργεια του χρήστη), **προαιρετική** (μπορεί να στέλνει χωρίς θέση), σκοπός **Λειτουργικότητα εφαρμογής**.
  - Τίποτα άλλο: όχι όνομα, email, επαφές, φωτογραφίες, αναγνωριστικά συσκευής, στατιστικά ή αναφορές σφαλμάτων.
- Τα SMS προς τους ανθρώπους σου ξεκινούν από δική σου ενέργεια και πηγαίνουν μέσω της εταιρείας κινητής· οι αριθμοί τους
  μένουν στο κινητό.

## Δηλώσεις αδειών

### SMS (SEND_SMS): εξαίρεση «Ασφάλεια/ειδοποιήσεις έκτακτης ανάγκης»

> SIMA is a personal-safety app. When the user sends a call for help (SOS) with automatic SMS turned on, or triggers
> the discreet signal, the app immediately texts the trusted contacts the user chose in advance, with the user's location, without further taps.
> In personal danger the user may be unable to look at the screen or press Send, so an SMS composer is not enough.
> SMS are sent only to numbers the user added, only on the user's own SOS action, never to emergency services, and the
> user can switch this off. Without the permission, the app falls back to opening the SMS app with the text ready.

Βίντεο: Ρυθμίσεις → «Οι άνθρωποί μου» → προσθήκη αριθμού → SOS → το SMS φεύγει.

### Υπηρεσία παρασκηνίου (foreground service)

> **connectedDevice**: SIMA keeps a Bluetooth Low Energy connection to nearby phones running SIMA, advertising and
> scanning so that calls for help are passed from phone to phone (mesh relay) while the screen is off. If it stops,
> a call for help nearby is not received or passed on, which is the core function of the app. The user can stop
> taking part in Settings; a permanent notification is shown.
>
> **location**: only while the user's own call for help is active, so the position sent with it stays current while
> the person is trapped or moving. It stops when the call for help ends. The app does not request background location.

Βίντεο: ανοίγεις SOS, κλείνεις την οθόνη, το δεύτερο κινητό το λαμβάνει· φαίνεται η μόνιμη ειδοποίηση.

Αν το Play δεν δεχτεί το connectedDevice για επικοινωνία κινητού με κινητό, η εναλλακτική είναι ο τύπος `specialUse` με
την ίδια εξήγηση· αλλαγή στον κώδικα, μικρή.

### Τοποθεσία

Η εφαρμογή **δεν** ζητά θέση στο παρασκήνιο (ACCESS_BACKGROUND_LOCATION), άρα δεν χρειάζεται εκείνη η δήλωση. Πριν από την
άδεια θέσης, η πρώτη οθόνη εξηγεί γιατί τη ζητά και ότι χρησιμοποιείται και με κλειστή οθόνη όσο το σήμα είναι ανοιχτό.

## Σημειώσεις για τον ελεγκτή της Google (App review notes)

> No login. To try it safely, Exercise mode is on by default: every signal is marked "Exercise". Two phones with
> Bluetooth on are needed to see a signal arrive. The "discreet mode" (calculator look) is off by default, is turned
> on only by the user in Settings → Discreet mode, is described in the store listing, and the code to open SIMA is
> chosen by the user. SIMA never calls or texts 112 by itself: the 112 buttons open the phone's dialer or SMS app.

## Κίνδυνοι που ξέρουμε

- **SMS**: η Google απορρίπτει συχνά. Αν απορριφθεί, η έκδοση Play μπορεί να βγει χωρίς SEND_SMS· τότε ανοίγει η
  εφαρμογή SMS με έτοιμο κείμενο και πατάς εσύ «Αποστολή».
- **Αριθμομηχανή**: οι κανόνες για «παραπλανητική συμπεριφορά» δεν την απαγορεύουν ρητά αλλά ούτε την επιτρέπουν. Γι' αυτό
  είναι προαιρετική, περιγράφεται στην καταχώρηση και στις σημειώσεις.
- **Κωδικός Bluetooth 0xFFFF**: είναι για δοκιμές. Πριν από τη δημόσια κυκλοφορία στο Play, αλλαγή σε δικό μας αναγνωριστικό
  (δες `docs/REVIEW.md`).
- **Δοκιμές σε πραγματικά κινητά**: η καταχώρηση λέει την αλήθεια για την εμβέλεια, αλλά η κυκλοφορία στο Production
  καλό είναι να γίνει μετά τη δοκιμή με δύο πραγματικά κινητά.
