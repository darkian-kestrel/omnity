package com.darkian.omnity.ui.player

/*
 * Word-by-word karaoke motion for synced lyrics, ported from Mochy Music by realidkroo
 * (https://github.com/realidkroo/mochy-music), GPL-3.0. The head advance, letter
 * motion cells, rise/swell springs and bloom pass below are Mochy's code, adapted
 * only where Omnity's data model differs: words are LyricWord in milliseconds
 * (Mochy WordTimestamp in seconds) and a word's range in the line follows from the
 * cumulative lengths of the words joined, rather than a search of the line text.
 * Omnity's own ink-strip sweep (LyricSweep.kt) still dims the words still to come;
 * this file moves the letters themselves and adds the travelling bloom, exactly as
 * Mochy's Style 1 does over its two-copy sweep.
 */

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkian.omnity.data.lyrics.LyricWord
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// AGSL plumbing (Mochy AgslShader.kt, verbatim except package/visibility):
// shaders travel as Any so naming RuntimeShader in a signature cannot break
// class loading on API < 33, where the class does not exist.
// ---------------------------------------------------------------------------

@androidx.annotation.RequiresApi(33)
internal fun createAgslShader(source: String): Any = android.graphics.RuntimeShader(source)

@androidx.annotation.RequiresApi(33)
internal fun Any.setAgslUniform(name: String, value: Float) {
    (this as android.graphics.RuntimeShader).setFloatUniform(name, value)
}

@androidx.annotation.RequiresApi(33)
internal fun Any.setAgslUniform(name: String, first: Float, second: Float) {
    (this as android.graphics.RuntimeShader).setFloatUniform(name, first, second)
}

@androidx.annotation.RequiresApi(33)
internal fun agslRenderEffect(shader: Any, inputName: String): android.graphics.RenderEffect =
    android.graphics.RenderEffect.createRuntimeShaderEffect(shader as android.graphics.RuntimeShader, inputName)

// ---------------------------------------------------------------------------
// Mochy constants (LyricsGlowLine.kt)
// ---------------------------------------------------------------------------

/** Room around a moving letter's slot, in dp. */
internal val MotionBleed = 10.dp

/** How far a letter sits below its place while it waits to be sung. */
internal val WordWaitDrop = 3.dp

/** How far a held note (a long word) lifts, on top of rising into place. */
private val HeldLift = 2.5.dp

private const val HeldZoom = 0.075f

/** Transforms closer than this (px) are drawn as one piece. */
private const val MergeEpsilonPx = 0.1f

/** Style 1 without AGSL (API < 33): a soft light behind a held word stands in for the bloom. */
private const val FakeGlowAlpha = 0.16f

private const val BloomRadiusPx = 2.6f

private const val BloomStrength = 1.6f

private const val BloomLagChars = 1.6f

private const val BloomSpanChars = 3.5f

/** Below this the bloom is invisible, so the shader is skipped entirely (no offscreen pass). */
private const val BloomCutoff = 0.01f

private const val RiseCompleteAt = 0.85f

private const val LetterRiseShare = 0.55f

private const val LetterRiseLeadChars = 0.5f

private const val LetterRiseSpanChars = 2.5f

private const val LetterSwellLeadChars = 0.35f

private const val LetterSwellSpanChars = 1.4f

private const val SwellAttackFraction = 0.2f

private const val SwellReleaseFraction = 0.12f

private const val RiseFollowSec = 0.08f

private const val SwellFollowSec = 0.2f

/** Gaps up to this count as "the next word starts as this one ends". */
private const val NoGapSec = 0.03

private const val FastSecPerChar = 0.1f

private const val SlowSecPerChar = 0.34f

/** A kanji, kana or hangul block is a whole syllable, about three latin letters' worth. */
private const val SyllableGlyphWeight = 3

private const val GlowAttackFraction = 0.35f

private const val GlowReleaseFraction = 0.3f

/** Time weight of a space between words that run together, so the sweep glides across it. */
private const val SpaceTimeWeight = 0.4f

/** A latin letter's width in em, the room the bloom and the soft edge are measured in. */
private const val LatinLetterEm = 0.55f


