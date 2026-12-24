package io.github.mrp1xel.epistola2

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mrp1xel.epistola2.core.Core
import io.github.mrp1xel.epistola2.core.FolderChange
import io.github.mrp1xel.epistola2.core.SignatureInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PAGES = listOf(
    Triple("look", "Affichage", R.drawable.ic_palette), Triple("alerts", "Notifications et relève", R.drawable.ic_bell), Triple("writing", "Écriture et signatures", R.drawable.ic_signature),
    Triple("privacy", "Vie privée", R.drawable.ic_lock), Triple("sorting", "Classement", R.drawable.ic_filters), Triple("sync", "Synchronisation", R.drawable.ic_sync),
)

/** Valeur d'un réglage, relue après chaque changement. */
@Composable
private fun <T> read(desk: Desk, start: T, block: (Core) -> T): T {
    val v by produceState(start, desk.tick) { value = runCatching { desk.ask(block) }.getOrDefault(value) }
    return v
}

@Composable
private fun Setting(desk: Desk, title: String, key: String, default: String, options: List<Pair<String, String>>, about: String = "", then: () -> Unit = {}) {
    var chosen by remember { mutableStateOf<String?>(null) }
    val saved = read(desk, default) { it.setting(key, default) }
    Group(title, about) { Choices(options, chosen ?: saved) { chosen = it; desk.set(key, it); then() } }
}

@Composable
fun SettingsSheet(desk: Desk, page: String, wide: Boolean, back: () -> Unit) {
    val context = LocalContext.current
    Sheet(PAGES.find { it.first == page }?.second ?: "Réglages", wide, back) {
        when (page) {
            "look" -> {
                Setting(desk, "Thème", "theme", "system", listOf("system" to "Comme le téléphone", "light" to "Clair", "dark" to "Sombre"))
                Setting(desk, "Liste des messages", "density", "comfortable", listOf("comfortable" to "Confortable", "compact" to "Compacte"))
            }
            "alerts" -> {
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { desk.refresh() }
                val allowed = read(desk, true) { Notices.allowed(context) }
                if (!allowed && Build.VERSION.SDK_INT >= 33) Notice("Android bloque les notifications d'Epistola.", Modifier.padding(bottom = 16.dp), R.drawable.ic_bell) {
                    Say("Réglages du téléphone") { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                    Say("Autoriser") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
                Setting(desk, "Annoncer les nouveaux mails", "notify", "all", listOf("all" to "Tous", "primary" to "Principale et VIP seulement", "none" to "Aucun"))
                Setting(
                    desk, "En arrière-plan", "background", "auto",
                    listOf("auto" to "Toutes les 15 minutes environ", "now" to "Immédiatement", "off" to "Seulement quand Epistola est ouvert"),
                    "« Immédiatement » garde une connexion ouverte : Android affiche alors une notification permanente, et la batterie s'use un peu plus.",
                ) { desk.run { kotlinx.coroutines.delay(300); desk.ask { Background.watch(context); Background.plan(context) } } }
            }
            "writing" -> {
                Setting(desk, "Délai pour annuler un envoi", "undo_send", "5", listOf("0" to "Aucun", "5" to "5 secondes", "10" to "10 secondes", "30" to "30 secondes"))
                SignatureList(desk)
                SignatureChoice(desk, "signature", "Signature globale", global = false)
            }
            "privacy" -> {
                Setting(desk, "Vidéos YouTube et cartes", "players", "auto", listOf("auto" to "Affichées sous le message", "ask" to "Sur demande", "never" to "Jamais"), "Les afficher contacte YouTube ou Google.")
                Setting(desk, "Logos des expéditeurs", "logos", "on", listOf("on" to "Affichés", "off" to "Initiales seulement"), "Les chercher contacte le site de l'expéditeur.")
                val senders = read(desk, emptyList()) { it.imageSenders() }
                Group("Images distantes", "Bloquées d'office. Celles de ces expéditeurs s'affichent toujours.") {
                    if (senders.isEmpty()) Line("Aucun expéditeur")
                    senders.forEach { s -> Line(s) { Press(R.drawable.ic_trash, "Bloquer de nouveau", tint = paper.muted) { desk.run { desk.ask { it.setImagesFor(s, false) }; desk.refresh() } } } }
                }
            }
            "sorting" -> {
                val rules = read(desk, emptyList()) { it.rules() }
                Group("Règles apprises", "Ajoutées quand tu actives « S'en souvenir » en changeant la catégorie d'un mail.") {
                    if (rules.isEmpty()) Line("Aucune règle")
                    rules.forEach { r -> Line(r.pattern, r.detail) { Press(R.drawable.ic_trash, "Oublier", tint = paper.muted) { desk.run { desk.ask { it.forgetRule(r.pattern) }; desk.refresh() } } } }
                }
            }
            "sync" -> {
                val refused = read(desk, emptyList()) { it.refused() }
                if (refused.isNotEmpty()) Group("Actions refusées par le serveur") {
                    refused.forEach { r ->
                        Line(r.title, r.reason)
                        Row(Modifier.fillMaxWidth().padding(end = 8.dp), Arrangement.End) {
                            Say("Abandonner") { desk.run { desk.ask { it.settleRefused(r.id, false) }; desk.refresh() } }
                            if (r.canRetry) Say("Réessayer") { desk.run { desk.ask { it.settleRefused(r.id, true) }; desk.refresh() } }
                        }
                    }
                }
                val folders = read(desk, emptyList()) { it.folderStates() }
                folders.groupBy { it.account }.forEach { (account, list) -> Group(account) { list.forEach { Line(it.name, it.state) } } }
                if (folders.isEmpty()) Group { Line("Rien à montrer pour l'instant") }
            }
            else -> {
                Group("Comptes") {
                    desk.nav.accounts.forEach { a ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.padding(start = 16.dp)) { AccountFace(a, 34.dp) }
                            Line(a.label, a.address, run = { desk.screens += Screen.Account(a.id) }) { Glyph(R.drawable.ic_right_small, tint = paper.muted) }
                        }
                    }
                    Line("Ajouter un compte", icon = R.drawable.ic_add, run = { desk.screens += Screen.AddAccount })
                }
                Group { PAGES.forEach { (key, title, icon) -> Line(title, icon = icon, run = { desk.screens += Screen.Settings(key) }) { Glyph(R.drawable.ic_right_small, tint = paper.muted) } } }
                Group {
                    Line("Aide", icon = R.drawable.ic_help, run = { desk.screens += Screen.Help() })
                    Line("À propos", icon = R.drawable.ic_info, run = { desk.screens += Screen.About })
                }
            }
        }
    }
}

