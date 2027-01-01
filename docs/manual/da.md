# Fuel & Wrench – Brugervejledning

[Deutsch](de.md) · [English](en.md)

Alle billeder viser opdigtede eksempeldata: en dieselstationcar og en motorcykel med sæsonindregistrering. De laves automatisk ved hver ny version.

## Indhold

0. [Opsætningsassistent](#opsætningsassistent)
1. [Køretøjer](#køretøjer)
2. [Oversigt over et køretøj](#oversigt-over-et-køretøj)
3. [Tankning](#tankning)
4. [Service, syn og motorolie](#service-syn-og-motorolie)
5. [Dæk](#dæk)
6. [Omkostninger](#omkostninger)
7. [Statistik og eksport](#statistik-og-eksport)
8. [Datablad](#datablad)
9. [Motorcykel og sæsonindregistrering](#motorcykel-og-sæsonindregistrering)
10. [Påmindelser](#påmindelser)
11. [Brændstofpriser](#brændstofpriser)
12. [Synkronisering](#synkronisering)
13. [Datapleje](#datapleje)
14. [Widget og genveje](#widget-og-genveje)

## Opsætningsassistent

Ved første start fører en assistent dig gennem opsætningen i otte trin: eksisterende data (Nextcloud, sikkerhedskopi, Spritmonitor), første køretøj, de vigtigste felter i databladet, en forklaring af påmindelser, skabeloner for olieskift, bremsevæske og eftersyn samt syn og førstehjælpskasse og de ekstra funktioner (dæksæt, brændstofpriser, OBD2, synkronisering, opdateringer). Fravalgte områder skjules. **Spring over** afslutter assistenten når som helst; med **Vis ikke automatisk igen** på første side vises den ikke af sig selv igen. Du åbner den igen når som helst under **Indstillinger → Opsætningsassistent**.

## Køretøjer

<img src="img/da/01b-vehicles-order.png" width="300" align="right">
<img src="img/da/01-vehicles.png" width="300" align="right">

Startsiden viser alle køretøjer med forbrug og seneste tankning. Med **+ Køretøj** opretter du et nyt: navn, type (bil eller motorcykel), brændstof, tankstørrelse og kilometertal ved start er nok. Fotos, enheder (km/mi, l/gal) og valuta kan tilføjes senere.

**Rækkefølgen** bestemmer du selv: hold et køretøj nede, til det løfter sig og dobbeltpilene vises, og træk det derhen, hvor du vil have det. Når du slipper, er rækkefølgen gemt, og efter næste synkronisering gælder den på alle enheder. Uden egen rækkefølge sorteres efter navn; nye køretøjer kommer sidst.

Et køretøj, du ikke længere kører, kan **arkiveres**: dataene bevares, men det vises ikke længere i påmindelser og valglister. På listen står det under de andre.

<br clear="right">

## Oversigt over et køretøj

<img src="img/da/02-overview.png" width="300" align="right">

Et køretøj har op til fem faner: **Oversigt**, **Tankning**, **Service**, **Omkostninger** og **Ture**. Under **Indstillinger → Udseende → Faner** kan du skjule faner, du ikke bruger; oversigten er altid synlig, og dataene i skjulte faner bevares og synkroniseres som før. Ikonerne øverst fører til brændstofpriser, statistik og redigering.

Oversigten viser det, der er vigtigt lige nu:

- **Hint** som afvigelser i dataene, det forestående dækskifte (oktober til påske) eller for gamle dæk.
- **Nøgletal**: gennemsnitsforbrug, udgifter pr. 100 km, kilometertal og samlede udgifter.
- **Påmindelser**, f.eks. olieskift eller syn.

<br clear="right">

<img src="img/da/03-overview-more.png" width="300" align="right">

Længere nede:

- **Motorolie**: sidste olieskift, olie påfyldt siden og olieforbrug. Med **Påfyld** registrerer du hurtigt en påfyldning.
- **Dokumenter**: registreringsattest, forsikringskort, typeattest og den aktuelle synsrapport. Tryk for at åbne sidevisningen.
- **Datablad** med de vigtigste oplysninger, se [Datablad](#datablad).

<br clear="right">

## Tankning

<img src="img/da/07-refuel-new.png" width="300" align="right">

Med **Tankning** (nederst til højre) registrerer du en tankning: kilometertal, mængde og enten pris pr. liter eller beløb i alt. Den anden værdi beregnes.

For et præcist forbrug:

- Slå **Fuld tank** til, når tanken er fuld. Delvise tankninger lægges sammen indtil næste fulde tankning.
- Slå **Forrige tankning ikke registreret** til, hvis du har glemt en, så hullet ikke indgår i gennemsnittet.

**Aktuel position** genkender tankstationen. Det kan slås fra, se privatliv.

<br clear="right">

### Scan kvittering

<img src="img/da/08-odometer-prompt.png" width="300" align="right">

**Scan kvittering** spørger først om det, der ikke står på kvitteringen: kilometertal, kørestil, strækning og ekstra som aircondition eller parkeringsvarmer. Derefter åbner kameraet. Tekstgenkendelsen kører helt på telefonen og læser mængde, pris, beløb, brændstof, tankstation og dato. Du kontrollerer værdierne og overtager dem.

Hvis det ikke lykkes med det samme, kan du **afgrænse området**. Udsnittet læses så fra originalfotoet i fuld opløsning, hvilket især hjælper ved fotos taget i hånden, hvor kvitteringen kun fylder en del af billedet.

<br clear="right">

### Digital kvittering (QR-kode på terminalen)

Mange kasser viser en QR-kode efter betalingen. Tryk på **QR-kode** i en ny tankning, og ret kameraet mod koden. Appen henter kvitteringen, læser den og spørger „Er det korrekt?“. Derefter tilføjer du kilometertallet; kvitteringen vedhæftes tankningen som PDF.

- Kan kvitteringen ikke hentes direkte, åbnes et **browservindue i appen**. Det overtager selv kvitteringen, så snart den vises – også mens betalingen stadig er i gang. Genkendes intet, trykker du på **Anvend** eller på PDF-filen på siden.
- Som sidste udvej er der browsersymbolet øverst til højre: gem kvitteringen som PDF, og vælg **Del → Fuel & Wrench**. En åben tankning bevares. Det virker også med kvitteringer, du får på e-mail.
- QR-koden på **trykte** kvitteringer er som regel til skattevæsenet og indeholder hverken liter eller brændstoftype. Brug **Scan kvittering** til dem.

Under noten finder du tankningens **kvitteringer** og kan også selv vedhæfte fotos eller PDF-filer.

### Tankning i udlandet

<img src="img/da/09-refuel-foreign.png" width="300" align="right">

Vælg den lokale **valuta**, f.eks. DKK, og indtast pris og beløb som på kvitteringen. Appen henter Den Europæiske Centralbanks referencekurs for dagen og viser det omregnede beløb. Statistik og udgifter regner med det.

Har din bank brugt en anden kurs, ændrer du den bare. Kvitteringsscanningen genkender valutaen, når den fremgår tydeligt (DKK, SEK, £, zł …). Står der kun “kr”, vælger du den selv.

<br clear="right">

### Liste over tankninger

<img src="img/da/04-refuels.png" width="300" align="right">

Fanen **Tankning** viser alle poster grupperet efter år med forbrug og kørt strækning siden forrige tankning. Tryk på en post for at redigere den.

<br clear="right">

## Service, syn og motorolie

<img src="img/da/05-service.png" width="300" align="right">

Fanen **Service** viser værksteds- og vedligeholdelseshistorikken. Brug **filtrene** øverst:

- tryk én gang: **kun** denne kategori,
- tryk igen: **uden** denne kategori (rød, overstreget),
- tryk tredje gang: filter fra.

Kategorier kan kombineres, “Alle” nulstiller. Bilag og rapporter vises som små forhåndsvisninger; tryk for at åbne dem direkte.

<br clear="right">

<img src="img/da/10-service-hu.png" width="300" align="right">

**Syn** er en egen kategori med **resultat** (bestået, mindre mangler, væsentlige mangler) og rapporten som bilag. Ved “bestået” eller “mindre mangler” sættes næste syn automatisk til synsdatoen plus 24 måneder. Ved væsentlige mangler bliver påmindelsen stående til omsynet.

**Olieskift**: vedligeholdelsesposter har kontakten “Olieskift”, som er grundlaget for olieforbruget. **Olie påfyldt** er en egen kategori med mængde. Hurtigst går det via motorolie-kortet i oversigten.

<br clear="right">

## Dæk

<img src="img/da/11-tire-set.png" width="300" align="right">

Under **Service** administrerer du dæksæt (sommer, vinter, helår) med mærke, model og størrelse, på motorcykel separat for og bag.

- **Dækalder**: indtast de sidste 4 cifre i DOT-nummeret pr. aksel (f.eks. 2321 = uge 23/2021). Fra 6 år vises et hint, fra 8 år en advarsel.
- **Kørsel**: ud fra dine hjulskift beregner appen, hvor langt hvert hjulsæt har kørt, i alt og pr. sæson. For det monterede sæt tæller den op til det aktuelle kilometertal. Sammen med mønsterdybden ved montering og opbevaring giver det det omtrentlige slid. Mangler et skift kilometertallet, står der “mindst”.
- **Restlevetid**: ud fra mønsterdybde og slid anslår appen, hvor langt du kan køre, til det dårligste hjul når den anbefalede grænse – 4 mm for vinter- og helårsdæk, 3 mm for sommerdæk, 2 mm for motorcykler.
- **Dæksætkort**: Det, begge aksler har til fælles, står øverst. Er akslerne forskellige (model, alder, kørte km, mønster), viser en lille tabel værdierne pr. aksel – mønstret med kilde og dato: monteret, opbevaret, målt eller ny.
- **Hjulskift**: en servicepost “Hjulskift” husker, hvilket sæt der er monteret, og om ønsket mønsterdybden.
- **Sæsonpåmindelse**: fra oktober og fra påske minder appen om skiftet, indtil du registrerer det eller trykker “Udført”. Kun ved to sæt og ikke ved helårsdæk.

<br clear="right">

<img src="img/da/11b-tire-renew.png" width="300" align="right">

**Nye dæk på en aksel**: tryk i hjulsættet på “Nye dæk på en aksel …”, vælg akslen og indtast de nye dæk med DOT. Appen opretter en dækpost i servicehistorikken. Kørsel og slid tælles forfra på den aksel fra den dag, den anden aksel tæller videre. Har et sæt mindst 0,5 mm mere mønster foran end bagpå, gør kortet opmærksom på det: dækkene med mest mønster hører til på bagakslen, som holder bilen i sporet og stabil.

<br clear="right">


## Omkostninger

<img src="img/da/06-costs.png" width="300" align="right">

**Omkostninger** rummer alt undtagen brændstof og værksted: forsikring, afgift, parkering, vejafgift, vask osv., hver med bilag som foto eller PDF.

<br clear="right">

## Statistik og eksport

<img src="img/da/12-stats.png" width="300" align="right">

**Statistik** (diagramikonet øverst) viser hvert år med strækning, forbrug og udgifter; tryk på et år for at se månederne. Nedenunder følger forbrugs- og prisgrafer, hvis periode du vælger med knapperne.

Med **del-ikonet** laver du **køretøjsmappen som PDF** – data, udgifter pr. år, servicehistorik med synsresultater og hjulsæt, f.eks. ved salg eller til værkstedet. Alternativt eksporterer du tankninger, service og udgifter som CSV-filer, f.eks. til Excel.

<br clear="right">

<img src="img/da/13-stats-total.png" width="300" align="right">

**Samlede udgifter**: hvad koster køretøjet egentlig? Brændstof, service og øvrige udgifter tilsammen, pr. km, pr. 100 km og pr. måned. Ovenover står **fremskrivningen** for indeværende år sammenlignet med sidste år: brændstof fremskrives for året, værkstedsudgifter tæller som afholdt, suppleret med sidste års for resten af året. Ved sæsonindregistrering tæller kun sæsonen. Længere nede står oliepåfyldninger pr. år med olieforbrug.

<br clear="right">

## Datablad

<img src="img/da/14-specs.png" width="300" align="right">

**Databladet** samler det, man altid leder efter: stelnummer, typekoder, olietype og -mængde, filtre, dækstørrelser og -tryk, på motorcykel også kæde, tandhjul og forgaffelolie. Tilføj egne felter efter behov.

I oversigten **kopierer** et tryk værdien, f.eks. til forsikringen eller ved bestilling af dele. **Rækkefølgen** bestemmer du øverst i databladet: træk en post i grebet til venstre. **+ Gruppe** opretter en gruppe i ét hug, f.eks. “Bagakseldifferentiale” med felterne “Betegnelse” og “Varenummer”: skriv et navn, tilføj frit navngivne felter med **+ Felt** eller tryk på et af forslagene. **+ Undergruppe** tilføjer en blok inde i en gruppe, f.eks. “Olie” i “Bagakseldifferentiale”; i oversigten vises den som mellemoverskrift i samme kort. En gruppes poster, undergrupper inklusive, flytter med, når du trækker overskriften. **+ Linje** tilføjer en skillelinje, som du også flytter frit. I oversigten vises hvert afsnit som sit eget kort med et symbol, som appen vælger efter overskriften; efter en linje begynder et nyt kort. Blyanten ved en overskrift omdøber eller sletter den.

<br clear="right">

### OBD2-adapter: kilometertal automatisk

<img src="img/da/21-obd.png" width="300" align="right">

Under **Indstillinger → OBD2-adapter** tildeler du hvert køretøj en Bluetooth-OBD2-adapter (ELM327) og vælger, hvad der fortæller appen, at du kører – i bilen håndfrisættet, på motorcyklen f.eks. hjelmens headset. Begge skal først parres i Androids Bluetooth-indstillinger. Under **Kilometertal** vælger du, hvordan appen finder det. Med **Læs fra køretøjet** læser appen med cirka hvert halvandet minut under kørslen og en sidste gang, når du stopper; imens viser Android en meddelelse.

**Tæl via hastigheden** er til køretøjer, der ikke oplyser kilometertallet (f.eks. nogle motorcykler): Under kørslen læser appen hastigheden hvert sekund, lægger strækningen sammen og videregiver hvert 30. sekund det talte kilometertal – til kørebog, køretøj og synkronisering som et læst. Udgangspunktet er køretøjets aktuelle kilometertal, når du slår det til, derefter hver ny ægte indtastning (tankning eller manuelt ændret kilometertal); ved hver ny indtastning sammenligner appen den talte med den faktiske strækning og lærer en justering (fra 50 km). Mangler hastigheden for det meste, tæller turens GPS-strækning. Kortet viser det talte kilometertal, strækningen siden sidste indtastning og justeringen. Sammenlign venligst med instrumentet ved tankning.

**Importér tur fra GPX:** Mangler en tur (f.eks. fordi optagelsen ikke kørte), trykker du øverst på fanen **Ture** på ikonet til upload og vælger en GPX-fil, for eksempel en eksport fra Dawarich. Appen læser dato, tidspunkter og rute og foreslår kilometertallene ud fra turene før og efter – passer hullet til GPX-rutens længde, lukker den præcis det hul, ellers gælder afgang plus GPX-længde. Begge kan ændres, før du tilføjer, ligesom start, mål og fører. Indeholder filen flere ture, deler appen dem ved huller på 10 minutter eller mere (eller din pausegrænse, hvis den er højere) og tilbyder hver enkelt; stykker under 1 km udelades. Vælg eksportens tidsrum så tæt om turen som muligt. Importerede ruter sendes ikke til Dawarich.

**Fast monteret enhed (headunit):** Kører appen på en enhed, der er fast monteret i køretøjet, slår du **Denne enhed er fast monteret i dette køretøj** til for køretøjet. Der er ikke brug for en udløserenhed: Appen holder forbindelsen til adapteren og læser omdrejningstallet hvert sekund. Kører motoren, starter turen; slukkes den, slutter turen straks – appen læser kilometertallet en sidste gang og synkroniserer det først, derefter gemmes turen med slutpunkt, så værdien allerede står i feltet, når du tanker med telefonen (også selv om den samme adapter er valgt på telefonen). Starter motoren igen inden for pausegrænsen, bliver det én tur med pause. Display, døre eller at enheden slukkes betyder intet: Den igangværende tur gemmes hvert 30. sekund; mister enheden strømmen, eller lukkes appen, tilføjes turen ved næste start (slut = seneste aflæsning). Uafhængigt heraf overfører hver enhed sin egen OBD-værdi til køretøjet før hver synkronisering. Slå batterioptimering fra for appen på enheden – så længe den er aktiv, viser OBD-kortet en henvisning med en knap. Mangler blot ét svar fra adapteren, fortsætter turen; først tre manglende svar i træk eller omdrejningstal 0 afslutter den. Er Bluetooth slukket, eller er adapteren ikke parret, står det i notifikationen, og appen forbinder igen, så snart det er muligt. Lukker enheden selv appen, for eksempel når den går i dvale, starter appen igen efter cirka 10 sekunder (efter standby, så snart enheden vågner). Nogle enheder forhindrer også dette; føj i så fald appen til enhedens liste over beskyttede apps.

**Hvis adapteren er tavs:** Svarer adapteren ikke på en fast monteret enhed, træder GPS til: Turen starter, så snart køretøjet kører, og slutter efter tre minutters stilstand. Det kræver **Optag rute** og strøm fra køretøjet. Appen anslår så kilometerne ud fra ruten; i kørebogen står de med »≈« og »anslået ud fra GPS«. Når adapteren på en senere tur igen leverer et kilometertal, retter appen de anslåede ture. Bruger du også enheden i andre køretøjer, slår du **GPS træder til, hvis adapteren er tavs** fra.

Når du derefter opretter en tankning eller en serviceregistrering, står kilometertallet der allerede, markeret med **OBD**. Er den seneste værdi ældre end en halv time, spørger appen køretøjet, når skærmen åbnes (tænding slået til). **Læs igen** henter værdien når som helst; det, du selv skriver, overskrives aldrig. Appen prøver først det standardiserede kilometertal, på BMW F-serien ellers værdien fra fodrumsmodulet. **Tjek køretøj** (nederst på siden OBD2-adapter) viser med tændingen slået til, hvilke værdier adapteren får fra dit køretøj: omdrejninger, hastighed, kølevæske- og olietemperatur, ladetryk, railtryk, olietryk, temperaturen på indsugningsluft og udstødning, batterispænding og kilometertal. Giver køretøjet ikke en værdi på standardmåden, spørger appen også på producentens måde, hvis den kender mærket (indtil videre BMW); mærket genkendes på stelnummeret, som hverken gemmes eller skrives i loggen. Ved nogle BMW-dieselbiler fortæller den kort motorstyringen, hvilke værdier den vil læse. Intet i køretøjet gemmes eller ændres. Appen husker resultatet; **alt andet end omdrejninger og kølevæske optages først efter dette tjek**. Olietrykket kan kun tjekkes med motoren i gang: Mange motorer har ingen målt værdi, kun en kontakt til advarselslampen. Hvilke af de fundne værdier appen læser, vælger du når som helst ved køretøjet under **Optag disse værdier**: Fravalgte spørger den ikke længere efter, og de mangler i nye ture, i synkroniseringen og i live-feltet. Omdrejningerne læses altid, fordi appen genkender ture på dem, men de gemmes ikke, når de er fravalgt. Valget gælder pr. køretøj og enhed; allerede gemte ture forbliver, som de er. Under **Avanceret** kan styreenhederne gennemsøges efter ukendte værdier. Den senest læste værdi gælder straks som aktuelt kilometertal (påmindelser, dæk, oversigt) og synkroniseres, når du slukker; meddelelsen viser den under kørslen. Læser en anden enhed adapteren (f.eks. navigationen på motorcyklen), og du tanker med telefonen, udfylder telefonen den værdi, der er kommet via synkronisering, hvis den ikke er lavere end ved seneste tankning. Nedenunder står **Senest kendte stand** med tidspunkt, med rødt hvis den er mere end tre timer gammel; sammenlign venligst med speedometeret.

### Kørebog

Med **Før kørebog** under **Indstillinger → OBD2-adapter** indfører appen hver registreret tur med start, slut og kilometertal under fanen **Ture** (fanen slås til). Som fører står navnet fra **Fører på denne enhed**; tryk på en tur for at ændre fører eller steder eller slette den. **Gem start- og slutsted** henter GPS-positionen ved turens start og slut – som adresse, hvis adresseopslag er slået til under **Placering**, ellers som koordinater. Fordi turregistreringen starter i baggrunden, kræver det placeringsadgang **Tillad altid**. Med ikonet øverst eksporterer du turene som CSV. Kørebogen er til eget overblik og ikke en skattegodkendt kørebog; ture, som ingen enhed har registreret, mangler.

**Optag rute** gemmer GPS-punkter langs ruten under kørslen (samme adgang "Tillad altid"). Nedenunder vælger du nøjagtigheden: **Meget nøjagtig** (et punkt hver 25 m, løbende placering), **Nøjagtig** (et punkt hver 50 m, løbende placering), **Afbalanceret** (hver 100 m, løbende placering – standard) eller **Sparsom** (placering kun hver 30 s, sparer batteri, grovere rute). Med **Altid nøjagtig ved opladning** optager appen nøjagtigt, mens telefonen oplades, og skifter selv, når kablet sættes i eller tages ud. Under **Avanceret** indstiller du punktafstand (25–500 m) og pausen mellem placeringer (1–60 s) frit. Under ca. 10 s forbliver GPS tændt hele tiden; batteri sparer du først med længere pauser. Hver tur i listen viser så en lille skitse af ruten; den åbnede tur viser den på et kort, som du trykker på for at åbne stort og med zoom. Hver rute synkroniseres som sin egen lille fil (krypteret med end-to-end-kryptering) og fjernes, når turen slettes. Ud over varighed og strækning viser hver tur gennemsnitshastigheden.

**Tidspunkter og pauser:** Fra version 1.26 gemmer appen tidspunktet for hvert rutepunkt. Det store kort over en tur viser så start med klokkeslæt, pauser på 5 minutter eller mere med varighed og målet med ankomsttid. For ældre ture uden tidspunkter fordeler appen tiderne jævnt mellem start og slut. **Del GPX** (i den åbnede tur og øverst på det store kort) videregiver ruten som GPX-fil med tidspunkter og waypoints for start, pauser og mål.

**Hastighed:** Fra version 1.33 gemmer appen også den hastighed, GPS måler ved hvert rutepunkt. Det store kort over en tur farver ruten derefter, fra grøn (langsom) over gul til rød (hurtig), og viser forløbet nedenunder i de samme farver med højeste hastighed og gennemsnit. Farverne gælder altid den enkelte tur; forklaringen på kortet viser værdierne. Så kan du også se forskelle på en ren by- eller motorvejstur. Tryk på kurven eller træk hen over den: Appen viser hastighed og klokkeslæt og markerer stedet på kortet. For ældre ture med tidspunkter beregner appen hastigheden ud fra strækning og tid mellem to punkter; korte toppe mangler dér. Hastigheden følger med, når du deler ruten som GPX.

**Stop:** Holdt køretøjet stille undervejs i mindst ca. 10 sekunder, viser kortet en mørk prik dér, f.eks. ved et lyskryds; fra ca. to minutter står varigheden ved siden af. Tre eller flere stop tæt efter hinanden samler appen som **Køkørsel** og giver stykket en mørk kant. I forløbet falder kurven til 0 ved hvert stop, og en bjælke på grundlinjen viser, hvor længe det varede. Tryk på en prik på kortet eller på bjælken for at se varighed og klokkeslæt; over kurven står den samlede tid i stilstand. Varigheden beregnes ud fra tiden mellem to rutepunkter og kan afvige nogle sekunder, for ældre ture også mere. Fra 5 minutter tæller et stop som pause ligesom før.

**Motorværdier:** Fra version 1.35 gemmer appen også motorens omdrejninger og kølevæskens temperatur sammen med ruten, fra 1.36 olietemperaturen, fra 1.39 ladetryk, railtryk (brændstoftrykket ved indsprøjtningsdyserne), olietryk og batterispænding, fra 1.42 temperaturen på indsugningsluft og udstødning – hver især, hvis køretøjet leverer værdien. Kør **Tjek køretøj** én gang efter opdateringen. Over forløbet slår du hver værdi til og fra enkeltvis; de valgte kurver vises under hinanden over samme tid, og appen husker valget. Kølevæske og olie deler ét felt; med **Del temperaturerne** får hver sit eget. Tryk i forløbet, så viser knapperne værdierne for det øjeblik, også for skjulte kurver. For omdrejninger, ladetryk, railtryk, indsugning og udstødning viser appen højeste værdi og gennemsnit, for kølevæske og olie højeste værdi og efter en koldstart, hvornår 80 °C var nået, for olietryk og batteri den laveste værdi. Ladetrykket er trykket over lufttrykket. Den standardiserede værdi når kun til ca. 1,5 bar; på BMW-dieselbiler i F-serien læser appen derfor motorstyringens værdi, som også passer derover. **Udstødning** er på disse motorer temperaturen mellem turbolader og katalysator; på andre køretøjer hedder værdien **Katalysator** og er standardtemperaturen dér, som nogle producenter kun beregner. Indsugningsluften måles alt efter motor før eller efter ladeluftkøleren. Er der ikke plads til alle kurver på skærmen, skubber du forløbet op med en finger. Det optages med en fast monteret enhed og ved tælling via hastigheden, for kun da spørger appen adapteren hvert sekund. **Optag rute** skal være slået til.

**Zoom i forløbet:** Spred to fingre i forløbet for at se nærmere på et stykke af turen; med to fingre flytter du også udsnittet. Alle kurver zoomer sammen, og på kortet forbliver kun det viste stykke af ruten kraftigt. **Hele turen** eller et dobbelttryk fører tilbage. Nøgletallene over kurverne gælder altid for hele turen.

<img src="img/da/24i-trip-zoom.png" width="300">

**Live-felt:** Motorværdier kan under kørslen vises som et lille gennemsigtigt felt over andre apps, f.eks. over navigationen. Under **Feltet viser** vælger du mellem alt, hvad køretøjet leverer: olie- og kølevæsketemperatur, ladetryk, railtryk, olietryk, indsugning, udstødning, batteri, omdrejninger og fart. Uden eget valg vises olie og kølevæske eller, hvis der ikke er nogen olietemperatur, kølevæske og omdrejninger. Olie og kølevæske har en farveskala og det passende ord: **stadig kold**, **varm** eller **for varm**; fra »for varm« bliver feltet rødt. Ved ladetrykket står den højeste værdi siden motorstart under bjælken. Batteriet bliver rødt, når spændingen falder under den indstillede grænse (12 V, hvis du ikke ændrer noget). Flere felter kan placeres i én eller to rækker eller i en smal kolonne, der passer ved kanten af skærmen. Passer feltet ikke på skærmen, bliver det mindre af sig selv. Træk feltet hvorhen du vil med fingeren, appen husker stedet. Et tryk viser et kryds til at lukke. Det sættes op under **Indstillinger → OBD2-adapter → Live-felt**: Giv først Androids tilladelse, og vælg derefter, hvad der sker, **når motoren starter**: intet, spørg hver gang eller vis automatisk. Svarer du ikke inden for 10 sekunder, vises feltet ikke. Efter et kort stop inden for pausegrænsen spørger appen ikke igen. Manuelt slår du feltet til og fra når som helst i køretøjets oversigt eller i den løbende meddelelse; et minut efter at motoren er slukket, forsvinder det af sig selv. Størrelse og grænser kan indstilles. Det findes på fast monterede enheder og ved tælling via hastigheden. Afviser Android 15 eller nyere tilladelsen (»Begrænset indstilling«), åbner du app-info for Fuel & Wrench og vælger **Tillad begrænsede indstillinger** i menuen øverst til højre.

<img src="img/da/27g-live-four.png" width="300"> <img src="img/da/27h-live-column.png" width="300"> <img src="img/da/27-live-question.png" width="300">

**Vis hele dagen som én tur** (under **Indstillinger → OBD2-adapter → Kørebog**) samler listen til ét kort pr. dag: første afgang, sidste ankomst, samlet strækning, køre- og pausetid. Et tryk åbner dagen på et kort med alle ture, start, pauser og mål; de enkelte ture står nedenunder og kan redigeres som vanligt. Øverst deler du hele dagen som GPX. De enkelte ture bliver gemt – kontakten ændrer kun visningen.

**Dawarich:** Driver du din egen [Dawarich](https://dawarich.app)-server, sender appen rutepunkterne dertil – som en tracking-app. Under **Indstillinger → OBD2-adapter → Dawarich** indtaster du serveradressen og din API-nøgle (i Dawarich under dine kontoindstillinger) og vælger, hvornår der sendes: **Straks (live)** sender hvert punkt lige efter placeringen, så Dawarich viser turen live; **1, 2 eller 5 min** sender i pakker, **Ved turens slut** alt på én gang. Uden netværk venter punkterne på enheden og sendes, så snart der er forbindelse igen. Der sendes position, tidspunkt, nøjagtighed, højde og hastighed. Kun den enhed, der optager turen, sender; ruter, der er kommet via synkronisering, aldrig. **Test forbindelse** kontrollerer adresse og nøgle; nedenunder ses seneste afsendelse og ventende punkter. Til en fin rute vælger du niveauet **Meget nøjagtig**. Fuel & Wrench er et uafhængigt projekt og ikke forbundet med Dawarich.

Starter en ny tur med samme køretøj inden for 30 minutter (kan indstilles under **Pauser hører til turen op til**), føjer appen den til den forrige; pausen vises, og gennemsnittet tæller kun køretiden. I en åbnet tur sammenlægger **Sammenlæg med forrige tur** den manuelt med turen før.

**Del turen:** Omvendt gør **Del turen** en åbnet tur til to. Var der undervejs en pause på mindst 5 minutter, er den allerede valgt (ved flere den længste): Den første tur slutter, hvor pausen begynder, den anden starter, hvor den slutter, og pausen udgår. Uden pause eller med **Et andet sted** trækker du en skyder langs ruten; deler du ved et kortere stop, udgår ventetiden også. Kortet viser begge dele i hver sin farve, og nedenunder står tider, kilometer og steder. Kilometertallet ved delingen beregner appen ud fra ruten; start og slut på hele turen forbliver uændret. **Sted imellem** foreslår den, hvis adresseopslag er slået til under **Placering**. Rute, hastighed og motorværdier følger med til den pågældende tur. Det kræver en optaget rute med tidspunkter (fra version 1.26 eller fra GPX). **Sammenlæg med forrige tur** fortryder delingen.

<img src="img/da/24b-trip-open.png" width="300"> <img src="img/da/24k-trip-split.png" width="300">

**Manglende kilometer:** Følger kilometertallet for en tur ikke efter den forrige, står der for eksempel »12 km ikke optaget« imellem. Med **Tilføj** opretter du en tur for det; kilometertal, steder og periode er udfyldt.

<br clear="right">

## Motorcykel og sæsonindregistrering

<img src="img/da/16-vehicle-edit.png" width="300" align="right">

Under **Rediger køretøj → Indregistrering** vælger du “Hele året” eller “Sæson” med måned fra og til, f.eks. marts til oktober. Uden for perioden holder notifikationer og dækpåmindelsen pause; det, der forfalder, vises ved sæsonstart. Oversigten viser status, f.eks. “afmeldt, igen fra marts”.

<br clear="right">

## Påmindelser

Påmindelser fungerer efter kilometer, tid eller begge, f.eks. “olieskift hver 30.000 km eller 2 år”. En notifikation kommer i god tid. En matchende servicepost (samme titel) nulstiller påmindelsen automatisk. Synspåmindelsen opretter du nemmest via **Rediger køretøj → Syn forfalder**.

<img src="img/da/03b-reminders.png" width="300" align="right">

**Fold sammen og ud**: alle påmindelser står som en smal linje med resttid, forfaldsdato og statuslinje. Tryk på en for at folde den ud – med detaljer, **Udført** og **Rediger**; **Fold alle ud** åbner dem alle på én gang.

<br clear="right">

**Flyt dæk**: Får du under “Forny dæk” kun nye dæk bagpå, er **Flyt de hidtidige bagdæk frem** allerede slået til: de gamle fordæk udgår, de hidtidige bagdæk flytter frem med kørte km, alder og mønster (venstre forbliver venstre). Den anden vej fungerer også. Uden nye dæk bytter **Byt hjul for/bag** i dæksættet for og bag; det gemmes som en serviceregistrering.

**Efterspænd hjulbolte**: Efter hjulskift, nye dæk, arbejde på bremser eller undervogn (hjullejer, støddæmpere, bærearme …) opretter appen automatisk en engangspåmindelse om at efterspænde hjulboltene: den melder sig efter 75 km og er overskredet fra 100 km (ikke for motorcykler). Med **Udført** forsvinder den igen.

**Udløbsdatoer**: til ting med en fast dato – førstehjælpskasse, forsikringens opsigelsesfrist, garanti, vignet – vælger du **Udløbsdato** øverst i en ny påmindelse og vælger datoen. Notifikationen kommer 30 dage før. Når den er fornyet, trykker du på **Fornyet** og indtaster den nye dato.

## Brændstofpriser

Med din egen gratis nøgle fra Tankerkönig (kun Tyskland; Indstillinger → Brændstofpriser) viser appen aktuelle priser i nærheden ud fra din position eller, hvis den ikke er tilgængelig, den seneste tankning.

**Kan omvejen betale sig?** Ved hver tank står, om turen kan betale sig i forhold til den nærmeste, ud fra din sædvanlige tankning, dit forbrug og omvejen frem og tilbage.

## Synkronisering

<img src="img/da/17b-sync.png" width="300" align="right">

Under **Indstillinger → Synkronisering** vælger du øverst, hvad appen synkroniserer med: **Garage**, **Nextcloud** eller **WebDAV**. Der er altid ét mål; siden viser, hvad enheden er forbundet med. Her forbinder du appen med din egen Nextcloud eller en anden WebDAV-server, helst med en app-adgangskode. Alle enheder, der bruger samme mappe, har de samme data, inklusive fotos og bilag.

I stedet for en Nextcloud kan du bruge [Garage](https://github.com/RidgebackAttack/FuelAndWrench/tree/main/garage), den egne server til Fuel & Wrench med webgrænseflade. Indtast adressen, tryk på **Log ind på Garage**, bekræft i browseren, færdig. Der skal ikke vælges en mappe. Med Garage overfører appen kun ændrede poster; krypteringen er slået fra, fordi Garage skal kunne læse dataene. Under **Enheder** ser du så, hvornår hver enhed sidst har meldt sig, hvornår den har læst kilometertallet og registreret en tur, og om Android har stoppet appen der.

Med **end-to-end-kryptering** ligger der kun krypterede data på serveren. Hver enhed skal bruge adgangskoden; uden den kan dataene ikke gendannes. Under adgangskoden viser hver enhed et **nøgle-id** (fire tegn); det skal være ens overalt. Afviger det, har enheden en anden adgangskode.

Datablad, dokumenter, fotos, kilometertal og “dæk skiftet” flettes separat, så ændringer af forskellige dele på to enheder ikke overskriver hinanden.

<br clear="right">

## Datapleje

<img src="img/da/18-maintenance.png" width="300" align="right">

**Indstillinger → Datapleje** indeholder:

- **Datatjek**: finder tastefejl som et kilometertal, der går baglæns, mere brændstof end tanken rummer, dubletter eller en dato i fremtiden. “Det passer” skjuler et hint permanent, også på dine andre enheder.
- **Ryd op i lager**: sletter bilag og fotos, der ikke længere hører til nogen post, på enheden og på serveren. Du ser på forhånd, hvor meget plads der frigøres.
- **Synkroniseringslog**: de seneste synkroniseringer med modtagne og sendte poster.
- **Nedbrudsrapporter**: gemmes kun på enheden og gives kun videre, hvis du sender dem via “Del”.

Slettede poster gemmes et år som sletningsnote, så alle enheder får sletningen med, og fjernes derefter automatisk for altid.

<br clear="right">

<img src="img/da/19-checks.png" width="300" align="right">

<br clear="right">

## Widget og genveje

- **Widget**: viser forbrug, kilometertal og brændstofpris for et køretøj på startskærmen med knapper til ny tankning eller ny omkostning. Skift køretøj med pilen.
- **Genveje**: et langt tryk på appikonet tilbyder “Tankning” og “Omkostning” direkte.

---

Privatliv: se [PRIVACY.md](../../PRIVACY.md). Spørgsmål og fejl: opret venligst et [issue på GitHub](https://github.com/RidgebackAttack/FuelAndWrench/issues).
