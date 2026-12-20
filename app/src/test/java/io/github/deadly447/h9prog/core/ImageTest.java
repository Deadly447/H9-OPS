package io.github.deadly447.h9prog.core;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.Test;

public class ImageTest {
    @Test public void imgFileRoundTrip() throws Exception {
        Image img = Image.fromImg(Golden.res("golden_edited.bin"));
        byte[] file = img.toImg("0.1");
        assertArrayEquals(img.bytes(), Image.fromImg(file).bytes());
        int at = Image.indexOf(file, Image.CHIRP_MAGIC);
        assertEquals(img.bytes().length, at);
        String json = new String(Base64.getDecoder().decode(
                java.util.Arrays.copyOfRange(file, at + Image.CHIRP_MAGIC.length, file.length)),
                StandardCharsets.UTF_8);
        assertTrue(json, json.contains("\"rclass\": \"TDH9\""));
        assertTrue(json, json.contains("\"model\": \"TD-H9\""));
    }

    @Test public void modelsFromIdent() throws Exception {
        byte[] b = Golden.res("golden_edited.bin");
        assertEquals(Image.Model.NORMAL, new Image(b.clone()).model());
        b[7] = 'H';
        assertEquals(Image.Model.HAM, new Image(b.clone()).model());
        b[7] = 'G';
        assertEquals("TDH9_GMRS", new Image(b).model().rclass);
    }

    @Test(expected = IllegalArgumentException.class) public void otherRadioRefused() throws Exception {
        byte[] b = Golden.res("golden_edited.bin");
        b[3] = '8';
        new Image(b);
    }
}
