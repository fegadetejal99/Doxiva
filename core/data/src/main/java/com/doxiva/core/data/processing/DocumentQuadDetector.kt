package com.doxiva.core.data.processing

import com.doxiva.core.model.DocumentQuad
import com.doxiva.core.model.NormalizedPoint
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin document boundary detector that extracts a tight perspective quadrilateral
 * around a document, receipt, or ID card — including cards held in a hand or shot against
 * cluttered backgrounds.
 *
 * Strategy:
 * 1. Downscale to a fast working grid and apply separable box blur to suppress text & grain.
 * 2. Compute a **multi-channel Sobel edge field** (combining luma + Cb + Cr chroma gradients)
 *    so colored ID cards on skin or similar-brightness desks have strong edges.
 * 3. Generate candidate masks from:
 *    a. **Center-seed YCbCr segmentation** (isolates a card/document held in a hand or sitting
 *       on a cluttered surface by matching the dominant card/paper color around the center).
 *    b. **Border-background RGB & luma distance** (isolates documents against uniform desks).
 *    c. **Otsu bimodal luma thresholds** (recovers when an edge touches the frame border).
 * 4. Clean each mask with morphological opening/closing, extract the best central rectangular
 *    connected component, compute its convex hull, find the max-area inscribed quad, and refine
 *    all 4 edges with **trimmed total least-squares line fitting** (robust to fingers/glare).
 * 5. Score candidates on **per-side edge alignment** (weakest side matters!), fill ratio,
 *    interior angle regularity, center coverage, and a border-hugging penalty.
 * 6. Fall back to oriented edge-density peaks for low-contrast scenes, or
 *    [DocumentQuad.DEFAULT_FULL_FRAME] when no confident boundary exists.
 */
object DocumentQuadDetector {

    private const val WORK_MAX_DIM = 160
    private const val MIN_QUAD_AREA_RATIO = 0.045f
    private const val MAX_QUAD_AREA_RATIO = 0.94f
    private const val MIN_SIDE_LENGTH = 0.11f
    private const val MIN_CONFIDENCE_SCORE = 0.44f

    private data class Pt(val x: Float, val y: Float)

    private data class Grid(
        val w: Int,
        val h: Int,
        val luma: FloatArray,
        val r: FloatArray?,
        val g: FloatArray?,
        val b: FloatArray?,
        val cb: FloatArray?,
        val cr: FloatArray?
    )

    private data class EdgeField(
        val gx: FloatArray,
        val gy: FloatArray,
        val mag: FloatArray,
        val strongThreshold: Float
    )

    private data class Blob(
        val mask: BooleanArray,
        val area: Int,
        val borderTouchCount: Int
    )

    private data class Candidate(
        val quad: List<Pt>,
        val score: Float,
        val supportedEnds: Boolean = false
    )

    private data class Line2D(
        val px: Float,
        val py: Float,
        val dx: Float,
        val dy: Float
    )

    /** Pick only the page under a tap in the oriented preview. Never substitute a neighbouring page. */
    fun detectAt(pixels: IntArray, width: Int, height: Int, point: NormalizedPoint): DocumentQuad? {
        if (width < 32 || height < 32 || pixels.size < width * height) return null
        val grid = downsampleArgb(pixels, width, height, 256)
        val w = grid.w
        val h = grid.h
        val target = Pt(point.x * w, point.y * h)
        val edges = computeMultiChannelSobelEdges(grid.luma, grid.cb, grid.cr, w, h)
        val candidates = mutableListOf<Candidate>()
        val (distance, border) = computeBorderColorDistance(grid.r!!, grid.g!!, grid.b!!, w, h)
        val masks = mutableListOf(thresholdMask(distance, max(24f, robustSpread(border) * 2.5f)))
        for (channel in listOfNotNull(grid.luma, grid.cb, grid.cr)) {
            val split = computeOtsuThreshold(channel)
            if (split.separation < 12f) continue
            masks += BooleanArray(w*h) { channel[it] > split.threshold }
            masks += BooleanArray(w*h) { channel[it] <= split.threshold }
        }
        for (mask in masks) {
            addMaskCandidate(candidates, mask, w, h, edges, grid.luma, grid.cb, grid.cr, false, target)
        }
        val best = candidates.distinctBy { it.quad }.mapNotNull { candidate ->
            val points = candidate.quad.map { Pt(it.x * width / w, it.y * height / h) }
            refineBoundary(points, pixels, width, height, candidate.score)
        }.filter { candidate ->
            candidate.quad.indices.all { i ->
                val a = candidate.quad[i]
                val b = candidate.quad[(i + 1) % 4]
                (b.x - a.x) * (point.y * height - a.y) >= (b.y - a.y) * (point.x * width - a.x)
            }
        }.maxByOrNull { it.score } ?: return null
        val q = alignToPaper(best.quad, pixels, width, height).map {
            NormalizedPoint(it.x / width, it.y / height).clamped()
        }
        return DocumentQuad(q[0], q[1], q[2], q[3])
    }

    // A printed header can win the line fit on a landscape card. Search for a
    // near-parallel outer edge only when both side boundaries continue past it.
    private fun recoverCardHeader(q: DocumentQuad, pixels: IntArray, w: Int, h: Int): DocumentQuad {
        if (q.isFullFrame()) return q
        fun pixel(p: NormalizedPoint) = Pt(p.x * w, p.y * h)
        val a = pixel(q.topLeft)
        val initialRight = pixel(q.topRight)
        val initialBottom = pixel(q.bottomRight)
        val d = pixel(q.bottomLeft)
        fun length(u: Pt, v: Pt) = hypot(u.x - v.x, u.y - v.y)
        val width = length(a, initialRight)
        val height = (length(a, d) + length(initialRight, initialBottom)) / 2
        if (width < 100 || width / height !in 1.78f..2.5f) return q

        fun along(u: Pt, v: Pt, t: Float) = Pt(u.x + (v.x - u.x) * t, u.y + (v.y - u.y) * t)
        fun sample(x: Float, y: Float): Int? {
            val ix = x.roundToInt()
            val iy = y.roundToInt()
            if (ix !in 0 until w || iy !in 0 until h) return null
            return pixels[iy * w + ix]
        }
        fun support(u: Pt, v: Pt, radius: Float): Int {
            val scale = radius / length(u, v)
            val dx = (v.y - u.y) * scale
            val dy = (u.x - v.x) * scale
            return (1..32).count { i ->
                val p = along(u, v, i / 33f)
                val l = sample(p.x - dx, p.y - dy) ?: return@count false
                val r = sample(p.x + dx, p.y + dy) ?: return@count false
                abs((l and 255) - (r and 255)) +
                    abs((l shr 8 and 255) - (r shr 8 and 255)) +
                    abs((l shr 16 and 255) - (r shr 16 and 255)) >= 38
            }
        }
        // Dense print near the right margin can also displace the fitted side.
        var b = initialRight
        var c = initialBottom
        var sideHits = support(b, c, 2f)
        if (sideHits < 26) {
            for (offset in 2..(width * .06f).roundToInt()) {
                val top = along(initialRight, a, -offset / width)
                val bottom = along(initialBottom, d, -offset / width)
                val count = support(top, bottom, 2f)
                if (count >= 28 && count > sideHits) {
                    b = top
                    c = bottom
                    sideHits = count
                }
            }
        }
        var best = q
        var hits = 20
        val expected = length(a, b) / 1.586f - height
        val step = max(1, (width / 450).roundToInt())
        for (shift in (expected * .65f).roundToInt()..(expected * 1.35f).roundToInt() step step) {
            val left = along(a, d, -shift / height)
            if (support(a, left, 4f) < 19) continue
            val tilt = min(width * .05f, expected * .45f).roundToInt()
            for (delta in -tilt..tilt step step) {
                val right = along(b, c, -(shift + delta) / height)
                val score = support(left, right, 2f)
                if (score <= hits || support(b, right, 4f) < 19) continue
                val corners = listOf(left, right, c, d)
                if (!isValidConvexQuad(corners, w, h) ||
                    corners.any { it.x !in 0f..w.toFloat() || it.y !in 0f..h.toFloat() }) continue
                hits = score
                best = q.copy(topLeft = NormalizedPoint(left.x / w, left.y / h),
                    topRight = NormalizedPoint(right.x / w, right.y / h),
                    bottomRight = NormalizedPoint(c.x / w, c.y / h))
            }
        }
        return best
    }

    fun detectFromArgb(pixels: IntArray, width: Int, height: Int): DocumentQuad {
        if (width < 16 || height < 16 || pixels.size < width * height) {
            return DocumentQuad.DEFAULT_FULL_FRAME
        }
        val grid = downsampleArgb(pixels, width, height, WORK_MAX_DIM)
        val detected = detectFromGrid(grid, pixels, width, height)
        val full = recoverCardHeader(detected, pixels, width, height)
        if (full.isFullFrame()) return partialBoundary(pixels, width, height)
        // A printed table may form a rectangle inside the sheet. Only extend a
        // fitted boundary if the paper also continues across that apparent edge.
        fun points(q: DocumentQuad) = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
            .map { Pt(it.x * width, it.y * height) }
        val inner = points(full)
        val continuous = inner.indices.filter { i ->
            val a = inner[i]
            val b = inner[(i + 1) % 4]
            val length = hypot(b.x - a.x, b.y - a.y)
            val offset = min(width, height) * 0.027f / length
            val dx = (a.y - b.y) * offset
            val dy = (b.x - a.x) * offset
            (1..20).count { j ->
                val x = a.x + (b.x - a.x) * j / 21
                val y = a.y + (b.y - a.y) * j / 21
                fun sample(sign: Int): Int? {
                    val px = x + sign * dx
                    val py = y + sign * dy
                    if (px < 0 || py < 0 || px >= width || py >= height) return null
                    return pixels[py.toInt() * width + px.toInt()]
                }
                val inside = sample(1) ?: return@count false
                val outside = sample(-1) ?: return@count false
                (0..16 step 8).sumOf { shift ->
                    abs((inside shr shift and 255) - (outside shr shift and 255))
                } < 60
            } >= 12
        }
        // A narrow strip of desk between a sheet and the frame can itself
        // look rectangular. Require two independent page edges before replacing it.
        val peripheral = inner.all { it.x < width * .3f } || inner.all { it.x > width * .7f } ||
            inner.all { it.y < height * .3f } || inner.all { it.y > height * .7f }
        if (continuous.isEmpty() && !peripheral) return full
        val extended = partialBoundary(pixels, width, height)
        val retained = extended.frameEdges()
        if (retained.size !in 1..2) return full
        if (peripheral) return extended
        val outer = points(extended)
        val tolerance = max(width, height) * 0.018f
        val matches = matchingSides(inner, outer, tolerance)
        // Two parallel lines of print can bound a false crop across the page.
        if (matches >= 2 && continuous.any { (it + 2) % 4 in continuous } &&
            polygonArea(outer) > polygonArea(inner) * 1.15f) return extended
        if (retained.size != continuous.size || matches < 4 - retained.size ||
            polygonArea(outer) < polygonArea(inner) * 1.08f) return full
        val sideNames = listOf("top", "right", "bottom", "left")
        return if (continuous.all { sideNames[it] in retained }) extended else full
    }

