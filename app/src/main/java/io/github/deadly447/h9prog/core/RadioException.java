package io.github.deadly447.h9prog.core;

import java.io.IOException;

/** The radio answered wrongly or not at all. */
public class RadioException extends IOException {
    /** Nothing came back at all, so a retry won't help. */
    public final boolean silent;

    public RadioException(String msg) { this(msg, false); }

    public RadioException(String msg, boolean silent) {
        super(msg);
        this.silent = silent;
    }
}
