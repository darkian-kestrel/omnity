package com.darkian.omnity.core;

/**
 * core's BuildConfig, for the shared files that read DEBUG and VERSION_NAME.
 * The fields are neither final nor constant-initialized, so the compiler
 * reads them at run time instead of folding this stub's blanks into the
 * shared code: on the phone the real (generated) BuildConfig carries the
 * build's values, on the desktop the generated one in desktop's build does.
 * Field for field the same as both.
 */
public final class BuildConfig {
    public static boolean DEBUG;
    public static String VERSION_NAME;
    public static int VERSION_CODE;
    public static String LASTFM_API_KEY;
    public static String LASTFM_API_SECRET;
    public static String DISCORD_APP_ID;

    static {
        DEBUG = false;
        VERSION_NAME = "";
        VERSION_CODE = 0;
        LASTFM_API_KEY = "";
        LASTFM_API_SECRET = "";
        DISCORD_APP_ID = "";
    }
}
