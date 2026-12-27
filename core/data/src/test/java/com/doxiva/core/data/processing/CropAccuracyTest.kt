package com.doxiva.core.data.processing

import org.junit.Assert.assertEquals
import kotlin.math.*
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertTrue

class CropAccuracyTest {
    @Test fun oneTwoOrThreeVisibleSides() {
        val w = 640
        val h = 480
        for (mask in 1..14) {
            val left = if (mask and 1 != 0) 84 else 0
            val top = if (mask and 2 != 0) 64 else 0
            val right = if (mask and 4 != 0) 560 else w
            val bottom = if (mask and 8 != 0) 400 else h
            val pixels = IntArray(w*h) { i ->
                val x = i%w
                val y = i/w
                when {
                    x !in left until right || y !in top until bottom -> 0xff332d25.toInt()
                    y in 105..360 && y%30 < 2 && x in 125..500 -> 0xff222222.toInt()
                    else -> 0xffecece8.toInt()
                }
            }
            val q = DocumentQuadDetector.detectFromArgb(pixels, w, h)
            assertEquals("mask $mask: $q", 4 - mask.countOneBits(), q.frameEdges().size)
            assertEquals(left.toFloat(), q.topLeft.x*w, 3f)
            assertEquals(right.toFloat(), q.bottomRight.x*w, 3f)
            assertEquals(top.toFloat(), q.topRight.y*h, 3f)
            assertEquals(bottom.toFloat(), q.bottomLeft.y*h, 3f)
        }
    }

