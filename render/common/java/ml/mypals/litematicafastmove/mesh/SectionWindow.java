package ml.mypals.litematicafastmove.mesh;

/** Horizontal distance in build coordinates. Keep an extra three chunks to avoid boundary churn. */
record SectionWindow(int x, int z, int radius) {
    boolean includes(int sx, int sz, int margin) {
        long dx = (long) sx - x, dz = (long) sz - z;
        long r = radius + margin;
        return Math.abs(dx) <= r && Math.abs(dz) <= r && dx * dx + dz * dz <= r * r;
    }
}
