package io.github.deadly447.h9ops.is;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.Test;

import io.github.deadly447.h9ops.aprs.AprsPacket;
import io.github.deadly447.h9ops.aprs.AprsParser;
import io.github.deadly447.h9ops.aprs.Ax25;

public class Tnc2Test {
    @Test public void rfGatedPacketKeepsItsRfPathAndGate() {
        Tnc2.In in = Tnc2.parse("N0CALL-9>APRS,WIDE1-1,WIDE2*,qAR,ABAJO:!3752.00N/10920.00W>test");
        assertNotNull(in);
        assertEquals("ABAJO", in.gate);
        assertFalse(in.fromInternet);
        Ax25 f = Ax25.parse(in.frame);
        assertEquals("N0CALL-9", f.source);
        assertEquals("APRS", f.dest);
        assertEquals(Arrays.asList("WIDE1-1*", "WIDE2*"), f.path);   // * up to the last marked hop
        assertEquals("WIDE2", f.heardVia() == null ? null : "WIDE2");
        AprsPacket p = AprsParser.parse(f);
        assertTrue(p.hasPosition());
        assertEquals(37.8667, p.lat, 0.001);
    }

    @Test public void internetPacket() {
        Tnc2.In in = Tnc2.parse("N0CALL>APRS,TCPIP*,qAC,T2TEXAS:>status from the internet");
        assertNotNull(in);
        assertTrue(in.fromInternet);
        assertNull(in.gate);
        Ax25 f = Ax25.parse(in.frame);
        assertTrue(f.path.isEmpty());
        assertEquals(">status from the internet", f.infoLatin1());
    }

    @Test public void notAx25OrNotAPacket() {
        assertNull(Tnc2.parse("# aprsc 2.1 18 Dec 2026"));
        assertNull(Tnc2.parse("TOOLONGCALL>APRS,qAC,T2X:>x"));
        assertNull(Tnc2.parse("N0CALL>APRS,qAC,T2X:"));
        assertNull(Tnc2.parse("garbage"));
    }

    @Test public void bytesKept1to1() {
        Tnc2.In in = Tnc2.parse("N0CALL>APRS,qAR,ABAJO::N0CALL-7 :caf\u00e9{12");
        assertNotNull(in);
        byte[] want = ":N0CALL-7 :caf\u00e9{12".getBytes(StandardCharsets.ISO_8859_1);
        assertArrayEquals(want, Arrays.copyOfRange(in.frame, in.frame.length - want.length, in.frame.length));
        assertEquals(":N0CALL-7 :caf\u00e9{12", Ax25.parse(in.frame).infoLatin1());
    }

    @Test public void ownFrameForAprsIs() {
        byte[] frame = Ax25.encode("N0CALL-7", "APZ123", Arrays.asList("WIDE1-1"), ">hello".getBytes(StandardCharsets.US_ASCII));
        assertEquals("N0CALL-7>APZ123,TCPIP*:>hello", Tnc2.forIs(frame));
    }
}
