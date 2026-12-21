package io.github.deadly447.h9ops.aprs;

import static org.junit.Assert.*;

import org.junit.Test;

/** The station list's Direct filter: only what your own radio heard on RF with no digipeater. */
public class StationFilterTest {
    private static AprsPacket pos() { return TestPackets.tnc2("N0CALL-9>APRS:!3750.00N/10930.00W>test"); }

    @Test
    public void rfWithNoDigipeaterIsDirect() {
        Station s = new Station("N0CALL-9");
        s.add(1000, pos());
        assertTrue(s.heardDirect());
    }

    @Test
    public void digipeatedOrGatedIsNotDirect() {
        Station s = new Station("N0CALL-9");
        AprsPacket d = pos(); d.heardVia = "ABAJO";
        s.add(1000, d);
        AprsPacket g = pos(); g.thirdParty = true; g.gatedBy = "BALD";
        s.add(2000, g);
        assertFalse(s.heardDirect());
    }

    @Test
    public void aprsIsIsNotDirect() {
        Station s = new Station("N0CALL-9");
        AprsPacket p = pos(); p.viaIs = true;                    // H9 OPS IS: from APRS-IS
        s.add(1000, p);
        AprsPacket g = pos(); g.viaIs = true; g.isGate = "ABAJO";  // put on APRS-IS by an iGate (qAR)
        s.add(2000, g);
        assertFalse(s.heardDirect());
    }

    @Test
    public void heardDirectStaysDirectWhenAnAprsIsCopyArrivesLater() {
        Station s = new Station("N0CALL-9");
        s.add(1000, pos());                                      // your radio, no digipeater
        AprsPacket p = pos(); p.viaIs = true;
        s.add(2000, p);
        assertTrue("still Direct: your radio heard it among its recent packets", s.heardDirect());
        for (int i = 0; i < Station.KEEP_PACKETS; i++) {
            AprsPacket q = pos(); q.viaIs = true;
            s.add(3000 + i, q);
        }
        assertFalse("once the direct packet ages out of the last " + Station.KEEP_PACKETS, s.heardDirect());
    }
}
