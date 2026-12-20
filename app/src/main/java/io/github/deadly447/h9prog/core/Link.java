package io.github.deadly447.h9prog.core;

import java.io.Closeable;
import java.io.IOException;

/** A byte pipe to the radio: USB serial or Bluetooth LE. */
public interface Link extends Closeable {
    void write(byte[] data) throws IOException;

    /** Up to {@code n} bytes; fewer (maybe none) if {@code timeoutMs} passes first. */
    byte[] read(int n, int timeoutMs) throws IOException;

    /** Drop anything already received. */
    void clearInput();

    /** For messages: "USB" or "Bluetooth". */
    String kind();
}
