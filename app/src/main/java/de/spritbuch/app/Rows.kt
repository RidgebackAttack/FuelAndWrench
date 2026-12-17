package de.spritbuch.app

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Einträge der Fahrzeugseiten – einspaltig (Hochformat) oder zweispaltig (Querformat, Tablet).
 * Überschriften und Hinweise gehen über die ganze Breite, Karten ([cell]) stehen nebeneinander.
 */
interface Rows {
    fun item(key: Any? = null, contentType: Any? = null, cell: Boolean = false, content: @Composable () -> Unit)
    fun <T> items(
        items: List<T>, key: ((T) -> Any)? = null, contentType: (T) -> Any? = { null }, cell: Boolean = true,
        itemContent: @Composable (T) -> Unit,
    )
}

class ListRows(private val s: LazyListScope) : Rows {
    override fun item(key: Any?, contentType: Any?, cell: Boolean, content: @Composable () -> Unit) =
        s.item(key, contentType) { content() }

    override fun <T> items(items: List<T>, key: ((T) -> Any)?, contentType: (T) -> Any?, cell: Boolean, itemContent: @Composable (T) -> Unit) =
        s.items(items.size, key?.let { k -> { i: Int -> k(items[i]) } }, { i -> contentType(items[i]) }) { i -> itemContent(items[i]) }
}

class GridRows(private val s: LazyStaggeredGridScope) : Rows {
    private fun span(cell: Boolean) = if (cell) StaggeredGridItemSpan.SingleLane else StaggeredGridItemSpan.FullLine

    override fun item(key: Any?, contentType: Any?, cell: Boolean, content: @Composable () -> Unit) =
        s.item(key, contentType, span(cell)) { content() }

    override fun <T> items(items: List<T>, key: ((T) -> Any)?, contentType: (T) -> Any?, cell: Boolean, itemContent: @Composable (T) -> Unit) =
        s.items(items.size, key?.let { k -> { i: Int -> k(items[i]) } }, { i -> contentType(items[i]) }, { span(cell) }) { i -> itemContent(items[i]) }
}

/** Breite Anzeige (Querformat am Telefon, Tablet): Inhalte nebeneinander. */
@Composable
fun isWide(): Boolean = LocalConfiguration.current.screenWidthDp >= 600
