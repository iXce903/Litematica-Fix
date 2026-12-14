package ml.mypals.litematicafastmove.mesh;

/** A section has 17 x 17 possible grid lines per axis, each with 16 unit segments. */
final class CubeOutlineBatch {
    private static final int GRID = 17;
    private static final int PLANE = GRID * GRID;
    private final int[] masks = new int[3 * PLANE];
    private final int[] touched = new int[masks.length];
    private int count;

    interface Sink {
        void line(int x, int y, int z, int dx, int dy, int dz, int length);
    }

    void cube(int x, int y, int z) {
        // Coordinates cycle so the perpendicular grid is (y,z), (z,x), (x,y).
        edges(y + GRID * z, 1 << x);
        edges(PLANE + z + GRID * x, 1 << y);
        edges(2 * PLANE + x + GRID * y, 1 << z);
    }

    private void edges(int base, int bit) {
        mark(base, bit);
        mark(base + 1, bit);
        mark(base + GRID, bit);
        mark(base + GRID + 1, bit);
    }

    private void mark(int key, int bit) {
        if (masks[key] == 0) touched[count++] = key;
        masks[key] |= bit;
    }

    void drain(Sink sink) {
        for (int i = 0; i < count; i++) {
            int key = touched[i];
            int a = key % GRID, b = key % PLANE / GRID;
            int mask = masks[key];
            masks[key] = 0;
            while (mask != 0) {
                int start = Integer.numberOfTrailingZeros(mask);
                int length = Integer.numberOfTrailingZeros(~(mask >>> start));
                switch (key / PLANE) {
                    case 0 -> sink.line(start, a, b, 1, 0, 0, length);
                    case 1 -> sink.line(b, start, a, 0, 1, 0, length);
                    case 2 -> sink.line(a, b, start, 0, 0, 1, length);
                }
                mask &= -1 << (start + length);
            }
        }
        count = 0;
    }
}
