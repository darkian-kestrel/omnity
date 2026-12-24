package androidx.compose.ui.graphics;

/**
 * Runtime implementation of the facade :shared was compiled against (the
 * AndroidX jvmstubs jars, whose {@code *_commonStubsKt} classes only throw).
 * On Android the real {@code Path()} factory is in
 * {@link AndroidPath_androidKt}; the desktop's stand-in forwards to its own.
 */
public final class Path_commonStubsKt {
    public static Path Path() {
        return AndroidPath_androidKt.Path();
    }
}
