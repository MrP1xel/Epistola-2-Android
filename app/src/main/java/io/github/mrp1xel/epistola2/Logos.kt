package io.github.mrp1xel.epistola2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Logos des expéditeurs, demandés au seul domaine de l'expéditeur puis gardés dans le cache. */
object Logos {
    private const val SIDE = 128
    private const val LOGO = 84f
    private const val RETRY = 7 * 86_400_000L
    private val known = mutableStateMapOf<String, ImageBitmap>()
    private val asked = Collections.synchronizedSet(mutableSetOf<String>())
    private val gate = Semaphore(4)

    /** Le logo du fournisseur ne dirait rien de la personne qui écrit. */
    private val PERSONAL = setOf(
        "gmail.com", "googlemail.com", "outlook.com", "outlook.fr", "hotmail.com", "hotmail.fr", "live.com", "live.fr", "msn.com", "yahoo.com", "yahoo.fr",
        "ymail.com", "icloud.com", "me.com", "mac.com", "aol.com", "gmx.com", "gmx.fr", "gmx.de", "gmx.net", "web.de", "free.fr", "orange.fr", "wanadoo.fr",
        "sfr.fr", "neuf.fr", "laposte.net", "bbox.fr", "numericable.fr", "proton.me", "protonmail.com", "pm.me", "tutanota.com", "tuta.io", "yandex.com",
        "yandex.ru", "mail.ru", "zoho.com", "ik.me", "etik.com", "ikmail.com", "skynet.be", "telenet.be", "bluewin.ch", "posteo.de", "mailbox.org", "fastmail.com",
    )

    /** Suffixes à deux parties les plus courants : sans eux, « x.co.uk » donnerait « co.uk ». */
    private val SECOND = setOf("co", "com", "org", "net", "gov", "gouv", "ac", "edu", "asso", "ne", "or")

    fun base(domain: String): String? {
        val parts = domain.lowercase().trim('.').split('.')
        if (parts.size < 2 || parts.any { p -> p.isEmpty() || !p.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } } || parts.last().all { it.isDigit() }) return null
        val n = if (parts.size > 2 && parts.last().length == 2 && parts[parts.size - 2] in SECOND) 3 else 2
        // Domaines réservés ou locaux : personne à interroger.
        return parts.takeLast(n).joinToString(".").takeUnless { it in PERSONAL || parts.last() in setOf("test", "local", "lan", "invalid", "example", "localhost", "home", "internal") }
    }

    /** Logo déjà connu ; sinon il est cherché, et l'écran se redessine quand il arrive. */
    fun of(domain: String): ImageBitmap? {
        val d = base(domain) ?: return null
        known[d]?.let { return it }
        if (!Mailbox.demo && asked.add(d)) Mailbox.scope.launch { find(d) }
        return null
    }

    private suspend fun find(domain: String) {
        val dir = File(App.app.cacheDir, "logos").apply { mkdirs() }
        val saved = File(dir, "$domain.png")
        val none = File(dir, "$domain.none")
        val image = BitmapFactory.decodeFile(saved.path) ?: run {
            if (none.exists() && System.currentTimeMillis() - none.lastModified() < RETRY) return
            val found = gate.withPermit { fetch(domain) }
            if (found == null) none.writeText("") else saved.outputStream().use { found.compress(Bitmap.CompressFormat.PNG, 100, it) }
            found
        } ?: return
        withContext(Dispatchers.Main) { known[domain] = image.asImageBitmap() }
    }

    private fun fetch(domain: String): Bitmap? {
        val home = get("https://$domain/", image = false)
        val page = home?.let { icons(String(it.first), it.second) }.orEmpty()
        val urls = page + listOf("https://$domain/apple-touch-icon.png", "https://www.$domain/apple-touch-icon.png", "https://$domain/favicon.ico")
        return urls.firstNotNullOfOrNull { u -> get(u, image = true)?.let { decode(it.first) } }
    }

    /** Icônes déclarées par la page d'accueil, la plus grande d'abord. Android ne lit pas le SVG. */
    fun icons(html: String, base: String): List<String> = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(html).mapNotNull { tag ->
        fun attribute(name: String) = Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", RegexOption.IGNORE_CASE).find(tag.value)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
        val rel = attribute("rel")?.lowercase().orEmpty()
        val href = attribute("href")?.replace("&amp;", "&") ?: return@mapNotNull null
        if ("icon" !in rel || "mask" in rel || href.substringBefore('?').endsWith(".svg", true)) return@mapNotNull null
        val size = attribute("sizes")?.lowercase()?.substringBefore('x')?.toIntOrNull() ?: if ("apple" in rel) 180 else 16
        val url = runCatching { URL(URL(base), href).toString() }.getOrNull()?.takeIf { it.startsWith("https://") && size >= 32 } ?: return@mapNotNull null
        size to url
    }.sortedByDescending { it.first }.map { it.second }.take(4).toList()

    private fun decode(data: ByteArray): Bitmap? {
        val b = BitmapFactory.decodeByteArray(data, 0, data.size)?.takeIf { it.width >= 32 && it.height >= 32 } ?: return null
        val scale = LOGO / maxOf(b.width, b.height)
        val (w, h) = b.width * scale to b.height * scale
        val out = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(b, null, RectF((SIDE - w) / 2, (SIDE - h) / 2, (SIDE + w) / 2, (SIDE + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    private fun get(url: String, image: Boolean): Pair<ByteArray, String>? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 6000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            val type = c.contentType.orEmpty()
            if (c.responseCode != 200 || image && type.isNotEmpty() && !type.startsWith("image/") && !type.startsWith("application/octet-stream")) return null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            c.inputStream.use { s ->
                while (out.size() < 512 * 1024) out.write(buffer, 0, s.read(buffer).takeIf { it > 0 } ?: break)
            }
            out.toByteArray() to c.url.toString()
        } finally {
            c.disconnect()
        }
    }.getOrNull()
}
