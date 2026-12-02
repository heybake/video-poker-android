package com.videopoker.android

import com.google.gson.JsonParser
import com.videopoker.android.data.engine.Deck
import com.videopoker.android.data.engine.HandClassifier
import com.videopoker.android.data.engine.StrategyEngine
import com.videopoker.android.data.models.Card
import com.videopoker.android.data.models.HandRank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineTest {

    @Test
    fun testCardProperties() {
        val aceSpades = Card.fromString("As")
        assertEquals('A', aceSpades.rank)
        assertEquals('s', aceSpades.suit)
        assertEquals(14, aceSpades.rankValue)
        assertEquals(1, aceSpades.lowRankValue)
        assertTrue(aceSpades.isHigh)
        assertEquals("As.png", aceSpades.assetFileName)

        val twoDiamonds = Card.fromString("2d")
        assertEquals('2', twoDiamonds.rank)
        assertEquals('d', twoDiamonds.suit)
        assertEquals(2, twoDiamonds.rankValue)
        assertEquals(2, twoDiamonds.lowRankValue)
        assertFalse(twoDiamonds.isHigh)
        assertEquals("2d.png", twoDiamonds.assetFileName)

        assertTrue(aceSpades > twoDiamonds)
    }

    @Test
    fun testDeckDealAndDraw() {
        val deck = Deck(seed = 42L)
        val deal = deck.deal(5)
        assertEquals(5, deal.size)
        assertEquals(5, deal.distinct().size)

        // Hold first 3 cards, draw 2 replacement cards
        val holdMask = listOf(true, true, true, false, false)
        val drawn = deck.draw(deal, holdMask)
        assertEquals(5, drawn.size)
        assertEquals(5, drawn.distinct().size)

        // Held cards must match original deal
        assertEquals(deal[0], drawn[0])
        assertEquals(deal[1], drawn[1])
        assertEquals(deal[2], drawn[2])
    }

    @Test
    fun testHandClassifierStandardRanks() {
        // Royal Flush
        val royal = listOf("Ah", "Kh", "Qh", "Jh", "Th").map { Card.fromString(it) }
        assertEquals(HandRank.ROYAL_FLUSH, HandClassifier.classifyHand(royal))

        // Straight Flush
        val strFlush = listOf("9s", "8s", "7s", "6s", "5s").map { Card.fromString(it) }
        assertEquals(HandRank.STRAIGHT_FLUSH, HandClassifier.classifyHand(strFlush))

        // Wheel Straight Flush
        val wheelStrFlush = listOf("As", "2s", "3s", "4s", "5s").map { Card.fromString(it) }
        assertEquals(HandRank.STRAIGHT_FLUSH, HandClassifier.classifyHand(wheelStrFlush))

        // Full House
        val fullHouse = listOf("Kh", "Kd", "Ks", "8c", "8h").map { Card.fromString(it) }
        assertEquals(HandRank.FULL_HOUSE, HandClassifier.classifyHand(fullHouse))

        // Flush
        val flush = listOf("2d", "5d", "8d", "Td", "Kd").map { Card.fromString(it) }
        assertEquals(HandRank.FLUSH, HandClassifier.classifyHand(flush))

        // Straight
        val straight = listOf("9c", "8d", "7s", "6h", "5c").map { Card.fromString(it) }
        assertEquals(HandRank.STRAIGHT, HandClassifier.classifyHand(straight))

        // Three of a Kind
        val trips = listOf("7c", "7d", "7h", "2s", "9c").map { Card.fromString(it) }
        assertEquals(HandRank.THREE_OF_A_KIND, HandClassifier.classifyHand(trips))

        // Two Pair
        val twoPair = listOf("Ks", "Kh", "5d", "5c", "2h").map { Card.fromString(it) }
        assertEquals(HandRank.TWO_PAIR, HandClassifier.classifyHand(twoPair))

        // Jacks or Better
        val job = listOf("Jh", "Jd", "4s", "7c", "9h").map { Card.fromString(it) }
        assertEquals(HandRank.JACKS_OR_BETTER, HandClassifier.classifyHand(job))

        // Low Pair (Nothing)
        val lowPair = listOf("8c", "8s", "2d", "4h", "9s").map { Card.fromString(it) }
        assertEquals(HandRank.NOTHING, HandClassifier.classifyHand(lowPair))
    }

    @Test
    fun testBonusQuadClassification() {
        val bonusPayKeys = setOf("four_aces", "four_2s_3s_4s", "four_5s_thru_k", "four_aces_with_2_3_4")

        // 4 Aces with 2 kicker
        val acesWith2 = listOf("Ah", "As", "Ad", "Ac", "2d").map { Card.fromString(it) }
        assertEquals(HandRank.FOUR_ACES_WITH_2_3_4, HandClassifier.classifyHand(acesWith2, bonusPayKeys))

        // 4 3s with King kicker
        val quads3s = listOf("3h", "3s", "3d", "3c", "Kd").map { Card.fromString(it) }
        assertEquals(HandRank.FOUR_2S_3S_4S, HandClassifier.classifyHand(quads3s, bonusPayKeys))

        // 4 8s
        val quads8s = listOf("8h", "8s", "8d", "8c", "Qd").map { Card.fromString(it) }
        assertEquals(HandRank.FOUR_5S_THRU_K, HandClassifier.classifyHand(quads8s, bonusPayKeys))
    }

    @Test
    fun testStrategyEngineWithGameJson() {
        // Read Double Bonus 10/7 JSON directly from assets
        val jsonFile = File("src/main/assets/games/double_bonus_10_7_built.json")
        assertTrue(jsonFile.exists())

        val json = JsonParser.parseString(jsonFile.readText()).asJsonObject
        val config = StrategyEngine.parseGameConfig(json)

        assertEquals("double_bonus_10_7", config.variant)
        assertEquals(100.1725, config.returnPercentage, 0.001)
        assertTrue(config.strategyRules.isNotEmpty())

        // Test Deal with Two Pair: Ks, Kh, 5d, 5c, 2h
        // Optimal hold should be [true, true, true, true, false] holding Ks, Kh, 5d, 5c
        val deal = listOf("Ks", "Kh", "5d", "5c", "2h").map { Card.fromString(it) }
        val choices = StrategyEngine.evaluateHoldChoices(deal, config)

        assertTrue(choices.isNotEmpty())
        val topChoice = choices.first()
        assertTrue(topChoice.isTopChoice)
        assertEquals(listOf(true, true, true, true, false), topChoice.holdMask)
        assertEquals(listOf(0, 1, 2, 3), topChoice.keptIndexes)
        assertTrue(topChoice.description.contains("Two pair"))
    }

    @Test
    fun testSplitLowKickerClassificationAndFallback() {
        val ttbPayKeys = setOf(
            "four_aces_with_2_3_4",
            "four_2s_3s_4s_with_ace",
            "four_2s_3s_4s_with_2_3_4",
            "four_aces",
            "four_2s_3s_4s",
            "four_5s_thru_k"
        )
        val tdbPayKeys = setOf(
            "four_aces_with_2_3_4",
            "four_2s_3s_4s_with_a_thru_4",
            "four_aces",
            "four_2s_3s_4s",
            "four_5s_thru_k"
        )

        val deucesWithAce = listOf("2h", "2s", "2d", "2c", "As").map { Card.fromString(it) }
        val threesWithFour = listOf("3h", "3s", "3d", "3c", "4s").map { Card.fromString(it) }
        val foursWithKing = listOf("4h", "4s", "4d", "4c", "Kd").map { Card.fromString(it) }

        assertEquals(HandRank.FOUR_2S_3S_4S_WITH_ACE, HandClassifier.classifyHand(deucesWithAce, ttbPayKeys))
        assertEquals(HandRank.FOUR_2S_3S_4S_WITH_2_3_4, HandClassifier.classifyHand(threesWithFour, ttbPayKeys))
        assertEquals(HandRank.FOUR_2S_3S_4S, HandClassifier.classifyHand(foursWithKing, ttbPayKeys))

        assertEquals(HandRank.FOUR_2S_3S_4S_WITH_A_THRU_4, HandClassifier.classifyHand(deucesWithAce, tdbPayKeys))
        assertEquals(HandRank.FOUR_2S_3S_4S_WITH_A_THRU_4, HandClassifier.classifyHand(threesWithFour, tdbPayKeys))
    }

    @Test
    fun testTripleTripleBonusConfigAndPayouts() {
        val jsonFile = File("src/main/assets/games/triple_triple_bonus_9_5_built.json")
        assertTrue(jsonFile.exists())

        val json = JsonParser.parseString(jsonFile.readText()).asJsonObject
        val config = StrategyEngine.parseGameConfig(json)

        assertEquals("triple_triple_bonus_9_5", config.variant)
        assertEquals("Triple Triple Bonus", config.familyName)
        assertEquals("9/5", config.payTableLabel)
        assertEquals(98.6087, config.returnPercentage, 0.001)
        assertEquals(14, config.payTable.rows.size)

        assertEquals(4000, config.payTable.getPayout("four_aces_with_2_3_4", 5))
        assertEquals(4000, config.payTable.getPayout("four_2s_3s_4s_with_ace", 5))
        assertEquals(2000, config.payTable.getPayout("four_2s_3s_4s_with_2_3_4", 5))
        assertEquals(800, config.payTable.getPayout("four_aces", 5))
        assertEquals(400, config.payTable.getPayout("four_2s_3s_4s", 5))
        assertEquals(250, config.payTable.getPayout("four_5s_thru_k", 5))
        assertEquals(45, config.payTable.getPayout("full_house", 5))
        assertEquals(25, config.payTable.getPayout("flush", 5))
        assertEquals(15, config.payTable.getPayout("straight", 5))

        assertEquals(listOf(250, 500, 750, 1000, 4000), (1..5).map { config.payTable.getPayout("royal_flush", it) })
        assertEquals(listOf(800, 1600, 2400, 3200, 4000), (1..5).map { config.payTable.getPayout("four_aces_with_2_3_4", it) })
        assertEquals(listOf(800, 1600, 2400, 3200, 4000), (1..5).map { config.payTable.getPayout("four_2s_3s_4s_with_ace", it) })
        assertEquals(400, config.payTable.getPayout("four_2s_3s_4s_with_2_3_4", 1))
    }

    @Test
    fun testStandardAndDdb1To5CoinRoyalPayouts() {
        for (fileName in listOf("jacks_or_better_9_6_built.json", "double_double_bonus_9_6_built.json")) {
            val jsonFile = File("src/main/assets/games/$fileName")
            assertTrue(jsonFile.exists())
            val config = StrategyEngine.parseGameConfig(JsonParser.parseString(jsonFile.readText()).asJsonObject)
            assertEquals(listOf(250, 500, 750, 1000, 4000), (1..5).map { config.payTable.getPayout("royal_flush", it) })
        }

        val ddbJson = JsonParser.parseString(File("src/main/assets/games/double_double_bonus_9_6_built.json").readText()).asJsonObject
        val ddbConfig = StrategyEngine.parseGameConfig(ddbJson)
        assertEquals(listOf(400, 800, 1200, 1600, 2000), (1..5).map { ddbConfig.payTable.getPayout("four_aces_with_2_3_4", it) })
    }

    @Test
    fun testTripleDoubleBonus1To5CoinPayouts() {
        val jsonFile = File("src/main/assets/games/triple_double_bonus_9_6_built.json")
        assertTrue(jsonFile.exists())
        val config = StrategyEngine.parseGameConfig(JsonParser.parseString(jsonFile.readText()).asJsonObject)

        assertEquals(listOf(400, 800, 1200, 1600, 4000), (1..5).map { config.payTable.getPayout("royal_flush", it) })
        assertEquals(listOf(400, 800, 1200, 1600, 4000), (1..5).map { config.payTable.getPayout("four_aces_with_2_3_4", it) })
        assertEquals(listOf(400, 800, 1200, 1600, 2000), (1..5).map { config.payTable.getPayout("four_2s_3s_4s_with_a_thru_4", it) })
    }

    @Test
    fun testNonStandardRoyalValueStaysLinear() {
        val customJson = JsonParser.parseString(
            """
            {
              "variant": "custom_test",
              "paytable": {
                "royal_flush": 1000,
                "jacks_or_better": 1
              }
            }
            """.trimIndent()
        ).asJsonObject
        val config = StrategyEngine.parseGameConfig(customJson)
        assertEquals(listOf(1000, 2000, 3000, 4000, 5000), (1..5).map { config.payTable.getPayout("royal_flush", it) })
    }
}