@Composable
private fun SignatureList(desk: Desk) {
    val all = read(desk, emptyList()) { it.signatures() }
    var editing by remember { mutableStateOf<SignatureInfo?>(null) }
    Group("Mes signatures", "Ajoutées sous ton texte. Tu peux en changer dans chaque message.") {
        all.forEach { s -> Line(s.name, s.body.lines().take(2).joinToString(" · ").replace("**", ""), run = { editing = s }) { Press(R.drawable.ic_trash, "Supprimer", tint = paper.muted) { desk.run { desk.ask { it.deleteSignature(s.id) }; desk.refresh() } } } }
        Line("Nouvelle signature", icon = R.drawable.ic_add, run = { editing = SignatureInfo(0, "", "") })
    }
    editing?.let { s ->
        var name by remember(s) { mutableStateOf(s.name) }
        var body by remember(s) { mutableStateOf(s.body) }
        Panel(if (s.id == 0L) "Nouvelle signature" else "Signature", { editing = null }) {
            Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
                Input("Nom", name, { name = it })
                OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), label = { Text("Texte") }, minLines = 5, maxLines = 10)
                Wax("Enregistrer", Modifier.align(Alignment.End), enabled = name.isNotBlank() && body.isNotBlank()) { editing = null; desk.run { desk.ask { it.saveSignature(SignatureInfo(s.id, name.trim(), body)) }; desk.refresh() } }
            }
        }
    }
}

// --- Envois programmés et dossiers ------------------------------------------------

@Composable
fun ScheduledSheet(desk: Desk, wide: Boolean, back: () -> Unit) = Sheet("Envois programmés", wide, back) {
    val all = read(desk, emptyList()) { it.scheduled() }
    if (all.isEmpty()) Text("Aucun message en attente.", color = paper.muted)
    all.forEach { m ->
        Group {
            Line(m.subject, m.detail, R.drawable.ic_clock)
            Row(Modifier.fillMaxWidth().padding(end = 8.dp), Arrangement.End) {
                Say("Annuler") { desk.run { desk.ask { it.takeBack(m.id) }; desk.refresh(); desk.say("Envoi annulé, le message est dans Brouillons") } }
                Say("Modifier") { back(); desk.write { it.takeBack(m.id) } }
                Say("Envoyer") { desk.run { desk.ask { it.sendNow(m.id) }; desk.refresh() } }
            }
        }
    }
}

