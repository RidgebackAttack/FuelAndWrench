package de.spritbuch.app

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Fahrzeuge in der Liste anordnen: Karte gedrückt halten, ziehen, loslassen. Solange der Finger zieht, gilt die neue
 * Reihenfolge nur hier; beim Loslassen wird sie gespeichert.
 */
class VehicleDrag(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
    private val density: Density,
    /** Innenabstand der Liste oben und links. */
    private val padding: Dp,
    private val haptic: HapticFeedback,
    /** Gespeicherte Reihenfolge der gezeigten Fahrzeuge. */
    private val stored: () -> List<String>,
    private val save: suspend (List<String>) -> Unit,
) {
    /** Karte, die gerade gezogen wird oder nach dem Loslassen an ihren Platz gleitet. */
    var held by mutableStateOf<String?>(null)
        private set
    /** Eigene Reihenfolge vom Anheben an, bis die gespeicherte dieselbe ist. */
    private var order by mutableStateOf<List<String>?>(null)
    /** Reihenfolge beim Anheben. */
    private var before = emptyList<String>()
    /** Linke obere Ecke der gezogenen Karte, gemessen wie die Plätze der Liste. */
    private var corner by mutableStateOf(Offset.Zero)
    private var finger = Offset.Zero
    private var start = Offset.Zero
    private var scroll: Job? = null
    private var settle: Job? = null

    /** [vehicles] so, wie sie gerade zu sehen sind. */
    fun arrange(vehicles: List<Vehicle>): List<Vehicle> {
        val places = order?.withIndex()?.associate { it.value to it.index } ?: return vehicles
        return vehicles.sortedBy { places[it.id] ?: Int.MAX_VALUE }
    }

    /** So weit liegt die gezogene Karte neben ihrem Platz in der Liste. */
    fun shift(): Offset = place(held)?.let { corner - it.offset.toOffset() } ?: Offset.Zero

    private fun place(id: String?): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }

    /** Karte unter [at] anheben; liefert false, wenn dort nichts zu verschieben ist. */
    fun lift(at: Offset): Boolean {
        val ids = order ?: stored()
        val inset = with(density) { padding.toPx() }
        val point = at - Offset(inset, inset)
        val card = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key in ids && Rect(it.offset.toOffset(), it.size.toSize()).contains(point) }
        if (card == null || ids.size < 2) return false
        settle?.cancel()
        before = ids
        order = ids
        held = card.key as String
        corner = card.offset.toOffset()
        finger = at
        start = at
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        return true
    }

    fun move(by: Offset) {
        finger += by
        corner += by
        makeRoom()
        if (pull() != 0f && scroll?.isActive != true) scroll = scope.launch { scrollAlong() }
    }

    fun drop() {
        scroll?.cancel()
        settle = scope.launch {
            val wanted = order ?: return@launch
            if (wanted != before) withContext(NonCancellable) { save(wanted) }
            place(held)?.let { animate(Offset.VectorConverter, corner, it.offset.toOffset()) { at, _ -> corner = at } }
            held = null
            // Erst wenn die Datenbank die neue Reihenfolge meldet, gilt wieder sie – sonst spränge die Liste kurz zurück
            withTimeoutOrNull(2_000) { snapshotFlow(stored).first { it == wanted } }
            order = null
        }
    }

    /** Die gezogene Karte bekommt den Platz, dem sie am nächsten ist; die anderen rücken nach. */
    private fun makeRoom() {
        val ids = order ?: return
        val cards = grid.layoutInfo.visibleItemsInfo.filter { it.key in ids }
        val own = cards.firstOrNull { it.key == held } ?: return
        // Die Liste zeigt noch den Stand vor dem letzten Tausch: Ihre Plätze gelten nicht mehr
        if (cards.map { it.key } != ids.filter { id -> cards.any { it.key == id } }) return
        val target = cards.minBy { (slot(it, own) - corner).getDistanceSquared() }
        if (target.key == held) return
        order = ids.toMutableList().apply { add(ids.indexOf(target.key), removeAt(ids.indexOf(held))) }
        // Sonst hielte die Liste die oberste Karte fest und spränge mit ihr mit
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
    }

    /** Wo [own] läge, wenn sie den Platz von [card] bekäme: In einer Spalte rückt alles darüber um ihre Höhe nach oben. */
    private fun slot(card: LazyGridItemInfo, own: LazyGridItemInfo): Offset {
        val below = grid.layoutInfo.maxSpan == 1 && card.index > own.index
        return card.offset.toOffset() + if (below) Offset(0f, (card.size.height - own.size.height).toFloat()) else Offset.Zero
    }

    /** Wie stark die Liste mitscrollt (−1 nach oben bis 1 nach unten): nur, wenn der Finger zum nahen Rand hin zieht. */
    private fun pull(): Float {
        val zone = with(density) { SCROLL_ZONE.toPx() }
        val up = zone - finger.y
        val down = finger.y - (grid.layoutInfo.viewportSize.height - zone)
        return when {
            up > 0 && finger.y < start.y -> -up / zone
            down > 0 && finger.y > start.y -> down / zone
            else -> 0f
        }.coerceIn(-1f, 1f)
    }

    private suspend fun scrollAlong() {
        val speed = with(density) { SCROLL_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (pull() != 0f) {
            val now = withFrameNanos { it }
            if (grid.scrollBy(pull() * speed * (now - last) / 1e9f) == 0f) return
            last = now
            makeRoom()
        }
    }

    private companion object {
        val SCROLL_ZONE = 72.dp
        /** Je Sekunde, mit dem Finger ganz am Rand. */
        val SCROLL_SPEED = 900.dp
    }
}

