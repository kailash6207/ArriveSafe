package com.example.myapplication

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

sealed class AssistantCommand {
    data class CompoundSetup(
        val destinationQuery: String? = null,
        val contactQueries: List<String> = emptyList(),
        val radiusMeters: Int? = null,
        val startMonitoring: Boolean = false
    ) : AssistantCommand() {
        val contactQuery: String? get() = contactQueries.firstOrNull()
    }

    data class SetDestination(val query: String, val explicit: Boolean = true) : AssistantCommand()
    data class SaveBookmark(val name: String) : AssistantCommand()
    data object UseCurrentLocation : AssistantCommand()
    data class SetContact(val queries: List<String>) : AssistantCommand() {
        val query: String get() = queries.firstOrNull() ?: ""
    }
    data class SetRadius(val meters: Int) : AssistantCommand()
    data class SetNotifyAlreadyThere(val enabled: Boolean) : AssistantCommand()
    data object StartMonitoring : AssistantCommand()
    data object StopMonitoring : AssistantCommand()
    data object SendTestSms : AssistantCommand()
    data class PickSuggestedPlace(val index: Int) : AssistantCommand()
    data object RecallLastRequest : AssistantCommand()
    data object RecentPlaces : AssistantCommand()
    data object DirectionsToDestination : AssistantCommand()
    data class Conversation(val reply: ConversationReply) : AssistantCommand()
    data object CheckStatus : AssistantCommand()
    data object WhereAmI : AssistantCommand()
    data object Help : AssistantCommand()
}

enum class ConversationReply {
    YES, NO, THANKS, SMS_RECEIVED, SMS_NOT_RECEIVED, SMS_DELIVERY_QUESTION, UNHANDLED_QUESTION
}

data class AssistantAction(
    val label: String,
    val actionKey: String
)

private val messageIdCounter = AtomicLong(1L)

data class AssistantMessage(
    val id: Long = messageIdCounter.getAndIncrement(),
    val isUser: Boolean,
    val text: String,
    val places: List<PlaceResult> = emptyList(),
    val contacts: List<Pair<String, String>> = emptyList(),
    val action: AssistantAction? = null
)

/**
 * Multi-stage phonetic + fuzzy matcher tailored for speech-to-text transcriptions
 * of Indian & English contact names (handles vowel shifts, silent 'h', split words,
 * and common consonant substitutions like sh/ch/s, c/k/q, ph/f, v/w, d/t).
 */
object ContactMatcher {

    data class Match(
        val name: String,
        val number: String,
        val score: Double
    )

    private val fillerWords = setOf(
        "my", "friend", "friends", "bro", "brother", "sis", "sister",
        "to", "contact", "called", "named", "the", "a", "an", "mr", "ms", "mrs"
    )

    private val nonAlphaNumSpaceRegex = Regex("[^a-z0-9\\s]")
    private val whitespaceRegex = Regex("\\s+")
    private val nonAlphaRegex = Regex("[^a-z]")
    private val nonAlphaNumRegex = Regex("[^a-z0-9]")
    private val iyRegex = Regex("[iy]+")
    private val aeRegex = Regex("[ae]+")
    private val ouRegex = Regex("[ou]+")
    private val vowelRegex = Regex("[aiu]")

    fun cleanQueryTokens(raw: String): List<String> {
        return raw.lowercase(Locale.US)
            .replace(nonAlphaNumSpaceRegex, " ")
            .split(whitespaceRegex)
            .filter { it.isNotEmpty() && it !in fillerWords }
    }

    /**
     * Vowel-normalized phonetic spelling (preserves approximate syllable shape).
     */
    fun phoneticNormalized(raw: String): String {
        var s = raw.lowercase(Locale.US).replace(nonAlphaRegex, "")
        if (s.isEmpty()) return ""
        s = s
            .replace("ph", "f")
            .replace("gh", "g")
            .replace("kh", "k")
            .replace("bh", "b")
            .replace("dh", "d")
            .replace("th", "t")
            .replace("sh", "s")
            .replace("ch", "s")
            .replace("ck", "k")
            .replace("qu", "k")
            .replace("q", "k")
            .replace("c", "k")
            .replace("w", "v")
            .replace("z", "s")
            .replace("h", "")
            .replace(iyRegex, "i")
            .replace(aeRegex, "a")
            .replace(ouRegex, "u")
        return collapseRepeats(s)
    }

