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

    /** What the first start of this version writes when no theme was ever stored (issue 1597). */
    data class FirstChoice(val theme: String, val light: String, val dark: String)

    /**
     * The theme a phone with no stored choice starts on: OpenEmux on a new install, with OpenEmux in the dark slot
     * too; System with plain Light and Dark on an install updated from an older version, which is what it showed
     * there, so nobody's look changes on an update. Written once, so a later update never turns a new install's
     * OpenEmux back into System. The desktop's `NEW_INSTALL_THEMES` (`core/theme.py`).
     */
    fun firstChoice(newInstall: Boolean): FirstChoice =
        if (newInstall) FirstChoice(ReadyThemes.OPENEMUX, LIGHT, ReadyThemes.OPENEMUX) else FirstChoice(SYSTEM, LIGHT, DARK)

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
