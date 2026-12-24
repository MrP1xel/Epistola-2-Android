package io.github.mrp1xel.epistola2

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mrp1xel.epistola2.core.Letter
import io.github.mrp1xel.epistola2.core.SignatureInfo
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private val FONTS = listOf("Arial", "Verdana", "Trebuchet MS", "Georgia", "Times New Roman", "Courier New", "Comic Sans MS")
private val SIZES = listOf("Petit" to 12, "Normal" to 15, "Moyen" to 18, "Grand" to 24, "Très grand" to 32)
private val INKS = listOf("#C0392B", "#D35400", "#B7791F", "#2E8B57", "#148F9B", "#2F6FDE", "#7D4CDB", "#C2378A", "#7F7F7F", "#000000", "#FFFFFF")
private val MARKS = listOf("#FFE58A", "#FFCFA3", "#FFB8B8", "#BDE8C5", "#B9DDFB", "#E1CCF7")

/** L'éditeur de texte, partagé avec la version Linux. */
class Pen(private val changed: () -> Unit) {
    var view: WebView? = null
    var on by mutableStateOf(emptySet<String>())
        private set
    var size by mutableStateOf(15)
        private set
    var ready = false
    private val main = Handler(Looper.getMainLooper())

    fun js(code: String) { view?.evaluateJavascript("epistola.$code", null) }
    fun run(command: String, value: String? = null) = js("run(${JSONObject.quote(command)}, ${value?.let(JSONObject::quote) ?: "null"})")

    /** Texte tel qu'il est à l'écran ; nul si l'éditeur n'est pas là. */
    suspend fun html(): String? {
        val v = view?.takeIf { ready } ?: return null
        return withTimeoutOrNull(3000) {
            suspendCancellableCoroutine { c -> v.evaluateJavascript("epistola.html()") { r -> c.resume(runCatching { JSONArray("[$r]").getString(0) }.getOrNull()) } }
        }
    }

    @JavascriptInterface
    fun post(message: String) {
        main.post {
            val m = JSONObject(message)
            if (m.optBoolean("dirty")) changed()
            m.optJSONObject("state")?.let { s ->
                on = s.keys().asSequence().filter { s.opt(it) == true }.toSet()
                size = s.optInt("size", 15)
            }
        }
    }
}

