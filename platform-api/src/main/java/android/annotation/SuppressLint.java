package android.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

/** Android's lint suppression. Source retention: never seen at run time. */
@Retention(RetentionPolicy.SOURCE)
public @interface SuppressLint {
    String[] value();
}
