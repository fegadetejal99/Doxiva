package com.doxiva.core.data.processing

import com.doxiva.core.model.NormalizedPoint
import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanGeometryTest {
    private val size = 400
    private val random = Random(8496)
    private data class Point(val x: Double, val y: Double)

    private fun page(cx: Double, cy: Double, w: Double, h: Double, degrees: Double, skew: Double): List<Point> {
        val a = Math.toRadians(degrees)
        return listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (i, j) ->
            val x = i * w * (1 + j * skew) / 2
            val y = j * h / 2
            Point(cx + x*cos(a) - y*sin(a), cy + x*sin(a) + y*cos(a))
        }
    }

    private fun draw(image: IntArray, points: List<Point>) {
        val brightness = random.nextInt(195, 250)
        for (y in 0 until size) {
            val crossings = points.indices.mapNotNull { i ->
                val a = points[i]
                val b = points[(i+1)%4]
                if ((a.y > y) == (b.y > y)) null else a.x + (y-a.y)*(b.x-a.x)/(b.y-a.y)
            }
            if (crossings.size != 2) continue
            val start = ceil(crossings.min()).toInt()
            val end = ceil(crossings.max()).toInt()
            for (x in start until end) {
                val ink = y%21 in 1..2 && x in start+16 until end-18 && y in 80..320
                val light = if (ink) 47 else brightness - x/12 + random.nextInt(-4, 5)
                image[y*size+x] = 0xff000000.toInt() or (light*0x010101)
            }
        }
    }

    @Test fun scanPositions() {
        val results = mutableMapOf<String, Int>()
        for (kind in listOf("rotation", "perspective", "partial", "pair")) {
            var passed = 0
            repeat(300) { i ->
                val image = IntArray(size*size) { 0xff302918.toInt() + random.nextInt(0, 24)*0x010101 }
                var tap: NormalizedPoint? = null
                val expected = when (kind) {
                    "partial" -> {
                        val mask = i%14 + 1
                        fun inset(bit: Int) = if (mask and bit == 0) 0.0 else random.nextDouble(35.0, 90.0)
                        listOf(Point(inset(1), inset(2)), Point(size-inset(4), inset(2)),
                            Point(size-inset(4), size-inset(8)), Point(inset(1), size-inset(8)))
                    }
                    "pair" -> {
                        val pair = listOf(100.0, 300.0).map { offset ->
                            val x = if (i%2 == 0) offset else 200.0
                            val y = if (i%2 == 0) 200.0 else offset
                            page(x, y, random.nextDouble(116.0, 146.0), 158.0, random.nextDouble(-12.0, 12.0), 0.04)
                        }
                        val index = i/2%2
                        draw(image, pair[1-index])
                        pair[index].also { points ->
                            tap = NormalizedPoint((points.sumOf { it.x } / 4 / size).toFloat(),
                                (points.sumOf { it.y } / 4 / size).toFloat())
                        }
                    }
                    else -> page(random.nextDouble(188.0, 212.0), random.nextDouble(188.0, 212.0),
                        random.nextDouble(150.0, 214.0), random.nextDouble(215.0, 258.0),
                        random.nextDouble(-32.0, 32.0), if (kind == "rotation") 0.0 else random.nextDouble(-0.21, 0.21))
                }
                draw(image, expected)
                val q = tap?.let { DocumentQuadDetector.detectAt(image, size, size, it) }
                    ?: if (tap == null) DocumentQuadDetector.detectFromArgb(image, size, size) else return@repeat
                val error = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft).zip(expected)
                    .maxOf { (p, e) -> hypot(p.x*size-e.x, p.y*size-e.y) }
                if (error <= size*0.02) passed++
            }
            results[kind] = passed
        }
        println("Passed per 300 scenes: $results")
        assertTrue(results.toString(), results.values.all { it >= 285 })
    }
}
