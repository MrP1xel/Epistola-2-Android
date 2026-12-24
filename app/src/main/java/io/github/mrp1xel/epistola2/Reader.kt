package io.github.mrp1xel.epistola2

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mrp1xel.epistola2.core.FileInfo
import io.github.mrp1xel.epistola2.core.Player
import io.github.mrp1xel.epistola2.core.Reading
import io.github.mrp1xel.epistola2.core.Reply
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Message ouvert. `alone` : la lecture occupe tout l'écran et montre un bouton de retour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Reader(desk: Desk, modifier: Modifier = Modifier, alone: Boolean) {
    val r = desk.reading
    Column(modifier.background(paper.reader)) {
        Bar(desk, r, alone)
        HorizontalDivider(color = paper.soft)
        if (r == null) return@Column Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = paper.wax) }
        key(r.id) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Column(Modifier.padding(horizontal = 18.dp)) {
                    Text(r.subject, Modifier.padding(top = 18.dp, bottom = 12.dp), style = Title)
                    Header(desk, r)
                    if (r.labels.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                        r.labels.forEach { l -> Pill(l, icon = R.drawable.ic_bookmark) }
                    }
                    Classified(desk, r)
                    if (r.blockedImages) Notice("Les images distantes sont bloquées : elles peuvent dire à l'expéditeur que tu as ouvert ce mail.", Modifier.padding(top = 10.dp), R.drawable.ic_image) {
                        if (r.role != "spam") Say("Toujours pour lui") { desk.run { desk.ask { it.setImagesFor(r.fromAddr, true) }; desk.show(desk.options.copy(images = true)) } }
                        Say("Afficher") { desk.show(desk.options.copy(images = true)) }
                    }
                    if (r.invitation.isNotEmpty()) Notice(r.invitation, Modifier.padding(top = 10.dp), R.drawable.ic_calendar) {
                        Say("Ajouter au calendrier") { desk.run { desk.orders.emit(Order.Open(desk.ask { it.attachment(r.id, r.invitationPart) }, "text/calendar")) } }
                    }
                    Thread(desk, r)
                }
                Body(desk, r)
                Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
                    if (r.files.isNotEmpty()) Files(desk, r)
                    r.players.forEach { p -> key(p.link) { PlayerCard(desk, p) } }
                }
            }
            if (r.canReply) QuickReply(desk, r)
        }
    }
}

@Composable
private fun Bar(desk: Desk, r: Reading?, alone: Boolean) = Row(Modifier.fillMaxWidth().background(paper.bar).heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Press(if (alone) R.drawable.ic_back else R.drawable.ic_close, if (alone) "Retour à la liste" else "Fermer le message") { desk.close() }
    Spacer(Modifier.weight(1f))
    val id = r?.id ?: return@Row
    val ids = listOf(id)
    if (r.role == "spam") Press(R.drawable.ic_restore, "Pas un pourriel") { desk.act(ids, "inbox") }
    else if (r.role != "archive") Press(R.drawable.ic_archive, "Archiver") { desk.act(ids, "archive") }
    if (r.role == "trash" || r.role == "spam") Press(R.drawable.ic_trash, "Supprimer définitivement") { desk.ask = Ask.Delete(ids) } else Press(R.drawable.ic_trash, "Supprimer") { desk.act(ids, "trash") }
    Press(R.drawable.ic_unread_mail, "Marquer comme non lu") { desk.act(ids, "read"); if (alone) desk.close() }
    Press(R.drawable.ic_flag, if (r.isFlagged) "Ne plus signaler" else "Signaler", tint = if (r.isFlagged) paper.link else paper.text) { desk.act(ids, "flag") }
    Box {
        var open by remember { mutableStateOf(false) }
        var source by remember { mutableStateOf("") }
        Press(R.drawable.ic_more, "Autres actions") { open = true }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun entry(icon: Int, title: String, run: () -> Unit) = DropdownMenuItem({ Text(title) }, { open = false; run() }, leadingIcon = { Glyph(icon) })
            if (r.canReply) {
                entry(R.drawable.ic_reply, "Répondre") { desk.answer(id, Reply.SENDER) }
                entry(R.drawable.ic_reply_all, "Répondre à tous") { desk.answer(id, Reply.ALL) }
            }
            entry(R.drawable.ic_forward, "Transférer") { desk.answer(id, Reply.FORWARD) }
            HorizontalDivider(color = paper.line)
            entry(R.drawable.ic_move, "Déplacer") { desk.ask = Ask.Move(ids, r.account) }
            entry(R.drawable.ic_tag, "Étiqueter") { desk.ask = Ask.Tag(ids) }
            if (r.isSnoozed) entry(R.drawable.ic_later, "Annuler le rappel") { desk.snooze(ids, 0) } else entry(R.drawable.ic_later, "Rappeler plus tard") { desk.ask = Ask.Snooze(ids) }
            entry(R.drawable.ic_star, if (r.isVip) "Retirer des VIP" else "Ajouter aux VIP") { desk.vip(id) }
            if (r.role != "spam") entry(R.drawable.ic_spam, "Indésirable") { desk.act(ids, "spam") }
            if (r.hasHtml || r.hasSource) HorizontalDivider(color = paper.line)
            if (r.hasHtml) entry(R.drawable.ic_text, if (desk.options.forceText) "Version mise en forme" else "Version texte") { desk.show(desk.options.copy(forceText = !desk.options.forceText)) }
            if (r.hasHtml && paper.dark && !desk.options.forceText) entry(R.drawable.ic_palette, if (desk.options.original) "Couleurs sombres" else "Voir l'original") { desk.show(desk.options.copy(original = !desk.options.original)) }
            if (r.hasSource) entry(R.drawable.ic_code, "Afficher la source") { desk.run { source = desk.ask { it.source(id) } } }
        }
        if (source.isNotEmpty()) Panel("Source du message", { source = "" }) {
            SelectionContainer(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) { Text(source.take(60_000), fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 15.sp) }
        }
    }
}

