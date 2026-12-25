package de.spritbuch.app

import kotlinx.serialization.Serializable

// Abgleich mit Garage: Es gehen nur geänderte Einträge hin und her, nicht der ganze Bestand.

/** Anfrage eines Geräts: alles, was sich bei ihm geändert hat, und bis wohin es den Server schon kennt. */
@Serializable
data class SyncRequest(val since: Long = 0, val changes: SyncData = SyncData(), val status: DeviceStatus? = null)

/** Zustand eines Geräts, wie es ihn beim Abgleich meldet. Zeiten in ms, 0 = noch nie. */
@Serializable
data class DeviceStatus(
    val app: String = "",
    val android: String = "",
    val model: String = "",
    /** Fest in diesem Fahrzeug verbaut; leer = nicht fest verbaut. */
    val fixedVehicle: String = "",
    /** Letzter Kilometerstand, den der Adapter geliefert hat. */
    val odometerAt: Long = 0,
    /** Letzte Fahrt, die dieses Gerät eingetragen hat. */
    val tripAt: Long = 0,
    /** Wann und warum Android die App zuletzt beendet hat. */
    val exitAt: Long = 0,
    val exit: String = "",
    /** Dabei ist die App abgestürzt oder hängen geblieben: ein Fehler, keine Warnung. */
    val exitFailed: Boolean = false,
    /** Im Festeinbau: Android darf die App im Standby beenden (Akku-Optimierung aktiv). */
    val batteryLimited: Boolean = false,
)

/** Gerät eines Kontos mit seinem letzten gemeldeten Zustand. */
@Serializable
data class DeviceInfo(val id: String, val name: String, val lastSeen: Long, val self: Boolean = false, val status: DeviceStatus? = null)

/** Antwort: was das Gerät noch nicht kennt, und der neue Stand des Servers. */
@Serializable
data class SyncResponse(
    val seq: Long,
    val changes: SyncData,
    /** Kennung des Kontos; ändert sie sich, gehört der gemerkte Stand zu einem anderen Bestand. */
    val account: String = "",
    /** Der Server kennt den genannten Stand nicht (z. B. aus einer Sicherung zurückgespielt) → vollständig abgleichen. */
    val reset: Boolean = false,
)

/** Auskunft über das angemeldete Gerät; daran erkennt die App, dass sie mit Garage spricht. */
@Serializable
data class GarageInfo(val garage: String = "", val user: String = "", val device: String = "", val account: String = "")

/**
 * Was ein Gerät sich zwischen zwei Abgleichen merkt: den Stand des Servers und je Eintrag eine Prüfzahl des Inhalts,
 * der dort bekannt ist. Verglichen wird der Inhalt, nicht die Uhrzeit – so gehen auch Einträge mit, die eine
 * zurückgespielte Sicherung oder eine falsch gehende Uhr mit altem Zeitstempel geändert hat.
 */
@Serializable
data class DeltaState(
    val account: String = "",
    val seq: Long = 0,
    val templatesUpdatedAt: Long = 0,
    val known: Map<String, Int> = emptyMap(),
) {
    /** Einträge aus [local], die der Server so noch nicht hat. */
    fun changes(local: SyncData): SyncData = local.filterRecords { key, record -> known[key] != record.hashCode() }
        .let { if (local.templatesUpdatedAt > templatesUpdatedAt) it else it.copy(reminderTemplates = emptyList(), templatesUpdatedAt = 0) }

    /** Neuer Stand nach einem Abgleich: [sent] und [response] sind jetzt auf dem Server bekannt; [local] ist der Bestand danach. */
    fun after(sent: SyncData, response: SyncResponse, local: SyncData): DeltaState {
        val now = known.toMutableMap()
        // Reihenfolge wichtig: Die Fassung des Servers gilt, wenn er eine andere behalten hat
        for (d in listOf(sent, response.changes)) d.filterRecords { key, record -> now[key] = record.hashCode(); false }
        val present = HashSet<String>()
        local.filterRecords { key, _ -> present += key; false }
        return DeltaState(
            response.account, response.seq,
            maxOf(templatesUpdatedAt, sent.templatesUpdatedAt, response.changes.templatesUpdatedAt),
            now.filterKeys { it in present },
        )
    }
}

/** Behält die Datensätze, für die [keep] (Schlüssel aus Art und Kennung, Datensatz) wahr ist; Vorlagen bleiben. */
fun SyncData.filterRecords(keep: (String, Any) -> Boolean): SyncData = copy(
    vehicles = vehicles.filter { keep("vehicle/" + it.id, it) },
    refuels = refuels.filter { keep("refuel/" + it.id, it) },
    reminders = reminders.filter { keep("reminder/" + it.id, it) },
    services = services.filter { keep("service/" + it.id, it) },
    tireSets = tireSets.filter { keep("tireSet/" + it.id, it) },
    expenses = expenses.filter { keep("expense/" + it.id, it) },
    trips = trips.filter { keep("trip/" + it.id, it) },
)

/** Anzahl der Datensätze (ohne Vorlagen). */
fun SyncData.count(): Int =
    vehicles.size + refuels.size + reminders.size + services.size + tireSets.size + expenses.size + trips.size
