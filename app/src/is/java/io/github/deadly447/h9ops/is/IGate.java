package io.github.deadly447.h9ops.is;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.github.deadly447.h9ops.aprs.Ax25;

/**
 * Receive-only iGate rules: which packets the radio heard may go on to APRS-IS, and the line to
 * send for them. Follows aprs-is.net's IGate pages: the packet isn't changed, only ",qAO,MYCALL"
 * is added to its path. qAO (not qAR) says this iGate can't carry messages back to the station.
 *
 * <p>Repeats are not filtered here: the servers do that, and ask iGates not to.
 */
public final class IGate {
    private IGate() {}

    /** The longest line APRS-IS takes, its CR LF included. */
    static final int MAX_LINE = 512;

    /** Either the line to send, or why the packet is held back. */
    public static final class Result {
        public final String line;
        public final String held;

        private Result(String line, String held) {
            this.line = line;
            this.held = held;
        }
    }

    private static Result hold(String why) { return new Result(null, why); }

    /** Path entries that mean "not to APRS-IS", or "came from there". */
    private static final Set<String> STOP = new HashSet<>(Arrays.asList("NOGATE", "RFONLY", "TCPIP", "TCPXX"));
    /** Not callsigns: factory defaults and path aliases in the sender's place. */
    private static final Set<String> NOBODY = new HashSet<>(Arrays.asList(
            "N0CALL", "NOCALL", "MYCALL", "WIDE", "RELAY", "TRACE", "TCPIP", "TCPXX", "NOGATE", "RFONLY"));

    /** A callsign that isn't one (N0CALL ...): never gated, and can't run an iGate. */
    public static boolean isPlaceholder(String call) {
        if (call == null || call.trim().isEmpty()) return true;
        String base = call.trim().toUpperCase(Locale.US);
        int dash = base.indexOf('-');
        if (dash >= 0) base = base.substring(0, dash);
        return NOBODY.contains(base) || base.matches("(WIDE|TRACE)[1-7]");
    }

    /**
     * One AX.25 frame as the radio heard it.
     *
     * @param me        my callsign, also the APRS-IS login
     * @param keepMine  "Keep my messages off the internet" is on: messages to me stay off it too
     */
    public static Result check(byte[] ax25, String me, boolean keepMine) {
        if (isPlaceholder(me)) return hold("set your own callsign first");
        String my = me.trim().toUpperCase(Locale.US);
        Ax25 f = Ax25.parse(ax25);
        if (f == null || f.pid != 0xF0) return hold("not an APRS packet");
        return check(f.source, f.dest, f.path, f.infoLatin1(), my, keepMine, false);
    }

    private static Result check(String source, String dest, List<String> path, String info, String my,
                                boolean keepMine, boolean inner) {
        if (!isCall(source) || !isCall(dest)) return hold("damaged callsign");
        if (isPlaceholder(source)) return hold(source + " isn't a real callsign");
        for (String d : path) {
            String bare = d.endsWith("*") ? d.substring(0, d.length() - 1) : d;
            if (bare.matches("q[A-Za-z]{2}")) return hold("came from the internet");
            if (!isCall(bare)) return hold("damaged path");
            String up = bare.toUpperCase(Locale.US);
            if (up.equals("TCPIP") || up.equals("TCPXX")) return hold("came from the internet");
            if (STOP.contains(up)) return hold("its sender asked for that (" + up + ")");
        }
        // A line end would make the server read the rest as another packet: stop at the first one.
        // Many trackers end every packet with one.
        for (int i = 0; i < info.length(); i++) {
            char c = info.charAt(i);
            if (c == '\r' || c == '\n') {
                info = info.substring(0, i);
                break;
            }
        }
        if (info.isEmpty()) return hold("empty");
        if (info.charAt(0) == '}') {
            if (inner) return hold("wrapped more than once");
            return unwrap(info.substring(1), my, keepMine);
        }
        if (source.equalsIgnoreCase(my)) return hold("your own packet, repeated by a digipeater");
        if (info.charAt(0) == '?') return hold("a question to every station");
        if (keepMine && info.length() > 10 && info.charAt(0) == ':' && info.charAt(10) == ':'
                && info.substring(1, 10).trim().equalsIgnoreCase(my))
            return hold("a message to you (\"Keep my messages off the internet\" is on)");
        String line = header(source, dest, path) + ",qAO," + my + ":" + info;
        if (line.length() + 2 > MAX_LINE) return hold("too long for APRS-IS");
        return new Result(line, null);
    }

    /**
     * A third-party packet ("}SRC>DEST,PATH:info"): held back if it came from the internet, else
     * the inner packet goes on without its wrapper.
     */
    private static Result unwrap(String t, String my, boolean keepMine) {
        int colon = t.indexOf(':'), gt = t.indexOf('>');
        if (gt <= 0 || colon < gt) return hold("damaged third-party packet");
        String[] h = t.substring(gt + 1, colon).split(",", -1);
        return check(t.substring(0, gt), h[0], new ArrayList<>(Arrays.asList(h).subList(1, h.length)),
                t.substring(colon + 1), my, keepMine, true);
    }

    /** SOURCE>DEST,PATH in TNC2 form: only the last digipeater that repeated it gets the *. */
    private static String header(String source, String dest, List<String> path) {
        int last = -1;
        for (int i = 0; i < path.size(); i++) if (path.get(i).endsWith("*")) last = i;
        StringBuilder b = new StringBuilder(source).append('>').append(dest);
        for (int i = 0; i < path.size(); i++) b.append(',').append(path.get(i).replace("*", "")).append(i == last ? "*" : "");
        return b.toString();
    }

    /** What APRS-IS takes as a callsign: up to 9 letters, digits and one dash. */
    private static boolean isCall(String c) {
        return c.length() <= 9 && c.matches("[A-Za-z0-9]+(-[A-Za-z0-9]{1,2})?");
    }

}
