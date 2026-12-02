// app/src/main/kotlin/com/m8/keyboard/GameEffects.kt
package com.m8.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The animations added for the video-game themes. The moving backgrounds ([AmbientKind.FIRE] and so on) and the tap
 * animations ([TapEffectKind.POINTER] and so on) are drawn by [AmbientBackground] and [TapEffectDrawable]; the drawing
 * itself lives here so those two classes only have to pick the right one.
 */

/** The colour at [i] in [colours] (wrapping round), or [fallback] when the list is empty. */
private fun colourAt(colours: IntArray, i: Int, fallback: Int = 0xFFFFFFFF.toInt()): Int =
    if (colours.isEmpty()) fallback else colours[i % colours.size]

/** Two ARGB colours blended, alpha included. */
private fun lerpArgb(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int): Int {
        val x = (a ushr shift) and 0xFF
        val y = (b ushr shift) and 0xFF
        return (x + (y - x) * t).toInt().coerceIn(0, 255)
    }
    return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

// ------------------------------------------------------------------ moving backgrounds

/**
 * The DOOM fire: the classic fire effect of the console ports. A grid of coarse heat cells with a white-hot bottom row;
 * every frame each cell passes its heat to a neighbour above it, losing a little, so flames lick upwards and die out.
 * [colours] are the flame colours from the coolest (dark red) to the hottest, with the alpha of the coolest ignored.
 */
internal class DoomFire(private val density: Float, colours: IntArray) {
    private val levels = 22
    private val ramp = IntArray(levels)
    private val paint = Paint()
    private var cols = 0
    private var rows = 0
    private var cell = 0f
    private var heat = IntArray(0)
    private var lastFrame = Int.MIN_VALUE
    private var sizedFor = 0f

    // The flames are written into a tiny bitmap, one pixel per heat cell, and drawn scaled up in a single call.
    // (Before, every cell was its own drawRect on every frame: over a thousand calls.)
    private var image: Bitmap? = null
    private var pixels = IntArray(0)
    private val target = RectF()
    private var dirty = true

    init {
        val stops = if (colours.size >= 2) colours else intArrayOf(0xFF8B0000.toInt(), 0xFFD75F00.toInt(), 0xFFC79B2B.toInt())
        for (i in 1 until levels) {
            val pos = (i - 1) / (levels - 2).toFloat() * (stops.size - 1)
            val k = min(pos.toInt(), stops.size - 2)
            val c = lerpArgb(stops[k], stops[k + 1], pos - k)
            val fade = min(1f, i / 6f) * 0.9f // the coolest cells are thin smoke
            ramp[i] = withAlpha(c, (255 * fade).toInt())
        }
        paint.isAntiAlias = false
    }

    private fun resize(w: Float, h: Float) {
        cell = 6f * density
        cols = ceil(w / cell).toInt() + 1
        rows = max(3, ceil(h * 0.42f / cell).toInt())
        heat = IntArray(cols * rows)
        release()
        pixels = IntArray(cols * rows)
        for (x in 0 until cols) heat[(rows - 1) * cols + x] = levels - 1
        sizedFor = w * 31f + h
        // Run it for a while so the first frame already has flames.
        for (f in 0 until rows * 2) step(f - rows * 2)
    }

    private fun step(frame: Int) {
        for (y in 1 until rows) {
            for (x in 0 until cols) {
                val src = y * cols + x
                val p = heat[src]
                if (p == 0) {
                    heat[src - cols] = 0
                } else {
                    val rand = hash3(frame, x, y) % 4
                    val dx = (x - rand + 1).coerceIn(0, cols - 1)
                    val cooled = p - (rand and 1) - (if (rand == 3) 1 else 0)
                    heat[(y - 1) * cols + dx] = max(0, cooled)
                }
            }
        }
    }

    /** Lets go of the bitmap (the keyboard is hidden or resized); it is made again when next needed. */
    fun release() {
        image?.recycle()
        image = null
        dirty = true
    }

    fun draw(canvas: Canvas, w: Float, h: Float, frame: Int) {
        if (heat.isEmpty() || sizedFor != w * 31f + h) resize(w, h)
        if (frame != lastFrame) {
            step(frame)
            lastFrame = frame
            dirty = true
        }
        var bitmap = image
        if (bitmap == null) {
            bitmap = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
            image = bitmap
            dirty = true
        }
        // The flames only change when the frame does; other layers redrawing the keyboard just redraw the same picture.
        if (dirty) {
            for (i in heat.indices) {
                val level = heat[i]
                pixels[i] = if (level <= 0) 0 else ramp[min(level, levels - 1)]
            }
            bitmap.setPixels(pixels, 0, cols, 0, 0, cols, rows)
            dirty = false
        }
        val top = h - rows * cell
        target.set(0f, top, cols * cell, top + rows * cell)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFFFFF.toInt()
        paint.isFilterBitmap = false // keep the cells square-edged, as the rectangles were
        canvas.drawBitmap(bitmap, null, target, paint)
    }
}

