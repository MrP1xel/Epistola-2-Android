package io.github.mrp1xel.epistola2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min

object Pictures {
    /** Remet à l'endroit une photo de téléphone. */
    fun upright(b: Bitmap, path: String): Bitmap {
        val m = Matrix()
        when (runCatching { ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) {
            2 -> m.setScale(-1f, 1f)
            3 -> m.setRotate(180f)
            4 -> m.setScale(1f, -1f)
            5 -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            6 -> m.setRotate(90f)
            7 -> { m.setRotate(-90f); m.postScale(-1f, 1f) }
            8 -> m.setRotate(-90f)
            else -> return b
        }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    private fun load(path: String, side: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, o)
        if (o.outWidth <= 0) return null
        var n = 1
        while (max(o.outWidth, o.outHeight) / (n * 2) >= side) n *= 2
        val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = n }) ?: return null
        val scale = min(1f, side.toFloat() / max(b.width, b.height))
        return upright(if (scale < 1) Bitmap.createScaledBitmap(b, max(1, (b.width * scale).toInt()), max(1, (b.height * scale).toInt()), true) else b, path)
    }

    /** Image à mettre dans le texte d'un mail, 1600 px au plus. */
    fun inline(path: String): String? {
        val file = File(path)
        val gif = path.endsWith(".gif", true) && file.length() < 3_000_000
        val (type, data) = if (gif) "image/gif" to file.readBytes() else {
            val b = load(path, 1600) ?: return null
            val out = ByteArrayOutputStream()
            if (b.hasAlpha()) "image/png" to out.also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            else "image/jpeg" to out.also { b.compress(Bitmap.CompressFormat.JPEG, 86, it) }.toByteArray()
        }
        return "data:$type;base64," + Base64.encodeToString(data, Base64.NO_WRAP)
    }

    /** Carré de 256 px, pour l'image d'un compte. */
    fun face(path: String, dir: String): String? {
        val b = load(path, 1024) ?: return null
        val side = min(b.width, b.height)
        val square = Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        val out = File(dir, "${System.currentTimeMillis()}.png")
        out.outputStream().use { Bitmap.createScaledBitmap(square, 256, 256, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return out.path
    }
}

/** Copie un fichier choisi ailleurs dans le cache : l'accès donné par Android ne dure pas. */
fun bring(context: Context, uri: Uri): String? {
    // Une autre application pourrait désigner nos propres fichiers, comme la base du courrier.
    if (uri.scheme != "content" || uri.authority?.startsWith(context.packageName) == true) return null
    return runCatching {
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val safe = (name ?: uri.lastPathSegment ?: "fichier").substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trimStart('.').take(120).ifEmpty { "fichier" }
        val dir = File(context.cacheDir, "joints/${System.nanoTime()}").apply { mkdirs() }
        val out = File(dir, safe)
        context.contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use(i::copyTo) }
        out.path
    }.getOrNull()
}

/** Désinscription en un clic (RFC 8058) : ni cookie, ni redirection. */
object Leave {
    /** Rend la raison du refus, ou nul si le site a accepté. */
    fun ask(url: String): String? = runCatching {
        if (!url.startsWith("https://")) return "adresse non sécurisée"
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray()) }
            if (c.responseCode in 200..299) null else "réponse ${c.responseCode}"
        } finally {
            c.disconnect()
        }
    }.getOrElse { "site injoignable" }
}
