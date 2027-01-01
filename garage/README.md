# Garage

Server für Fuel & Wrench: Konten, Abgleich der Geräte und eine Weboberfläche.
Der Abgleich über Nextcloud in der App bleibt davon unberührt.

Garage läuft als Docker-Image `ghcr.io/ridgebackattack/garage` (amd64 und arm64) mit einer PostgreSQL-Datenbank.
Neue Pakete in der GitHub-Paketablage sind zunächst privat: einmal unter GitHub → Packages → garage →
Package settings auf „Public“ stellen, sonst braucht der Server ein `docker login ghcr.io`.

## Einrichten

Vorlage für `/opt/Garage/docker-compose.yml`: [docker-compose.example.yml](docker-compose.example.yml).
Daneben eine Datei `.env` mit den Geheimnissen:

```
GARAGE_DB_PASSWORD=…
GARAGE_OIDC_CLIENT_SECRET=…
```

Datenordner anlegen (Garage läuft im Container als Benutzer 1000):

```
mkdir -p /opt/Garage/data
```

```
chown 1000:1000 /opt/Garage/data
```

Starten:

```
docker compose up -d
```

Aktualisieren:

```
docker compose pull
```

```
docker compose up -d
```

## Import

Unter „Import“ eine Datei hineinziehen; Garage erkennt die Art und zeigt jede Zeile, bevor etwas gespeichert wird. Schon
vorhandene Einträge sind markiert und nicht ausgewählt. Der letzte Import lässt sich zurücknehmen (bis zum Neustart).

| Datei | Formate |
|---|---|
| Betankungen | CSV von Spritmonitor und anderen Tank-Apps |
| Kosten | Kostenexport von Spritmonitor, eigene CSV mit Datum, Kostenart, Betrag |
| Service | CSV mit Datum, Titel, dazu Km-Stand, Kategorie, Kosten, Werkstatt, Notiz |
| Kontoauszug | CSV (Banken, Banking-Programme), CAMT.052/053 (.xml), MT940 (.sta) |

Aus dem Kontoauszug sucht Garage Abbuchungen heraus, die nach Fahrzeug aussehen, und gleicht sie mit dem Bestand ab. Der
Auszug wird nur im Speicher gelesen; gespeichert werden allein die übernommenen Einträge.

Fahrten kommen als GPX-Datei mit Uhrzeiten dazu (z. B. aus Dawarich). Kilometerstände schlägt Garage aus den Nachbarfahrten vor,
Orte aus den eigenen Fahrten; ein Kartendienst wird dafür nicht gefragt.

Unter der Karte im Fahrtenbuch steht der Verlauf der Fahrt: Geschwindigkeit und, wenn die App sie über den Adapter gelesen hat,
Drehzahl, Ladedruck, Raildruck, Öldruck, Batteriespannung und die Temperaturen von Kühlmittel, Öl, Ansaugluft und Abgas.

In der geöffneten Fahrt lässt sie sich mit der vorigen vereinen oder in zwei aufteilen: an einer Pause, die dabei herausfällt,
oder an einer anderen Stelle der Strecke.

## Fahrzeuge, Steckbrief und Dokumente

Anlegen, bearbeiten, archivieren und löschen; Fotos mit eigenem Ausschnitt für große Ansicht und Miniatur; Steckbrief mit
Abschnitten zum Verschieben; Dokumente als Fotos oder PDF. Die Reihenfolge der Fahrzeuge gilt auch in der App: links in der
Liste ziehen, an Handy und Tablet dafür gedrückt halten.

## Betankungen: Bon und Wechselkurs

- **Bon lesen:** Foto oder PDF (digitaler Bon; er wird zugleich als Beleg angehängt). Ein Foto geht nur an den eigenen Server, wird mit Tesseract gelesen und nicht gespeichert (im Image enthalten).
- **Wechselkurs:** Bei fremder Währung holt Garage den Referenzkurs von `data-api.ecb.europa.eu`. Übertragen werden nur Währung
  und Tag. Ohne Verbindung nach außen trägt man den Kurs von Hand ein.

## Datensicherung

Jede Nacht nach 3 Uhr sichert Garage jedes Konto, bei dem sich etwas geändert hat, unter `data/backups`: die letzten sieben Tage und
davor je Woche einen Stand, insgesamt fünf Wochen. „Zurückholen“ in den Einstellungen stellt Inhalte und Gelöschtes von damals
wieder her, auch auf den Geräten; seitdem Dazugekommenes bleibt. Die Dateien liegen auf demselben Server – gegen einen
Plattenschaden hilft nur eine Kopie des Datenordners an einem anderen Ort.

