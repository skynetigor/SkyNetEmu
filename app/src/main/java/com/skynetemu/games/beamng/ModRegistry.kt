package com.skynetemu.games.beamng

import org.json.JSONObject

/**
 * Edits the game's mod registry (`mods/db.json`) without touching what is not ours. The file also holds the state of the user's own mods, is
 * large, and is rewritten by the game, so entries are cut out of the text itself: every byte of a kept entry, and the formatting between
 * entries, stay exactly as they were. The result must parse as JSON again or nothing is changed.
 */
object ModRegistry {
    sealed interface Result {
        /** Nothing matched: the file stays as it is. */
        object Unchanged : Result

        /** [text] is the registry without the entries named in [removed] (their keys). */
        class Changed(val text: String, val removed: List<String>) : Result

        /** The text is not a registry this code understands: the file must not be changed. */
        class Unreadable(val reason: String) : Result
    }

    private class Member(val start: Int, val key: String, val valueStart: Int, val valueEnd: Int)

    /**
     * The registry text without the entries of its `mods` object for which [matches] is true. [matches] gets the entry's key and its path
     * (`fullpath`, or the folder and file name joined; lower case, with `/` separators and a leading `/`).
     */
    @JvmStatic
    fun withoutEntries(text: String, matches: (key: String, path: String) -> Boolean): Result {
        val scan = Scan(text)
        val mods = try {
            scan.findMods()
        } catch (e: IllegalArgumentException) {
            return Result.Unreadable(e.message ?: "unreadable")
        } ?: return Result.Unchanged
        val (open, close, members) = mods
        if (members.isEmpty()) return Result.Unchanged

        val drop = members.filter { m ->
            val path = try { pathOf(text.substring(m.valueStart, m.valueEnd)) } catch (e: org.json.JSONException) { return@filter false }
            matches(m.key.lowercase(), path)
        }
        if (drop.isEmpty()) return Result.Unchanged
        val kept = members - drop.toSet()

        val prefix = text.substring(open + 1, members.first().start)
        val suffix = text.substring(members.last().valueEnd, close)
        val separator = if (members.size > 1) text.substring(members[0].valueEnd, members[1].start) else ","
        val body = kept.joinToString(separator) { text.substring(it.start, it.valueEnd) }
        val result = text.substring(0, open + 1) + prefix + body + suffix + text.substring(close)
        try {
            JSONObject(result)
        } catch (e: org.json.JSONException) {
            return Result.Unreadable("the registry would not parse after the change: " + e.message)
        }
        return Result.Changed(result, drop.map { it.key })
    }

    /** An entry's path as the matching rules see it: lower case, `/` separators, a leading `/`. */
    private fun pathOf(entry: String): String {
        val json = JSONObject(entry)
        var path = json.optString("fullpath")
        if (path.isEmpty()) path = json.optString("dirname") + json.optString("filename")
        path = path.replace('\\', '/').lowercase()
        return if (path.startsWith("/")) path else "/$path"
    }

    /** A reader that finds the `mods` object's members by position, skipping every other value without interpreting it. */
    private class Scan(private val s: String) {
        private var i = 0

        fun findMods(): Triple<Int, Int, List<Member>>? {
            ws()
            expect('{')
            var found: Triple<Int, Int, List<Member>>? = null
            while (true) {
                ws()
                if (peek() == '}') break
                val key = string()
                ws(); expect(':'); ws()
                if (key == "mods" && peek() == '{') found = members() else skipValue()
                ws()
                if (peek() == ',') i++ else break
            }
            return found
        }

        private fun members(): Triple<Int, Int, List<Member>> {
            val open = i
            expect('{')
            val list = ArrayList<Member>()
            while (true) {
                ws()
                if (peek() == '}') break
                val start = i
                val key = string()
                ws(); expect(':'); ws()
                val valueStart = i
                skipValue()
                list.add(Member(start, key, valueStart, i))
                ws()
                if (peek() == ',') i++ else break
            }
            ws()
            val close = i
            expect('}')
            return Triple(open, close, list)
        }

        private fun peek(): Char = if (i < s.length) s[i] else throw IllegalArgumentException("unexpected end of the registry")
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun expect(c: Char) {
            if (peek() != c) throw IllegalArgumentException("expected '$c' at $i")
            i++
        }

        /** Reads a string at the cursor and returns its decoded text. */
        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                val c = peek(); i++
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        val e = peek(); i++
                        when (e) {
                            'n' -> out.append('\n'); 't' -> out.append('\t'); 'r' -> out.append('\r')
                            'b' -> out.append('\b'); 'f' -> out.append('\u000c')
                            'u' -> {
                                if (i + 4 > s.length) throw IllegalArgumentException("bad escape at $i")
                                out.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun skipValue() {
            when (peek()) {
                '"' -> string()
                '{', '[' -> skipContainer()
                else -> while (i < s.length && s[i] !in ",}] \t\r\n") i++
            }
        }

        private fun skipContainer() {
            var depth = 0
            while (true) {
                val c = peek()
                when (c) {
                    '"' -> { string(); continue }
                    '{', '[' -> depth++
                    '}', ']' -> depth--
                }
                i++
                if (depth == 0) return
            }
        }
    }
}
