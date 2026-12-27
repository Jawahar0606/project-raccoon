package ch.plum.re2recomp;

import java.util.Arrays;

/** The first eight entries are the original normalized center pairs in LB, RB, LT, RT order. */
final class ShoulderLayout {
    static final int COUNT = 48, MIN = 80, MAX = 150;
    private static final int SIZE_BASE = 8;
    // Preserve original shoulder entries 0..11; append 12 face/utility buttons.
    static int center(int index) { return index < 4 ? index * 2 : 12 + (index - 4) * 3; }
    static int size(int index) { return index < 4 ? SIZE_BASE + index : center(index) + 2; }
    final float[] values;

    ShoulderLayout(float[] saved) {
        values = Arrays.copyOf(saved, COUNT);
        if (saved.length < COUNT) Arrays.fill(values, saved.length, COUNT, -1f);
    }

    int percent(int index) {
        int p = Math.round(values[size(index)]);
        return p >= MIN && p <= MAX ? p : 100;
    }

    void setSize(int index, int p) {
        if (p < MIN || p > MAX) throw new IllegalArgumentException();
        values[size(index)] = p == 100 ? -1 : p;
    }

    void reset() { Arrays.fill(values, -1f); }
}
