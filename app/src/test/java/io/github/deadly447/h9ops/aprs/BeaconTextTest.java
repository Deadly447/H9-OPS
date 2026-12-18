package io.github.deadly447.h9ops.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.Test;

import io.github.deadly447.h9ops.aprs.AprsPacket;
import io.github.deadly447.h9ops.aprs.AprsParser;
import io.github.deadly447.h9ops.aprs.Ax25;

public class BeaconTextTest {
    @Test public void exact() {
        assertEquals("=3752.27N/10920.45W[H9 OPS IS", BeaconText.info(37.87117, -109.34083, 0, '/', '[', "H9 OPS IS"));
    }

    @Test public void ambiguityHidesDigitsAndRounds() {
        assertEquals("3752.3 N".substring(0, 7), BeaconText.coord(37.87117, 2, 1));
        assertEquals("3752.  ", BeaconText.coord(37.87117, 2, 2));
        assertEquals("375 .  ", BeaconText.coord(37.87117, 2, 3));
        assertEquals("38  .  ", BeaconText.coord(37.87117, 2, 4));        // 37.87 rounds to 38 degrees
        assertEquals("10920.  ", BeaconText.coord(109.34083, 3, 2));
    }

    @Test public void minutesNeverReach60() {
        assertEquals("3800.00", BeaconText.coord(37.999999, 2, 0));
        assertEquals("38  .  ", BeaconText.coord(37.999, 2, 4));
    }

    @Test public void ourParserReadsItBack() {
        for (int amb = 0; amb <= 4; amb++) {
            String info = BeaconText.info(37.87117, -109.34083, amb, '/', '[', "test");
            byte[] f = Ax25.encode("N0CALL-7", "APZH9M", Collections.emptyList(), info.getBytes(StandardCharsets.US_ASCII));
            AprsPacket p = AprsParser.parse(Ax25.parse(f));
            assertTrue("ambiguity " + amb + ": " + info, p.hasPosition());
            assertEquals(amb, p.ambiguity);
            assertEquals(37.87, p.lat, amb == 4 ? 1.0 : 0.2);
        }
    }

    @Test public void commentIsCleanedAndCut() {
        assertEquals("", BeaconText.clean(null));
        assertEquals("ab", BeaconText.clean(" a\u00e9\nb|~ "));
        assertEquals(43, BeaconText.clean("x".repeat(60)).length());
    }

    @Test public void courseSpeedAltitude() {
        String i = BeaconText.info(37.87117, -109.34083, 0, '/', '>', "car", 90.4, 35.6, 2134.0);
        assertEquals("=3752.27N/10920.45W>090/036/A=007001car", i);
        byte[] f = Ax25.encode("N0CALL-9", "APZH9M", Collections.emptyList(), i.getBytes(StandardCharsets.US_ASCII));
        AprsPacket p = AprsParser.parse(Ax25.parse(f));
        assertEquals(90, p.courseDeg, 0.5);
        assertEquals(36, p.speedKnots, 0.5);
        assertEquals(2134, p.altitudeM, 1);
        assertEquals("car", p.comment);
        assertTrue(BeaconText.info(1, 1, 0, '/', '>', "", 0.2, 1, Double.NaN).contains(">360/001"));   // 000 = unknown
        assertEquals("=3752.  N/10920.  W>car", BeaconText.info(37.87117, -109.34083, 2, '/', '>', "car", 90, 35, 2000));
    }
}
