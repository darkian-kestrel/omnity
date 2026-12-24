package android.animation;

/** Whether the system has animations removed, the one call the shared interface code makes. */
public final class ValueAnimator {
    private ValueAnimator() {}

    public static boolean areAnimatorsEnabled() {
        return true;
    }
}
