package com.videopoker.android.data.engine

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.videopoker.android.data.models.Card
import com.videopoker.android.data.models.GameConfig
import com.videopoker.android.data.models.HoldChoice
import com.videopoker.android.data.models.PayTable
import com.videopoker.android.data.models.PayTableRow
import com.videopoker.android.data.models.StrategyRule

/**
 * Pure Kotlin strategy evaluator translating Query DSL rules and producing optimal hold choices.
 */
object StrategyEngine {

    private const val MAX_BET = 5
    private const val ROYAL_KEY = "royal_flush"
    private const val ACES_234_KEY = "four_aces_with_2_3_4"
    private const val SPLIT_LOW_KICKER_KEY = "four_2s_3s_4s_with_ace"
    private const val FILE_ROYAL_VALUE = 800
    private const val ROYAL_PER_COIN = 250
    private const val TRIPLE_DOUBLE_PER_COIN = 400

    /**
     * Return true for a Triple Double Bonus style table where 4 Aces with 2, 3, 4 shares the 800
     * max-bet royal multiplier. Tables with split low kickers (Triple Triple Bonus) pay 250/coin
     * on the 1-4 coin royal and 800/coin on 4 Aces with 2, 3, 4.
     */
    fun isTripleDoubleBonus(paytable: Map<String, Int>): Boolean {
        return paytable[ROYAL_KEY] == FILE_ROYAL_VALUE &&
            paytable[ACES_234_KEY] == FILE_ROYAL_VALUE &&
            SPLIT_LOW_KICKER_KEY !in paytable
    }

    /**
     * Return total credits won for [classification] at [credits] (1..5), accounting for the
     * 5-coin royal / TDB bonus jump when the config uses the 800 per-coin max-bet encoding.
     */
    fun creditsWon(paytable: Map<String, Int>, classification: String, credits: Int): Int {
        val multiplier = paytable[classification] ?: 0
        if (credits < MAX_BET && multiplier == FILE_ROYAL_VALUE) {
            if (classification == ROYAL_KEY) {
                val perCoin = if (isTripleDoubleBonus(paytable)) TRIPLE_DOUBLE_PER_COIN else ROYAL_PER_COIN
                return perCoin * credits
            }
            if (classification == ACES_234_KEY && isTripleDoubleBonus(paytable)) {
                return TRIPLE_DOUBLE_PER_COIN * credits
            }
        }
        return multiplier * credits
    }

    /**
     * Parse a built game JSON into a [GameConfig].
     */
    fun parseGameConfig(json: JsonObject, assetFileName: String? = null): GameConfig {
        val variant = json.get("variant")?.asString ?: "unknown"
        val configName = json.get("config_name")?.asString ?: "$variant.json"
        val configFile = assetFileName ?: json.get("config_file")?.asString ?: configName

        // Theoretical return & hand frequencies
        val benchObj = json.getAsJsonObject("theoretical_benchmarks")
        val rtp = benchObj?.get("base_rtp")?.asDouble ?: 99.0
        val expectedFreqs = mutableMapOf<String, Double>()
        benchObj?.getAsJsonObject("frequencies_pct")?.entrySet()?.forEach { entry ->
            if (entry.value.isJsonPrimitive) {
                expectedFreqs[entry.key] = entry.value.asDouble
            }
        }

        // Denominations
        val denoms = json.getAsJsonArray("denominations")?.map { it.asDouble } ?: listOf(0.25)
        val defaultDenom = json.get("denomination")?.asDouble ?: denoms.firstOrNull() ?: 0.25

        // Paytable
        val ptObj = json.getAsJsonObject("paytable")
        val payRows = mutableListOf<PayTableRow>()
        val baseMults = mutableMapOf<String, Int>()
        ptObj?.entrySet()?.forEach { entry ->
            baseMults[entry.key] = entry.value.asInt
        }
        ptObj?.entrySet()?.forEach { entry ->
            val key = entry.key
            val values = (1..MAX_BET).map { coin ->
                creditsWon(baseMults, key, coin)
            }
            val label = formatHandLabel(key)
            payRows.add(PayTableRow(key, label, values))
        }

        // Display name, paytable label & family matching catalog
        val (family, label, display) = getGameTitles(variant)

        // Strategy Rules
        val rules = mutableListOf<StrategyRule>()
        val rulesArr = json.getAsJsonArray("hold_priority_list")
        rulesArr?.forEach { elem ->
            if (elem.isJsonObject) {
                val rObj = elem.asJsonObject
                val id = rObj.get("id")?.asString ?: ""
                val hold = rObj.get("hold")?.asString ?: "matching_group"
                val query = rObj.getAsJsonObject("query") ?: JsonObject()
                val ev = rObj.get("ev")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }
                    ?.asDouble
                    ?.takeIf { it.isFinite() && it >= 0.0 }
                rules.add(StrategyRule(id, hold, query, ev))
            }
        }