    /**
     * Consonant skeleton (strong against vowel shifts like "control" -> "kutral", "ryan" -> "raihaan").
     */
    fun phoneticSkeleton(raw: String): String {
        val norm = phoneticNormalized(raw)
        if (norm.isEmpty()) return ""
        val first = norm[0]
        val rest = norm.substring(1).replace(vowelRegex, "")
        return collapseRepeats(first + rest)
    }

    /**
     * Loose consonant skeleton merging voiced/unvoiced pairs (g/k, d/t, b/p, j/s).
     */
    private fun looseSkeleton(raw: String): String {
        val skel = phoneticSkeleton(raw)
            .replace('g', 'k')
            .replace('d', 't')
            .replace('b', 'p')
            .replace('j', 's')
        return collapseRepeats(skel)
    }

    private fun collapseRepeats(s: String): String {
        val sb = StringBuilder(s.length)
        var prev = '\u0000'
        for (ch in s) {
            if (ch != prev) {
                sb.append(ch)
                prev = ch
            }
        }
        return sb.toString()
    }

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }

    private fun similarity(a: String, b: String): Double {
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 0.0
        return 1.0 - levenshtein(a, b).toDouble() / maxLen
    }

    private fun scorePair(qStr: String, cStr: String): Double {
        val qClean = qStr.lowercase(Locale.US).replace(nonAlphaNumRegex, "")
        val cClean = cStr.lowercase(Locale.US).replace(nonAlphaNumRegex, "")
        if (qClean.isEmpty() || cClean.isEmpty()) return 0.0
        if (qClean == cClean) return 1.0
        if (cClean.startsWith(qClean) || qClean.startsWith(cClean)) {
            if (min(qClean.length, cClean.length) >= 3) return 0.94
        }
        if (cClean.contains(qClean) || qClean.contains(cClean)) {
            if (min(qClean.length, cClean.length) >= 4) return 0.90
        }

        val qNorm = phoneticNormalized(qClean)
        val cNorm = phoneticNormalized(cClean)
        if (qNorm == cNorm && qNorm.length >= 3) return 0.94

        val qSkel = phoneticSkeleton(qClean)
        val cSkel = phoneticSkeleton(cClean)
        val skelSim = if (qSkel == cSkel && qSkel.length >= 2) 0.92 else similarity(qSkel, cSkel)

        val qLoose = looseSkeleton(qClean)
        val cLoose = looseSkeleton(cClean)
        val looseSim = similarity(qLoose, cLoose)

        val normSim = similarity(qNorm, cNorm)
        val rawSim = similarity(qClean, cClean)

        // Prefix bonus if first letter matches phonetically
        val firstBonus = if (qSkel.isNotEmpty() && cSkel.isNotEmpty() && qSkel[0] == cSkel[0]) 0.04 else 0.0

        return max(
            max(rawSim, normSim * 0.96),
            max(skelSim * 0.92, looseSim * 0.86)
        ) + firstBonus
    }

    fun scoreName(query: String, candidateName: String): Double {
        val qTokens = cleanQueryTokens(query).ifEmpty {
            query.lowercase(Locale.US).split(whitespaceRegex).filter { it.isNotEmpty() }
        }
        val cTokens = candidateName.lowercase(Locale.US)
            .replace(nonAlphaNumSpaceRegex, " ")
            .split(whitespaceRegex)
            .filter { it.isNotEmpty() }

        if (qTokens.isEmpty() || cTokens.isEmpty()) return 0.0

        // Build sliding windows of 1..2 words from query and candidate so split STT words
        // (e.g. "share cash" -> "Sharukesh", "ray on" -> "Raihaan") match whole names or tokens.
        val qSlices = buildSlices(qTokens)
        val cSlices = buildSlices(cTokens)

        var best = 0.0
        for (qs in qSlices) {
            for (cs in cSlices) {
                best = max(best, scorePair(qs, cs))
            }
        }
        return best.coerceAtMost(1.0)
    }

    private fun buildSlices(tokens: List<String>): List<String> {
        val out = mutableListOf<String>()
        out.add(tokens.joinToString(""))
        for (i in tokens.indices) {
            out.add(tokens[i])
            if (i + 1 < tokens.size) {
                out.add(tokens[i] + tokens[i + 1])
            }
        }
        return out.distinct()
    }

    fun findBestMatches(
        query: String,
        contacts: List<Pair<String, String>>,
        minScore: Double = 0.50
    ): List<Match> {
        return contacts
            .map { (name, number) -> Match(name, number, scoreName(query, name)) }
            .filter { it.score >= minScore }
            .sortedByDescending { it.score }
            .distinctBy { it.name.lowercase(Locale.US) }
    }
}

