package com.winlator.cmod.ui.library

import android.view.KeyEvent

/**
 * Where the tiles of the library grid are when it is split into titled sections (the Steam tab: "Installed", then "Owned"). A section's title is a full-width row of its own and
 * its tiles start on a new row, so a tile's place in the grid is its place in its section; the lazy grid's own item numbers also count the titles.
 * [sizes] are the tile counts of the non-empty sections in order; [titled] says each has a title row (a grid without titles is one section).
 * Moving focus between tiles follows [UiNavigationPolicy.gridTarget]'s rules inside a section and steps to the neighbouring section's nearest tile at its edge.
 */
internal class LibraryGridLayout(private val sizes: List<Int>, private val columns: Int, private val titled: Boolean) {
    private val starts: IntArray = IntArray(sizes.size).also { var at = 0; for (i in sizes.indices) { it[i] = at; at += sizes[i] } }
    val tileCount: Int = sizes.sum()

    private fun sectionOf(tile: Int): Int {
        for (i in sizes.indices.reversed()) if (tile >= starts[i]) return i
        return 0
    }

    /** The number of the tile's item in the lazy grid (the titles take items too). */
    fun lazyIndex(tile: Int): Int = tile + if (titled) sectionOf(tile) + 1 else 0

    /** The tile's column in its row. */
    fun column(tile: Int): Int = (tile - starts[sectionOf(tile)]) % columns

    /** Nothing further right in the row. */
    fun lastInRow(tile: Int): Boolean {
        val s = sectionOf(tile)
        return column(tile) == columns - 1 || tile == starts[s] + sizes[s] - 1
    }

    /** The tile focus moves to, [tile] itself when it cannot move that way inside the grid, or -1 to leave the grid (as [UiNavigationPolicy.gridTarget]). */
    fun target(tile: Int, keyCode: Int, hasLeftRail: Boolean): Int {
        require(tile in 0 until tileCount && columns >= 1) { "Invalid grid position" }
        val s = sectionOf(tile)
        val start = starts[s]
        val size = sizes[s]
        val local = tile - start
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (local % columns == 0) (if (hasLeftRail) -1 else tile) else tile - 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (lastInRow(tile)) tile else tile + 1
            KeyEvent.KEYCODE_DPAD_UP -> when {
                local >= columns -> tile - columns
                s == 0 -> -1
                else -> {
                    // The section above: the tile in the same column of its last row, or the last tile of that row when the row is short.
                    val above = s - 1
                    val lastRow = starts[above] + (sizes[above] - 1) / columns * columns
                    minOf(lastRow + local % columns, starts[above] + sizes[above] - 1)
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> when {
                local + columns < size -> tile + columns
                local / columns < (size - 1) / columns -> -1 // a shorter row below with no tile in this column: as in a single grid
                s == sizes.lastIndex -> -1
                else -> minOf(local % columns, sizes[s + 1] - 1) + starts[s + 1]
            }
            else -> -1
        }
    }
}
