package de.spritbuch.app

import android.content.Context
import androidx.core.content.edit

/*
 * OBD2 über einen ELM327-kompatiblen Bluetooth-Adapter – Übersicht der Dateien:
 *  ObdPrefs      Einstellungen je Fahrzeug (bleiben auf dem Gerät, Bluetooth-Kopplungen sind gerätebezogen)
 *  Elm327        Verbindung zum Adapter
 *  ObdSession    Gespräch mit dem Fahrzeug: Kilometerstand und Motorwerte lesen
 *  ObdParse      Auswertung der Antworten; ObdSafe lässt bei der Steuergeräte-Suche nur lesende Anfragen durch
 *  EngineWays    Motorwerte eines Fahrzeugs und der Weg zu jedem; Dde = Eigenheiten der BMW-Dieselsteuerung
 *  ObdDrive      Dienst der Fahrterkennung (Handy/Navi und Festeinbau); ObdTrigger startet und beendet ihn
 *  TripRecording Die laufende Fahrt mit Strecke, Orten und Motorwerten; TripSaver speichert sie
 *  KmCounter     Kilometerstand über die Geschwindigkeit mitzählen
 *  DriveNotification  Benachrichtigungen des Dienstes
 *  LiveTile      Motorwerte während der Fahrt über anderen Apps
 *  VehicleCheck  „Fahrzeug prüfen“: welche Werte es gibt und auf welchem Weg
 *  ObdProbe      Suche nach unbekannten Werten (BMW)
 *  EcuSearch     Steuergeräte-Suche (Motorrad)
 * Im Fahrzeug wird nie etwas gespeichert oder verstellt.
 */

/** Gerätebezogene OBD-Einstellungen je Fahrzeug. */
object ObdPrefs {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("obd", Context.MODE_PRIVATE)

    /** Bluetooth-Adresse des OBD-Adapters dieses Fahrzeugs. */
    fun adapter(ctx: Context, vehicleId: String): String = sp(ctx).getString("adapter.$vehicleId", "") ?: ""
    fun setAdapter(ctx: Context, vehicleId: String, address: String) = sp(ctx).edit { putString("adapter.$vehicleId", address) }

    /** Bluetooth-Gerät, dessen Verbindung eine Fahrt anzeigt (Freisprecheinrichtung, Helm-Headset). */
    fun trigger(ctx: Context, vehicleId: String): String = sp(ctx).getString("trigger.$vehicleId", "") ?: ""
    fun setTrigger(ctx: Context, vehicleId: String, address: String) = sp(ctx).edit { putString("trigger.$vehicleId", address) }

    /** Kilometerstand: nicht ermitteln, aus dem Fahrzeug lesen oder über die Geschwindigkeit mitzählen. */
    const val KM_OFF = "off"
    const val KM_READ = "read"
    const val KM_COUNT = "count"
    fun kmMode(ctx: Context, vehicleId: String): String =
        sp(ctx).getString("kmMode.$vehicleId", null) ?: if (sp(ctx).getBoolean("auto.$vehicleId", false)) KM_READ else KM_OFF
    fun setKmMode(ctx: Context, vehicleId: String, mode: String) = sp(ctx).edit { putString("kmMode.$vehicleId", mode) }

    /** Kilometerstand automatisch ermitteln (lesen oder mitzählen) – während der Fahrt und beim Anlegen von Einträgen. */
    fun auto(ctx: Context, vehicleId: String): Boolean = kmMode(ctx, vehicleId) != KM_OFF
    fun counting(ctx: Context, vehicleId: String): Boolean = kmMode(ctx, vehicleId) == KM_COUNT

    /** Weg, der zuletzt funktioniert hat: „a6“ (Standard) oder „bmw“ (Fußraummodul). */
    fun method(ctx: Context, vehicleId: String): String = sp(ctx).getString("method.$vehicleId", "") ?: ""
    fun setMethod(ctx: Context, vehicleId: String, m: String) = sp(ctx).edit { putString("method.$vehicleId", m) }

    /** Motorwerte, die die App liest: alles Gefundene ohne das Abgewählte. */
    fun ways(ctx: Context, vehicleId: String): EngineWays = foundWays(ctx, vehicleId) - unwanted(ctx, vehicleId)

    /** Motorwerte, die in den Einstellungen zur Wahl stehen: Die Drehzahl gibt jedes Fahrzeug heraus. */
    fun available(ctx: Context, vehicleId: String): List<EngineValue> = (foundWays(ctx, vehicleId).ways.keys + EngineValue.RPM).sorted()

    /** Abgewählte Motorwerte. Die Drehzahl liest die App trotzdem, weil sie daran Fahrten erkennt, zeichnet sie aber nicht auf. */
    fun unwanted(ctx: Context, vehicleId: String): Set<EngineValue> =
        sp(ctx).getStringSet("unwanted.$vehicleId", null).orEmpty().mapNotNull(EngineValue::of).toSet()
    fun setUnwanted(ctx: Context, vehicleId: String, values: Set<EngineValue>) =
        sp(ctx).edit { putStringSet("unwanted.$vehicleId", values.map { it.key }.toSet()) }

