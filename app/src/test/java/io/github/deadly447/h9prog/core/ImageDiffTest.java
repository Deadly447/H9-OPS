package io.github.deadly447.h9prog.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** What a write would change, in words, before it's written. */
public class ImageDiffTest {

    static Image base() throws Exception { return Image.fromImg(Golden.res("golden_base.bin")); }

    @Test public void sameImageHasNothingToSay() throws Exception {
        Image a = base();
        ImageDiff d = ImageDiff.of(a.copy(), a);
        assertTrue(d.text(5), d.same());
        assertTrue(d.text(5).startsWith("Nothing differs"));
    }

    @Test public void anotherModeIsRefused() throws Exception {
        Image radio = base(), want = radio.copy();
        want.bytes()[7] = 'H';                                   // a HAM-mode backup
        ImageDiff d = ImageDiff.of(want, radio);
        assertTrue(d.otherRadio);
        assertFalse(d.same());
        assertTrue(d.text(5), d.text(5).contains("Nothing was written"));
    }

    @Test public void channelsAddedChangedAndCleared() throws Exception {
        Image radio = base();
        Channel c = new Channel(5);
        c.empty = false;
        c.rxHz = 146_520_000L;
        c.txHz = 146_520_000L;
        c.name = "CALL";
        c.write(radio, true);
        Image want = radio.copy();
        Channel n = new Channel(6);
        n.empty = false;
        n.rxHz = 147_000_000L;
        n.txHz = 147_600_000L;
        n.txTone = Tone.ctcss(1000);
        n.write(want, true);
        Channel m = Channel.read(want, 5);
        m.rxHz = m.txHz = 146_550_000L;
        m.power = 0;
        m.write(want);
        ImageDiff d = ImageDiff.of(want, radio);
        assertEquals(d.channels.toString(), 2, d.channels.size());
        assertTrue(d.channels.get(0), d.channels.get(0).startsWith("Channel 5 CALL: 146.520000 → 146.550000 MHz; High → Low")
                || d.channels.get(0).contains("146.52") && d.channels.get(0).contains("High → Low"));
        assertTrue(d.channels.get(1), d.channels.get(1).startsWith("Channel 6: added, 147."));
        assertTrue(d.channels.get(1), d.channels.get(1).contains("+0.6"));

        ImageDiff back = ImageDiff.of(radio, want);
        assertTrue(back.channels.toString(), back.channels.get(1).startsWith("Channel 6: cleared"));
    }

    @Test public void settingsAreListedByName() throws Exception {
        Image radio = base(), want = radio.copy();
        RadioSettings.Setting sq = RadioSettings.find(want.model(), "settings_squelch");
        sq.setChoice(want, sq.choice(radio) == 5 ? 3 : 5);
        RadioSettings.find(want.model(), "limits.uhf_high").setMhz(want, 600.0);
        ImageDiff d = ImageDiff.of(want, radio);
        assertTrue(d.channels.isEmpty());
        assertTrue(d.settings.toString(), d.settings.stream().anyMatch(s -> s.startsWith("Squelch Level: ")));
        assertTrue(d.settings.toString(), d.settings.contains("UHF Upper Limit (MHz): 520.0 (built-in) → 600.0")
                || d.settings.stream().anyMatch(s -> s.startsWith("UHF Upper Limit (MHz): ") && s.endsWith("→ 600.0")));
        assertTrue(d.text(1), d.text(1).contains("2 settings"));
    }

    @Test public void longListsAreCut() throws Exception {
        Image radio = base(), want = radio.copy();
        for (int k = 1; k <= 12; k++) {
            Channel c = new Channel(k + 20);
            c.empty = false;
            c.rxHz = c.txHz = 446_000_000L + k * 12_500L;
            c.write(want, true);
        }
        String t = ImageDiff.of(want, radio).text(5);
        assertTrue(t, t.startsWith("12 channels:"));
        assertTrue(t, t.contains("… and 7 more"));
    }
}