/** Fenêtre de rédaction : tout l'écran sur téléphone, à part et bordée de rouge sur tablette. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WritePane(desk: Desk, w: Writing, wide: Boolean) {
    val context = LocalContext.current
    val pen = remember(w.key) { Pen { desk.touched(w) { this } } }
    val l = w.letter
    var copies by remember(w.key) { mutableStateOf(l.cc.isNotEmpty() || l.bcc.isNotEmpty()) }
    var later by remember { mutableStateOf(false) }
    var warn by remember { mutableStateOf<Pair<String, Long>?>(null) }
    var drop by remember { mutableStateOf(false) }

    // Le texte de l'éditeur rejoint le message peu après chaque frappe, avant l'enregistrement du brouillon.
    suspend fun gather() { pen.html()?.let { h -> if (h != w.letter.html) w.letter = w.letter.copy(html = h) } }
    LaunchedEffect(w.key) { while (true) { delay(1200); if (w.dirty) gather() } }

    fun leave() { desk.run { gather(); desk.put(w) } }
    fun send(at: Long) = desk.run { gather(); desk.send(w, at) }
    fun check(at: Long) {
        // Un oubli courant : le texte parle d'une pièce jointe qui n'est pas là.
        val text = l.html.substringBefore("<blockquote").replace(Regex("<[^>]+>"), " ")
        val forgot = l.files.isEmpty() && Regex("pi[èe]ces? jointes?|ci-joint|en pj\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
        when {
            l.to.isBlank() && l.cc.isBlank() && l.bcc.isBlank() -> desk.say("Ajoute au moins un destinataire")
            forgot -> warn = "Ton message parle d'une pièce jointe, mais aucun fichier n'est joint." to at
            l.subject.isBlank() -> warn = "Ce message n'a pas d'objet." to at
            else -> send(at)
        }
    }

    fun join(paths: List<String>) = desk.touched(w) { copy(files = files + paths) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) desk.run {
            val got = withContext(Dispatchers.IO) { uris.mapNotNull { bring(context, it) } }
            if (got.size < uris.size) desk.say("Un fichier n'a pas pu être lu")
            join(got)
        }
    }
    val images = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris ->
        if (uris.isNotEmpty()) desk.run {
            val got = withContext(Dispatchers.IO) { uris.map { u -> bring(context, u)?.let(Pictures::inline) } }
            got.filterNotNull().forEach { pen.js("insertImage(${JSONObject.quote(it)})") }
            if (null in got) desk.say("Une image n'a pas pu être lue")
        }
    }

    Box(Modifier.fillMaxSize().background(if (wide) Color(0x80140F0B) else paper.wax).clickable(interactionSource = null, indication = null) {}, Alignment.Center) {
        Surface(
            if (wide) Modifier.systemBarsPadding().imePadding().padding(18.dp).widthIn(max = 860.dp).fillMaxHeight() else Modifier.systemBarsPadding().imePadding().fillMaxSize(),
            RoundedCornerShape(if (wide) 18.dp else 0.dp), paper.list, paper.text, border = if (wide) BorderStroke(2.dp, paper.wax) else null, shadowElevation = if (wide) 20.dp else 0.dp,
        ) {
            Column {
                Row(Modifier.fillMaxWidth().background(paper.wax).heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Press(R.drawable.ic_close, "Fermer et garder le brouillon", tint = paper.onWax) { leave() }
                    Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                        Text(l.subject.ifBlank { "Nouveau message" }, color = paper.onWax, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (w.state.isNotEmpty()) Text(w.state, color = paper.onWax.copy(alpha = .85f), fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1)
                    }
                    Press(R.drawable.ic_trash, "Supprimer ce message", tint = paper.onWax) { drop = true }
                    Press(R.drawable.ic_attach, "Joindre des fichiers", tint = paper.onWax) { files.launch(arrayOf("*/*")) }
                    Press(R.drawable.ic_scheduled, "Programmer l'envoi", tint = paper.onWax) { later = true }
                    Press(R.drawable.ic_send, "Envoyer", tint = paper.onWax) { desk.run { gather(); check(0) } }
                }
                if (desk.nav.accounts.size > 1) From(desk, w, pen)
                Recipients(desk, "À", l.to, l.to.isEmpty(), { t -> desk.touched(w) { copy(to = t) } }) { if (!copies) Say("Cc Cci") { copies = true } }
                if (copies) {
                    Recipients(desk, "Cc", l.cc, false, { t -> desk.touched(w) { copy(cc = t) } })
                    Recipients(desk, "Cci", l.bcc, false, { t -> desk.touched(w) { copy(bcc = t) } })
                }
                Field("Objet") {
                    BasicTextField(l.subject, { t -> desk.touched(w) { copy(subject = t) } }, Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(paper.text, 16.sp, FontWeight.SemiBold), cursorBrush = SolidColor(paper.wax), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Next))
                }
                if (l.files.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                    l.files.forEach { f ->
                        Surface(shape = CircleShape, color = paper.card, border = BorderStroke(1.dp, paper.line)) {
                            Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Glyph(R.drawable.ic_attach, tint = paper.link, size = 16.dp)
                                Text(File(f).name, Modifier.padding(start = 6.dp).widthIn(max = 200.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                Press(R.drawable.ic_close, "Retirer ${File(f).name}", Modifier.size(36.dp), tint = paper.muted) { desk.touched(w) { copy(files = this.files - f) } }
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) { key(w.key) { EditorView(desk, w.letter.html, pen, focus = l.to.isNotEmpty()) } }
                HorizontalDivider(color = paper.soft)
                Tools(desk, w, pen) { images.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            }
        }
    }
    if (later) Times(desk, "Programmer l'envoi", sending = true, { later = false }) { at -> later = false; desk.run { gather(); check(at) } }
    if (drop) Confirm("Supprimer ce message ?", "Le texte et son brouillon seront effacés.", "Supprimer", { drop = false }) { drop = false; desk.discard(w) }
    warn?.let { (text, at) -> Confirm("Envoyer quand même ?", text, "Envoyer", { warn = null }) { warn = null; send(at) } }
}

@Composable
private fun Field(label: String, end: @Composable () -> Unit = {}, content: @Composable () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.widthIn(min = 46.dp), color = paper.muted, fontSize = 14.sp)
        Box(Modifier.weight(1f)) { content() }
        end()
    }
    HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = paper.soft)
}

