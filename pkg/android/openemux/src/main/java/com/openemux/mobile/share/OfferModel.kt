package com.openemux.mobile.share

/** One incoming game as the offer sheet lists it. */
data class OfferGame(
    val id: String,
    val title: String,
    val console: String,
    val hasRom: Boolean,
    val saves: Int,
    val states: Int,
    val cover: Boolean,
    val label: Boolean,
    val bytes: Long,
    /** The names of the console's BIOS files this game carries (#678). */
    val bios: List<String> = emptyList(),
    /** A controller skin, not a game ([Game.isSkin]). */
    val skin: Boolean = false,
    /** Sent as its saves alone, for this library's copy of the game (issue 1260). */
    val savesOnly: Boolean = false,
)

/** An incoming item that meets a file the library already has. */
data class Conflict(
    val itemId: String,
    val kind: String,
    val title: String,
    /** The local file's mtime and the incoming one's, in milliseconds. */
    val yours: Long,
    val incoming: Long,
    val policy: Policy,
    val allowed: List<Policy>,
    /** A multi-file game (cue, m3u): its parts follow this row, and it cannot be kept twice. */
    val unit: Boolean = false,
    /** The incoming file's name, which is what tells one BIOS row from another. */
    val name: String = "",
) {
    val incomingNewer: Boolean get() = incoming > yours
    val yoursNewer: Boolean get() = yours > incoming
}

/** An item the plan does not ask for, with the game it belongs to. */
data class SkippedItem(val itemId: String, val kind: String, val title: String, val reason: String, val name: String = "")

/** Plans an offer under per-item policies and save choices (the layer's `prepareReceive`). */
typealias OfferPlanner = (Map<String, Policy>, Map<String, SaveChoice>) -> ReceivePlan

/**
 * The receive side's view of an offer (spec 05/06): what comes, what meets a
 * local file, what is skipped, and whether it fits. [plan] is the live plan
 * under [overrides] and [choices]; [probe] is the same offer planned with every
 * item set to replace, which is what exposes each ROM, cover and BIOS the
 * library already has. Saves and states have no policy (issue 1260): the plan
 * itself says which saves conflict ([saveConflicts]), and Accept waits until
 * each has a choice.
 */