@Composable
fun FoldersSheet(desk: Desk, account: Long, wide: Boolean, back: () -> Unit) {
    val labels = read(desk, emptyList()) { it.labels(account) }
    var create by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<String?>(null) }
    var delete by remember { mutableStateOf<String?>(null) }
    fun change(c: FolderChange) = desk.run { val said = desk.ask { it.changeFolder(account, c) }; desk.refresh(); desk.say(said) }
    Sheet("Dossiers et étiquettes", wide, back, end = { Press(R.drawable.ic_new_folder, "Nouveau dossier") { create = true } }) {
        Text("Renommer ou supprimer agit aussi sur le serveur. Masquer ne change que cette colonne.", Modifier.padding(bottom = 12.dp), color = paper.muted, fontSize = 13.sp)
        if (labels.isNotEmpty()) Group {
            labels.forEachIndexed { i, l ->
                Line(l.name, if (l.hidden) "Masqué" else "", R.drawable.ic_bookmark, if (l.hidden) paper.muted else paper.text) {
                    Row {
                        Press(R.drawable.ic_up, "Monter", Modifier.size(38.dp), enabled = i > 0) { change(FolderChange.Move(l.name, true)) }
                        Press(R.drawable.ic_down, "Descendre", Modifier.size(38.dp), enabled = i < labels.lastIndex) { change(FolderChange.Move(l.name, false)) }
                        Box {
                            var open by remember { mutableStateOf(false) }
                            Press(R.drawable.ic_more, "Actions sur ${l.name}", Modifier.size(38.dp)) { open = true }
                            androidx.compose.material3.DropdownMenu(open, { open = false }) {
                                @Composable
                                fun entry(icon: Int, title: String, run: () -> Unit) = androidx.compose.material3.DropdownMenuItem({ Text(title) }, { open = false; run() }, leadingIcon = { Glyph(icon) })
                                entry(R.drawable.ic_eye, if (l.hidden) "Afficher dans la colonne" else "Masquer dans la colonne") { change(FolderChange.Hide(l.name, !l.hidden)) }
                                if (!l.fixed) {
                                    entry(R.drawable.ic_edit, "Renommer") { rename = l.name }
                                    entry(R.drawable.ic_trash, "Supprimer") { delete = l.name }
                                }
                            }
                        }
                    }
                }
            }
        } else Text("Aucun dossier pour l'instant.", color = paper.muted)
    }
    if (create) {
        var where by remember { mutableStateOf(desk.nav.accounts.find { it.id == account } ?: desk.nav.accounts.firstOrNull()) }
        var name by remember { mutableStateOf("") }
        Panel("Nouveau dossier", { create = false }) {
            Column(Modifier.padding(18.dp), Arrangement.spacedBy(10.dp)) {
                Input("Nom", name, { name = it })
                if (desk.nav.accounts.size > 1) Choices(desk.nav.accounts.map { it.id.toString() to it.address }, where?.id.toString()) { k -> where = desk.nav.accounts.find { it.id.toString() == k } }
                Wax("Créer", Modifier.align(Alignment.End), enabled = name.isNotBlank() && where != null) { create = false; change(FolderChange.Create(where!!.id, name.trim(), true)) }
            }
        }
    }
    rename?.let { old -> AskText("Renommer « $old »", "Nouveau nom", old, "Renommer", { rename = null }) { rename = null; change(FolderChange.Rename(old, it)) } }
    delete?.let { n -> Confirm("Supprimer « $n » ?", "Le dossier est aussi supprimé sur le serveur. Ses messages vont dans la Corbeille. Chez Gmail, ils perdent seulement l'étiquette.", "Supprimer", { delete = null }) { delete = null; change(FolderChange.Delete(n)) } }
}

// --- Aide et À propos --------------------------------------------------------------

private const val REPO = "https://github.com/MrP1xel/Epistola-2-Android"
private const val TWITTER = "https://twitter.com/mr_p1xel"

/** Les chapitres de `docs/aide.md` : titre et texte. */
fun chapters(source: String): List<Pair<String, String>> = source.split(Regex("(?m)^## ")).drop(1).map { it.substringBefore('\n').trim() to it.substringAfter('\n', "") }

@Composable
private fun asset(name: String): String {
    val context = LocalContext.current
    val text by produceState("") { value = withContext(Dispatchers.IO) { context.assets.open(name).use { it.readBytes().decodeToString() } } }
    return text
}