@Composable
private fun From(desk: Desk, w: Writing, pen: Pen) {
    var open by remember { mutableStateOf(false) }
    val a = desk.nav.accounts.find { it.id == w.letter.account } ?: return
    Field("De") {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Changer de compte") { open = true }.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            AccountFace(a, 24.dp)
            Text(a.address, Modifier.weight(1f, fill = false), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph(R.drawable.ic_down, tint = paper.muted, size = 18.dp)
        }
        DropdownMenu(open, { open = false }) {
            desk.nav.accounts.forEach { b ->
                DropdownMenuItem({ Text(b.address) }, {
                    open = false
                    desk.touched(w) { copy(account = b.id) }
                    // La signature suit le compte, sauf si elle a été retouchée ou choisie à la main.
                    desk.run { sign(desk, w, pen, desk.ask { it.defaultSignature(b.id) }, auto = true) }
                }, leadingIcon = { AccountFace(b, 26.dp) })
            }
        }
    }
}

private suspend fun sign(desk: Desk, w: Writing, pen: Pen, id: Long, auto: Boolean) {
    val (cls, html) = desk.ask { it.signatureBlock(id) }
    pen.js("sign(${JSONObject.quote(cls)}, ${JSONObject.quote(html)}, $auto)")
    desk.touched(w) { copy(signature = id) }
}