Von Hand unter „Einstellungen“ als ZIP, im selben Format wie in der App und in beide Richtungen austauschbar. Beim Wiederherstellen gewinnt
je Eintrag die neuere Fassung. Hochgeladen wird in Stücken von 8 MB, `client_max_body_size` muss also mindestens so groß sein.

## Reifen, Service und Erinnerungen

Radsätze anlegen, montieren, einlagern, Profil messen, Reifen erneuern und Achsen tauschen; Erinnerungen anlegen und abhaken;
Belege als Foto oder PDF anhängen. Laufleistung, Abrieb und was ein Service-Eintrag nach sich zieht (Erinnerung erledigt,
nächste HU, „Radschrauben nachziehen“, Kilometerstand) rechnet derselbe Code wie in der App (`shared`).

## Auswertung

Übergreifend und je Fahrzeug: Ausgaben als Säulen mit wählbarem Zeitraum, Fahrzeugen und Ausgabenarten; je nach Länge des
Zeitraums nach Monaten, Quartalen oder Jahren. Darunter übergreifend die Tabellen je Jahr, beim Fahrzeug Verbrauchs- und
Preisverlauf, Hochrechnung, Gesamtkosten, Vergleiche und die Jahre mit Monatstabelle wie in der App.

## Export

„Exportieren“ in jeder Ansicht eines Fahrzeugs und in der Auswertung: PDF, OpenDocument (Text und Tabelle), Word, Excel und
CSV, wahlweise für ein einzelnes Jahr. Aus der Übersicht kommt die Fahrzeugakte oder der ganze Bestand, aus dem Fahrtenbuch
zusätzlich die Strecken als GPX, aus den Dokumenten alle Dateien als ZIP. Die Dateien entstehen auf dem eigenen Server.
Schrift im PDF: Liberation Sans (SIL Open Font License, siehe `src/main/resources/fonts/LICENSE.txt`).

## Protokoll und neue Versionen

Verwalter sehen in den Einstellungen das Protokoll, das live mitläuft: Anmeldungen, Abgleich der Geräte, Änderungen und Fehler (die letzten
2000 Meldungen seit dem Start; vollständig in `docker compose logs garage`). Links unten steht für sie die Version mit einem
Hinweis, sobald es ein neueres Image gibt. Dazu fragt Garage alle sechs Stunden bei `ghcr.io` nach der Liste der Versionen;
`GARAGE_UPDATE_CHECK=false` schaltet das ab.

## Einstellungen

| Variable | Bedeutung |
|---|---|
| `GARAGE_PUBLIC_URL` | Adresse von außen, z. B. `https://garage.example.org` |
| `GARAGE_DB_URL`, `GARAGE_DB_USER`, `GARAGE_DB_PASSWORD` | Datenbank |
| `GARAGE_OIDC_ISSUER`, `GARAGE_OIDC_CLIENT_ID`, `GARAGE_OIDC_CLIENT_SECRET` | Anmeldung über OpenID Connect (z. B. Authelia); weglassen = aus |
| `GARAGE_OIDC_AUTO_CREATE` | Unbekannte Nutzer beim ersten Login anlegen (Standard `true`) |
| `GARAGE_LOCAL_LOGIN` | Eigene Konten mit Passwort und TOTP (Standard `true`) |
| `GARAGE_PORT` | Port im Container (Standard 8080) |
| `GARAGE_UPDATE_CHECK` | Nach neueren Versionen sehen (Standard `true`) |
| `GARAGE_DATA_DIR` | Ordner für Fotos, Belege und Strecken (Standard `/data`) |

Jede Variable kann statt direkt auch als Datei kommen: `GARAGE_OIDC_CLIENT_SECRET_FILE=/run/secrets/oidc`.

## Anmeldung

- **OIDC (Authelia):** Wer sich zum ersten Mal anmeldet, bekommt ein Konto (abschaltbar). Das erste Konto überhaupt wird Verwalter.
  Gibt es schon ein eigenes Konto mit demselben Namen, wird es beim ersten OIDC-Login damit verknüpft.
- **Eigenes Konto:** Name, Passwort und Code aus einer Authenticator-App. Gedacht als Notzugang und für Nutzer ohne Authelia.
  Nach zehn Fehlversuchen in 15 Minuten ist die Anmeldung für diese IP bzw. dieses Konto gesperrt.
  Fehlversuche stehen im Protokoll als `Anmeldung fehlgeschlagen für <Name> von <IP>`.

Authelia, Client-Eintrag (Beispiel):

```yaml
- client_id: garage
  client_name: Garage
  client_secret: '<Hash des Geheimnisses>'
  authorization_policy: two_factor
  redirect_uris:
    - https://garage.example.org/auth/callback
  scopes: [openid, profile, email, groups]
  grant_types: [authorization_code]
  response_types: [code]
  require_pkce: true
  pkce_challenge_method: S256
  token_endpoint_auth_method: client_secret_basic
```

