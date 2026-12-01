package com.m8.keyboard

import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader

/*
 * Gradients for the animated backgrounds, made once and reused. Creating a gradient allocates a native shader, so
 * doing it on every frame is wasteful when its colours and position do not change. Each cache holds one gradient and
 * makes a new one only when what it is asked for differs from the last request (the keyboard being resized, say).
 * Everything runs on the main thread.
 */

/** A two-colour linear gradient running straight down, from [get]'s y0 to y1. */
internal class CachedVerticalGradient {
    private var shader: Shader? = null
    private var y0 = 0f
    private var y1 = 0f
    private var c0 = 0
    private var c1 = 0

    fun get(y0: Float, y1: Float, c0: Int, c1: Int): Shader {
        val cached = shader
        if (cached != null && this.y0 == y0 && this.y1 == y1 && this.c0 == c0 && this.c1 == c1) return cached
        val made = LinearGradient(0f, y0, 0f, y1, c0, c1, Shader.TileMode.CLAMP)
        shader = made
        this.y0 = y0
        this.y1 = y1
        this.c0 = c0
        this.c1 = c1
        return made
    }
}

/** A two-colour radial gradient: [get]'s c0 at the centre, c1 at the radius. */
internal class CachedRadialGradient {
    private var shader: Shader? = null
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private var c0 = 0
    private var c1 = 0

    fun get(cx: Float, cy: Float, radius: Float, c0: Int, c1: Int): Shader {
        val cached = shader
        if (cached != null && this.cx == cx && this.cy == cy && this.radius == radius && this.c0 == c0 && this.c1 == c1) return cached
        val made = RadialGradient(cx, cy, radius, c0, c1, Shader.TileMode.CLAMP)
        shader = made
        this.cx = cx
        this.cy = cy
        this.radius = radius
        this.c0 = c0
        this.c1 = c1
        return made
    }
}
