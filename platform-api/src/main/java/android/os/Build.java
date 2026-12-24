package android.os;

/**
 * Android's build information, for the one version check the shared code
 * makes. SDK_INT is set in a static block, not as a constant, so the
 * compiler does not fold it to this stub's 0 into the shared code: on a
 * phone the real value must be read at run time.
 */
public final class Build {
    private Build() {}

    public static final class VERSION {
        private VERSION() {}

        public static final int SDK_INT;

        static {
            SDK_INT = 0;
        }
    }
}
