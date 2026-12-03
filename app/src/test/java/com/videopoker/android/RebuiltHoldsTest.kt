package com.videopoker.android

import com.google.gson.JsonParser
import com.videopoker.android.data.engine.StrategyEngine
import com.videopoker.android.data.models.Card
import com.videopoker.android.data.models.GameConfig
import com.videopoker.android.data.models.HoldCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies Issues #30, #31, #32, and #33:
 * - all 42 built JSON game assets parse cleanly
 * - all hold rule ids (including kicker/ace rules) resolve in HoldCatalogue
 * - StrategyEngine evaluates having.extra_card (three-of-a-kind + kicker) and quad kickers accurately
 * - spot checks across updated families (suited_ak_aq_aj, pair_of_aces, kicker holds) match expectations
 */
class RebuiltHoldsTest {

    private val gamesDir = File("src/main/assets/games")

    private fun loadGame(fileName: String): GameConfig {
        val file = File(gamesDir, fileName)
        assertTrue("Missing asset $fileName", file.exists())
        return StrategyEngine.parseGameConfig(JsonParser.parseString(file.readText()).asJsonObject, fileName)
    }

    @Test
    fun all42GameAssetsResolveEveryRuleIdInHoldCatalogue() {
        val files = gamesDir.listFiles { _, name -> name.endsWith("_built.json") }?.sortedBy { it.name }.orEmpty()
        assertEquals(42, files.size)

        for (file in files) {
            val config = loadGame(file.name)
            assertTrue("${file.name} has no rules", config.strategyRules.isNotEmpty())
            for (rule in config.strategyRules) {
                assertTrue("${file.name} missing EV for ${rule.id}", rule.ev != null && rule.ev!! >= 0.0)
                val info = HoldCatalogue.getInfo(rule.id)
                assertTrue("${file.name} missing shortLabel for ${rule.id}", info.shortLabel.isNotBlank())
                if (rule.id != "discard_all") {
                    assertTrue("${file.name} missing keeps for ${rule.id}", info.keeps.isNotBlank())
                    assertNotEquals(
                        "${file.name} fell back to raw rule id ${rule.id}",
                        rule.id.replace("_", " "),
                        info.label
                    )
                }
            }
        }
    }

    @Test
    fun newHoldCatalogueEntriesMatchSpecification() {
        val expected = mapOf(
            "four_aces_with_kicker" to "Four aces + 2-4",
            "four_2s_3s_4s_with_kicker" to "Four 2s-4s + A-4",
            "three_aces_with_kicker" to "Three aces + 2-4",
            "three_2s_3s_4s_with_kicker" to "Three 2s-4s + A-4",
            "pair_of_aces" to "Pair of aces",
            "suited_ak_aq_aj" to "Suited A-K, A-Q or A-J"
        )
        for ((id, shortLabel) in expected) {
            val info = HoldCatalogue.getInfo(id)
            assertEquals(shortLabel, info.shortLabel)
            assertNotEquals(id.replace("_", " "), info.label)
        }
    }

