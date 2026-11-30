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
 * Pipeline: auto white balance -> filmic tone curve -> vibrance -> luminance unsharp mask.
 * Night mode adds a motion-aligned multi-frame median merge before the same tone mapping.
 * Nothing leaves the phone.
 */
object PhotoProcessor {

    private const val FULL_MAX_PIXELS = 80_000_000L
    private const val NIGHT_MAX_PIXELS = 14_000_000L

    /** Mean luma difference above which a frame is too far from the base to blend. */
    private const val MAX_ALIGN_SCORE = 18

    data class Result(val ok: Boolean, val width: Int, val height: Int)

    fun enhance(
        source: File,
        dest: File,
        strength: Float,
        night: Boolean = false,
        onProgress: (Float) -> Unit = {}
    ): Result {
        if (strength <= 0f && !night) {
            return runCatching {
                source.copyTo(dest, overwrite = true)
                Result(true, 0, 0)
            }.getOrDefault(Result(false, 0, 0))
        }

        var bitmap: Bitmap? = null
        try {
            // Decode at full resolution. If the phone cannot hold the pixels we fail
            // cleanly and the caller keeps the untouched capture instead of losing it.
            bitmap = runCatching { decode(source, FULL_MAX_PIXELS) }.getOrNull()
                ?: return Result(false, 0, 0)
            val bmp = bitmap
            processInPlace(bmp, strength, night, onProgress)
            dest.outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            copyExif(source, dest)
            return Result(true, bmp.width, bmp.height)
        } catch (e: OutOfMemoryError) {
            dest.delete()
            Log.e("CameraR", "enhance OOM at ${source.name}", e)
            return Result(false, 0, 0)
        } catch (e: Exception) {
            dest.delete()
            Log.e("CameraR", "enhance failed at ${source.name}", e)
            return Result(false, 0, 0)
        } finally {
            bitmap?.recycle()
        }
    }

