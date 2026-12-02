package io.github.noxaur.dragen.core.game

/** @keep The sidebar's `⏣` line names the place, and the server keeps it right: in a capture of 2026-12-02 the tab list
 * sent no row for a whole fight in The End. So the sidebar decides, and the tab list's `Area:` row counts only while the
 * sidebar names no place. */
enum class Area(val key: String?, val value: String?, val place: String?, private val places: List<String> = listOfNotNull(place)) {
    ANYWHERE(null, null, null),

    /** @keep Across the captures `Area: The End` came only with `⏣ Dragon's Den` and `⏣ Void Sepulture`, `Area: The Crypts`
     * with `⏣ Crypts`, and `Area: Village` with `⏣ Village`. */
    VILLAGE("Area", "Village", null, listOf("Village")),
    CRYPTS("Area", "The Crypts", null, listOf("Crypts")),
    END("Area", "The End", null, listOf("Dragon's Den", "Void Sepulture")),

    // @keep The tab list still reads `Area: The End` there
    VOID_SEPULTURE("Area", "The End", "Void Sepulture"),

    DUNGEON_HUB(null, null, "Dungeon Hub"),

    /** @keep The sidebar adds the floor, as in `The Catacombs (F1)`, and says so with the new world. The tab list's
     * `Dungeon: Catacombs` row came 1.5 s later in a capture, after the run's first lines */
    CATACOMBS(null, null, "The Catacombs"),
    ;

    val title: String get() = place ?: value ?: "Anywhere"

    fun holds(tab: TabState, sidebar: SidebarState): Boolean {
        if (this == ANYWHERE) return true
        val at = sidebar.place ?: return place == null && key != null && tab.info(key) == value
        return places.any(at::startsWith)
    }

    companion object {
        /** @keep A place in a world takes the world's name, as the tab list's `Area:` row gives it, so a waypoint saved before still finds its area. */
        fun named(tab: TabState, sidebar: SidebarState): String? {
            val at = sidebar.place ?: return tab.info("Area")
            return entries.firstOrNull { it.place == null && it.value != null && it.holds(tab, sidebar) }?.value ?: at
        }
    }
}