/**
 * The Pip-Boy screen: fine scanlines over everything, a faint bright band that rolls slowly down, a flicker, and a
 * dark vignette round the edges of the glass. [colours]: 0 the scanlines, 1 the rolling band, 2 the vignette, 3 the
 * flicker's tint.
 */
internal class PipBoyScreen(private val density: Float, private val colours: IntArray) {
    private val paint = Paint()
    private var vignette: Shader? = null
    private var vw = 0f
    private var vh = 0f

    // The rolling band's two gradients are drawn at the origin and moved into place, so they are made only once.
    private var bandIn: Shader? = null
    private var bandOut: Shader? = null

    fun draw(canvas: Canvas, w: Float, h: Float, frame: Int) {
        val d = density
        paint.style = Paint.Style.FILL
        paint.shader = null

        // Scanlines.
        paint.color = colourAt(colours, 0, 0x38000000)
        val pitch = max(2f, 3f * d)
        var y = 0f
        while (y < h) {
            canvas.drawRect(0f, y, w, y + max(1f, d), paint)
            y += pitch
        }

        // The rolling band: it fades in over its top half and out over its bottom half.
        val band = 46f * d
        val period = h + band * 2f
        val top = (frame * 2.4f * d) % period - band
        val bandColour = colourAt(colours, 1, 0x2A1AFF80)
        var fadeIn = bandIn
        var fadeOut = bandOut
        if (fadeIn == null || fadeOut == null) {
            fadeIn = LinearGradient(0f, 0f, 0f, band / 2f, withAlpha(bandColour, 0), bandColour, Shader.TileMode.CLAMP)
            fadeOut = LinearGradient(0f, band / 2f, 0f, band, bandColour, withAlpha(bandColour, 0), Shader.TileMode.CLAMP)
            bandIn = fadeIn
            bandOut = fadeOut
        }
        canvas.save()
        canvas.translate(0f, top)
        paint.shader = fadeIn
        canvas.drawRect(0f, 0f, w, band / 2f, paint)
        paint.shader = fadeOut
        canvas.drawRect(0f, band / 2f, w, band, paint)
        canvas.restore()
        paint.shader = null

        // A flicker: now and then the whole glass brightens for a frame.
        if (hash3(frame, 3, 1) % 9 == 0) {
            paint.color = colourAt(colours, 3, 0x141AFF80)
            canvas.drawRect(0f, 0f, w, h, paint)
        }

        // The vignette.
        if (vignette == null || vw != w || vh != h) {
            val edge = colourAt(colours, 2, 0xCC000000.toInt())
            vignette = RadialGradient(
                w / 2f, h / 2f, max(w, h) * 0.72f,
                intArrayOf(withAlpha(edge, 0), withAlpha(edge, 0), edge),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            vw = w
            vh = h
        }
        paint.shader = vignette
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }
}

/** The scenery drawn for the other game backgrounds. Each function draws one frame and leaves [paint] clean. */
internal object GameAmbient {
    // Sunset's two gradients only change when the keyboard is resized, so they are kept between frames.
    private val sunGradient = CachedVerticalGradient()
    private val glowGradient = CachedVerticalGradient()

