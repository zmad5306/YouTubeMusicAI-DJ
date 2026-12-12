package com.aidj.ytm.playback

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.DrawableRes
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Serves local `content://` artwork URIs for Android Auto and Android Automotive OS.
 *
 * Supports:
 *  - `/card/<key>` — High-DPI YouTube Music-style cover art rendered to cached PNGs for
 *    AI stations, quick vibe pivots, Liked Songs, and DJ breaks.
 *  - `/remote?url=<https-url>&fallback=<card-key>` — Proxies and disk-caches remote
 *    YouTube Music album/playlist art (upgraded to crisp 544px resolution) with safe host validation.
 */
class ArtworkContentProvider : ContentProvider() {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = when (uri.pathSegments.firstOrNull()) {
        PATH_CARD -> "image/png"
        PATH_REMOTE -> "image/jpeg"
        else -> "image/png"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        if (mode != "r") throw SecurityException("ArtworkContentProvider is read-only")

        val cacheDir = File(ctx.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        val segments = uri.pathSegments

        val file = when (segments.firstOrNull()) {
            PATH_CARD -> {
                val rawKey = segments.getOrNull(1).orEmpty().ifBlank { CARD_PERSONAL_AI }
                val badge = uri.getQueryParameter(PARAM_BADGE)
                ensureCardFile(cacheDir, rawKey, badge)
            }
            PATH_REMOTE -> {
                val remoteUrl = uri.getQueryParameter(PARAM_URL)
                val fallbackKey = uri.getQueryParameter(PARAM_FALLBACK).orEmpty().ifBlank { CARD_DEFAULT_TRACK }
                if (remoteUrl != null && isAllowedRemoteArtworkUrl(remoteUrl)) {
                    ensureRemoteArtworkFile(cacheDir, remoteUrl) ?: ensureCardFile(cacheDir, fallbackKey, null)
                } else {
                    ensureCardFile(cacheDir, fallbackKey, null)
                }
            }
            else -> ensureCardFile(cacheDir, CARD_PERSONAL_AI, null)
        }

        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun ensureRemoteArtworkFile(cacheDir: File, rawUrl: String): File? {
        val upgradedUrl = upgradeYtmArtworkUrl(rawUrl)
        val hashedName = "remote_${sha256Hex(upgradedUrl)}.img"
        val target = File(cacheDir, hashedName)
        if (target.exists() && target.length() > 128L) {
            return target
        }

        return runCatching {
            val req = Request.Builder()
                .url(upgradedUrl)
                .header("User-Agent", "Mozilla/5.0 (Android 15; Mobile) YouTubeMusicAiDj/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val bytes = resp.body.bytes()
                if (bytes.size < 128) return@runCatching null
                val tmp = File(cacheDir, "$hashedName.tmp")
                FileOutputStream(tmp).use { it.write(bytes) }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target
            }
        }.getOrNull()
    }

    private fun ensureCardFile(cacheDir: File, key: String, badgeOverride: String?): File {
        val safeKey = key.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
        val badgeSuffix = badgeOverride?.let { "_${sha256Hex(it).take(8)}" }.orEmpty()
        val file = File(cacheDir, "card_${ARTWORK_VERSION}_${safeKey}$badgeSuffix.png")
        if (file.exists() && file.length() > 128L) {
            return file
        }
        val bitmap = renderCoverCard(key, badgeOverride)
        val tmp = File(cacheDir, "${file.name}.tmp")
        FileOutputStream(tmp).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bitmap.recycle()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
        return file
    }

    private enum class EmblemType {
        EQUALIZER_SPARKLE,
        BOLT_WAVE,
        MOON_GLOW,
        VINYL_COMPASS,
        LIKED_HEART,
        ENERGY_UP,
        CHILL_WAVES,
        CURVEBALL_SHUFFLE,
        FAMILIAR_STAR,
        INSTRUMENTAL_KEYS,
        DJ_ON_AIR,
        VOICE_MIC,
        SAVED_RADIO,
        PLAYLIST_DISC,
    }

    private data class CardVisualSpec(
        val topStartColor: Int,
        val bottomEndColor: Int,
        val glowColor: Int,
        val accentColor: Int,
        val badgeText: String,
        val emblem: EmblemType,
    )

    private fun resolveSpec(key: String, badgeOverride: String?): CardVisualSpec {
        val base = when {
            key == CARD_PERSONAL_AI -> CardVisualSpec(
                topStartColor = Color.parseColor("#3B0514"),
                bottomEndColor = Color.parseColor("#08080A"),
                glowColor = Color.parseColor("#FF0033"),
                accentColor = Color.parseColor("#FF2A55"),
                badgeText = "AI SUPERMIX",
                emblem = EmblemType.EQUALIZER_SPARKLE,
            )
            key == CARD_DRIVE_ENERGY -> CardVisualSpec(
                topStartColor = Color.parseColor("#4D1405"),
                bottomEndColor = Color.parseColor("#0D070A"),
                glowColor = Color.parseColor("#FF4D00"),
                accentColor = Color.parseColor("#FF8A00"),
                badgeText = "DRIVE TIME",
                emblem = EmblemType.BOLT_WAVE,
            )
            key == CARD_LATE_NIGHT -> CardVisualSpec(
                topStartColor = Color.parseColor("#140D3A"),
                bottomEndColor = Color.parseColor("#070812"),
                glowColor = Color.parseColor("#6D28D9"),
                accentColor = Color.parseColor("#A78BFA"),
                badgeText = "LATE NIGHT",
                emblem = EmblemType.MOON_GLOW,
            )
            key == CARD_DEEP_CUTS -> CardVisualSpec(
                topStartColor = Color.parseColor("#052E3A"),
                bottomEndColor = Color.parseColor("#070C12"),
                glowColor = Color.parseColor("#00C2B8"),
                accentColor = Color.parseColor("#2DD4BF"),
                badgeText = "DISCOVER",
                emblem = EmblemType.VINYL_COMPASS,
            )
            key == CARD_LIKED_SONGS -> CardVisualSpec(
                topStartColor = Color.parseColor("#660022"),
                bottomEndColor = Color.parseColor("#14051C"),
                glowColor = Color.parseColor("#FF0033"),
                accentColor = Color.parseColor("#FF4081"),
                badgeText = "LIKED RADIO",
                emblem = EmblemType.LIKED_HEART,
            )
            key == CARD_PIVOT_ENERGY -> CardVisualSpec(
                topStartColor = Color.parseColor("#571010"),
                bottomEndColor = Color.parseColor("#120808"),
                glowColor = Color.parseColor("#FF1744"),
                accentColor = Color.parseColor("#FF6E40"),
                badgeText = "ENERGIZE",
                emblem = EmblemType.ENERGY_UP,
            )
            key == CARD_PIVOT_CHILL -> CardVisualSpec(
                topStartColor = Color.parseColor("#0B2545"),
                bottomEndColor = Color.parseColor("#070D19"),
                glowColor = Color.parseColor("#2563EB"),
                accentColor = Color.parseColor("#60A5FA"),
                badgeText = "CHILL",
                emblem = EmblemType.CHILL_WAVES,
            )
            key == CARD_PIVOT_CURVEBALL -> CardVisualSpec(
                topStartColor = Color.parseColor("#3B0764"),
                bottomEndColor = Color.parseColor("#10061B"),
                glowColor = Color.parseColor("#D946EF"),
                accentColor = Color.parseColor("#F472B6"),
                badgeText = "CURVEBALL",
                emblem = EmblemType.CURVEBALL_SHUFFLE,
            )
            key == CARD_PIVOT_FAMILIAR -> CardVisualSpec(
                topStartColor = Color.parseColor("#422006"),
                bottomEndColor = Color.parseColor("#110A04"),
                glowColor = Color.parseColor("#F59E0B"),
                accentColor = Color.parseColor("#FBBF24"),
                badgeText = "FAVORITES",
                emblem = EmblemType.FAMILIAR_STAR,
            )
            key == CARD_PIVOT_INSTRUMENTAL -> CardVisualSpec(
                topStartColor = Color.parseColor("#063327"),
                bottomEndColor = Color.parseColor("#06120E"),
                glowColor = Color.parseColor("#10B981"),
                accentColor = Color.parseColor("#34D399"),
                badgeText = "GROOVES",
                emblem = EmblemType.INSTRUMENTAL_KEYS,
            )
            key == CARD_DJ_BREAK -> CardVisualSpec(
                topStartColor = Color.parseColor("#3D0210"),
                bottomEndColor = Color.parseColor("#060608"),
                glowColor = Color.parseColor("#FF0033"),
                accentColor = Color.parseColor("#FF335C"),
                badgeText = "AI DJ • ON AIR",
                emblem = EmblemType.DJ_ON_AIR,
            )
            key == CARD_VOICE_STEER -> CardVisualSpec(
                topStartColor = Color.parseColor("#45061A"),
                bottomEndColor = Color.parseColor("#0B0B10"),
                glowColor = Color.parseColor("#FF0033"),
                accentColor = Color.parseColor("#FF5277"),
                badgeText = "VOICE STEER",
                emblem = EmblemType.VOICE_MIC,
            )
            key.startsWith(CARD_SAVED_PREFIX) -> {
                val palettes = listOf(
                    Triple("#3D0E2B", "#D91B60", "#F472B6"),
                    Triple("#0E2942", "#0284C7", "#38BDF8"),
                    Triple("#2B174D", "#7C3AED", "#C084FC"),
                    Triple("#3B1F09", "#EA580C", "#FB923C"),
                    Triple("#083329", "#059669", "#34D399"),
                )
                val pick = palettes[abs(key.hashCode()) % palettes.size]
                CardVisualSpec(
                    topStartColor = Color.parseColor(pick.first),
                    bottomEndColor = Color.parseColor("#09090D"),
                    glowColor = Color.parseColor(pick.second),
                    accentColor = Color.parseColor(pick.third),
                    badgeText = "SAVED VIBE",
                    emblem = EmblemType.SAVED_RADIO,
                )
            }
            else -> CardVisualSpec(
                topStartColor = Color.parseColor("#241219"),
                bottomEndColor = Color.parseColor("#09090C"),
                glowColor = Color.parseColor("#FF0033"),
                accentColor = Color.parseColor("#FF4D6D"),
                badgeText = "YT MUSIC AI",
                emblem = EmblemType.PLAYLIST_DISC,
            )
        }
        return if (!badgeOverride.isNullOrBlank()) {
            base.copy(badgeText = badgeOverride.uppercase().take(16))
        } else {
            base
        }
    }

    private fun renderCoverCard(key: String, badgeOverride: String?): Bitmap {
        val size = CARD_SIZE_PX
        val bitmap = createBitmap(size, size)
        val canvas = Canvas(bitmap)
        val spec = resolveSpec(key, badgeOverride)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. Rich diagonal base gradient
        paint.shader = LinearGradient(
            0f,
            0f,
            size.toFloat(),
            size.toFloat(),
            spec.topStartColor,
            spec.bottomEndColor,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)

        // 2. Ambient top-right radial spotlight (YT Music Mix look)
        paint.shader = RadialGradient(
            size * 0.78f,
            size * 0.22f,
            size * 0.72f,
            intArrayOf(
                withAlpha(spec.glowColor, 175),
                withAlpha(spec.glowColor, 55),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)

        // 3. Subtle bottom-left counter glow
        paint.shader = RadialGradient(
            size * 0.16f,
            size * 0.85f,
            size * 0.55f,
            intArrayOf(withAlpha(spec.accentColor, 72), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null

        // 4. Concentric vinyl / broadcast rings
        val cx = size * 0.5f
        val cy = size * 0.46f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        listOf(0.24f, 0.34f, 0.44f).forEachIndexed { idx, radiusFactor ->
            paint.color = withAlpha(Color.WHITE, 26 - idx * 6)
            canvas.drawCircle(cx, cy, size * radiusFactor, paint)
        }

        // 5. Center glass medallion behind emblem
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(spec.glowColor, 65)
        canvas.drawCircle(cx, cy, size * 0.21f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = withAlpha(spec.accentColor, 140)
        canvas.drawCircle(cx, cy, size * 0.21f, paint)

        // 6. Crisp geometric emblem
        drawEmblem(canvas, spec.emblem, cx, cy, size * 0.145f, spec.accentColor)

        // 7. Bottom YT Music-style accent strip & crisp badge pill
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(Color.BLACK, 130)
        val pillRect = RectF(size * 0.08f, size * 0.80f, size * 0.92f, size * 0.92f)
        canvas.drawRoundRect(pillRect, 20f, 20f, paint)

        // Accent dot on left side of badge pill
        paint.color = spec.accentColor
        canvas.drawCircle(size * 0.145f, size * 0.86f, 9f, paint)

        // Badge label
        paint.color = Color.WHITE
        paint.textSize = size * 0.056f
        paint.letterSpacing = 0.14f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        paint.textAlign = Paint.Align.LEFT
        val textBoundsY = size * 0.86f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(spec.badgeText, size * 0.19f, textBoundsY, paint)

        // Top-left subtle YouTube Music red corner bar
        paint.color = spec.accentColor
        canvas.drawRoundRect(
            RectF(size * 0.08f, size * 0.08f, size * 0.20f, size * 0.10f),
            6f,
            6f,
            paint,
        )

        return bitmap
    }

    private fun drawEmblem(
        canvas: Canvas,
        emblem: EmblemType,
        cx: Float,
        cy: Float,
        r: Float,
        accentColor: Int,
    ) {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = r * 0.18f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        when (emblem) {
            EmblemType.EQUALIZER_SPARKLE, EmblemType.DJ_ON_AIR -> {
                val heights = floatArrayOf(0.55f, 1.05f, 1.45f, 0.92f, 0.48f)
                val barWidth = r * 0.22f
                val gap = r * 0.14f
                val totalW = heights.size * barWidth + (heights.size - 1) * gap
                var x = cx - totalW / 2f
                heights.forEach { hFactor ->
                    val halfH = r * hFactor * 0.55f
                    canvas.drawRoundRect(
                        RectF(x, cy - halfH, x + barWidth, cy + halfH),
                        barWidth / 2f,
                        barWidth / 2f,
                        fillPaint,
                    )
                    x += barWidth + gap
                }
                // AI Sparkle in upper right
                fillPaint.color = accentColor
                drawSparkle(canvas, cx + r * 0.85f, cy - r * 0.75f, r * 0.36f, fillPaint)
            }
            EmblemType.BOLT_WAVE, EmblemType.ENERGY_UP -> {
                val bolt = Path().apply {
                    moveTo(cx + r * 0.12f, cy - r * 0.95f)
                    lineTo(cx - r * 0.55f, cy + r * 0.12f)
                    lineTo(cx - r * 0.02f, cy + r * 0.12f)
                    lineTo(cx - r * 0.18f, cy + r * 0.95f)
                    lineTo(cx + r * 0.58f, cy - r * 0.16f)
                    lineTo(cx + r * 0.04f, cy - r * 0.16f)
                    close()
                }
                canvas.drawPath(bolt, fillPaint)
            }
            EmblemType.MOON_GLOW -> {
                val moon = Path().apply {
                    addCircle(cx, cy, r * 0.78f, Path.Direction.CW)
                }
                val cutout = Path().apply {
                    addCircle(cx + r * 0.36f, cy - r * 0.24f, r * 0.64f, Path.Direction.CW)
                }
                moon.op(cutout, Path.Op.DIFFERENCE)
                canvas.drawPath(moon, fillPaint)
                fillPaint.color = accentColor
                drawSparkle(canvas, cx + r * 0.62f, cy - r * 0.52f, r * 0.26f, fillPaint)
            }
            EmblemType.VINYL_COMPASS, EmblemType.PLAYLIST_DISC -> {
                canvas.drawCircle(cx, cy, r * 0.82f, strokePaint)
                strokePaint.strokeWidth = r * 0.08f
                strokePaint.color = withAlpha(Color.WHITE, 140)
                canvas.drawCircle(cx, cy, r * 0.52f, strokePaint)
                fillPaint.color = accentColor
                canvas.drawCircle(cx, cy, r * 0.24f, fillPaint)
                fillPaint.color = Color.WHITE
                canvas.drawCircle(cx, cy, r * 0.09f, fillPaint)
            }
            EmblemType.LIKED_HEART -> {
                val heart = Path().apply {
                    moveTo(cx, cy + r * 0.78f)
                    cubicTo(cx - r * 1.15f, cy + r * 0.12f, cx - r * 0.98f, cy - r * 0.86f, cx, cy - r * 0.28f)
                    cubicTo(cx + r * 0.98f, cy - r * 0.86f, cx + r * 1.15f, cy + r * 0.12f, cx, cy + r * 0.78f)
                    close()
                }
                canvas.drawPath(heart, fillPaint)
            }
            EmblemType.CHILL_WAVES -> {
                val waveOffsets = floatArrayOf(-0.45f, 0f, 0.45f)
                waveOffsets.forEach { dy ->
                    val path = Path().apply {
                        val y = cy + r * dy
                        moveTo(cx - r * 0.85f, y)
                        quadTo(cx - r * 0.42f, y - r * 0.35f, cx, y)
                        quadTo(cx + r * 0.42f, y + r * 0.35f, cx + r * 0.85f, y)
                    }
                    canvas.drawPath(path, strokePaint)
                }
            }
            EmblemType.CURVEBALL_SHUFFLE -> {
                val p1 = Path().apply {
                    moveTo(cx - r * 0.75f, cy - r * 0.45f)
                    cubicTo(cx - r * 0.1f, cy - r * 0.45f, cx + r * 0.1f, cy + r * 0.45f, cx + r * 0.72f, cy + r * 0.45f)
                }
                val p2 = Path().apply {
                    moveTo(cx - r * 0.75f, cy + r * 0.45f)
                    cubicTo(cx - r * 0.1f, cy + r * 0.45f, cx + r * 0.1f, cy - r * 0.45f, cx + r * 0.72f, cy - r * 0.45f)
                }
                canvas.drawPath(p1, strokePaint)
                canvas.drawPath(p2, strokePaint)
                // Arrow tips
                canvas.drawCircle(cx + r * 0.72f, cy - r * 0.45f, r * 0.16f, fillPaint)
                fillPaint.color = accentColor
                canvas.drawCircle(cx + r * 0.72f, cy + r * 0.45f, r * 0.16f, fillPaint)
            }
            EmblemType.FAMILIAR_STAR -> {
                drawSparkle(canvas, cx, cy, r * 0.92f, fillPaint)
            }
            EmblemType.INSTRUMENTAL_KEYS -> {
                val w = r * 0.34f
                val h = r * 1.1f
                val startX = cx - w * 1.55f
                for (i in 0 until 3) {
                    val left = startX + i * (w + r * 0.08f)
                    canvas.drawRoundRect(
                        RectF(left, cy - h / 2f, left + w, cy + h / 2f),
                        10f,
                        10f,
                        fillPaint,
                    )
                }
                fillPaint.color = accentColor
                for (i in 0 until 2) {
                    val left = startX + w * 0.65f + i * (w + r * 0.08f)
                    canvas.drawRoundRect(
                        RectF(left, cy - h / 2f, left + w * 0.68f, cy + h * 0.08f),
                        8f,
                        8f,
                        fillPaint,
                    )
                }
            }
            EmblemType.VOICE_MIC -> {
                val micW = r * 0.54f
                val micH = r * 0.95f
                canvas.drawRoundRect(
                    RectF(cx - micW / 2f, cy - micH * 0.75f, cx + micW / 2f, cy + micH * 0.25f),
                    micW / 2f,
                    micW / 2f,
                    fillPaint,
                )
                val arcRect = RectF(cx - r * 0.56f, cy - r * 0.35f, cx + r * 0.56f, cy + r * 0.58f)
                canvas.drawArc(arcRect, 15f, 150f, false, strokePaint)
                canvas.drawLine(cx, cy + r * 0.58f, cx, cy + r * 0.92f, strokePaint)
            }
            EmblemType.SAVED_RADIO -> {
                val play = Path().apply {
                    moveTo(cx - r * 0.35f, cy - r * 0.58f)
                    lineTo(cx + r * 0.65f, cy)
                    lineTo(cx - r * 0.35f, cy + r * 0.58f)
                    close()
                }
                canvas.drawPath(play, fillPaint)
                strokePaint.color = accentColor
                strokePaint.strokeWidth = r * 0.14f
                canvas.drawCircle(cx, cy, r * 0.92f, strokePaint)
            }
        }
    }

    private fun drawSparkle(canvas: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint) {
        val inner = radius * 0.26f
        val path = Path().apply {
            moveTo(cx, cy - radius)
            lineTo(cx + inner, cy - inner)
            lineTo(cx + radius, cy)
            lineTo(cx + inner, cy + inner)
            lineTo(cx, cy + radius)
            lineTo(cx - inner, cy + inner)
            lineTo(cx - radius, cy)
            lineTo(cx - inner, cy - inner)
            close()
        }
        canvas.drawPath(path, paint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        private const val ARTWORK_VERSION = "v1"
        private const val CACHE_SUBDIR = "aa_artwork"
        private const val CARD_SIZE_PX = 512

        private const val PATH_CARD = "card"
        private const val PATH_REMOTE = "remote"
        private const val PARAM_URL = "url"
        private const val PARAM_FALLBACK = "fallback"
        private const val PARAM_BADGE = "badge"

        const val CARD_PERSONAL_AI = "station_personal_ai"
        const val CARD_DRIVE_ENERGY = "station_drive_energy"
        const val CARD_LATE_NIGHT = "station_late_night"
        const val CARD_DEEP_CUTS = "station_deep_cuts"
        const val CARD_LIKED_SONGS = "liked_songs"
        const val CARD_PIVOT_ENERGY = "pivot_more_energy"
        const val CARD_PIVOT_CHILL = "pivot_chill_out"
        const val CARD_PIVOT_CURVEBALL = "pivot_curveball"
        const val CARD_PIVOT_FAMILIAR = "pivot_familiar"
        const val CARD_PIVOT_INSTRUMENTAL = "pivot_instrumental"
        const val CARD_DJ_BREAK = "dj_break"
        const val CARD_VOICE_STEER = "voice_steer"
        const val CARD_DEFAULT_TRACK = "default_track"
        const val CARD_SAVED_PREFIX = "saved_"

        private val ALLOWED_IMAGE_HOST_SUFFIXES = listOf(
            "googleusercontent.com",
            "ytimg.com",
            "ggpht.com",
            "youtube.com",
        )

        fun authority(context: Context): String = "${context.packageName}.artwork"

        fun cardUri(context: Context, cardKey: String, badgeOverride: String? = null): Uri {
            val builder = Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(authority(context))
                .appendPath(PATH_CARD)
                .appendPath(cardKey)
            if (!badgeOverride.isNullOrBlank()) {
                builder.appendQueryParameter(PARAM_BADGE, badgeOverride)
            }
            return builder.build()
        }

        fun remoteUri(
            context: Context,
            remoteUrl: String?,
            fallbackCardKey: String = CARD_DEFAULT_TRACK,
        ): Uri {
            if (remoteUrl.isNullOrBlank() || !isAllowedRemoteArtworkUrl(remoteUrl)) {
                return cardUri(context, fallbackCardKey)
            }
            return Uri.Builder()
                .scheme(ContentResolver.SCHEME_CONTENT)
                .authority(authority(context))
                .appendPath(PATH_REMOTE)
                .appendQueryParameter(PARAM_URL, remoteUrl)
                .appendQueryParameter(PARAM_FALLBACK, fallbackCardKey)
                .build()
        }

        fun resourceIconUri(context: Context, @DrawableRes resId: Int): Uri {
            val res = context.resources
            return Uri.Builder()
                .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
                .authority(res.getResourcePackageName(resId))
                .appendPath(res.getResourceTypeName(resId))
                .appendPath(res.getResourceEntryName(resId))
                .build()
        }

        fun cardKeyForStation(stationId: String, isPersonalSaved: Boolean = false): String =
            when (stationId) {
                CARD_PERSONAL_AI,
                CARD_DRIVE_ENERGY,
                CARD_LATE_NIGHT,
                CARD_DEEP_CUTS,
                -> stationId
                else -> if (isPersonalSaved) "$CARD_SAVED_PREFIX$stationId" else CARD_PERSONAL_AI
            }

        fun cardKeyForPivot(pivotId: String): String = when (pivotId) {
            CARD_PIVOT_ENERGY,
            CARD_PIVOT_CHILL,
            CARD_PIVOT_CURVEBALL,
            CARD_PIVOT_FAMILIAR,
            CARD_PIVOT_INSTRUMENTAL,
            -> pivotId
            else -> CARD_PIVOT_CURVEBALL
        }

        internal fun isAllowedRemoteArtworkUrl(rawUrl: String): Boolean {
            val uri = runCatching { rawUrl.toUri() }.getOrNull() ?: return false
            if (uri.scheme?.lowercase() != "https") return false
            val host = uri.host?.lowercase() ?: return false
            return ALLOWED_IMAGE_HOST_SUFFIXES.any { suffix ->
                host == suffix || host.endsWith(".$suffix")
            }
        }

        internal fun upgradeYtmArtworkUrl(rawUrl: String): String {
            if (!rawUrl.contains("googleusercontent.com") && !rawUrl.contains("ggpht.com")) {
                return rawUrl
            }
            return rawUrl
                .replace(Regex("=w\\d+-h\\d+[^&\\s]*$"), "=w544-h544-l90-rj")
                .replace(Regex("=s\\d+[^&\\s]*$"), "=w544-h544-l90-rj")
        }

        private fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
