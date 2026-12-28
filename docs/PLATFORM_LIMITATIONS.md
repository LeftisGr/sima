# Τι δεν επιτρέπουν τα κινητά

## Και στα δύο

- Το Bluetooth φτάνει συνήθως δεκάδες μέτρα και λιγότερο μέσα από τοίχους, χώμα ή μπάζα. **Η εμβέλεια της SIMA δεν έχει
  μετρηθεί ακόμα σε κανένα πραγματικό κινητό.**
- Χωρίς άλλο κινητό με SIMA κοντά, το σήμα δεν πάει πουθενά. Με λίγους χρήστες το δίκτυο δεν υπάρχει.
- Καμία εφαρμογή δεν μπορεί να στείλει ειδοποίηση στο 112 από μόνη της.
- Ένα SMS «έφυγε» δεν σημαίνει «διαβάστηκε». Η «παράδοση» εξαρτάται από τον πάροχο.

## Android

- Για να ακούει με κλειστή οθόνη χρειάζεται μόνιμη ειδοποίηση. Αν ο χρήστης σταματήσει την εφαρμογή με το «Αναγκαστική
  διακοπή», δεν ξανανοίγει μέχρι να την ανοίξει ο ίδιος.
- Ορισμένοι κατασκευαστές (Xiaomi, Huawei, Oppo, Samsung κ.ά.) κλείνουν εφαρμογές για την μπαταρία. Η SIMA ζητά από τον
  χρήστη να τη βάλει στις εφαρμογές χωρίς περιορισμούς. Πόσο βοηθά ανά μάρκα δεν έχει δοκιμαστεί.
- Θέση στο παρασκήνιο: η υπηρεσία μπορεί να πάρει νέα θέση μόνο αν το SOS ξεκίνησε με την εφαρμογή ορατή. Αλλιώς στέλνεται η
  τελευταία γνωστή, με την ηλικία της.
- Το Android κρύβει κάποιες εκπομπές όταν δηλώνεται ότι η σάρωση δεν γίνεται για θέση.
- Wi-Fi Aware έχουν λίγα κινητά.
- Από την έκδοση 13 η μόνιμη ειδοποίηση δείχνει το όνομα SIMA, και στη διακριτική λειτουργία. Η εφαρμογή το λέει.
- Google Play: η αποστολή SMS θέλει δήλωση και έγκριση (υπάρχει εξαίρεση για σωματική ασφάλεια).

## iPhone

- Στο παρασκήνιο το iPhone εκπέμπει με τρόπο που βλέπουν μόνο άλλα iPhone. **Ένα Android δεν βλέπει iPhone με κλειστή
  οθόνη.** Το αντίστροφο γίνεται, με καθυστέρηση: το iPhone βλέπει το Android και συνδέεται εκείνο.
- Το iPhone δεν μπορεί να εκπέμψει τα 9 bytes «έχω νέα», οπότε τα Android το καλούν κατά διαστήματα.
- Αν ο χρήστης κλείσει την εφαρμογή με σύρσιμο, το σύστημα δεν την ξυπνά.
- SMS: μόνο με άνοιγμα της οθόνης μηνύματος, πατά ο άνθρωπος αποστολή.
- Δεν υπάρχει κουμπί γρήγορων ρυθμίσεων όπως στο Android. Το αντίστοιχο θέλει χωριστή εργασία.

Πηγές: [είδη υπηρεσιών](https://developer.android.com/develop/background-work/services/fgs/service-types),
[περιορισμοί εκκίνησης](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start),
[άδειες Bluetooth](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions),
[Wi-Fi Aware](https://developer.android.com/develop/connectivity/wifi/wifi-aware),
[Bluetooth στο παρασκήνιο του iOS](https://developer.apple.com/library/archive/documentation/NetworkingInternetWeb/Conceptual/CoreBluetooth_concepts/CoreBluetoothBackgroundProcessingForIOSApps/PerformingTasksWhileYourAppIsInTheBackground.html),
[SMS στο Google Play](https://support.google.com/googleplay/android-developer/answer/10208820).