    /**
     * Vice City at dusk: a striped neon sun sinking into the sea, its reflection shimmering in bars below the
     * horizon, and a palm tree at each side swaying slightly. [colours]: 0 the top of the sun, 1 its bottom,
     * 2 the horizon glow, 3 the palm silhouettes.
     */
    fun sunset(canvas: Canvas, paint: Paint, path: Path, w: Float, h: Float, frame: Int, d: Float, colours: IntArray) {
        val horizon = h * 0.58f
        val sunTop = colourAt(colours, 0, 0xFFF7943D.toInt())
        val sunBottom = colourAt(colours, 1, 0xFFF25CA2.toInt())
        val glow = colourAt(colours, 2, 0xFF33D1D6.toInt())
        val palm = colourAt(colours, 3, 0xFF120922.toInt())
        paint.style = Paint.Style.FILL

        // Stars that twinkle in the upper sky.
        for (k in 0 until 16) {
            val sx = w * (hash3(k, 1, 5) % 1000 / 1000f)
            val sy = horizon * 0.8f * (hash3(k, 2, 5) % 1000 / 1000f)
            val tw = 0.5f + 0.5f * sin(frame * 0.18f + k * 1.9f)
            paint.color = withAlpha(0xFFFBE4C8.toInt(), (30 + 150 * tw).toInt())
            canvas.drawCircle(sx, sy, (0.8f + tw) * d, paint)
        }

        // The sun is still and solid. Its top half is whole; slits are born at its middle and scroll steadily down the
        // lower half, widening as they go. The slits are drawn as rectangles with soft edges, inside a circular clip, so
        // that a slit thinner than a pixel fades smoothly instead of popping in and out.
        val r = min(w * 0.26f, h * 0.30f)
        val cx = w / 2f
        val cy = horizon - r * 0.55f
        // A shader is drawn at the paint's own alpha, so the paint is made opaque first (the stars leave it translucent).
        paint.color = 0xFFFFFFFF.toInt()
        paint.shader = sunGradient.get(cy - r, horizon, sunTop, sunBottom)
        canvas.save()
        path.reset()
        path.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.clipPath(path)
        canvas.drawRect(cx - r, cy - r, cx + r, cy, paint)
        val period = r * 0.30f
        val scroll = (frame * 0.9f * d) % period
        var y = cy - period + scroll
        while (y < horizon) {
            val t = ((y - cy) / r).coerceIn(0f, 1f)
            val gap = (1.4f + 9f * t) * d
            val top = max(y, cy)
            val bottom = min(y + period - gap, horizon)
            if (bottom > top) canvas.drawRect(cx - r, top, cx + r, bottom, paint)
            y += period
        }
        canvas.restore()
        paint.shader = null

        // The glow along the horizon, steady, and the horizon line.
        paint.color = 0xFFFFFFFF.toInt()
        paint.shader = glowGradient.get(horizon - 26f * d, horizon, withAlpha(glow, 0), withAlpha(glow, 0x60))
        canvas.drawRect(0f, horizon - 26f * d, w, horizon, paint)
        paint.shader = null
        paint.color = withAlpha(glow, 0xB0)
        canvas.drawRect(0f, horizon, w, horizon + max(1f, 1.5f * d), paint)

        // The reflection: bars of the sun's light that start under the horizon and scroll steadily downwards, growing
        // thicker, wider apart and fainter as they go. Each bar keeps its own width as it travels.
        val travel = frame * 0.045f
        val whole = floor(travel).toInt()
        val frac = travel - whole
        for (k in 0..14) {
            val u = k + frac
            val barY = horizon + 4f * d + (5.5f * u + 0.5f * u * u) * d
            if (barY >= h) break
            val id = k - whole
            val jitter = 0.62f + 0.38f * (hash3(id, 7, 3) % 100 / 100f)
            val half = r * (0.95f - u * 0.03f).coerceAtLeast(0.3f) * jitter
            val fadeIn = min(1f, u * 1.4f)
            val alpha = (0x80 * fadeIn * (1f - u / 16f)).toInt().coerceAtLeast(0)
            paint.color = withAlpha(lerpArgb(sunBottom, sunTop, hash3(id, 9, 3) % 100 / 100f), alpha)
            canvas.drawRect(cx - half, barY, cx + half, barY + (1.8f + u * 0.3f) * d, paint)
        }

        // The palms.
        val sway = sin(frame * 0.11f) * 5f
        palm(canvas, paint, path, w * 0.06f, h, h * 0.50f, 18f * d, sway, d, palm)
        palm(canvas, paint, path, w * 0.95f, h, h * 0.44f, -16f * d, -sway, d, palm)
    }

    /** One palm: a curved trunk and a crown of drooping fronds, all one silhouette colour. */
    private fun palm(
        canvas: Canvas, paint: Paint, path: Path, baseX: Float, baseY: Float, height: Float,
        lean: Float, swayDeg: Float, d: Float, colour: Int,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = colour
        val topX = baseX + lean
        val topY = baseY - height
        val half = 2.6f * d
        path.reset()
        path.moveTo(baseX - half * 1.4f, baseY)
        path.quadTo(baseX + lean * 0.1f - half, baseY - height * 0.55f, topX - half * 0.5f, topY)
        path.lineTo(topX + half * 0.5f, topY)
        path.quadTo(baseX + lean * 0.1f + half, baseY - height * 0.55f, baseX + half * 1.4f, baseY)
        path.close()
        canvas.drawPath(path, paint)

        val frond = 36f * d
        for (i in 0 until 7) {
            val deg = -170f + i * 26.7f + swayDeg
            val a = deg * 0.0174533f
            val ex = topX + cos(a) * frond
            val ey = topY + sin(a) * frond * 0.55f + frond * 0.38f
            val mx = topX + cos(a) * frond * 0.55f
            val my = topY + sin(a) * frond * 0.9f - frond * 0.12f
            path.reset()
            path.moveTo(topX, topY)
            path.quadTo(mx, my - 3f * d, ex, ey)
            path.quadTo(mx, my + 5f * d, topX, topY + 2f * d)
            path.close()
            canvas.drawPath(path, paint)
        }
    }