/**
 * Deterministic, zero-latency natural-language command parser for ArriveSafe voice & chat.
 * Handles single intents and compound trip commands (e.g. "Notify Raihaan and Sharukesh when I reach VIT Chennai").
 */
object AssistantCommandParser {

    private const val NOTIFY_VERBS =
        "(?:notify|alert|inform|tell|ping|text|sms|message|send\\s+(?:an?\\s+)?(?:sms|message|text|alert)\\s+(?:to\\s+)?)"
    private const val REACH_CONJUNCTIONS =
        "(?:when\\s+(?:i|we|you)\\s+(?:reach|arrive\\s+at|get\\s+to)|if\\s+i\\s+reach|once\\s+i\\s+reach|after\\s+i\\s+reach|upon\\s+reaching|on\\s+reaching|reaching)"
    private const val SMS_OBJECT = "(?:it|(?:the |a )?(?:test )?(?:sms|text|message))"
    private const val SMS_PERSON = "(?:i|we|they|he|she|the recipient|my contact)"
    private val deliveryQuestion = Regex("""(?:did|has|have)\s+$SMS_PERSON\s+(?:get|got|receive|received)\s+$SMS_OBJECT|(?:was|is)\s+$SMS_OBJECT\s+(?:received|delivered)|did\s+$SMS_OBJECT\s+(?:arrive|come through)""")
    private val deliveryNegative = Regex(
        """(?:not received|not delivered|(?:it\s+)?(?:was not|is not|has not been|wasn't|isn't|hasn't been)\s+(?:received|delivered)|(?:$SMS_PERSON\s+)?(?:did not|didn't|have not|has not|haven't|hasn't)\s+(?:get|got|receive|received)(?:\s+$SMS_OBJECT)?)(?:\s+yet)?"""
    )
    private val deliveryPositive = Regex(
        """(?:(?:it\s+(?:is|was|has been)\s+)?(?:received|delivered)|(?:$SMS_PERSON\s+)?(?:got|received)\s+$SMS_OBJECT|$SMS_OBJECT\s+(?:arrived|came through|was received|was delivered))"""
    )

    private fun parseReply(lower: String): ConversationReply? {
        val normalized = lower.replace('’', '\'').replace(Regex("""[,.!?]+"""), " ")
            .replace(Regex("""\s+"""), " ").trim()
        if (deliveryQuestion.matches(normalized)) return ConversationReply.SMS_DELIVERY_QUESTION
        if (normalized in setOf("yes", "yeah", "yep", "sure", "confirmed")) return ConversationReply.YES
        if (normalized in setOf("no", "nope")) return ConversationReply.NO
        if (normalized in setOf("thanks", "thank you", "okay", "ok", "got it", "great", "nice")) return ConversationReply.THANKS

        val report = normalized.replace(Regex("""^(?:yes|yeah|yep|no|nope)\s+"""), "")
            .replace(Regex("""\s+(?:thanks|thank you)$"""), "")
        return when {
            report == "not yet" || report == "still waiting" -> ConversationReply.NO
            deliveryNegative.matches(report) -> ConversationReply.SMS_NOT_RECEIVED
            deliveryPositive.matches(report) -> if (lower.endsWith("?")) {
                ConversationReply.SMS_DELIVERY_QUESTION
            } else ConversationReply.SMS_RECEIVED
            else -> null
        }
    }