    // A page can extend beyond the camera frame. Fit each visible side independently
    // and use the frame itself wherever there is insufficient evidence for a cut.
    private fun partialBoundary(pixels: IntArray, w: Int, h: Int): DocumentQuad {
        val frame = DocumentQuad.DEFAULT_FULL_FRAME
        if (min(w, h) < 64) return frame
        val sides = listOf(
            Line2D(0f, 0f, 1f, 0f), Line2D(w.toFloat(), 0f, 0f, 1f),
            Line2D(0f, h.toFloat(), 1f, 0f), Line2D(0f, 0f, 0f, 1f)
        ).mapIndexed { side, border ->
            val horizontal = side % 2 == 0
            val depth = if (horizontal) h else w
            val span = if (horizontal) w else h
            val band = (depth / 100).coerceIn(3, 10)
            val hits = mutableListOf<Pt>()
            for (row in 0 until 64) {
                val along = ((row + 0.5f) * span / 64).toInt()
                fun sample(d: Int): Int {
                    val across = if (side == 0 || side == 3) d else depth - 1 - d
                    return pixels[if (horizontal) across * w + along else along * w + across]
                }
                var peak = 85
                var offset = -1
                for (d in band until depth / 3) {
                    // A real boundary persists on both sides. Thin rules, letters and
                    // texture generally disappear when sampled further from the edge.
                    val outside = sample(d - band)
                    val inside = sample(d + band - 1)
                    val nearOut = sample(d - 2)
                    val nearIn = sample(d + 1)
                    var strength = 0
                    for (shift in 0..16 step 8) {
                        val far = (inside shr shift and 255) - (outside shr shift and 255)
                        val near = (nearIn shr shift and 255) - (nearOut shr shift and 255)
                        if (far * near > 0) strength += min(abs(far), abs(near))
                    }
                    if (strength > peak) {
                        peak = strength
                        offset = d
                    }
                }
                if (offset >= 0) {
                    val pos = (if (side == 0 || side == 3) offset else depth - offset).toFloat()
                    hits += if (horizontal) Pt(along.toFloat(), pos) else Pt(pos, along.toFloat())
                }
            }
            val tolerance = max(2f, depth * 0.005f)
            var best = emptyList<Pt>()
            for (i in hits.indices step 2) for (j in i + 20 until hits.size step 2) {
                val a = hits[i]
                val dx = hits[j].x - a.x
                val dy = hits[j].y - a.y
                val length = hypot(dx, dy)
                if (length < span * 0.35f || abs(if (horizontal) dy else dx) > length * 0.35f) continue
                val support = hits.filter { abs((it.x - a.x) * dy - (it.y - a.y) * dx) <= tolerance * length }
                if (support.size > best.size) best = support
            }
            if (best.size < 32) return@mapIndexed border
            val line = fitLineTlsTrimmed(best) ?: return@mapIndexed border
            val start = intersectLines(line, if (horizontal) Line2D(0f, 0f, 0f, 1f) else Line2D(0f, 0f, 1f, 0f))
            val end = intersectLines(line, if (horizontal) Line2D(w.toFloat(), 0f, 0f, 1f) else Line2D(0f, h.toFloat(), 1f, 0f))
            if (start == null || end == null) return@mapIndexed border
            val distances = if (horizontal) listOf(start.y, end.y) else listOf(start.x, end.x)
            if (distances.any { it !in 0f..depth.toFloat() }) border else line
        }
        val points = sides.indices.map { i ->
            val p = intersectLines(sides[(i + 3) % 4], sides[i]) ?: return frame
            NormalizedPoint(p.x / w, p.y / h).clamped()
        }
        return DocumentQuad(points[0], points[1], points[2], points[3])
    }

    // Recheck each winning side against the actual photo. Sample away from rounded
    // corners, where the desk is visible even when the straight edges are correct.
    private fun alignToPaper(q: List<Pt>, pixels: IntArray, w: Int, h: Int): List<Pt> {
        val shortest = q.indices.minOf { i ->
            val b = q[(i + 1) % 4]
            hypot(b.x - q[i].x, b.y - q[i].y)
        }
        val radius = (shortest * 0.018f).roundToInt().coerceIn(2, 10)
        val reach = (shortest * 0.13f).roundToInt().coerceIn(5, 64)
        fun contrast(a: Int, b: Int) = abs((a and 255) - (b and 255)) +
            abs((a shr 8 and 255) - (b shr 8 and 255)) +
            abs((a shr 16 and 255) - (b shr 16 and 255))

        val sides = q.mapIndexed { i, a ->
            val b = q[(i + 1) % 4]
            val len = hypot(b.x - a.x, b.y - a.y)
            val dx = (b.x - a.x) / len
            val dy = (b.y - a.y) / len
            val offsets = mutableListOf<Float>()
            val extensions = mutableListOf<Float>()
            for (j in 0 until 40) {
                val t = 0.1f + 0.8f * j / 39
                val x = a.x + (b.x - a.x) * t
                val y = a.y + (b.y - a.y) * t
                fun sample(d: Float): Int? {
                    val px = x + dy * d
                    val py = y - dx * d
                    if (px < 0 || py < 0 || px >= w || py >= h) return null
                    return pixels[py.toInt() * w + px.toInt()]
                }
                val inner = sample(-radius.toFloat()) ?: continue
                // Dense print can win the first line fit. Search beyond it for a
                // continuous strip matching the page, followed by a different background.
                val far = sample(reach.toFloat())
                if (far != null) {
                    val reference = listOfNotNull(sample(-2f * radius), sample(-3f * radius), sample(-4f * radius), inner)
                    for (d in reach - 2 downTo radius + 1) {
                        val paper = sample(d - 1f) ?: break
                        val background = sample(d + 1f) ?: break
                        val jump = contrast(paper, background)
                        if (jump < 65 || contrast(background, far) > jump * 0.6f) continue
                        if (reference.none { contrast(it, paper) < jump * 0.45f }) continue
                        if (contrast(sample(d * 0.65f) ?: break, paper) > jump * 0.55f) continue
                        extensions += d - 0.5f
                        break
                    }
                }
                val outer = sample(radius.toFloat()) ?: continue
                val separation = contrast(inner, outer)
                if (separation < 30) continue
                // Walk from outside towards paper. Locate the halfway point of the
                // local colour transition, independent of brightness and polarity.
                var previous = -separation
                for (d in radius - 1 downTo -radius) {
                    val at = sample(d.toFloat()) ?: break
                    val balance = contrast(at, outer) - contrast(at, inner)
                    if (balance >= 0) {
                        offsets += d + balance.toFloat() / (balance - previous)
                        break
                    }
                    previous = balance
                }
            }
            // Ignore fingers, text, glare and ambiguous edges. Never guess an extension
            // without agreement along most of the edge.
            val middle = if (offsets.size >= 22) median(offsets.toFloatArray()) else 0f
            val spread = max(1f, radius * 0.25f)
            val extension = if (extensions.size >= 26) median(extensions.toFloatArray()) else 0f
            val shift = if (extensions.count { abs(it - extension) <= spread * 2 } >= 26) extension
            else if (offsets.count { abs(it - middle) <= spread } >= 22)
                middle.coerceIn(-spread, radius * 0.8f) else 0f
            Line2D(a.x + dy * shift, a.y - dx * shift, dx, dy)
        }
        val corners = sides.mapIndexed { i, line ->
            val point = intersectLines(sides[(i + 3) % 4], line) ?: return q
            if (hypot(point.x - q[i].x, point.y - q[i].y) > reach * 1.6f) return q
            point
        }
        return if (isValidConvexQuad(corners, w, h)) corners else q
    }

    fun detectFromLuma(luma: IntArray, width: Int, height: Int): DocumentQuad {
        if (width < 16 || height < 16 || luma.size < width * height) {
            return DocumentQuad.DEFAULT_FULL_FRAME
        }
        val grid = downsampleLuma(luma, width, height, WORK_MAX_DIM)
        return detectFromGrid(grid)
    }

