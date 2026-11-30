package com.zoxo7777.camerar.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * On-device computational photography.
 *
 * Pipeline: white balance -> edge-aware luma denoise -> 5x5 chroma denoise ->
 * filmic tone curve -> vibrance -> luma-only unsharp mask.
 * Night mode adds a motion-aligned median merge before the same pipeline.
 * Nothing leaves the phone.
 */
object PhotoProcessor {

    private const val FULL_MAX_PIXELS = 80_000_000L
    private const val STACK_MAX_PIXELS = 20_000_000L

    /** Day frames this different from the base are moving objects, not noise. */
    private const val MOTION_TOLERANCE = 20

    /** Mean luma difference above which a frame is too far from the base to blend. */
    private const val MAX_ALIGN_SCORE = 18

    data class Result(val ok: Boolean, val width: Int, val height: Int)

    fun enhance(
        source: File,
        dest: File,
        strength: Float,
        night: Boolean = false,
        cropRatio: Float? = null,
        onProgress: (Float) -> Unit = {}
    ): Result {
        if (strength <= 0f && !night && cropRatio == null) {
            return runCatching {
                source.copyTo(dest, overwrite = true)
                Result(true, 0, 0)
            }.getOrDefault(Result(false, 0, 0))
        }

        var decoded: Bitmap? = null
        var output: Bitmap? = null
        try {
            // Decode at full resolution. If the phone cannot hold the pixels we fail
            // cleanly and the caller keeps the untouched capture instead of losing it.
            decoded = runCatching { decode(source, FULL_MAX_PIXELS) }.getOrNull()
                ?: return Result(false, 0, 0)
            if (strength > 0f || night) {
                processInPlace(decoded, strength, night, onProgress)
            }
            output = if (cropRatio != null) cropCentered(decoded, cropRatio) else decoded
            dest.outputStream().use { out ->
                output.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            copyExif(source, dest)
            return Result(true, output.width, output.height)
        } catch (e: OutOfMemoryError) {
            dest.delete()
            Log.e("CameraR", "enhance OOM at ${source.name}", e)
            return Result(false, 0, 0)
        } catch (e: Exception) {
            dest.delete()
            Log.e("CameraR", "enhance failed at ${source.name}", e)
            return Result(false, 0, 0)
        } finally {
            if (output != null && output !== decoded) output.recycle()
            decoded?.recycle()
        }
    }

    fun stackNight(
        frames: List<File>,
        dest: File,
        strength: Float,
        cropRatio: Float? = null,
        onProgress: (Float) -> Unit = {}
    ): Result = stackFrames(frames, dest, strength, true, cropRatio, onProgress)

    /** Same real burst pipeline as night mode, with a daylight tone curve. */
    fun stackPhoto(
        frames: List<File>,
        dest: File,
        strength: Float,
        cropRatio: Float? = null,
        onProgress: (Float) -> Unit = {}
    ): Result = stackFrames(frames, dest, strength, false, cropRatio, onProgress)

    private fun stackFrames(
        frames: List<File>,
        dest: File,
        strength: Float,
        night: Boolean,
        cropRatio: Float?,
        onProgress: (Float) -> Unit
    ): Result {
        if (frames.isEmpty()) return Result(false, 0, 0)
        val bitmaps = ArrayList<Bitmap>(frames.size)
        var output: Bitmap? = null
        try {
            for (frame in frames) {
                val bmp = runCatching { decode(frame, STACK_MAX_PIXELS) }.getOrNull()
                    ?: return Result(false, 0, 0)
                bitmaps += bmp
            }
            val base = bitmaps.first()
            val width = base.width
            val height = base.height

            val shifts = ArrayList<Pair<Int, Int>>(bitmaps.size)
            val used = ArrayList<Int>(bitmaps.size)
            used += 0
            shifts += 0 to 0
            val limit = if (night) MAX_ALIGN_SCORE else MAX_ALIGN_SCORE + 6
            for (index in 1 until bitmaps.size) {
                val shift = estimateShift(base, bitmaps[index])
                if (shift.score <= limit) {
                    shifts += shift.x to shift.y
                    used += index
                } else {
                    // The phone moved too far between frames; blending this one would
                    // only smear the scene. Drop it instead of faking alignment.
                    shifts += 0 to 0
                    Log.d("CameraR", "frame $index rejected (score ${shift.score})")
                }
                onProgress(0.04f * (index + 1) / bitmaps.size)
            }

            val rows = Array(bitmaps.size) { IntArray(width) }
            val outRow = IntArray(width)
            val frameCount = used.size

            for (y in 0 until height) {
                for (index in used) {
                    val sampleY = (y + shifts[index].second).coerceIn(0, height - 1)
                    bitmaps[index].getPixels(rows[index], 0, width, 0, sampleY, width, 1)
                }
                for (x in 0 until width) {
                    val baseIndex = used[0]
                    val baseColor = rows[baseIndex][(x + shifts[baseIndex].first).coerceIn(0, width - 1)]
                    if (night && frameCount == 3) {
                        // Median of three rejects objects that only one frame saw, so a
                        // passing car or a hand does not become a ghost.
                        val i1 = used[1]
                        val i2 = used[2]
                        val c1 = rows[i1][(x + shifts[i1].first).coerceIn(0, width - 1)]
                        val c2 = rows[i2][(x + shifts[i2].first).coerceIn(0, width - 1)]
                        outRow[x] = (0xFF shl 24) or
                            (median3((baseColor ushr 16) and 0xFF, (c1 ushr 16) and 0xFF, (c2 ushr 16) and 0xFF) shl 16) or
                            (median3((baseColor ushr 8) and 0xFF, (c1 ushr 8) and 0xFF, (c2 ushr 8) and 0xFF) shl 8) or
                            median3(baseColor and 0xFF, c1 and 0xFF, c2 and 0xFF)
                    } else if (night && frameCount == 2) {
                        val i1 = used[1]
                        val c1 = rows[i1][(x + shifts[i1].first).coerceIn(0, width - 1)]
                        outRow[x] = (0xFF shl 24) or
                            (((((baseColor ushr 16) and 0xFF) + ((c1 ushr 16) and 0xFF)) / 2) shl 16) or
                            (((((baseColor ushr 8) and 0xFF) + ((c1 ushr 8) and 0xFF)) / 2) shl 8) or
                            (((baseColor and 0xFF) + (c1 and 0xFF)) / 2)
                    } else {
                        // Daylight: average out noise, but keep the base frame wherever
                        // the scene moved, so people and cars never turn into ghosts.
                        val baseLuma = fastLuma(baseColor)
                        var red = (baseColor ushr 16) and 0xFF
                        var green = (baseColor ushr 8) and 0xFF
                        var blue = baseColor and 0xFF
                        var count = 1
                        for (u in 1 until frameCount) {
                            val index = used[u]
                            val c = rows[index][(x + shifts[index].first).coerceIn(0, width - 1)]
                            if (abs(fastLuma(c) - baseLuma) <= MOTION_TOLERANCE) {
                                red += (c ushr 16) and 0xFF
                                green += (c ushr 8) and 0xFF
                                blue += c and 0xFF
                                count++
                            }
                        }
                        outRow[x] = (0xFF shl 24) or
                            ((red / count) shl 16) or
                            ((green / count) shl 8) or
                            (blue / count)
                    }
                }
                base.setPixels(outRow, 0, width, 0, y, width, 1)
                if (y % 64 == 0) onProgress(0.2f + 0.55f * y / height)
            }

            onProgress(0.78f)
            if (night || strength > 0f) {
                processInPlace(base, strength, night) { value ->
                    onProgress(0.78f + 0.22f * value)
                }
            }
            output = if (cropRatio != null) cropCentered(base, cropRatio) else base
            dest.outputStream().use { out ->
                output.compress(Bitmap.CompressFormat.JPEG, 96, out)
            }
            copyExif(frames.first(), dest)
            return Result(true, output.width, output.height)
        } catch (e: OutOfMemoryError) {
            dest.delete()
            Log.e("CameraR", "stack OOM", e)
            return Result(false, 0, 0)
        } catch (e: Exception) {
            dest.delete()
            Log.e("CameraR", "stack failed", e)
            return Result(false, 0, 0)
        } finally {
            if (output != null && output !== bitmaps.firstOrNull()) output.recycle()
            for (bmp in bitmaps) {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun fastLuma(color: Int): Int =
        (((color ushr 16) and 0xFF) * 77 +
            ((color ushr 8) and 0xFF) * 150 +
            (color and 0xFF) * 29) shr 8

    fun decode(file: File, maxPixels: Long): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 0 &&
            (bounds.outWidth.toLong() / sample) * (bounds.outHeight.toLong() / sample) > maxPixels
        ) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            // The pipeline writes processed rows back into this bitmap.
            inMutable = true
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
            ?: throw IllegalStateException("Could not decode image")
    }

    /**
     * Runs the enhancement in a single streaming pass:
     * chroma is averaged over 5x5 (colour noise lives there), luma over a 3x3
     * window that stops at edges, and sharpening is applied to luma only so the
     * colour speckle never comes back.
     */
    private fun processInPlace(
        bitmap: Bitmap,
        strength: Float,
        night: Boolean,
        onProgress: (Float) -> Unit
    ) {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 5 || height < 5) return
        val s = strength.coerceIn(0f, 1f)

        val stats = gatherStats(bitmap)
        val gains = whiteBalanceGains(stats, if (night) 0.45f else 0.7f, s)

        val contrast = (if (night) 0.40f else 0.5f) * s
        val shadowLift = if (night) 0.05f * s else 0.01f * s
        val saturation = (if (night) 0.10f else 0.16f) * s
        val sharpen = (if (night) 0.22f else 0.34f) * s
        val lumaTolerance = 12 + (if (night) 10 else 20) * s

        val toneLut = IntArray(256) { i ->
            (tone(i / 255f, contrast, shadowLift) * 255f + 0.5f).toInt().coerceIn(0, 255)
        }
        val gainR = IntArray(256) { (it * gains[0]).toInt().coerceIn(0, 255) }
        val gainG = IntArray(256) { (it * gains[1]).toInt().coerceIn(0, 255) }
        val gainB = IntArray(256) { (it * gains[2]).toInt().coerceIn(0, 255) }

        val scratch = IntArray(width)
        val prevY = IntArray(width)
        val curY = IntArray(width)
        val nextY = IntArray(width)
        val chromaCb = Array(5) { IntArray(width) }
        val chromaCr = Array(5) { IntArray(width) }
        val outPx = IntArray(width)

        readLumaRow(bitmap, 0, prevY, gainR, gainG, gainB, scratch)
        readLumaRow(bitmap, 0, curY, gainR, gainG, gainB, scratch)
        readLumaRow(bitmap, min(1, height - 1), nextY, gainR, gainG, gainB, scratch)
        for (k in 0 until 5) {
            readChromaRow(
                bitmap, (k - 2).coerceIn(0, height - 1),
                chromaCb[k], chromaCr[k], gainR, gainG, gainB, scratch
            )
        }

        for (y in 0 until height) {
            for (x in 0 until width) {
                val yc = curY[x]
                val x0 = if (x > 0) x - 1 else 0
                val x1 = if (x < width - 1) x + 1 else width - 1

                var lumaSum = 0
                var lumaCount = 0
                var cbSum = 0
                var crSum = 0
                for (row in 0..2) {
                    val rowY = when (row) {
                        0 -> prevY
                        1 -> curY
                        else -> nextY
                    }
                    var xx = x0
                    while (xx <= x1) {
                        val yn = rowY[xx]
                        if (abs(yn - yc) <= lumaTolerance) {
                            lumaSum += yn
                            lumaCount++
                        }
                        xx++
                    }
                }
                for (row in 0..4) {
                    cbSum += chromaCb[row][x]
                    crSum += chromaCr[row][x]
                }
                val ySmooth = if (lumaCount > 0) lumaSum / lumaCount else yc
                val cbSmooth = cbSum / 5
                val crSmooth = crSum / 5

                // Denoise first, then add back only detail that survived the edge check.
                // Sharpening the raw luma would amplify the noise we just removed.
                var yOut = toneLut[ySmooth] + ((yc - ySmooth) * sharpen).toInt()
                yOut = yOut.coerceIn(0, 255)

                val colourfulness =
                    (abs(cbSmooth - 128) + abs(crSmooth - 128)) / 128f
                val sat = 1f + saturation * (1f - colourfulness.coerceIn(0f, 1f))
                val cb = 128 + ((cbSmooth - 128) * sat).toInt()
                val cr = 128 + ((crSmooth - 128) * sat).toInt()

                val r = (yOut + ((359 * (cr - 128)) shr 8)).coerceIn(0, 255)
                val g = (yOut - ((88 * (cb - 128) + 183 * (cr - 128)) shr 8)).coerceIn(0, 255)
                val b = (yOut + ((454 * (cb - 128)) shr 8)).coerceIn(0, 255)
                outPx[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            bitmap.setPixels(outPx, 0, width, 0, y, width, 1)
            if (y % 48 == 0) onProgress(y.toFloat() / height)

            if (y < height - 1) {
                val swapY = prevY
                prevY = curY
                curY = nextY
                nextY = swapY
                readLumaRow(
                    bitmap, min(y + 2, height - 1), nextY,
                    gainR, gainG, gainB, scratch
                )

                val droppedCb = chromaCb[0]
                val droppedCr = chromaCr[0]
                for (k in 0 until 4) {
                    chromaCb[k] = chromaCb[k + 1]
                    chromaCr[k] = chromaCr[k + 1]
                }
                chromaCb[4] = droppedCb
                chromaCr[4] = droppedCr
                readChromaRow(
                    bitmap, min(y + 3, height - 1),
                    chromaCb[4], chromaCr[4], gainR, gainG, gainB, scratch
                )
            }
        }
        onProgress(1f)
    }

    private fun readLumaRow(
        bitmap: Bitmap,
        y: Int,
        out: IntArray,
        gainR: IntArray,
        gainG: IntArray,
        gainB: IntArray,
        scratch: IntArray
    ) {
        val width = bitmap.width
        bitmap.getPixels(scratch, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val color = scratch[x]
            val r = gainR[(color ushr 16) and 0xFF]
            val g = gainG[(color ushr 8) and 0xFF]
            val b = gainB[color and 0xFF]
            out[x] = (r * 77 + g * 150 + b * 29) shr 8
        }
    }

    /** Reads one row of chroma, horizontally blurred, ready for the 5-row vertical average. */
    private fun readChromaRow(
        bitmap: Bitmap,
        y: Int,
        outCb: IntArray,
        outCr: IntArray,
        gainR: IntArray,
        gainG: IntArray,
        gainB: IntArray,
        scratch: IntArray
    ) {
        val width = bitmap.width
        bitmap.getPixels(scratch, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val color = scratch[x]
            val r = gainR[(color ushr 16) and 0xFF]
            val g = gainG[(color ushr 8) and 0xFF]
            val b = gainB[color and 0xFF]
            outCb[x] = ((-43 * r - 85 * g + 128 * b) shr 8) + 128
            outCr[x] = ((128 * r - 107 * g - 21 * b) shr 8) + 128
        }
        var leftCb = outCb[0]
        var leftCr = outCr[0]
        for (x in 0 until width) {
            val centerCb = outCb[x]
            val centerCr = outCr[x]
            val rightCb = outCb[if (x < width - 1) x + 1 else x]
            val rightCr = outCr[if (x < width - 1) x + 1 else x]
            outCb[x] = (leftCb + centerCb + rightCb) / 3
            outCr[x] = (leftCr + centerCr + rightCr) / 3
            leftCb = centerCb
            leftCr = centerCr
        }
    }

    private fun cropCentered(bitmap: Bitmap, ratio: Float): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val current = width.toFloat() / height
        if (abs(current - ratio) < 0.004f) return bitmap
        return if (current > ratio) {
            val newWidth = (height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(bitmap, (width - newWidth) / 2, 0, newWidth, height)
        } else {
            val newHeight = (width / ratio).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(bitmap, 0, (height - newHeight) / 2, width, newHeight)
        }
    }

    private data class Stats(
        val avgR: Float,
        val avgG: Float,
        val avgB: Float,
        val neutral: Boolean
    )

    private fun gatherStats(bitmap: Bitmap): Stats {
        val width = bitmap.width
        val height = bitmap.height
        val stepX = max(1, width / 300)
        val stepY = max(1, height / 300)
        val row = IntArray(width)
        var allR = 0.0
        var allG = 0.0
        var allB = 0.0
        var allCount = 0L
        var neuR = 0.0
        var neuG = 0.0
        var neuB = 0.0
        var neuCount = 0L
        var y = 0
        while (y < height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            var x = 0
            while (x < width) {
                val color = row[x]
                val r = (color ushr 16) and 0xFF
                val g = (color ushr 8) and 0xFF
                val b = color and 0xFF
                allR += r
                allG += g
                allB += b
                allCount++
                val maxChannel = max(r, max(g, b))
                val minChannel = min(r, min(g, b))
                // Near-grey pixels reveal the illuminant; saturated ones just describe
                // the subject and would tint whites if used for grey-world.
                if (maxChannel - minChannel <= 34 && maxChannel in 20..246) {
                    neuR += r
                    neuG += g
                    neuB += b
                    neuCount++
                }
                x += stepX
            }
            y += stepY
        }
        if (allCount == 0L) return Stats(128f, 128f, 128f, false)
        val enoughNeutral = neuCount >= 60 && neuCount >= allCount / 100
        return if (enoughNeutral) {
            Stats(
                (neuR / neuCount).toFloat().coerceAtLeast(1f),
                (neuG / neuCount).toFloat().coerceAtLeast(1f),
                (neuB / neuCount).toFloat().coerceAtLeast(1f),
                true
            )
        } else {
            Stats(
                (allR / allCount).toFloat().coerceAtLeast(1f),
                (allG / allCount).toFloat().coerceAtLeast(1f),
                (allB / allCount).toFloat().coerceAtLeast(1f),
                false
            )
        }
    }

    private fun whiteBalanceGains(stats: Stats, damping: Float, strength: Float): FloatArray {
        val target = (stats.avgR + stats.avgG + stats.avgB) / 3f
        val gains = floatArrayOf(
            target / stats.avgR,
            target / stats.avgG,
            target / stats.avgB
        )
        // Neutral samples are trustworthy; a colourful scene averaged whole is not.
        val confidence = if (stats.neutral) 1f else 0.45f
        val mix = damping * confidence * strength.coerceIn(0f, 1f)
        for (i in gains.indices) {
            val damped = 1f + (gains[i] - 1f) * mix
            gains[i] = damped.coerceIn(0.85f, 1.18f)
        }
        return gains
    }

    private fun tone(value: Float, contrast: Float, shadowLift: Float): Float {
        val x = value.coerceIn(0f, 1f)
        val smooth = x * x * (3f - 2f * x)
        var y = x + (smooth - x) * contrast
        if (y > 0.88f) {
            val t = (y - 0.88f) / 0.12f
            y = 0.88f + 0.12f * (t / (1f + t * 0.35f))
        }
        if (shadowLift > 0f) {
            y += shadowLift * (1f - y) * (1f - y)
        }
        return y.coerceIn(0f, 1f)
    }

    private data class Shift(val x: Int, val y: Int, val score: Int)

    private fun estimateShift(a: Bitmap, b: Bitmap): Shift {
        val coarse = searchShift(a, b, scale = 8, radius = 12, centerX = 0, centerY = 0, stride = 4)
        return searchShift(
            a, b, scale = 4, radius = 4,
            centerX = coarse.x / 4, centerY = coarse.y / 4, stride = 2
        )
    }

    private fun searchShift(
        a: Bitmap,
        b: Bitmap,
        scale: Int,
        radius: Int,
        centerX: Int,
        centerY: Int,
        stride: Int
    ): Shift {
        val gridWidth = max(1, a.width / scale)
        val gridHeight = max(1, a.height / scale)
        val gridA = lumaGrid(a, gridWidth, gridHeight)
        val gridB = lumaGrid(b, gridWidth, gridHeight)
        val x0 = gridWidth / 5
        val x1 = gridWidth * 4 / 5
        val y0 = gridHeight / 5
        val y1 = gridHeight * 4 / 5

        var bestScore = Int.MAX_VALUE
        var bestX = 0
        var bestY = 0
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                val shiftX = centerX + dx
                val shiftY = centerY + dy
                var sad = 0L
                var samples = 0
                var y = y0
                while (y < y1) {
                    var x = x0
                    while (x < x1) {
                        val sampleX = x + shiftX
                        val sampleY = y + shiftY
                        if (sampleX in 0 until gridWidth && sampleY in 0 until gridHeight) {
                            sad += abs(gridA[y * gridWidth + x] - gridB[sampleY * gridWidth + sampleX])
                            samples++
                        }
                        x += stride
                    }
                    y += stride
                }
                if (samples > 0) {
                    val score = (sad / samples).toInt()
                    if (score < bestScore) {
                        bestScore = score
                        bestX = shiftX
                        bestY = shiftY
                    }
                }
            }
        }
        return Shift(bestX * scale, bestY * scale, if (bestScore == Int.MAX_VALUE) 255 else bestScore)
    }

    private fun median3(a: Int, b: Int, c: Int): Int {
        val low = min(a, b)
        val high = max(a, b)
        return when {
            c < low -> low
            c > high -> high
            else -> c
        }
    }

    private fun lumaGrid(bitmap: Bitmap, gridWidth: Int, gridHeight: Int): IntArray {
        val out = IntArray(gridWidth * gridHeight)
        val row = IntArray(bitmap.width)
        val stepX = max(1, bitmap.width / gridWidth)
        val stepY = max(1, bitmap.height / gridHeight)
        for (gy in 0 until gridHeight) {
            val y = (gy * stepY).coerceIn(0, bitmap.height - 1)
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (gx in 0 until gridWidth) {
                val x = (gx * stepX).coerceIn(0, bitmap.width - 1)
                val color = row[x]
                out[gy * gridWidth + gx] = (((color ushr 16) and 0xFF) * 77 +
                    ((color ushr 8) and 0xFF) * 150 +
                    (color and 0xFF) * 29) shr 8
            }
        }
        return out
    }

    private fun copyExif(source: File, dest: File) {
        runCatching {
            val from = ExifInterface(source.absolutePath)
            val to = ExifInterface(dest.absolutePath)
            val tags = listOf(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_FOCAL_LENGTH,
                ExifInterface.TAG_F_NUMBER,
                ExifInterface.TAG_EXPOSURE_TIME,
                ExifInterface.TAG_FLASH
            )
            for (tag in tags) {
                from.getAttribute(tag)?.let { to.setAttribute(tag, it) }
            }
            to.saveAttributes()
        }
    }
}