    @Test
    fun extraCardKickerRulesAndQuadKickersEvaluateAccurately() {
        val tdb96 = loadGame("triple_double_bonus_9_6_built.json")
        val ddb96 = loadGame("double_double_bonus_9_6_built.json")

        // 1. A A A 3 9 -> three_aces_with_kicker keeps 4 cards (three aces + 3)
        val aaa39 = listOf("As", "Ah", "Ad", "3c", "9s").map { Card.fromString(it) }
        val topAaa39 = StrategyEngine.evaluateHoldChoices(aaa39, tdb96).first()
        assertEquals("three_aces_with_kicker", topAaa39.ruleId)
        assertEquals(listOf(true, true, true, true, false), topAaa39.holdMask)

        // 2. A A A K 9 -> falls through to plain three_aces (keeps 3 aces only)
        val aaaK9 = listOf("As", "Ah", "Ad", "Kc", "9s").map { Card.fromString(it) }
        val topAaaK9 = StrategyEngine.evaluateHoldChoices(aaaK9, tdb96).first()
        assertEquals("three_aces", topAaaK9.ruleId)
        assertEquals(listOf(true, true, true, false, false), topAaaK9.holdMask)

        // 3. 3 3 3 A 9 -> three_2s_3s_4s_with_kicker keeps 4 cards (three 3s + A)
        val threeA9 = listOf("3s", "3h", "3d", "Ac", "9s").map { Card.fromString(it) }
        val topThreeA9 = StrategyEngine.evaluateHoldChoices(threeA9, tdb96).first()
        assertEquals("three_2s_3s_4s_with_kicker", topThreeA9.ruleId)
        assertEquals(listOf(true, true, true, true, false), topThreeA9.holdMask)

        // 4. 3 3 3 K 9 -> matches three_2s_3s_4s (keeps 3s only)
        val threeK9 = listOf("3s", "3h", "3d", "Kc", "9s").map { Card.fromString(it) }
        val topThreeK9 = StrategyEngine.evaluateHoldChoices(threeK9, tdb96).first()
        assertEquals("three_2s_3s_4s", topThreeK9.ruleId)
        assertEquals(listOf(true, true, true, false, false), topThreeK9.holdMask)

        // 5. A A A 2 3 -> holds three aces plus ONLY the FIRST kicker in deal order (2, not 3)
        val aaa23 = listOf("As", "Ah", "Ad", "2c", "3s").map { Card.fromString(it) }
        val topAaa23 = StrategyEngine.evaluateHoldChoices(aaa23, tdb96).first()
        assertEquals("three_aces_with_kicker", topAaa23.ruleId)
        assertEquals(listOf(true, true, true, true, false), topAaa23.holdMask)

        // 6. 4 4 4 4 A -> four_2s_3s_4s_with_kicker holds all 5
        val quads4A = listOf("4s", "4h", "4d", "4c", "As").map { Card.fromString(it) }
        val topQuads4A = StrategyEngine.evaluateHoldChoices(quads4A, ddb96).first()
        assertEquals("four_2s_3s_4s_with_kicker", topQuads4A.ruleId)
        assertEquals(listOf(true, true, true, true, true), topQuads4A.holdMask)

        // 7. A A A A 3 -> four_aces_with_kicker holds all 5
        val quadAces3 = listOf("As", "Ah", "Ad", "Ac", "3s").map { Card.fromString(it) }
        val topQuadAces3 = StrategyEngine.evaluateHoldChoices(quadAces3, ddb96).first()
        assertEquals("four_aces_with_kicker", topQuadAces3.ruleId)
        assertEquals(listOf(true, true, true, true, true), topQuadAces3.holdMask)
    }

    @Test
    fun rebuiltFamiliesSpotCheckSuitedAceAndPairOfAces() {
        val sampleSuitedAK = listOf("Ah", "Kh", "2c", "7d", "9s").map { Card.fromString(it) }
        val gamesWithSuitedAK = listOf(
            "jacks_or_better_9_6_built.json",
            "bonus_poker_8_5_built.json",
            "bonus_poker_deluxe_9_6_built.json",
            "double_bonus_10_7_built.json",
            "double_double_bonus_9_6_built.json",
            "super_aces_bonus_8_5_built.json",
            "triple_bonus_plus_9_5_built.json",
            "white_hot_aces_9_5_built.json",
            "usa_poker_35_built.json",
            "hybrid_db_10_8_5_bp_quads_built.json"
        )
        for (name in gamesWithSuitedAK) {
            val cfg = loadGame(name)
            val top = StrategyEngine.evaluateHoldChoices(sampleSuitedAK, cfg).first()
            assertEquals("$name top hold for Ah Kh 2c 7d 9s", "suited_ak_aq_aj", top.ruleId)
            assertEquals("$name mask for Ah Kh 2c 7d 9s", listOf(true, true, false, false, false), top.holdMask)
        }

        // Pair of aces over two pair (A A 5 5 9) matches file rule priority order
        val aa559 = listOf("As", "Ah", "5d", "5c", "9s").map { Card.fromString(it) }
        val db965 = loadGame("double_bonus_9_6_5_built.json")
        val twoPairIdx = db965.strategyRules.indexOfFirst { it.id == "two_pair" }
        val pairAcesIdx = db965.strategyRules.indexOfFirst { it.id == "pair_of_aces" }
        val expectedId = if (pairAcesIdx in 0 until twoPairIdx) "pair_of_aces" else "two_pair"
        assertEquals(expectedId, StrategyEngine.evaluateHoldChoices(aa559, db965).first().ruleId)
    }