private const val BloomAgsl = """
uniform shader content;
uniform float2 layerSize;
uniform float headX;
uniform float lineTop;
uniform float lineBottom;
uniform float lineStart;
uniform float prevTop;
uniform float prevBottom;
uniform float prevEnd;
uniform float hasPrev;
uniform float flowDir;
uniform float bloom;
uniform float bloomR;
uniform float bloomLag;
uniform float bloomSpan;
uniform float highQuality;

// outside the content eval returns stretched edge pixels, so samples out there are transparent insted
half4 sampleIn(float2 p) {
    if (p.x < 0.0 || p.y < 0.0 || p.x > layerSize.x || p.y > layerSize.y) return half4(0.0);
    return content.eval(p);
}

half4 main(float2 coord) {
    half4 c = sampleIn(coord);

    float onCur  = (coord.y < lineTop || coord.y > lineBottom) ? 0.0 : 1.0;
    float onPrev = (hasPrev < 0.5 || coord.y < prevTop || coord.y > prevBottom) ? 0.0 : 1.0;
    float onLine = max(onCur, onPrev);
    if (onLine <= 0.0) return c;

    // distance from the head along the reading flow, wrapping onto the previous line and flipped on right to left lines
    float dxCur  = (coord.x - headX) * flowDir;
    float dxPrev = -((prevEnd - coord.x) + (headX - lineStart)) * flowDir;
    float dx = onPrev > 0.5 ? dxPrev : dxCur;

    float bdx = dx + bloomLag;
    float ba = min(1.0, abs(bdx) / max(bloomSpan, 1.0));
    float bw = 1.0 - ba;
    float bbell = bw * bw * (3.0 - 2.0 * bw);
    if (bbell <= 0.0) return c;

    half4 b = sampleIn(coord + float2(bloomR, bloomR))
            + sampleIn(coord + float2(bloomR, -bloomR))
            + sampleIn(coord + float2(-bloomR, bloomR))
            + sampleIn(coord + float2(-bloomR, -bloomR));
    half weight = 0.25;
    if (highQuality > 0.5) {
        b += sampleIn(coord + float2(bloomR, 0.0))
           + sampleIn(coord - float2(bloomR, 0.0))
           + sampleIn(coord + float2(0.0, bloomR))
           + sampleIn(coord - float2(0.0, bloomR));
        weight = 0.125;
    }
    return c + b * (bloom * bbell * weight);
}
"""



private fun smoothstep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}



// the text's own size in px, so a smaller line is measured as itself
private fun Density.fontPx(layout: TextLayoutResult): Float =
    layout.layoutInput.style.fontSize.takeIf { it.isSp }?.toPx() ?: 32.sp.toPx()

// keep an offset to the lines the layout shows, a maxlines 1 layout still wraps onto a hidden line and asking it crashed
internal fun TextLayoutResult.shownLineFor(offset: Int): Int = getLineForOffset(offset).coerceAtMost(lineCount - 1)

internal fun TextLayoutResult.isRtlLine(line: Int): Boolean =
    getParagraphDirection(getLineStart(line)) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl

// the head's x on screen. an rtl line starts at its right edge, so a finished one ends at its left
internal fun TextLayoutResult.sweepHeadX(h: Float, headOffset: Int, headLine: Int, len: Int, rtl: Boolean): Float {
    if (headOffset >= len) return if (rtl) getLineLeft(headLine) else getLineRight(headLine)
    val x0 = getHorizontalPosition(headOffset, true)
    val x1 = getHorizontalPosition((headOffset + 1).coerceAtMost(len), true)
    val forward = if (rtl) x1 <= x0 else x1 >= x0
    return if (forward) x0 + (x1 - x0) * (h - headOffset) else x0
}

// where reading starts and stops on a line, on screen
internal fun TextLayoutResult.lineStartX(line: Int, rtl: Boolean): Float = if (rtl) getLineRight(line) else getLineLeft(line)
internal fun TextLayoutResult.lineEndX(line: Int, rtl: Boolean): Float = if (rtl) getLineLeft(line) else getLineRight(line)



// compiled once for every line: each line sets all its uniforms right before it builds its effect
internal val sharedBloomShader: Any? by lazy {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) createAgslShader(BloomAgsl) else null
}



