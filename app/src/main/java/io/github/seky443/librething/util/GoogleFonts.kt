package io.github.seky443.librething.util

import android.content.Context
import android.graphics.Typeface
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetches a family from Google Fonts' public web service -- no Play services or API key needed --
 * and keeps the file in app storage. The only hosts contacted are fonts.googleapis.com (for the
 * stylesheet naming the file) and fonts.gstatic.com (for the file itself), both over https.
 */
object GoogleFonts {
    enum class Result { OK, NOT_FOUND, FAILED }

    private const val CSS_URL = "https://fonts.googleapis.com/css2"
    private const val MAX_FONT_BYTES = 10L * 1024 * 1024

    // The family goes into a URL and a file name, so only what family names consist of.
    private val FAMILY_NAME = Regex("[A-Za-z0-9]+( [A-Za-z0-9]+){0,7}")
    private val FONT_URL = Regex("""url\((https://fonts\.gstatic\.com/[^)\s'"]+\.ttf)\)""")

    private val client by lazy {
        OkHttpClient.Builder()
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    fun isValidName(family: String): Boolean = family.length <= 64 && FAMILY_NAME.matches(family)

    /** The first font file named by a Google Fonts stylesheet, if it's where such files live. */
    internal fun fontUrlIn(css: String): String? = FONT_URL.find(css)?.groupValues?.get(1)

    private fun fileFor(context: Context, family: String) =
        File(File(context.filesDir, "fonts"), family.replace(' ', '_') + ".ttf")

    /** The downloaded face of [family], or null if it isn't there or can't be read. */
    fun typeface(context: Context, family: String): Typeface? {
        if (!isValidName(family)) return null
        val file = fileFor(context, family)
        if (!file.isFile) return null
        return runCatching { Typeface.createFromFile(file) }.getOrNull()
    }

    /** Makes [family] available to [typeface]. Blocking: call off the main thread. */
    fun download(context: Context, family: String): Result {
        if (!isValidName(family)) return Result.NOT_FOUND
        val target = fileFor(context, family)
        if (target.isFile) return Result.OK
        return try {
            val css = client.newCall(
                Request.Builder().url(CSS_URL.toHttpUrl().newBuilder().addQueryParameter("family", family).build())
                    // A generic client is answered with plain TrueType files.
                    .header("User-Agent", "font-fetch/1.0")
                    .build(),
            ).execute().use { response ->
                // The service answers 400 for a family it doesn't have.
                if (response.code == 400) return Result.NOT_FOUND
                if (!response.isSuccessful) return Result.FAILED
                response.body?.string() ?: return Result.FAILED
            }
            val url = fontUrlIn(css) ?: return Result.FAILED
            val bytes = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) return Result.FAILED
                val source = response.body?.source() ?: return Result.FAILED
                if (source.request(MAX_FONT_BYTES + 1)) return Result.FAILED
                source.readByteArray()
            }
            if (!looksLikeFont(bytes)) return Result.FAILED
            // Written aside first, so a cut-off write never passes for a font.
            target.parentFile?.mkdirs()
            val partial = File(target.path + ".part")
            partial.writeBytes(bytes)
            if (partial.renameTo(target)) Result.OK else Result.FAILED
        } catch (e: IOException) {
            Result.FAILED
        }
    }

    /** TrueType and OpenType files start with one of these. */
    private fun looksLikeFont(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val head = bytes.copyOf(4)
        return head.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
            String(head, Charsets.US_ASCII) in setOf("OTTO", "true")
    }
}
