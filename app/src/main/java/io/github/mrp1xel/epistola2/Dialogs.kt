package io.github.mrp1xel.epistola2

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.mrp1xel.epistola2.core.Choice
import io.github.mrp1xel.epistola2.core.FolderChoice
import io.github.mrp1xel.epistola2.core.LabelState
import io.github.mrp1xel.epistola2.core.Moment
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Confirm(title: String, text: String, action: String, close: () -> Unit, run: () -> Unit) =
    AlertDialog(close, { Say(action, run = run) }, dismissButton = { Say("Annuler", run = close) }, title = { Text(title) }, text = { Text(text) })

@Composable
fun AskText(title: String, label: String, start: String, action: String, close: () -> Unit, run: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    val go = { if (text.isNotBlank()) run(text.trim()) }
    AlertDialog(
        close, { Say(action, enabled = text.isNotBlank(), run = go) }, dismissButton = { Say("Annuler", run = close) }, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { go() })) },
    )
}

/** Fenêtre posée sur l'écran : plein écran sur téléphone, au centre sur tablette. */
@Composable
fun Panel(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.systemBarsPadding().imePadding().padding(12.dp).widthIn(max = 640.dp).fillMaxWidth().heightIn(max = 760.dp), RoundedCornerShape(18.dp), paper.list, paper.text) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = Title.copy(fontSize = 19.sp))
                Press(R.drawable.ic_close, "Fermer", run = close)
            }
            content()
        }
    }
}

@Composable
fun Asked(desk: Desk) {
    val a = desk.ask ?: return
    val close = { desk.ask = null }
    fun act(what: String) { close(); desk.act(a.ids, what) }
    when (a) {
        is Ask.Delete -> Confirm(if (a.ids.size > 1) "Supprimer ${a.ids.size} messages ?" else "Supprimer ce message ?", "Ils seront effacés du serveur, sans retour possible.".let { if (a.ids.size > 1) it else "Il sera effacé du serveur, sans retour possible." }, "Supprimer", close) { act("delete") }
        is Ask.Move -> {
            val folders by produceState<List<FolderChoice>?>(null) { value = runCatching { desk.ask { it.moveTargets(a.account) } }.getOrDefault(emptyList()) }
            Finder("Déplacer vers", folders?.map { it.id.toString() to it.name }, "Aucun dossier", close) { act("folder:$it") }
        }
        is Ask.Tag -> {
            val labels by produceState<List<LabelState>?>(null) { value = runCatching { desk.ask { it.labels(0) } }.getOrDefault(emptyList()) }
            Finder("Étiqueter", labels?.map { it.name to it.name }, "Écris un nom pour créer une étiquette", close, create = true) { act("label:$it") }
        }
        is Ask.Snooze -> Times(desk, "Rappeler plus tard", sending = false, close) { close(); desk.snooze(a.ids, it) }
        is Ask.Classify -> {
            var always by remember { mutableStateOf(false) }
            val choices by produceState(emptyList<Choice>()) { value = desk.ask { it.categories() } }
            Panel("Ranger dans", close) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
                    if (a.from.isNotEmpty()) Row(Modifier.fillMaxWidth().clickable { always = !always }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(always, { always = it })
                        Column { Text("S'en souvenir"); Text("Pour tous les mails de ${a.from}", color = paper.muted, fontSize = 13.sp) }
                    }
                    HorizontalDivider(color = paper.soft)
                    choices.forEach { c -> Line(c.title, run = { close(); desk.classify(a.ids, c.key, always) }) }
                }
            }
        }
        is Ask.Unsubscribe -> {
            val r = a.reading
            val how = when (r.unsubscribe) {
                "one-click" -> "Epistola va envoyer la demande au site de l'expéditeur."
                "mail" -> "Epistola va envoyer un mail de désinscription à ${r.unsubscribeTarget}."
                else -> "La page de désinscription va s'ouvrir dans ton navigateur."
            }
            Confirm("Se désinscrire de ${r.from} ?", how, if (r.unsubscribe == "page") "Ouvrir la page" else "Se désinscrire", close) {
                close()
                desk.run {
                    when (r.unsubscribe) {
                        "one-click" -> {
                            val refused = withContext(Dispatchers.IO) { Leave.ask(r.unsubscribeTarget) }
                            if (refused != null) return@run desk.say("Désinscription refusée par le site ($refused)", seconds = 6)
                            desk.ask { it.unsubscribed(r.id, false) }
                            desk.say("Désinscription demandée")
                        }
                        "mail" -> { desk.ask { it.unsubscribed(r.id, true) }; desk.say("Désinscription demandée par mail") }
                        else -> { desk.ask { it.unsubscribed(r.id, false) }; desk.orders.emit(Order.Link(r.unsubscribeTarget)) }
                    }
                    desk.refresh()
                }
            }
        }
    }
}

