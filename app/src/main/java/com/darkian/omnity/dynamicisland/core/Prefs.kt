// Adapted from Dynamic Island for Android (https://github.com/ajitpal/dynamic-island-android),
// MIT © 2026 Ajit Kumar Pal. See THIRD_PARTY_NOTICES.md.
//
// Compatibility adaptation: upstream stores these values in its own "island"
// SharedPreferences (upstream core/Prefs.kt). Omnity keeps every setting in one
// persisted document (AppSettings, see shared/.../data/settings/AppSettings.kt), so this
// class exposes upstream's exact API — same properties, same defaults — backed by
// AppSettings.dynamicIsland instead. Nothing else about the ported runtime changes.
package com.darkian.omnity.dynamicisland.core

import android.content.Context
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.data.settings.DynamicIslandSettings
import com.darkian.omnity.dynamicisland.core.tools.ToolLayout

class Prefs(context: Context) {

    private val appContext: Context = context.applicationContext

    private val island: DynamicIslandSettings get() = AppSettings.dynamicIsland.value

    private fun update(t: (DynamicIslandSettings) -> DynamicIslandSettings) =
        AppSettings.updateDynamicIsland(t)

    private fun b(key: String): Boolean = when (key) {
        F_MESSAGES -> island.fMessages
        F_MEDIA -> island.fMedia
        F_CALLS -> island.fCalls
        F_TIMERS -> island.fTimers
        F_NAV -> island.fNav
        F_PROGRESS -> island.fProgress
        F_SYSTEM -> island.fSystem
        F_PRIVACY_DOTS -> island.fPrivacyDots
        F_ALL -> island.fAll
        F_LIVE -> island.fLive
        F_PAYMENTS -> island.fPayments
        F_RECORDING -> island.fRecording
        SHOW_IDLE -> island.showIdle
        POPUP_LARGE_TEXT -> island.popupLargeText
        PEEK -> island.peek
        TAP_PREVIEW -> island.tapPreview
        UNLOCK_ANIM -> island.unlockAnim
        CONNECTIVITY -> island.connectivity
        HAPTICS -> island.haptics
        PRIVACY_LOCK -> island.privacyLock
        HIDE_LANDSCAPE -> island.hideLandscape
        HIDE_FULLSCREEN -> island.hideFullscreen
        HIDE_FG_APP -> island.hideForegroundApp
        OUTLINE -> island.outline
        CALIBRATE -> island.calibrate
        INBOX_ENABLED -> island.inboxEnabled
        ISLAND_ON -> island.enabled
        SMART_DIGEST -> island.smartDigest
        SMART_REPLIES -> island.smartReplies
        MODULES_DEV_MODE -> island.modulesDevMode
        MODULES_AUTO -> island.modulesAuto
        else -> false
    }

    fun set(key: String, value: Boolean) = update { s ->
        when (key) {
            F_MESSAGES -> s.copy(fMessages = value)
            F_MEDIA -> s.copy(fMedia = value)
            F_CALLS -> s.copy(fCalls = value)
            F_TIMERS -> s.copy(fTimers = value)
            F_NAV -> s.copy(fNav = value)
            F_PROGRESS -> s.copy(fProgress = value)
            F_SYSTEM -> s.copy(fSystem = value)
            F_PRIVACY_DOTS -> s.copy(fPrivacyDots = value)
            F_ALL -> s.copy(fAll = value)
            F_LIVE -> s.copy(fLive = value)
            F_PAYMENTS -> s.copy(fPayments = value)
            F_RECORDING -> s.copy(fRecording = value)
            SHOW_IDLE -> s.copy(showIdle = value)
            POPUP_LARGE_TEXT -> s.copy(popupLargeText = value)
            PEEK -> s.copy(peek = value)
            TAP_PREVIEW -> s.copy(tapPreview = value)
            UNLOCK_ANIM -> s.copy(unlockAnim = value)
            CONNECTIVITY -> s.copy(connectivity = value)
            HAPTICS -> s.copy(haptics = value)
            PRIVACY_LOCK -> s.copy(privacyLock = value)
            HIDE_LANDSCAPE -> s.copy(hideLandscape = value)
            HIDE_FULLSCREEN -> s.copy(hideFullscreen = value)
            HIDE_FG_APP -> s.copy(hideForegroundApp = value)
            OUTLINE -> s.copy(outline = value)
            CALIBRATE -> s.copy(calibrate = value)
            INBOX_ENABLED -> s.copy(inboxEnabled = value)
            ISLAND_ON -> s.copy(enabled = value)
            SMART_DIGEST -> s.copy(smartDigest = value)
            SMART_REPLIES -> s.copy(smartReplies = value)
            MODULES_DEV_MODE -> s.copy(modulesDevMode = value)
            MODULES_AUTO -> s.copy(modulesAuto = value)
            else -> s
        }
    }