/** Style 1: the bloom pass. Skipped (no render effect at all) whenever nothing is glowing. */
@Suppress("NewApi")
@Composable
internal fun rememberBloomModifier(
    layoutHolder: Array<TextLayoutResult?>,
    head: KaraokeHead,
    textLength: Int,
    amplitudeProvider: () -> Float,
    highBloom: Boolean,
    bleed: androidx.compose.ui.unit.Dp = MotionBleed,
    pixelScale: Float = 1f,
    fallbackCharWidthPx: Float = 16f,
): Modifier {
    val shader = sharedBloomShader
    if (shader == null) return Modifier

    val cache = remember(highBloom, pixelScale) { WaveEffectCache() }

    return Modifier.graphicsLayer {
        val layout = layoutHolder[0]
        val amp = amplitudeProvider().coerceIn(0f, 1f)
        val glow = head.glow.floatValue
        val bloom = BloomStrength * glow * amp
        if (layout == null || textLength == 0 || bloom <= BloomCutoff) {
            renderEffect = null
            return@graphicsLayer
        }

        val h = head.offset.floatValue
        val headOffset = h.toInt().coerceIn(0, textLength)
        val headLine = layout.shownLineFor(headOffset.coerceAtMost(textLength - 1))
        val rtl = layout.isRtlLine(headLine)
        val headX = layout.sweepHeadX(h, headOffset, headLine, textLength, rtl)
        val lineStart = layout.getLineStart(headLine)
        val lineEnd = layout.getLineEnd(headLine, visibleEnd = true)
        // capped at a latin letter: a line of kanji averages a whole em a character, and its glow trailed twice as far as on latin
        val charWidth = if (lineEnd > lineStart) {
            ((layout.getLineRight(headLine) - layout.getLineLeft(headLine)) / (lineEnd - lineStart))
                .coerceAtMost(fontPx(layout) * LatinLetterEm)
        } else {
            fallbackCharWidthPx
        }

        // The layer is [bleed] bigger than the text on every side; the text starts at o.
        val o = bleed.roundToPx().toFloat()
        shader.setAgslUniform("layerSize", size.width, size.height)
        shader.setAgslUniform("headX", headX + o)
        shader.setAgslUniform("lineTop", layout.getLineTop(headLine) + o)
        shader.setAgslUniform("lineBottom", layout.getLineBottom(headLine) + o)
        shader.setAgslUniform("lineStart", layout.lineStartX(headLine, rtl) + o)
        shader.setAgslUniform("flowDir", if (rtl) -1f else 1f)
        shader.setAgslUniform("bloom", bloom)
        shader.setAgslUniform("bloomR", BloomRadiusPx * pixelScale)
        shader.setAgslUniform("bloomLag", charWidth * BloomLagChars)
        shader.setAgslUniform("bloomSpan", charWidth * BloomSpanChars)
        shader.setAgslUniform("highQuality", if (highBloom) 1f else 0f)
        if (headLine > 0) {
            shader.setAgslUniform("hasPrev", 1f)
            shader.setAgslUniform("prevTop", layout.getLineTop(headLine - 1) + o)
            shader.setAgslUniform("prevBottom", layout.getLineBottom(headLine - 1) + o)
            shader.setAgslUniform("prevEnd", layout.lineEndX(headLine - 1, rtl) + o)
        } else {
            shader.setAgslUniform("hasPrev", 0f)
            shader.setAgslUniform("prevTop", 0f)
            shader.setAgslUniform("prevBottom", 0f)
            shader.setAgslUniform("prevEnd", 0f)
        }

        renderEffect = cache.effectFor(shader, headX, amp, glow, headLine, size.width, size.height)
    }
}



private const val WaveCutoff = 0.02f

private const val WaveHeadStepPx = 0.5f
private const val WaveAmpStep = 0.02f

private class WaveEffectCache {
    private var lastHead = Int.MIN_VALUE
    private var lastAmp = Int.MIN_VALUE
    private var lastGlow = Int.MIN_VALUE
    private var lastLine = Int.MIN_VALUE
    private var lastWidth = Int.MIN_VALUE
    private var lastHeight = Int.MIN_VALUE
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    @Suppress("NewApi")
    fun effectFor(
        shader: Any,
        headX: Float,
        amplitude: Float,
        glow: Float,
        // render effects are snapshots so the line index is part of the key, or a stale effect kept painting the old line's band
        headLine: Int,
        width: Float,
        height: Float,
    ): androidx.compose.ui.graphics.RenderEffect? {
        val h = (headX / WaveHeadStepPx).roundToInt()
        val a = (amplitude / WaveAmpStep).roundToInt()
        val g = (glow / WaveAmpStep).roundToInt()
        val w = width.roundToInt()
        val ht = height.roundToInt()
        val cached = effect
        if (cached != null && h == lastHead && a == lastAmp && g == lastGlow && headLine == lastLine &&
            w == lastWidth && ht == lastHeight
        ) return cached
        lastWidth = w
        lastHeight = ht
        lastHead = h
        lastAmp = a
        lastGlow = g
        lastLine = headLine
        return agslRenderEffect(shader, "content")
            .asComposeRenderEffect()
            .also { effect = it }
    }
}