    // Pixel-art scenery for the Mario overworld. 'X' is the body colour, 'S' the shade, '.' nothing.
    private val cloud = arrayOf(
        "....XXXX..XXX....",
        "..XXXXXXXXXXXXX..",
        ".XXXXXXXXXXXXXXX.",
        "XXXXXXXXXXXXXXXXX",
        ".SSSSSSSSSSSSSSS.",
    )
    private val bush = arrayOf(
        "..XXX.XXXX.XXX..",
        ".XXXXXXXXXXXXXX.",
        "XXXXXXXXXXXXXXXX",
        "SSSSSSSSSSSSSSSS",
    )

    private fun pixels(canvas: Canvas, paint: Paint, art: Array<String>, x: Float, y: Float, u: Float, body: Int, shade: Int) {
        for (row in art.indices) {
            val line = art[row]
            var c = 0
            while (c < line.length) {
                val ch = line[c]
                if (ch == '.') {
                    c++
                    continue
                }
                var end = c
                while (end < line.length && line[end] == ch) end++
                paint.color = if (ch == 'X') body else shade
                canvas.drawRect(x + c * u, y + row * u, x + end * u, y + (row + 1) * u, paint)
                c = end
            }
        }
    }

    /** A stepped hill with dark outline and the two dark "eyes" of the original, standing on [baseY]. */
    private fun hill(canvas: Canvas, paint: Paint, cx: Float, baseY: Float, rows: Int, u: Float, body: Int, outline: Int) {
        for (r in 0 until rows) {
            val width = (3 + r * 2) * u
            val y = baseY - (rows - r) * u
            paint.color = body
            canvas.drawRect(cx - width / 2f, y, cx + width / 2f, y + u, paint)
            paint.color = outline
            canvas.drawRect(cx - width / 2f, y, cx - width / 2f + u, y + u, paint)
            canvas.drawRect(cx + width / 2f - u, y, cx + width / 2f, y + u, paint)
            if (r == 0) canvas.drawRect(cx - width / 2f, y, cx + width / 2f, y + u, paint)
        }
        if (rows >= 4) {
            paint.color = outline
            val ey = baseY - (rows - 2) * u
            canvas.drawRect(cx - 2f * u, ey, cx - u, ey + 2f * u, paint)
            canvas.drawRect(cx + u, ey, cx + 2f * u, ey + 2f * u, paint)
        }
    }

    /**
     * The Super Mario Bros. overworld in NES pixels: clouds drifting across the sky, hills and bushes along the
     * bottom. [colours]: 0 the cloud, 1 its shade, 2 the hill and bush green, 3 their dark outline.
     */
    fun overworld(canvas: Canvas, paint: Paint, w: Float, h: Float, frame: Int, d: Float, colours: IntArray) {
        val u = 3.2f * d
        paint.style = Paint.Style.FILL
        val white = colourAt(colours, 0)
        val shade = colourAt(colours, 1, 0xFF9CC4FC.toInt())
        val green = colourAt(colours, 2, 0xFF00A800.toInt())
        val dark = colourAt(colours, 3, 0xFF005800.toInt())

        // Hills and bushes first (they stand behind the clouds' lowest edge only on small screens).
        hill(canvas, paint, w * 0.16f, h, 9, u, green, dark)
        hill(canvas, paint, w * 0.78f, h, 5, u, green, dark)
        pixels(canvas, paint, bush, w * 0.40f, h - bush.size * u, u, green, dark)
        pixels(canvas, paint, bush, w * 0.90f, h - bush.size * u, u, green, dark)

        // Three clouds at different heights and speeds.
        val cloudW = cloud[0].length * u
        for (i in 0 until 3) {
            val span = w + cloudW * 2f
            val speed = (0.35f + i * 0.22f) * d
            val x = ((hash3(i, 5, 2) % 1000) / 1000f * span + frame * speed) % span - cloudW
            val y = h * (0.05f + 0.17f * i)
            pixels(canvas, paint, cloud, x, y, u, white, shade)
        }
    }

