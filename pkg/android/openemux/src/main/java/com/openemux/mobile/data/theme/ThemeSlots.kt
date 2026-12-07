package com.openemux.mobile.data.theme

/**
 * System mode's two slots (issue 1146, the desktop's issue 1117): the theme shown while the phone is in light mode
 * and the one shown while it is in dark mode. Each holds Light or Dark, or the id of a ready-made or user theme of
 * that base; the defaults are plain Light and Dark, which is what System painted before the slots existed.
 * The same rules as the desktop's `core/theme.py` (`normalize_slot`, `resolve_slot`).
 */
object ThemeSlots {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    /** A slot's stored value: the slot's own built-in when it is unusable (System, the other built-in, junk). */
    fun normalize(stored: String?, slot: String): String = when {
        stored == slot -> slot
        UserTheme.isCustomId(stored) || ReadyThemes.isReadyId(stored) -> stored!!
        else -> slot
    }

    /** What [choice] paints right now: in System mode the slot the phone's mode picks, otherwise the choice itself. */
    fun active(choice: String, systemDark: Boolean, light: String, dark: String): String =
        if (choice == SYSTEM) (if (systemDark) dark else light) else choice

    /** The base a slot's theme must have to be painted in it; null when [choice] is not System (any base). */
    fun expectedBase(choice: String, systemDark: Boolean): String? =
        if (choice == SYSTEM) (if (systemDark) ThemeBase.DARK else ThemeBase.LIGHT) else null

    /** The theme to paint, or null for the plain built-in: a theme that is gone or of the wrong base falls back. */
    fun <T> resolve(theme: T?, base: String?, baseOf: (T) -> String): T? =
        theme?.takeIf { base == null || baseOf(it) == base }
}