    @Test
    fun tripleTripleBonusHoldCatalogueAndRulesEvaluateAccurately() {
        val expectedLabels = mapOf(
            "three_2s_3s_4s_with_ace_kicker" to "Three 2s-4s + Ace",
            "three_2s_3s_4s" to "Three 2s-4s",
            "pair_2s_3s_4s_with_ace" to "Pair 2s-4s + Ace"
        )
        for ((id, shortLabel) in expectedLabels) {
            val info = HoldCatalogue.getInfo(id)
            assertEquals(shortLabel, info.shortLabel)
            assertNotEquals(id.replace("_", " "), info.label)
        }

        val ttb95 = loadGame("triple_triple_bonus_9_5_built.json")

        // 2 2 2 3 A -> three_2s_3s_4s_with_ace_kicker keeps the three 2s and the Ace
        val tripsWithAceAndThree = listOf("2s", "2h", "2d", "3c", "As").map { Card.fromString(it) }
        val topAce = StrategyEngine.evaluateHoldChoices(tripsWithAceAndThree, ttb95).first()
        assertEquals("three_2s_3s_4s_with_ace_kicker", topAce.ruleId)
        assertEquals(listOf(true, true, true, false, true), topAce.holdMask)

        // 2 2 2 3 4 -> three_2s_3s_4s_with_kicker keeps the three 2s and the first 2-4 kicker
        val tripsWithLowKickers = listOf("2s", "2h", "2d", "3c", "4s").map { Card.fromString(it) }
        val topLow = StrategyEngine.evaluateHoldChoices(tripsWithLowKickers, ttb95).first()
        assertEquals("three_2s_3s_4s_with_kicker", topLow.ruleId)
        assertEquals(listOf(true, true, true, true, false), topLow.holdMask)

        // 2 2 A 9 7 -> pair_2s_3s_4s_with_ace keeps the pair of 2s and the Ace
        val pairWithAce = listOf("2s", "2h", "As", "9d", "7c").map { Card.fromString(it) }
        val topPairAce = StrategyEngine.evaluateHoldChoices(pairWithAce, ttb95).first()
        assertEquals("pair_2s_3s_4s_with_ace", topPairAce.ruleId)
        assertEquals(listOf(true, true, true, false, false), topPairAce.holdMask)

        // 2 2 2 5 5 -> three_2s_3s_4s breaks the full house and keeps only the three 2s
        val fullHouseLowTrips = listOf("2s", "2h", "2d", "5c", "5s").map { Card.fromString(it) }
        val topBreakFh = StrategyEngine.evaluateHoldChoices(fullHouseLowTrips, ttb95).first()
        assertEquals("three_2s_3s_4s", topBreakFh.ruleId)
        assertEquals(listOf(true, true, true, false, false), topBreakFh.holdMask)
    }

    @Test
    fun flushAndOutsideStraightTiersEvaluateAccurately() {
        val expectedLabels = mapOf(
            "3_to_flush_2_high" to "3 to a flush (2+ high)",
            "3_to_flush_1_high" to "3 to a flush (1 high)",
            "3_to_flush_0_high" to "3 to a flush (no high)",
            "3_to_outside_straight_2_high" to "3 to an outside straight (2+ high)",
            "3_to_outside_straight_1_high" to "3 to an outside straight (1 high)",
            "3_to_outside_straight_0_high" to "3 to an outside straight (no high)"
        )
        for ((id, shortLabel) in expectedLabels) {
            val info = HoldCatalogue.getInfo(id)
            assertEquals(shortLabel, info.shortLabel)
            assertNotEquals(id.replace("_", " "), info.label)
        }

        val db107 = loadGame("double_bonus_10_7_built.json")
        val usa35 = loadGame("usa_poker_35_built.json")

        // 3 to flush with 2 high cards -> 3_to_flush_2_high keeps the 3 suited cards
        val threeFlush2High = listOf("Kh", "Qh", "4h", "8c", "2d").map { Card.fromString(it) }
        val topFlush2 = StrategyEngine.evaluateHoldChoices(threeFlush2High, db107).first()
        assertEquals("3_to_flush_2_high", topFlush2.ruleId)
        assertEquals(listOf(true, true, true, false, false), topFlush2.holdMask)

        // 3 to flush with 0 high cards (no pair/straight draw) -> 3_to_flush_0_high in USA Poker 35
        val threeFlush0High = listOf("9h", "6h", "2h", "8c", "4d").map { Card.fromString(it) }
        val topFlush0 = StrategyEngine.evaluateHoldChoices(threeFlush0High, usa35).first()
        assertEquals("3_to_flush_0_high", topFlush0.ruleId)
        assertEquals(listOf(true, true, true, false, false), topFlush0.holdMask)
    }