@Composable
private fun Header(desk: Desk, r: Reading) {
    var details by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Détails") { details = !details }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SenderFace(r.from, r.fromAddr, r.logo, 44.dp, desk.logos)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.from, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (r.isVip) Glyph(R.drawable.ic_star, Modifier.padding(start = 6.dp), androidx.compose.ui.graphics.Color(0xFFD89B1D), 16.dp)
            }
            Text(r.line, color = paper.muted, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Glyph(if (details) R.drawable.ic_up else R.drawable.ic_down, tint = paper.muted)
    }
    if (details) Surface(Modifier.fillMaxWidth().padding(top = 10.dp), RoundedCornerShape(12.dp), paper.card, paper.text) {
        SelectionContainer { Text(r.details, Modifier.padding(14.dp), fontSize = 13.sp, lineHeight = 20.sp) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Classified(desk: Desk, r: Reading) {
    if (r.classified.isEmpty() && r.unsubscribe.isEmpty()) return
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (r.classified.isNotEmpty()) {
            Text(r.classified, Modifier.padding(end = 2.dp), color = paper.muted, fontSize = 12.5.sp)
            Say("Changer") { desk.ask = Ask.Classify(listOf(r.id), r.fromAddr) }
        }
        if (r.unsubscribed.isNotEmpty()) Text(r.unsubscribed, color = paper.muted, fontSize = 12.5.sp)
        else if (r.unsubscribe.isNotEmpty()) Say("Se désinscrire") { desk.ask = Ask.Unsubscribe(listOf(r.id), r) }
    }
}

@Composable
private fun Thread(desk: Desk, r: Reading) {
    val before = r.thread.filter { it.id != r.id }
    if (before.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).animateContentSize()) {
        Say(if (open) "Masquer le fil" else "Afficher le fil (${before.size + 1} messages)") { open = !open }
        if (open) before.forEach { t ->
            Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Ouvrir ce message") { desk.open(t.id) }, RoundedCornerShape(12.dp), paper.card, paper.text, border = BorderStroke(1.dp, paper.soft)) {
                Column(Modifier.padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(t.who, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.`when`, color = paper.muted, fontSize = 12.sp)
                    }
                    Text(t.text, fontSize = 14.sp, lineHeight = 19.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val LINK = Regex("""https?://[^\s<>"]+[^\s<>".,;:!?)\]']""")

@Composable
private fun Body(desk: Desk, r: Reading) {
    when {
        desk.bodyError.isNotEmpty() && !r.ready -> Notice(desk.bodyError, Modifier.padding(18.dp), R.drawable.ic_warning) { Say("Réessayer") { desk.retry() } }
        !r.ready -> Row(Modifier.padding(horizontal = 18.dp, vertical = 28.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(22.dp), paper.wax, 2.5.dp)
            Text("Téléchargement du message…", color = paper.muted)
        }
        r.html.isNotEmpty() -> MailPage(desk, r.html)
        else -> SelectionContainer(Modifier.padding(horizontal = 18.dp, vertical = 18.dp)) {
            val style = TextLinkStyles(SpanStyle(paper.link, textDecoration = TextDecoration.Underline))
            Text(remember(r.text, style) {
                buildAnnotatedString {
                    var at = 0
                    for (m in LINK.findAll(r.text)) {
                        append(r.text.substring(at, m.range.first))
                        withLink(LinkAnnotation.Clickable("lien", style) { desk.orders.tryEmit(Order.Link(m.value)) }) { append(m.value) }
                        at = m.range.last + 1
                    }
                    append(r.text.substring(at))
                }
            }.let { if (it.isEmpty()) androidx.compose.ui.text.AnnotatedString("Ce message n'a pas de texte.") else it }, fontSize = 15.5.sp, lineHeight = 23.sp)
        }
    }
}

/** Sans taille imposée, une page web croit sa fenêtre haute de zéro et `vh` ne vaut rien. */
val FULL get() = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

/** Android peut arrêter le moteur web à tout moment, faute de mémoire par exemple : sans réponse ici, l'application s'arrêterait avec lui. */
abstract class PageClient(private val gone: () -> Unit) : WebViewClient() {
    override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
        gone()
        return true
    }
}

/** Le HTML du message, déjà nettoyé par le cœur : ni script, ni cadre, ni image distante bloquée. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun MailPage(desk: Desk, html: String) {
    val back = paper.reader.toArgb()
    if (App.testing) return Text("[message mis en forme]", Modifier.padding(18.dp))
    AndroidView(
        { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                settings.apply {
                    javaScriptEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = true
                    displayZoomControls = false
                }
                isVerticalScrollBarEnabled = false
                webViewClient = object : PageClient({
                    desk.say("L'affichage mis en forme s'est arrêté, voici le texte")
                    desk.show(desk.options.copy(forceText = true))
                }) {
                    override fun shouldOverrideUrlLoading(v: WebView, q: WebResourceRequest): Boolean {
                        desk.orders.tryEmit(Order.Link(q.url.toString()))
                        return true
                    }
                }
            }
        },
        Modifier.fillMaxWidth().padding(top = 12.dp),
        onRelease = { it.destroy() },
    ) { v ->
        v.setBackgroundColor(back)
        // Recharger la même page ferait clignoter le message à chaque synchro.
        if (v.tag != html) {
            v.tag = html
            v.loadDataWithBaseURL(null, page(html), "text/html", "utf-8", null)
        }
    }
}

private fun page(html: String): String {
    val meta = "<meta name=\"viewport\" content=\"width=device-width\">"
    val at = html.indexOf("<head>", ignoreCase = true)
    return if (at >= 0) html.substring(0, at + 6) + meta + html.substring(at + 6) else "<!DOCTYPE html><html><head>$meta</head><body>$html</body></html>"
}

// --- Pièces jointes ------------------------------------------------------------

@Composable
private fun Files(desk: Desk, r: Reading) {
    var risky by remember { mutableStateOf<Pair<FileInfo, () -> Unit>?>(null) }
    var seen by remember { mutableStateOf<Pair<String, FileInfo>?>(null) }

    /** Un fichier suspect ne s'ouvre et ne se partage qu'après confirmation. */
    fun careful(f: FileInfo, run: () -> Unit) { if (f.warnings.isEmpty() && !f.isProgram) run() else risky = f to run }
    fun with(f: FileInfo, order: (String) -> Order) = careful(f) { desk.run { desk.orders.emit(order(desk.ask { it.attachment(r.id, f.part) })) } }

    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (r.files.size > 1) "${r.files.size} pièces jointes" else "Pièce jointe", Modifier.weight(1f), fontWeight = FontWeight.Bold)
        if (r.files.size > 1) Say("Tout enregistrer") {
            val all = { desk.run { desk.orders.emit(Order.SaveAll(desk.ask { c -> r.files.map { c.attachment(r.id, it.part) } })) }; Unit }
            r.files.firstOrNull { it.warnings.isNotEmpty() || it.isProgram }?.let { risky = it to all } ?: all()
        }
    }
    r.files.forEach { f ->
        Surface(Modifier.fillMaxWidth().padding(top = 8.dp), RoundedCornerShape(14.dp), paper.card, paper.text, border = BorderStroke(1.dp, if (f.warnings.isEmpty()) paper.line else paper.wax)) {
            Column {
                if (f.isImage) Thumb(desk, r.id, f) { path -> seen = path to f }
                Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Ouvrir") { with(f) { Order.Open(it, f.mime) } }.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(if (f.isImage) R.drawable.ic_image else R.drawable.ic_file, tint = paper.link)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(f.name, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(f.detail, color = paper.muted, fontSize = 12.5.sp)
                    }
                    Press(R.drawable.ic_forward, "Partager") { with(f) { Order.Share(listOf(it), f.mime) } }
                    Press(R.drawable.ic_save, "Enregistrer") { with(f) { Order.Save(it, f.mime) } }
                }
                f.warnings.forEach { w ->
                    Row(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                        Glyph(R.drawable.ic_warning, tint = paper.link, size = 18.dp)
                        Text(w, color = paper.link, fontSize = 13.sp, lineHeight = 17.sp)
                    }
                }
            }
        }
    }
    risky?.let { (f, run) ->
        Confirm("Fichier à risque", "${f.name}\n\n" + (f.warnings.ifEmpty { listOf("Ce fichier est un programme.") }).joinToString("\n") + "\n\nNe continue que si tu attendais ce fichier de ${r.from}.", "Continuer", { risky = null }) { risky = null; run() }
    }
    seen?.let { (path, f) -> Picture(path, f.name) { seen = null } }
}

