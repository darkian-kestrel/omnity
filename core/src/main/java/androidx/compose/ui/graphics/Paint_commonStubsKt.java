package androidx.compose.ui.graphics;

/**
 * Runtime implementation of the facade :shared was compiled against (the
 * AndroidX jvmstubs jars, whose {@code *_commonStubsKt} classes only throw).
 * On Android the real {@code Paint()} factory is in
 * {@link AndroidPaint_androidKt}; the desktop's stand-in forwards to its own.
 */
public final class Paint_commonStubsKt {
    public static Paint Paint() {
        return AndroidPaint_androidKt.Paint();
    }
}
