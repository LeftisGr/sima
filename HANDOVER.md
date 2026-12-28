# SIMA, παράδοση

Δωρεάν εφαρμογή που ζητά βοήθεια από κινητό σε κινητό με Bluetooth, χωρίς ίντερνετ και χωρίς διακομιστή.

## Πού βρίσκεται

- Δοκιμαστική έκδοση: **https://blacktree.app/sima** (και /SIMA). Έκδοση 0.1.7, Android 8+, λειτουργία άσκησης ανοιχτή.
- Φιλοξενία: έργα Vercel `sima-landing` (σελίδα, APK) και `sima-maps` (χάρτες). Το `near-2/website/vercel.json` έχει μόνο
  τις δρομολογήσεις προς αυτά. Η αλλαγή στο near-2 **δεν έχει γίνει commit**.
- Κλειδί υπογραφής: `~/dev/keys/sima-release.jks` και `.properties`. **Χρειάζεται αντίγραφο ασφαλείας.** Χωρίς αυτό δεν
  βγαίνουν ενημερώσεις για όσους την έχουν.
- Κώδικας: **δημόσιο** αποθετήριο **github.com/LeftisGr/sima** (από 28 Δεκ. 2026), και αντίγραφο στον φάκελο αυτής
  της συνεδρίας. Το `gh` είναι εγκατεστημένο και συνδεδεμένο. Ο λογαριασμός GitHub έχει θέμα χρέωσης: σε ιδιωτικό
  αποθετήριο τα Actions δεν ξεκινούσαν, γι' αυτό έγινε δημόσιο. Κανένα κλειδί ή προσωπικό στοιχείο δεν είναι μέσα.

## Νέα έκδοση

1. Αύξηση `versionCode`/`versionName` στο `app/build.gradle.kts`.
2. `sh tools/gradle.sh :core:test :app:assembleRelease` (με `SIMA_BUILD` σε σύντομο φάκελο, βλ. `tools/gradle.sh`).
3. `python tools/build_site.py <apk> <στιγμιότυπο>` γράφει το `site/landing` με μέγεθος και SHA-256.
4. `cd site/landing && npx vercel@latest deploy --prod --yes`, μετά λήψη του APK από το blacktree.app και σύγκριση.

## Κατάσταση

Δες `docs/TEST_REPORT.md`. Σύντομα: όλα τα βασικά πέρασαν σε προσομοιωτές· **τίποτα δεν έχει δοκιμαστεί σε πραγματικό
κινητό**· η εφαρμογή iPhone **χτίζεται χωρίς λάθη** για τον προσομοιωτή στους Mac του GitHub και ο πυρήνας της περνά τους
8 ελέγχους, αλλά δεν έχει τρέξει ποτέ σε iPhone (δες `ios/README.md`).

## Τι μένει

Για το App Store και το TestFlight χωρίς Mac: `ios/APP_STORE.md` (το αποθετήριο υπάρχει· θέλει κλειδί App Store Connect και 4 secrets).

Για το Google Play: `play/PLAY_STORE.md` (βήματα, κείμενα, φόρμες) και `play/` (αρχείο AAB, εικόνες). Εικόνες:
`python tools/make_images.py <στιγμιότυπα>`.

Η λίστα δουλειών και η αξιολόγηση της αξίας είναι στο `docs/REVIEW.md`. Πολιτική απορρήτου και όροι χρήσης:
blacktree.app/sima/privacy και /terms (πηγή: `site/template/`).

## Έγγραφα

`docs/ARCHITECTURE.md`, `DECISIONS.md`, `PROTOCOL.md`, `PLATFORM_LIMITATIONS.md`, `PRIVACY.md`, `TEST_REPORT.md`,
`USER_GUIDE.md`, `ROADMAP.md`, `HARDWARE.md`, `DEVLOG.md`, `ios/README.md`.
