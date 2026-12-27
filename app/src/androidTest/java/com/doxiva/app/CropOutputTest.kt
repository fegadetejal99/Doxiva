package com.doxiva.app

import android.graphics.*
import androidx.test.platform.app.InstrumentationRegistry
import com.doxiva.core.common.AppResult
import com.doxiva.core.data.processing.AndroidDocumentImageProcessor
import com.doxiva.core.data.pdf.PdfBoxPdfService
import com.doxiva.core.model.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.hypot
import kotlin.random.Random

class CropOutputTest {
    private val processor = AndroidDocumentImageProcessor()

    private fun scene(rect: Rect, number: Int, scale: Int = 1): ByteArray {
        val bmp = Bitmap.createBitmap(480 * scale, 640 * scale, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale.toFloat(), scale.toFloat())
        canvas.drawColor(if (number % 2 == 0) Color.rgb(80, 52, 32) else Color.LTGRAY)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(rect.left.toFloat(), 0f, rect.right.toFloat(), 0f,
            Color.rgb(180, 174, 164), Color.WHITE, Shader.TileMode.CLAMP)
        canvas.drawRect(rect, paint)
        paint.shader = null
        canvas.translate(rect.left.toFloat(), rect.top.toFloat())
        paint.textSize = 14f
        canvas.drawText("Invoice #$number", 16f, 36f, paint)
        paint.textSize = 9f
        for (i in 1..12) canvas.drawText("Service $i    Qty ${number + i}      ${i*43}.00", 16f, 60f+i*16, paint)
        paint.color = Color.BLUE
        canvas.drawCircle(50f, 300f, 14f, paint)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        return out.toByteArray()
    }

    @Test fun jpegBoundaryAccuracy() = runBlocking {
        val rng = Random(703)
        var correct = 0
        var fallback = 0
        repeat(100) { i ->
            val x = rng.nextInt(30, 104)
            val y = rng.nextInt(34, 108)
            val r = Rect(x, y, x + rng.nextInt(230, 340), y + rng.nextInt(370, 502))
            val q = (processor.detectDocumentQuad(scene(r, i)) as AppResult.Success).data
            if (q.isFullFrame()) fallback++
            val corners = listOf(q.topLeft, q.topRight, q.bottomRight, q.bottomLeft)
            if (corners.withIndex().all { (j, p) ->
                hypot(p.x * 480 - (if (j == 0 || j == 3) r.left else r.right),
                    p.y * 640 - (if (j < 2) r.top else r.bottom)) < 10f
            }) correct++ else android.util.Log.i("CropCheck", "miss $i rect=$r quad=$q")
        }
        android.util.Log.i("CropCheck", "Android JPEG correct=$correct fallback=$fallback total=100")
        assertTrue("Correct $correct, fallback $fallback", correct == 100)
    }

    @Test fun highResolutionCropToPdf() = runBlocking {
        val bytes = scene(Rect(60, 50, 420, 560), 17, 4)
        val quad = (processor.detectDocumentQuad(bytes) as AppResult.Success).data
        val result = (processor.processImage(bytes, ImageProcessingSettings(cropQuad = quad)) as AppResult.Success).data
        assertTrue("Quad $quad size ${result.widthPx}x${result.heightPx}", result.widthPx in 1410..1450 && result.heightPx in 2010..2050)
        val image = BitmapFactory.decodeByteArray(result.bytes, 0, result.bytes.size)
        val paper = Color.red(image.getPixel(80, 1350))
        val stamp = image.getPixel(190, 1190)
        android.util.Log.i("CropCheck", "HD ${image.width}x${image.height} paper=$paper stamp=${Color.blue(stamp)}")
        assertTrue("Shadowed paper $paper", paper >= 235)
        assertTrue(Color.blue(stamp) > Color.red(stamp) + 100)
        image.recycle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pdf = PdfBoxPdfService(context)
        val output = (pdf.createPdfFromImages(listOf(result.bytes), PdfCreationOptions()) {} as AppResult.Success).data
        val rendered = com.doxiva.app.screens.renderPdfPagePreview(context, output, 0)!!
        assertTrue(rendered.width >= 590 && rendered.height >= 830)
        assertTrue(Color.red(rendered.getPixel(50, 550)) >= 230)
        rendered.recycle()
    }
}
