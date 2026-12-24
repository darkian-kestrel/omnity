package androidx.core.content

import android.content.SharedPreferences

/**
 * AndroidX's edit { } for the shared code. Inline, so the body lands in the
 * shared code at its call sites; the Editor it drives is the platform's own
 * SharedPreferences on the phone and the desktop's stand-in there.
 */
inline fun SharedPreferences.edit(commit: Boolean = false, action: SharedPreferences.Editor.() -> Unit) {
    val editor = edit()
    action(editor)
    if (commit) editor.commit() else editor.apply()
}