@androidx.compose.runtime.Stable
internal class KaraokeHead(
    /** Visual words of the line - [wordStarts] inclusive, [wordEnds] exclusive, as text offsets. */
    val wordStarts: IntArray = IntArray(0),
    val wordEnds: IntArray = IntArray(0),
    /** The letters each word is moved as - see [motionCells]. */
    val cells: MotionCells = MotionCells.Empty,
) {

    val offset = mutableFloatStateOf(0f)

    val glow = mutableFloatStateOf(0f)

    val wordCount: Int get() = wordStarts.size

    val cellCount: Int get() = cells.starts.size

    /** Per letter cell, Style 1: 0 = waiting below its place, 1 = risen into place. */
    val rise = FloatArray(cells.starts.size)
    val riseVelocity = FloatArray(cells.starts.size)

    /** Per letter cell, Style 1: how swollen it is with a held note (0..1). */
    val swell = FloatArray(cells.starts.size)
    val swellVelocity = FloatArray(cells.starts.size)

    /** Bumped whenever [rise]/[swell] change, so the draw that reads them is invalidated. */
    val motionTick = androidx.compose.runtime.mutableIntStateOf(0)
}

// the pieces a line moves in, letters or whoel words where letters can't be pulled apart, right to left text keeps per word boxes
internal class MotionCells(
    val starts: IntArray,
    val ends: IntArray,
    val word: IntArray,
    val tiled: Boolean,
) {
    companion object {
        val Empty = MotionCells(IntArray(0), IntArray(0), IntArray(0), tiled = false)
    }
}

internal fun motionCells(text: String, wordStarts: IntArray, wordEnds: IntArray): MotionCells {
    val ltr = text.none {
        val dir = Character.getDirectionality(it)
        dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }
    val graphemes = if (ltr) {
        java.text.BreakIterator.getCharacterInstance().also { it.setText(text) }
    } else {
        null
    }
    val starts = ArrayList<Int>(text.length)
    val ends = ArrayList<Int>(text.length)
    val owner = ArrayList<Int>(text.length)
    for (w in wordStarts.indices) {
        val ws = wordStarts[w]
        val we = wordEnds[w]
        if (graphemes == null || !splitsIntoLetters(text, ws, we)) {
            starts += ws
            ends += we
            owner += w
            continue
        }
        var s = ws
        while (s < we) {
            var e = graphemes.following(s)
            if (e == java.text.BreakIterator.DONE || e > we) e = we
            starts += s
            ends += e
            owner += w
            s = e
        }
    }
    return MotionCells(starts.toIntArray(), ends.toIntArray(), owner.toIntArray(), tiled = ltr)
}

// scripts whose letters are separate shapes, joined scripts like arabic would tear mid stroke so their words move whole
internal fun splitsIntoLetters(text: String, start: Int, end: Int): Boolean {
    var i = start
    while (i < end) {
        val cp = text.codePointAt(i)
        when (Character.UnicodeScript.of(cp)) {
            Character.UnicodeScript.LATIN,
            Character.UnicodeScript.GREEK,
            Character.UnicodeScript.CYRILLIC,
            Character.UnicodeScript.ARMENIAN,
            Character.UnicodeScript.GEORGIAN,
            Character.UnicodeScript.HANGUL,
            Character.UnicodeScript.COMMON,
            Character.UnicodeScript.INHERITED -> Unit
            else -> return false
        }
        i += Character.charCount(cp)
    }
    return true
}



// the words a line is drawn as for per word motion, each chinese or japanese character counts as its own word
internal fun visualWords(text: String): Pair<IntArray, IntArray> {
    val starts = ArrayList<Int>()
    val ends = ArrayList<Int>()
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val width = Character.charCount(cp)
        when {
            Character.isWhitespace(cp) -> i += width
            isSingleGlyphWord(cp) -> {
                starts += i
                ends += i + width
                i += width
            }
            else -> {
                val start = i
                while (i < text.length) {
                    val c = text.codePointAt(i)
                    if (Character.isWhitespace(c) || isSingleGlyphWord(c)) break
                    i += Character.charCount(c)
                }
                starts += start
                ends += i
            }
        }
    }
    return starts.toIntArray() to ends.toIntArray()
}

private fun isSingleGlyphWord(codePoint: Int): Boolean = when (Character.UnicodeScript.of(codePoint)) {
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA -> true
    else -> false
}

/** One critically damped spring step toward [target] - exact, so any frame time is stable. */
private fun dampedStep(
    values: FloatArray,
    velocities: FloatArray,
    index: Int,
    target: Float,
    followSec: Float,
    dt: Float,
): Boolean {
    val omega = 1f / followSec
    val y = values[index] - target
    val v = velocities[index]
    if (kotlin.math.abs(y) < 0.0005f && kotlin.math.abs(v) < 0.005f) {
        if (values[index] == target && v == 0f) return false
        values[index] = target
        velocities[index] = 0f
        return true
    }
    val e = kotlin.math.exp(-omega * dt)
    val tmp = (v + omega * y) * dt
    values[index] = target + (y + tmp) * e
    velocities[index] = (v - omega * tmp) * e
    return true
}



