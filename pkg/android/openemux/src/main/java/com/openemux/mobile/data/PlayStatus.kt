package com.openemux.mobile.data

/**
 * Where the player is with a game (issue 1177; the desktop's issue 1171): one status, or none. Stored in the game's
 * [GameInfo] as [GameInfo.STATUS] by its [id], never by a translated name, so Share nearby carries it between a phone
 * and a desktop. The declaration order is the "Status" sort's (with no status between [WANT_TO_PLAY] and [BEATEN]).
 */
enum class PlayStatus(val id: String) {
    PLAYING("playing"),
    WANT_TO_PLAY("want_to_play"),
    BEATEN("beaten"),
    COMPLETED("completed"),
    MASTERED("mastered"),
    DROPPED("dropped");

    companion object {
        /** The status a stored id names; null for none or one this version does not know. */
        fun parse(id: String?): PlayStatus? = entries.firstOrNull { it.id == id }

        /** The order the menus list them in: the backlog first, then the way through a game, then giving up. */
        val MENU: List<PlayStatus> = listOf(WANT_TO_PLAY, PLAYING, BEATEN, COMPLETED, MASTERED, DROPPED)

        /** A game's place in the "Status" sort: playing, the backlog, no status, done, dropped. */
        fun sortRank(status: PlayStatus?): Int = when (status) {
            PLAYING -> 0
            WANT_TO_PLAY -> 1
            null -> 2
            BEATEN -> 3
            COMPLETED -> 4
            MASTERED -> 5
            DROPPED -> 6
        }

        /**
         * The status a RetroAchievements award stands for (`HighestAwardKind` of `GetUserCompletionProgress`): the
         * beaten award, casual or hardcore, is [BEATEN]; every achievement in casual is [COMPLETED], in hardcore
         * [MASTERED]. Null for none or a kind this version does not know.
         */
        fun fromAward(kind: String?): PlayStatus? = when (kind) {
            "beaten-softcore", "beaten-hardcore" -> BEATEN
            "completed" -> COMPLETED
            "mastered" -> MASTERED
            else -> null
        }

        /** How far an award status goes: beaten, then completed, then mastered; -1 for any other status. */
        private fun reach(status: PlayStatus?): Int = when (status) {
            BEATEN -> 0
            COMPLETED -> 1
            MASTERED -> 2
            else -> -1
        }

        /**
         * The status an [award] sets by itself, or null to leave the game alone. It only fills an empty status or one
         * set the same way ([auto]), and only forward: a status the player chose, or cleared ([cleared]), is never
         * changed.
         */
        fun suggest(current: PlayStatus?, auto: Boolean, award: String?, cleared: Boolean = false): PlayStatus? {
            val next = fromAward(award) ?: return null
            if (cleared || current != null && !auto) return null
            return next.takeIf { reach(it) > reach(current) }
        }

        /**
         * The award to offer beside a status the player chose, or cleared ([cleared]) ("RetroAchievements says
         * Beaten. Use it"): when it is ahead of it. Null when there is nothing to offer, or when [suggest] would apply
         * it anyway.
         */
        fun offered(current: PlayStatus?, auto: Boolean, award: String?, cleared: Boolean = false): PlayStatus? {
            if (current == null && !cleared || auto) return null
            val next = fromAward(award) ?: return null
            return next.takeIf { reach(it) > reach(current) }
        }
    }
}