/** Image réduite à la taille utile : une photo de téléphone remplirait la mémoire. */
fun decode(path: String, side: Int): ImageBitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, o)
    if (o.outWidth <= 0) return null
    var n = 1
    while (maxOf(o.outWidth, o.outHeight) / (n * 2) >= side) n *= 2
    val b = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = n }) ?: return null
    return Pictures.upright(b, path).asImageBitmap()
}

@Composable
private fun Thumb(desk: Desk, id: Long, f: FileInfo, open: (String) -> Unit) {
    val image by produceState<Pair<String, ImageBitmap>?>(null, id, f.part) {
        value = withContext(Dispatchers.IO) { runCatching { desk.core.attachment(id, f.part).let { p -> decode(p, 1000)?.let { p to it } } }.getOrNull() }
    }
    image?.let { (path, b) ->
        Image(b, "Aperçu de ${f.name}", Modifier.fillMaxWidth().heightIn(max = 320.dp).background(paper.field).clickable(onClickLabel = "Agrandir") { open(path) }, contentScale = ContentScale.Fit)
    }
}

// --- Vidéos et cartes ------------------------------------------------------------

@Composable
private fun PlayerCard(desk: Desk, p: Player) {
    var show by remember { mutableStateOf(desk.players == "auto") }
    Surface(Modifier.fillMaxWidth().padding(top = 14.dp).widthIn(max = 720.dp), RoundedCornerShape(14.dp), paper.card, paper.text, border = BorderStroke(1.dp, paper.line)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Glyph(if (p.video) R.drawable.ic_video else R.drawable.ic_map, tint = paper.link)
                Text(if (p.video) "Vidéo YouTube" else "Carte Google Maps", Modifier.weight(1f).padding(horizontal = 10.dp), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Press(R.drawable.ic_open, "Ouvrir dans l'application ou le navigateur") { desk.orders.tryEmit(Order.Link(p.link)) }
            }
            if (!show) Say(if (p.video) "Afficher la vidéo" else "Afficher la carte") { show = true } else if (!App.testing) PlayerView(desk, p)
        }
    }
}

