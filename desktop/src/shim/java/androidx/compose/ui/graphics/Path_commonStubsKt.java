package androidx.compose.ui.graphics;

/**
 * Stand-in for the facade :shared was compiled against (the AndroidX
 * jvmstubs jars, whose {@code *_commonStubsKt} classes only throw). On the
 * desktop the real {@code Path()} factory is in
 * {@link SkiaBackedPath_skikoKt}; the phone's stand-in forwards to its own.
 */
public final class Path_commonStubsKt {
    public static Path Path() {
        return SkiaBackedPath_skikoKt.Path();
    }
}
