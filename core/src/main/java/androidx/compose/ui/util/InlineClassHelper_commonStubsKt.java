package androidx.compose.ui.util;

/**
 * Runtime implementation of the facade :shared was compiled against (the
 * AndroidX jvmstubs jars, whose {@code *_commonStubsKt} classes only throw).
 * The real classes live in {@link InlineClassHelper_jvmKt} on Android and on
 * the desktop alike, so this only forwards to them.
 */
public final class InlineClassHelper_commonStubsKt {
    public static float floatFromBits(int bits) {
        return InlineClassHelper_jvmKt.floatFromBits(bits);
    }

    public static double doubleFromBits(long bits) {
        return InlineClassHelper_jvmKt.doubleFromBits(bits);
    }

    public static int fastRoundToInt(float value) {
        return InlineClassHelper_jvmKt.fastRoundToInt(value);
    }

    public static int fastRoundToInt(double value) {
        return InlineClassHelper_jvmKt.fastRoundToInt(value);
    }
}
