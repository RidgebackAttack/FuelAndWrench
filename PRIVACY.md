# Datenschutzerklärung – Fuel & Wrench

Stand: 15. Dezember 2026

Fuel & Wrench ist eine App zum Erfassen von Betankungen, Service-Arbeiten und Reifen. Sie kommt ohne Werbung, Tracking, Analyse-Dienste und ohne Google-Dienste aus. Abstürze werden nur auf dem Gerät festgehalten und verlassen es nur, wenn Sie sie selbst teilen. Der Entwickler betreibt keinen eigenen Server und erhält keine Daten.

## Welche Daten verarbeitet die App?

- **Fahrzeug-, Tank-, Service- und Reifendaten**, die Sie selbst eingeben (z. B. Kilometerstand, Menge, Preis, Tankstelle, Werkstatt, Notizen, Fahrzeugfotos).
- **Standort** (nur wenn Sie „Aktuelle Position“ antippen und die Berechtigung erteilt haben), um die Tankstelle zu erkennen und bei der Betankung zu speichern.
- **Fahrtenbuch** (nur wenn Sie es unter Einstellungen → OBD2-Adapter einschalten): Beginn, Ende und Kilometerstände jeder per OBD erkannten Fahrt, der eingetragene Fahrer und – nur mit „Start- und Zielort speichern“ und Standortzugriff „Immer zulassen“ – Start- und Zielort. Die Position wird nur bei Fahrtbeginn und -ende abgefragt – außer Sie schalten zusätzlich „Streckenverlauf aufzeichnen“ ein: Dann speichert die App während der Fahrt GPS-Punkte entlang der Strecke (Abstand und Intervall einstellbar, Standard alle 100 m). Die Strecke liegt als eigene Datei auf Ihren Geräten und Ihrem Sync-Server (mit Ende-zu-Ende-Verschlüsselung verschlüsselt) und wird mit der Fahrt gelöscht. Liefert der Adapter Motorwerte (Drehzahl, Temperaturen, Drücke, Batteriespannung), liegen sie als eigene Datei neben der Strecke, mit demselben Schutz. Karten der Strecke laden Kartenkacheln von tile.openstreetmap.org (wie die Tankstopp-Karte).
- **Dawarich** (nur wenn Sie es unter Einstellungen → OBD2-Adapter einschalten und einen eigenen Server eintragen): Das aufzeichnende Gerät sendet die Streckenpunkte (Position, Uhrzeit, Genauigkeit, Höhe, Geschwindigkeit) an die von Ihnen eingetragene Dawarich-Adresse – je nach Einstellung sofort, in Abständen oder am Fahrtende. Der API-Schlüssel wird verschlüsselt auf dem Gerät gespeichert und nicht abgeglichen. An andere Stellen gehen diese Daten nicht.
- **Zugangsdaten für die Synchronisation** (Server-Adresse, Benutzername, App-Passwort), sofern Sie die Synchronisation einrichten.

Alle Daten werden **lokal auf Ihrem Gerät** gespeichert. Die Android-Datensicherung ist für die App deaktiviert.

Die **Texterkennung** von Belegen läuft vollständig auf dem Gerät; dafür werden keine Fotos übertragen. **Belege** (Fotos/PDFs) werden wie die übrigen Daten nur mit Ihrem eigenen Sync-Server abgeglichen und landen in Backups, die Sie selbst erstellen. Fotos nimmt die Kamera-App des Systems auf; die Kamera selbst nutzt die App nur, um den QR-Code eines digitalen Kassenbons zu lesen.

## Wohin werden Daten übertragen?

| Empfänger | Daten | Wann | Abschaltbar |
|---|---|---|---|
| Ihr eigener WebDAV-/Nextcloud-Server | alle App-Daten und Fahrzeugfotos | bei der Synchronisation | ja – Synchronisation nicht einrichten |
| overpass-api.de (OpenStreetMap) | Koordinaten, IP-Adresse | „Aktuelle Position“ – Tankstellensuche | ja – Einstellungen → Datenschutz |
| nominatim.openstreetmap.org (OpenStreetMap) | Koordinaten, IP-Adresse | „Aktuelle Position“ / „Adresse“ – Adresssuche; Fahrtenbuch mit Start- und Zielort | ja – gleicher Schalter |
| api.github.com (GitHub) | IP-Adresse | einmal täglich Update-Prüfung, nur bei direkt installierter APK | ja – Einstellungen → Datenschutz |
| Android-Geocoder (auf Geräten mit Google-Diensten: Google) | Koordinaten | Adressermittlung (auch Fahrtenbuch-Orte) | ja – standardmäßig aus |
| Netzwerk-Ortung des Systems (auf Geräten mit Google-Diensten: Google) | WLAN-/Mobilfunkdaten | Ortung | ja – standardmäßig aus, dann nur GPS |
| tile.openstreetmap.org | angezeigter Kartenausschnitt, IP-Adresse | beim Öffnen der Karte | nur durch Nicht-Nutzung der Karte |
| creativecommons.tankerkoenig.de (Tankerkönig) | auf ca. 1 km gerundete Position, Ihr API-Schlüssel, IP-Adresse | Spritpreise in der Nähe | ja – nur mit eigenem Schlüssel aktiv |
| Anbieter des digitalen Kassenbons (Adresse im QR-Code, z. B. anybill oder Spritbon) | Abruf des Bons wie im Browser, IP-Adresse | nur nach dem Scannen eines QR-Codes; Cookies der Seite werden danach gelöscht | ja – nicht scannen |
| data-api.ecb.europa.eu (Europäische Zentralbank) | Währung und Datum, IP-Adresse | Betankung in Fremdwährung – Wechselkurs | ja – Kurs von Hand eintragen bzw. keine Fremdwährung wählen |

