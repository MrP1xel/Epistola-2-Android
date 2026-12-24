package io.github.mrp1xel.epistola2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mrp1xel.epistola2.core.AccountInfo
import io.github.mrp1xel.epistola2.core.Failure
import io.github.mrp1xel.epistola2.core.Link
import io.github.mrp1xel.epistola2.core.NavItem
import io.github.mrp1xel.epistola2.core.Navigation
import io.github.mrp1xel.epistola2.core.NewAccountForm
import io.github.mrp1xel.epistola2.core.SignatureInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun Input(label: String, value: String, change: (String) -> Unit, modifier: Modifier = Modifier, type: KeyboardType = KeyboardType.Text, secret: Boolean = false, enabled: Boolean = true, content: ContentType? = null) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, change, modifier.fillMaxWidth().then(if (content != null) Modifier.semantics { contentType = content } else Modifier), enabled = enabled, label = { Text(label) }, singleLine = true,
        visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (secret) ({ Press(R.drawable.ic_eye, if (shown) "Cacher" else "Montrer", tint = if (shown) paper.link else paper.muted) { shown = !shown } }) else null,
        keyboardOptions = KeyboardOptions(if (type == KeyboardType.Text) KeyboardCapitalization.Words else KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = type, imeAction = ImeAction.Next),
    )
}

