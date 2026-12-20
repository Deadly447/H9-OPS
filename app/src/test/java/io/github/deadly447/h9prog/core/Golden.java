package io.github.deadly447.h9prog.core;

import java.io.IOException;
import java.io.InputStream;

final class Golden {
    static byte[] res(String name) throws IOException {
        try (InputStream in = Golden.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new IOException("missing test resource " + name);
            return in.readAllBytes();
        }
    }

    static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
