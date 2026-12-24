package android.content.res;

import java.io.IOException;
import java.io.InputStream;

/** Android's asset reader, as far as the shared code uses it (the i18n tables). See Context.java. */
public class AssetManager {
    public InputStream open(String fileName) throws IOException {
        throw new IOException("stub");
    }

    public InputStream open(String fileName, int accessMode) throws IOException {
        throw new IOException("stub");
    }
}