internal class TimedRange(
    val start: Int,
    val end: Int,
    val startTime: Double,
    val endTime: Double,
    /** letters' worth of singing: a syllable glyph counts as [SyllableGlyphWeight], so one kanji sung at a normal pace isn't a held note */
    val sungLength: Int,
)

internal fun sungLength(text: String, start: Int = 0, end: Int = text.length): Int {
    var n = 0
    var i = start
    while (i < end) {
        val cp = text.codePointAt(i)
        n += if (isSyllableGlyph(cp)) SyllableGlyphWeight else 1
        i += Character.charCount(cp)
    }
    return n.coerceAtLeast(1)
}

private fun isSyllableGlyph(codePoint: Int): Boolean = when (Character.UnicodeScript.of(codePoint)) {
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.HANGUL -> true
    else -> false
}



// each timed word's place in the line: in Omnity the line's text is the words joined,
// so a word's range is the running total of the lengths before it. A word's end is
// held to the next word's start, since sources time a word's sound and its tail can
// overlap the next (the same cap LyricSweep applies).
internal fun karaokeTimedRanges(
    text: String,
    words: List<LyricWord>,
): List<TimedRange> {
    val out = ArrayList<TimedRange>(words.size)
    var start = 0
    words.forEachIndexed { i, word ->
        val end = (start + word.text.length).coerceAtMost(text.length)
        if (end > start) {
            val nextStart = words.getOrNull(i + 1)?.startMs
            val endMs = if (nextStart != null && nextStart > word.startMs) minOf(word.endMs, nextStart) else word.endMs
            out += TimedRange(
                start, end,
                word.startMs / 1000.0,
                maxOf(endMs, word.startMs + 1) / 1000.0,
                sungLength(text, start, end),
            )
        }
        start = end
    }
    return out
}

// a fresh sweep for one line, with the words and letters it moves as
internal fun karaokeHeadFor(text: String): KaraokeHead {
    val (starts, ends) = visualWords(text)
    return KaraokeHead(starts, ends, motionCells(text, starts, ends))
}



// moves the sweep and every letter's rise and swell on to positionSec, true while the sweep or a letter still moved
internal fun KaraokeHead.advance(
    timed: List<TimedRange>,
    positionSec: Double,
    dt: Float,
    wordMotion: Boolean,
): Boolean {
    var next = 0f
    var nextGlow = 0f
    var nextSwell = 0f
    for (index in timed.indices) {
        val word = timed[index]
        if (positionSec < word.startTime) break

        if (positionSec >= word.endTime) {
            next = word.end.toFloat()

            val following = timed.getOrNull(index + 1) ?: continue
            val gap = following.startTime - word.endTime
            if (gap > 0.0 && positionSec < following.startTime) {
                val through = ((positionSec - word.endTime) / gap).coerceIn(0.0, 1.0)
                next = word.end +
                    (following.start - word.end) * smoothstep(through.toFloat())
            }
            continue
        }

        val span = word.endTime - word.startTime
        if (span <= 0.0) break
        val within = ((positionSec - word.startTime) / span).coerceIn(0.0, 1.0)
        val length = (word.end - word.start).coerceAtLeast(1)

        // when the next word starts the instant this one ends, the space gets a small share of this word's time so the sweep glides across
        val following = timed.getOrNull(index + 1)
        val tail = if (
            wordMotion && following != null &&
            following.startTime - word.endTime <= NoGapSec &&
            following.start > word.end
        ) {
            following.start - word.end
        } else {
            0
        }
        next = if (tail > 0) {
            val letters = length.toFloat()
            val letterShare = letters / (letters + tail * SpaceTimeWeight)
            val w = within.toFloat()
            if (w <= letterShare) {
                word.start + letters * (w / letterShare)
            } else {
                word.end + tail * ((w - letterShare) / (1f - letterShare))
            }
        } else {
            word.start + (length * within).toFloat()
        }

        val secPerChar = (span / word.sungLength).toFloat()
        val hold = smoothstep(
            (secPerChar - FastSecPerChar) / (SlowSecPerChar - FastSecPerChar)
        )
        val w = within.toFloat()
        nextGlow = hold *
            smoothstep(w / GlowAttackFraction) *
            smoothstep((1f - w) / GlowReleaseFraction)
        // the swell has its own squarer envelope so it's still there when the sweep reaches the last letter
        nextSwell = hold *
            smoothstep(w / SwellAttackFraction) *
            smoothstep((1f - w) / SwellReleaseFraction)
        break
    }

    var moved = false
    if (next != offset.floatValue) {
        offset.floatValue = next
        moved = true
    }

    val glowNow = glow.floatValue
    val glowNext =
        if (nextGlow >= glowNow) nextGlow else glowNow + (nextGlow - glowNow) * 0.12f
    if (glowNext != glowNow) glow.floatValue = glowNext

    if (wordMotion && cellCount > 0) {
        var changed = false
        for (c in 0 until cellCount) {
            val w = cells.word[c]
            val wordStart = wordStarts[w]
            val wordEnd = wordEnds[w]
            val letterStart = cells.starts[c]

            // The word lifts as a whole as the sweep goes through it...
            val through = (next - wordStart) / (wordEnd - wordStart).coerceAtLeast(1)
            val wordRise = smoothstep(through / RiseCompleteAt)
            // each letter lifts further as the sweep reaches it, and once the word is over every letter is up so the line's last word isn't left half risen
            val letterRise = if (next >= wordEnd) {
                1f
            } else {
                smoothstep((next - letterStart + LetterRiseLeadChars) / LetterRiseSpanChars)
            }
            val riseTarget = wordRise + (letterRise - wordRise) * LetterRiseShare

            // a held note swells the word the sweep is in letter by letter, then the whole word settles together
            val swellTarget = if (next >= wordStart && next <= wordEnd) {
                nextSwell *
                    smoothstep((next - letterStart + LetterSwellLeadChars) / LetterSwellSpanChars)
            } else {
                0f
            }
            changed = dampedStep(rise, riseVelocity, c, riseTarget, RiseFollowSec, dt) or changed
            changed = dampedStep(swell, swellVelocity, c, swellTarget, SwellFollowSec, dt) or changed
        }
        if (changed) {
            motionTick.intValue++
            moved = true
        }
    }
    return moved
}