class OfferModel(
    val offer: IncomingOffer,
    val plan: ReceivePlan,
    private val probe: ReceivePlan,
    val overrides: Map<String, Policy>,
    /** When the offer reached this side, in milliseconds. */
    val receivedAt: Long,
    val spaceChecks: List<SpaceGroup> = plan.spaceCheck(),
    /** Set when accepting failed; the sheet shows it and stays. */
    val error: ShareMessage? = null,
    /** The user's answer to each save conflict, by item id. */
    val choices: Map<String, SaveChoice> = emptyMap(),
) {
    val sender: String get() = offer.sender.name
    val code: String get() = offer.code

    val games: List<OfferGame> = offer.manifest.games.map { game ->
        val kinds = game.items.groupingBy { it.kind }.eachCount()
        OfferGame(
            game.id, game.title, game.console, Item.ROM in kinds, kinds[Item.BATTERY_SAVE] ?: 0, kinds[Item.STATE] ?: 0,
            Item.COVER in kinds, Item.LABEL in kinds, game.items.sumOf { it.size },
            game.items.filter { it.kind == Item.BIOS }.map { it.name }, game.isSkin, game.match != null,
        )
    }

    /** Only controller skins come: the sheet speaks of a skin, not of games. */
    val skinOnly: Boolean get() = offer.manifest.skinOnly

    val totalBytes: Long get() = offer.manifest.totalSize

    private val titles: Map<String, String> = offer.manifest.games.associate { it.id to it.title }

    private val items: Map<String, Item> = offer.manifest.items.associateBy { it.id }

    /** The games whose multi-file ROM meets local files: one row each, on its main item. */
    private val unitConflicts = mutableSetOf<String>()

    private val probeById: Map<String, Decision> = probe.decisions.associateBy { it.itemId }

    // A save or a state is never replaced by a policy (issue 1260): its conflicts are [saveConflicts].
    private val conflictsList: List<Conflict> = probe.decisions.filter { it.replaces != null && it.kind != Item.BATTERY_SAVE && it.kind != Item.STATE }.mapNotNull { probed ->
        // Art and BIOS have no second copy that means anything: skipped or replaced.
        val art = probed.kind == Item.COVER || probed.kind == Item.LABEL || probed.kind == Item.BIOS
        if (probed.kind == Item.ROM && items[probed.itemId]?.partRole != null) {
            // Every part that exists here is probed; the unit is replaced or skipped whole, so one row stands for it.
            if (!unitConflicts.add(probed.gameId)) return@mapNotNull null
            val main = offer.manifest.games.first { it.id == probed.gameId }.items.first { it.isMainRom }
            // The local main file's date when it clashes, so both dates are of the same file; else the clashing track's.
            val yours = (probeById[main.id]?.replaces ?: probed.replaces!!).lastModified()
            return@mapNotNull Conflict(
                main.id, Item.ROM, titles[probed.gameId].orEmpty(),
                yours, (main.mtime * 1000).toLong(),
                overrides[main.id] ?: Policy.SKIP, UNIT_POLICIES, unit = true,
            )
        }
        Conflict(
            probed.itemId, probed.kind, titles[probed.gameId].orEmpty(),
            probed.replaces!!.lastModified(), (probed.mtime * 1000).toLong(),
            overrides[probed.itemId] ?: DEFAULT_POLICIES.getValue(probed.kind),
            if (art) ART_POLICIES else ALL_POLICIES,
            name = probed.name,
        )
    }

    /** Every incoming ROM, cover, label or BIOS that would meet a local file, whatever is chosen for it. */
    fun conflicts(): List<Conflict> = conflictsList

    /** The received saves the user decides about: both played since the two devices last agreed (issue 1260). */
    val saveConflicts: List<SaveConflict> get() = plan.saveConflicts

    /** The save conflicts still without a choice: Accept waits for them. */
    val undecided: Int get() = plan.undecided().size

    /** Saves that will replace one here, each kept in save history first. */
    val savesReplaced: Int get() = plan.savesReplaced().size

    /** Room for everything, and a choice for every save conflict. */
    val canAccept: Boolean get() = spaceOk && undecided == 0

    /** What the plan skips, the user's own choices and the conflicts aside (a conflicting unit's parts included). */
    val skipped: List<SkippedItem> = plan.decisions.filter { d ->
        !d.send && d.reason != SkipReason.USER_UNCHECKED && d.reason != REASON_UNDECIDED && conflictsList.none { it.itemId == d.itemId } &&
            // Only the skip the conflict row stands for: a unit kept out for another reason is still listed.
            !(d.kind == Item.ROM && d.gameId in unitConflicts && d.reason == SkipReason.EXISTS_SKIP)
    }.map { SkippedItem(it.itemId, it.kind, titles[it.gameId].orEmpty(), it.reason!!, it.name) }

    /** States that no installed core can load. */
    val incompatibleStates: Int get() = skipped.count { it.reason == SkipReason.INCOMPATIBLE_STATE }

    /** Games of a console this app does not run. */
    val unsupported: List<OfferGame> get() = games.filter { g -> plan.games.firstOrNull { it.gameId == g.id }?.console == null }

    val spaceOk: Boolean get() = spaceChecks.all { it.ok }

    /** The first filesystem short of room: what it needs, what it has, and what to free (the reserve counted). */
    val shortage: Triple<Long, Long, Long>? get() = spaceChecks.firstOrNull { !it.ok }?.let {
        Triple(it.needed, it.free, it.needed + ReceivePlan.SPACE_RESERVE - it.free)
    }

    /** Whole seconds left to answer, never negative. */
    fun secondsLeft(now: Long): Int = ((receivedAt + ShareProtocol.OFFER_TTL_MS - now + 999) / 1000).coerceAtLeast(0).toInt()

    fun withError(error: ShareMessage?) = OfferModel(offer, plan, probe, overrides, receivedAt, spaceChecks, error, choices)

    /** The same offer planned under new [overrides] and [choices]; the probe does not change with them. */
    fun replan(planner: OfferPlanner, overrides: Map<String, Policy>, choices: Map<String, SaveChoice> = this.choices) =
        OfferModel(offer, planner(overrides, choices), probe, overrides, receivedAt, choices = choices)

    companion object {
        val ALL_POLICIES = listOf(Policy.NEWEST, Policy.KEEP_BOTH, Policy.REPLACE, Policy.SKIP)
        val ART_POLICIES = listOf(Policy.SKIP, Policy.REPLACE)
        /** A multi-file game cannot get a free name beside the local one: replaced or skipped whole. */
        val UNIT_POLICIES = listOf(Policy.REPLACE, Policy.SKIP)

        /**
         * The model for [offer]; [planner] plans it under a map of per-item
         * overrides (the layer's `prepareReceive`). Plans twice and checks the
         * space, so off the main thread.
         */
        fun build(offer: IncomingOffer, planner: OfferPlanner, overrides: Map<String, Policy>, receivedAt: Long): OfferModel {
            val probe = planner(offer.manifest.items.associate { it.id to Policy.REPLACE }, emptyMap())
            return OfferModel(offer, planner(overrides, emptyMap()), probe, overrides, receivedAt)
        }
    }
}
