# Fuel & Wrench – Handbuch

[English](en.md) · [Dansk](da.md)

Alle Bilder zeigen erfundene Beispieldaten: einen Diesel-Kombi und ein Motorrad mit Saisonkennzeichen. Sie werden bei jeder neuen Version automatisch neu erzeugt.

## Inhalt

0. [Einrichtungsassistent](#einrichtungsassistent)
1. [Fahrzeuge](#fahrzeuge)
2. [Übersicht eines Fahrzeugs](#übersicht-eines-fahrzeugs)
3. [Tanken](#tanken)
4. [Service, HU/TÜV und Motoröl](#service-hutüv-und-motoröl)
5. [Reifen](#reifen)
6. [Kosten](#kosten)
7. [Statistik und Export](#statistik-und-export)
8. [Steckbrief](#steckbrief)
9. [Motorrad und Saisonkennzeichen](#motorrad-und-saisonkennzeichen)
10. [Erinnerungen](#erinnerungen)
11. [Spritpreise](#spritpreise)
12. [Synchronisation](#synchronisation)
13. [Datenpflege](#datenpflege)
14. [Widget und Kurzbefehle](#widget-und-kurzbefehle)

## Einrichtungsassistent

Beim ersten Start führt ein Assistent in acht Schritten durch die Einrichtung: vorhandene Daten (Nextcloud, Sicherung, Spritmonitor), erstes Fahrzeug, die wichtigsten Felder des Steckbriefs, eine Erklärung der Erinnerungen, Vorlagen für Ölwechsel, Bremsflüssigkeit und Inspektion samt HU-Termin und Verbandskasten sowie die Zusatzfunktionen (Radsätze, Spritpreise, OBD2, Abgleich, Updates). Abgewählte Bereiche blendet die App aus. **Überspringen** beendet den Assistenten jederzeit; mit **Nicht mehr automatisch anzeigen** auf der ersten Seite erscheint er nicht wieder von selbst. Unter **Einstellungen → Einrichtungsassistent** rufen Sie ihn jederzeit erneut auf.

## Fahrzeuge

<img src="img/de/01b-vehicles-order.png" width="300" align="right">
<img src="img/de/01-vehicles.png" width="300" align="right">

Die Startseite zeigt alle Fahrzeuge mit Verbrauch und letzter Betankung. Über **+ Fahrzeug** legen Sie ein neues an: Name, Fahrzeugart (Auto oder Motorrad), Kraftstoff, Tankgröße und Kilometerstand beim Start genügen. Fotos, Einheiten (km/mi, l/gal) und Währung lassen sich später ergänzen.

Die **Reihenfolge** bestimmen Sie selbst: ein Fahrzeug gedrückt halten, bis es sich abhebt und die Doppelpfeile erscheinen, und an die gewünschte Stelle ziehen. Beim Loslassen ist sie gespeichert und gilt nach dem Abgleich auf allen Geräten. Ohne eigene Reihenfolge sortiert die App nach Namen; neue Fahrzeuge kommen ans Ende.

Ein Fahrzeug, das Sie nicht mehr fahren, können Sie **archivieren**: Die Daten bleiben erhalten, es taucht aber nicht mehr in Erinnerungen und Auswahllisten auf. In der Liste steht es unter den anderen.

<br clear="right">

## Übersicht eines Fahrzeugs

<img src="img/de/02-overview.png" width="300" align="right">

Ein Fahrzeug hat bis zu fünf Reiter: **Übersicht**, **Tanken**, **Service**, **Kosten** und **Fahrten**. Unter **Einstellungen → Darstellung → Reiter** blenden Sie nicht genutzte Reiter aus; die Übersicht bleibt immer sichtbar, die Daten ausgeblendeter Reiter bleiben erhalten und werden weiter abgeglichen. Oben rechts geht es zu den Spritpreisen, zur Statistik und zum Bearbeiten.

Die Übersicht zeigt, was gerade wichtig ist:

- **Hinweise** wie Auffälligkeiten in den Daten, den fälligen Reifenwechsel („von O bis O“) oder zu alte Reifen.
- **Kennzahlen**: Durchschnittsverbrauch, Kosten pro 100 km, Kilometerstand und Gesamtkosten.
- **Erinnerungen**, z. B. Ölwechsel oder HU.

<br clear="right">

<img src="img/de/03-overview-more.png" width="300" align="right">

Weiter unten folgen:

- **Motoröl**: letzter Ölwechsel, seitdem nachgefülltes Öl und der Ölverbrauch. Mit **Nachfüllen** tragen Sie eine Nachfüllung schnell ein.
- **Dokumente**: Fahrzeugschein, Versicherungskarte, Fahrzeugbrief und der aktuelle TÜV-Bericht. Antippen öffnet die Seitenansicht.
- **Steckbrief** mit den wichtigsten Daten, siehe [Steckbrief](#steckbrief).

<br clear="right">

## Tanken

<img src="img/de/07-refuel-new.png" width="300" align="right">

Über **Betankung** (unten rechts) tragen Sie eine Betankung ein: Kilometerstand, Menge und Preis pro Liter oder Gesamtbetrag. Der jeweils andere Wert wird ausgerechnet.

Wichtig für einen genauen Verbrauch:

- **Vollgetankt** einschalten, wenn der Tank voll ist. Teilbetankungen werden bis zur nächsten Volltankung zusammengerechnet.
- **Vorherige Betankung nicht erfasst** einschalten, wenn Sie eine Betankung vergessen haben. Dann wird über die Lücke nicht gemittelt.

Mit **Aktuelle Position** erkennt die App die Tankstelle. Das ist abschaltbar, siehe Datenschutz.

<br clear="right">

### Beleg scannen

<img src="img/de/08-odometer-prompt.png" width="300" align="right">

**Beleg scannen** fragt zuerst ab, was nicht auf dem Bon steht: Kilometerstand, Fahrstil, Strecke und Extras wie Klimaanlage oder Standheizung. Danach öffnet sich die Kamera. Die Texterkennung läuft vollständig auf dem Telefon und liest Menge, Preis, Betrag, Sorte, Tankstelle und Datum. Sie prüfen die Werte und übernehmen sie.

Klappt es nicht auf Anhieb, können Sie den **Bereich eingrenzen**. Der Ausschnitt wird dann aus dem Originalfoto in voller Auflösung gelesen. Das hilft gerade bei Fotos aus der Hand, auf denen der Bon nur einen Teil des Bildes ausmacht.

<br clear="right">

### Digitaler Bon (QR-Code am Terminal)

Viele Kassen zeigen nach dem Bezahlen einen QR-Code an, z. B. bei Team und Nordoel. Tippen Sie in der neuen Betankung auf **QR-Code** und richten Sie die Kamera darauf. Die App ruft den Bon ab, liest ihn und fragt „Stimmt das?“. Danach ergänzen Sie den Kilometerstand; der Bon hängt als PDF an der Betankung.

- Lässt sich der Bon nicht direkt laden, öffnet sich ein **Browserfenster in der App**. Es übernimmt den Bon von selbst, sobald er erscheint. Läuft die Zahlung noch, wartet es darauf. Erkennt es nichts, tippen Sie auf **Übernehmen** oder auf das PDF auf der Seite.
- Als letzter Weg bleibt das Browser-Symbol oben rechts: Speichern Sie den Bon dort als PDF und wählen Sie **Teilen → Fuel & Wrench**. Eine offene Betankung bleibt dabei erhalten. So lassen sich auch Bons übernehmen, die Sie per E-Mail bekommen.
- Der QR-Code auf **gedruckten** Bons ist meist fürs Finanzamt und enthält weder Liter noch Sorte. Dafür nehmen Sie **Beleg scannen**.

Unter der Notiz finden Sie die **Belege** der Betankung und können auch von Hand Fotos oder PDFs anhängen.

### Tanken im Ausland

<img src="img/de/09-refuel-foreign.png" width="300" align="right">

Im Feld **Währung** wählen Sie die Landeswährung, z. B. DKK. Preis und Betrag tragen Sie dann so ein, wie sie auf dem Bon stehen. Die App holt den Referenzkurs der Europäischen Zentralbank für den Tag der Betankung und zeigt den umgerechneten Betrag. Statistik und Kosten rechnen damit.

Hat Ihre Bank anders abgerechnet, ändern Sie den Kurs einfach von Hand. Der Bon-Scan erkennt die Währung, wenn sie eindeutig auf dem Bon steht (DKK, SEK, £, zł …). Steht dort nur „kr“, wählen Sie sie selbst.

<br clear="right">

### Liste der Betankungen

<img src="img/de/04-refuels.png" width="300" align="right">

Der Reiter **Tanken** zeigt alle Einträge nach Jahren gruppiert, mit Verbrauch und gefahrener Strecke seit der vorherigen Betankung. Antippen öffnet einen Eintrag zum Bearbeiten.

<br clear="right">

## Service, HU/TÜV und Motoröl

<img src="img/de/05-service.png" width="300" align="right">

Der Reiter **Service** zeigt die Werkstatt- und Wartungshistorie. Mit den **Filtern** oben grenzen Sie die Liste ein:

- einmal tippen: **nur** diese Kategorie,
- nochmal tippen: **ohne** diese Kategorie (rot, durchgestrichen),
- ein drittes Mal: Filter aus.

Mehrere Kategorien lassen sich kombinieren, „Alle“ setzt den Filter zurück. Belege und Berichte erscheinen als kleine Vorschau. Antippen der Vorschau öffnet sie direkt.

<br clear="right">

<img src="img/de/10-service-hu.png" width="300" align="right">

**HU/TÜV** ist eine eigene Kategorie mit **Ergebnis** (bestanden, geringe Mängel, erhebliche Mängel) und dem Prüfbericht als Anhang. Bei „bestanden“ oder „geringe Mängel“ setzt die App die nächste HU automatisch auf Prüfdatum plus 24 Monate. Bei erheblichen Mängeln bleibt die Erinnerung bis zur Nachprüfung stehen.

**Ölwechsel**: Bei Wartungseinträgen gibt es den Schalter „Ölwechsel“. Er ist die Grundlage für den Ölverbrauch. **Öl nachgefüllt** ist eine eigene Kategorie mit Menge. Am schnellsten tragen Sie es über die Motoröl-Karte in der Übersicht ein.

<br clear="right">

## Reifen

<img src="img/de/11-tire-set.png" width="300" align="right">

Unter **Service** verwalten Sie Ihre Reifensätze (Sommer, Winter, Ganzjahr) mit Marke, Modell und Größe, beim Motorrad getrennt für vorne und hinten.

- **Reifenalter**: Tragen Sie die letzten 4 Ziffern der DOT-Nummer je Achse ein (z. B. 2321 = Woche 23/2021). Ab 6 Jahren erscheint ein Hinweis, ab 8 Jahren eine Warnung.
- **Laufleistung**: Aus Ihren Radwechseln berechnet die App, wie viele Kilometer jeder Radsatz gefahren ist, insgesamt und je Saison. Beim montierten Satz zählt sie bis zum aktuellen Kilometerstand mit. Mit der Profiltiefe beim Montieren und Einlagern ergibt sich der ungefähre Abrieb. Fehlt bei einem Wechsel der Kilometerstand, steht „mindestens“ davor.
- **Restlaufzeit**: Mit Profiltiefe und Abrieb schätzt die App, wie viele Kilometer noch bleiben, bis das schlechteste Rad die empfohlene Grenze erreicht – 4 mm bei Winter- und Ganzjahresreifen, 3 mm bei Sommerreifen, 2 mm beim Motorrad.
- **Radsatz-Karte**: Was beide Achsen gemeinsam haben, steht oben. Unterscheiden sich die Achsen (Modell, Alter, Laufleistung, Profil), zeigt eine kleine Tabelle die Werte je Achse – beim Profil mit Herkunft und Datum: montiert, eingelagert, gemessen oder neu.
- **Radwechsel**: Ein Service-Eintrag „Radwechsel“ merkt sich, welcher Satz montiert ist, und auf Wunsch die Profiltiefe.
- **Erinnerung „von O bis O“**: Ab Oktober bzw. ab Ostern erinnert die App an den Wechsel, bis Sie ihn eintragen oder „Erledigt“ antippen. Das gilt nur bei zwei Sätzen und nicht bei Ganzjahresreifen.

<br clear="right">

<img src="img/de/11b-tire-renew.png" width="300" align="right">

**Neue Reifen auf einer Achse**: Im Radsatz auf „Neue Reifen auf einer Achse …“ tippen, die Achse wählen und die neuen Reifen mit DOT eintragen. Die App legt dafür einen Reifen-Eintrag in der Service-Historie an. Laufleistung und Abrieb zählen auf dieser Achse ab dem Tag neu, die andere Achse zählt weiter. Hat ein Satz vorne mindestens 0,5 mm mehr Profil als hinten, weist die Karte darauf hin: Die Reifen mit mehr Profil gehören auf die Hinterachse, weil sie das Auto in der Spur und stabil hält.

<br clear="right">


## Kosten

<img src="img/de/06-costs.png" width="300" align="right">

Unter **Kosten** stehen alles außer Sprit und Werkstatt: Versicherung, Steuer, Parken, Maut, Wäsche usw., jeweils mit Beleg als Foto oder PDF.

<br clear="right">

## Statistik und Export

<img src="img/de/12-stats.png" width="300" align="right">

Die **Statistik** (Diagramm-Symbol oben) zeigt jedes Jahr mit Strecke, Verbrauch und Kosten. Antippen klappt die Monate auf. Darunter folgen die Verläufe von Verbrauch und Preis. Der Zeitraum der Diagramme lässt sich über die Chips wählen.

Über das **Teilen-Symbol** erzeugen Sie die **Fahrzeugakte als PDF** – Steckbrief, Kosten je Jahr, Service-Historie mit HU-Ergebnissen und Radsätze, z. B. für den Verkauf oder die Werkstatt. Alternativ exportieren Sie Betankungen, Service und Kosten als CSV-Dateien, z. B. für Excel.

<br clear="right">

<img src="img/de/13-stats-total.png" width="300" align="right">

**Hochrechnung und Gesamtkosten**: Was kostet das Fahrzeug wirklich? Sprit, Service und sonstige Kosten zusammen, pro km, pro 100 km und pro Monat. Darüber steht die **Hochrechnung** fürs laufende Jahr mit Vergleich zum Vorjahr: Sprit wird aufs Jahr hochgerechnet, Werkstattkosten zählen, wie sie angefallen sind, ergänzt um die des Vorjahres für den Rest des Jahres. Bei Saisonkennzeichen zählt nur die Saison. Weiter unten stehen die Ölnachfüllungen pro Jahr mit Ölverbrauch.

<br clear="right">

## Steckbrief

<img src="img/de/14-specs.png" width="300" align="right">

Der **Steckbrief** sammelt, was man immer wieder sucht: Fahrgestellnummer, HSN/TSN, Ölsorte und -menge, Filter, Reifengrößen und -druck, beim Motorrad auch Kette, Ritzel und Gabelöl. Eigene Felder können Sie beliebig hinzufügen.

In der Übersicht **kopiert** ein Antippen den Wert, z. B. für die Versicherung oder eine Teilebestellung. Die **Reihenfolge** legen Sie im Steckbrief oben fest: Eintrag am Griff links ziehen – stufenlos. Mit **+ Bündel** legen Sie eine Gruppe in einem Rutsch an, z. B. „Hinterachsdifferential“ mit den Feldern „Bezeichnung“ und „Teilenummer“: Name eintragen, mit **+ Feld** beliebig benannte Felder hinzufügen oder einen der Vorschläge antippen. Mit **+ Unterbündel** legen Sie innerhalb eines Bündels einen eigenen Block an, z. B. „Öl“ im „Hinterachsdifferential“; in der Übersicht erscheint er als Zwischenüberschrift in derselben Karte. Die Einträge eines Bündels samt Unterbündeln wandern beim Ziehen der Überschrift mit. **+ Linie** setzt eine Trennlinie, die Sie ebenso frei verschieben. In der Übersicht erscheint jeder Abschnitt als eigene Karte mit Symbol, das die App passend zur Überschrift wählt; nach einer Linie beginnt eine neue Karte. Der Stift an einer Überschrift benennt sie um oder löscht sie.

<br clear="right">

### OBD2-Adapter: Kilometerstand automatisch

<img src="img/de/21-obd.png" width="300" align="right">

Unter **Einstellungen → OBD2-Adapter** ordnen Sie jedem Fahrzeug einen Bluetooth-OBD2-Adapter (ELM327) zu und wählen, woran die App eine Fahrt erkennt – beim Auto die Freisprecheinrichtung, beim Motorrad z. B. das Helm-Headset. Beide Geräte müssen vorher in den Bluetooth-Einstellungen von Android gekoppelt sein. Unter **Kilometerstand** wählen Sie, wie die App den Stand ermittelt. Mit **Aus dem Fahrzeug lesen** liest die App während der Fahrt etwa alle anderthalb Minuten mit und ein letztes Mal beim Abstellen; solange das läuft, zeigt Android eine Mitteilung.

**Fahrt aus GPX übernehmen:** Fehlt eine Fahrt (z. B. weil die Aufzeichnung nicht lief), tippen Sie im Reiter **Fahrten** oben auf das Symbol zum Hochladen und wählen eine GPX-Datei, etwa einen Export aus Dawarich. Die App liest Datum, Uhrzeiten und Strecke und schlägt die Kilometerstände aus den Fahrten davor und danach vor – passt die Lücke zur Länge der GPX-Strecke, schließt sie genau diese Lücke, sonst gilt Abfahrt plus GPX-Länge. Beides lässt sich vor dem Übernehmen ändern, ebenso Start, Ziel und Fahrer. Enthält die Datei mehrere Fahrten, trennt die App sie an Lücken ab 10 Minuten (oder ab Ihrer Pausengrenze, wenn die höher ist) und bietet jede einzeln an; Stücke unter 1 km fallen weg. Wählen Sie den Zeitraum beim Export möglichst eng um die Fahrt. Übernommene Strecken werden nicht an Dawarich gesendet.

**Fest verbautes Gerät (Headunit):** Läuft die App auf einem Gerät, das fest im Fahrzeug verbaut ist, schalten Sie beim Fahrzeug **Dieses Gerät ist fest in diesem Fahrzeug verbaut** ein. Ein Auslöser-Gerät ist dann nicht nötig: Die App hält die Verbindung zum Adapter und liest jede Sekunde die Drehzahl. Läuft der Motor, beginnt die Fahrt; geht er aus, endet sie sofort – die App liest ein letztes Mal den Kilometerstand und gleicht ihn als Erstes ab, danach speichert sie die Fahrt mit Endpunkt, sodass der Stand beim Tanken mit dem Handy schon im Feld steht (auch wenn am Handy derselbe Adapter eingetragen ist). Startet der Motor innerhalb der Pausengrenze wieder, wird daraus eine Fahrt mit Pause. Display, Türen oder das Abschalten des Geräts spielen keine Rolle: Die laufende Fahrt wird alle 30 Sekunden gesichert; verliert das Gerät den Strom oder wird die App beendet, trägt sie die Fahrt beim nächsten Start nach (Ende = letzte Lesung). Unabhängig davon übernimmt jedes Gerät vor jedem Abgleich seinen eigenen OBD-Stand ins Fahrzeug. Schalten Sie auf dem Gerät die Akku-Optimierung für die App aus – solange sie aktiv ist, zeigt die OBD-Karte dafür einen Hinweis mit Knopf. Fehlt nur eine einzelne Antwort des Adapters, läuft die Fahrt weiter; erst drei fehlende Antworten hintereinander oder Drehzahl 0 beenden sie. Ist Bluetooth aus oder der Adapter nicht gekoppelt, steht das in der Benachrichtigung, und die App verbindet sich sofort neu, sobald es wieder geht. Beendet das Gerät die App von sich aus, etwa beim Einschlafen, startet sie sich nach etwa 10 Sekunden selbst wieder (nach dem Standby gleich mit dem Aufwachen). Manche Geräte verhindern auch das; tragen Sie die App dann in deren Liste der geschützten Apps ein.

**Wenn der Adapter schweigt:** Antwortet der Adapter im Festeinbau nicht, springt das GPS ein: Die Fahrt beginnt, sobald das Fahrzeug fährt, und endet nach drei Minuten Stillstand. Voraussetzung sind **Streckenverlauf aufzeichnen** und Strom vom Fahrzeug. Die Kilometer schätzt die App dann aus der Strecke, im Fahrtenbuch stehen sie mit „≈“ und dem Hinweis „aus GPS geschätzt“. Liefert der Adapter bei einer späteren Fahrt wieder einen Kilometerstand, berichtigt die App die geschätzten Fahrten. Benutzen Sie das Gerät auch in anderen Fahrzeugen, schalten Sie **GPS springt ein, wenn der Adapter schweigt** aus.

**Mitzählen über die Geschwindigkeit** ist für Fahrzeuge, die ihren Stand nicht herausgeben (z. B. manche Motorräder): Die App liest während der Fahrt jede Sekunde die Geschwindigkeit, summiert daraus die Strecke und gibt alle 30 Sekunden den gezählten Stand weiter – an Fahrtenbuch, Fahrzeug und Abgleich wie einen gelesenen. Ausgangswert ist beim Einschalten der aktuelle Stand des Fahrzeugs, danach jede neue echte Eingabe (Betankung oder von Hand geänderter Stand); bei jeder neuen Eingabe vergleicht die App ihre gezählte mit der tatsächlichen Strecke und lernt daraus einen Abgleich (ab 50 km). Fehlt die Geschwindigkeit großteils, zählt die GPS-Strecke der Fahrt. Die Karte zeigt den Zählstand, die Strecke seit der letzten Eingabe und den Abgleich. Bitte beim Tanken kurz mit dem Tacho vergleichen.

Legen Sie danach eine Betankung oder einen Service-Eintrag an, steht der Kilometerstand schon drin, gekennzeichnet mit **OBD**. Ist der letzte Wert älter als eine halbe Stunde, fragt die App beim Öffnen frisch nach (Zündung an). **Neu lesen** holt den Wert jederzeit neu; was Sie selbst eintippen, überschreibt die App nicht. Gelesen wird zuerst der genormte Kilometerstand, bei BMW der F-Reihe sonst der Wert aus dem Fußraummodul. **Fahrzeug prüfen** (unten auf der Seite OBD2-Adapter) zeigt bei eingeschalteter Zündung, welche Werte der Adapter aus Ihrem Fahrzeug bekommt: Drehzahl, Geschwindigkeit, Kühlmittel- und Öltemperatur, Ladedruck, Raildruck, Öldruck, Temperatur von Ansaugluft und Abgas, Batteriespannung und den Kilometerstand. Gibt das Fahrzeug einen Wert nicht genormt heraus, fragt die App auch auf Herstellerart, wenn sie die Marke kennt (bisher BMW); die Marke erkennt sie an der FIN, die sie weder speichert noch ins Protokoll schreibt. Bei manchen BMW-Dieseln nennt sie der Motorsteuerung dafür kurz, welche Werte sie lesen möchte. Gespeichert oder verstellt wird im Fahrzeug nichts. Das Ergebnis merkt sich die App; **alles außer Drehzahl und Kühlmittel zeichnet sie erst nach dieser Prüfung auf**. Den Öldruck kann sie nur mit laufendem Motor prüfen: Viele Motoren haben dafür keinen Messwert, sondern nur einen Schalter für die Warnleuchte. Welche der gefundenen Werte die App liest, wählen Sie jederzeit beim Fahrzeug unter **Diese Werte aufzeichnen**: Abgewählte fragt sie nicht mehr ab, sie fehlen dann in neuen Fahrten, beim Abgleich und in der Live-Kachel. Die Drehzahl liest sie immer, weil sie daran Fahrten erkennt, speichert sie abgewählt aber nicht. Die Auswahl gilt je Fahrzeug und Gerät; bereits gespeicherte Fahrten bleiben, wie sie sind. Unter **Erweitert** lassen sich die Steuergeräte nach unbekannten Werten durchsuchen. Der zuletzt gelesene Stand zählt sofort als aktueller Kilometerstand (Erinnerungen, Reifen, Übersicht) und wird beim Abstellen synchronisiert; die Mitteilung zeigt ihn während der Fahrt. Liest ein anderes Gerät den Adapter (z. B. das Navi am Motorrad) und tanken Sie mit dem Handy, trägt das Handy den per Abgleich angekommenen Stand ein, sofern er nicht unter der letzten Betankung liegt. Darunter steht **Zuletzt bekannter Stand** mit dem Zeitpunkt, bei mehr als drei Stunden in Rot; bitte kurz mit dem Tacho vergleichen.

### Fahrtenbuch

Mit **Fahrtenbuch führen** unter **Einstellungen → OBD2-Adapter** trägt die App jede erkannte Fahrt mit Beginn, Ende und den Kilometerständen in den Reiter **Fahrten** ein (Reiter wird dabei eingeblendet). Als Fahrer steht der unter **Fahrer auf diesem Gerät** eingetragene Name; tippen Sie eine Fahrt an, um Fahrer oder Orte zu ändern oder die Fahrt zu löschen. **Start- und Zielort speichern** holt bei Fahrtbeginn und -ende die Position per GPS – als Adresse, wenn unter **Standort** die Adresssuche eingeschaltet ist, sonst als Koordinaten. Weil die Fahrterkennung im Hintergrund startet, braucht das den Standortzugriff **Immer zulassen**. Über das Symbol oben exportieren Sie die Fahrten als CSV. Das Fahrtenbuch dient dem eigenen Überblick und ist kein steuerlich anerkanntes Fahrtenbuch; Fahrten, die kein Gerät erkannt hat, fehlen darin.

**Streckenverlauf aufzeichnen** speichert während der Fahrt GPS-Punkte entlang der Strecke (gleiche Freigabe „Immer zulassen“). Darunter wählen Sie die Genauigkeit: **Sehr genau** (ein Punkt alle 25 m, Ortung laufend), **Genau** (ein Punkt alle 50 m, Ortung laufend), **Ausgewogen** (alle 100 m, Ortung laufend – Standard) oder **Sparsam** (Ortung nur alle 30 s, spart Akku, gröbere Strecke). Mit **Am Ladekabel immer genau** zeichnet die App genau auf, solange das Telefon lädt, und wechselt beim Ein- und Ausstecken von selbst. Unter **Erweitert** stellen Sie Punktabstand (25–500 m) und die Pause zwischen Ortungen (1–60 s) frei ein. Unter etwa 10 s bleibt das GPS dauerhaft an; Akku sparen Sie erst mit längeren Pausen. In der Liste zeigt jede Fahrt dann eine kleine Skizze der Strecke; in der geöffneten Fahrt erscheint sie auf einer Karte, die Sie durch Antippen groß und zoombar öffnen. Jede Strecke wird als eigene kleine Datei abgeglichen (mit Ende-zu-Ende-Verschlüsselung verschlüsselt) und beim Löschen der Fahrt mit entfernt. Neben Dauer und Strecke zeigt jede Fahrt die Durchschnittsgeschwindigkeit.

**Uhrzeiten und Pausen:** Ab Version 1.26 speichert die App zu jedem Streckenpunkt die Uhrzeit. Die große Karte einer Fahrt zeigt dann Start mit Uhrzeit, Pausen ab 5 Minuten mit Dauer und das Ziel mit Ankunftszeit. Bei älteren Fahrten ohne Uhrzeiten verteilt die App die Zeiten gleichmäßig zwischen Beginn und Ende. **GPX teilen** (in der geöffneten Fahrt und oben in der großen Karte) gibt die Strecke als GPX-Datei mit Uhrzeiten und Wegpunkten für Start, Pausen und Ziel weiter.

**Geschwindigkeit:** Ab Version 1.33 speichert die App zu jedem Streckenpunkt auch die vom GPS gemessene Geschwindigkeit. Die große Karte einer Fahrt färbt die Strecke danach ein, von Grün (langsam) über Gelb bis Rot (schnell), und zeigt darunter den Verlauf in denselben Farben mit Höchstwert und Durchschnitt. Die Farben beziehen sich immer auf die jeweilige Fahrt; die Legende nennt die Werte dazu. So sind auch auf einer reinen Stadt- oder Autobahnfahrt Unterschiede zu sehen. Tippen Sie in den Verlauf oder ziehen Sie darüber: Die App nennt Geschwindigkeit und Uhrzeit und markiert die Stelle auf der Karte. Bei älteren Fahrten mit Uhrzeiten berechnet die App die Geschwindigkeit aus Strecke und Zeit zwischen zwei Punkten; kurze Spitzen fehlen dort. Beim Teilen als GPX geht die Geschwindigkeit mit.

**Halte:** Stand das Fahrzeug unterwegs mindestens etwa 10 Sekunden, zeigt die Karte dort einen dunklen Punkt, zum Beispiel an einer Ampel; ab etwa zwei Minuten steht die Dauer daneben. Drei oder mehr Halte dicht hintereinander fasst die App als **Stop-and-go** zusammen und umrandet das Stück dunkel. Im Verlauf fällt die Kurve an jedem Halt auf 0, und ein Balken auf der Grundlinie zeigt, wie lange er dauerte. Tippen Sie einen Punkt auf der Karte oder den Balken an, um Dauer und Uhrzeit zu sehen; über der Kurve steht die gesamte Standzeit. Die Dauer ergibt sich aus der Zeit zwischen zwei Streckenpunkten und kann um einige Sekunden abweichen, bei älteren Fahrten auch um mehr. Ab 5 Minuten zählt ein Halt wie bisher als Pause.

**Motorwerte:** Ab Version 1.35 speichert die App zur Strecke auch Motordrehzahl und Kühlmitteltemperatur, ab 1.36 die Öltemperatur, ab 1.39 Ladedruck, Raildruck (Kraftstoffdruck vor den Einspritzdüsen), Öldruck und Batteriespannung, ab 1.42 die Temperatur von Ansaugluft und Abgas – jeweils, wenn das Fahrzeug den Wert liefert. Führen Sie dafür nach dem Update einmal **Fahrzeug prüfen** aus. Über dem Verlauf schalten Sie jeden Wert einzeln zu und ab; die gewählten Kurven stehen untereinander über derselben Zeit, und die App merkt sich die Auswahl. Kühlmittel und Öl teilen sich ein Feld; mit **Temperaturen trennen** bekommt jede Temperatur ihr eigenes. Tippen Sie in den Verlauf, zeigen die Schalter die Werte dieses Augenblicks, auch die der ausgeblendeten Kurven. Bei der Drehzahl nennt die App Höchstwert und Durchschnitt, ebenso bei Lade- und Raildruck, Ansaugluft und Abgas; bei Kühlmittel und Öl den Höchstwert und nach einem Kaltstart, wann 80 °C erreicht waren; bei Öldruck und Batterie den Tiefstwert. Der Ladedruck ist der Druck über dem Luftdruck. Genormt reicht er nur bis etwa 1,5 bar; bei BMW-Dieseln der F-Reihe liest die App deshalb den Wert der Motorsteuerung, der auch darüber stimmt. **Abgas** ist bei diesen Motoren die Temperatur zwischen Turbolader und Katalysator; bei anderen Fahrzeugen heißt der Wert **Katalysator** und ist die genormte Temperatur dort, die mancher Hersteller nur berechnet. Die Ansaugluft wird je nach Motor vor oder hinter dem Ladeluftkühler gemessen. Passen nicht alle Kurven auf den Bildschirm, schieben Sie den Verlauf mit einem Finger nach oben. Aufgezeichnet wird mit einem fest verbauten Gerät und beim Mitzählen über die Geschwindigkeit, denn nur dann fragt die App den Adapter jede Sekunde ab. Nötig ist **Streckenverlauf aufzeichnen**.

**Verlauf vergrößern:** Ziehen Sie im Verlauf zwei Finger auseinander, um ein Stück der Fahrt genauer anzusehen; mit zwei Fingern schieben Sie den Ausschnitt auch weiter. Alle Kurven zoomen gemeinsam, und auf der Karte bleibt nur das gezeigte Stück der Strecke kräftig. **Ganze Fahrt** oder ein Doppeltipp führt zurück. Die Kennwerte über den Kurven gelten immer für die ganze Fahrt.

<img src="img/de/24i-trip-zoom.png" width="300">

**Live-Kachel:** Motorwerte lassen sich während der Fahrt als kleine, durchsichtige Kachel über anderen Apps anzeigen, zum Beispiel über der Navigation. Unter **Das zeigt die Kachel** wählen Sie aus allem, was Ihr Fahrzeug liefert: Öl- und Kühlmitteltemperatur, Ladedruck, Raildruck, Öldruck, Ansaugluft, Abgas, Batterie, Drehzahl und Tempo. Ohne eigene Auswahl zeigt sie Öl und Kühlmittel oder, wenn es keine Öltemperatur gibt, Kühlmittel und Drehzahl. Öl und Kühlmittel haben eine Farbskala und das passende Wort: **noch kalt**, **warm** oder **zu heiß**; ab „zu heiß“ wird das Feld rot. Beim Ladedruck steht unter dem Balken der Höchstwert seit dem Motorstart. Die Batterie wird rot, wenn die Spannung unter den eingestellten Wert fällt (12 V, wenn Sie nichts ändern). Mehrere Felder ordnen Sie in einer oder zwei Reihen an oder in einer schmalen Spalte, die am Rand des Bildschirms Platz findet. Passt die Kachel nicht auf den Bildschirm, wird sie von selbst kleiner. Mit dem Finger schieben Sie die Kachel an jede Stelle, die App merkt sie sich. Antippen blendet ein Kreuz zum Schließen ein. Eingerichtet wird sie unter **Einstellungen → OBD2-Adapter → Live-Kachel**; dort erteilen Sie zuerst die Freigabe von Android und wählen dann, was **beim Motorstart** geschieht: nichts, jedes Mal fragen oder automatisch anzeigen. Beantworten Sie die Frage nicht innerhalb von 10 Sekunden, bleibt die Kachel aus. Nach einem kurzen Halt innerhalb der Pausengrenze fragt die App nicht noch einmal. Von Hand schalten Sie die Kachel jederzeit in der Fahrzeugübersicht oder in der laufenden Mitteilung ein und aus; eine Minute nach dem Abstellen des Motors verschwindet sie von selbst. Größe und Grenzwerte sind einstellbar. Es gibt sie auf fest verbauten Geräten und beim Mitzählen über die Geschwindigkeit. Verweigert Android ab Version 15 die Freigabe („Eingeschränkte Einstellung“), öffnen Sie die App-Info von Fuel & Wrench und wählen oben rechts im Menü **Eingeschränkte Einstellungen zulassen**.

<img src="img/de/27g-live-four.png" width="300"> <img src="img/de/27h-live-column.png" width="300"> <img src="img/de/27-live-question.png" width="300">

**Ganzen Tag als eine Fahrt anzeigen** (unter **Einstellungen → OBD2-Adapter → Fahrtenbuch**) fasst die Liste je Tag zu einer Karte zusammen: erste Abfahrt, letzte Ankunft, Gesamtstrecke, Fahr- und Pausenzeit. Antippen öffnet den Tag auf einer Karte mit allen Fahrten, Start, Pausen und Ziel; darunter stehen die Einzelfahrten, die Sie wie gewohnt bearbeiten. Oben teilen Sie den ganzen Tag als GPX. Gespeichert bleiben die einzelnen Fahrten – der Schalter ändert nur die Anzeige.

**Dawarich:** Betreiben Sie einen eigenen [Dawarich](https://dawarich.app)-Server, schickt die App die Streckenpunkte dorthin – wie eine Tracking-App. Tragen Sie unter **Einstellungen → OBD2-Adapter → Dawarich** die Server-Adresse und Ihren API-Schlüssel ein (in Dawarich unter Ihren Kontoeinstellungen) und wählen Sie, wann gesendet wird: **Sofort (live)** schickt jeden Punkt direkt nach der Ortung, sodass Dawarich die Fahrt live zeigt; **1, 2 oder 5 min** senden paketweise, **Am Fahrtende** alles auf einmal. Ohne Netz warten die Punkte auf dem Gerät und gehen hinaus, sobald wieder Verbindung besteht. Gesendet werden Position, Uhrzeit, Genauigkeit, Höhe und Geschwindigkeit. Es sendet nur das Gerät, das die Fahrt aufzeichnet; per Abgleich angekommene Strecken nie. **Verbindung testen** prüft Adresse und Schlüssel; darunter stehen der letzte Versand und wartende Punkte. Für eine feine Strecke wählen Sie die Stufe **Sehr genau**. Fuel & Wrench ist ein unabhängiges Projekt und nicht mit Dawarich verbunden.

Beginnt innerhalb von 30 Minuten (einstellbar unter **Pausen gehören zur Fahrt bis**) eine neue Fahrt mit demselben Fahrzeug, hängt die App sie an die vorige an; die Pause wird angezeigt, der Durchschnitt zählt nur die Fahrzeit. In einer geöffneten Fahrt vereint **Mit vorheriger Fahrt vereinen** sie von Hand mit der zeitlich davor liegenden Fahrt.

**Fahrt aufteilen:** Umgekehrt macht **Fahrt aufteilen** aus einer geöffneten Fahrt zwei. Gab es unterwegs eine Pause ab 5 Minuten, ist sie schon ausgewählt (bei mehreren die längste): Die erste Fahrt endet an ihrem Beginn, die zweite startet an ihrem Ende, und die Pause fällt heraus. Ohne Pause oder mit **Andere Stelle** schieben Sie einen Regler über die Strecke; trennen Sie an einem kürzeren Halt, fällt auch dessen Standzeit heraus. Die Karte zeigt beide Teile in eigener Farbe, darunter stehen Zeiten, Kilometer und Orte. Den Kilometerstand an der Trennstelle berechnet die App aus der Strecke; Beginn und Ende der ganzen Fahrt bleiben gleich. Den **Ort dazwischen** schlägt sie vor, wenn unter **Standort** die Adresssuche eingeschaltet ist. Strecke, Geschwindigkeit und Motorwerte gehen in die jeweilige Fahrt über. Nötig ist eine aufgezeichnete Strecke mit Uhrzeiten (ab Version 1.26 oder aus GPX). Mit **Mit vorheriger Fahrt vereinen** machen Sie das Aufteilen rückgängig.

<img src="img/de/24b-trip-open.png" width="300"> <img src="img/de/24k-trip-split.png" width="300">

**Fehlende Kilometer:** Schließt der Kilometerstand einer Fahrt nicht an die vorige an, steht dazwischen zum Beispiel „12 km nicht aufgezeichnet“. Mit **Nachtragen** legen Sie dafür eine Fahrt an; Kilometerstände, Orte und Zeitraum sind vorbelegt.

<br clear="right">

## Motorrad und Saisonkennzeichen

<img src="img/de/16-vehicle-edit.png" width="300" align="right">

Unter **Fahrzeug bearbeiten → Zulassung** wählen Sie „Ganzjährig“ oder „Saisonkennzeichen“ mit Monat von und bis, z. B. März bis Oktober. Außerhalb dieses Zeitraums pausieren Benachrichtigungen und der Reifenhinweis. Was in der Pause fällig wird, meldet sich zum Saisonstart. Die Übersicht zeigt den Stand, z. B. „abgemeldet, wieder ab März“.

<br clear="right">

## Erinnerungen

Erinnerungen gibt es nach Kilometern, nach Zeit oder nach beidem, z. B. „Ölwechsel alle 30.000 km oder 2 Jahre“. Rechtzeitig vorher kommt eine Benachrichtigung. Ein passender Service-Eintrag (gleicher Titel) setzt die Erinnerung automatisch zurück. Die HU-Erinnerung legen Sie am einfachsten über **Fahrzeug bearbeiten → HU/TÜV fällig** an.

<img src="img/de/03b-reminders.png" width="300" align="right">

**Ein- und ausklappen**: Alle Erinnerungen stehen als schmale Zeile mit Restzeit, Fälligkeit und Fortschrittsbalken. Antippen klappt eine auf – mit Details, **Erledigt** und **Bearbeiten**; **Alle aufklappen** öffnet alle auf einmal.

<br clear="right">

**Reifen umsetzen**: Bekommen Sie unter „Reifen erneuern“ nur hinten neue Reifen, ist **Bisherige Hinterreifen nach vorne** schon eingeschaltet: Die alten Vorderreifen fallen weg, die bisherigen Hinterreifen kommen samt Laufleistung, Alter und Profil nach vorne (links bleibt links). Umgekehrt geht es genauso. Ohne neue Reifen tauscht **Räder vorne/hinten tauschen** im Radsatz vorne und hinten; das wird als Service-Eintrag gespeichert.

**Radschrauben nachziehen**: Nach einem Radwechsel, neuen Reifen, Arbeiten an Bremsen oder Fahrwerk (Radlager, Stoßdämpfer, Querlenker …) legt die App automatisch eine einmalige Erinnerung an, die Radschrauben nachzuziehen: Sie meldet sich nach 75 km und ist ab 100 km überfällig (beim Motorrad nicht). Mit **Erledigt** verschwindet sie wieder.

**Ablaufdaten**: Für Dinge mit festem Datum – Verbandskasten, Kündigungsfrist der Versicherung, Garantie, Vignette – wählen Sie bei einer neuen Erinnerung oben **Ablaufdatum** und das Datum. 30 Tage vorher kommt die Benachrichtigung. Ist es erneuert, tippen Sie auf **Erneuert** und trägst das neue Datum ein.

## Spritpreise

Mit einem eigenen, kostenlosen Schlüssel von Tankerkönig (Einstellungen → Spritpreise) zeigt die App die aktuellen Preise in der Nähe. Als Standort dient die aktuelle Position oder, wenn sie nicht verfügbar ist, die letzte Betankung.

**Lohnt sich der Umweg?** Bei jeder Tankstelle steht, ob sich der Weg gegenüber der nächstgelegenen lohnt. Gerechnet wird mit Ihrer üblichen Tankmenge, Ihrem Verbrauch und dem Umweg hin und zurück.

## Synchronisation

<img src="img/de/17b-sync.png" width="300" align="right">

Unter **Einstellungen → Synchronisation** wählen Sie oben, womit die App abgleicht: **Garage**, **Nextcloud** oder **WebDAV**. Es gilt immer ein Ziel; die Seite zeigt, womit das Gerät verbunden ist. Dort verbinden Sie die App mit Ihrer eigenen Nextcloud oder einem anderen WebDAV-Server. Am besten nutzen Sie dafür ein App-Passwort. Alle Geräte, die denselben Ordner nutzen, haben denselben Stand, Fotos und Belege eingeschlossen.

Statt einer Nextcloud können Sie auch [Garage](https://github.com/RidgebackAttack/FuelAndWrench/tree/main/garage) nutzen, den eigenen Server zu Fuel & Wrench mit Weboberfläche. Adresse eingeben, auf **Bei Garage anmelden** tippen, im Browser bestätigen, fertig. Einen Ordner brauchen Sie dort nicht. Mit Garage überträgt die App nur geänderte Einträge; die Verschlüsselung ist dabei ausgeschaltet, weil Garage die Daten lesen muss. Unter **Geräte** sehen Sie dann, wann sich jedes Gerät zuletzt gemeldet hat, wann es den Kilometerstand gelesen und eine Fahrt eingetragen hat und ob Android die App dort beendet hat.

Mit **Ende-zu-Ende-Verschlüsselung** liegen auf dem Server nur verschlüsselte Daten. Das Passwort braucht jedes Gerät, ohne Passwort sind die Daten nicht wiederherstellbar. Unter dem Passwort zeigt jedes Gerät eine **Schlüssel-Kennung** (vier Zeichen); sie muss überall gleich sein. Weicht sie ab, hat das Gerät ein anderes Passwort.

Steckbrief, Dokumente, Fotos, Kilometerstand und „Reifen erledigt“ werden einzeln zusammengeführt. Änderungen an unterschiedlichen Teilen auf zwei Geräten überschreiben sich also nicht.

<br clear="right">

## Datenpflege

<img src="img/de/18-maintenance.png" width="300" align="right">

**Einstellungen → Datenpflege** enthält:

- **Datenprüfung**: Findet Tippfehler, z. B. einen rückwärts laufenden Kilometerstand, mehr Menge als in den Tank passt, doppelte Einträge oder ein Datum in der Zukunft. „Passt so“ blendet einen Hinweis dauerhaft aus, auch auf Ihren anderen Geräten.
- **Speicher aufräumen**: Löscht Belege und Fotos, die zu keinem Eintrag mehr gehören, auf dem Gerät und auf dem Server. Vorher sehen Sie, wie viel Platz frei wird.
- **Sync-Protokoll**: Die letzten Synchronisationen mit empfangenen und gesendeten Einträgen.
- **Absturzberichte**: Werden nur auf dem Gerät gespeichert. Weitergegeben werden sie nur, wenn Sie sie über „Teilen“ verschicken.

Gelöschte Einträge bleiben ein Jahr lang als Löschvermerk erhalten, damit jedes Gerät die Löschung mitbekommt, und werden danach automatisch endgültig entfernt.

<br clear="right">

<img src="img/de/19-checks.png" width="300" align="right">

<br clear="right">

## Widget und Kurzbefehle

- **Widget**: Zeigt Verbrauch, Kilometerstand und Spritpreis eines Fahrzeugs auf dem Homescreen und hat Knöpfe für eine neue Betankung oder neue Kosten. Mehrere Fahrzeuge blättern Sie mit dem Pfeil durch.
- **Kurzbefehle**: Ein langer Druck auf das App-Symbol bietet „Betankung“ und „Kosten“ direkt an.

---

Datenschutz: siehe [PRIVACY.md](../../PRIVACY.md). Fragen und Fehler bitte als [Issue auf GitHub](https://github.com/RidgebackAttack/FuelAndWrench/issues).
