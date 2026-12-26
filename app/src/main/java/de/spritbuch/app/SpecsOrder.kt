package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Einträge stufenlos am Griff ziehen (ohne langes Drücken). Abschnitts-Überschriften nehmen ihre Einträge mit;
 * Linien und einzelne Einträge wandern allein. Keine Lazy-Liste, weil sie in einer scrollbaren Spalte steckt.
 */
@Composable
fun ReorderList(form: SpecsForm, onEdit: (String) -> Unit) {
    val ids = form.filled
    var dragging by remember { mutableStateOf<Set<String>>(emptySet()) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val current by rememberUpdatedState(ids)
    // Unterbündel wandern mit ihren Feldern (bis zum nächsten Unterbündel, Abschnitt oder zur Linie)
    fun subBlock(list: List<String>, id: String): List<String>? {
        if (!form.isSub(id)) return null
        val i = list.indexOf(id)
        if (i < 0) return null
        var j = i + 1
        while (j < list.size && !form.isSection(list[j]) && !form.isSub(list[j])) j++
        return list.subList(i, j)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            ids.forEach { id -> key(id) {
                val dragged = id in dragging
                val section = form.isSection(id)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (dragged) 1f else 0f)
                        .graphicsLayer { translationY = if (dragged) offset else 0f }
                        .background(if (dragged) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .onGloballyPositioned { heights[id] = it.size.height }
                        .padding(end = 4.dp, top = if (section) 4.dp else 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.DragIndicator, contentDescription = str(R.string.specs_move),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(40.dp)
                            .pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = {
                                        offset = 0f
                                        dragging = (subBlock(current, id) ?: SpecOrder.block(current, id, form::isSection, form::isBundle)).toSet()
                                    },
                                    onDragEnd = { dragging = emptySet(); offset = 0f },
                                    onDragCancel = { dragging = emptySet(); offset = 0f },
                                ) { change, drag ->
                                    change.consume()
                                    offset += drag.y
                                    val h = { l: List<String> -> l.sumOf { heights[it] ?: 0 } }
                                    SpecOrder.step(current, id, offset, h, form::isSection, form::isBundle, subBlock(current, id))?.let { (list, shift) ->
                                        offset += shift
                                        form.reorder(list)
                                    }
                                }
                            }
                            .padding(8.dp),
                    )
                    OrderedEntry(form, id, Modifier.weight(1f))
                    if (section) IconButton(onClick = { onEdit(id) }) {
                        Icon(Icons.Default.Edit, contentDescription = str(R.string.edit), modifier = Modifier.size(18.dp))
                    }
                }
            } }
        }
    }
}

/** Inhalt einer Zeile: Feld mit Wert, Überschrift eines Bündels oder Unterbündels oder Linie. */
@Composable
private fun OrderedEntry(form: SpecsForm, id: String, modifier: Modifier) {
    val color = MaterialTheme.colorScheme.primary
    when {
        form.isSub(id) -> Row(modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(sectionIcon(form.heading(id)), contentDescription = null, tint = color, modifier = Modifier.padding(end = 6.dp).size(16.dp))
            Text(form.heading(id), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = color)
        }
        form.isBundle(id) -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Icon(sectionIcon(form.heading(id)), contentDescription = null, tint = color, modifier = Modifier.padding(end = 8.dp).size(20.dp))
            Text(form.heading(id), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = color)
        }
        form.isSection(id) -> HorizontalDivider(modifier, thickness = 2.dp, color = MaterialTheme.colorScheme.outline)
        else -> Column(modifier.padding(vertical = 4.dp)) {
            Text(form.label(id), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(form.value(id), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}

/** Reine Logik des Verschiebens (testbar): Blöcke bilden und um eine Einheit weiterschieben. */
object SpecOrder {
    /** Was beim Ziehen mitwandert: bei einer Überschrift sie samt Einträgen bis zur nächsten Linie/Überschrift. */
    fun block(list: List<String>, id: String, isSep: (String) -> Boolean, isHeader: (String) -> Boolean): List<String> {
        val i = list.indexOf(id)
        if (i < 0 || !isHeader(id)) return listOf(id)
        var j = i + 1
        while (j < list.size && !isSep(list[j])) j++
        return list.subList(i, j)
    }

    /**
     * Ein Schritt: liegt der gezogene Block weiter als die halbe Höhe der Nachbar-Einheit verschoben, tauschen beide.
     * Einzelne Einträge tauschen mit dem Nachbarn; ein Abschnitt springt über ganze Nachbarabschnitte, damit er
     * keine fremden Einträge übernimmt. Gibt die neue Liste und die Korrektur des Versatzes zurück.
     */
    fun step(
        list: List<String>, id: String, offset: Float, height: (List<String>) -> Int,
        isSep: (String) -> Boolean, isHeader: (String) -> Boolean,
        custom: List<String>? = null,
    ): Pair<List<String>, Float>? {
        // [custom]: eigener Block (Unterbündel), der wie ein Eintrag über Nachbarn springt
        val block = custom ?: block(list, id, isSep, isHeader)
        val start = list.indexOf(id)
        if (start < 0) return null
        val end = start + block.size
        val moveSection = isHeader(id)
        if (offset > 0 && end < list.size) {
            val next = if (moveSection) unitAt(list, end, isSep, isHeader) else listOf(list[end])
            val h = height(next)
            if (offset > h / 2f) return (list.subList(0, start) + next + block + list.subList(end + next.size, list.size)) to -h.toFloat()
        }
        if (offset < 0 && start > 0) {
            val prev = if (moveSection) unitEndingAt(list, start - 1, isSep, isHeader) else listOf(list[start - 1])
            val h = height(prev)
            if (offset < -h / 2f) {
                val ps = start - prev.size
                return (list.subList(0, ps) + block + prev + list.subList(end, list.size)) to h.toFloat()
            }
        }
        return null
    }

    private fun unitAt(list: List<String>, i: Int, isSep: (String) -> Boolean, isHeader: (String) -> Boolean) =
        if (isHeader(list[i])) block(list, list[i], isSep, isHeader) else listOf(list[i])

    /** Einheit, die bei [i] endet: der ganze Abschnitt, falls [i] zu einem gehört, sonst das einzelne Element. */
    private fun unitEndingAt(list: List<String>, i: Int, isSep: (String) -> Boolean, isHeader: (String) -> Boolean): List<String> {
        if (isSep(list[i]) && !isHeader(list[i])) return listOf(list[i])
        var h = i
        while (h >= 0 && !isSep(list[h])) h--
        if (h < 0 || !isHeader(list[h])) return listOf(list[i])
        return list.subList(h, i + 1)
    }
}
