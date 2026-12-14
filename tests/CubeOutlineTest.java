package ml.mypals.litematicafastmove.mesh;

import java.util.BitSet;
import java.util.Random;

public final class CubeOutlineTest {
    private static int key(int x, int y, int z, int axis) {
        return ((x * 17 + y) * 17 + z) * 3 + axis;
    }

    public static void main(String[] args) {
        CubeOutlineBatch batch = new CubeOutlineBatch();
        Random random = new Random(42);
        for (int trial = 0; trial < 128; trial++) {
            BitSet expected = new BitSet();
            int cubes = switch (trial) {
                case 0 -> 0;
                case 1 -> 1;
                case 2 -> 4096;
                default -> random.nextInt(4096);
            };
            for (int i = 0; i < cubes; i++) {
                int pos = trial == 2 ? i : random.nextInt(4096);
                int x = pos & 15, y = (pos >> 4) & 15, z = pos >> 8;
                batch.cube(x, y, z);
                for (int a = 0; a <= 1; a++) {
                    for (int b = 0; b <= 1; b++) {
                        expected.set(key(x, y + a, z + b, 0));
                        expected.set(key(x + a, y, z + b, 1));
                        expected.set(key(x + a, y + b, z, 2));
                    }
                }
            }
            int[] count = {0};
            batch.drain((x, y, z, dx, dy, dz, length) -> {
                count[0]++;
                if (length < 1 || length > 16 || dx + dy + dz != 1 ||
                        x + dx * length > 16 || y + dy * length > 16 || z + dz * length > 16)
                    throw new AssertionError("Invalid segment");
                for (int step = 0; step < length; step++) {
                    int k = key(x + dx * step, y + dy * step, z + dz * step, dy + 2 * dz);
                    if (!expected.get(k)) throw new AssertionError("Duplicate or unexpected edge");
                    expected.clear(k);
                }
            });
            if (!expected.isEmpty()) throw new AssertionError("Missing edge");
            if (trial <= 2 && count[0] != new int[]{0, 12, 867}[trial]) throw new AssertionError("Run count");
            batch.drain((x, y, z, dx, dy, dz, length) -> { throw new AssertionError("Stale data"); });
        }
        System.out.println("PASS: 128 sections, all unit edges matched exactly");
    }
}