    @Test
    fun doubleInsideStraightDealOrderSymmetryAndCaps() {
        val ddb95 = loadGame("double_double_bonus_9_5_built.json")
        val dealA = listOf("5h", "7s", "8s", "3h", "4c").map { Card.fromString(it) }
        val dealB = listOf("3h", "4c", "5h", "7s", "8s").map { Card.fromString(it) }

        val rule41Query = ddb95.strategyRules[40].query
        val (firstMatchedA, firstCardsA) = StrategyEngine.evaluateQuery(dealA, rule41Query)
        assertTrue(firstMatchedA)
        assertEquals(listOf("5h", "7s", "8s", "4c").map { Card.fromString(it) }, firstCardsA)

        val choicesA = StrategyEngine.evaluateHoldChoices(dealA, ddb95)
        val choicesB = StrategyEngine.evaluateHoldChoices(dealB, ddb95)
        assertEquals(listOf("4_to_inside_straight_0_high", "4_to_inside_straight_0_high", "discard_all"), choicesA.map { it.ruleId })
        assertEquals(listOf("4_to_inside_straight_0_high", "4_to_inside_straight_0_high", "discard_all"), choicesB.map { it.ruleId })
        assertEquals(listOf(true, true, false), choicesA.map { it.isTopChoice })
        assertEquals(listOf(true, true, false), choicesB.map { it.isTopChoice })
        assertEquals(listOf(41, 41, 42), choicesA.map { it.slot })
        assertEquals(listOf(41, 41, 42), choicesB.map { it.slot })
        assertEquals(
            setOf(listOf(true, true, true, false, true), listOf(true, true, false, true, true)),
            choicesA.take(2).map { it.holdMask }.toSet()
        )
        assertEquals(
            setOf(listOf(true, true, true, true, false), listOf(false, true, true, true, true)),
            choicesB.take(2).map { it.holdMask }.toSet()
        )

        // Tied rows count toward maxChoices.
        assertEquals(2, StrategyEngine.evaluateHoldChoices(dealA, ddb95, maxChoices = 2).size)
    }

    @Test
    fun matchAnyOptionsDoNotTieAndSuitedSequencesEnumerateAll() {
        val bp65 = loadGame("bonus_poker_6_5_built.json")
        val akqRule = bp65.strategyRules.first { it.id == "ak_aq_aj_unsuited" }
        val akqDeal = listOf("As", "Kd", "Qc", "9h", "2s").map { Card.fromString(it) }
        val akqSets = StrategyEngine.evaluateQueryAll(akqDeal, akqRule.query)
        assertEquals(listOf(listOf(akqDeal[0], akqDeal[1])), akqSets)

        val suitedSeqQuery = JsonParser.parseString(
            """{"group_by":"suit","having":{"count":3,"sequence":{"length":3,"gaps":0,"span":3,"outside":true}}}"""
        ).asJsonObject
        val suitedDeal = listOf("4s", "5s", "6s", "7s", "9s").map { Card.fromString(it) }
        val suitedSets = StrategyEngine.evaluateQueryAll(suitedDeal, suitedSeqQuery)
        assertEquals(
            listOf(suitedDeal.subList(0, 3), suitedDeal.subList(1, 4)),
            suitedSets
        )
    }

    @Test
    fun fourToInsideStraightThreeHighEdgeCase() {
        val bp65 = loadGame("bonus_poker_6_5_built.json")
        val deal = listOf("9s", "Jh", "Qd", "Kc", "As").map { Card.fromString(it) }
        val bpChoices = StrategyEngine.evaluateHoldChoices(deal, bp65)
        assertEquals("akqj_unsuited", bpChoices.first().ruleId)

        val stripped = bp65.copy(strategyRules = bp65.strategyRules.filter { it.id != "akqj_unsuited" })
        val noAkqj = StrategyEngine.evaluateHoldChoices(deal, stripped)
        val threeHigh = noAkqj.filter { it.ruleId == "4_to_inside_straight_3_high" }
        assertEquals(2, threeHigh.size)
        assertEquals(
            setOf(listOf(true, true, true, true, false), listOf(false, true, true, true, true)),
            threeHigh.map { it.holdMask }.toSet()
        )
    }
}