@Composable
private fun Recipients(desk: Desk, label: String, start: String, focus: Boolean, change: (String) -> Unit, end: @Composable () -> Unit = {}) {
    var field by remember { mutableStateOf(TextFieldValue(start, TextRange(start.length))) }
    var typed by remember { mutableStateOf(false) }
    var here by remember { mutableStateOf(false) }
    val asker = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (focus) { delay(200); runCatching { asker.requestFocus() } } }
    val last = field.text.substringAfterLast(',').trim()
    val found by produceState(emptyList<String>(), last, typed) { value = if (typed && last.length >= 2) { delay(120); desk.ask { it.complete(last) } } else emptyList() }
    Field(label, end) {
        BasicTextField(
            field, { typed = typed || it.text != field.text; field = it; change(it.text) },
            Modifier.fillMaxWidth().focusRequester(asker).onFocusChanged { here = it.isFocused; if (!here) typed = false }.padding(vertical = 8.dp),
            textStyle = TextStyle(paper.text, 15.5.sp, lineHeight = 21.sp), maxLines = 4, cursorBrush = SolidColor(paper.wax),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
        )
    }
    if (here) found.forEach { a ->
        Row(Modifier.fillMaxWidth().background(paper.card).clickable {
            val head = field.text.substringBeforeLast(',', "").trim()
            val full = (if (head.isEmpty()) "" else "$head, ") + a + ", "
            field = TextFieldValue(full, TextRange(full.length))
            typed = false
            change(full)
        }.heightIn(min = 44.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Glyph(R.drawable.ic_account, tint = paper.muted, size = 20.dp)
            Text(a, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EditorView(desk: Desk, html: String, pen: Pen, focus: Boolean) {
    val back = paper.list
    val dark = paper.dark
    if (App.testing) return Text(html.replace(Regex("<br ?/?>|</(div|p)>"), "\n").replace(Regex("<[^>]+>"), "").trim(), Modifier.padding(18.dp))
    var gone by remember { mutableStateOf(false) }
    if (gone) return Column(Modifier.padding(18.dp)) {
        Text("L'éditeur s'est arrêté. Ton texte est gardé.", color = paper.muted)
        Say("Rouvrir") { gone = false }
    }
    AndroidView({ ctx ->
        WebView(ctx).apply {
            layoutParams = FULL
            settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
            }
            setBackgroundColor(back.toArgb())
            // Le message cité a été nettoyé et la page interdit tout script : seul l'éditeur d'Epistola tourne.
            addJavascriptInterface(pen, "Android")
            webViewClient = object : PageClient({ gone = true }) {
                override fun shouldOverrideUrlLoading(v: WebView, q: WebResourceRequest) = true

                override fun onPageFinished(v: WebView, url: String?) {
                    if (pen.ready) return
                    desk.run {
                        val script = desk.ask { it.editorScript() }
                        v.evaluateJavascript("globalThis.webkit={messageHandlers:{editor:{postMessage:m=>Android.post(m)}}};$script") {
                            pen.ready = true
                            if (focus) { v.requestFocus(); pen.js("focus()") }
                        }
                    }
                }
            }
            pen.view = this
            loadDataWithBaseURL(null, Sheets.editor(html, back, ink = "", dark = dark), "text/html", "utf-8", null)
        }
    }, Modifier.fillMaxSize(), onRelease = { pen.ready = false; pen.view = null; it.destroy() })
}

object Sheets {
    /** Même page que sur Linux : aucun script n'y est permis, seules les images du message le sont. */
    fun editor(html: String, paperOf: Color, ink: String, dark: Boolean): String {
        val (text, link, scheme) = if (dark) Triple("#EFE3CB", "#EF8A76", "dark") else Triple(ink.ifEmpty { "#3A2C1E" }, "#B3312A", "light")
        val back = "#%06X".format(paperOf.toArgb() and 0xFFFFFF)
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\">" +
            "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:\">" +
            "<style>:root{color-scheme:$scheme}html{background:$back;color:$text;font:15px/1.5 sans-serif}body{margin:0}a{color:$link}" +
            "#ed{min-height:calc(100vh - 32px);padding:16px 18px;outline:none;overflow-wrap:anywhere}p{margin:0 0 1em}img{max-width:100%}img.picked{outline:2px solid $link}</style>" +
            "</head><body><div id=\"ed\" contenteditable=\"true\">$html</div></body></html>"
    }
}

/** Barre de mise en forme, à faire glisser sur un petit écran. */
@Composable
private fun Tools(desk: Desk, w: Writing, pen: Pen, image: () -> Unit) = Column(Modifier.background(paper.bar)) {
    if ("image" in pen.on) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Image", Modifier.padding(horizontal = 8.dp), color = paper.muted, fontSize = 13.sp)
        listOf("Petite" to 200, "Moyenne" to 400, "Grande" to 640, "D'origine" to 0, "Retirer" to -1).forEach { (t, px) -> Say(t) { pen.js("imageWidth($px)") } }
    }
    var link by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable
        fun style(icon: Int, what: String, state: String, run: () -> Unit) = Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (state in pen.on) paper.field else Color.Transparent)) { Press(icon, what, tint = if (state in pen.on) paper.link else paper.text, run = run) }
        style(R.drawable.ic_bold, "Gras", "bold") { pen.run("bold") }
        style(R.drawable.ic_italic, "Italique", "italic") { pen.run("italic") }
        style(R.drawable.ic_underline, "Souligné", "underline") { pen.run("underline") }
        Drop(R.drawable.ic_size, "Taille") { done -> SIZES.forEach { (t, px) -> DropdownMenuItem({ Text(t, fontSize = (px * .9).sp) }, { done(); pen.js("size($px)") }, trailingIcon = { if (pen.size == px) Glyph(R.drawable.ic_check, tint = paper.link, size = 18.dp) }) } }
        Drop(R.drawable.ic_font, "Police") { done -> FONTS.forEach { f -> DropdownMenuItem({ Text(f) }, { done(); pen.run("fontName", f) }) } }
        Drop(R.drawable.ic_color, "Couleur du texte") { done -> Swatches(INKS) { done(); pen.run("foreColor", it) } }
        Drop(R.drawable.ic_highlight, "Surligner") { done -> Swatches(MARKS + "transparent") { done(); pen.run("hiliteColor", it) } }
        Press(R.drawable.ic_insert_image, "Insérer une image dans le texte", run = image)
        Press(R.drawable.ic_link, "Insérer un lien") { link = true }
        style(R.drawable.ic_bullets, "Liste à puces", "bullets") { pen.run("insertUnorderedList") }
        style(R.drawable.ic_numbers, "Liste numérotée", "numbers") { pen.run("insertOrderedList") }
        style(R.drawable.ic_quote, "Citation", "quote") { pen.js("quote()") }
        style(R.drawable.ic_center, "Centrer", "center") { pen.run(if ("center" in pen.on) "justifyLeft" else "justifyCenter") }
        style(R.drawable.ic_right, "Aligner à droite", "right") { pen.run(if ("right" in pen.on) "justifyLeft" else "justifyRight") }
        style(R.drawable.ic_strike, "Barré", "strike") { pen.run("strikeThrough") }
        Press(R.drawable.ic_clear, "Retirer la mise en forme") { pen.run("removeFormat") }
        Signatures(desk, w, pen)
    }
    if (link) AskText("Insérer un lien", "Adresse", "https://", "Insérer", { link = false }) { t ->
        link = false
        val url = if (Regex("^(https?://|mailto:)", RegexOption.IGNORE_CASE).containsMatchIn(t)) t else if ('@' in t && '/' !in t) "mailto:$t" else "https://$t"
        pen.js("link(${JSONObject.quote(url)})")
    }
}