Für die genannten Dienste gelten deren eigene Datenschutzbestimmungen (OpenStreetMap Foundation, FOSSGIS e. V. bzw. Google).

## Berechtigungen

- **Standort (genau)**: für „Aktuelle Position“ beim Tanken.
- **Standort „Immer zulassen“**: nur für Start- und Zielort im Fahrtenbuch; wird erst angefragt, wenn Sie die Option einschalten.
- **Kamera**: QR-Code eines digitalen Kassenbons scannen; Android verlangt sie dann auch für „Foto aufnehmen“. Wird erst beim ersten Scannen oder Fotografieren angefragt.
- **Bluetooth**: Verbindung zum OBD2-Adapter und Erkennen der Fahrt (Freisprecheinrichtung/Headset).
- **Internet / Netzwerkstatus**: Synchronisation, Tankstellensuche, Karte.
- **Benachrichtigungen**: Wartungserinnerungen.
- **Über anderen Apps anzeigen**: nur für die Live-Kachel mit den Motorwerten; Sie erteilen die Freigabe selbst in den Einstellungen von Android.

## Speicherdauer und Löschung

Daten bleiben gespeichert, bis Sie sie in der App löschen oder die App deinstallieren. Daten auf Ihrem Sync-Server verwalten Sie selbst.

## Kontakt

Fragen zum Datenschutz: über die Issues des Projekts auf GitHub.

---

# Privacy Policy – Fuel & Wrench (English)

Fuel & Wrench records fuel-ups, service work and tyres. It contains no ads, no tracking, no analytics and no Google services. Crashes are only recorded on the device and leave it only if you share them yourself. The developer runs no server and receives no data.

All data is stored **locally on your device** (Android backup disabled). Data is only transmitted to: **your own WebDAV/Nextcloud server** (sync, if set up); **overpass-api.de** and **nominatim.openstreetmap.org** (coordinates when tapping "current position" or "address" – can be disabled); the **Android geocoder** (coordinates – off by default; Google on devices with Google services); **network location** (off by default; GPS only otherwise); **tile.openstreetmap.org** (visible map area when opening the map); **api.github.com** (daily update check, only for APKs installed directly – can be disabled); **creativecommons.tankerkoenig.de** (position rounded to ~1 km and your API key, only for nearby fuel prices with your own key); **data-api.ecb.europa.eu** (currency and date, only for refuels in a foreign currency); the **provider of a digital receipt** (only when you scan its QR code; the page is opened as in a browser and its cookies are deleted afterwards). The camera is only used by the app itself to read that QR code. Text recognition of receipts runs entirely on the device. The optional trip log (Settings → OBD2 adapter) stores start, end, odometer readings and driver of each drive detected via OBD; start and destination are only taken at the start and end of a drive and only with "Save start and destination" and location access "Allow all the time". With "Record route" also enabled, GPS points are saved along the route during the drive (distance and interval adjustable, default every 100 m); the route is stored as a separate file on your devices and your sync server (encrypted with end-to-end encryption) and deleted with the trip. If the adapter provides engine values (engine speed, temperatures, pressures, battery voltage), they are kept as a separate file next to the route with the same protection. If you enable **Dawarich** and enter your own server, the recording device also sends the route points (position, time, accuracy, altitude, speed) to that server – immediately, in intervals or at the end of the drive, as you choose.

Permissions: precise location ("current position"), background location (only for trip log places, requested only when enabled), Bluetooth (OBD2 adapter), internet/network state, notifications (maintenance reminders), display over other apps (only for the live tile with the engine values; you grant it yourself in the Android settings). Data is kept until you delete it or uninstall the app.
