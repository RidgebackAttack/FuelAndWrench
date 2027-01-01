# Fuel & Wrench – User manual

[Deutsch](de.md) · [Dansk](da.md)

All pictures show made-up sample data: a diesel estate car and a motorcycle with seasonal registration. They are generated automatically for every new version.

## Contents

0. [Setup assistant](#setup-assistant)
1. [Vehicles](#vehicles)
2. [Vehicle overview](#vehicle-overview)
3. [Refuelling](#refuelling)
4. [Service, inspection and engine oil](#service-inspection-and-engine-oil)
5. [Tires](#tires)
6. [Costs](#costs)
7. [Statistics and export](#statistics-and-export)
8. [Data sheet](#data-sheet)
9. [Motorcycle and seasonal registration](#motorcycle-and-seasonal-registration)
10. [Reminders](#reminders)
11. [Fuel prices](#fuel-prices)
12. [Sync](#sync)
13. [Data care](#data-care)
14. [Widget and shortcuts](#widget-and-shortcuts)

## Setup assistant

On first start an assistant guides you through the setup in eight steps: existing data (Nextcloud, backup, Spritmonitor), first vehicle, the main data sheet fields, an explanation of reminders, templates for oil change, brake fluid and inspection plus the main inspection date and first-aid kit, and the additional features (tire sets, fuel prices, OBD2, sync, updates). Deselected areas are hidden. **Skip** ends the assistant at any time; with **Do not show automatically again** on the first page it will not appear by itself again. Open it again at any time under **Settings → Setup assistant**.

## Vehicles

<img src="img/en/01b-vehicles-order.png" width="300" align="right">
<img src="img/en/01-vehicles.png" width="300" align="right">

The start page lists all vehicles with consumption and last refuel. Tap **+ Vehicle** to add one: name, type (car or motorcycle), fuel, tank size and starting odometer are enough. Photos, units (km/mi, l/gal) and currency can be added later.

You choose the **order**: press and hold a vehicle until it lifts and the double arrows appear, then drag it to where you want it. Letting go saves the order, and after the next sync it applies on all devices. Until you arrange them, vehicles are sorted by name; new ones go to the end.

A vehicle you no longer drive can be **archived**: its data stays, but it no longer shows up in reminders and pickers. In the list it stays below the others.

<br clear="right">

## Vehicle overview

<img src="img/en/02-overview.png" width="300" align="right">

A vehicle has up to five tabs: **Overview**, **Fuel**, **Service**, **Costs** and **Trips**. Under **Settings → Appearance → Tabs** you can hide tabs you don't use; the overview always stays, and the data of hidden tabs is kept and synced as before. The icons at the top lead to fuel prices, statistics and editing.

The overview shows what matters right now:

- **Hints** such as issues in the data, the due tire change (October to Easter) or tires that are too old.
- **Key figures**: average consumption, cost per 100 km, odometer and total cost.
- **Reminders**, e.g. oil change or inspection.

<br clear="right">

<img src="img/en/03-overview-more.png" width="300" align="right">

Further down:

- **Engine oil**: last oil change, oil topped up since and oil consumption. **Top up** records a top-up quickly.
- **Documents**: registration, insurance card, title and the current inspection report. Tap to open the page viewer.
- **Data sheet** with the most important details, see [Data sheet](#data-sheet).

<br clear="right">

## Refuelling

<img src="img/en/07-refuel-new.png" width="300" align="right">

Tap **Refuel** (bottom right) to record a refuel: odometer, amount and either price per litre or total. The other value is calculated.

For accurate consumption:

- Turn on **Full tank** when the tank is full. Partial refuels are added up until the next full one.
- Turn on **Previous refuel not recorded** if you forgot one, so the gap is not averaged.

**Current position** recognises the fuel station. This can be switched off, see privacy.

<br clear="right">

### Scanning a receipt

<img src="img/en/08-odometer-prompt.png" width="300" align="right">

**Scan receipt** first asks for what is not on the receipt: odometer, driving style, route and extras such as air conditioning or auxiliary heating. Then the camera opens. Text recognition runs entirely on the phone and reads amount, price, total, fuel type, station and date. You check the values and apply them.

If it doesn't work right away, **narrow the area**. The selected part is then read from the original photo at full resolution, which helps especially with hand-held photos where the receipt fills only part of the picture.

<br clear="right">

### Digital receipt (QR code on the terminal)

Many tills show a QR code after payment. In a new refuel, tap **QR code** and point the camera at it. The app fetches the receipt, reads it and asks “Is this correct?”. Then add the odometer; the receipt is attached to the refuel as a PDF.

- If the receipt cannot be loaded directly, a **browser window inside the app** opens. It picks up the receipt by itself as soon as it appears, also when the payment is still running. If nothing is recognised, tap **Apply** or the PDF on the page.
- As a last resort use the browser icon at the top right: save the receipt as a PDF there and choose **Share → Fuel & Wrench**. An open refuel form is kept. This also works for receipts you get by e-mail.
- The QR code on **printed** receipts is usually meant for the tax office and contains neither litres nor fuel type. Use **Scan receipt** for those.

Below the note you find the **receipts** of the refuel and can also attach photos or PDFs by hand.

### Refuelling abroad

<img src="img/en/09-refuel-foreign.png" width="300" align="right">

Choose the local **currency**, e.g. DKK, and enter price and total as printed on the receipt. The app fetches the European Central Bank reference rate for the day of the refuel and shows the converted amount. Statistics and costs use that.

If your bank charged a different rate, simply change it. The receipt scan detects the currency when it is clear from the receipt (DKK, SEK, £, zł …). If it only says “kr”, choose it yourself.

<br clear="right">

### Refuel list

<img src="img/en/04-refuels.png" width="300" align="right">

The **Fuel** tab lists all entries grouped by year, with consumption and distance since the previous refuel. Tap an entry to edit it.

<br clear="right">

## Service, inspection and engine oil

<img src="img/en/05-service.png" width="300" align="right">

The **Service** tab shows the workshop and maintenance history. Use the **filters** at the top:

- tap once: **only** this category,
- tap again: **without** this category (red, struck through),
- tap a third time: filter off.

You can combine categories, “All” resets the filter. Receipts and reports appear as small previews; tap a preview to open it directly.

<br clear="right">

<img src="img/en/10-service-hu.png" width="300" align="right">

**Inspection (MOT)** is its own category with a **result** (passed, minor defects, major defects) and the report as attachment. With “passed” or “minor defects”, the next inspection is set automatically to inspection date plus 24 months. With major defects the reminder stays until the re-inspection.

**Oil change**: maintenance entries have an “Oil change” switch, which is the basis for oil consumption. **Oil top-up** is its own category with amount. The quickest way is the engine oil card in the overview.

<br clear="right">

## Tires

<img src="img/en/11-tire-set.png" width="300" align="right">

Under **Service** you manage tire sets (summer, winter, all-season) with brand, model and size, separately for front and rear on a motorcycle.

- **Tire age**: enter the last 4 digits of the DOT number per axle (e.g. 2321 = week 23/2021). A hint appears from 6 years, a warning from 8 years.
- **Mileage**: from your wheel changes the app works out how far each set has been driven, in total and per season. For the mounted set it counts up to the current odometer. Together with the tread depth at mounting and storage this gives the approximate wear. If a change has no odometer reading, “at least” is shown.
- **Remaining life**: from tread depth and wear the app estimates how far you can go until the worst wheel reaches the recommended limit – 4 mm for winter and all-season tires, 3 mm for summer tires, 2 mm for motorcycles.
- **Tire set card**: What both axles share is shown at the top. If the axles differ (model, age, mileage, tread), a small table lists the values per axle – the tread with its source and date: mounted, stored, measured or new.
- **Wheel change**: a service entry “Wheel change” remembers which set is fitted and, if you like, the tread depth.
- **Seasonal reminder**: from October and from Easter the app reminds you of the change until you record it or tap “Done”. This applies only with two sets and not to all-season tires.

<br clear="right">

<img src="img/en/11b-tire-renew.png" width="300" align="right">

**New tires on one axle**: in the wheel set, tap “New tires on one axle…”, choose the axle and enter the new tires with DOT. The app adds a tire entry to the service history. Mileage and wear restart on that axle from that day, the other axle keeps counting. If a set has at least 0.5 mm more tread at the front than at the rear, the card points it out: the tires with more tread belong on the rear axle, which keeps the car on track and stable.

<br clear="right">


## Costs

<img src="img/en/06-costs.png" width="300" align="right">

**Costs** holds everything except fuel and workshop: insurance, tax, parking, tolls, car wash and so on, each with a receipt as photo or PDF.

<br clear="right">

## Statistics and export

<img src="img/en/12-stats.png" width="300" align="right">

**Statistics** (chart icon at the top) shows each year with distance, consumption and cost; tap a year to see the months. Below are the consumption and price charts, whose period you choose with the chips.

The **share icon** creates the **vehicle file as a PDF** – specs, costs per year, service history with inspection results and wheel sets, e.g. for selling the vehicle or for the workshop. Alternatively it exports refuels, service and costs as CSV files, e.g. for Excel.

<br clear="right">

<img src="img/en/13-stats-total.png" width="300" align="right">

**Total cost**: what does the vehicle really cost? Fuel, service and other costs together, per km, per 100 km and per month. Above it is the **forecast** for the current year compared with last year: fuel is projected over the year, workshop costs count as they occurred, plus last year’s for the rest of the year. With seasonal registration only the season counts. Further down are the oil top-ups per year with oil consumption.

<br clear="right">

## Data sheet

<img src="img/en/14-specs.png" width="300" align="right">

The **data sheet** collects what you keep looking for: VIN, manufacturer and type codes, oil type and capacity, filters, tire sizes and pressures, and on a motorcycle also chain, sprockets and fork oil. Add any custom fields you need.

In the overview, a tap **copies** the value, e.g. for the insurer or when ordering parts. Set the **order** at the top of the data sheet: drag an entry by the grip on the left. **+ Group** creates a group in one go, e.g. “Rear differential” with the fields “Designation” and “Part number”: enter a name, add freely named fields with **+ Field** or tap one of the suggestions. **+ Sub-group** adds a block inside a group, e.g. “Oil” in “Rear differential”; in the overview it appears as a subheading in the same card. A group’s entries, sub-groups included, move with it when you drag the heading. **+ Line** adds a divider you can move just as freely. In the overview each section appears as its own card with an icon the app picks to match the heading; a line starts a new card. The pencil on a heading renames or deletes it.

<br clear="right">

### OBD2 adapter: odometer automatically

<img src="img/en/21-obd.png" width="300" align="right">

Under **Settings → OBD2 adapter** you assign a Bluetooth OBD2 adapter (ELM327) to each vehicle and choose what tells the app you are driving – the hands-free kit in the car, e.g. the helmet headset on a motorcycle. Both must be paired in the Android Bluetooth settings first. Under **Odometer** you choose how the app determines it. With **Read from the vehicle** the app reads along about every 90 seconds while driving and once more when you stop; while it does, Android shows a notification.

**Count via speed** is for vehicles that do not reveal their odometer (e.g. some motorcycles): while driving the app reads the speed every second, adds up the distance and passes on the counted odometer every 30 seconds – to the trip log, the vehicle and sync, just like a read one. The starting point is the vehicle's current odometer when you switch it on, then every new real entry (refuel or manually changed odometer); with every new entry the app compares its counted distance with the real one and learns a calibration (from 50 km). If the speed is largely missing, the GPS distance of the trip counts. The card shows the counted odometer, the distance since the last entry and the calibration. Please compare with the instrument when refuelling.

**Import a drive from GPX:** If a drive is missing (e.g. because recording did not run), tap the upload icon at the top of the **Trips** tab and choose a GPX file, for example an export from Dawarich. The app reads date, times and route and suggests the odometer readings from the drives before and after – if the gap matches the length of the GPX route, it closes exactly that gap, otherwise start plus GPX length applies. You can change both before adding, as well as start, destination and driver. If the file contains several drives, the app splits them at gaps of 10 minutes or more (or your break limit if higher) and offers each one; pieces under 1 km are dropped. Choose the time range of the export as tightly around the drive as possible. Imported routes are not sent to Dawarich.

**Permanently installed device (head unit):** If the app runs on a device fixed in the vehicle, switch on **This device is permanently installed in this vehicle** for that vehicle. No trigger device is needed: the app keeps the connection to the adapter and reads the engine speed every second. When the engine runs, the drive starts; when it stops, the drive ends right away – the app reads the odometer once more and syncs it first, then saves the drive with its end point, so the reading is already in the field when you refuel with your phone (even if the same adapter is set on the phone). If the engine starts again within the break limit, it becomes one drive with a break. Display, doors or the device switching off do not matter: the running drive is saved every 30 seconds; if the device loses power or the app is closed, the drive is added at the next start (end = last reading). Independently, every device copies its own OBD reading to the vehicle before each sync. Turn off battery optimisation for the app on the device – while it is active, the OBD card shows a hint with a button for it. If just one answer from the adapter is missing, the drive continues; only three missing answers in a row or an engine speed of 0 end it. If Bluetooth is off or the adapter is not paired, the notification says so, and the app reconnects as soon as possible. If the device closes the app by itself, for example when it goes to sleep, the app restarts after about 10 seconds (after standby as soon as the device wakes up). Some devices prevent even this; add the app to their list of protected apps then.

**If the adapter is silent:** If the adapter of an installed device does not answer, GPS steps in: the drive starts as soon as the vehicle moves and ends after three minutes at a standstill. This needs **Record route** and power from the vehicle. The app then estimates the distance from the route; the trip log shows it with “≈” and the note “estimated from GPS”. As soon as the adapter delivers an odometer reading on a later drive, the app corrects the estimated drives. If you also use the device in other vehicles, turn off **GPS steps in if the adapter is silent**.

When you then add a refuel or service entry, the odometer is already filled in and marked **OBD**. If the last value is older than half an hour, the app asks the vehicle when the screen opens (ignition on). **Read again** fetches it anytime; what you type yourself is never overwritten. The app tries the standard odometer first, on BMW F models otherwise the value from the footwell module. **Check vehicle** (at the bottom of the OBD2 adapter page) shows with the ignition on which values the adapter gets from your vehicle: engine speed, speed, coolant and oil temperature, boost pressure, rail pressure, oil pressure, intake air and exhaust temperature, battery voltage and the odometer. If the vehicle does not provide a value the standard way, the app also asks the manufacturer's way if it knows the make (BMW so far); it recognises the make by the VIN, which it neither stores nor writes to the log. With some BMW diesels it briefly tells the engine control unit which values it wants to read. Nothing in the vehicle is stored or changed. The app remembers the result; **everything except engine speed and coolant is only recorded after this check**. It can only check the oil pressure with the engine running: many engines have no measured value for it, just a switch for the warning light. You can choose at any time which of the values found the app reads, on the vehicle’s card under **Record these values**: it no longer asks for deselected ones, and they are missing in new trips, in the sync and in the live tile. It always reads the engine speed because that is how it detects trips, but does not save it when deselected. The choice applies per vehicle and device; trips already saved stay as they are. Under **Advanced** you can search the control units for unknown values. The last value read counts as the current odometer right away (reminders, tires, overview) and is synced when you switch off; the notification shows it while driving. If another device reads the adapter (e.g. the navigation device on the motorcycle) and you refuel with your phone, the phone fills in the reading that arrived by sync, as long as it is not below the last refuel. Below it you see **Last known reading** with its time, in red if it is more than three hours old; please compare it with the speedometer.

### Trip log

With **Keep trip log** under **Settings → OBD2 adapter**, the app enters every detected drive with start, end and odometer readings in the **Trips** tab (the tab is switched on). The driver is the name set under **Driver on this device**; tap a trip to change the driver or places, or to delete it. **Save start and destination** takes the GPS position at the start and end of the drive – as an address if address lookup is enabled under **Location**, otherwise as coordinates. Because trip detection starts in the background, this needs location access **Allow all the time**. The icon at the top exports the trips as CSV. The trip log is for your own overview and is not a tax-compliant logbook; drives that no device detected are missing.

**Record route** saves GPS points along the route during the drive (same "Allow all the time" access). Below it you choose the accuracy: **Very accurate** (a point every 25 m, location continuously), **Accurate** (a point every 50 m, location continuously), **Balanced** (every 100 m, location continuously – default) or **Economical** (location only every 30 s, saves battery, rougher route). With **Always accurate when charging** the app records accurately while the phone is charging and switches by itself when the cable is plugged in or removed. Under **Advanced** you set point distance (25–500 m) and the pause between fixes (1–60 s) freely. Below about 10 s the GPS stays on permanently; you only save battery with longer pauses. Each trip in the list then shows a small sketch of the route; the opened trip shows it on a map that you tap to open large and zoomable. Each route is synced as its own small file (encrypted with end-to-end encryption) and removed when the trip is deleted. Next to duration and distance, each trip shows the average speed.

**Times and breaks:** From version 1.26 the app stores the time of each route point. The large map of a drive then shows the start with its time, breaks of 5 minutes or more with their length and the arrival with its time. For older drives without times the app spreads the times evenly between start and end. **Share GPX** (in the opened drive and at the top of the large map) passes the route on as a GPX file with times and waypoints for start, breaks and arrival.

**Speed:** From version 1.33 the app also stores the speed measured by GPS at each route point. The large map of a drive colours the route accordingly, from green (slow) through yellow to red (fast), and shows the curve below it in the same colours with top speed and average. The colours always refer to the drive itself; the legend gives the values. This way you see differences even on a drive entirely in town or on the motorway. Tap the curve or drag along it: the app shows speed and time and marks the spot on the map. For older drives with times the app calculates the speed from distance and time between two points; short peaks are missing there. The speed is included when you share the route as GPX.

**Stops:** If the vehicle stood still for at least about 10 seconds on the way, the map shows a dark dot there, for example at a traffic light; from about two minutes the duration is shown next to it. The app combines three or more stops close together as **Stop-and-go** and gives that section a dark outline. In the curve the speed drops to 0 at every stop, and a bar on the baseline shows how long it lasted. Tap a dot on the map or the bar to see duration and time; the total standing time is above the curve. The duration results from the time between two route points and can be off by a few seconds, for older drives by more. From 5 minutes a stop counts as a break, as before.

**Engine values:** From version 1.35 the app also stores engine speed and coolant temperature with the route, from 1.36 the oil temperature, from 1.39 boost pressure, rail pressure (fuel pressure at the injectors), oil pressure and battery voltage, from 1.42 the intake air and exhaust temperature – each if the vehicle provides it. Run **Check vehicle** once after the update for this. Above the curve you switch each value on and off individually; the chosen curves are shown below each other over the same time, and the app remembers your choice. Coolant and oil share one chart; **Separate temperatures** gives each its own. Tap the curves and the switches show the values of that moment, including those of hidden curves. For engine speed, boost, rail pressure, intake air and exhaust the app gives the highest value and the average, for coolant and oil the highest value and, after a cold start, when 80 °C was reached, for oil pressure and battery the lowest value. Boost is the pressure above air pressure. The standard value only reaches about 1.5 bar; on BMW F series diesels the app therefore reads the value of the engine control unit, which is also correct above that. On these engines **Exhaust gas** is the temperature between turbocharger and catalyst; on other vehicles the value is called **Catalyst** and is the standard temperature there, which some manufacturers only calculate. Depending on the engine, the intake air is measured before or after the intercooler. If not all curves fit on the screen, push them up with one finger. This is recorded with a permanently installed device and when counting by speed, because only then does the app query the adapter every second. **Record route** must be switched on.

**Zooming the curves:** Spread two fingers on the curves to look at a part of the trip more closely; with two fingers you also move the section along. All curves zoom together, and on the map only the shown part of the route stays strong. **Whole trip** or a double tap takes you back. The figures above the curves always apply to the whole trip.

<img src="img/en/24i-trip-zoom.png" width="300">

**Live tile:** Engine values can be shown while driving as a small see-through tile over other apps, for example over the navigation. Under **The tile shows** you choose from everything your vehicle provides: oil and coolant temperature, boost pressure, rail pressure, oil pressure, intake air, exhaust gas, battery, engine speed and speed. Without a choice of your own it shows oil and coolant or, if there is no oil temperature, coolant and engine speed. Oil and coolant have a colour scale and the matching word: **still cold**, **warm** or **too hot**; from “too hot” the field turns red. For boost, the highest value since the engine was started is shown below the bar. The battery turns red when the voltage falls below the limit you set (12 V unless you change it). Several fields can be arranged in one or two rows or in a narrow column that fits at the edge of the screen. If the tile does not fit on the screen, it shrinks by itself. Drag the tile anywhere with your finger, the app remembers the position. Tapping shows a cross for closing. Set it up under **Settings → OBD2 adapter → Live tile**: first grant the Android permission, then choose what happens **when the engine starts**: nothing, ask every time or show automatically. If you do not answer the question within 10 seconds, the tile stays off. After a short stop within the break limit the app does not ask again. You can switch the tile on and off by hand at any time in the vehicle overview or in the running notification; it disappears by itself one minute after the engine is switched off. Size and limits are adjustable. It is available on permanently installed devices and when counting via speed. If Android 15 or later refuses the permission (“Restricted setting”), open the app info of Fuel & Wrench and choose **Allow restricted settings** from the menu at the top right.

<img src="img/en/27g-live-four.png" width="300"> <img src="img/en/27h-live-column.png" width="300"> <img src="img/en/27-live-question.png" width="300">

**Show the whole day as one trip** (under **Settings → OBD2 adapter → Trip log**) combines the list into one card per day: first departure, last arrival, total distance, driving and break time. Tapping it opens the day on a map with all drives, start, breaks and arrival; the single drives are listed below and can be edited as usual. At the top you share the whole day as GPX. The single drives stay stored – the switch only changes the display.

**Dawarich:** If you run your own [Dawarich](https://dawarich.app) server, the app sends the route points there – like a tracking app. Under **Settings → OBD2 adapter → Dawarich** enter the server address and your API key (in Dawarich under your account settings) and choose when to send: **Immediately (live)** sends each point right after the fix so Dawarich shows the drive live; **1, 2 or 5 min** send in packages, **At the end of the drive** all at once. Without network the points wait on the device and go out as soon as there is a connection again. Sent are position, time, accuracy, altitude and speed. Only the device recording the drive sends; routes that arrived by sync never. **Test connection** checks address and key; below you see the last transfer and waiting points. For a fine route choose the level **Very accurate**. Fuel & Wrench is an independent project and not affiliated with Dawarich.

If a new trip with the same vehicle starts within 30 minutes (adjustable under **Breaks belong to the trip up to**), the app adds it to the previous one; the break is shown and the average counts only driving time. In an opened trip, **Merge with previous trip** joins it by hand with the trip before it.

**Split trip:** The other way round, **Split trip** turns an opened trip into two. If there was a break of 5 minutes or more on the way, it is already selected (the longest one if there are several): the first trip ends where the break starts, the second begins where it ends, and the break is dropped. Without a break, or with **Another spot**, you move a slider along the route; if you split at a shorter stop, its standing time is dropped as well. The map shows both parts in their own colour, with times, distances and places below. The app calculates the odometer reading at the split from the route; start and end of the whole trip stay the same. It suggests the **Place in between** if address lookup is enabled under **Location**. Route, speed and engine values move to the respective trip. This needs a recorded route with times (from version 1.26 or from GPX). **Merge with previous trip** undoes the split.

<img src="img/en/24b-trip-open.png" width="300"> <img src="img/en/24k-trip-split.png" width="300">

**Missing distance:** If the odometer reading of a drive does not follow on from the previous one, a note such as “12 km not recorded” appears in between. **Add** creates a drive for it; readings, places and period are filled in.

<br clear="right">

## Motorcycle and seasonal registration

<img src="img/en/16-vehicle-edit.png" width="300" align="right">

Under **Edit vehicle → Registration**, choose “All year” or “Seasonal” with a month range, e.g. March to October. Outside that period, notifications and the tire hint pause; anything that falls due shows up when the season starts. The overview shows the state, e.g. “off the road, back from March”.

<br clear="right">

## Reminders

Reminders work by distance, by time or both, e.g. “oil change every 30,000 km or 2 years”. A notification comes in good time beforehand. A matching service entry (same title) resets the reminder automatically. The inspection reminder is easiest to set via **Edit vehicle → Inspection due**.

<img src="img/en/03b-reminders.png" width="300" align="right">

**Collapse and expand**: every reminder is a slim row with time left, due date and progress bar. Tap one to expand it – with details, **Done** and **Edit**; **Expand all** opens all of them at once.

<br clear="right">

**Moving tires**: If you get new tires only on the rear under “Renew tires”, **Move previous rear tires to the front** is already on: the old front tires are dropped, the previous rear tires move to the front with their mileage, age and tread (left stays left). The other way round works too. Without new tires, **Swap wheels front/rear** in the tire set swaps front and rear; it is saved as a service entry.

**Retighten wheel bolts**: After a wheel change, new tires, brake or suspension work (wheel bearings, shocks, control arms …) the app automatically adds a one-off reminder to retighten the wheel bolts: it shows up after 75 km and is overdue from 100 km (not for motorcycles). **Done** removes it again.

**Expiry dates**: for things with a fixed date – first aid kit, insurance notice period, warranty, vignette – choose **Expiry date** at the top of a new reminder and pick the date. The notification comes 30 days before. Once renewed, tap **Renewed** and enter the new date.

## Fuel prices

With your own free key from Tankerkönig (Germany only; Settings → Fuel prices), the app shows current prices nearby, based on your current position or, if that is not available, the last refuel.

**Worth the detour?** Each station shows whether the trip pays off compared to the nearest one, based on your usual fill, your consumption and the detour there and back.

## Sync

<img src="img/en/17b-sync.png" width="300" align="right">

Under **Settings → Synchronization** you choose at the top what the app syncs with: **Garage**, **Nextcloud** or **WebDAV**. There is always one target; the page shows what the device is connected to. There you connect the app to your own Nextcloud or another WebDAV server, ideally with an app password. All devices using the same folder share the same data, including photos and receipts.

Instead of a Nextcloud you can use [Garage](https://github.com/RidgebackAttack/FuelAndWrench/tree/main/garage), the own server for Fuel & Wrench with a web interface. Enter the address, tap **Sign in to Garage**, confirm in the browser, done. No folder is needed there. With Garage the app only transfers changed entries; encryption is turned off because Garage has to read the data. Under **Devices** you then see when each device last reported, when it read the odometer and added a drive, and whether Android stopped the app there.

With **end-to-end encryption**, only encrypted data is stored on the server. Every device needs the password; without it the data cannot be recovered. Below the password, each device shows a **key ID** (four characters); it must be the same everywhere. If it differs, that device has a different password.

Data sheet, documents, photos, odometer and “tires done” are merged separately, so changes to different parts on two devices don't overwrite each other.

<br clear="right">

## Data care

<img src="img/en/18-maintenance.png" width="300" align="right">

**Settings → Data care** contains:

- **Data check**: finds typos such as an odometer going backwards, more fuel than the tank holds, duplicates or a date in the future. “It's fine” hides a hint permanently, on your other devices too.
- **Clean up storage**: deletes receipts and photos that no longer belong to any entry, on the device and on the server. You see beforehand how much space it frees.
- **Sync log**: the latest syncs with received and sent entries.
- **Crash reports**: stored only on the device and passed on only if you send them via “Share”.

Deleted entries are kept for a year as a deletion note so every device learns about the deletion, and are then removed for good automatically.

<br clear="right">

<img src="img/en/19-checks.png" width="300" align="right">

<br clear="right">

## Widget and shortcuts

- **Widget**: shows consumption, odometer and fuel price of a vehicle on the home screen, with buttons for a new refuel or new cost. Use the arrow to switch between vehicles.
- **Shortcuts**: a long press on the app icon offers “Refuel” and “Cost” directly.

---

Privacy: see [PRIVACY.md](../../PRIVACY.md). Questions and bugs: please open an [issue on GitHub](https://github.com/RidgebackAttack/FuelAndWrench/issues).
