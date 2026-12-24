package android.content;

import android.content.res.AssetManager;
import java.io.File;

/**
 * The part of Android's Context the shared code uses, with Android's own
 * signatures. Compile-time only (see platform-api/build.gradle.kts): the
 * phone gets the real class, the desktop its stand-in in desktop/src/shim,
 * which keeps these same methods.
 */
public abstract class Context {
    public static final int MODE_PRIVATE = 0;

    public abstract SharedPreferences getSharedPreferences(String name, int mode);

    public abstract <T> T getSystemService(Class<T> type);

    public abstract File getFilesDir();

    public abstract File getCacheDir();

    public abstract AssetManager getAssets();

    public abstract Context getApplicationContext();
}
