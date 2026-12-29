package com.winlator.cmod.linux

/** The text of a Steam `appmanifest_<id>.acf`: its values by name (the first of each, whatever block it is in) and the installed depots. */
class SteamAcf private constructor(private val values: Map<String, String>, private val installed: Map<Long, String>) {
    fun value(key: String): String = values[key.lowercase()].orEmpty()

    /** Depot id to manifest id. */
    fun depots(): Map<Long, String> = installed

    companion object {
        private val TOKEN = Regex("\"((?:\\\\.|[^\"\\\\])*)\"|([{}])")

        @JvmStatic
        fun parse(text: String): SteamAcf {
            val values = HashMap<String, String>()
            val depots = LinkedHashMap<Long, String>()
            val path = ArrayList<String>()
            var key: String? = null
            for (match in TOKEN.findAll(text)) {
                when (match.groupValues[2]) {
                    "{" -> { path.add(key.orEmpty()); key = null }
                    "}" -> { if (path.isNotEmpty()) path.removeAt(path.size - 1); key = null }
                    else -> {
                        val word = match.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
                        val name = key
                        if (name == null) key = word else {
                            values.putIfAbsent(name.lowercase(), word)
                            if (name.equals("manifest", true) && path.size >= 2 && path[path.size - 2].equals("InstalledDepots", true)) {
                                path.last().toLongOrNull()?.let { depots[it] = word }
                            }
                            key = null
                        }
                    }
                }
            }
            return SteamAcf(values, depots)
        }
    }
}