/** Lecteur à part du message : JavaScript n'est permis qu'ici. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PlayerView(desk: Desk, p: Player) {
    var failed by remember { mutableStateOf(false) }
    // Un lien court ne dit pas quelle carte montrer : sa redirection est suivie d'abord.
    val embed by produceState<String?>(p.embed.ifEmpty { null }) {
        if (value == null) value = withContext(Dispatchers.IO) { runCatching { follow(p.link) { desk.core.mapEmbed(it) } }.getOrDefault("") }.also { if (it.isEmpty()) failed = true }
    }
    if (failed) return Text("Aperçu indisponible. Le bouton ci-dessus ouvre le lien.", color = paper.muted, fontSize = 13.sp)
    val url = embed ?: return CircularProgressIndicator(Modifier.padding(16.dp).size(22.dp), paper.wax, 2.5.dp)
    AndroidView({ ctx ->
        WebView(ctx).apply {
            layoutParams = FULL
            settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                mediaPlaybackRequiresUserGesture = true
            }
            webViewClient = object : PageClient({ failed = true }) {
                override fun shouldOverrideUrlLoading(v: WebView, q: WebResourceRequest): Boolean {
                    if (!q.isForMainFrame) return false
                    // Un clic qui quitterait le lecteur s'ouvre dehors.
                    if (q.hasGesture()) desk.orders.tryEmit(Order.Link(q.url.toString()))
                    return true
                }

                override fun onReceivedError(v: WebView, q: WebResourceRequest, e: WebResourceError) { if (q.isForMainFrame) failed = true }
            }
            // YouTube refuse un lecteur intégré sans référent.
            val src = url.replace("&", "&amp;").replace("\"", "&quot;")
            loadDataWithBaseURL(
                "https://localhost/",
                "<!DOCTYPE html><meta name=viewport content='width=device-width'><meta name=referrer content=strict-origin-when-cross-origin><style>html,body{margin:0;height:100%;overflow:hidden;background:#000}iframe{border:0;width:100%;height:100%;display:block}</style><iframe src=\"$src\" allow=\"encrypted-media; picture-in-picture\"></iframe>",
                "text/html", "utf-8", null,
            )
        }
    }, Modifier.fillMaxWidth().then(if (p.video) Modifier.aspectRatio(16f / 9) else Modifier.height(280.dp)).clip(RoundedCornerShape(10.dp)), onRelease = { it.destroy() })
}

/** Suit au plus cinq redirections, sans jamais charger la page. */
private fun follow(link: String, embed: (String) -> String): String {
    var url = link
    repeat(5) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 8000
            c.readTimeout = 8000
            url = URL(URL(url), c.getHeaderField("Location") ?: return "").toString()
        } finally {
            c.disconnect()
        }
        if (!url.startsWith("https://")) return ""
        embed(url).let { if (it.isNotEmpty()) return it }
    }
    return ""
}