## Benutzer verwalten

Verwalter finden in der Seitenleiste „Benutzer“: anlegen (für Authelia vorbereiten oder mit eigenem Passwort und QR-Code für die
Authenticator-App), umbenennen, zum Verwalter machen, Zugangsdaten neu vergeben, Geräte entfernen und löschen. Löschen entfernt
auch alle Daten und Dateien des Kontos. Sich selbst kann ein Verwalter weder löschen noch die Verwaltung entziehen.

Ein **Profilbild** wählt jeder Benutzer selbst unter „Einstellungen → Konto“. Es bleibt in Garage; außer ihm sehen es nur Verwalter.

## Mailversand

Verwalter richten ihn unter „Einstellungen → Mailversand“ ein (SMTP mit STARTTLS oder SSL/TLS) und prüfen ihn mit einer Testmail.
Die Zugangsdaten liegen in der Datenbank. Garage verschickt damit:

- **Passwort vergessen:** Link auf der Anmeldeseite, eine Stunde und einmal gültig. Der Code aus der Authenticator-App bleibt Pflicht;
  wer nur das Postfach hat, kommt nicht hinein. Konten ohne eigenes Passwort werden auf den OIDC-Anbieter verwiesen.
- **Einladungen:** Neue Benutzer legen Passwort und Code selbst fest (drei Tage gültig). Hilft auch, wenn die Authenticator-App verloren ist.
- **Hinweise** nach geändertem Passwort oder geänderter Mailadresse.

Nach einem neuen Passwort sind alle anderen Browser abgemeldet; Geräteschlüssel bleiben gültig.

## Konten von Hand verwalten

```
docker compose exec garage garage user add <Name>
```

Weitere Befehle: `user reset <Name>` (neues Passwort und TOTP), `user nolocal <Name>` (nur noch OIDC),
`user admin <Name>`, `user delete <Name>`, `user list`.

## nginx

Garage übernimmt die Anmeldung selbst, deshalb ohne Authelia-Vorschaltseite. Die App weist sich mit ihrem
Geräteschlüssel aus.

```nginx
location / {
    proxy_pass http://127.0.0.1:8095;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    client_max_body_size 50m;
}
```

## App mit Garage verbinden

In der App unter „Synchronisation“ „Garage“ wählen, die Adresse eintragen (`garage.example.org`), auf „Bei Garage anmelden“
tippen, im Browser anmelden und dem Gerät einen Namen geben. Der Geräteschlüssel kommt von selbst in die App.

Ab App-Version 1.30.0 gehen nur geänderte Einträge hin und her (`/api/v1/sync`), und eine noch eingeschaltete
Verschlüsselung schaltet die App selbst aus. Ältere Versionen nutzen Garage wie einen Nextcloud-Ordner.

Von Hand geht es auch: unter „Einstellungen → Geräte“ ein Gerät anlegen und in der App den eigenen Namen als Benutzer
und den Schlüssel als App-Passwort eintragen (20 Zeichen, z. B. `ABCDE-FGHJK-LMNPQ-RSTUV`; Groß-/Kleinschreibung und
Bindestriche sind egal). Der Ordner spielt keine Rolle, Garage hat je Konto genau einen.

Daten, Fotos, Belege und Strecken laufen dann über Garage. Ist der Nextcloud-Abgleich in Garage eingerichtet,
kommt alles auch in Nextcloud an – Geräte, die weiter direkt mit Nextcloud abgleichen, bekommen es von dort.

## Nextcloud-Abgleich

In der Weboberfläche unter „Einstellungen“ den Server eintragen, auf „Bei Nextcloud anmelden“ klicken und den Ordner wählen, den
auch die App benutzt. Bei eingeschalteter Verschlüsselung zusätzlich deren Passwort eintragen.
Garage gleicht dann wie ein weiteres Gerät ab: nach Änderungen über Garage nach etwa zehn Sekunden, sonst alle
fünf Minuten. Das Symbol oben in der Seitenleiste zeigt wie in der App, ob es klappt; ein Klick gleicht sofort ab.
Fotos, Belege und Strecken werden in beide Richtungen ergänzt (nur, was der Bestand braucht).

Die Zugangsdaten liegen in der Datenbank von Garage (nicht verschlüsselt). Die Anmeldung legt dafür ein
eigenes App-Passwort an, das sich in Nextcloud jederzeit einzeln widerrufen lässt.

## Geräte

Unter „Geräte“ in der Weboberfläche bekommt jedes Gerät einen eigenen Schlüssel. Er wird nur einmal angezeigt;
ein entferntes Gerät kommt sofort nicht mehr hinein.