    @Test fun densePrintNearAnyEdge() {
        val rng = Random(19274)
        var passed = 0
        repeat(100) { i ->
            val w = 600
            val h = 600
            val width = rng.nextInt(180, 455)
            val height = rng.nextInt(200, 460)
            val x0 = rng.nextInt(50, w - width - 40)
            val y0 = rng.nextInt(50, h - height - 40)
            val margin = (min(width, height) * rng.nextDouble(0.03, 0.09)).toInt()
            fun color(low: Int, high: Int) = -0x1000000 or (rng.nextInt(low, high) shl 16) or
                (rng.nextInt(low, high) shl 8) or rng.nextInt(low, high)
            val light = color(166, 256)
            val dark = color(24, 135)
            val reversed = rng.nextBoolean()
            val paper = if (reversed) dark else light
            val background = if (reversed) light else dark
            val ink = if (reversed) -1 else -0x1000000
            val pixels = IntArray(w*h) { background }
            for (y in 0 until height) for (x in 0 until width) {
                val distance = when (i%4) {
                    0 -> y
                    1 -> width - 1 - x
                    2 -> height - 1 - y
                    else -> x
                }
                val along = if (i%2 == 0) x else y
                val nearEdge = distance in margin until margin + 8 && along % 14 < 11
                val body = y in height/4..height*3/4 && x in width/6..width*2/3 && y%20 < 4
                pixels[(y0+y)*w+x0+x] = if (nearEdge || body) ink else paper
            }
            val q = DocumentQuadDetector.detectFromArgb(pixels, w, h)
            val worst = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft).mapIndexed { j, p ->
                hypot(p.x*w - x0 - (if (j in 1..2) width else 0),
                    p.y*h - y0 - (if (j >= 2) height else 0))
            }.max()
            if (!q.isFullFrame() && worst <= 6f) passed++ else println("Miss $i error=$worst")
        }
        println("Dense print: $passed/100")
        assertTrue("Only $passed of 100 within six pixels", passed >= 95)
    }

    @Test fun cardHeadingIsNotTheTopEdge() {
        val w = 768
        val h = 1024
        for (margin in listOf(12, 18, 22)) {
            val pixels = IntArray(w * h) { i ->
                val x = i % w
                val y = i / w
                val top = 370 - (x - 220) / 40
                when {
                    x !in 220 until 630 || y !in top until top + 260 ->
                        if (y in 280..750) 0xff996547.toInt() else 0xff38232b.toInt()
                    y in top + margin until top + margin + 11 && x % 13 < 10 -> 0xff151024.toInt()
                    y in top + 40..top + 170 && x < 420 && y % 24 < 5 -> 0xff233644.toInt()
                    else -> 0xff45a7c3.toInt()
                }
            }
            val q = DocumentQuadDetector.detectFromArgb(pixels, w, h)
            assertEquals("left margin=$margin", 370f, q.topLeft.y * h, 3f)
            assertEquals("right margin=$margin", 360f, q.topRight.y * h, 3f)
        }
    }

    @Test fun roundedCardsKeepTheirStraightEdges() {
        for (scale in listOf(1, 2, 3)) for (radius in listOf(0, 6, 12)) {
            val w = 360 * scale
            val h = 280 * scale
            val pixels = IntArray(w * h) { index ->
                val x = index % w
                val y = index / w
                val r = radius * scale
                val dx = x - x.coerceIn(50 * scale + r, 310 * scale - r - 1)
                val dy = y - y.coerceIn(60 * scale + r, 220 * scale - r - 1)
                if (dx * dx + dy * dy <= r * r) 0xff89cce0.toInt()
                else if (x < 160 * scale) 0xff604030.toInt() else 0xff272020.toInt()
            }
            val q = DocumentQuadDetector.detectFromArgb(pixels, w, h)
            for (p in listOf(q.topLeft, q.bottomLeft)) assertEquals(50f * scale, p.x * w, 1.2f)
            for (p in listOf(q.topRight, q.bottomRight)) assertEquals(310f * scale, p.x * w, 1.2f)
            for (p in listOf(q.topLeft, q.topRight)) assertEquals(60f * scale, p.y * h, 1.2f)
            for (p in listOf(q.bottomLeft, q.bottomRight)) assertEquals(220f * scale, p.y * h, 1.2f)
        }
    }

    @Test fun blankAndTexturedSurfacesKeepFullFrame() {
        val rng = Random(42)
        repeat(12) { n ->
            val pixels = IntArray(320 * 480) {
                val luma = 50 + n * 10 + it % 320 / 5 + rng.nextInt(-12, 13)
                -0x1000000 or (luma * 0x010101)
            }
            assertTrue(DocumentQuadDetector.detectFromArgb(pixels, 320, 480).isFullFrame())
        }
    }

    // Pixel-space ground truth. Each scene has a different position, tilt, perspective,
    // ink layout and sensor noise. Measure the worst corner, not an average over four.
    @Test fun documentScenes() {
        val errors = mutableListOf<Double>()
        var skipped = 0
        for (i in 0 until 120) {
            val random = Random(8100 + i)
            val w = 640
            val h = 720
            val kind = i % 6
            val width = when (kind) {
                1 -> 140
                2 -> 455
                else -> 370
            } + random.nextInt(-25, 26)
            val height = if (kind == 2) 278 else 528 + random.nextInt(-30, 31)
            val left = random.nextInt(62, w - width - 56)
            val top = random.nextInt(55, h - height - 54)
            val tilt = random.nextInt(-42, 43)
            val xs = intArrayOf(left + tilt, left + width + tilt, left + width - tilt, left - tilt)
            val ys = intArrayOf(top - tilt, top + tilt, top + height + tilt, top + height - tilt)
            for (j in 0..3) xs[j] += random.nextInt(-12, 13)
            val pixels = IntArray(w*h)
            val rows = IntArray(40) { random.nextInt(55, 96) }
            for (y in 0 until h) for (x in 0 until w) {
                val v = (y - top - tilt * (2.0 * (x-left)/width - 1)) / height
                val l = xs[0] + v * (xs[3]-xs[0])
                val r = xs[1] + v * (xs[2]-xs[1])
                val u = (x-l)/(r-l)
                val inside = (0..3).all { j ->
                    val k = (j+1)%4
                    (xs[k]-xs[j])*(y-ys[j]) >= (ys[k]-ys[j])*(x-xs[j])
                }
                val bg = when (kind) {
                    3 -> 204
                    4 -> 85 + (x/32 + y/32)%2 * 36
                    else -> 45 + i%67
                }
                val ink = (v*32).toInt().coerceIn(0,39)
                val shade = when {
                    !inside -> bg
                    kind == 5 && v < 0.14 -> 70
                    u > 0.09 && u*100 < rows[ink] && v in 0.16..0.94 && v*32%1 < 0.20 && x%13 < 10 -> 55
                    kind == 0 -> 235 - (90*u).toInt()
                    else -> 235
                }
                val c = (shade + random.nextInt(-6,7)).coerceIn(0,255)
                pixels[y*w+x] = -0x1000000 or (c shl 16) or (c shl 8) or if (kind == 5 && inside && v < 0.14) 180 else c
            }
            val q = DocumentQuadDetector.detectFromArgb(pixels,w,h)
            if (q.isFullFrame()) skipped++
            val error = listOf(q.topLeft,q.topRight,q.bottomRight,q.bottomLeft).mapIndexed { j, p ->
                hypot(p.x*w-xs[j],p.y*h-ys[j]).toDouble()
            }.max()
            errors += error
            if (error > 10) println("case=$i kind=$kind error=${error.toInt()}")
        }
        println("within10=${errors.count { it <= 10 }} median=${errors.sorted()[59]} p90=${errors.sorted()[107]} skipped=$skipped")
        assertTrue("Worst corner errors: ${errors.sortedDescending().take(5)}", errors.all { it <= 10 })
    }
}
