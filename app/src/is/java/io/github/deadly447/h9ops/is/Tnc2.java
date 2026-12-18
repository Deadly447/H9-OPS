package io.github.deadly447.h9ops.is;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.deadly447.h9ops.aprs.Ax25;

/**
 * APRS-IS lines (TNC2 text) to and from AX.25 frames, so packets from APRS-IS go through the
 * same parser, map and lists as packets from the radio.
 *
 * <p>From APRS-IS: the path is kept up to the q construct (qAR, qAC, ...): that's the packet's
 * RF path. The station after qAR/qAO is the iGate that put it on APRS-IS. TCPIP and TCPXX mean
 * it came from the internet, not RF. Digipeaters marked with * (TNC2 often marks only the last)
 * get the AX.25 "has been repeated" bit up to that one.
 */
public final class Tnc2 {
    private Tnc2() {}

    /** A packet from APRS-IS as an AX.25 frame. */
    public static final class In {
        public final byte[] frame;
        /** The iGate that gated it from RF (qAR/qAO/qAr/qAo), or null. */
        public final String gate;
        /** It came from the internet (TCPIP, qAC, qAX, ...), not from a radio via an iGate. */
        public final boolean fromInternet;

        In(byte[] frame, String gate, boolean fromInternet) {
            this.frame = frame;
            this.gate = gate;
            this.fromInternet = fromInternet;
        }
    }

    /** Parses one APRS-IS line; null for comments (#), malformed lines and non-AX.25 callsigns. */
    public static In parse(String line) {
        if (line == null || line.isEmpty() || line.charAt(0) == '#') return null;
        int colon = line.indexOf(':');
        int gt = line.indexOf('>');
        if (gt <= 0 || colon < gt) return null;
        String source = line.substring(0, gt);
        String[] hdr = line.substring(gt + 1, colon).split(",");
        byte[] info = line.substring(colon + 1).getBytes(StandardCharsets.ISO_8859_1);
        if (hdr.length == 0 || info.length == 0) return null;
        String dest = hdr[0];
        List<String> digis = new ArrayList<>();
        String gate = null;
        boolean internet = false;
        for (int i = 1; i < hdr.length; i++) {
            String h = hdr[i];
            if (h.matches("q[A-Za-z]{2}")) {
                String q = h.substring(1);
                boolean rf = q.equalsIgnoreCase("AR") || q.equalsIgnoreCase("AO");
                if (rf && i + 1 < hdr.length) gate = hdr[i + 1];
                internet |= !rf;
                break;
            }
            String bare = h.endsWith("*") ? h.substring(0, h.length() - 1) : h;
            if (bare.equals("TCPIP") || bare.equals("TCPXX")) { internet = true; continue; }
            digis.add(h);
        }
        byte[] frame = encode(source, dest, digis, info);
        return frame == null ? null : new In(frame, gate, internet);
    }

    /** AX.25 UI frame with "repeated" bits from the * marks; null if any address isn't AX.25. */
    static byte[] encode(String source, String dest, List<String> digis, byte[] info) {
        if (digis.size() > 8) return null;
        int lastRepeated = -1;
        for (int i = 0; i < digis.size(); i++) if (digis.get(i).endsWith("*")) lastRepeated = i;
        List<String> all = new ArrayList<>();
        all.add(dest);
        all.add(source);
        for (String d : digis) all.add(d.endsWith("*") ? d.substring(0, d.length() - 1) : d);
        byte[] out = new byte[all.size() * 7 + 2 + info.length];
        int p = 0;
        for (int i = 0; i < all.size(); i++) {
            String a = all.get(i).toUpperCase(Locale.US);
            if (!Ax25.validCall(a)) return null;
            int dash = a.indexOf('-');
            String call = dash < 0 ? a : a.substring(0, dash);
            int ssid = dash < 0 ? 0 : Integer.parseInt(a.substring(dash + 1));
            for (int k = 0; k < 6; k++) out[p++] = (byte) ((k < call.length() ? call.charAt(k) : ' ') << 1);
            int s = 0x60 | (ssid << 1);
            if (i == 0) s |= 0x80;                                   // command frame (destination C bit)
            if (i >= 2 && i - 2 <= lastRepeated) s |= 0x80;          // digipeater: has been repeated
            if (i == all.size() - 1) s |= 0x01;
            out[p++] = (byte) s;
        }
        out[p++] = 0x03;
        out[p++] = (byte) 0xF0;
        System.arraycopy(info, 0, out, p, info.length);
        return out;
    }

    /**
     * The line to send to APRS-IS for one of our own frames: SOURCE>DEST,TCPIP*:info. The
     * RF path is left off (it means nothing on APRS-IS). Null if it isn't a UI frame.
     */
    public static String forIs(byte[] frame) {
        Ax25 f = Ax25.parse(frame);
        if (f == null) return null;
        String info = f.infoLatin1();
        if (info.indexOf('\r') >= 0 || info.indexOf('\n') >= 0) return null;
        return f.source + ">" + f.dest + ",TCPIP*:" + info;
    }
}