@Composable
internal fun rememberKaraokeHead(
    text: String,
    words: List<LyricWord>,
    positionProvider: () -> Long,
): KaraokeHead {
    val timed = remember(text, words) { karaokeTimedRanges(text, words) }
    val head = remember(text, words) { karaokeHeadFor(text) }

    LaunchedEffect(text, timed, positionProvider) {
        val firstStart = timed.firstOrNull()?.startTime
        val lastEnd = timed.lastOrNull()?.endTime
        var lastFrameNanos = -1L
        var lastPosSec = Double.NaN
        while (true) {
            var moved = false
            var posSec = 0.0
            withFrameNanos { frameNanos ->
                val dt = if (lastFrameNanos < 0L) 0.016f else ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.064f)
                // the provider is Omnity's lyric clock, which already holds still while paused
                posSec = positionProvider() / 1000.0
                moved = head.advance(timed, posSec, dt, wordMotion = true)
                lastFrameNanos = frameNanos
            }
            val paused = posSec == lastPosSec
            lastPosSec = posSec
            // rest lines off-window or while paused instead of waking every visible line's loop
            if (!moved && (firstStart == null || lastEnd == null || paused || posSec < firstStart - 0.35 || posSec > lastEnd + 1.5)) {
                val waitMs = if (!paused && firstStart != null && posSec < firstStart - 0.35) {
                    ((firstStart - 0.3 - posSec) * 1000.0).toLong().coerceIn(32L, 180L)
                } else {
                    180L
                }
                lastFrameNanos = -1L
                kotlinx.coroutines.delay(waitMs)
            }
        }
    }

    return head
}

// where each letter cell sits in one text layout plus per frame scratch space, rebuilt only when the layout changes
private class MotionLayout(
    val count: Int,
    val tiled: Boolean,
    val cell: IntArray,
    val word: IntArray,
    val line: IntArray,
    /** The letter's own advance - what it's centred on and spread by when its word swells. */
    val coreLeft: FloatArray,
    val coreRight: FloatArray,
    /** The slot it's clipped to before it moves. */
    val clipLeft: FloatArray,
    val clipTop: FloatArray,
    val clipRight: FloatArray,
    val clipBottom: FloatArray,
    val baseline: FloatArray,
) {
    val dx = FloatArray(count)
    val dy = FloatArray(count)
    val scale = FloatArray(count)
}

private class MotionLayoutCache {
    private var forLayout: TextLayoutResult? = null
    private var cached: MotionLayout? = null

    fun layoutFor(layout: TextLayoutResult, head: KaraokeHead, edgePadPx: Float): MotionLayout {
        val current = cached
        if (current != null && layout === forLayout) return current
        forLayout = layout
        return buildMotionLayout(layout, head, edgePadPx).also { cached = it }
    }
}



/** Side room for glyph overhang in untiled (per-word) slots, only where the neighbour is a space. */
private const val WordBoxPadPx = 3f