    /**
     * Green Hill Zone: clouds drifting over rounded hills, and a strip of grass-topped checkered earth along the
     * bottom that scrolls past as if Sonic were running. [colours]: 0 the cloud, 1 and 2 the two checker colours,
     * 3 the grass.
     */
    fun greenHill(canvas: Canvas, paint: Paint, path: Path, w: Float, h: Float, frame: Int, d: Float, colours: IntArray) {
        paint.style = Paint.Style.FILL
        val cloudColour = colourAt(colours, 0, 0xB8FFFFFF.toInt())
        val a = colourAt(colours, 1, 0xFFA84800.toInt())
        val b = colourAt(colours, 2, 0xFFE89830.toInt())
        val grass = colourAt(colours, 3, 0xFF24A824.toInt())

        // Clouds.
        paint.color = cloudColour
        for (i in 0 until 3) {
            val s = (15f + i * 6f) * d
            val span = w + s * 5f
            val x = ((hash3(i, 9, 4) % 1000) / 1000f * span + frame * (0.4f + i * 0.2f) * d) % span - s * 2.5f
            val y = h * (0.07f + 0.13f * i)
            canvas.drawCircle(x, y, s * 0.55f, paint)
            canvas.drawCircle(x + s * 0.7f, y - s * 0.25f, s * 0.72f, paint)
            canvas.drawCircle(x + s * 1.4f, y, s * 0.55f, paint)
            canvas.drawRect(x, y, x + s * 1.4f, y + s * 0.55f, paint)
        }

        // Far hills: a row of round green bumps drifting slowly the other way.
        paint.color = withAlpha(grass, 0x66)
        val bump = 46f * d
        val shift = (frame * 0.5f * d) % (bump * 2f)
        var hx = -bump * 2f - shift
        var k = 0
        while (hx < w + bump) {
            val rad = bump * (0.7f + (hash3(k % 4, 3, 6) % 40) / 100f)
            canvas.drawCircle(hx + bump, h * 0.74f + rad * 0.2f, rad, paint)
            hx += bump * 1.5f
            k++
        }

        // The ground: grass over two rows of checkers, scrolling.
        val cell = 15f * d
        val top = h * 0.80f
        val grassH = 6f * d
        val scroll = (frame * 1.8f * d) % (cell * 2f)
        var row = 0
        var y = top + grassH
        while (y < h) {
            var col = 0
            var x = -scroll
            while (x < w) {
                paint.color = if ((col + row) % 2 == 0) a else b
                canvas.drawRect(x, y, x + cell, y + cell, paint)
                x += cell
                col++
            }
            y += cell
            row++
        }
        paint.color = grass
        canvas.drawRect(0f, top, w, top + grassH, paint)
        // Grass tufts hanging over the earth.
        var tx = -scroll
        while (tx < w) {
            canvas.drawCircle(tx + cell / 2f, top + grassH, 3.4f * d, paint)
            tx += cell
        }
        path.reset()
    }
}

// ------------------------------------------------------------------ tap animations

/** The tap animations added for the video-game themes: each draws one particle at one moment of its life. */
internal object GameTap {
    private fun fadeInOut(t: Float, inEnd: Float, outStart: Float): Float {
        val i = if (t < inEnd) t / inEnd else 1f
        val o = if (t > outStart) (1f - t) / (1f - outStart) else 1f
        return (i * o).coerceIn(0f, 1f)
    }

    /**
     * The pointing-glove cursor of the Final Fantasy VII menu: a white glove with a dark outline and a cuff slides in
     * from the left, its fingertip on the tap, and fades. [colours]: 0 the glove, 1 the outline, 2 the cuff.
     */
    fun pointer(canvas: Canvas, paint: Paint, rect: RectF, x: Float, y: Float, t: Float, d: Float, colours: IntArray) {
        val glove = colourAt(colours, 0)
        val outline = colourAt(colours, 1, 0xFF000038.toInt())
        val cuff = colourAt(colours, 2, 0xFFB8C4D0.toInt())
        val alpha = (fadeInOut(t, 0.12f, 0.65f) * 255f).toInt()
        val slide = if (t < 0.2f) -(1f - t / 0.2f) * 16f * d else 0f
        // Left, top, right, bottom and corner radius of each part, in dp, fingertip at the origin.
        val parts = POINTER_PARTS
        canvas.save()
        canvas.translate(x + slide - 4f * d, y)
        for (pass in 0 until 3) {
            val shift = if (pass == 0) 1.6f * d else 0f
            for (i in parts.indices) {
                val p = parts[i]
                rect.set(p[0] * d + shift, p[1] * d + shift, p[2] * d + shift, p[3] * d + shift)
                when (pass) {
                    0 -> {
                        paint.style = Paint.Style.FILL
                        paint.color = withAlpha(0xFF000000.toInt(), alpha * 110 / 255)
                    }
                    1 -> {
                        paint.style = Paint.Style.FILL
                        paint.color = withAlpha(if (i == 0) cuff else glove, alpha)
                    }
                    else -> {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = max(1f, 1.2f * d)
                        paint.color = withAlpha(outline, alpha)
                    }
                }
                canvas.drawRoundRect(rect, p[4] * d, p[4] * d, paint)
            }
        }
        canvas.restore()
        paint.style = Paint.Style.FILL
    }