// --- Réponse courte --------------------------------------------------------------

@Composable
private fun QuickReply(desk: Desk, r: Reading) {
    val text = desk.begun[r.id].orEmpty()
    Surface(Modifier.fillMaxWidth(), color = paper.bar, contentColor = paper.text) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).navigationBarsPadding().imePadding(), Arrangement.spacedBy(8.dp), Alignment.Bottom) {
            Surface(Modifier.weight(1f), RoundedCornerShape(22.dp), paper.list, border = BorderStroke(1.dp, paper.line)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(start = 16.dp, top = 10.dp, bottom = 10.dp)) {
                        if (text.isEmpty()) Text(r.replyHint, color = paper.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicTextField(text, { desk.begun[r.id] = it }, Modifier.fillMaxWidth(), maxLines = 6, textStyle = TextStyle(paper.text, 15.sp, lineHeight = 21.sp), cursorBrush = SolidColor(paper.wax), keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
                    }
                    Press(R.drawable.ic_edit, "Répondre en grand, avec mise en forme", tint = paper.muted) { desk.answer(r.id, Reply.SENDER) }
                }
            }
            if (text.isNotBlank()) Surface({ desk.quick(r.id, text.trim()) }, Modifier.size(46.dp), shape = androidx.compose.foundation.shape.CircleShape, color = paper.wax, contentColor = paper.onWax) {
                Box(contentAlignment = Alignment.Center) { androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_send), "Envoyer", Modifier.size(20.dp)) }
            }
        }
    }
}
