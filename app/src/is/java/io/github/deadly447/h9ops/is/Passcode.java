package io.github.deadly447.h9ops.is;

import java.util.Locale;

/**
 * The APRS-IS passcode for a callsign: the long-published hash every APRS-IS client uses
 * (base call without SSID, upper case). It only tells the server which station is sending;
 * it's not a secret and not a password.
 */
public final class Passcode {
    private Passcode() {}

    public static int of(String callsign) {
        String call = callsign.trim().toUpperCase(Locale.US);
        int dash = call.indexOf('-');
        if (dash >= 0) call = call.substring(0, dash);
        int hash = 0x73E2;
        for (int i = 0; i < call.length(); i += 2) {
            hash ^= call.charAt(i) << 8;
            if (i + 1 < call.length()) hash ^= call.charAt(i + 1);
        }
        return hash & 0x7FFF;
    }
}
