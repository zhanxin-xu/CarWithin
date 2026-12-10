package com.example.carwithin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P2pScanFilterTest {
    @Test
    fun manIsland2OnlyUsesBleProvisioning() {
        val model = InstrumentModel.KOVE_450RR_MAN_ISLAND_2
        assertTrue(model.usesBleProvisioning)
        assertTrue(model.usesKoveBle)
        assertFalse(model.usesEasyConnBle)
        assertFalse(model.supportsAp)
        assertFalse(model.matchesP2p("DIRECT-Instrument", true))
        assertTrue(InstrumentModel.KOVE_800X_HARD.supportsAp)
        assertFalse(InstrumentModel.KOVE_800X_HARD.usesKoveBle)
    }

    @Test
    fun fiveInchAcceptsOriginalAndReportedNameFamilies() {
        val five = InstrumentModel.NINEBOT_FIVE
        assertTrue(five.matchesP2p("DIRECT-9c4hIpQe5", false))
        assertTrue(five.matchesP2p("DIRECT-c7Ab123", false))
        assertTrue(five.matchesP2p("C7Ab123", false))
        assertTrue(five.matchesP2p("DIRECT-082gAb123456", false))
        assertFalse(five.matchesP2p("DIRECT-082gAb123", false))
        assertFalse(five.matchesP2p("DIRECT-083gAb123456", false))
        assertFalse(InstrumentModel.NINEBOT_JPEG.matchesP2p("DIRECT-082gAb123456", false))
        assertFalse(five.matchesP2p("DIRECT-c9Ab123", false))
        assertFalse(InstrumentModel.NINEBOT_JPEG.matchesP2p("DIRECT-c7Ab123", false))
    }

    @Test
    fun showAllAllowsUnrecognizedNamesForManualSelection() {
        val five = InstrumentModel.NINEBOT_FIVE
        assertFalse(ProjectionState().showAllP2pDevices)
        assertFalse(five.matchesP2p("OtherPeer", false))
        assertTrue(five.matchesP2p("OtherPeer", true))
        assertFalse(five.matchesP2p(" ", true))
        assertFalse(InstrumentModel.BROWSER.matchesP2p("OtherPeer", true))
    }
}
