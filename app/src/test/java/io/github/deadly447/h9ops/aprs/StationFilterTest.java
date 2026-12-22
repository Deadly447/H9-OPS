package io.github.deadly447.h9ops.aprs;

import static org.junit.Assert.*;

import org.junit.Test;

/** The station list's RF filter: what your own radio heard and sent to the phone. Via: APRS-IS. */
public class StationFilterTest {
    private static AprsPacket pos() { return TestPackets.tnc2("N0CALL-9>APRS:!3750.00N/10930.00W>test"); }

    @Test
    public void yourRadioIsRf() {
        Station s = new Station("N0CALL-9");
        s.add(1000, pos());
        assertTrue(s.heardOnRf());
    }

    @Test
    public void digipeatedOrGatedOntoRfIsStillRf() {
        Station d = new Station("N0CALL-9");
        AprsPacket p = pos(); p.heardVia = "WB0MPE-7";          // your radio heard the digipeater
        d.add(1000, p);
        assertTrue(d.heardOnRf());
        Station g = new Station("N0CALL-9");
        AprsPacket q = pos(); q.thirdParty = true; q.gatedBy = "BALD";
        g.add(1000, q);
        assertTrue(g.heardOnRf());
    }

    @Test
    public void aprsIsIsVia() {
        Station s = new Station("N0CALL-9");
        AprsPacket p = pos(); p.viaIs = true;                    // H9 OPS IS: from APRS-IS
        s.add(1000, p);
        AprsPacket g = pos(); g.viaIs = true; g.isGate = "ABAJO";
        s.add(2000, g);
        assertFalse(s.heardOnRf());
    }

    @Test
    public void staysRfWhenAnAprsIsCopyArrivesLater() {
        Station s = new Station("N0CALL-9");
        s.add(1000, pos());
        AprsPacket p = pos(); p.viaIs = true;
        s.add(2000, p);
        assertTrue("still RF: your radio heard it among its recent packets", s.heardOnRf());
        for (int i = 0; i < Station.KEEP_PACKETS; i++) {
            AprsPacket q = pos(); q.viaIs = true;
            s.add(3000 + i, q);
        }
        assertFalse("once your radio's packet ages out of the last " + Station.KEEP_PACKETS, s.heardOnRf());
    }
}