    fun stackNight(
        frames: List<File>,
        dest: File,
        strength: Float,
        onProgress: (Float) -> Unit = {}
    ): Result {
        if (frames.isEmpty()) return Result(false, 0, 0)
        val bitmaps = ArrayList<Bitmap>(frames.size)
        try {
            for (frame in frames) {
                val bmp = runCatching { decode(frame, NIGHT_MAX_PIXELS) }.getOrNull()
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
            for (index in 1 until bitmaps.size) {
                val shift = estimateShift(base, bitmaps[index])
                if (shift.score <= MAX_ALIGN_SCORE) {
                    shifts += shift.x to shift.y
                    used += index
                } else {
                    // The phone moved too far between frames; blending this one would
                    // only smear the scene. Drop it instead of faking alignment.
                    shifts += 0 to 0
                    Log.d("CameraR", "night frame $index rejected (score ${shift.score})")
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
                    if (frameCount == 3) {
                        // Median of three rejects objects that only one frame saw, so a
                        // passing car or a hand does not become a ghost.
                        val i0 = used[0]
                        val i1 = used[1]
                        val i2 = used[2]
                        val c0 = rows[i0][(x + shifts[i0].first).coerceIn(0, width - 1)]
                        val c1 = rows[i1][(x + shifts[i1].first).coerceIn(0, width - 1)]
                        val c2 = rows[i2][(x + shifts[i2].first).coerceIn(0, width - 1)]
                        outRow[x] = (0xFF shl 24) or
                            (median3((c0 ushr 16) and 0xFF, (c1 ushr 16) and 0xFF, (c2 ushr 16) and 0xFF) shl 16) or
                            (median3((c0 ushr 8) and 0xFF, (c1 ushr 8) and 0xFF, (c2 ushr 8) and 0xFF) shl 8) or
                            median3(c0 and 0xFF, c1 and 0xFF, c2 and 0xFF)
                    } else if (frameCount == 2) {
                        val i0 = used[0]
                        val i1 = used[1]
                        val c0 = rows[i0][(x + shifts[i0].first).coerceIn(0, width - 1)]
                        val c1 = rows[i1][(x + shifts[i1].first).coerceIn(0, width - 1)]
                        outRow[x] = (0xFF shl 24) or
                            (((((c0 ushr 16) and 0xFF) + ((c1 ushr 16) and 0xFF)) / 2) shl 16) or
                            (((((c0 ushr 8) and 0xFF) + ((c1 ushr 8) and 0xFF)) / 2) shl 8) or
                            (((c0 and 0xFF) + (c1 and 0xFF)) / 2)
                    } else {
                        val i0 = used[0]
                        outRow[x] = rows[i0][(x + shifts[i0].first).coerceIn(0, width - 1)]
                    }
                }
                base.setPixels(outRow, 0, width, 0, y, width, 1)
                if (y % 64 == 0) onProgress(0.2f + 0.55f * y / height)
            }

            onProgress(0.78f)
            processInPlace(base, strength, night = true) { value ->
                onProgress(0.78f + 0.22f * value)
            }
            dest.outputStream().use { out ->
                base.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            copyExif(frames.first(), dest)
            return Result(true, width, height)
        } catch (e: OutOfMemoryError) {
            return Result(false, 0, 0)
        } catch (e: Exception) {
            return Result(false, 0, 0)
        } finally {
            for (bmp in bitmaps) {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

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

    private fun processInPlace(
        bitmap: Bitmap,
        strength: Float,
        night: Boolean,
        onProgress: (Float) -> Unit
    ) {
        val width = bitmap.width
        val height = bitmap.height
        if (width < 2 || height < 2) return
        val s = strength.coerceIn(0f, 1f)

        val stats = gatherStats(bitmap)
        val gains = whiteBalanceGains(stats, if (night) 0.45f else 0.7f, s)

        val contrast = (if (night) 0.42f else 0.5f) * s
        val shadowLift = if (night) 0.055f * s else 0.012f * s
        val saturation = (if (night) 0.16f else 0.24f) * s
        val sharpen = (if (night) 0.4f else 0.6f) * s

        val lutR = IntArray(256)
        val lutG = IntArray(256)
        val lutB = IntArray(256)
        for (i in 0..255) {
            lutR[i] = (tone((i * gains[0]) / 255f, contrast, shadowLift) * 255f + 0.5f).toInt().coerceIn(0, 255)
            lutG[i] = (tone((i * gains[1]) / 255f, contrast, shadowLift) * 255f + 0.5f).toInt().coerceIn(0, 255)
            lutB[i] = (tone((i * gains[2]) / 255f, contrast, shadowLift) * 255f + 0.5f).toInt().coerceIn(0, 255)
        }

        var prevPx = IntArray(width)
        var curPx = IntArray(width)
        var nextPx = IntArray(width)
        var prevLuma = IntArray(width)
        var curLuma = IntArray(width)
        var nextLuma = IntArray(width)
        val outPx = IntArray(width)

        bitmap.getPixels(prevPx, 0, width, 0, 0, width, 1)
        bitmap.getPixels(curPx, 0, width, 0, 0, width, 1)
        bitmap.getPixels(nextPx, 0, width, 0, min(1, height - 1), width, 1)
        fillLuma(prevPx, prevLuma, width)
        fillLuma(curPx, curLuma, width)
        fillLuma(nextPx, nextLuma, width)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val color = curPx[x]
                var r = lutR[(color ushr 16) and 0xFF]
                var g = lutG[(color ushr 8) and 0xFF]
                var b = lutB[color and 0xFF]

                if (saturation > 0f) {
                    val luma = (r * 77 + g * 150 + b * 29) shr 8
                    val maxChannel = max(r, max(g, b))
                    val minChannel = min(r, min(g, b))
                    val colourfulness = (maxChannel - minChannel) / 255f
                    val amount = saturation * (1.15f - colourfulness)
                    r = (luma + (r - luma) * (1f + amount)).toInt().coerceIn(0, 255)
                    g = (luma + (g - luma) * (1f + amount)).toInt().coerceIn(0, 255)
                    b = (luma + (b - luma) * (1f + amount)).toInt().coerceIn(0, 255)
                }

                if (sharpen > 0f) {
                    val left = if (x > 0) x - 1 else 0
                    val right = if (x < width - 1) x + 1 else width - 1
                    val average = (
                        prevLuma[left] + prevLuma[x] + prevLuma[right] +
                            curLuma[left] + curLuma[right] +
                            nextLuma[left] + nextLuma[x] + nextLuma[right]
                        ) / 8
                    val detail = ((curLuma[x] - average) * sharpen).toInt()
                    r = (r + detail).coerceIn(0, 255)
                    g = (g + detail).coerceIn(0, 255)
                    b = (b + detail).coerceIn(0, 255)
                }

                outPx[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            bitmap.setPixels(outPx, 0, width, 0, y, width, 1)
            if (y % 48 == 0) onProgress(y.toFloat() / height)

            if (y < height - 1) {
                val swapPx = prevPx
                prevPx = curPx
                curPx = nextPx
                nextPx = swapPx

                val swapLuma = prevLuma
                prevLuma = curLuma
                curLuma = nextLuma
                nextLuma = swapLuma

                bitmap.getPixels(nextPx, 0, width, 0, min(y + 2, height - 1), width, 1)
                fillLuma(nextPx, nextLuma, width)
            }
        }
        onProgress(1f)
    }

    private fun fillLuma(pixels: IntArray, out: IntArray, width: Int) {
        for (i in 0 until width) {
            val color = pixels[i]
            out[i] = (((color ushr 16) and 0xFF) * 77 +
                ((color ushr 8) and 0xFF) * 150 +
                (color and 0xFF) * 29) shr 8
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
        val fine = searchShift(
            a, b, scale = 4, radius = 4,
            centerX = coarse.x / 4, centerY = coarse.y / 4, stride = 2
        )
        return fine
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
