package com.videopoker.android

import androidx.compose.ui.graphics.Color
import com.videopoker.android.ui.theme.AppTheme
import com.videopoker.android.ui.theme.ThemeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class ClassicBlackThemeTest {

    private fun linearize(channel: Float): Double {
        val c = channel.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun relativeLuminance(c: Color): Double =
        0.2126 * linearize(c.red) + 0.7152 * linearize(c.green) + 0.0722 * linearize(c.blue)

    private fun contrast(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    @Test
    fun classicBlackMatchesCabinetContrastAndTokens() {
        val p = ThemeManager.getPalette(AppTheme.BLACK)
        assertEquals("black", p.theme.id)
        assertEquals("Classic Black", p.theme.displayName)

        assertTrue(
            "Yellow action button contrast must exceed WCAG AA (4.5)",
            contrast(p.buttonTextColor, p.buttonBgStart) >= 4.5 &&
                contrast(p.buttonTextColor, p.buttonBgEnd) >= 4.5
        )
        assertTrue(
            "Grey Bet One/Max button contrast must exceed WCAG AA (4.5)",
            contrast(p.buttonTextColor, p.betButtonBgStart) >= 4.5 &&
                contrast(p.buttonTextColor, p.betButtonBgEnd) >= 4.5
        )
        assertTrue(
            "Deal button contrast must exceed WCAG AA (4.5)",
            contrast(p.dealButtonTextColor, p.dealButtonBgStart) >= 4.5 &&
                contrast(p.dealButtonTextColor, p.dealButtonBgEnd) >= 4.5
        )
        assertTrue(
            "Active bet column white text on crimson red must exceed WCAG AA (4.5)",
            contrast(p.payTableActiveColText, p.payTableActiveColBg) >= 4.5
        )
        assertTrue(
            "Paytable ivory text on near-black panelColor must exceed WCAG AA (4.5)",
            contrast(p.payTableTextColor, p.panelColor) >= 4.5
        )
        assertTrue(
            "Winning row contrast must exceed WCAG AA (4.5)",
            contrast(p.winRowText, p.winRowBg) >= 4.5
        )
        assertTrue(
            "Brick-red HELD tag contrast must exceed WCAG AA (4.5)",
            contrast(p.heldTagTextColor, p.heldTagBgStart) >= 4.5 &&
                contrast(p.heldTagTextColor, p.heldTagBgEnd) >= 4.5
        )
        assertTrue(
            "Brick-red hand plaque contrast must exceed WCAG AA (4.5)",
            contrast(p.plaqueTextColor, p.plaqueBgStart) >= 4.5 &&
                contrast(p.plaqueTextColor, p.plaqueBgEnd) >= 4.5
        )
        assertTrue(
            "Brick-red multi-hand win badge contrast must exceed WCAG AA (4.5)",
            contrast(p.winBadgeTextColor, p.winBadgeBgStart) >= 4.5 &&
                contrast(p.winBadgeTextColor, p.winBadgeBgEnd) >= 4.5
        )
        val topHoldBg = p.topHoldRowBg
        assertNotNull("Classic Black must define navy topHoldRowBg", topHoldBg)
        assertNotNull("Classic Black must define gold topHoldRowBorder", p.topHoldRowBorder)
        assertTrue(
            "Strategy Advisor #1 row ivory text on navy must exceed WCAG AA (4.5)",
            contrast(p.textColor, topHoldBg!!) >= 4.5
        )
    }
}
