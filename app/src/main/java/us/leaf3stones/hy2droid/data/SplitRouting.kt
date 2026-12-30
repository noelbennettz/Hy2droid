package us.leaf3stones.hy2droid.data

/**
 * Direct lists bundled into the router binary (`router/lists`). `none` means
 * no direct rules: the final route sends everything through Hysteria.
 */
object SplitRouting {
    const val NONE = "none"

    /** IDs accepted by the router config, in UI order. */
    val LISTS = listOf(NONE, "china", "iran", "russia")

    fun normalize(list: String): String = if (list in LISTS) list else NONE
}
