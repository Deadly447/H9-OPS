package io.github.deadly447.h9ops.is;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PasscodeTest {
    @Test public void knownValues() {
        assertEquals(13023, Passcode.of("N0CALL"));          // the widely published example
        assertEquals(Passcode.of("N0CALL"), Passcode.of("n0call-9"));   // SSID and case don't matter
        assertEquals(Passcode.of("N0CALL"), Passcode.of(" N0CALL "));
    }
}
