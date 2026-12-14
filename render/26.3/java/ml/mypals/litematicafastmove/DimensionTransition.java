package ml.mypals.litematicafastmove;

/** Main thread opens the window, render thread reads it at first mesh upload. */
public final class DimensionTransition {
    private DimensionTransition() {}

    private static volatile long deadline;

    public static void begin() {
        deadline = net.minecraft.util.Util.getMillis() + 30_000L;
    }

    public static void end() {
        deadline = 0;
    }

    public static long deadline() { return deadline; }

    public static boolean active(long now) {
        return now < deadline;
    }
}
