package com.rampey.materialtv;

import java.util.function.IntConsumer;
import java.util.function.Supplier;

/** One line of a list: what it says, what it shows on the right, and what OK (or left/right) does. */
final class Row {
    final String label;
    Supplier<String> value = () -> "";
    Runnable action = () -> { };
    IntConsumer adjust;
    boolean opens;

    Row(String label) {
        this.label = label;
    }

    Row(String label, Runnable action) {
        this(label);
        this.action = action;
    }

    Row value(Supplier<String> v) { value = v; return this; }

    /** Leads to another page: drawn with a chevron. */
    Row opens() { opens = true; return this; }

    /** Left and right change it, by -1 or +1. */
    Row adjust(IntConsumer a) { adjust = a; return this; }
}