/** Liste où taper quelques lettres pour trouver. */
@Composable
private fun Finder(title: String, all: List<Pair<String, String>>?, none: String, close: () -> Unit, create: Boolean = false, choose: (String) -> Unit) = Panel(title, close) {
    var text by remember { mutableStateOf("") }
    val found = all.orEmpty().filter { it.second.contains(text.trim(), ignoreCase = true) }
    val fresh = create && text.isNotBlank() && all.orEmpty().none { it.second.equals(text.trim(), ignoreCase = true) }
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), placeholder = { Text(if (create) "Chercher ou créer" else "Chercher") }, singleLine = true, leadingIcon = { Glyph(R.drawable.ic_search) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (fresh) choose(text.trim()) else found.singleOrNull()?.let { choose(it.first) } }),
    )
    if (all == null) return@Panel CircularProgressIndicator(Modifier.padding(24.dp).size(24.dp), paper.wax)
    LazyColumn(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        if (fresh) item { Line("Créer « ${text.trim()} »", icon = R.drawable.ic_add, run = { choose(text.trim()) }) }
        if (found.isEmpty() && !fresh) item { Text(none, Modifier.padding(20.dp), color = paper.muted) }
        items(found, { it.first }) { (key, name) -> Line(name, icon = if (create) R.drawable.ic_bookmark else R.drawable.ic_folder, run = { choose(key) }) }
    }
}