    /** A Sims plumbob: a faceted green diamond that turns on its axis as it bobs upward. */
    fun plumbob(
        canvas: Canvas, paint: Paint, path: Path, x: Float, y: Float, size: Float, sec: Float, phase: Float,
        fade: Float, colour: Int,
    ) {
        val turn = cos(sec * 3.4f + phase)
        val half = size * (0.28f + 0.34f * abs(turn))
        val bob = sin(sec * 5f + phase) * size * 0.15f
        val cy = y + bob
        val frontX = x + turn * half * 0.35f
        // The four triangles' corners, six numbers each, in scratch arrays that are reused on every draw.
        val facets = gemFacets
        setFacet(facets, 0, x, cy - size, x - half, cy, frontX, cy + size * 0.1f)
        setFacet(facets, 1, x, cy - size, x + half, cy, frontX, cy + size * 0.1f)
        setFacet(facets, 2, x - half, cy, x, cy + size * 0.95f, frontX, cy + size * 0.1f)
        setFacet(facets, 3, x + half, cy, x, cy + size * 0.95f, frontX, cy + size * 0.1f)
        val shades = gemShades
        shades[0] = lighten(colour, 0.55f)
        shades[1] = colour
        shades[2] = darken(colour, 0.18f)
        shades[3] = darken(colour, 0.45f)
        paint.style = Paint.Style.FILL
        for (i in 0 until 4) {
            val o = i * 6
            path.reset()
            path.moveTo(facets[o], facets[o + 1])
            path.lineTo(facets[o + 2], facets[o + 3])
            path.lineTo(facets[o + 4], facets[o + 5])
            path.close()
            paint.color = withAlpha(shades[i], (fade * 235f).toInt())
            canvas.drawPath(path, paint)
        }
        paint.color = withAlpha(0xFFFFFFFF.toInt(), (fade * 200f).toInt())
        canvas.drawCircle(x - half * 0.35f, cy - size * 0.45f, max(1f, size * 0.09f), paint)
    }

    /** One fleck of spray paint: it jumps out to its place in the mist, then fades. */
    fun sprayDot(canvas: Canvas, paint: Paint, ox: Float, oy: Float, dx: Float, dy: Float, radius: Float, t: Float, colour: Int) {
        val ease = 1f - (1f - min(1f, t * 4f)) * (1f - min(1f, t * 4f))
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(colour, ((1f - t) * (1f - t) * 220f).toInt())
        canvas.drawCircle(ox + dx * ease, oy + dy * ease, radius, paint)
    }

    /**
     * The wet centre of a burst of spray paint: a ragged splat of three nested discs with a few lobes round its edge,
     * which spreads quickly and then fades. [t] is 0 at the tap to 1 as it fades.
     */
    fun spraySplat(canvas: Canvas, paint: Paint, x: Float, y: Float, radius: Float, t: Float, colour: Int, d: Float) {
        val grow = 0.55f + 0.45f * min(1f, t * 5f)
        val fade = (1f - t) * (1f - t)
        val r = radius * grow
        paint.style = Paint.Style.FILL
        for (i in 0 until 3) {
            paint.color = withAlpha(colour, (fade * (50f + i * 45f)).toInt())
            canvas.drawCircle(x, y, r * (1f - i * 0.28f), paint)
        }
        paint.color = withAlpha(colour, (fade * 150f).toInt())
        for (i in 0 until 6) {
            val a = i * 1.047f + 0.3f
            canvas.drawCircle(x + cos(a) * r * 0.95f, y + sin(a) * r * 0.95f, max(1f, r * 0.18f), paint)
        }
    }

    /** A drip of paint running down from the mist, its head a little fatter than its trail. */
    fun sprayDrip(canvas: Canvas, paint: Paint, x: Float, y: Float, speed: Float, sec: Float, t: Float, colour: Int, d: Float) {
        val length = speed * sec
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, 1.5f * d)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = withAlpha(colour, ((1f - t) * 200f).toInt())
        canvas.drawLine(x, y, x, y + length, paint)
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        canvas.drawCircle(x, y + length, 1.5f * d, paint)
    }