    fun setInt(key: String, value: Int) = update { s ->
        when (key) {
            POPUP_WIDTH -> s.copy(popupWidth = value.coerceIn(0, 2))
            OFFSET_X -> s.copy(offsetX = value)
            OFFSET_Y -> s.copy(offsetY = value)
            WIDTH_SCALE -> s.copy(widthScale = value)
            HEIGHT_SCALE -> s.copy(heightScale = value)
            ROUNDNESS -> s.copy(roundness = value)
            ISLAND_COLOR -> s.copy(islandColor = value)
            OPACITY -> s.copy(opacity = value.coerceIn(20, 100))
            HOLE_ADJUST -> s.copy(holeAdjust = value)
            ANIM_SPEED -> s.copy(animSpeed = value.coerceIn(50, 200))
            PEEK_SECONDS -> s.copy(peekSeconds = value)
            TOOLS_PER_PAGE -> s.copy(toolsPerPage = value)
            INBOX_DAYS -> s.copy(inboxDays = value.coerceIn(1, 90))
            else -> s
        }
    }

    // Features
    val fMessages get() = b(F_MESSAGES)
    val fMedia get() = b(F_MEDIA)
    val fCalls get() = b(F_CALLS)
    val fTimers get() = b(F_TIMERS)
    val fNav get() = b(F_NAV)
    val fProgress get() = b(F_PROGRESS)
    val fSystem get() = b(F_SYSTEM)
    val fPrivacyDots get() = b(F_PRIVACY_DOTS)
    val fAll get() = b(F_ALL)
    val fLive get() = b(F_LIVE)
    val fPayments get() = b(F_PAYMENTS)
    val fRecording get() = b(F_RECORDING)

    // Behaviour
    val showIdle get() = b(SHOW_IDLE)
    /** When nothing runs: hidden, just the camera hole, or the info pill (2.4). */
    val idleStyle: IdleInfo.Style get() = when {
        !showIdle -> IdleInfo.Style.HIDDEN
        island.idleStyle == IdleInfo.Style.INFO.name -> IdleInfo.Style.INFO
        else -> IdleInfo.Style.CAMERA
    }

    fun setIdleStyle(s: IdleInfo.Style) = update {
        it.copy(
            showIdle = s != IdleInfo.Style.HIDDEN,
            idleStyle = if (s == IdleInfo.Style.INFO) s.name else IdleInfo.Style.CAMERA.name,
        )
    }

    val idleLeft get() = item(island.idleLeft, IdleInfo.Item.TIME)
    val idleRight get() = item(island.idleRight, IdleInfo.Item.BATTERY)
    private fun item(raw: String, def: IdleInfo.Item) = runCatching { IdleInfo.Item.valueOf(raw) }.getOrDefault(def)
    fun setIdleItem(left: Boolean, item: IdleInfo.Item) = update {
        if (left) it.copy(idleLeft = item.name) else it.copy(idleRight = item.name)
    }

    /** Pop-up (expanded island) width: 0 narrow, 1 standard, 2 wide. */
    val popupWidth get() = island.popupWidth.coerceIn(0, 2)
    val popupLargeText get() = b(POPUP_LARGE_TEXT)
    val peek get() = b(PEEK)
    /**
     * Retired by v1.11.2's gesture model: a container tap no longer expands
     * or opens anything (swipe down expands; artwork/bars are the tap
     * targets). The persisted value is preserved for compatibility and no
     * longer drives behaviour; see docs/releases/1.11.2.md.
     */
    val tapPreview get() = b(TAP_PREVIEW)
    val unlockAnim get() = b(UNLOCK_ANIM)
    val connectivity get() = b(CONNECTIVITY)
    val haptics get() = b(HAPTICS)
    val privacyLock get() = b(PRIVACY_LOCK)
    val hideLandscape get() = b(HIDE_LANDSCAPE)
    val hideFullscreen get() = b(HIDE_FULLSCREEN)
    val hideForegroundApp get() = b(HIDE_FG_APP)