/** Quelques échéances toutes prêtes, ou une date et une heure précises. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Times(desk: Desk, title: String, sending: Boolean, close: () -> Unit, choose: (Long) -> Unit) {
    val quick by produceState(emptyList<Moment>()) { value = desk.ask { it.moments(sending) } }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    var picking by remember { mutableStateOf(false) }
    var past by remember { mutableStateOf(false) }
    val date = day
    when {
        date != null -> {
            val time = rememberTimePickerState(8, 0, true)
            AlertDialog(
                { day = null },
                {
                    Say(if (sending) "Programmer" else "Rappeler") {
                        val at = date.atTime(LocalTime.of(time.hour, time.minute)).atZone(ZoneId.systemDefault()).toEpochSecond()
                        if (at > System.currentTimeMillis() / 1000) choose(at) else past = true
                    }
                },
                dismissButton = { Say("Retour") { day = null; picking = true } }, title = { Text(date.format(DateTimeFormatter.ofPattern("EEEE d MMMM"))) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                        TimePicker(time)
                        if (past) Text("Choisis une heure à venir", color = paper.link)
                    }
                },
            )
        }
        picking -> {
            val today = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val state = rememberDatePickerState(today, selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today })
            DatePickerDialog({ picking = false }, { Say("Choisir l'heure", enabled = state.selectedDateMillis != null) { day = Instant.ofEpochMilli(state.selectedDateMillis!!).atZone(ZoneOffset.UTC).toLocalDate(); picking = false } }, dismissButton = { Say("Retour") { picking = false } }) { DatePicker(state) }
        }
        else -> Panel(title, close) {
            Column(Modifier.padding(bottom = 12.dp)) {
                quick.forEach { m -> Line(m.title, icon = R.drawable.ic_clock, run = { choose(m.at) }) }
                Line("Date et heure…", icon = R.drawable.ic_today, run = { picking = true })
                if (sending) Text("Le message part à cette heure si le téléphone a du réseau. Android peut le retarder de quelques minutes.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = paper.muted, fontSize = 13.sp)
            }
        }
    }
}

private val PERIODS = listOf("À tout moment" to "", "7 derniers jours" to "newer:7d", "30 derniers jours" to "newer:30d", "3 derniers mois" to "newer:3m", "12 derniers mois" to "newer:1y", "Plus ancien qu'un an" to "older:1y")

/** Recherche guidée : le formulaire écrit la requête. */
@Composable
fun SearchForm(close: () -> Unit, search: (String) -> Unit) = Panel("Filtres de recherche", close) {
    val texts = remember { listOf("from", "to", "subject", "").map { it to mutableStateOf("") } }
    val checks = remember { listOf("has:attachment" to "Avec pièce jointe", "is:unread" to "Non lus", "is:flagged" to "Signalés").map { Triple(it.first, it.second, mutableStateOf(false)) } }
    var period by remember { mutableStateOf(PERIODS[0]) }
    var open by remember { mutableStateOf(false) }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp)) {
        texts.zip(listOf("Expéditeur", "Destinataire", "Objet", "Mots")).forEach { (t, label) ->
            OutlinedTextField(t.second.value, { t.second.value = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
        }
        Box {
            Line("Période", period.first, R.drawable.ic_today, run = { open = true }) { Glyph(R.drawable.ic_down, tint = paper.muted) }
            DropdownMenu(open, { open = false }) { PERIODS.forEach { p -> DropdownMenuItem({ Text(p.first) }, { period = p; open = false }) } }
        }
        checks.forEach { (_, title, on) ->
            Row(Modifier.fillMaxWidth().clickable { on.value = !on.value }, verticalAlignment = Alignment.CenterVertically) { Checkbox(on.value, { on.value = it }); Text(title) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(14.dp), Arrangement.End) {
        Wax("Rechercher", icon = R.drawable.ic_search) {
            val parts = texts.mapNotNull { (key, v) -> v.value.replace('"', ' ').trim().ifEmpty { null }?.let { if (key.isEmpty()) it else "$key:\"$it\"" } }
            search((parts + checks.filter { it.third.value }.map { it.first } + listOf(period.second)).filter { it.isNotEmpty() }.joinToString(" "))
        }
    }
}

/** Image en grand, à pincer pour zoomer. */
@Composable
fun Picture(path: String, name: String, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    val image by produceState<ImageBitmap?>(null, path) { value = withContext(Dispatchers.IO) { decode(path, 2400) } }
    var zoom by remember { mutableFloatStateOf(1f) }
    var move by remember { mutableStateOf(Offset.Zero) }
    val state = rememberTransformableState { z, pan, _ ->
        zoom = (zoom * z).coerceIn(1f, 6f)
        move = if (zoom == 1f) Offset.Zero else move + pan
    }
    Box(Modifier.fillMaxSize().background(Color(0xF2140F0B)).transformable(state).clickable(interactionSource = null, indication = null) { if (zoom == 1f) close() else { zoom = 1f; move = Offset.Zero } }, Alignment.Center) {
        image?.let { androidx.compose.foundation.Image(it, name, Modifier.fillMaxSize().graphicsLayer(zoom, zoom, translationX = move.x, translationY = move.y), contentScale = ContentScale.Fit) } ?: CircularProgressIndicator(color = Color.White)
        Row(Modifier.align(Alignment.TopCenter).systemBarsPadding().fillMaxWidth().padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Press(R.drawable.ic_close, "Fermer", tint = Color.White, run = close)
        }
    }
}

/** Écran posé au-dessus du courrier. */
@Composable
fun Sheet(title: String, wide: Boolean, back: () -> Unit, scroll: Boolean = true, end: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) =
    Box(Modifier.fillMaxSize().background(if (wide) Color(0x66140F0B) else paper.list).clickable(interactionSource = null, indication = null) { if (wide) back() }, Alignment.Center) {
        Surface(
            (if (wide) Modifier.systemBarsPadding().padding(24.dp).widthIn(max = 720.dp).fillMaxHeight() else Modifier.fillMaxSize()).clickable(interactionSource = null, indication = null) {},
            if (wide) RoundedCornerShape(20.dp) else RoundedCornerShape(0.dp), paper.list, paper.text, shadowElevation = if (wide) 12.dp else 0.dp,
        ) {
            Column(if (wide) Modifier.imePadding() else Modifier.background(paper.bar).systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().background(paper.bar).heightIn(min = 58.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Press(R.drawable.ic_back, "Retour", run = back)
                    Text(title, Modifier.weight(1f).padding(horizontal = 6.dp), style = Title.copy(fontSize = 20.sp), maxLines = 1)
                    end()
                }
                HorizontalDivider(color = paper.soft)
                val body = Modifier.fillMaxSize().background(paper.list)
                Column(if (scroll) body.verticalScroll(rememberScrollState()).padding(16.dp) else body, content = content)
            }
        }
    }
