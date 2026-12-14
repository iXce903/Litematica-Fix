package ml.mypals.litematicafastmove.mesh;

public final class SectionWindowTest {
    public static void main(String[] args) {
        for (int radius = 7; radius <= 69; radius++) {
            var window = new SectionWindow(-625, 10, radius);
            if (window.includes(625, 10, 3) || !window.includes(-625, 10, 0)) throw new AssertionError();
            for (int x = -72; x <= 72; x++) for (int z = -72; z <= 72; z++) {
                boolean near = window.includes(x - 625, z + 10, 0);
                boolean keep = window.includes(x - 625, z + 10, 3);
                double distance = Math.hypot(x, z);
                if (near != (distance <= radius) || keep != (distance <= radius + 3)) throw new AssertionError();
            }
        }
        System.out.println("WINDOW PASS: negative coordinates, retention and remote boundaries");
    }
}