    /**
     * The Worms explosion: a jagged orange burst with a yellow core and a pale centre that swells quickly and fades.
     * [colours]: 0 the burst, 1 the core.
     */
    fun blast(canvas: Canvas, paint: Paint, path: Path, x: Float, y: Float, radius: Float, t: Float, colours: IntArray) {
        val grow = 1f - (1f - min(1f, t * 2.2f)) * (1f - min(1f, t * 2.2f))
        val r = radius * (0.25f + 0.75f * grow)
        val alpha = ((1f - t * t) * 255f).toInt()
        fun star(rad: Float, points: Int, notch: Float) {
            path.reset()
            for (i in 0 until points * 2) {
                val a = i * Math.PI.toFloat() / points
                val rr = if (i % 2 == 0) rad else rad * notch
                val px = x + cos(a) * rr
                val py = y + sin(a) * rr
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
        }
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(colourAt(colours, 0, 0xFFE64819.toInt()), alpha)
        star(r, 9, 0.72f)
        canvas.drawPath(path, paint)
        paint.color = withAlpha(colourAt(colours, 1, 0xFFF5C724.toInt()), alpha)
        star(r * 0.68f, 9, 0.75f)
        canvas.drawPath(path, paint)
        paint.color = withAlpha(0xFFFFF4C8.toInt(), alpha)
        canvas.drawCircle(x, y, r * 0.3f, paint)
    }

    /** A lump of earth thrown out by an explosion: it arcs under gravity, turning, and fades. */
    fun debris(canvas: Canvas, paint: Paint, x: Float, y: Float, size: Float, spin: Float, sec: Float, t: Float, colour: Int) {
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(colour, ((1f - t * t) * 255f).toInt())
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(spin * sec)
        canvas.drawRect(-size, -size, size, size, paint)
        canvas.restore()
    }

    /**
     * A Sonic ring: a gold ellipse that squashes narrow and wide as it spins, with a bright inner edge. In the last
     * third of its life it blinks, as scattered rings do.
     */
    fun ring(canvas: Canvas, paint: Paint, rect: RectF, x: Float, y: Float, sec: Float, t: Float, phase: Float, d: Float, colours: IntArray) {
        if (t > 0.65f && (sec * 18f).toInt() % 2 == 0) return
        val gold = colourAt(colours, 0, 0xFFF8D800.toInt())
        val bright = colourAt(colours, 1, lighten(gold, 0.6f))
        val squash = max(0.22f, abs(cos(sec * 9f + phase)))
        val rad = 6.5f * d
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1.5f, 2.4f * d)
        paint.color = gold
        rect.set(x - rad * squash, y - rad, x + rad * squash, y + rad)
        canvas.drawOval(rect, paint)
        paint.strokeWidth = max(1f, 1f * d)
        paint.color = bright
        rect.set(x - rad * squash * 0.62f, y - rad * 0.62f, x - rad * squash * 0.1f, y - rad * 0.1f)
        canvas.drawOval(rect, paint)
        paint.style = Paint.Style.FILL
    }

    /**
     * A Super Mario Bros. coin popping out of a block: it shoots up, turns edge-on and flat as it spins, and falls back.
     * [colours]: 0 the coin, 1 its dark outline.
     */
    fun coin(canvas: Canvas, paint: Paint, rect: RectF, x: Float, y: Float, sec: Float, t: Float, d: Float, colours: IntArray) {
        val gold = colourAt(colours, 0, 0xFFFC9838.toInt())
        val edge = colourAt(colours, 1, 0xFF000000.toInt())
        val lift = 4f * t * (1f - t) * 46f * d
        val cy = y - 8f * d - lift
        // Four steps of the spin, like the four frames of the original.
        val frames = COIN_FRAMES
        val width = 6.5f * d * frames[(sec * 14f).toInt() % frames.size]
        val halfHeight = 8f * d
        val alpha = ((if (t > 0.8f) (1f - t) / 0.2f else 1f) * 255f).toInt()
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(edge, alpha)
        rect.set(x - width - d, cy - halfHeight - d, x + width + d, cy + halfHeight + d)
        canvas.drawOval(rect, paint)
        paint.color = withAlpha(gold, alpha)
        rect.set(x - width, cy - halfHeight, x + width, cy + halfHeight)
        canvas.drawOval(rect, paint)
        paint.color = withAlpha(lighten(gold, 0.55f), alpha)
        rect.set(x - width * 0.35f, cy - halfHeight * 0.62f, x + width * 0.35f, cy + halfHeight * 0.62f)
        canvas.drawOval(rect, paint)
    }