    /** Motorwerte, die das Fahrzeug laut „Fahrzeug prüfen“ herausgibt. Bis App 1.38 war nur der Weg zur Öltemperatur gespeichert. */
    fun foundWays(ctx: Context, vehicleId: String): EngineWays =
        sp(ctx).getString("ways.$vehicleId", null)?.let(EngineWays::decode)
            ?: EngineWays().run { copy(ways = ways + EngineWays.decode("oil=" + sp(ctx).getString("oil.$vehicleId", "")).ways) }
    fun setWays(ctx: Context, vehicleId: String, ways: EngineWays) = sp(ctx).edit { putString("ways.$vehicleId", ways.encode()); remove("oil.$vehicleId") }

    /** Batteriespannung in Hundertstel Volt, unter der die Live-Kachel warnt. */
    fun batteryLimit(ctx: Context, vehicleId: String): Int = sp(ctx).getInt("battery.$vehicleId", 1200)
    fun setBatteryLimit(ctx: Context, vehicleId: String, limit: Int) = sp(ctx).edit { putInt("battery.$vehicleId", limit) }

    /** Grenzen für „warm“ und „zu heiß“ in der Live-Kachel. */
    fun coolantLimits(ctx: Context, vehicleId: String) = limits(ctx, "coolant.$vehicleId", TempLimits.COOLANT)
    fun oilLimits(ctx: Context, vehicleId: String) = limits(ctx, "oilTemp.$vehicleId", TempLimits.OIL)
    fun setCoolantLimits(ctx: Context, vehicleId: String, l: TempLimits) = setLimits(ctx, "coolant.$vehicleId", l)
    fun setOilLimits(ctx: Context, vehicleId: String, l: TempLimits) = setLimits(ctx, "oilTemp.$vehicleId", l)
    private fun limits(ctx: Context, key: String, default: TempLimits) = TempLimits(sp(ctx).getInt("warm.$key", default.warm), sp(ctx).getInt("hot.$key", default.hot))
    private fun setLimits(ctx: Context, key: String, l: TempLimits) = sp(ctx).edit { putInt("warm.$key", l.warm); putInt("hot.$key", l.hot) }

    /** „Fahrzeug prüfen“ hat eine andere Marke als BMW erkannt: keine BMW-Abfragen an dieses Fahrzeug. */
    fun notBmw(ctx: Context, vehicleId: String): Boolean = sp(ctx).getBoolean("notBmw.$vehicleId", false)
    fun setNotBmw(ctx: Context, vehicleId: String, v: Boolean) = sp(ctx).edit { putBoolean("notBmw.$vehicleId", v) }

    /** Zuletzt gelesener Kilometerstand (in km) und Zeitpunkt. */
    fun lastKm(ctx: Context, vehicleId: String): Int = sp(ctx).getInt("km.$vehicleId", 0)
    fun lastAt(ctx: Context, vehicleId: String): Long = sp(ctx).getLong("at.$vehicleId", 0L)
    fun setLast(ctx: Context, vehicleId: String, km: Int, at: Long) =
        sp(ctx).edit { putInt("km.$vehicleId", km); putLong("at.$vehicleId", at) }

    /** Fahrzeuge, deren Fahrt an diesem Gerät erkannt wird. */
    fun vehiclesForTrigger(ctx: Context, address: String): List<String> =
        sp(ctx).all.keys.filter { it.startsWith("trigger.") && sp(ctx).getString(it, "") == address }
            .map { it.removePrefix("trigger.") }
            .filter { auto(ctx, it) && adapter(ctx, it).isNotEmpty() }

    /** Steuergeräte, die die Suche schon vollständig ausgelesen hat (Tiefensuche wird dann übersprungen). */
    fun deepDone(ctx: Context, vehicleId: String): Set<String> = sp(ctx).getStringSet("deep.$vehicleId", null)?.toSet() ?: emptySet()
    fun addDeepDone(ctx: Context, vehicleId: String, key: String) =
        sp(ctx).edit { putStringSet("deep.$vehicleId", deepDone(ctx, vehicleId) + key) }

    /** 11-Bit-Kennungen, die das Fahrzeug selbst sendet – die Suche benutzt sie nie. */
    fun busyIds(ctx: Context, vehicleId: String): Set<Int> =
        sp(ctx).getStringSet("busy.$vehicleId", null)?.mapNotNull { it.toIntOrNull(16) }?.toSet() ?: emptySet()
    fun addBusyIds(ctx: Context, vehicleId: String, ids: Set<Int>) =
        sp(ctx).edit { putStringSet("busy.$vehicleId", (busyIds(ctx, vehicleId) + ids).map { "%03X".format(it) }.toSet()) }

    /** Gedächtnis der Steuergeräte-Suche für dieses Fahrzeug. */
    fun searchMemory(ctx: Context, vehicleId: String) = SearchMemory(
        deepDone(ctx, vehicleId), busyIds(ctx, vehicleId),
        { addDeepDone(ctx, vehicleId, it) }, { addBusyIds(ctx, vehicleId, it) },
    )

    /** Bereit zum automatischen Lesen? */
    fun ready(ctx: Context, vehicleId: String) = auto(ctx, vehicleId) && adapter(ctx, vehicleId).isNotEmpty()
}