@Composable
private fun Drop(icon: Int, what: String, content: @Composable (done: () -> Unit) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    Press(icon, what) { open = true }
    // Sans prendre le clavier : le texte choisi doit le rester.
    DropdownMenu(open, { open = false }, properties = androidx.compose.ui.window.PopupProperties(focusable = false)) { content { open = false } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(colors: List<String>, choose: (String) -> Unit) = FlowRow(Modifier.widthIn(max = 232.dp).padding(8.dp)) {
    colors.forEach { c ->
        val clear = c == "transparent"
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClickLabel = if (clear) "Aucune" else c) { choose(c) }.padding(6.dp).border(1.dp, paper.line, CircleShape).clip(CircleShape).background(if (clear) Color.Transparent else hue(c)), Alignment.Center) {
            if (clear) Glyph(R.drawable.ic_close, tint = paper.muted, size = 16.dp)
        }
    }
}

@Composable
private fun Signatures(desk: Desk, w: Writing, pen: Pen) {
    val all by produceState(emptyList<SignatureInfo>(), desk.tick) { value = desk.ask { it.signatures() } }
    if (all.isEmpty()) return
    Drop(R.drawable.ic_signature, "Signature") { done ->
        (listOf(SignatureInfo(0, "Aucune signature", "")) + all).forEach { s ->
            DropdownMenuItem({ Text(s.name) }, { done(); desk.run { sign(desk, w, pen, s.id, auto = false) } }, trailingIcon = { if (w.letter.signature == s.id) Glyph(R.drawable.ic_check, tint = paper.link, size = 18.dp) })
        }
    }
}
