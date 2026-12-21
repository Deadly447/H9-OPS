package io.github.deadly447.h9prog.core;

/**
 * Where the programmer reports what happened on the way: handshake and block retries and their
 * reasons, the Bluetooth link's size and subscriptions, disconnects. An app sends these to its
 * developer log, so a log from someone whose write failed shows where it stopped.
 */
public interface Trace {
    void note(String text);

    Trace NONE = t -> { };
}
