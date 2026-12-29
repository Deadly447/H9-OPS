package io.github.deadly447.h9ops.is;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Random;

import org.junit.Test;

/** What the iGate passes on and what it holds back. Callsigns are made up (T3ST-n). */
public class IGateTest {
    private static final String ME = "T0EST-7";

    private static byte[] rf(String info, String... path) {
        return rfFrom("T3ST-9", info, path);
    }

    private static byte[] rfFrom(String from, String info, String... path) {
        return Tnc2.encode(from, "APRS", Arrays.asList(path), info.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String line(byte[] f) {
        IGate.Result r = IGate.check(f, ME, false);
        assertNull(r.held, r.held);
        return r.line;
    }

    private static String held(byte[] f) {
        IGate.Result r = IGate.check(f, ME, false);
        assertNull(r.line, r.line);
        return r.held;
    }

    @Test public void direct() {
        assertEquals("T3ST-9>APRS,qAO,T0EST-7:>hello", line(rf(">hello")));
        assertEquals("T3ST-9>APRS,WIDE1-1,WIDE2-1,qAO,T0EST-7:>hello", line(rf(">hello", "WIDE1-1", "WIDE2-1")));
    }

    @Test public void onlyTheLastDigipeaterIsStarred() {
        assertEquals("T3ST-9>APRS,RIDGE,WIDE1*,WIDE2-1,qAO,T0EST-7:>x", line(rf(">x", "RIDGE*", "WIDE1*", "WIDE2-1")));
    }

    @Test public void everyKindOfPacketGoes() {
        for (String info : new String[]{"!3752.00N/10920.00W>", "=3752.00N/10920.00W>", "@291600z3752.00N/10920.00W>",
                "`r5Sl!3>/`\"4T}", ";CAMP     *291600z3752.00N/10920.00W;", ")AID!3752.00N/10920.00W+", "T#005,1,2,3,4,5,00000000",
                "_12291600c220s004g005t077", ":T4ST     :hello{12", ":T4ST     :ack12", ":BLN1     :net tonight", "$GPRMC,1", "{Uxx"})
            assertEquals("T3ST-9>APRS,qAO,T0EST-7:" + info, line(rf(info)));
    }

    @Test public void senderSaidNo() {
        for (String p : new String[]{"NOGATE", "RFONLY"}) {
            assertTrue(held(rf(">x", p)).contains(p));
            assertTrue(held(rf(">x", "WIDE2-1", p)).contains(p));
            assertTrue(held(rf(">x", "RIDGE*", p + "*")).contains(p));
        }
    }

    @Test public void fromTheInternet() {
        assertEquals("came from the internet", held(rf(">x", "TCPIP*")));
        assertEquals("came from the internet", held(rf(">x", "TCPXX*")));
        assertEquals("came from the internet", held(rf("}T4ST>APRS,TCPIP,T3ST-9*:>x")));
        assertEquals("came from the internet", held(rf("}T4ST>APRS,TCPXX*,T3ST-9*:>x")));
        assertEquals("came from the internet", held(rf("}T4ST>APRS,qAC,T2XX:>x")));
        assertEquals("came from the internet", held(rf("}T4ST>APRS,tcpip*:>x")));
    }

    @Test public void thirdPartyFromAnotherRadioNetworkIsUnwrapped() {
        assertEquals("T4ST>APRS,RIDGE*,qAO,T0EST-7:>x", line(rf("}T4ST>APRS,RIDGE*:>x", "WIDE2-1")));
        assertTrue(held(rf("}T4ST>APRS,NOGATE:>x")).contains("NOGATE"));
        assertTrue(held(rf("}T4ST>APRS:>x", "NOGATE")).contains("NOGATE"));
        assertEquals("a question to every station", held(rf("}T4ST>APRS:?APRS?")));
        assertEquals("wrapped more than once", held(rf("}T4ST>APRS:}T5ST>APRS:>x")));
        for (String bad : new String[]{"}", "}x", "}:>", "}>APRS:x", "}T4ST>:x", "}T4ST>APRS", "}T4ST>APRS,:x", "}T4ST:>x", "}T4 ST>APRS:x"})
            assertNotNull(bad, held(rf(bad)));
        assertEquals("empty", held(rf("}T4ST>APRS:")));
    }

    @Test public void queries() {
        assertEquals("a question to every station", held(rf("?APRS?")));
        line(rf(":T4ST     :?APRSD"));                              // to one station: a message
    }

    @Test public void mine() {
        assertTrue(held(rfFrom(ME, ">x", "RIDGE*")).startsWith("your own"));
        assertTrue(held(rf("}T0EST-7>APRS:>x")).startsWith("your own"));
        assertTrue(line(rfFrom("T0EST-9", ">x")).startsWith("T0EST-9>"));   // my other radio is another station
    }

    @Test public void messagesToMe() {
        byte[] toMe = rf(":T0EST-7  :see you at 5{1"), toOther = rf(":T0EST-9  :hi{1");
        assertTrue(IGate.check(toMe, ME, true).held.contains("to you"));
        assertNull(IGate.check(toMe, ME, false).held);
        assertNull(IGate.check(toOther, ME, true).held);
    }

    @Test public void placeholders() {
        for (String c : new String[]{"N0CALL", "N0CALL-7", "NOCALL", "MYCALL-1", "WIDE1-1", "RELAY", "TCPIP"}) {
            assertNotNull(c, held(rfFrom(c, ">x")));
            assertEquals("set your own callsign first", IGate.check(rf(">x"), c, false).held);
        }
        assertEquals("set your own callsign first", IGate.check(rf(">x"), null, false).held);
        assertEquals("set your own callsign first", IGate.check(rf(">x"), " ", false).held);
        assertFalse(IGate.isPlaceholder("W1DEN"));                 // starts like WIDE, is a callsign
        assertFalse(IGate.isPlaceholder("T0EST-7"));
    }

    @Test public void lineEndsCantStartAnotherPacket() {
        assertEquals("T3ST-9>APRS,qAO,T0EST-7:>hello", line(rf(">hello\r")));
        assertEquals("T3ST-9>APRS,qAO,T0EST-7:>hello", line(rf(">hello\r\nT9ST>APRS,TCPIP*:>forged")));
        assertEquals("empty", held(rf("\r\n")));
    }

    @Test public void bytesAreUntouched() {
        StringBuilder all = new StringBuilder("`");
        for (int i = 0; i < 256; i++) if (i != '\r' && i != '\n') all.append((char) i);
        String l = line(rf(all.toString()));
        assertEquals(all.toString(), l.substring(l.indexOf(':') + 1));
        assertEquals("T3ST-9>APRS,qAO,T0EST-7:>x  ", line(rf(">x  ")));    // trailing spaces kept
    }

    @Test public void lengthLimit() {
        String head = "T3ST-9>APRS,qAO,T0EST-7:";
        String fits = ">" + "x".repeat(510 - head.length() - 1);
        assertEquals(510, line(rf(fits)).length());
        assertEquals("too long for APRS-IS", held(rf(fits + "x")));
    }

    @Test public void notAprs() {
        byte[] f = rf(">x");
        f[15] = (byte) 0xCF;                                      // NET/ROM
        assertEquals("not an APRS packet", held(f));
        f = rf(">x");
        f[14] = 0x3F;                                             // SABM
        assertEquals("not an APRS packet", held(f));
        assertEquals("not an APRS packet", held(new byte[0]));
        assertEquals("not an APRS packet", held(null));
        assertEquals("empty", held(rf("")));
    }

    /** Whatever arrives: no crash, and a line that goes out is one line, tagged with my call. */
    @Test public void noise() {
        Random r = new Random(9);
        byte[][] seeds = {rf(">hello", "RIDGE*", "WIDE2-1"), rf("}T4ST>APRS,RIDGE*:>x"), rf(":T0EST-7  :hi{1")};
        int out = 0;
        for (int i = 0; i < 300_000; i++) {
            byte[] f;
            if (i % 4 == 0) {
                f = new byte[r.nextInt(80)];
                r.nextBytes(f);
            } else {
                f = seeds[i % 3].clone();
                for (int k = r.nextInt(4); k >= 0; k--) f[r.nextInt(f.length)] = (byte) r.nextInt(256);
                if (r.nextInt(5) == 0) f = Arrays.copyOf(f, r.nextInt(f.length + 1));
            }
            IGate.Result x = IGate.check(f, ME, r.nextBoolean());
            assertTrue((x.line == null) != (x.held == null));
            if (x.line == null) continue;
            out++;
            assertTrue(x.line.matches("(?s)[A-Za-z0-9-]{1,9}>[A-Za-z0-9-]{1,9}(,[A-Za-z0-9-]{1,9}\\*?)*,qAO,T0EST-7:[^\r\n]+"));
            assertTrue(x.line.length() <= 510);
            String h = x.line.substring(0, x.line.indexOf(':')).toUpperCase();
            for (String s : new String[]{"NOGATE", "RFONLY", "TCPIP", "TCPXX"})
                assertFalse(x.line, Arrays.asList(h.replace("*", "").split("[,>]")).contains(s));
        }
        assertTrue(out > 1000);
    }
}