    /**
     * A small desktop window opening at the tap, like the ones in the Wired: it grows from a thin line, shows a title bar
     * with a blinking red lamp and lines of text that fill in, then tears into sideways-shifted strips and fades.
     * [t] is 0 at the tap to 1 at the end; [seed] makes each window tear differently. [colours]: 0 the title bar and
     * text, 1 the outline, 2 the lamp.
     */
    fun window(canvas: Canvas, paint: Paint, x: Float, y: Float, t: Float, seed: Int, d: Float, colours: IntArray) {
        val bar = colourAt(colours, 0, 0xFF7FE57F.toInt())
        val line = colourAt(colours, 1, 0xFFB8BDB8.toInt())
        val lamp = colourAt(colours, 2, 0xFFD8272B.toInt())
        val width = 58f * d
        val full = 40f * d
        val open = min(1f, t / 0.18f)
        val height = max(2f * d, full * (1f - (1f - open) * (1f - open)))
        val left = x - width * 0.3f
        val top = y - full - 6f * d + (full - height) / 2f
        val tear = if (t > 0.7f) (t - 0.7f) / 0.3f else 0f
        val alpha = (255f * (1f - tear * tear)).toInt().coerceIn(0, 255)
        val step = (t * 30f).toInt()
        val strips = 6
        for (s in 0 until strips) {
            val y0 = top + height * s / strips
            val y1 = top + height * (s + 1) / strips
            val shift = if (tear > 0f) ((hash3(s, step, seed) % 100) / 100f - 0.5f) * 24f * d * tear else 0f
            canvas.save()
            canvas.clipRect(left - 2f * d + shift, y0, left + width + 2f * d + shift, y1 + 0.5f)
            canvas.translate(shift, 0f)
            paint.style = Paint.Style.FILL
            paint.color = withAlpha(0xFF050805.toInt(), alpha * 4 / 5)
            canvas.drawRect(left, top, left + width, top + height, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1f, 1.1f * d)
            paint.color = withAlpha(line, alpha)
            canvas.drawRect(left, top, left + width, top + height, paint)
            if (height > 12f * d) {
                paint.style = Paint.Style.FILL
                paint.color = withAlpha(bar, alpha * 3 / 4)
                canvas.drawRect(left, top, left + width, top + 8f * d, paint)
                if ((t * 10f).toInt() % 2 == 0) {
                    paint.color = withAlpha(lamp, alpha)
                    canvas.drawCircle(left + width - 5f * d, top + 4f * d, 2f * d, paint)
                }
                for (k in 0 until 3) {
                    val ty = top + 14f * d + k * 7f * d
                    if (ty + 3f * d > top + height) break
                    val grow = ((t - 0.15f) / 0.4f - k * 0.2f).coerceIn(0f, 1f)
                    val longest = (width - 12f * d) * (0.55f + 0.45f * ((hash3(k, seed, 5) % 100) / 100f))
                    paint.color = withAlpha(line, alpha * 3 / 4)
                    canvas.drawRect(left + 6f * d, ty, left + 6f * d + longest * grow, ty + 2.2f * d, paint)
                }
            }
            canvas.restore()
        }
    }

    /**
     * One sprite of a pixel burst: a square that moves outwards along ([dx], [dy]) in ten steps rather than smoothly,
     * snapped to a coarse grid like a handheld's screen, and flickers off and on as it dies. [size] is its side in pixels.
     */
    fun pixel(canvas: Canvas, paint: Paint, x: Float, y: Float, dx: Float, dy: Float, size: Float, t: Float, colour: Int, d: Float) {
        if (t > 0.55f && (t * 24f).toInt() % 2 == 1) return
        val stepped = (t * 10f).toInt() / 10f
        val reach = 30f * d * (1f - (1f - stepped) * (1f - stepped))
        val snap = size
        val px = Math.round((x + dx * reach) / snap) * snap
        val py = Math.round((y + dy * reach + 10f * d * stepped * stepped) / snap) * snap
        paint.style = Paint.Style.FILL
        paint.color = 0xFF14141C.toInt()
        canvas.drawRect(px - snap / 2f - max(1f, 0.7f * d), py - snap / 2f - max(1f, 0.7f * d), px + snap / 2f + max(1f, 0.7f * d), py + snap / 2f + max(1f, 0.7f * d), paint)
        paint.color = colour
        canvas.drawRect(px - snap / 2f, py - snap / 2f, px + snap / 2f, py + snap / 2f, paint)
    }
}

// Shapes and scratch space for the tap effects, made once. They used to be built again on every frame of every tap.

/** Left, top, right, bottom and corner radius of each part of the Final Fantasy VII glove, in dp, fingertip at the origin. */
private val POINTER_PARTS = arrayOf(
    floatArrayOf(-35f, -7f, -27f, 7f, 2f),
    floatArrayOf(-28f, -7.5f, -11f, 7.5f, 4f),
    floatArrayOf(-16f, 3f, -10f, 8.5f, 2.5f),
    floatArrayOf(-11f, 3f, -5f, 8.5f, 2.5f),
    floatArrayOf(-23f, -12f, -13f, -6f, 3f),
    floatArrayOf(-16f, -3.2f, 0f, 3.2f, 3.2f),
)

/** The width of the spinning coin on each of its four frames. */
private val COIN_FRAMES = floatArrayOf(1f, 0.6f, 0.22f, 0.6f)

private val gemFacets = FloatArray(24)
private val gemShades = IntArray(4)

private fun setFacet(into: FloatArray, index: Int, x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float) {
    val o = index * 6
    into[o] = x0
    into[o + 1] = y0
    into[o + 2] = x1
    into[o + 3] = y1
    into[o + 4] = x2
    into[o + 5] = y2
}