    fun parse(rawInput: String): AssistantCommand {
        val text = rawInput.trim()
        if (text.isEmpty()) return AssistantCommand.Help
        val lower = text.lowercase(Locale.US)
        parseReply(lower)?.let { return AssistantCommand.Conversation(it) }
        val followUp = lower.trimEnd('.', '!', '?')
        when (followUp) {
            "the first one", "first one", "use the first one", "option 1", "pick option 1" -> return AssistantCommand.PickSuggestedPlace(0)
            "the second one", "second one", "use the second one", "option 2", "pick option 2" -> return AssistantCommand.PickSuggestedPlace(1)
            "the third one", "third one", "use the third one", "option 3", "pick option 3" -> return AssistantCommand.PickSuggestedPlace(2)
            "the fourth one", "fourth one", "use the fourth one", "option 4", "pick option 4" -> return AssistantCommand.PickSuggestedPlace(3)
            "recent places", "show recent places", "my recent destinations", "what places do you remember" -> return AssistantCommand.RecentPlaces
            "what did i just ask", "what did i ask before", "what was my last request" -> return AssistantCommand.RecallLastRequest
            "directions to it", "take me there", "show directions", "directions to that place" -> return AssistantCommand.DirectionsToDestination
        }
        if (Regex("""^(?:tell me (?:more|about|why)|explain|say more|go on|continue)\b""").containsMatchIn(lower)) {
            return AssistantCommand.Conversation(ConversationReply.UNHANDLED_QUESTION)
        }

        if (LocationHelper.extractDirectLatLon(text) != null ||
            lower.contains("maps.app.goo.gl") ||
            lower.contains("goo.gl/maps") ||
            lower.contains("google.com/maps") ||
            lower.startsWith("geo:")
        ) {
            return AssistantCommand.SetDestination(text)
        }

        if (lower in listOf("help", "what can you do", "commands", "?", "hi", "hello", "hey")) {
            return AssistantCommand.Help
        }

        if (Regex("""\b(stop|cancel|end|pause|turn off)\b.*\b(monitor|tracking|trip|alert|geofence)\b""").containsMatchIn(lower) ||
            lower in listOf("stop", "stop monitoring", "cancel trip", "stop tracking")
        ) {
            return AssistantCommand.StopMonitoring
        }

        if (Regex("""\b(send|trigger)\b.*\b(test|sms|message|alert)\b""").containsMatchIn(lower) &&
            !Regex(REACH_CONJUNCTIONS).containsMatchIn(lower) &&
            !lower.contains("when i reach") && !lower.contains("when i arrive")
        ) {
            return AssistantCommand.SendTestSms
        }

        val bookmarkRegex = Regex("""(?:save|bookmark)(?:\s+(?:this|current)?\s*(?:place|location|spot|pin))?\s+as\s+(.+)""", RegexOption.IGNORE_CASE)
        bookmarkRegex.find(text)?.let { match ->
            val name = match.groupValues[1].trim()
            if (name.isNotEmpty()) return AssistantCommand.SaveBookmark(name)
        }
        if (lower == "save place" || lower == "save this place" || lower == "bookmark") {
            return AssistantCommand.SaveBookmark("")
        }

        if (lower.contains("already inside") || lower.contains("already there") || lower.contains("immediate notify")) {
            val disable = lower.contains("off") || lower.contains("disable") || lower.contains("don't") || lower.contains("no ")
            return AssistantCommand.SetNotifyAlreadyThere(!disable)
        }

        if (lower.contains("doorstep") && !lower.contains("reach") && !lower.contains("go to")) {
            return AssistantCommand.SetRadius(150)
        }
        val radiusOnlyRegex = Regex("""^(?:set\s+|change\s+)?(?:trigger\s+)?radius\s+(?:to\s+)?(\d+(?:\.\d+)?)\s*(km|kilometers?|m|meters?)?$""", RegexOption.IGNORE_CASE)
        radiusOnlyRegex.find(text)?.let { match ->
            val num = match.groupValues[1].toFloatOrNull()
            val unit = match.groupValues[2].lowercase(Locale.US)
            if (num != null) {
                val meters = if (unit.startsWith("k")) (num * 1000f).toInt() else num.toInt()
                return AssistantCommand.SetRadius(meters.coerceIn(50, 10000))
            }
        }

        if (Regex("""\b(where am i|my location|current coordinates|current gps)\b""").containsMatchIn(lower) &&
            !lower.contains("set ") && !lower.contains("use ")
        ) {
            return AssistantCommand.WhereAmI
        }

        if (Regex("""\b(use|set)\b.*\b(current location|my location|here)\b""").containsMatchIn(lower)) {
            return AssistantCommand.UseCurrentLocation
        }

        if (Regex("""\b(status|distance|eta|how far|accuracy|precision|gps check|check gps|why.*not|diagnostic)\b""").containsMatchIn(lower)) {
            return AssistantCommand.CheckStatus
        }

        val compound = tryParseCompound(text)
        if (compound != null) return compound

        val contactOnlyRegex = Regex("""^(?:set\s+contact(?:\s+to)?|$NOTIFY_VERBS)\s*(.+)$""", RegexOption.IGNORE_CASE)
        contactOnlyRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotEmpty() && !Regex(REACH_CONJUNCTIONS).containsMatchIn(target.lowercase(Locale.US))) {
                return AssistantCommand.SetContact(splitContacts(target))
            }
        }

        if (Regex("""^(?:start|begin|enable|resume)\b.*\b(monitor|tracking|trip|alert|geofence)?$""").containsMatchIn(lower)) {
            return AssistantCommand.StartMonitoring
        }

        val destOnlyRegex = Regex("""^(?:set\s+(?:destination|location|place)(?:\s+to)?|go\s+to|navigate\s+to|head\s+to|travel\s+to|destination)\s+(.+)$""", RegexOption.IGNORE_CASE)
        destOnlyRegex.find(text)?.let { match ->
            val dest = match.groupValues[1].trim()
            if (dest.isNotEmpty()) return AssistantCommand.SetDestination(dest)
        }

        return if (Regex("""^(?:what|why|how|when|where|can|could|should|would|did|does|do|is|are)\s""")
                .containsMatchIn(lower)) {
            AssistantCommand.Conversation(ConversationReply.UNHANDLED_QUESTION)
        } else if (text.length >= 3) {
            AssistantCommand.SetDestination(text, explicit = false)
        } else {
            AssistantCommand.Help
        }
    }

    private fun splitContacts(raw: String): List<String> {
        return raw.split(Regex("""\s*(?:,|&|\band\b)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(2)
    }

    private fun tryParseCompound(text: String): AssistantCommand.CompoundSetup? {
        val lower = text.lowercase(Locale.US)
        val hasWhenReach = Regex("""\b$REACH_CONJUNCTIONS\b|\bat\b""").containsMatchIn(lower)
        val hasAndStart = lower.contains("start monitoring") || lower.contains("start tracking") || lower.contains("and start")
        val hasNotify = Regex("""\b$NOTIFY_VERBS\b""").containsMatchIn(lower)

        if (!hasWhenReach && !(hasNotify && (lower.contains(" to ") || hasAndStart))) {
            return null
        }

        var working = text
        var startMonitoring = hasAndStart
        working = working.replace(Regex("""\b(?:and\s+)?(?:start|begin)\s*(?:monitoring|tracking)?\b""", RegexOption.IGNORE_CASE), "").trim()

        var radiusMeters: Int? = null
        val radRegex = Regex("""\b(?:within|radius(?:\s+of)?)\s+(\d+(?:\.\d+)?)\s*(km|kilometers?|m|meters?)?\b""", RegexOption.IGNORE_CASE)
        radRegex.find(working)?.let { m ->
            val num = m.groupValues[1].toFloatOrNull()
            val unit = m.groupValues[2].lowercase(Locale.US)
            if (num != null) {
                radiusMeters = if (unit.startsWith("k")) (num * 1000f).toInt() else num.toInt()
                working = working.removeRange(m.range).trim()
            }
        }

        var contactQueries: List<String> = emptyList()
        var destQuery: String? = null

        val patA = Regex("""^$NOTIFY_VERBS\s*(.+?)\s+(?:$REACH_CONJUNCTIONS|at)\s+(.+)$""", RegexOption.IGNORE_CASE)
        patA.find(working)?.let { m ->
            contactQueries = splitContacts(m.groupValues[1])
            destQuery = m.groupValues[2].trim()
            startMonitoring = true
        }

        if (destQuery == null) {
            val patB = Regex("""^(?:set\s+destination\s+to|go\s+to|reach|heading\s+to)\s+(.+?)\s+(?:and\s+)?$NOTIFY_VERBS\s*(.+)$""", RegexOption.IGNORE_CASE)
            patB.find(working)?.let { m ->
                destQuery = m.groupValues[1].trim()
                contactQueries = splitContacts(m.groupValues[2])
                startMonitoring = true
            }
        }

        if (destQuery == null && hasAndStart) {
            val cleaned = working.replace(Regex("""^(?:set\s+destination\s+to|go\s+to|navigate\s+to|reach)\s+""", RegexOption.IGNORE_CASE), "").trim()
            if (cleaned.isNotEmpty()) {
                destQuery = cleaned
            }
        }

        if (destQuery == null && contactQueries.isEmpty() && radiusMeters == null) return null

        return AssistantCommand.CompoundSetup(
            destinationQuery = destQuery?.takeIf { it.isNotEmpty() },
            contactQueries = contactQueries,
            radiusMeters = radiusMeters?.coerceIn(50, 10000),
            startMonitoring = startMonitoring
        )
    }
}