@Composable
fun HelpSheet(desk: Desk, chapter: Int, wide: Boolean, back: () -> Unit) {
    val all = chapters(asset("aide.md"))
    val here = all.getOrNull(chapter)
    var find by remember { mutableStateOf("") }
    Sheet(here?.first ?: "Aide", wide, back, scroll = false) {
        if (here != null) return@Sheet Markdown(desk, here.second)
        OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth().padding(16.dp), placeholder = { Text("Chercher dans l'aide") }, singleLine = true, leadingIcon = { Glyph(R.drawable.ic_search) })
        LazyColumn(Modifier.fillMaxSize()) {
            items(all.withIndex().filter { (_, c) -> find.isBlank() || c.first.contains(find.trim(), true) || c.second.contains(find.trim(), true) }) { (i, c) ->
                val said = Regex("(?m)^### (.+)$").findAll(c.second).map { it.groupValues[1] }.joinToString(" · ")
                Line(c.first, said, run = { desk.screens += Screen.Help(i) }) { Glyph(R.drawable.ic_right_small, tint = paper.muted) }
            }
        }
    }
}

@Composable
private fun Markdown(desk: Desk, source: String) {
    val p = paper
    val html by produceState("", source) { value = desk.ask { it.markdown(source) } }
    if (App.testing) return Text(source, Modifier.padding(16.dp))
    var gone by remember { mutableStateOf(false) }
    if (gone) return Text(source, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
    if (html.isNotEmpty()) AndroidView({ ctx ->
        WebView(ctx).apply {
            layoutParams = FULL
            settings.javaScriptEnabled = false
            setBackgroundColor(p.list.toArgb())
            webViewClient = object : PageClient({ gone = true }) {
                override fun shouldOverrideUrlLoading(v: WebView, q: WebResourceRequest): Boolean {
                    if (q.url.scheme == "https") desk.orders.tryEmit(Order.Link(q.url.toString()))
                    return true
                }
            }
            fun css(c: androidx.compose.ui.graphics.Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)
            loadDataWithBaseURL(
                "file:///android_asset/",
                "<!DOCTYPE html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width'><style>body{margin:0;padding:6px 18px 32px;font:16px/1.55 sans-serif;color:${css(p.text)};background:${css(p.list)}}" +
                    "h2,h3{font-family:serif;margin:1.4em 0 .4em}h3{color:${css(p.link)}}img{display:block;max-width:100%;max-height:78vh;margin:14px auto;border:1px solid ${css(p.line)};border-radius:14px}a{color:${css(p.link)}}" +
                    "code{background:${css(p.card)};padding:1px 5px;border-radius:5px}table{border-collapse:collapse}td,th{border:1px solid ${css(p.line)};padding:6px 10px;text-align:left}li{margin:.3em 0}</style></head><body>$html</body></html>",
                "text/html", "utf-8", null,
            )
        }
    }, Modifier.fillMaxSize(), onRelease = { it.destroy() })
}

@Composable
fun AboutSheet(desk: Desk, wide: Boolean, back: () -> Unit) {
    var changes by remember { mutableStateOf(false) }
    val log = asset("CHANGELOG.md")
    if (changes) return Sheet("Nouveautés", wide, { changes = false }, scroll = false) { Markdown(desk, log.substringAfter('\n')) }
    Sheet("À propos", wide, back) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.seal), "Sceau de cire d'Epistola", Modifier.size(128.dp))
            Text("Epistola 2.0", Modifier.padding(top = 12.dp), style = Title.copy(fontSize = 28.sp))
            Text("Version ${BuildConfig.VERSION_NAME}", color = paper.muted)
            Text("Un client mail pour Android, dont le cœur est écrit en Rust en partant de zéro. Il partage ce cœur avec la version Linux.", Modifier.padding(horizontal = 12.dp, vertical = 16.dp), textAlign = TextAlign.Center)
        }
        Group {
            Line("Code source", "github.com/MrP1xel/Epistola-2-Android", R.drawable.ic_github, run = { desk.orders.tryEmit(Order.Link(REPO)) })
            Line("Twitter", "@mr_p1xel", R.drawable.ic_twitter, run = { desk.orders.tryEmit(Order.Link(TWITTER)) })
            Line("Nouveautés", "Ce qui change à chaque version", R.drawable.ic_list, run = { changes = true })
            Line("Signaler un problème", "Page publique : n'y mets rien de privé", R.drawable.ic_warning, run = { desk.orders.tryEmit(Order.Link("$REPO/issues")) })
        }
        Text("Logiciel libre, licence GPL-3.0 ou ultérieure. Icônes : Epistola et Material Design Icons (Apache 2.0).", Modifier.padding(4.dp), color = paper.muted, fontSize = 13.sp)
    }
}