private fun buildMotionLayout(
    layout: TextLayoutResult,
    head: KaraokeHead,
    edgePadPx: Float,
): MotionLayout {
    val text = layout.layoutInput.text.text
    val tiled = head.cells.tiled
    // only a whole word that wraps becomes more than one piece, at most one extra per line break
    val capacity = head.cellCount + layout.lineCount
    val cells = IntArray(capacity)
    val lines = IntArray(capacity)
    val segStarts = IntArray(capacity)
    val segEnds = IntArray(capacity)
    val lefts = FloatArray(capacity)
    val rights = FloatArray(capacity)
    var n = 0
    if (text.isNotEmpty() && layout.lineCount > 0) {
        // adapted: Omnity's compose-ui-text has no fillBoundingBoxes, so each letter's ink box
        // comes from its path bounds (as LyricSweep does), once per layout and cached
        for (c in 0 until head.cellCount) {
            val start = head.cells.starts[c].coerceIn(0, text.length)
            val end = head.cells.ends[c].coerceIn(start, text.length)
            if (end <= start) continue
            for (line in layout.shownLineFor(start)..layout.shownLineFor(end - 1)) {
                val segStart = maxOf(start, layout.getLineStart(line))
                val segEnd = minOf(end, layout.getLineEnd(line))
                if (segEnd <= segStart) continue
                val bounds = layout.getPathForRange(segStart, segEnd).getBounds()
                var left = bounds.left
                var right = bounds.right
                // a segment of only spaces has no ink; its bounds still span the space, which
                // is where a space glyph would sit, so it keeps its slot
                if (text.subSequence(segStart, segEnd).all { it.isWhitespace() }) { left = bounds.left; right = bounds.right }
                if (left > right || n >= capacity) continue
                cells[n] = c
                lines[n] = line
                segStarts[n] = segStart
                segEnds[n] = segEnd
                lefts[n] = left
                rights[n] = right
                n++
            }
        }
    }

    val lastLine = layout.lineCount - 1
    val clipLeft = FloatArray(n)
    val clipRight = FloatArray(n)
    val clipTop = FloatArray(n)
    val clipBottom = FloatArray(n)
    val baseline = FloatArray(n)
    for (k in 0 until n) {
        val line = lines[k]
        // exact line boundaries between lines so a moving letter never carries a sliver of the line next to it
        clipTop[k] = layout.getLineTop(line) - if (line == 0) edgePadPx else 0f
        clipBottom[k] = layout.getLineBottom(line) + if (line == lastLine) edgePadPx else 0f
        baseline[k] = layout.getLineBaseline(line)
    }

    if (tiled) {
        // slots cover each line edge to edge with no gaps, so whatever ink a glyph has lands in exactly one slot
        var a = 0
        while (a < n) {
            var b = a
            while (b + 1 < n && lines[b + 1] == lines[a]) b++
            val line = lines[a]
            clipLeft[a] = minOf(lefts[a], layout.getLineLeft(line)) - edgePadPx
            clipRight[b] = maxOf(rights[b], layout.getLineRight(line)) + edgePadPx
            for (k in a until b) {
                val meet = (rights[k] + lefts[k + 1]) / 2f
                clipRight[k] = meet
                clipLeft[k + 1] = meet
            }
            a = b + 1
        }
    } else {
        for (k in 0 until n) {
            val segStart = segStarts[k]
            val segEnd = segEnds[k]
            val padLeft = if (segStart == 0 || text[segStart - 1].isWhitespace()) WordBoxPadPx else 0f
            val padRight = if (segEnd >= text.length || text[segEnd].isWhitespace()) WordBoxPadPx else 0f
            clipLeft[k] = lefts[k] - padLeft
            clipRight[k] = rights[k] + padRight
        }
    }

    return MotionLayout(
        count = n,
        tiled = tiled,
        cell = cells.copyOf(n),
        word = IntArray(n) { head.cells.word[cells[it]] },
        line = lines.copyOf(n),
        coreLeft = lefts.copyOf(n),
        coreRight = rights.copyOf(n),
        clipLeft = clipLeft,
        clipTop = clipTop,
        clipRight = clipRight,
        clipBottom = clipBottom,
        baseline = baseline,
    )
}



/** A swell this small is drawn as none, so a settled word goes back to a single plain draw. */
private fun settledSwell(swell: Float): Float = if (swell < 0.002f) 0f else swell

