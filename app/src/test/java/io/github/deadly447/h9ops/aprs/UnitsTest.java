package io.github.deadly447.h9ops.aprs;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Test;

public class UnitsTest {
    @After public void reset() { Units.metric = false; Units.celsius = false; }

    @Test public void imperial() {
        assertEquals("54 mph", Units.speedMph(54));
        assertEquals("5120 ft", Units.altitude(1560.6));
        assertEquals("1.4 mi", Units.distance(2253));
        assertEquals("164 ft", Units.distance(50));
        assertEquals("28°F", Units.tempF(28));
        assertEquals("0.12\"", Units.rainIn(0.12));
        assertEquals("0.25 mi", Units.miles(0.25));
        assertEquals("About 1 mile", PositionShare.Blur.ONE_MILE.label());
    }

    @Test public void metricAndCelsius() {
        Units.metric = true;
        Units.celsius = true;
        assertEquals("87 km/h", Units.speedMph(54));
        assertEquals("1561 m", Units.altitude(1560.6));
        assertEquals("2.3 km", Units.distance(2253));
        assertEquals("50 m", Units.distance(50));
        assertEquals("-2°C", Units.tempF(28));
        assertEquals("3.0 mm", Units.rainIn(0.12));
        assertEquals("16 km", Units.miles(10));
        assertEquals("About 2 km", PositionShare.Blur.ONE_MILE.label());
        WxHistory.Sample s = new WxHistory.Sample(0).set(WxHistory.Field.TEMP, 50).set(WxHistory.Field.WIND, 10);
        assertEquals(10, s.display().get(WxHistory.Field.TEMP), 1e-9);
        assertEquals(16.09, s.display().get(WxHistory.Field.WIND), 0.01);
        assertEquals("10°C", WxHistory.Field.TEMP.format(10));
    }
}
