package com.winlator.cmod.ui.library

import android.view.KeyEvent
import com.winlator.cmod.ui.UiNavigationPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryGridLayoutTest {
    private val keys = listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)

    @Test fun oneSectionMovesLikeTheOrdinaryGrid() {
        for (columns in 1..7) for (count in 1..30) {
            val layout = LibraryGridLayout(listOf(count), columns, titled = false)
            for (tile in 0 until count) for (key in keys) for (rail in listOf(false, true))
                assertEquals("tile $tile key $key columns $columns count $count", UiNavigationPolicy.gridTarget(tile, count, columns, key, rail), layout.target(tile, key, rail))
        }
    }

    @Test fun lazyIndexCountsTheTitles() {
        val titled = LibraryGridLayout(listOf(3, 2), 4, titled = true)
        assertEquals(listOf(1, 2, 3, 5, 6), (0 until 5).map(titled::lazyIndex))
        val plain = LibraryGridLayout(listOf(5), 4, titled = false)
        assertEquals(listOf(0, 1, 2, 3, 4), (0 until 5).map(plain::lazyIndex))
    }

    @Test fun aSectionStartsANewRow() {
        // 5 installed with 4 columns: the second row has one tile, and the first owned tile is in column 0 of its own row.
        val layout = LibraryGridLayout(listOf(5, 6), 4, titled = true)
        assertEquals(listOf(0, 1, 2, 3, 0, 0, 1, 2, 3, 0, 1), (0 until 11).map(layout::column))
        assertTrue(layout.lastInRow(4)) // the only tile of the installed section's second row
        assertFalse(layout.lastInRow(5))
        assertTrue(layout.lastInRow(8)); assertTrue(layout.lastInRow(10))
    }

    @Test fun downFromTheLastRowEntersTheNextSectionInTheSameColumn() {
        val layout = LibraryGridLayout(listOf(5, 6), 4, titled = true)
        // The installed section's last row is [4]: down goes to column 0 of the owned section.
        assertEquals(5, layout.target(4, KeyEvent.KEYCODE_DPAD_DOWN, false))
        // From a tile of the first row (column 1) the row below has no tile in that column: stays put, as in a single grid.
        assertEquals(-1, layout.target(1, KeyEvent.KEYCODE_DPAD_DOWN, false))
        // Column 3 of a full last row goes to column 3 of the owned section's first row, and a short target row is clamped.
        val full = LibraryGridLayout(listOf(4, 2), 4, titled = true)
        assertEquals(5, full.target(3, KeyEvent.KEYCODE_DPAD_DOWN, false)) // owned has two tiles: the last one
        assertEquals(4, full.target(0, KeyEvent.KEYCODE_DPAD_DOWN, false))
    }

    @Test fun upFromTheFirstRowEntersTheSectionAboveAtItsLastRow() {
        val layout = LibraryGridLayout(listOf(5, 6), 4, titled = true)
        assertEquals(4, layout.target(5, KeyEvent.KEYCODE_DPAD_UP, false)) // column 0 -> the lone tile of the last row
        assertEquals(4, layout.target(7, KeyEvent.KEYCODE_DPAD_UP, false)) // column 2: the row is short, its last tile
        assertEquals(-1, layout.target(1, KeyEvent.KEYCODE_DPAD_UP, false)) // the first section's first row leaves the grid
        val full = LibraryGridLayout(listOf(8, 3), 4, titled = true)
        assertEquals(6, full.target(10, KeyEvent.KEYCODE_DPAD_UP, false)) // column 2 of the owned row -> column 2 of the installed last row
    }

    @Test fun sidewaysNeverCrossesSections() {
        val layout = LibraryGridLayout(listOf(2, 3), 4, titled = true)
        assertEquals(1, layout.target(1, KeyEvent.KEYCODE_DPAD_RIGHT, false))
        assertEquals(2, layout.target(2, KeyEvent.KEYCODE_DPAD_LEFT, false))
        assertEquals(-1, layout.target(2, KeyEvent.KEYCODE_DPAD_LEFT, true))
    }
}