    // Geometry (dp offsets / percent scale) and timing
    val offsetX get() = island.offsetX
    val offsetY get() = island.offsetY
    val widthScale get() = island.widthScale / 100f
    val heightScale get() = island.heightScale / 100f
    /** 0 = square corners, 100 = full pill. */
    val roundness get() = island.roundness / 100f
    val islandColor get() = island.islandColor
    /** 20..100 % opacity of the island background (content stays fully visible). */
    val opacity get() = island.opacity / 100f
    val outline get() = b(OUTLINE)
    val theme get() = island.theme
    /** Fine-tune the resting island to the exact camera hole (px, can be negative). */
    val holeAdjust get() = island.holeAdjust
    val calibrate get() = b(CALIBRATE)
    /** 50..200 % animation speed. */
    val animSpeed get() = island.animSpeed / 100f

    /** v1.11.5 shared global theme (app + island); the island palette ([theme]) layers under it. */
    val globalTheme: com.darkian.omnity.data.settings.GlobalTheme
        get() = AppSettings.theme.value.globalTheme

    /** Whether the selected theme mode is dark right now (system mode follows the OS night setting). */
    val isDark: Boolean
        get() = com.darkian.omnity.data.settings.isDarkForMode(
            AppSettings.theme.value.mode,
            (appContext.resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES,
        )

    /**
     * v1.11.6: the shared design tokens for the selected global theme. The
     * island's native views derive palette, typefaces, radii and strokes
     * from these — the same values the Compose app builds its schemes from.
     */
    val designTokens: com.darkian.omnity.data.settings.DesignTokens
        get() = com.darkian.omnity.data.settings.designTokensFor(globalTheme, isDark)

    // Per-app control
    fun seenApps(): Set<String> = island.seenApps
    fun blockedApps(): Set<String> = island.blockedApps
    fun isBlocked(pkg: String) = pkg in blockedApps()
    fun markSeen(pkg: String) {
        if (pkg !in island.seenApps) update { it.copy(seenApps = it.seenApps + pkg) }
    }

    fun setBlocked(pkgs: Set<String>) = update { it.copy(blockedApps = pkgs) }

    fun resetLook() = update {
        it.copy(
            widthScale = 100, heightScale = 100, roundness = 100,
            islandColor = 0xFF000000.toInt(), theme = DynamicIslandSettings().theme,
            holeAdjust = 0, animSpeed = 100, opacity = 100, outline = false,
            offsetX = 0, offsetY = 0,
        )
    }

    val peekSeconds get() = island.peekSeconds

    // Island tools
    var tools: List<String>
        get() = ToolLayout.parse(island.tools)
        set(v) = update { it.copy(tools = ToolLayout.join(v)) }

    val toolsPerPage get() = island.toolsPerPage

    /** The master switch: false hides the island (the Inbox keeps working upstream;
     *  in Omnity it is the Settings switch, and the listener goes inert with it). */
    val islandOn get() = island.enabled

    // Notification inbox
    val inboxEnabled get() = b(INBOX_ENABLED)
    val inboxDays get() = island.inboxDays.coerceIn(1, 90)

    // Smart Inbox (optional, uses the on-device AI Engine module)
    val smartDigest get() = b(SMART_DIGEST)
    val smartReplies get() = b(SMART_REPLIES)

    // Pop-up duplicates: apps whose notifications are moved out of the shade into the island
    fun moveApps(): Set<String> = island.moveApps
    fun setMoveApps(pkgs: Set<String>) = update { it.copy(moveApps = pkgs) }

    // v1.11.4 notification replacement: the first-class global switch plus the
    // per-app exclusions. Replacement is effective only for apps picked in
    // moveApps (the explicit per-app opt-in) and never for excluded apps;
    // see NotificationReplacement for the safety rules.
    val replaceNotifications get() = island.replaceNotifications
    fun setReplaceNotifications(v: Boolean) = update { it.copy(replaceNotifications = v) }
    fun replaceExcludedApps(): Set<String> = island.replaceExcludedApps
    fun setReplaceExcludedApps(pkgs: Set<String>) = update { it.copy(replaceExcludedApps = pkgs) }

    // Modules (bookkeeping only; the external module ecosystem is not bundled — see release notes)
    fun approvedModules(): Set<String> = island.approvedModules
    fun setApprovedModules(pkgs: Set<String>) = update { it.copy(approvedModules = pkgs) }
    val modulesDevMode get() = b(MODULES_DEV_MODE)
    /** New modules from the same developer as this app are switched on and their tools added. */
    val modulesAuto get() = b(MODULES_AUTO)
    /** Modules / module tools the island has already offered once (so removing one is respected). */
    fun seenModules(): Set<String> = island.seenModules
    fun setSeenModules(v: Set<String>) = update { it.copy(seenModules = v) }
    fun seenModuleTools(): Set<String> = island.seenModuleTools
    fun setSeenModuleTools(v: Set<String>) = update { it.copy(seenModuleTools = v) }

    var note: String
        get() = island.note
        set(v) = update { it.copy(note = v) }

    /** v1.11.2: edge handle that opens the tools/apps panel. Off by default. */
    val edgePanelEnabled get() = island.edgePanelEnabled
    fun setEdgePanelEnabled(v: Boolean) = update { it.copy(edgePanelEnabled = v) }

    /** Manually chosen Standby weather city; empty means weather stays off. */
    val standbyCity get() = island.standbyCity
    fun setStandbyCity(v: String) = update { it.copy(standbyCity = v.trim()) }

    /** Screen-recording sound choice name (NONE/MIC/PHONE/BOTH); silent unless chosen. */
    val recordingAudio get() = island.recordingAudio
    fun setRecordingAudio(v: String) = update { it.copy(recordingAudio = v) }

    fun kindEnabled(k: Kind) = when (k) {
        Kind.CALL -> fCalls
        Kind.MEDIA -> fMedia
        Kind.MESSAGE -> fMessages
        Kind.TIMER -> fTimers
        Kind.NAVIGATION -> fNav
        Kind.PROGRESS -> fProgress
        Kind.SYSTEM, Kind.TOOL -> fSystem
        Kind.NOTE -> true
        Kind.GENERIC -> fAll
        Kind.LIVE -> fLive
    }

    companion object {
        const val F_MESSAGES = "f_messages"
        const val F_MEDIA = "f_media"
        const val F_CALLS = "f_calls"
        const val F_TIMERS = "f_timers"
        const val F_NAV = "f_nav"
        const val F_PROGRESS = "f_progress"
        const val F_SYSTEM = "f_system"
        const val F_PRIVACY_DOTS = "f_privacy_dots"
        const val F_ALL = "f_all"
        const val F_LIVE = "f_live"
        const val F_PAYMENTS = "f_payments"
        const val F_RECORDING = "f_recording"
        const val SHOW_IDLE = "show_idle"
        const val IDLE_STYLE = "idle_style"
        const val IDLE_LEFT = "idle_left"
        const val IDLE_RIGHT = "idle_right"
        const val POPUP_WIDTH = "popup_width"
        const val POPUP_LARGE_TEXT = "popup_large_text"
        const val PEEK = "peek"
        const val TAP_PREVIEW = "tap_preview"
        const val UNLOCK_ANIM = "unlock_anim"
        const val CONNECTIVITY = "connectivity"
        const val HAPTICS = "haptics"
        const val PRIVACY_LOCK = "privacy_lock"
        const val HIDE_LANDSCAPE = "hide_landscape"
        const val HIDE_FULLSCREEN = "hide_fullscreen"
        const val HIDE_FG_APP = "hide_fg_app"
        const val OFFSET_X = "offset_x"
        const val OFFSET_Y = "offset_y"
        const val WIDTH_SCALE = "width_scale"
        const val HEIGHT_SCALE = "height_scale"
        const val ROUNDNESS = "roundness"
        const val ISLAND_COLOR = "island_color"
        const val OPACITY = "opacity"
        const val OUTLINE = "outline"
        const val THEME = "theme"
        const val HOLE_ADJUST = "hole_adjust"
        const val CALIBRATE = "calibrate"
        const val ANIM_SPEED = "anim_speed"
        const val SEEN_APPS = "seen_apps"
        const val BLOCKED_APPS = "blocked_apps"
        const val PEEK_SECONDS = "peek_seconds"
        const val NOTE = "note"
        const val TOOLS = "tools"
        const val TOOLS_PER_PAGE = "tools_per_page"
        const val INBOX_ENABLED = "inbox_enabled"
        const val ISLAND_ON = "island_on"
        const val INBOX_DAYS = "inbox_days"
        const val SMART_DIGEST = "smart_digest"
        const val SMART_REPLIES = "smart_replies"
        const val MOVE_APPS = "move_apps"
        const val APPROVED_MODULES = "approved_modules"
        const val MODULES_DEV_MODE = "modules_dev_mode"
        const val MODULES_AUTO = "modules_auto"
        const val SEEN_MODULES = "seen_modules"
        const val SEEN_MODULE_TOOLS = "seen_module_tools"
    }
}