/** Zustand für das Anordnen der [vehicles] in [grid]; gespeichert wird für alle Geräte. */
@Composable
fun rememberVehicleDrag(vehicles: List<Vehicle>, grid: LazyGridState, padding: Dp): VehicleDrag {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val stored by rememberUpdatedState(vehicles.map { it.id })
    return remember(grid, density) { VehicleDrag(grid, scope, density, padding, haptic, { stored }, repo::arrangeVehicles) }
}

/**
 * Für die ganze Liste: Nach langem Drücken auf eine Karte gehört der Finger dem Verschieben – weder Antippen noch
 * Scrollen bekommen danach etwas davon mit.
 */
fun Modifier.vehicleDrag(drag: VehicleDrag): Modifier = pointerInput(drag) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val pressed = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!drag.lift(pressed.position)) return@awaitEachGesture
        try {
            do {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                change?.let {
                    drag.move(it.positionChangeIgnoreConsumed())
                    it.consume()
                }
            } while (change?.pressed == true)
        } finally {
            drag.drop()
        }
    }
}

/** Karte eines Fahrzeugs in der Liste: Beim Anordnen hebt sich die gezogene ab, und alle zeigen das Zeichen dafür. */
@Composable
fun LazyGridItemScope.MovableCard(drag: VehicleDrag, id: String, sideways: Boolean, card: @Composable () -> Unit) {
    val held = drag.held == id
    val outline = CardDefaults.shape
    Box(
        if (!held) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
        else Modifier
            .zIndex(1f)
            .graphicsLayer {
                val shift = drag.shift()
                translationX = shift.x
                translationY = shift.y
                scaleX = 1.03f
                scaleY = 1.03f
                shadowElevation = 12.dp.toPx()
                shape = outline
            }
            .border(3.dp, MaterialTheme.colorScheme.primary, outline),
    ) {
        card()
        if (drag.held != null) Icon(
            if (sideways) Icons.Default.OpenWith else Icons.Default.Height,
            contentDescription = str(R.string.specs_move), tint = Color.White,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .background(if (held) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.65f), CircleShape)
                .padding(9.dp)
                .size(24.dp),
        )
    }
}
