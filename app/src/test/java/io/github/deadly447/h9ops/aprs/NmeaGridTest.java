package io.github.deadly447.h9ops.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.Test;

/** Raw NMEA ($GPRMC, $GPGGA) and Maidenhead grid ([DM57ma]) positions. */
public class NmeaGridTest {
    static AprsPacket parse(String info) {
        byte[] f = Ax25.encode("N0CALL-9", "GPSLV", Collections.emptyList(), info.getBytes(StandardCharsets.ISO_8859_1));
        return AprsParser.parse(Ax25.parse(f));
    }

    @Test public void rmc() {
        AprsPacket p = parse("$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A");
        assertEquals(AprsPacket.Type.POSITION, p.type);
        assertEquals(48.1173, p.lat, 0.0001);
        assertEquals(11.5167, p.lon, 0.0001);
        assertEquals(22.4, p.speedKnots, 1e-9);
        assertEquals(84.4, p.courseDeg, 1e-9);
    }

    @Test public void ggaAndOtherTalkersAndHemispheres() {
        AprsPacket p = parse("$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47");
        assertTrue(p.hasPosition());
        assertEquals(545.4, p.altitudeM, 1e-9);
        AprsPacket q = parse("$GNRMC,010203,A,3752.270,N,10920.450,W,0.0,0.0,181226,,");   // no checksum: fine
        assertEquals(37.8712, q.lat, 0.0001);
        assertEquals(-109.3408, q.lon, 0.0001);
    }

    @Test public void badNmeaIsNotAPosition() {
        assertFalse(parse("$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6B").hasPosition()); // checksum
        assertFalse(parse("$GPRMC,123519,V,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W").hasPosition());   // no fix
        assertFalse(parse("$GPGGA,123519,4807.038,N,01131.000,E,0,00,,,M,,M,,").hasPosition());                // no fix
        assertFalse(parse("$GPGSV,3,1,11,03,03,111,00").hasPosition());
        assertFalse(parse("$GPRMC,123519,A,48x7.038,N,01131.000,E,,,230394,,").hasPosition());
    }

    @Test public void grid() {
        AprsPacket p = parse("[DM57ma]Monticello");
        assertEquals(AprsPacket.Type.POSITION, p.type);
        assertEquals(37.0208, p.lat, 0.0001);
        assertEquals(-108.9583, p.lon, 0.0001);
        assertEquals(2, p.ambiguity);
        assertEquals("Monticello", p.comment);
        AprsPacket q = parse("[DM57]");
        assertEquals(37.5, q.lat, 1e-9);
        assertEquals(-109.0, q.lon, 1e-9);
        assertEquals(4, q.ambiguity);
        assertFalse(parse("[ZZ99]").hasPosition());
        assertFalse(parse("[hello world").hasPosition());
    }
}
