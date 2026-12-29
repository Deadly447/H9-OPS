package io.github.deadly447.h9ops.aprs;

/** What one APRS packet says. Missing numbers are NaN; missing text is null. */
public final class AprsPacket {
    public enum Type { POSITION, MIC_E, OBJECT, ITEM, STATUS, MESSAGE, WEATHER, TELEMETRY, OTHER }

    public Type type = Type.OTHER;
    /** Station the packet is about: the sender, or the object/item name. */
    public String name;
    /** Station that sent it (differs from name for objects and items). */
    public String sender;
    public String dest;
    public String path;
    public String heardVia;      // null = heard direct
    public boolean thirdParty;   // came wrapped in a } packet (relayed by an iGate)
    public String gatedBy;       // third-party: the station that put it on the air (RIDGE)
    public boolean fromInternet; // third-party from APRS-IS (TCPIP in the inner path)
    public boolean viaIs;        // H9 OPS IS: came from APRS-IS, not from the radio
    public String isGate;        // viaIs: the iGate that put it on APRS-IS from RF (qAR), or null
    /** The packet's content without third-party wrappers: copies by other routes compare equal. */
    public String content;

    /** H9 OPS IS as an iGate: what became of this packet ("passed on ...", "held back: ..."), or null. */
    public String igate;
    /** It was passed on to APRS-IS. */
    public boolean igated;

    /** Packet-log tag: "IGATED", "HELD" (the rules kept it off), "MISSED" (no connection), or null. */
    public String igateTag() {
        if (igated) return "IGATED";
        return igate == null || igate.startsWith("passing") ? null : igate.startsWith("held") ? "HELD" : "MISSED";
    }

    public double lat = Double.NaN, lon = Double.NaN;
    public int ambiguity;        // 0-4 digits blanked
    public char symTable = '/', symCode = ' ';
    public double courseDeg = Double.NaN;
    public double speedKnots = Double.NaN;
    public double altitudeM = Double.NaN;
    public String comment;
    /** A position a station sent us inside a message (PositionShare), not a beacon. */
    public boolean shared;
    /** Where the radio was listening when this arrived: its APRS receive channel, in 10 Hz units (0 = unknown). */
    public long rxFreq;
    /** "144.390", or null when unknown (no radio report: firmware older than P2). */
    public String freqText() {
        if (rxFreq <= 0) return null;
        String s = String.format(java.util.Locale.US, "%d.%05d", rxFreq / 100_000, rxFreq % 100_000);
        while (s.length() > s.indexOf('.') + 4 && s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return s;
    }
    /** Rounded shared positions: the real spot is somewhere within this many metres. */
    public double radiusM = Double.NaN;
    /** An object this phone placed (shown from what it sends: the radio doesn't hear itself). */
    public boolean mine;
    /** Our own beacon went out over the radio (with {@link #viaIs}: and to APRS-IS). */
    public boolean sentRf;

    /** How our own beacon went: "RF", "APRS-IS", "RF + APRS-IS", or null if it isn't one. */
    public String sentVia() {
        if (!mine || (!sentRf && !viaIs)) return null;
        return sentRf && viaIs ? "RF + APRS-IS" : sentRf ? "RF" : "APRS-IS";
    }

    public boolean killed;       // object/item deleted
    public String status;
    public String msgTo, msgText, msgId;
    public String miceStatus;    // Mic-E message, e.g. "En Route"
    public Weather wx;
    public String telemetry;
    /** For PARM./UNIT./EQNS./BITS.: the station they define (the message's addressee). */
    public String telemetryFor;
    public String raw;           // TNC2 text of the frame

    /** How it reached us: "direct", "via RIDGE", "internet, gated by RIDGE". */
    public String route() {
        String rf = heardVia == null ? "direct" : "via " + heardVia;
        if (viaIs) return isGate == null ? "APRS-IS" : "APRS-IS, gated by " + isGate + " (" + rf + ")";
        if (!thirdParty) return rf;
        String r = (fromInternet ? "internet, gated by " : "gated by ") + gatedBy;
        return heardVia == null ? r : r + ", " + rf;
    }

    public boolean hasPosition() {
        return !Double.isNaN(lat) && !Double.isNaN(lon);
    }

    public static final class Weather {
        public double windDir = Double.NaN, windMph = Double.NaN, gustMph = Double.NaN;
        public double tempF = Double.NaN, rain1hIn = Double.NaN, rain24hIn = Double.NaN;
        public double rainMidnightIn = Double.NaN, humidity = Double.NaN, pressureMb = Double.NaN;

        public String summary() {
            StringBuilder sb = new StringBuilder();
            if (!Double.isNaN(tempF)) sb.append(Units.tempF(tempF)).append(" ");
            if (!Double.isNaN(windMph)) {
                sb.append("wind ");
                if (!Double.isNaN(windDir)) sb.append(Format.compass(windDir)).append(' ');
                sb.append(Units.speedMph(windMph)).append(" ");
            }
            if (!Double.isNaN(gustMph)) sb.append("gust ").append(Math.round(Units.speed(gustMph))).append(" ");
            if (!Double.isNaN(humidity)) sb.append(Math.round(humidity)).append("% RH ");
            if (!Double.isNaN(pressureMb)) sb.append(String.format("%.1f mb ", pressureMb));
            if (!Double.isNaN(rain24hIn)) sb.append("rain24h ").append(Units.rainIn(rain24hIn)).append(" ");
            return sb.toString().trim();
        }
    }
}
