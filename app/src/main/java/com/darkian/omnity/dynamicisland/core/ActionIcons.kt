// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// v1.11.5: the island's vertical action popover draws each action's icon ABOVE
// its title (title centred directly below). Notification actions carry no
// icon of their own, so the icon is chosen from Omnity's existing symbol_*
// set by the action's title/style — never an arbitrary glyph. Pure mapping,
// unit-tested; the binder resolves each kind to a drawable.
package com.darkian.omnity.dynamicisland.core

enum class ActionIconKind { OPEN, SHARE, DOWNLOAD, PLAYLIST, REPEAT, MORE, CHECK, CLOSE, GENERIC }

object ActionIcons {
    fun forTitle(title: String, style: ActionStyle): ActionIconKind {
        val t = title.trim().lowercase()
        return when {
            style == ActionStyle.POSITIVE -> ActionIconKind.CHECK
            style == ActionStyle.NEGATIVE -> ActionIconKind.CLOSE
            t.contains("share") -> ActionIconKind.SHARE
            t.contains("download") || t.contains("save") -> ActionIconKind.DOWNLOAD
            t.contains("playlist") || t.contains("queue") -> ActionIconKind.PLAYLIST
            t.contains("repeat") || t.contains("replay") -> ActionIconKind.REPEAT
            t.contains("more") || t.contains("options") || t.contains("details") -> ActionIconKind.MORE
            t.contains("open") || t.contains("view") || t.contains("show") || t.contains("play") -> ActionIconKind.OPEN
            t.isBlank() -> ActionIconKind.GENERIC
            else -> ActionIconKind.GENERIC
        }
    }
}
