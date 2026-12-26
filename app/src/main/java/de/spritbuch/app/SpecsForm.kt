package de.spritbuch.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.Serializable
import java.util.UUID

/** Eigenes Feld, Bündel (ohne Titel eine Linie) oder Unterbündel im Steckbrief-Formular; [value] haben nur Felder. */
data class SpecEntry(val id: String, val title: String = "", val value: String = "") : Serializable

/**
 * Eingaben im Steckbrief: Felder, Bündel, Unterbündel und ihre Reihenfolge. Alles hat eine Kennung: vordefinierte Felder ihren
 * Schlüssel, „c:…“ eigene Felder, „s:…“ Bündel und Linien, „u:…“ Unterbündel. Zu einem Bündel gehört, was in [sequence] bis
 * zum nächsten Bündel oder zur nächsten Linie folgt.
 */
@Stable
class SpecsForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    private var vehicleType by saved("Auto")
    /** Vordefinierte Felder: Schlüssel → Wert. */
    val values by savedMap()
    var own by saved(listOf<SpecEntry>())
        private set
    private var sections by saved(listOf<SpecEntry>())
    private var subs by saved(listOf<SpecEntry>())
    /** Welche [sections] Bündel sind – auch solche, deren Name gerade leer ist; die übrigen sind Linien. */
    private var bundleIds by saved(listOf<String>())
    /** Gewählte Reihenfolge; neu ausgefüllte Felder fehlen darin noch, siehe [sequence]. */
    private var order by saved(listOf<String>())

    fun fill(v: Vehicle) {
        loaded = true
        vehicleType = v.vehicleType
        order = Specs.of(v).map { f ->
            when {
                f.isSub -> newId(SUB).also { subs += SpecEntry(it, f.v) }
                f.isSection -> newId(SECTION).also { sections += SpecEntry(it, f.v); bundleIds += it }
                f.isSeparator -> newId(SECTION).also { sections += SpecEntry(it) }
                f.k == Specs.CUSTOM -> newId(OWN).also { own += SpecEntry(it, f.label, f.v) }
                else -> f.k.also { values[it] = f.v }
            }
        }
    }

    // ---- Lesen ----
    fun isOwn(id: String) = id.startsWith(OWN)
    fun isSection(id: String) = id.startsWith(SECTION)
    fun isSub(id: String) = id.startsWith(SUB)
    private fun entry(id: String): SpecEntry? = when {
        isOwn(id) -> own
        isSection(id) -> sections
        isSub(id) -> subs
        else -> null
    }?.firstOrNull { it.id == id }

    fun label(id: String) = if (isOwn(id)) title(id).ifBlank { str(R.string.specs_custom) } else Specs.name(id)
    fun value(id: String) = (if (isOwn(id)) entry(id)?.value else values[id]).orEmpty()
    fun title(id: String) = entry(id)?.title.orEmpty()
    fun isBundle(id: String) = id in bundleIds
    /** Überschrift eines Bündels oder Unterbündels in der Übersicht. */
    fun heading(id: String) = title(id).ifBlank { str(if (isSub(id)) R.string.specs_sub_unnamed else R.string.specs_bundle_unnamed) }

    /**
     * Vollständige Folge samt leerer Felder. Was in [order] noch fehlt, kommt ans Ende; stehen dort Bündel, davor – sonst
     * geriete ein Feld beim Ausfüllen in das letzte Bündel.
     */
    val sequence: List<String> by derivedStateOf {
        val predefined = (Specs.keys(vehicleType) + values.keys.sorted()).distinct().filter { value(it).isNotBlank() }
        val new = (predefined + own.map { it.id }).filter { it !in order }
        val lastBundles = order.filter(::isSection).takeLastWhile(::isBundle)
        val at = lastBundles.firstOrNull()?.let(order::indexOf) ?: order.size
        order.take(at) + new + order.drop(at)
    }

    /** Was in der Übersicht erscheint: ausgefüllte Felder, Bündel und Linien. */
    val filled: List<String> get() = sequence.filter { isSection(it) || isSub(it) || value(it).isNotBlank() }
    val bundles: List<String> get() = sequence.filter(::isBundle)

    private fun after(id: String) = sequence.dropWhile { it != id }.drop(1)
    /** Alles in einem Bündel, auch seine Unterbündel und deren Felder. */
    fun members(bundle: String) = after(bundle).takeWhile { !isSection(it) }
    /** Felder direkt unter einem Bündel oder Unterbündel. */
    fun direct(id: String) = after(id).takeWhile { !isSection(it) && !isSub(it) }

    // ---- Ändern ----
    private fun List<SpecEntry>.change(id: String, f: SpecEntry.() -> SpecEntry) = map { if (it.id == id) it.f() else it }

    fun setValue(id: String, value: String) {
        if (isOwn(id)) own = own.change(id) { copy(value = value) } else values[id] = value
    }

    fun setTitle(id: String, title: String) = when {
        isOwn(id) -> own = own.change(id) { copy(title = title) }
        isSection(id) -> sections = sections.change(id) { copy(title = title) }
        else -> subs = subs.change(id) { copy(title = title) }
    }

    /** Überschrift einer Linie oder eines Bündels festlegen: mit Text wird sie ein Bündel, leer eine Linie. */
    fun setHeading(id: String, title: String) {
        setTitle(id, title)
        bundleIds = if (title.isBlank()) bundleIds - id else (bundleIds + id).distinct()
    }

    /** Neue Folge der ausgefüllten Einträge; leere Felder bleiben hinter ihrem Vorgänger, also in ihrem Bündel. */
    fun reorder(list: List<String>) {
        val old = sequence
        fun emptyAfter(from: Int) = old.drop(from).takeWhile { it !in list }
        order = emptyAfter(0) + list.flatMap { listOf(it) + emptyAfter(old.indexOf(it) + 1) }
    }

    /** Eigenes Feld außerhalb der Bündel. */
    fun addOwn() { own += SpecEntry(newId(OWN)) }

    fun addBundle() { bundleIds += addSection() }
    fun addLine() { addSection() }
    private fun addSection(): String {
        val id = newId(SECTION)
        order = sequence + id
        sections += SpecEntry(id)
        return id
    }

    /** Eigenes Feld ans Ende eines Bündels oder Unterbündels. */
    fun addField(target: String, title: String) {
        val id = newId(OWN)
        insertAfter(direct(target).lastOrNull() ?: target, id)
        own += SpecEntry(id, title)
    }

    fun addSub(bundle: String) {
        val id = newId(SUB)
        insertAfter(members(bundle).lastOrNull() ?: bundle, id)
        subs += SpecEntry(id)
    }

    private fun insertAfter(before: String, id: String) {
        order = sequence.toMutableList().also { it.add(it.indexOf(before) + 1, id) }
    }

    /** Bündel oder Unterbündel mit seinen eigenen Feldern; vordefinierte bleiben ausgefüllt. */
    fun removeBundle(id: String) = remove((if (isSub(id)) direct(id) else members(id)).filter { isOwn(it) || isSub(it) }.toSet() + id)
    /** Nur diesen Eintrag: Feld, Linie oder Überschrift – die Felder darunter bleiben an ihrem Platz. */
    fun remove(id: String) = remove(setOf(id))

    private fun remove(ids: Set<String>) {
        order = sequence - ids
        own = own.filter { it.id !in ids }
        sections = sections.filter { it.id !in ids }
        bundleIds = bundleIds - ids
        subs = subs.filter { it.id !in ids }
        ids.filter { it in values }.forEach { values[it] = "" }
    }

    // ---- Speichern ----
    fun toSpecs(): List<SpecField> = filled.mapNotNull { id ->
        val title = title(id).trim()
        when {
            // Unterbündel nur mit Namen und mindestens einem ausgefüllten Feld
            isSub(id) -> SpecField(Specs.SUB, title).takeIf { title.isNotBlank() && isAnyFilled(direct(id)) }
            // Bündel ohne Namen nur mit mindestens einem ausgefüllten Feld
            isBundle(id) -> SpecField(Specs.SECTION, heading(id).trim()).takeIf { title.isNotBlank() || isAnyFilled(members(id)) }
            isSection(id) -> SpecField(Specs.LINE, "—")
            isOwn(id) -> SpecField(Specs.CUSTOM, value(id).trim(), title.ifBlank { str(R.string.specs_custom) })
            else -> SpecField(id, value(id).trim())
        }
    }

    private fun isAnyFilled(ids: List<String>) = ids.any { value(it).isNotBlank() }

    private companion object {
        const val OWN = "c:"
        const val SECTION = "s:"
        const val SUB = "u:"
        fun newId(kind: String) = kind + UUID.randomUUID().toString().take(8)
    }
}
