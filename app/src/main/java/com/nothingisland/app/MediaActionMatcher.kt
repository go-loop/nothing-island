package com.nothingisland.app

/** The extra transport buttons the island knows how to place around play / skip. */
enum class MediaSlot { REPEAT, SHUFFLE, LIKE }

/** What an action's own wording says about the state it will move to, when it says anything. */
enum class SlotHint { UNKNOWN, ON, OFF }

/** One custom action a player advertises in its PlaybackState (id, label) with its position in that list. */
internal data class ActionCandidate(val index: Int, val id: String, val label: String)

internal data class SlotMatch(val slot: MediaSlot, val candidate: ActionCandidate, val hint: SlotHint)

/**
 * Decides which of a player's advertised custom actions is its repeat ("loop"), shuffle or like
 * button.
 *
 * Android has no public "set repeat mode" call for media controllers. A player either advertises
 * a custom action (which Spotify-style players use for their extra buttons) or it does not. So
 * the island never invents a loop button: it shows one only when the player's own session
 * describes an action whose id or label clearly says repeat / loop, and pressing it sends exactly
 * that action back through MediaController.TransportControls.sendCustomAction.
 *
 * Matching reads whole words (so "Repeat" and "TOGGLE_REPEAT_MODE" match, "Unrepeatable" does
 * not) in both the id and the player's localised label.
 */
internal object MediaActionMatcher {
    private val REPEAT_WORDS = setOf("repeat", "loop", "repeating", "looping")
    private val SHUFFLE_WORDS = setOf("shuffle", "shuffling")
    private val LIKE_WORDS = setOf("like", "liked", "unlike", "favorite", "favourite", "heart", "collection")
    private val NOT_LIKE_WORDS = setOf("dislike", "disliked", "down", "hide", "ban", "block", "remove")

    /** Splits "TOGGLE_REPEAT-mode", "toggleRepeatMode" and "Repeat mode" into lowercase words. */
    fun words(text: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        fun flush() { if (current.isNotEmpty()) { out.add(current.toString().lowercase()); current.setLength(0) } }
        var previousLower = false
        for (c in text) {
            when {
                !c.isLetterOrDigit() -> { flush(); previousLower = false }
                c.isUpperCase() && previousLower -> { flush(); current.append(c); previousLower = false }
                else -> { current.append(c); previousLower = c.isLowerCase() }
            }
        }
        flush()
        return out
    }

    private fun slotOf(candidate: ActionCandidate): MediaSlot? {
        val words = words(candidate.id) + words(candidate.label)
        return when {
            words.any { it in REPEAT_WORDS } -> MediaSlot.REPEAT
            words.any { it in SHUFFLE_WORDS } -> MediaSlot.SHUFFLE
            words.any { it in LIKE_WORDS } && words.none { it in NOT_LIKE_WORDS && it != "remove" } -> MediaSlot.LIKE
            else -> null
        }
    }

    /**
     * Only the imperative forms are unambiguous: "Enable repeat" means it is off now, "Turn off
     * repeat" means it is on now. A bare "Repeat" or "Repeat off" could mean either, so it stays
     * UNKNOWN and the island does not claim a state it cannot know.
     */
    fun hintOf(candidate: ActionCandidate): SlotHint {
        val text = (words(candidate.label) + words(candidate.id)).joinToString(" ")
        return when {
            Regex("\\b(enable|turn on|switch on|activate)\\b").containsMatchIn(text) -> SlotHint.OFF
            Regex("\\b(disable|turn off|switch off|deactivate)\\b").containsMatchIn(text) -> SlotHint.ON
            else -> SlotHint.UNKNOWN
        }
    }

    /** At most one action per slot; the first advertised one wins. */
    fun match(actions: List<ActionCandidate>): Map<MediaSlot, SlotMatch> {
        val found = LinkedHashMap<MediaSlot, SlotMatch>()
        for (action in actions) {
            val slot = slotOf(action) ?: continue
            if (slot !in found) found[slot] = SlotMatch(slot, action, hintOf(action))
        }
        return found
    }
}