@Composable
fun AddAccountSheet(desk: Desk, wide: Boolean, back: () -> Unit) {
    var f by remember { mutableStateOf(NewAccountForm("", "", "", "", "", 993u, true, "", 465u, true)) }
    var servers by remember { mutableStateOf(false) }
    var edited by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val gmail = f.imap == "imap.gmail.com"
    LaunchedEffect(f.address) {
        if (edited) return@LaunchedEffect
        delay(250)
        val (imap, smtp) = desk.ask { it.guessServers(f.address) }
        f = f.copy(imap = imap, smtp = smtp)
    }
    Sheet("Ajouter un compte", wide, back) {
        if (desk.nav.accounts.isEmpty()) Row(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.seal), null, Modifier.size(72.dp))
            Column {
                Text("Bienvenue dans Epistola", style = Title)
                Text("Ajoute ta première boîte mail pour commencer.", color = paper.muted)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Input("Adresse mail", f.address, { f = f.copy(address = it.trim()) }, type = KeyboardType.Email, enabled = !busy, content = ContentType.EmailAddress)
            Input(if (gmail) "Mot de passe d'application" else "Mot de passe", f.password, { f = f.copy(password = it) }, type = KeyboardType.Password, secret = true, enabled = !busy, content = ContentType.Password)
            Input("Ton nom, vu par tes destinataires", f.name, { f = f.copy(name = it) }, enabled = !busy)
            if (gmail) Notice("Gmail refuse ton mot de passe habituel. Il faut un mot de passe d'application, que Google crée si la validation en deux étapes est active.", icon = R.drawable.ic_info) {
                Say("En créer un") { desk.orders.tryEmit(Order.Link("https://myaccount.google.com/apppasswords")) }
            }
            Say(if (servers) "Masquer les serveurs" else "Vérifier les serveurs") { servers = !servers }
            if (servers) {
                Input("Identifiant, s'il diffère de l'adresse", f.login, { f = f.copy(login = it.trim()) }, type = KeyboardType.Email, enabled = !busy)
                Server("Réception (IMAP)", f.imap, f.imapPort.toInt(), f.imapTls, 993, 143, !busy) { host, port, tls -> edited = true; f = f.copy(imap = host, imapPort = port.toUShort(), imapTls = tls) }
                Server("Envoi (SMTP)", f.smtp, f.smtpPort.toInt(), f.smtpTls, 465, 587, !busy) { host, port, tls -> edited = true; f = f.copy(smtp = host, smtpPort = port.toUShort(), smtpTls = tls) }
            }
            if (error.isNotEmpty()) Notice(error, icon = R.drawable.ic_warning)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Wax(if (busy) "Vérification…" else "Ajouter", enabled = !busy && '@' in f.address && f.password.isNotEmpty() && f.imap.isNotEmpty()) {
                    busy = true
                    error = ""
                    desk.run {
                        try {
                            val id = desk.ask { Mailbox.trust(); it.addAccount(f) }
                            desk.screens.remove(Screen.AddAccount)
                            if (desk.nav.accounts.isNotEmpty()) desk.choose(id) else desk.refresh()
                            desk.say("Compte ajouté, le courrier arrive")
                        } catch (e: Failure) {
                            error = e.reason()
                            servers = true
                        } finally {
                            busy = false
                        }
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.padding(start = 16.dp).size(22.dp), paper.wax, 2.5.dp)
            }
            Text("Le mot de passe est chiffré par le téléphone et n'en sort que vers ton serveur de mail.", color = paper.muted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Server(title: String, host: String, port: Int, tls: Boolean, secure: Int, start: Int, enabled: Boolean, change: (String, Int, Boolean) -> Unit) = Column {
    Text(title, color = paper.muted, fontSize = 13.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Input("Serveur", host, { change(it.trim(), port, tls) }, Modifier.weight(1f), KeyboardType.Uri, enabled = enabled)
        Input("Port", if (port == 0) "" else "$port", { t -> change(host, t.filter(Char::isDigit).take(5).toIntOrNull()?.coerceAtMost(65535) ?: 0, tls) }, Modifier.width(96.dp), KeyboardType.Number, enabled = enabled)
    }
    Choices(listOf("tls" to "TLS dès la connexion (port $secure)", "start" to "STARTTLS (port $start)"), if (tls) "tls" else "start") { if (enabled) change(host, if (it == "tls") secure else start, it == "tls") }
}

/** Paramètres d'un compte ; `id` à 0 pour « Toutes », qui n'a que des favoris. */
@Composable
fun AccountSheet(desk: Desk, id: Long, wide: Boolean, back: () -> Unit) {
    val a = desk.nav.accounts.find { it.id == id }
    var remove by remember { mutableStateOf(false) }
    Sheet(a?.address ?: "Toutes les boîtes", wide, back) {
        if (a != null) Identity(desk, a)
        Favourites(desk, id)
        if (a != null) Group { Line("Retirer ce compte…", icon = R.drawable.ic_trash, color = paper.link, run = { remove = true }) }
    }
    if (remove && a != null) Confirm("Retirer ${a.address} ?", "Ses messages et son mot de passe sont effacés de cet appareil. Rien n'est supprimé sur le serveur.", "Retirer", { remove = false }) { remove = false; desk.forget(id) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Identity(desk: Desk, a: AccountInfo) {
    val context = LocalContext.current
    val links by Mailbox.links.collectAsState()
    var label by remember { mutableStateOf(a.label) }
    var name by remember { mutableStateOf(a.displayName) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val refused = links[a.id]?.first == Link.AUTH_ERROR
    var renew by remember { mutableStateOf(refused) }
    LaunchedEffect(label, name) {
        if (label.trim() == a.label && name.trim() == a.displayName || label.isBlank()) return@LaunchedEffect
        delay(500)
        desk.customize(a.copy(label = label.trim(), displayName = name.trim()))
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) desk.run {
            val file = withContext(Dispatchers.IO) { bring(context, uri)?.let { Pictures.face(it, desk.core.pictures()) } }
            if (file == null) desk.say("Cette image n'a pas pu être lue") else desk.customize(a.copy(avatar = "file:$file"))
        }
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), Arrangement.Center) { AccountFace(a, 84.dp) }
    Column(Modifier.padding(bottom = 20.dp), Arrangement.spacedBy(10.dp)) {
        Input("Nom du compte", label, { label = it })
        Input("Ton nom, vu par tes destinataires", name, { name = it })
    }
    Group("Couleur") {
        FlowRow(Modifier.padding(8.dp)) {
            COLORS.forEach { c -> Pick("Couleur", a.color.equals(c, true), { desk.customize(a.copy(color = c)) }) { Disc(34.dp, hue(c)) {} } }
        }
    }
    Group("Image") {
        FlowRow(Modifier.padding(8.dp)) {
            Pick("Initiale", a.avatar.isEmpty(), { desk.customize(a.copy(avatar = "")) }) { AccountFace(a.copy(avatar = ""), 38.dp) }
            ICONS.forEach { (k, n, _) -> Pick(n, a.avatar == "icon:$k", { desk.customize(a.copy(avatar = "icon:$k")) }) { AccountFace(a.copy(avatar = "icon:$k"), 38.dp) } }
            IMAGES.forEach { (k, n, _) -> Pick(n, a.avatar == "image:$k", { desk.customize(a.copy(avatar = "image:$k")) }) { AccountFace(a.copy(avatar = "image:$k"), 38.dp) } }
        }
        Line("Choisir une photo…", icon = R.drawable.ic_image, run = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
    }
    SignatureChoice(desk, "signature:${a.id}", "Signature de ce compte", global = true)
    Group("Connexion") {
        Line("Serveur", a.host, R.drawable.ic_sync)
        Line("Changer le mot de passe", if (refused) "Le serveur refuse celui qui est enregistré" else "", R.drawable.ic_lock, run = { renew = !renew })
        if (renew) Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp), Arrangement.spacedBy(8.dp)) {
            Input(if (a.isGmail) "Mot de passe d'application" else "Nouveau mot de passe", password, { password = it }, type = KeyboardType.Password, secret = true, enabled = !busy)
            Wax(if (busy) "Vérification…" else "Enregistrer", enabled = !busy && password.isNotEmpty()) {
                busy = true
                desk.run {
                    try {
                        desk.ask { Mailbox.trust(); it.changePassword(a.id, password) }
                        password = ""
                        renew = false
                        desk.say("Mot de passe enregistré")
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }
}

@Composable
private fun Pick(name: String, on: Boolean, run: () -> Unit, content: @Composable () -> Unit) =
    Box(Modifier.size(52.dp).clip(CircleShape).clickable(onClick = run).semantics { contentDescription = name }.border(2.5.dp, if (on) paper.wax else Color.Transparent, CircleShape), Alignment.Center) { content() }

@Composable
private fun Favourites(desk: Desk, id: Long) {
    val nav by produceState<Navigation?>(null, desk.tick) { value = desk.ask { it.navigation(id) } }
    var shared by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { shared = desk.ask { it.setting("favourites_by_account", "0") } != "1" }
    val n = nav ?: return
    val on = n.favourites.map { it.key }
    val all = (n.favourites + n.others + n.smart + n.labels).sortedBy { ORDER.indexOf(it.key).let { i -> if (i < 0) ORDER.size else i } }

    @Composable
    fun rows(items: List<NavItem>) = items.forEach { v ->
        Toggle(v.title, on = v.key in on, icon = viewIcon(v.key)) { add -> desk.run { desk.ask { it.setFavourites(id, if (add) on + v.key else on - v.key) }; desk.refresh() } }
    }
    if (desk.nav.accounts.size > 1) Group("Favoris") {
        Toggle("Mêmes favoris pour tous les comptes", "La colonne garde la même forme quand tu changes de compte", shared) { shared = it; desk.set("favourites_by_account", if (it) "0" else "1") }
    }
    Group(if (desk.nav.accounts.size > 1) "" else "Favoris", "Ceux que tu décoches restent dans « Autres dossiers », en bas de la colonne.") { rows(all.filter { it.key in FOLDERS }) }
    Group("Boîtes intelligentes") { rows(all.filter { it.key in ORDER && it.key !in FOLDERS && it.key != "inbox" }) }
    val labels = all.filter { it.key.startsWith("label:") }
    if (labels.isNotEmpty()) Group("Étiquettes") { rows(labels) }
}

private val FOLDERS = listOf("vip", "flagged", "sent", "drafts", "trash", "archive", "spam", "reminders", "all")
private val ORDER = listOf("inbox") + FOLDERS + listOf("today", "unread", "parcels", "invoices", "to-keep")

/** Signature d'un compte, ou de tous. */
@Composable
fun SignatureChoice(desk: Desk, key: String, title: String, global: Boolean) {
    val all by produceState(emptyList<SignatureInfo>(), desk.tick) { value = desk.ask { it.signatures() } }
    val chosen by produceState("", desk.tick) { value = desk.ask { it.setting(key, "") } }
    val options = listOfNotNull(("" to "Comme la globale").takeIf { global }, "none" to "Aucune") + all.map { it.id.toString() to it.name }
    Group(title) { Choices(options, options.find { it.first == chosen }?.first ?: options[0].first) { desk.set(key, it) } }
}
