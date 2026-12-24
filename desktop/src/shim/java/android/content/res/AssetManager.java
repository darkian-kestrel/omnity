package android.content.res;

import java.io.IOException;
import java.io.InputStream;

/**
 * Android's asset reader, for the shared code's i18n tables: on the desktop
 * the assets are classpath resources (desktop/build.gradle.kts copies
 * core's i18n/*.json in), so a name is looked up there.
 */
public class AssetManager {
    public InputStream open(String fileName) throws IOException {
        InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(fileName);
        if (in == null) {
            in = AssetManager.class.getClassLoader().getResourceAsStream(fileName);
        }
        if (in == null) {
            throw new IOException("No asset " + fileName);
        }
        return in;
    }

    public InputStream open(String fileName, int accessMode) throws IOException {
        return open(fileName);
    }
}