        return GameConfig(
            configName = configName,
            variant = variant,
            familyName = family,
            payTableLabel = label,
            displayName = display,
            returnPercentage = rtp,
            denominations = denoms,
            defaultDenomination = defaultDenom,
            payTable = PayTable(payRows),
            strategyRules = rules,
            configFile = configFile,
            baseMultipliers = baseMults,
            expectedFrequenciesPct = expectedFreqs
        )
    }

    /**
     * Resolve all matching hold choices for a given deal in priority order.
     */
    fun evaluateHoldChoices(deal: List<Card>, gameConfig: GameConfig, maxChoices: Int = 15): List<HoldChoice> {
        require(deal.size == 5) { "Deal must contain exactly 5 cards" }

        val seenMasks = mutableSetOf<List<Boolean>>()
        val choices = mutableListOf<HoldChoice>()
        var topSlot: Int? = null

        for ((ruleIndex, rule) in gameConfig.strategyRules.withIndex()) {
            val matchingCardSets = evaluateQueryAll(deal, rule.query)
            for (matchingCards in matchingCardSets) {
                val mask = projectHoldMask(deal, rule.hold, matchingCards)
                if (seenMasks.add(mask)) {
                    val slot = ruleIndex + 1
                    if (topSlot == null) topSlot = slot
                    val row = choices.size + 1
                    val keptIndices = deal.indices.filter { mask[it] }
                    val keptCards = keptIndices.map { deal[it] }
                    val desc = generateDescription(rule.id, mask, keptCards)
                    val isTop = (slot == topSlot)

                    choices.add(
                        HoldChoice(
                            row = row,
                            ruleId = rule.id,
                            holdMask = mask,
                            keptIndexes = keptIndices,
                            keptCards = keptCards,
                            description = desc,
                            expectedValue = rule.ev ?: 0.0,
                            isTopChoice = isTop,
                            slot = slot,
                            hasEv = (rule.ev != null)
                        )
                    )

                    if (choices.size >= maxChoices) break
                }
            }
            if (choices.size >= maxChoices) break
        }

        // If no rule matched, fallback to Discard All
        if (choices.isEmpty()) {
            val mask = listOf(false, false, false, false, false)
            val discardIdx = gameConfig.strategyRules.indexOfFirst { it.id == "discard_all" }
            val discardRule = if (discardIdx >= 0) gameConfig.strategyRules[discardIdx] else null
            val discardSlot = if (discardIdx >= 0) discardIdx + 1 else gameConfig.strategyRules.size + 1
            choices.add(
                HoldChoice(
                    row = 1,
                    ruleId = "discard_all",
                    holdMask = mask,
                    keptIndexes = emptyList(),
                    keptCards = emptyList(),
                    description = "Discard All",
                    expectedValue = discardRule?.ev ?: 0.0,
                    isTopChoice = true,
                    slot = discardSlot,
                    hasEv = (discardRule?.ev != null)
                )
            )
        }

        return choices
    }

    private fun projectHoldMask(deal: List<Card>, directive: String, matchingCards: List<Card>): List<Boolean> {
        return when (directive) {
            "all" -> listOf(true, true, true, true, true)
            "none" -> listOf(false, false, false, false, false)
            else -> {
                val matchSet = matchingCards.toSet()
                deal.map { it in matchSet }
            }
        }
    }

    /**
     * Evaluates a Query DSL block against a 5-card deal (first match).
     */
    fun evaluateQuery(deal: List<Card>, query: JsonObject): Pair<Boolean, List<Card>> {
        val matches = evaluateQueryMatches(deal, query, firstOnly = true)
        return if (matches.isNotEmpty()) Pair(true, matches.first()) else Pair(false, emptyList())
    }

    /**
     * Returns every distinct card subset in a 5-card deal matching a Query DSL block.
     */
    fun evaluateQueryAll(deal: List<Card>, query: JsonObject): List<List<Card>> {
        return evaluateQueryMatches(deal, query, firstOnly = false)
    }

    private fun evaluateQueryMatches(
        deal: List<Card>,
        query: JsonObject,
        firstOnly: Boolean
    ): List<List<Card>> {
        if (query.get("any")?.asBoolean == true) {
            return listOf(emptyList())
        }

        if (query.has("group_by")) {
            val groupBy = query.get("group_by").asString
            val having = query.getAsJsonObject("having")
            val havingCounts = query.getAsJsonArray("having_counts")?.map { it.asInt }

            val groupMatches = findGroupByMatches(deal, groupBy, having, havingCounts, firstOnly)
            if (groupMatches.isEmpty()) return emptyList()

            if (query.has("kicker")) {
                val (kMatched, _) = matchKicker(deal, query.getAsJsonObject("kicker"))
                if (!kMatched) return emptyList()
                return listOf(deal)
            }
            return groupMatches
        }

        if (query.has("sequence")) {
            return findSequenceMatches(deal, query.getAsJsonObject("sequence"), firstOnly)
        }

        if (query.has("kicker")) {
            val (kMatched, kCards) = matchKicker(deal, query.getAsJsonObject("kicker"))
            return if (kMatched) listOf(kCards) else emptyList()
        }

        if (query.has("exact_ranks") || query.has("match_any")) {
            val exactRanks = query.getAsJsonArray("exact_ranks")?.map { it.asString }
            val matchAny = query.getAsJsonArray("match_any")?.map { inner ->
                inner.asJsonArray.map { it.asString }
            }
            val suited = query.get("suited")?.let { if (it.isJsonNull) null else it.asBoolean }
            return findRankSetMatches(deal, exactRanks, matchAny, suited, firstOnly)
        }

        if (query.has("having_counts")) {
            val havingCounts = query.getAsJsonArray("having_counts").map { it.asInt }
            return findGroupByMatches(deal, "rank", null, havingCounts, firstOnly)
        }

        return emptyList()
    }

    private fun findGroupByMatches(
        deal: List<Card>,
        groupBy: String,
        having: JsonObject?,
        havingCounts: List<Int>?,
        firstOnly: Boolean
    ): List<List<Card>> {
        val groups = mutableMapOf<String, MutableList<Card>>()
        for (c in deal) {
            val key = if (groupBy == "rank") c.rank.toString() else c.suit.toString()
            groups.getOrPut(key) { mutableListOf() }.add(c)
        }

        var effHavingCounts = havingCounts
        if (effHavingCounts == null && having != null) {
            if (having.has("counts")) {
                effHavingCounts = having.getAsJsonArray("counts").map { it.asInt }
            } else if (having.has("having_counts")) {
                effHavingCounts = having.getAsJsonArray("having_counts").map { it.asInt }
            }
        }

        if (effHavingCounts != null) {
            val sortedGroups = groups.values.sortedByDescending { it.size }
            val reqLen = effHavingCounts.size
            if (sortedGroups.size < reqLen) return emptyList()
            val actualSizes = sortedGroups.take(reqLen).map { it.size }
            if (actualSizes != effHavingCounts) return emptyList()

            val matchedSet = sortedGroups.take(reqLen).flatten().toSet()
            return listOf(deal.filter { it in matchedSet })
        }

        if (having == null || having.entrySet().isEmpty()) {
            return emptyList()
        }

        val matches = mutableListOf<List<Card>>()
        for ((key, bCards) in groups) {
            var candidateCards: List<Card> = bCards.toList()

            if (having.has("in_ranks")) {
                val inRanks = having.getAsJsonArray("in_ranks").map { it.asString }
                if (groupBy == "rank") {
                    if (key !in inRanks) continue
                } else {
                    candidateCards = candidateCards.filter { it.rank.toString() in inRanks }
                }
            }

            if (having.has("must_include")) {
                val must = having.get("must_include").asString
                if (candidateCards.none { it.rank.toString() == must }) continue
            }

            if (having.has("exact_ranks")) {
                val target = having.getAsJsonArray("exact_ranks").map { it.asString }.toSet()
                val sub = candidateCards.filter { it.rank.toString() in target }
                if (sub.map { it.rank.toString() }.toSet() != target) continue
                candidateCards = sub
            }

            if (having.has("match_any")) {
                var anyMatched = false
                val matchAny = having.getAsJsonArray("match_any")
                for (elem in matchAny) {
                    val target = elem.asJsonArray.map { it.asString }.toSet()
                    val sub = candidateCards.filter { it.rank.toString() in target }
                    if (sub.map { it.rank.toString() }.toSet() == target) {
                        candidateCards = sub
                        anyMatched = true
                        break
                    }
                }
                if (!anyMatched) continue
            }

            val seqCandidates = if (having.has("sequence")) {
                val seqs = findSequenceMatches(candidateCards, having.getAsJsonObject("sequence"), firstOnly)
                if (seqs.isEmpty()) continue
                seqs
            } else {
                listOf(candidateCards)
            }

            for (seqCards in seqCandidates) {
                var subCards = seqCards
                if (having.has("count")) {
                    val targetCount = having.get("count").asInt
                    if (subCards.size != targetCount) continue
                }

                if (having.has("extra_card")) {
                    val extraConfig = having.getAsJsonObject("extra_card")
                    val extraInRanks = extraConfig?.getAsJsonArray("in_ranks")?.map { it.asString } ?: emptyList()
                    val matchedSet = subCards.toSet()
                    val extra = deal.firstOrNull { it !in matchedSet && it.rank.toString() in extraInRanks } ?: continue
                    subCards = subCards + extra
                }

                val highCount = subCards.count { it.isHigh }
                if (having.has("min_high_cards") && highCount < having.get("min_high_cards").asInt) continue
                if (having.has("max_high_cards") && highCount > having.get("max_high_cards").asInt) continue
                if (having.has("high_cards") && highCount != having.get("high_cards").asInt) continue

                val matchedInDeal = deal.filter { it in subCards }
                if (firstOnly) return listOf(matchedInDeal)
                matches.add(matchedInDeal)
            }
        }

        return matches
    }

    private fun findSequenceMatches(
        cards: List<Card>,
        seqConfig: JsonObject,
        firstOnly: Boolean
    ): List<List<Card>> {
        val targetLen = seqConfig.get("length").asInt
        if (cards.size < targetLen) return emptyList()

        val targetGaps = seqConfig.get("gaps")?.let { if (it.isJsonNull) null else it.asInt }
        val targetSpan = seqConfig.get("span")?.let { if (it.isJsonNull) null else it.asInt }
        val targetOutside = seqConfig.get("outside")?.let { if (it.isJsonNull) null else it.asBoolean }
        val minHigh = seqConfig.get("min_high_cards")?.let { if (it.isJsonNull) null else it.asInt }
        val maxHigh = seqConfig.get("max_high_cards")?.let { if (it.isJsonNull) null else it.asInt }
        val highExact = seqConfig.get("high_cards")?.let { if (it.isJsonNull) null else it.asInt }

        val matches = mutableListOf<List<Card>>()
        val combos = getCombinations(cards, targetLen)
        for (combo in combos) {
            val ranks = combo.map { it.rank }
            if (ranks.distinct().size < targetLen) continue

            val hasAce = combo.any { it.rank == 'A' }
            val candidateVals = mutableListOf<List<Int>>()
            candidateVals.add(combo.map { it.rankValue }.sorted())
            if (hasAce) {
                candidateVals.add(combo.map { it.lowRankValue }.sorted())
            }

            for (rankVals in candidateVals) {
                val span = rankVals.last() - rankVals.first() + 1
                val gaps = span - targetLen
                val isAceTerminalInside = (targetLen == 4 && span == 4 && gaps == 0 && (rankVals.first() == 1 || rankVals.last() == 14))

                var seqMatches = false
                if (targetSpan != null && targetGaps != null) {
                    if (gaps == targetGaps && span == targetSpan) {
                        seqMatches = true
                    } else if (targetGaps == 1 && targetSpan == 5 && isAceTerminalInside) {
                        seqMatches = true
                    }
                } else if (targetGaps != null) {
                    if (gaps == targetGaps) {
                        seqMatches = true
                    } else if (targetGaps == 1 && isAceTerminalInside) {
                        seqMatches = true
                    }
                } else if (targetSpan != null) {
                    if (span == targetSpan) seqMatches = true
                }

                if (!seqMatches) continue

                val isOpenEnded = (gaps == 0 && !hasAce && rankVals.first() >= 2 && rankVals.last() <= 13)
                if (targetOutside == true && !isOpenEnded) continue
                if (targetOutside == false && isOpenEnded) continue

                val highCount = combo.count { it.isHigh }
                if (minHigh != null && highCount < minHigh) continue
                if (maxHigh != null && highCount > maxHigh) continue
                if (highExact != null && highCount != highExact) continue

                val matched = cards.filter { it in combo }
                if (firstOnly) return listOf(matched)
                matches.add(matched)
                break
            }
        }

        return matches
    }

    private fun findRankSetMatches(
        deal: List<Card>,
        exactRanks: List<String>?,
        matchAny: List<List<String>>?,
        suited: Boolean?,
        firstOnly: Boolean
    ): List<List<Card>> {
        val candidateRankLists = mutableListOf<List<String>>()
        if (exactRanks != null) {
            candidateRankLists.add(exactRanks)
        } else if (matchAny != null) {
            candidateRankLists.addAll(matchAny)
        }

        for (targetRanks in candidateRankLists) {
            val targetCount = targetRanks.size
            val sortedTarget = targetRanks.sorted()
            val optionMatches = mutableListOf<List<Card>>()
            val combos = getCombinations(deal, targetCount)
            for (combo in combos) {
                val comboRanks = combo.map { it.rank.toString() }.sorted()
                if (comboRanks != sortedTarget) continue

                val uniqueSuits = combo.map { it.suit }.distinct().size
                if (suited == true && uniqueSuits != 1) continue
                if (suited == false && uniqueSuits < 2) continue

                val matched = deal.filter { it in combo }
                if (firstOnly) return listOf(matched)
                optionMatches.add(matched)
            }

            // match_any options are ordered highest-EV-first (e.g. AK > AQ > AJ); stop on first matching option.
            if (optionMatches.isNotEmpty()) return optionMatches
        }

        return emptyList()
    }

    private fun matchKicker(deal: List<Card>, kickerConfig: JsonObject): Pair<Boolean, List<Card>> {
        val counts = deal.groupingBy { it.rank }.eachCount()
        val quadRank = counts.entries.firstOrNull { it.value == 4 }?.key ?: return Pair(false, emptyList())
        val kickerCard = deal.firstOrNull { it.rank != quadRank } ?: return Pair(false, emptyList())

        val exactRank = (kickerConfig.get("exact_rank") ?: kickerConfig.get("rank"))?.asString
        if (exactRank != null && kickerCard.rank.toString() != exactRank) {
            return Pair(false, emptyList())
        }

        val inRanks = kickerConfig.getAsJsonArray("in_ranks")?.map { it.asString }
        if (inRanks != null && kickerCard.rank.toString() !in inRanks) {
            return Pair(false, emptyList())
        }

        return Pair(true, deal)
    }

    private fun <T> getCombinations(list: List<T>, k: Int): List<List<T>> {
        val result = mutableListOf<List<T>>()
        fun backtrack(start: Int, current: MutableList<T>) {
            if (current.size == k) {
                result.add(ArrayList(current))
                return
            }
            for (i in start until list.size) {
                current.add(list[i])
                backtrack(i + 1, current)
                current.removeAt(current.size - 1)
            }
        }
        backtrack(0, mutableListOf())
        return result
    }

    private fun generateDescription(ruleId: String, mask: List<Boolean>, keptCards: List<Card>): String {
        val info = com.videopoker.android.data.models.HoldCatalogue.getInfo(ruleId)
        return if (info.shortLabel.isNotBlank()) info.shortLabel else ruleId.replace("_", " ")
    }

    private fun formatHandLabel(key: String): String {
        return when (key) {
            "royal_flush" -> "ROYAL FLUSH"
            "straight_flush" -> "STRAIGHT FLUSH"
            "four_aces_with_2_3_4" -> "4 ACES W/ 2,3,4"
            "four_2s_3s_4s_with_ace" -> "4 2S,3S,4S W/ ACE"
            "four_2s_3s_4s_with_2_3_4" -> "4 2S,3S,4S W/ 2,3,4"
            "four_2s_3s_4s_with_a_thru_4" -> "4 2,3,4s W/ A-4"
            "four_aces" -> "FOUR ACES"
            "four_2s_3s_4s" -> "FOUR 2s, 3s, 4s"
            "four_5s_thru_k" -> "FOUR 5s THRU Ks"
            "four_of_a_kind" -> "FOUR OF A KIND"
            "full_house" -> "FULL HOUSE"
            "flush" -> "FLUSH"
            "straight" -> "STRAIGHT"
            "three_of_a_kind" -> "THREE OF A KIND"
            "two_pair" -> "TWO PAIR"
            "jacks_or_better" -> "JACKS OR BETTER"
            else -> key.replace("_", " ").uppercase()
        }
    }

    private fun getGameTitles(variant: String): Triple<String, String, String> {
        val v = variant.replace("_built", "")
        val (family, label) = when {
            v.startsWith("bonus_poker_deluxe_") -> {
                val pt = v.removePrefix("bonus_poker_deluxe_").replace("_", "/")
                Pair("Bonus Poker Deluxe", pt)
            }
            v.startsWith("bonus_poker_") -> {
                val pt = v.removePrefix("bonus_poker_").replace("_", "/")
                Pair("Bonus Poker", pt)
            }
            v.startsWith("double_double_bonus_") -> {
                val pt = v.removePrefix("double_double_bonus_").replace("_", "/")
                Pair("Double Double Bonus", pt)
            }
            v.startsWith("triple_double_bonus_") -> {
                val pt = v.removePrefix("triple_double_bonus_").replace("_", "/")
                Pair("Triple Double Bonus", pt)
            }
            v.startsWith("triple_triple_bonus_") -> {
                val pt = v.removePrefix("triple_triple_bonus_").replace("_", "/")
                Pair("Triple Triple Bonus", pt)
            }
            v.startsWith("triple_bonus_plus_") -> {
                val pt = v.removePrefix("triple_bonus_plus_").replace("_", "/")
                Pair("Triple Bonus Plus", pt)
            }
            v.startsWith("super_aces_bonus_") -> {
                val pt = v.removePrefix("super_aces_bonus_").replace("_", "/")
                Pair("Super Aces Bonus", pt)
            }
            v.startsWith("white_hot_aces_") -> {
                val pt = v.removePrefix("white_hot_aces_").replace("_", "/")
                Pair("White Hot Aces", pt)
            }
            v.startsWith("double_bonus_") -> {
                val pt = v.removePrefix("double_bonus_").replace("_", "/")
                Pair("Double Bonus", pt)
            }
            v.startsWith("jacks_or_better_") -> {
                val pt = v.removePrefix("jacks_or_better_").replace("_", "/")
                Pair("Jacks or Better", pt)
            }
            v.startsWith("usa_poker_") -> {
                val pt = v.removePrefix("usa_poker_")
                Pair("USA Poker", pt)
            }
            v.startsWith("hybrid_db_") -> {
                Pair("Hybrid Db Bp Quads", "10/8/5")
            }
            else -> {
                val clean = v.replace("_", " ")
                Pair("Jacks or Better", clean)
            }
        }
        val display = "$family ($label)"
        return Triple(family, label, display)
    }
}
