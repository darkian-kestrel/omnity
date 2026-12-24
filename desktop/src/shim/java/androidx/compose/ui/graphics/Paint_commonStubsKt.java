package androidx.compose.ui.graphics;

/**
 * Stand-in for the facade :shared was compiled against (the AndroidX
 * jvmstubs jars, whose {@code *_commonStubsKt} classes only throw). On the
 * desktop the real {@code Paint()} factory is in
 * {@link SkiaBackedPaint_skikoKt}; the phone's stand-in forwards to its own.
 */
public final class Paint_commonStubsKt {
    public static Paint Paint() {
        return SkiaBackedPaint_skikoKt.Paint();
    }
}