// style 1 draws the line a letter at a time, each clipped to its own slot then moved, with same transform letters batched into one draw
@Composable
internal fun rememberWordMotionModifier(
    layoutHolder: Array<TextLayoutResult?>,
    head: KaraokeHead,
    riseAmplitudeProvider: () -> Float,
    fakeGlowProvider: () -> Float,
    motionScale: Float = 1f,
    bleed: androidx.compose.ui.unit.Dp = MotionBleed,
): Modifier {
    val cache = remember(head) { MotionLayoutCache() }
    val textLayer = rememberGraphicsLayer()
    return Modifier.drawWithContent {
        // Subscribes this draw to the per-letter springs.
        @Suppress("UNUSED_VARIABLE") val tick = head.motionTick.intValue
        val layout = layoutHolder[0]
        if (layout == null || head.cellCount == 0) {
            drawContent()
            return@drawWithContent
        }
        val m = cache.layoutFor(layout, head, bleed.toPx())
        val n = m.count
        if (n == 0) {
            drawContent()
            return@drawWithContent
        }

        val drop = WordWaitDrop.toPx() * motionScale * riseAmplitudeProvider().coerceIn(0f, 1f)
        val lift = HeldLift.toPx() * motionScale
        val glow = fakeGlowProvider().coerceIn(0f, 1f)

        // Work out every letter's transform, one word-on-a-line at a time.
        var uniform = true
        var i = 0
        while (i < n) {
            var j = i
            while (j + 1 < n && m.word[j + 1] == m.word[i] && m.line[j + 1] == m.line[i]) j++

            var swellSum = 0f
            for (k in i..j) swellSum += settledSwell(head.swell[m.cell[k]])
            val meanSwell = swellSum / (j - i + 1)
            val pivot = (m.coreLeft[i] + m.coreRight[j]) / 2f
            for (k in i..j) {
                val swell = settledSwell(head.swell[m.cell[k]])
                val dy = drop * (1f - head.rise[m.cell[k]]) - lift * swell
                m.dy[k] = if (kotlin.math.abs(dy) < 0.05f) 0f else dy
                m.dx[k] = ((m.coreLeft[k] + m.coreRight[k]) / 2f - pivot) * HeldZoom * meanSwell
                m.scale[k] = 1f + HeldZoom * swell
                if (m.scale[k] != 1f || kotlin.math.abs(m.dy[k] - m.dy[0]) > MergeEpsilonPx) {
                    uniform = false
                }
            }

            // Without AGSL there's no bloom: a soft light behind the held word stands in for it.
            if (glow > 0f && meanSwell > 0.01f) {
                val width = m.coreRight[j] - m.coreLeft[i]
                val height = m.clipBottom[i] - m.clipTop[i]
                val centreY = (m.clipTop[i] + m.clipBottom[i]) / 2f + (m.dy[i] + m.dy[j]) / 2f
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = FakeGlowAlpha * meanSwell * glow), Color.Transparent),
                        center = Offset(pivot, centreY),
                        radius = maxOf(width, height) * 0.75f,
                    ),
                    topLeft = Offset(pivot - width * 0.75f, centreY - height * 0.6f),
                    size = Size(width * 1.5f, height * 1.2f),
                )
            }
            i = j + 1
        }

        // Nothing out of step (the line hasn't started, or everything's up): one draw.
        if (uniform) {
            val dy = m.dy[0]
            if (dy == 0f) {
                drawContent()
            } else {
                withTransform({ translate(0f, dy) }) { this@drawWithContent.drawContent() }
            }
            return@drawWithContent
        }

        // record the line's dim and lit text once, then draw slices of that layer for each moving letter
        textLayer.record {
            this@drawWithContent.drawContent()
        }

        var k = 0
        while (k < n) {
            // Neighbouring slots that move together are one slot (tiled slots meet edge to edge).
            if (m.tiled && m.scale[k] == 1f && m.dx[k] == 0f) {
                var e = k
                while (e + 1 < n && m.line[e + 1] == m.line[k] && m.scale[e + 1] == 1f &&
                    m.dx[e + 1] == 0f && kotlin.math.abs(m.dy[e + 1] - m.dy[k]) <= MergeEpsilonPx
                ) e++
                withTransform({ translate(0f, m.dy[k]) }) {
                    clipRect(m.clipLeft[k], m.clipTop[k], m.clipRight[e], m.clipBottom[k]) {
                        drawLayer(textLayer)
                    }
                }
                k = e + 1
                continue
            }

            val s = m.scale[k]
            withTransform({
                translate(m.dx[k], m.dy[k])
                if (s != 1f) {
                    scale(s, s, Offset((m.coreLeft[k] + m.coreRight[k]) / 2f, m.baseline[k]))
                }
            }) {
                clipRect(m.clipLeft[k], m.clipTop[k], m.clipRight[k], m.clipBottom[k]) {
                    drawLayer(textLayer)
                }
            }
            k++
        }
    }
}