    private fun detectFromGrid(grid: Grid, pixels: IntArray? = null, width: Int = 0, height: Int = 0): DocumentQuad {
        val w = grid.w
        val h = grid.h
        if (w < 16 || h < 16) return DocumentQuad.DEFAULT_FULL_FRAME

        // Smooth out text lines and fine surface grain while preserving page/card edges.
        val smoothLuma = boxBlurSeparable(grid.luma, w, h, radius = 2)
        val smoothR = grid.r?.let { boxBlurSeparable(it, w, h, radius = 2) }
        val smoothG = grid.g?.let { boxBlurSeparable(it, w, h, radius = 2) }
        val smoothB = grid.b?.let { boxBlurSeparable(it, w, h, radius = 2) }
        val smoothCb = grid.cb?.let { boxBlurSeparable(it, w, h, radius = 2) }
        val smoothCr = grid.cr?.let { boxBlurSeparable(it, w, h, radius = 2) }

        // Use light smoothing (radius=1) for Sobel edges so crisp page boundaries don't flatten
        // below dense internal text; keep radius=2 smoothing for region segmentation masks.
        val edgeLuma = boxBlurSeparable(grid.luma, w, h, radius = 1)
        val edgeCb = grid.cb?.let { boxBlurSeparable(it, w, h, radius = 1) }
        val edgeCr = grid.cr?.let { boxBlurSeparable(it, w, h, radius = 1) }
        val edges = computeMultiChannelSobelEdges(edgeLuma, edgeCb, edgeCr, w, h)
        val candidates = mutableListOf<Candidate>()

        // 1. Center-seed YCbCr segmentation — shines when a card or document is held in a hand
        //    or photographed against a cluttered room where outer borders contain mixed objects.
        if (smoothCb != null && smoothCr != null) {
            addCenterSeedYCbCrCandidates(candidates, smoothLuma, smoothCb, smoothCr, w, h, edges)
            addLocalRingContrastCandidates(candidates, smoothLuma, smoothCb, smoothCr, w, h, edges)
        } else {
            addCenterSeedLumaCandidates(candidates, smoothLuma, w, h, edges)
        }

        // 2. Border-background RGB distance masks (handles colored/patterned uniform desks)
        if (smoothR != null && smoothG != null && smoothB != null) {
            val (dist, borderDist) = computeBorderColorDistance(smoothR, smoothG, smoothB, w, h)
            val distStats = robustSpread(borderDist)
            // On a uniform desk a shadow can make one half darker and the other
            // lighter than the desk. Retain subtle colour differences across the transition.
            if (distStats <= 8f && median(borderDist) < 10f) {
                // The equal-brightness strip can split a single page into two blobs.
                // Join the visible parts via their hull, then require edge support on all sides.
                val mask = morphOpen(thresholdMask(dist, 16f), w, h)
                val boundary = extractBoundaryPoints(mask, w, h)
                if (boundary.size >= 12) {
                    findMaxAreaQuad(simplifyClosedPolygon(convexHull(boundary), 20))
                        ?.let { orderCorners(it) }
                        ?.takeIf { isValidConvexQuad(it, w, h) }
                        ?.let { candidates += Candidate(it, MIN_CONFIDENCE_SCORE) }
                }
            }
            addMaskCandidate(candidates, thresholdMask(dist, max(22f, distStats * 2.2f)), w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
            addMaskCandidate(candidates, thresholdMask(dist, max(36f, distStats * 3.3f)), w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
        }

        // 3. Border-background luma distance masks (light-on-dark and dark-on-light desks)
        val borderLuma = sampleBorderValues(smoothLuma, w, h)
        val bgLumaMedian = median(borderLuma)
        val bgLumaSpread = robustSpread(borderLuma)
        val lumaDiff = FloatArray(w * h) { i -> abs(smoothLuma[i] - bgLumaMedian) }
        addMaskCandidate(candidates, thresholdMask(lumaDiff, max(18f, bgLumaSpread * 2.2f)), w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
        addMaskCandidate(candidates, thresholdMask(lumaDiff, max(30f, bgLumaSpread * 3.2f)), w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)

        // A pale sheet on a light table can be closer to the table than to its own ink.
        // Segment bright paper independently of printed text and dark clutter.
        if (bgLumaSpread < 12f && bgLumaMedian > 140f) {
            addMaskCandidate(candidates, BooleanArray(w*h) { grid.luma[it] > bgLumaMedian + 12f },
                w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
        }

        // 4. Otsu bimodal threshold masks (recovers when one side touches the frame edge)
        val otsu = computeOtsuThreshold(smoothLuma)
        if (otsu.separation >= 24f) {
            addMaskCandidate(candidates, BooleanArray(w * h) { i -> smoothLuma[i] >= otsu.threshold }, w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
            addMaskCandidate(candidates, BooleanArray(w * h) { i -> smoothLuma[i] <= otsu.threshold }, w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)

            val tightBrightThr = min(245f, otsu.threshold + otsu.separation * 0.16f)
            addMaskCandidate(candidates, BooleanArray(w * h) { i -> smoothLuma[i] >= tightBrightThr }, w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
        }

        // 5. Oriented edge-density fallback for low-contrast scenes
        detectEdgeDensityQuad(edges, w, h)?.let { rect ->
            val ordered = orderCorners(rect)
            if (isValidConvexQuad(ordered, w, h)) {
                val score = scoreQuad(
                    ordered, w, h, edges,
                    luma = smoothLuma, cb = smoothCb, cr = smoothCr,
                    fillRatio = 0.88f, borderTouchCount = 0
                )
                if (score >= MIN_CONFIDENCE_SCORE) {
                    candidates += Candidate(ordered, score * 0.92f)
                }
            }
        }

        val best = candidates.maxByOrNull { it.score }
            ?: return DocumentQuad.DEFAULT_FULL_FRAME

        if (best.score < MIN_CONFIDENCE_SCORE) {
            return DocumentQuad.DEFAULT_FULL_FRAME
        }

        // If a tight color-matched card quad accidentally trimmed off a colored header/footer band
        // (common on Driving Licences, Aadhaar cards, and invoices), snap outward to the outer edge.
        val finalQuad = expandForBorderedBands(best.quad, w, h, edges, smoothLuma, smoothCb, smoothCr)

        if (pixels != null) {
            val alternatives = listOf(Candidate(finalQuad, best.score + 0.16f)) + candidates
            fun verify(options: List<Candidate>) = options.distinctBy { it.quad }.mapNotNull { candidate ->
                val points = candidate.quad.map { Pt(it.x * width / (w - 1), it.y * height / (h - 1)) }
                refineBoundary(points, pixels, width, height, candidate.score)
            }
            // If brightness and centre segmentation failed, separate colour from
            // lighting. Try both sides of the scene's chroma histogram split so
            // paper can be warmer or cooler than the surrounding surface.
            val verified = verify(alternatives).ifEmpty {
                val extra = mutableListOf<Candidate>()
                for (channel in listOfNotNull(smoothCb, smoothCr)) {
                    val split = computeOtsuThreshold(channel)
                    if (split.separation < 10f) continue
                    for (sign in listOf(-1, 1)) for (bias in listOf(0f, 0.25f, -0.25f)) {
                        val mask = BooleanArray(w * h) {
                            sign * (channel[it] - split.threshold) > bias * split.separation
                        }
                        addMaskCandidate(extra, mask, w, h, edges, smoothLuma, smoothCb, smoothCr, preferTight = false)
                    }
                }
                verify(extra.filter { it.score >= MIN_CONFIDENCE_SCORE })
            }
            val strongest = verified.maxByOrNull { it.score } ?: return DocumentQuad.DEFAULT_FULL_FRAME
            // A printed column or a shadow boundary can appear stronger than the paper.
            // Prefer a supported extension when three of the four page edges still agree.
            val area = polygonArea(strongest.quad)
            val tolerance = max(3f, max(width, height) * 0.009f)
            val refined = verified.filter { candidate ->
                candidate.supportedEnds && candidate.score >= strongest.score - 0.32f &&
                    polygonArea(candidate.quad) > area * 1.08f &&
                    matchingSides(strongest.quad, candidate.quad, tolerance) >= 3
            }.maxByOrNull { polygonArea(it.quad) } ?: strongest
            val q = alignToPaper(refined.quad, pixels, width, height).map { NormalizedPoint((it.x / width).coerceIn(0f, 1f), (it.y / height).coerceIn(0f, 1f)) }
            return DocumentQuad(q[0], q[1], q[2], q[3])
        }

        return DocumentQuad(
            topLeft = NormalizedPoint((finalQuad[0].x / (w - 1f)).coerceIn(0f, 1f), (finalQuad[0].y / (h - 1f)).coerceIn(0f, 1f)),
            topRight = NormalizedPoint((finalQuad[1].x / (w - 1f)).coerceIn(0f, 1f), (finalQuad[1].y / (h - 1f)).coerceIn(0f, 1f)),
            bottomRight = NormalizedPoint((finalQuad[2].x / (w - 1f)).coerceIn(0f, 1f), (finalQuad[2].y / (h - 1f)).coerceIn(0f, 1f)),
            bottomLeft = NormalizedPoint((finalQuad[3].x / (w - 1f)).coerceIn(0f, 1f), (finalQuad[3].y / (h - 1f)).coerceIn(0f, 1f))
        )
    }

    /**
     * Samples the central region to estimate the card/document's color signature in YCbCr.
     * Heavy chroma weighting (Cb, Cr) separates cool/white cards cleanly from warm skin (hands)
     * and stays robust across uneven lighting and shadows on the document surface.
     */
    private fun expandForBorderedBands(
        quad: List<Pt>,
        w: Int,
        h: Int,
        edges: EdgeField,
        luma: FloatArray,
        cb: FloatArray?,
        cr: FloatArray?
    ): List<Pt> {
        val current = quad.toMutableList()
        // For each side, check outward 3..12% along the side normal for a crisp outer band boundary
        // whose perpendicular side edges ALSO continue straight out to that band.
        for (side in 0 until 4) {
            val i0 = side
            val i1 = (side + 1) % 4
            val a = current[i0]
            val b = current[i1]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 12f) continue

            // Outward normal for CW quad in image coordinates (y down).
            val outX = dy / len
            val outY = -dx / len
            val maxShift = (min(w, h) * 0.11f).toInt().coerceAtLeast(6)
            val minShift = max(3, (min(w, h) * 0.025f).toInt())

            var bestShift = 0
            var bestBandScore = 0f

            for (shift in minShift..maxShift) {
                val na = Pt(a.x + outX * shift, a.y + outY * shift)
                val nb = Pt(b.x + outX * shift, b.y + outY * shift)
                if (na.x < 2f || na.x > w - 3f || na.y < 2f || na.y > h - 3f) break
                if (nb.x < 2f || nb.x > w - 3f || nb.y < 2f || nb.y > h - 3f) break

                // 1. Check that the band strip between old and new edge is uniform enough AND
                //    both side edges continue cleanly through it.
                val sideEdgeHits = edgeSupportAlongSegment(a, na, outX, outY, w, h, edges) +
                    edgeSupportAlongSegment(b, nb, outX, outY, w, h, edges)
                if (sideEdgeHits < 1.35f) continue

                // 2. Check that the new outer edge has strong Sobel gradient support.
                val outerEdgeHit = edgeSupportAlongSegment(na, nb, dx / len, dy / len, w, h, edges)
                if (outerEdgeHit < 0.72f) continue

                // 3. Check color contrast across the new outer edge (band vs outer background).
                val contrast = acrossSegmentContrast(na, nb, -outX, -outY, w, h, luma, cb, cr)
                if (contrast < 0.50f) continue

                val bandScore = outerEdgeHit * 0.45f + (sideEdgeHits * 0.5f) * 0.30f + contrast * 0.25f
                if (bandScore > bestBandScore) {
                    bestBandScore = bandScore
                    bestShift = shift
                }
            }

            if (bestShift > 0) {
                val candidate = current.toMutableList()
                candidate[i0] = Pt(a.x + outX * bestShift, a.y + outY * bestShift)
                candidate[i1] = Pt(b.x + outX * bestShift, b.y + outY * bestShift)
                if (isValidConvexQuad(candidate, w, h)) {
                    current[i0] = candidate[i0]
                    current[i1] = candidate[i1]
                }
            }
        }
        return current
    }

    private fun edgeSupportAlongSegment(
        a: Pt,
        b: Pt,
        tx: Float,
        ty: Float,
        w: Int,
        h: Int,
        edges: EdgeField
    ): Float {
        val len = hypot(b.x - a.x, b.y - a.y)
        if (len < 2f) return 0f
        val nx = -ty
        val ny = tx
        val samples = max(4, (len / 2.5f).roundToInt())
        var hits = 0
        for (s in 1 until samples) {
            val t = s.toFloat() / samples
            val px = a.x + (b.x - a.x) * t
            val py = a.y + (b.y - a.y) * t
            var maxMag = 0f
            for (d in -2..2) {
                val sx = (px + nx * d).roundToInt().coerceIn(0, w - 1)
                val sy = (py + ny * d).roundToInt().coerceIn(0, h - 1)
                val m = edges.mag[sy * w + sx]
                if (m > maxMag) maxMag = m
            }
            if (maxMag >= edges.strongThreshold) hits++
        }
        return hits.toFloat() / max(1, samples - 1)
    }

    private fun acrossSegmentContrast(
        a: Pt,
        b: Pt,
        inX: Float,
        inY: Float,
        w: Int,
        h: Int,
        luma: FloatArray,
        cb: FloatArray?,
        cr: FloatArray?
    ): Float {
        val len = hypot(b.x - a.x, b.y - a.y)
        if (len < 4f) return 0f
        val step = max(3, min(w, h) / 40)
        val samples = max(8, (len / 4f).roundToInt())
        var sum = 0f
        for (s in 1 until samples) {
            val t = s.toFloat() / samples
            val px = a.x + (b.x - a.x) * t
            val py = a.y + (b.y - a.y) * t
            val ix = (px + inX * step).roundToInt().coerceIn(0, w - 1)
            val iy = (py + inY * step).roundToInt().coerceIn(0, h - 1)
            val ox = (px - inX * step).roundToInt().coerceIn(0, w - 1)
            val oy = (py - inY * step).roundToInt().coerceIn(0, h - 1)
            val iIdx = iy * w + ix
            val oIdx = oy * w + ox
            val dyDiff = abs(luma[iIdx] - luma[oIdx])
            val chromaDiff = if (cb != null && cr != null) {
                hypot(cb[iIdx] - cb[oIdx], cr[iIdx] - cr[oIdx]) * 2.4f
            } else {
                0f
            }
            sum += ((max(dyDiff, chromaDiff) - 18f) / 54f).coerceIn(0f, 1f)
        }
        return (sum / max(1, samples - 1)).coerceIn(0f, 1f)
    }

    private fun addCenterSeedYCbCrCandidates(
        candidates: MutableList<Candidate>,
        luma: FloatArray,
        cb: FloatArray,
        cr: FloatArray,
        w: Int,
        h: Int,
        edges: EdgeField
    ) {
        val x0 = (w * 0.43f).toInt().coerceIn(0, w - 1)
        val x1 = (w * 0.57f).toInt().coerceIn(x0, w - 1)
        val y0 = (h * 0.43f).toInt().coerceIn(0, h - 1)
        val y1 = (h * 0.57f).toInt().coerceIn(y0, h - 1)

        val seedY = ArrayList<Float>()
        val seedCb = ArrayList<Float>()
        val seedCr = ArrayList<Float>()
        for (y in y0..y1) {
            val row = y * w
            for (x in x0..x1) {
                val idx = row + x
                seedY += luma[idx]
                seedCb += cb[idx]
                seedCr += cr[idx]
            }
        }
        val medY = median(seedY.toFloatArray())
        val medCb = median(seedCb.toFloatArray())
        val medCr = median(seedCr.toFloatArray())

        // Chroma-heavy distance (separates blue/white card from warm skin fingers effortlessly)
        val chromaDist = FloatArray(w * h) { i ->
            val dy = abs(luma[i] - medY) * 0.45f
            val dcb = abs(cb[i] - medCb) * 2.1f
            val dcr = abs(cr[i] - medCr) * 2.1f
            sqrt(dy * dy + dcb * dcb + dcr * dcr)
        }
        // Pure chroma distance (even more shadow-invariant for colored/cool ID cards on skin)
        val pureChromaDist = FloatArray(w * h) { i ->
            val dcb = cb[i] - medCb
            val dcr = cr[i] - medCr
            hypot(dcb, dcr)
        }

        // Moderate & tight thresholds for YCbCr seed matching
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> chromaDist[i] <= 24f }, w, h, edges, luma, cb, cr, preferTight = true)
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> chromaDist[i] <= 34f }, w, h, edges, luma, cb, cr, preferTight = true)
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> chromaDist[i] <= 46f }, w, h, edges, luma, cb, cr, preferTight = true)
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> pureChromaDist[i] <= 9f }, w, h, edges, luma, cb, cr, preferTight = true)
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> pureChromaDist[i] <= 13f }, w, h, edges, luma, cb, cr, preferTight = true)
    }

    /**
     * Foreground-vs-local-surroundings segmentation (e.g. Driving Licence or Aadhaar held in a hand).
     * Samples the dominant surrounding color (e.g. warm skin/palm) around the card region and
     * marks everything meaningfully different from that surrounding color as foreground — so
     * colored top header bands, emblems, chips, and photos stay attached to the card body.
     */
    private fun addLocalRingContrastCandidates(
        candidates: MutableList<Candidate>,
        luma: FloatArray,
        cb: FloatArray,
        cr: FloatArray,
        w: Int,
        h: Int,
        edges: EdgeField
    ) {
        // Compute center card median chroma to separate card pixels from surrounding hand/desk pixels.
        val cx0 = (w * 0.44f).toInt().coerceIn(0, w - 1)
        val cx1 = (w * 0.56f).toInt().coerceIn(cx0, w - 1)
        val cy0 = (h * 0.44f).toInt().coerceIn(0, h - 1)
        val cy1 = (h * 0.56f).toInt().coerceIn(cy0, h - 1)
        val seedCb = ArrayList<Float>()
        val seedCr = ArrayList<Float>()
        for (y in cy0..cy1) {
            val row = y * w
            for (x in cx0..cx1) {
                seedCb += cb[row + x]
                seedCr += cr[row + x]
            }
        }
        val medSeedCb = median(seedCb.toFloatArray())
        val medSeedCr = median(seedCr.toFloatArray())

        // Sample a mid-frame ring (outside core center, inside outer clutter) and collect pixels
        // that differ in chroma from the center seed — this isolates the immediate surface (hand/mat).
        val rx0 = (w * 0.14f).toInt()
        val rx1 = (w * 0.86f).toInt()
        val ry0 = (h * 0.18f).toInt()
        val ry1 = (h * 0.82f).toInt()
        val ringY = ArrayList<Float>()
        val ringCb = ArrayList<Float>()
        val ringCr = ArrayList<Float>()
        for (y in ry0..ry1 step 2) {
            val row = y * w
            for (x in rx0..rx1 step 2) {
                if (x in cx0..cx1 && y in cy0..cy1) continue
                val idx = row + x
                val chromaFromCenter = hypot(cb[idx] - medSeedCb, cr[idx] - medSeedCr)
                if (chromaFromCenter >= 10f) {
                    ringY += luma[idx]
                    ringCb += cb[idx]
                    ringCr += cr[idx]
                }
            }
        }
        if (ringCb.size < 40) return

        val bgY = median(ringY.toFloatArray())
        val bgCb = median(ringCb.toFloatArray())
        val bgCr = median(ringCr.toFloatArray())

        // Reject if the center is essentially the same color as the sampled ring.
        if (hypot(medSeedCb - bgCb, medSeedCr - bgCr) < 12f) return

        val distFromBg = FloatArray(w * h) { i ->
            val dy = abs(luma[i] - bgY) * 0.40f
            val dcb = abs(cb[i] - bgCb) * 2.1f
            val dcr = abs(cr[i] - bgCr) * 2.1f
            sqrt(dy * dy + dcb * dcb + dcr * dcr)
        }
        // Threshold everything distinct from the surrounding hand/desk (keeps colored headers!).
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> distFromBg[i] >= 28f }, w, h, edges, luma, cb, cr, preferTight = true)
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> distFromBg[i] >= 38f }, w, h, edges, luma, cb, cr, preferTight = true)
    }

    private fun addCenterSeedLumaCandidates(
        candidates: MutableList<Candidate>,
        luma: FloatArray,
        w: Int,
        h: Int,
        edges: EdgeField
    ) {
        val x0 = (w * 0.43f).toInt().coerceIn(0, w - 1)
        val x1 = (w * 0.57f).toInt().coerceIn(x0, w - 1)
        val y0 = (h * 0.43f).toInt().coerceIn(0, h - 1)
        val y1 = (h * 0.57f).toInt().coerceIn(y0, h - 1)
        val seed = ArrayList<Float>()
        for (y in y0..y1) {
            val row = y * w
            for (x in x0..x1) seed += luma[row + x]
        }
        val medY = median(seed.toFloatArray())
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> abs(luma[i] - medY) <= 18f }, w, h, edges, luma, null, null, preferTight = true)
        addMaskCandidate(candidates, BooleanArray(w * h) { i -> abs(luma[i] - medY) <= 28f }, w, h, edges, luma, null, null, preferTight = true)
    }

    private fun addMaskCandidate(
        candidates: MutableList<Candidate>,
        rawMask: BooleanArray,
        w: Int,
        h: Int,
        edges: EdgeField,
        luma: FloatArray,
        cb: FloatArray?,
        cr: FloatArray?,
        preferTight: Boolean,
        target: Pt? = null
    ) {
        // Closing FIRST fills dark text lines, photos, and logos inside the page so opening
        // doesn't punch a giant hole in text-heavy documents; opening then breaks thin bridges.
        val cleaned = morphOpen(morphClose(rawMask, w, h), w, h)
        val blob = findBestDocumentBlob(cleaned, w, h, requireCenter = preferTight, target = target) ?: return
        val boundary = extractBoundaryPoints(blob.mask, w, h)
        if (boundary.size < 12) return

        val hull = convexHull(boundary)
        if (hull.size < 4) return

        val simplified = simplifyClosedPolygon(hull, maxVertices = 20)
        val baseQuad = findMaxAreaQuad(simplified) ?: return
        val orderedBase = orderCorners(baseQuad)
        if (!isValidConvexQuad(orderedBase, w, h)) return

        val refinedQuad = refineQuadWithFittedLines(orderedBase, boundary, w, h)
            ?.let { orderCorners(it) }
            ?.takeIf { isValidConvexQuad(it, w, h) }
            ?: orderedBase

        val quadArea = polygonArea(refinedQuad)
        if (quadArea <= 1f) return
        val fillRatio = (blob.area.toFloat() / quadArea).coerceIn(0f, 1.2f)

        val score = scoreQuad(
            refinedQuad, w, h, edges,
            luma = luma, cb = cb, cr = cr,
            fillRatio = fillRatio, borderTouchCount = blob.borderTouchCount
        )
        if (score > 0f) {
            candidates += Candidate(refinedQuad, score)
        }
    }

    private fun findBestDocumentBlob(
        mask: BooleanArray,
        w: Int,
        h: Int,
        requireCenter: Boolean,
        target: Pt?
    ): Blob? {
        val total = w * h
        val minArea = (total * MIN_QUAD_AREA_RATIO).toInt()
        val maxArea = (total * MAX_QUAD_AREA_RATIO).toInt()
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val cxTarget = w * 0.5f
        val cyTarget = h * 0.5f
        val maxDist = hypot(cxTarget, cyTarget)
        val centerIdx = (h / 2) * w + (w / 2)

        var bestBlob: Blob? = null
        var bestBlobScore = -1f

        for (start in 0 until total) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true

            var area = 0
            var minX = w
            var maxX = 0
            var minY = h
            var maxY = 0
            var sumX = 0L
            var sumY = 0L
            var topTouch = 0
            var bottomTouch = 0
            var leftTouch = 0
            var rightTouch = 0
            var containsCenter = false

            while (head < tail) {
                val idx = queue[head++]
                if (idx == centerIdx) containsCenter = true
                val x = idx % w
                val y = idx / w
                area++
                sumX += x
                sumY += y
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (y == 0) topTouch++
                if (y == h - 1) bottomTouch++
                if (x == 0) leftTouch++
                if (x == w - 1) rightTouch++

                if (x > 0 && mask[idx - 1] && !visited[idx - 1]) {
                    visited[idx - 1] = true
                    queue[tail++] = idx - 1
                }
                if (x < w - 1 && mask[idx + 1] && !visited[idx + 1]) {
                    visited[idx + 1] = true
                    queue[tail++] = idx + 1
                }
                if (y > 0 && mask[idx - w] && !visited[idx - w]) {
                    visited[idx - w] = true
                    queue[tail++] = idx - w
                }
                if (y < h - 1 && mask[idx + w] && !visited[idx + w]) {
                    visited[idx + w] = true
                    queue[tail++] = idx + w
                }
            }

            if (area < minArea || area > maxArea) continue
            if (requireCenter && !containsCenter) continue
            if (target != null && (target.x < minX || target.x > maxX || target.y < minY || target.y > maxY)) continue

            val borderTouchCount =
                (if (topTouch > w * 0.25f) 1 else 0) +
                    (if (bottomTouch > w * 0.25f) 1 else 0) +
                    (if (leftTouch > h * 0.25f) 1 else 0) +
                    (if (rightTouch > h * 0.25f) 1 else 0)

            // Reject blobs that swallow 2+ borders heavily when coming from a center seed,
            // or 3+ borders in general (that's the background leaking out).
            if (borderTouchCount >= 3 || (requireCenter && borderTouchCount >= 2)) continue

            val bw = max(1, maxX - minX + 1)
            val bh = max(1, maxY - minY + 1)
            val rectangularity = area.toFloat() / (bw * bh).toFloat()
            if (rectangularity < 0.45f) continue

            val centerX = sumX.toFloat() / area
            val centerY = sumY.toFloat() / area
            val centerScore = (1f - (hypot(centerX - cxTarget, centerY - cyTarget) / maxDist)).coerceIn(0f, 1f)
            val areaNorm = (area.toFloat() / total).coerceIn(0f, 1f)
            val borderPenalty = borderTouchCount * 0.26f

            // Prioritize crisp rectangularity and center proximity over sheer blob size.
            val blobScore = rectangularity * 0.48f + centerScore * 0.36f + areaNorm * 0.28f - borderPenalty
            if (blobScore > bestBlobScore) {
                val compMask = BooleanArray(total)
                for (i in 0 until tail) compMask[queue[i]] = true
                bestBlobScore = blobScore
                bestBlob = Blob(
                    mask = compMask,
                    area = area,
                    borderTouchCount = borderTouchCount
                )
            }
        }
        return bestBlob
    }

    private fun extractBoundaryPoints(mask: BooleanArray, w: Int, h: Int): List<Pt> {
        val pts = ArrayList<Pt>(w * 2 + h * 2)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (!mask[row + x]) continue
                val isBorder = x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                    !mask[row + x - 1] || !mask[row + x + 1] ||
                    !mask[row - w + x] || !mask[row + w + x]
                if (isBorder) pts += Pt(x.toFloat(), y.toFloat())
            }
        }
        return pts
    }

    /** Andrew's monotone chain convex hull. */
    private fun convexHull(points: List<Pt>): List<Pt> {
        if (points.size <= 3) return points
        val sorted = points.sortedWith(compareBy<Pt> { it.x }.thenBy { it.y })
        val lower = ArrayList<Pt>()
        for (p in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0f) {
                lower.removeAt(lower.lastIndex)
            }
            lower += p
        }
        val upper = ArrayList<Pt>()
        for (i in sorted.lastIndex downTo 0) {
            val p = sorted[i]
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0f) {
                upper.removeAt(upper.lastIndex)
            }
            upper += p
        }
        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        return lower + upper
    }

    /** Iteratively drops the hull vertex with the smallest triangle area contribution. */
    private fun simplifyClosedPolygon(hull: List<Pt>, maxVertices: Int): List<Pt> {
        if (hull.size <= maxVertices) return hull
        val pts = hull.toMutableList()
        while (pts.size > maxVertices) {
            var removeIdx = 0
            var minArea = Float.MAX_VALUE
            val n = pts.size
            for (i in 0 until n) {
                val prev = pts[(i - 1 + n) % n]
                val curr = pts[i]
                val next = pts[(i + 1) % n]
                val area = abs(cross(prev, curr, next))
                if (area < minArea) {
                    minArea = area
                    removeIdx = i
                }
            }
            pts.removeAt(removeIdx)
        }
        return pts
    }

    /** Exact maximum-area inscribed quadrilateral on a small simplified convex hull. */
    private fun findMaxAreaQuad(hull: List<Pt>): List<Pt>? {
        val n = hull.size
        if (n < 4) return null
        if (n == 4) return hull

        var bestArea = -1f
        var bestI = 0
        var bestJ = 1
        var bestK = 2
        var bestL = 3

        for (i in 0 until n - 3) {
            val pi = hull[i]
            for (j in i + 1 until n - 2) {
                val pj = hull[j]
                for (k in j + 1 until n - 1) {
                    val pk = hull[k]
                    val tri1 = abs(cross(pi, pj, pk))
                    for (l in k + 1 until n) {
                        val pl = hull[l]
                        val area = tri1 + abs(cross(pi, pk, pl))
                        if (area > bestArea) {
                            bestArea = area
                            bestI = i
                            bestJ = j
                            bestK = k
                            bestL = l
                        }
                    }
                }
            }
        }
        return listOf(hull[bestI], hull[bestJ], hull[bestK], hull[bestL])
    }

    /**
     * Fits a line via **trimmed total least squares** (2D PCA with 1-step outlier rejection)
     * to the boundary points belonging to each side of [quad], excluding the 10% corner tips
     * so rounded ID card corners and overlapping fingers don't skew the edges.
     */
    private fun refineQuadWithFittedLines(
        quad: List<Pt>,
        boundary: List<Pt>,
        w: Int,
        h: Int
    ): List<Pt>? {
        val distTol = max(3f, min(w, h) * 0.045f)
        val lines = Array<Line2D?>(4) { null }

        for (side in 0 until 4) {
            val a = quad[side]
            val b = quad[(side + 1) % 4]
            val abx = b.x - a.x
            val aby = b.y - a.y
            val lenSq = abx * abx + aby * aby
            if (lenSq < 16f) return null
            val len = sqrt(lenSq)

            val sidePts = ArrayList<Pt>()
            for (p in boundary) {
                val t = ((p.x - a.x) * abx + (p.y - a.y) * aby) / lenSq
                if (t < 0.10f || t > 0.90f) continue
                val perp = abs((p.x - a.x) * aby - (p.y - a.y) * abx) / len
                if (perp <= distTol) {
                    sidePts += p
                }
            }

            lines[side] = fitLineTlsTrimmed(sidePts) ?: Line2D(a.x, a.y, abx / len, aby / len)
        }

        val refined = ArrayList<Pt>(4)
        for (i in 0 until 4) {
            val prevLine = lines[(i + 3) % 4] ?: return null
            val currLine = lines[i] ?: return null
            val hit = intersectLines(prevLine, currLine) ?: return null
            if (hit.x < -w * 0.10f || hit.x > w * 1.10f || hit.y < -h * 0.10f || hit.y > h * 1.10f) {
                return null
            }
            refined += Pt(hit.x.coerceIn(0f, (w - 1).toFloat()), hit.y.coerceIn(0f, (h - 1).toFloat()))
        }
        return refined
    }

    private fun matchingSides(inner: List<Pt>, outer: List<Pt>, tolerance: Float): Int =
        (0..3).count { i ->
            val j = (i + 1) % 4
            val a = outer[i]
            val dx = outer[j].x - a.x
            val dy = outer[j].y - a.y
            val limit = tolerance * hypot(dx, dy)
            fun near(p: Pt) = abs((p.x - a.x) * dy - (p.y - a.y) * dx) <= limit
            near(inner[i]) && near(inner[j])
        }

    // Search along each side's normal at source resolution. Require a coherent line
    // over most of the side so a shadow, printed line or nearby object cannot pull a corner.
    private fun refineBoundary(q: List<Pt>, pixels: IntArray, w: Int, h: Int, score: Float): Candidate? {
        val radius = (max(w, h) / 28).coerceIn(6, 48)
        val lines = mutableListOf<Line2D>()
        var support = 0f
        var supportedEnds = true
        for (i in 0..3) {
            val a = q[i]
            val b = q[(i+1)%4]
            val length = hypot(b.x-a.x, b.y-a.y)
            if (length < 12f) return null
            val nx = (a.y-b.y)/length
            val ny = (b.x-a.x)/length
            val hits = mutableListOf<Pt>()
            for (j in 0 until 48) {
                val t = 0.06f + j * 0.88f / 47
                val x = a.x + t*(b.x-a.x)
                val y = a.y + t*(b.y-a.y)
                var strongest = 24f
                var hit: Pt? = null
                for (d in -radius..radius) {
                    val px = x + nx*d
                    val py = y + ny*d
                    if (px < 2 || py < 2 || px >= w-2 || py >= h-2) continue
                    val inside = pixels[(py+ny*1.5f).toInt()*w + (px+nx*1.5f).toInt()]
                    val outside = pixels[(py-ny*1.5f).toInt()*w + (px-nx*1.5f).toInt()]
                    val contrast = abs((inside and 255)-(outside and 255)) +
                        abs((inside shr 8 and 255)-(outside shr 8 and 255)) +
                        abs((inside shr 16 and 255)-(outside shr 16 and 255))
                    val strength = contrast * (1f - 0.25f*abs(d)/radius)
                    if (strength > strongest) {
                        strongest = strength
                        hit = Pt(px, py)
                    }
                }
                hit?.let { hits.add(it) }
            }
            // Deterministic consensus fit using pairs separated along the edge.
            if (hits.size < 16) return null
            var best = emptyList<Pt>()
            for (j in 0 until hits.size/2 step 3) for (k in j+hits.size/2 until hits.size step 3) {
                val u = hits[j]
                val v = hits[k]
                val dx = v.x-u.x
                val dy = v.y-u.y
                val len = hypot(dx, dy)
                if (abs(dx*nx+dy*ny) > len*0.23f) continue
                val inliers = hits.filter { abs((it.x-u.x)*dy - (it.y-u.y)*dx) <= 2.2f*len }
                if (inliers.size > best.size) best = inliers
            }
            if (best.size < 16) return null
            // An isolated desk stripe may align with the page but has no connecting sides.
            fun position(p: Pt) = ((p.x-a.x)*ny - (p.y-a.y)*nx) / length
            if (position(best.first()) > 0.18f || position(best.last()) < 0.82f) supportedEnds = false
            val line = fitLineTls(best) ?: return null
            // Place the visible automatic guide just inside the transition. This is
            // at most 1.5 detection pixels and never applied to a hand-adjusted quad.
            val inset = min(1.5f, length * 0.005f)
            lines += line.copy(px = line.px + nx * inset, py = line.py + ny * inset)
            support += best.size / 192f
        }
        if (support < 0.58f) return null
        val corners = (0..3).map { i ->
            val p = intersectLines(lines[(i+3)%4], lines[i]) ?: return null
            if (hypot(p.x-q[i].x, p.y-q[i].y) > radius*2) return null
            p
        }
        for (i in 0..3) {
            val a = corners[i]
            val b = corners[(i+1)%4]
            val c = corners[(i+2)%4]
            if ((b.x-a.x)*(c.y-b.y) <= (b.y-a.y)*(c.x-b.x)) return null
        }
        return Candidate(corners, score * 0.35f + support, supportedEnds)
    }

    private fun fitLineTlsTrimmed(pts: List<Pt>): Line2D? {
        val initial = fitLineTls(pts) ?: return null
        if (pts.size < 12) return initial

        // Keep the closest 75% of points to the initial line to ignore fingers / edge notches.
        val residuals = pts.map { p ->
            val d = abs((p.x - initial.px) * initial.dy - (p.y - initial.py) * initial.dx)
            p to d
        }.sortedBy { it.second }
        val keepCount = max(6, (residuals.size * 0.75f).toInt())
        val inliers = residuals.take(keepCount).map { it.first }
        return fitLineTls(inliers) ?: initial
    }

    private fun fitLineTls(pts: List<Pt>): Line2D? {
        if (pts.size < 6) return null
        var mx = 0.0
        var my = 0.0
        for (p in pts) {
            mx += p.x
            my += p.y
        }
        mx /= pts.size
        my /= pts.size

        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        for (p in pts) {
            val dx = p.x - mx
            val dy = p.y - my
            sxx += dx * dx
            syy += dy * dy
            sxy += dx * dy
        }
        if (sxx + syy < 1e-3) return null

        val diff = sxx - syy
        val eig = 0.5 * (sxx + syy + sqrt(diff * diff + 4.0 * sxy * sxy))
        val vx = eig - syy
        val vy = sxy
        val vLen = hypot(vx, vy)
        val (dx, dy) = if (vLen > 1e-6) {
            Pair((vx / vLen).toFloat(), (vy / vLen).toFloat())
        } else if (sxx >= syy) {
            Pair(1f, 0f)
        } else {
            Pair(0f, 1f)
        }
        return Line2D(mx.toFloat(), my.toFloat(), dx, dy)
    }

    private fun intersectLines(l1: Line2D, l2: Line2D): Pt? {
        val denom = l1.dx * l2.dy - l1.dy * l2.dx
        if (abs(denom) < 0.08f) return null
        val rx = l2.px - l1.px
        val ry = l2.py - l1.py
        val t = (rx * l2.dy - ry * l2.dx) / denom
        return Pt(l1.px + t * l1.dx, l1.py + t * l1.dy)
    }

    /** Orders 4 corners strictly clockwise starting at top-left: [TL, TR, BR, BL]. */
    private fun orderCorners(pts: List<Pt>): List<Pt> {
        val tl = pts.minByOrNull { it.x + it.y } ?: pts[0]
        val br = pts.maxByOrNull { it.x + it.y } ?: pts[2]
        val tr = pts.maxByOrNull { it.x - it.y } ?: pts[1]
        val bl = pts.minByOrNull { it.x - it.y } ?: pts[3]
        return listOf(tl, tr, br, bl)
    }

    private fun isValidConvexQuad(q: List<Pt>, w: Int, h: Int): Boolean {
        if (q.size != 4) return false
        val totalArea = (w * h).toFloat()
        val area = polygonArea(q)
        val areaRatio = area / totalArea
        if (areaRatio < MIN_QUAD_AREA_RATIO || areaRatio > MAX_QUAD_AREA_RATIO) return false

        val minSidePx = min(w, h) * MIN_SIDE_LENGTH
        for (i in 0 until 4) {
            val a = q[i]
            val b = q[(i + 1) % 4]
            val c = q[(i + 2) % 4]
            if (hypot(b.x - a.x, b.y - a.y) < minSidePx) return false
            if (cross(a, b, c) <= 0f) return false
            val angle = interiorAngleDegrees(a, b, c)
            if (angle < 35f || angle > 145f) return false
        }
        return true
    }

    private fun scoreQuad(
        q: List<Pt>,
        w: Int,
        h: Int,
        edges: EdgeField,
        luma: FloatArray,
        cb: FloatArray?,
        cr: FloatArray?,
        fillRatio: Float,
        borderTouchCount: Int
    ): Float {
        val totalArea = (w * h).toFloat()
        val areaRatio = polygonArea(q) / totalArea

        // Don't unfairly penalize compact ID cards (6%-15%) as long as their edges & fill are crisp.
        val areaScore = when {
            areaRatio < 0.055f -> 0.55f
            areaRatio <= 0.84f -> 1f
            areaRatio <= 0.93f -> 1f - (areaRatio - 0.84f) / 0.09f * 0.55f
            else -> 0.2f
        }

        // Fill ratio: how closely the segmented blob fills the fitted quad.
        val fillScore = when {
            fillRatio >= 0.86f -> 1f
            fillRatio >= 0.72f -> 0.65f + (fillRatio - 0.72f) / 0.14f * 0.35f
            fillRatio >= 0.55f -> 0.20f + (fillRatio - 0.55f) / 0.17f * 0.45f
            else -> 0f
        }
        if (fillScore <= 0f) return 0f

        // Corner angle regularity (ideal document/card corners are close to 90 degrees).
        var anglePenalty = 0f
        for (i in 0 until 4) {
            val deg = interiorAngleDegrees(q[i], q[(i + 1) % 4], q[(i + 2) % 4])
            anglePenalty += abs(deg - 90f) / 50f
        }
        val angleScore = (1f - anglePenalty / 4f).coerceIn(0f, 1f)

        // Multi-channel edge support — reward quads where ALL 4 sides lie on crisp straight edges
        // that actually separate two distinct color/brightness regions (inside vs outside).
        val (avgEdgeScore, minSideEdgeScore) = computeEdgeSupport(q, w, h, edges)
        val stepContrastScore = computeAcrossEdgeContrast(q, w, h, luma, cb, cr)
        val edgeScore = avgEdgeScore * 0.35f + minSideEdgeScore * 0.30f + stepContrastScore * 0.35f

        // Center coverage.
        val cx = (q[0].x + q[1].x + q[2].x + q[3].x) * 0.25f
        val cy = (q[0].y + q[1].y + q[2].y + q[3].y) * 0.25f
        val normDist = hypot(cx - w * 0.5f, cy - h * 0.5f) / hypot(w * 0.5f, h * 0.5f)
        val centerScore = (1f - normDist).coerceIn(0f, 1f)

        // Strong penalty for edges glued to the outer frame boundary (prevents selecting the whole photo/hand).
        val marginX = w * 0.028f
        val marginY = h * 0.028f
        var frameEdges = 0
        if (q[0].x <= marginX && q[3].x <= marginX) frameEdges++
        if (q[1].x >= w - 1 - marginX && q[2].x >= w - 1 - marginX) frameEdges++
        if (q[0].y <= marginY && q[1].y <= marginY) frameEdges++
        if (q[2].y >= h - 1 - marginY && q[3].y >= h - 1 - marginY) frameEdges++
        val framePenalty = frameEdges * 0.16f + borderTouchCount * 0.10f

        return (edgeScore * 0.39f + fillScore * 0.22f + angleScore * 0.16f + centerScore * 0.12f + areaScore * 0.11f) -
            framePenalty
    }

    /**
     * Measures how strongly each of the 4 sides separates two distinct color/luminance regions
     * (sampling 3-4 px inside vs 3-4 px outside the quad edge). This prevents locking onto
     * internal text blocks on white paper, where both sides of the edge are white margin.
     */
    private fun computeAcrossEdgeContrast(
        q: List<Pt>,
        w: Int,
        h: Int,
        luma: FloatArray,
        cb: FloatArray?,
        cr: FloatArray?
    ): Float {
        var sideSum = 0f
        var minSide = 1f
        val step = max(3, min(w, h) / 40)

        for (side in 0 until 4) {
            val a = q[side]
            val b = q[(side + 1) % 4]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 4f) return 0f
            // For clockwise quad in image coords (y down), inward normal is (-dy, dx).
            val inX = -dy / len
            val inY = dx / len
            val samples = max(8, (len / 4f).roundToInt())
            var strongStep = 0f

            for (s in 1 until samples) {
                val t = s.toFloat() / samples
                val px = a.x + dx * t
                val py = a.y + dy * t
                val ix = (px + inX * step).roundToInt().coerceIn(0, w - 1)
                val iy = (py + inY * step).roundToInt().coerceIn(0, h - 1)
                val ox = (px - inX * step).roundToInt().coerceIn(0, w - 1)
                val oy = (py - inY * step).roundToInt().coerceIn(0, h - 1)
                val iIdx = iy * w + ix
                val oIdx = oy * w + ox

                val dyDiff = abs(luma[iIdx] - luma[oIdx])
                val chromaDiff = if (cb != null && cr != null) {
                    hypot(cb[iIdx] - cb[oIdx], cr[iIdx] - cr[oIdx]) * 2.4f
                } else {
                    0f
                }
                val diff = max(dyDiff, chromaDiff)
                // Smoothly saturate from 18..72 so colored headers on dark desks score on par with bright body edges.
                strongStep += ((diff - 18f) / 54f).coerceIn(0f, 1f)
            }
            val ratio = strongStep / max(1, samples - 1)
            sideSum += ratio
            if (ratio < minSide) minSide = ratio
        }
        return ((sideSum / 4f) * 0.5f + minSide * 0.5f).coerceIn(0f, 1f)
    }

    private fun computeEdgeSupport(q: List<Pt>, w: Int, h: Int, edges: EdgeField): Pair<Float, Float> {
        val thr = edges.strongThreshold
        var sideHitsSum = 0f
        var minSideRatio = 1f

        for (side in 0 until 4) {
            val a = q[side]
            val b = q[(side + 1) % 4]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = hypot(dx, dy)
            if (len < 4f) return Pair(0f, 0f)
            val nx = -dy / len
            val ny = dx / len
            val samples = max(10, (len / 2.5f).roundToInt())
            var sideStrong = 0

            for (s in 1 until samples) {
                val t = s.toFloat() / samples
                val px = a.x + dx * t
                val py = a.y + dy * t
                var maxMag = 0f
                for (d in -2..2) {
                    val sx = (px + nx * d).roundToInt().coerceIn(0, w - 1)
                    val sy = (py + ny * d).roundToInt().coerceIn(0, h - 1)
                    val m = edges.mag[sy * w + sx]
                    if (m > maxMag) maxMag = m
                }
                if (maxMag >= thr) sideStrong++
            }
            val sideRatio = sideStrong.toFloat() / max(1, samples - 1)
            sideHitsSum += sideRatio
            if (sideRatio < minSideRatio) minSideRatio = sideRatio
        }

        return Pair((sideHitsSum / 4f).coerceIn(0f, 1f), minSideRatio.coerceIn(0f, 1f))
    }

    /**
     * Fallback for low-contrast documents where segmentation struggles.
     * Counts oriented strong edge pixels per row/column across a wide 2%..44% / 56%..98% band.
     */
    private fun detectEdgeDensityQuad(edges: EdgeField, w: Int, h: Int): List<Pt>? {
        val thr = edges.strongThreshold
        val colCount = FloatArray(w)
        val rowCount = FloatArray(h)

        for (y in 2 until h - 2) {
            val row = y * w
            for (x in 2 until w - 2) {
                val idx = row + x
                if (edges.mag[idx] < thr) continue
                val agx = abs(edges.gx[idx])
                val agy = abs(edges.gy[idx])
                if (agx > agy * 1.8f) colCount[x] += 1f
                if (agy > agx * 1.8f) rowCount[y] += 1f
            }
        }

        val left = findPeakDensityIndex(colCount, start = 2, end = (w * 0.44f).toInt(), minCount = h * 0.22f)
        val right = findPeakDensityIndex(colCount, start = (w * 0.56f).toInt(), end = w - 3, minCount = h * 0.22f)
        val top = findPeakDensityIndex(rowCount, start = 2, end = (h * 0.44f).toInt(), minCount = w * 0.22f)
        val bottom = findPeakDensityIndex(rowCount, start = (h * 0.56f).toInt(), end = h - 3, minCount = w * 0.22f)

        if (left < 0 || right < 0 || top < 0 || bottom < 0) return null
        if (right - left < w * 0.22f || bottom - top < h * 0.22f) return null

        return listOf(
            Pt(left.toFloat(), top.toFloat()),
            Pt(right.toFloat(), top.toFloat()),
            Pt(right.toFloat(), bottom.toFloat()),
            Pt(left.toFloat(), bottom.toFloat())
        )
    }

    private fun findPeakDensityIndex(counts: FloatArray, start: Int, end: Int, minCount: Float): Int {
        if (start >= end) return -1
        var bestIdx = -1
        var bestVal = minCount
        for (i in start..end) {
            val v = counts[i] +
                (if (i > 0) counts[i - 1] * 0.5f else 0f) +
                (if (i < counts.lastIndex) counts[i + 1] * 0.5f else 0f)
            if (v > bestVal) {
                bestVal = v
                bestIdx = i
            }
        }
        return bestIdx
    }

    /**
     * Multi-channel Sobel edge magnitude combining luma and chroma (Cb, Cr) gradients so
     * colored ID cards resting on skin or similarly-bright desks produce crisp edges.
     */
    private fun computeMultiChannelSobelEdges(
        luma: FloatArray,
        cb: FloatArray?,
        cr: FloatArray?,
        w: Int,
        h: Int
    ): EdgeField {
        val gxArr = FloatArray(w * h)
        val gyArr = FloatArray(w * h)
        val magArr = FloatArray(w * h)
        val hist = IntArray(256)
        var nonZero = 0

        for (y in 1 until h - 1) {
            val r0 = (y - 1) * w
            val r1 = y * w
            val r2 = (y + 1) * w
            for (x in 1 until w - 1) {
                val gxY = sobelX(luma, r0, r1, r2, x)
                val gyY = sobelY(luma, r0, r1, r2, x)
                val magY = (abs(gxY) + abs(gyY)) * 0.25f

                var bestMag = magY
                var bestGx = gxY * 0.25f
                var bestGy = gyY * 0.25f

                if (cb != null && cr != null) {
                    val gxCb = sobelX(cb, r0, r1, r2, x) * 2.0f
                    val gyCb = sobelY(cb, r0, r1, r2, x) * 2.0f
                    val magCb = (abs(gxCb) + abs(gyCb)) * 0.25f
                    if (magCb > bestMag) {
                        bestMag = magCb
                        bestGx = gxCb * 0.25f
                        bestGy = gyCb * 0.25f
                    }
                    val gxCr = sobelX(cr, r0, r1, r2, x) * 2.0f
                    val gyCr = sobelY(cr, r0, r1, r2, x) * 2.0f
                    val magCr = (abs(gxCr) + abs(gyCr)) * 0.25f
                    if (magCr > bestMag) {
                        bestMag = magCr
                        bestGx = gxCr * 0.25f
                        bestGy = gyCr * 0.25f
                    }
                }

                val idx = r1 + x
                gxArr[idx] = bestGx
                gyArr[idx] = bestGy
                magArr[idx] = bestMag
                val bin = bestMag.toInt().coerceIn(0, 255)
                if (bin > 2) {
                    hist[bin]++
                    nonZero++
                }
            }
        }

        val target = (nonZero * 0.78f).toInt()
        var acc = 0
        var p78 = 16f
        for (b in 0..255) {
            acc += hist[b]
            if (acc >= target) {
                p78 = b.toFloat()
                break
            }
        }
        return EdgeField(gxArr, gyArr, magArr, strongThreshold = p78.coerceIn(12f, 34f))
    }

    private fun sobelX(ch: FloatArray, r0: Int, r1: Int, r2: Int, x: Int): Float =
        -ch[r0 + x - 1] + ch[r0 + x + 1] -
            2f * ch[r1 + x - 1] + 2f * ch[r1 + x + 1] -
            ch[r2 + x - 1] + ch[r2 + x + 1]

    private fun sobelY(ch: FloatArray, r0: Int, r1: Int, r2: Int, x: Int): Float =
        -ch[r0 + x - 1] - 2f * ch[r0 + x] - ch[r0 + x + 1] +
            ch[r2 + x - 1] + 2f * ch[r2 + x] + ch[r2 + x + 1]

    private fun computeBorderColorDistance(
        r: FloatArray,
        g: FloatArray,
        b: FloatArray,
        w: Int,
        h: Int
    ): Pair<FloatArray, FloatArray> {
        val br = sampleBorderValues(r, w, h)
        val bg = sampleBorderValues(g, w, h)
        val bb = sampleBorderValues(b, w, h)
        val mr = median(br)
        val mg = median(bg)
        val mb = median(bb)

        val dist = FloatArray(w * h) { i ->
            val dr = r[i] - mr
            val dg = g[i] - mg
            val db = b[i] - mb
            sqrt(dr * dr + dg * dg + db * db)
        }
        val borderDist = FloatArray(br.size) { i ->
            val dr = br[i] - mr
            val dg = bg[i] - mg
            val db = bb[i] - mb
            sqrt(dr * dr + dg * dg + db * db)
        }
        return Pair(dist, borderDist)
    }

    private fun sampleBorderValues(data: FloatArray, w: Int, h: Int): FloatArray {
        val strip = max(2, min(w, h) / 24)
        val out = ArrayList<Float>((w + h) * strip * 2)
        for (y in 0 until h) {
            val row = y * w
            val inYBorder = y < strip || y >= h - strip
            for (x in 0 until w) {
                if (inYBorder || x < strip || x >= w - strip) {
                    out += data[row + x]
                }
            }
        }
        return out.toFloatArray()
    }

    private fun median(values: FloatArray): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.copyOf()
        sorted.sort()
        return sorted[sorted.size / 2]
    }

    private fun robustSpread(values: FloatArray): Float {
        if (values.isEmpty()) return 8f
        val med = median(values)
        val absDev = FloatArray(values.size) { i -> abs(values[i] - med) }
        return max(6f, median(absDev) * 1.4826f)
    }

    private data class OtsuResult(val threshold: Float, val separation: Float)

    private fun computeOtsuThreshold(luma: FloatArray): OtsuResult {
        val hist = IntArray(256)
        for (v in luma) hist[v.toInt().coerceIn(0, 255)]++
        val total = luma.size.toDouble()
        var sumAll = 0.0
        for (t in 0..255) sumAll += t * hist[t]

        var sumB = 0.0
        var wB = 0.0
        var maxVar = -1.0
        var bestT = 128
        var bestSep = 0.0

        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t * hist[t]
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val diff = mB - mF
            val betweenVar = wB * wF * diff * diff
            if (betweenVar > maxVar) {
                maxVar = betweenVar
                bestT = t
                bestSep = abs(diff)
            }
        }
        return OtsuResult(bestT.toFloat(), bestSep.toFloat())
    }

    private fun thresholdMask(values: FloatArray, threshold: Float): BooleanArray =
        BooleanArray(values.size) { i -> values[i] >= threshold }

    private fun morphOpen(mask: BooleanArray, w: Int, h: Int): BooleanArray =
        dilate3x3(erode3x3(mask, w, h), w, h)

    private fun morphClose(mask: BooleanArray, w: Int, h: Int): BooleanArray =
        erode3x3(dilate3x3(mask, w, h), w, h)

    private fun erode3x3(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(mask.size)
        for (y in 1 until h - 1) {
            val r0 = (y - 1) * w
            val r1 = y * w
            val r2 = (y + 1) * w
            for (x in 1 until w - 1) {
                out[r1 + x] =
                    mask[r0 + x - 1] && mask[r0 + x] && mask[r0 + x + 1] &&
                        mask[r1 + x - 1] && mask[r1 + x] && mask[r1 + x + 1] &&
                        mask[r2 + x - 1] && mask[r2 + x] && mask[r2 + x + 1]
            }
        }
        return out
    }

    private fun dilate3x3(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = BooleanArray(mask.size)
        for (y in 1 until h - 1) {
            val r0 = (y - 1) * w
            val r1 = y * w
            val r2 = (y + 1) * w
            for (x in 1 until w - 1) {
                out[r1 + x] =
                    mask[r0 + x - 1] || mask[r0 + x] || mask[r0 + x + 1] ||
                        mask[r1 + x - 1] || mask[r1 + x] || mask[r1 + x + 1] ||
                        mask[r2 + x - 1] || mask[r2 + x] || mask[r2 + x + 1]
            }
        }
        return out
    }

    private fun boxBlurSeparable(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f
                var cnt = 0
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                for (ix in x0..x1) {
                    sum += src[row + ix]
                    cnt++
                }
                tmp[row + x] = sum / cnt
            }
        }
        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f
                var cnt = 0
                for (iy in y0..y1) {
                    sum += tmp[iy * w + x]
                    cnt++
                }
                out[row + x] = sum / cnt
            }
        }
        return out
    }

    private fun downsampleArgb(pixels: IntArray, width: Int, height: Int, maxDim: Int): Grid {
        val scale = min(maxDim.toFloat() / max(width, height), 1f)
        val tw = max(16, (width * scale).roundToInt())
        val th = max(16, (height * scale).roundToInt())
        val luma = FloatArray(tw * th)
        val r = FloatArray(tw * th)
        val g = FloatArray(tw * th)
        val b = FloatArray(tw * th)
        val cb = FloatArray(tw * th)
        val cr = FloatArray(tw * th)

        for (y in 0 until th) {
            val sy = ((y.toFloat() / th) * height).toInt().coerceIn(0, height - 1)
            val sRow = sy * width
            val dRow = y * tw
            for (x in 0 until tw) {
                val sx = ((x.toFloat() / tw) * width).toInt().coerceIn(0, width - 1)
                val c = pixels[sRow + sx]
                val pr = ((c shr 16) and 0xFF).toFloat()
                val pg = ((c shr 8) and 0xFF).toFloat()
                val pb = (c and 0xFF).toFloat()
                val idx = dRow + x
                r[idx] = pr
                g[idx] = pg
                b[idx] = pb
                luma[idx] = pr * 0.299f + pg * 0.587f + pb * 0.114f
                cb[idx] = 128f - 0.168736f * pr - 0.331264f * pg + 0.5f * pb
                cr[idx] = 128f + 0.5f * pr - 0.418688f * pg - 0.081312f * pb
            }
        }
        return Grid(tw, th, luma, r, g, b, cb, cr)
    }

    private fun downsampleLuma(src: IntArray, width: Int, height: Int, maxDim: Int): Grid {
        val scale = min(maxDim.toFloat() / max(width, height), 1f)
        val tw = max(16, (width * scale).roundToInt())
        val th = max(16, (height * scale).roundToInt())
        val luma = FloatArray(tw * th)
        for (y in 0 until th) {
            val sy = ((y.toFloat() / th) * height).toInt().coerceIn(0, height - 1)
            val sRow = sy * width
            val dRow = y * tw
            for (x in 0 until tw) {
                val sx = ((x.toFloat() / tw) * width).toInt().coerceIn(0, width - 1)
                luma[dRow + x] = (src[sRow + sx] and 0xFF).toFloat()
            }
        }
        return Grid(tw, th, luma, null, null, null, null, null)
    }

    private fun cross(o: Pt, a: Pt, b: Pt): Float =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun polygonArea(q: List<Pt>): Float {
        var sum = 0f
        for (i in q.indices) {
            val a = q[i]
            val b = q[(i + 1) % q.size]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) * 0.5f
    }

    private fun interiorAngleDegrees(a: Pt, b: Pt, c: Pt): Float {
        val v1x = a.x - b.x
        val v1y = a.y - b.y
        val v2x = c.x - b.x
        val v2y = c.y - b.y
        val len1 = hypot(v1x, v1y)
        val len2 = hypot(v2x, v2y)
        if (len1 < 1e-4f || len2 < 1e-4f) return 0f
        val cos = ((v1x * v2x + v1y * v2y) / (len1 * len2)).coerceIn(-1f, 1f)
        return Math.toDegrees(acos(cos.toDouble())).toFloat()
    }
}
