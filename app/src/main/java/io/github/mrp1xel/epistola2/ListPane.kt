package io.github.mrp1xel.epistola2

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mrp1xel.epistola2.core.Choice
import io.github.mrp1xel.epistola2.core.Parcel
import io.github.mrp1xel.epistola2.core.Tab
import io.github.mrp1xel.epistola2.core.Row as Mail
import kotlinx.coroutines.delay

/** Liste des messages. `menu` ouvre le tiroir ; nul quand la colonne est toujours visible. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListPane(desk: Desk, modifier: Modifier = Modifier, menu: (() -> Unit)?) {
    val page = desk.page
    Column(modifier.background(paper.list)) {
        when {
            desk.selection.isNotEmpty() -> Selected(desk)
            desk.searching || desk.search.isNotEmpty() -> SearchBar(desk)
            else -> Heading(desk, menu)
        }
        if (page != null && page.tabs.isNotEmpty() && desk.nav.accounts.isNotEmpty()) Tabs(page.tabs, desk.category, desk::tab)
        HorizontalDivider(color = paper.soft)
        PullToRefreshBox(desk.refreshing, { desk.sync() }, Modifier.weight(1f).fillMaxWidth()) {
            val state = rememberLazyListState()
            // Changer de dossier ramène en haut ; un nouveau mail, non.
            LaunchedEffect(desk.view, desk.category, desk.search, desk.account, desk.sort) { state.scrollToItem(0) }
            LaunchedEffect(state) {
                snapshotFlow { (state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to (desk.page?.rows?.size ?: 0) }
                    .collect { (last, n) -> if (n > 0 && last >= n - 15) desk.more() }
            }
            // Rester en haut quand un message arrive au-dessus du premier.
            val first = page?.rows?.firstOrNull()?.id
            LaunchedEffect(first) { if (state.firstVisibleItemIndex <= 1 && !state.isScrollInProgress) state.scrollToItem(0) }
            LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(bottom = 88.dp)) {
                val rows = page?.rows.orEmpty()
                for (r in rows) {
                    if (r.day.isNotEmpty()) item("d" + r.id, "jour") { Text(r.day.uppercase(), Modifier.padding(start = 18.dp, top = 14.dp, bottom = 4.dp), color = paper.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .7.sp) }
                    item(r.id, "message") { Swipe(desk, r) { MailRow(desk, r) } }
                }
                if (page != null && rows.isEmpty()) item {
                    Column(Modifier.fillParentMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                        Glyph(viewIcon(if (desk.search.isEmpty()) desk.view else ""), tint = paper.line, size = 56.dp)
                        Text(page.empty, Modifier.padding(top = 14.dp), color = paper.muted, fontSize = 15.sp)
                        if (desk.nav.accounts.isEmpty()) Wax("Ajouter un compte", Modifier.padding(top = 18.dp), icon = R.drawable.ic_add) { desk.screens += Screen.AddAccount }
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(desk: Desk, menu: (() -> Unit)?) = Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = if (menu != null) 4.dp else 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    if (menu != null) Press(R.drawable.ic_menu, "Comptes et dossiers", run = menu)
    Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
        Text(desk.page?.title ?: "", style = Title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(desk.page?.subtitle ?: "", color = paper.muted, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Press(R.drawable.ic_search, "Rechercher") { desk.searching = true }
    SortMenu(desk)
}

@Composable
private fun SortMenu(desk: Desk) = Box {
    var open by remember { mutableStateOf(false) }
    val filtered = desk.unread || desk.attachment || desk.flagged
    val sorts by produceState(emptyList<Choice>()) { value = desk.ask { it.sorts() } }
    Press(if (filtered) R.drawable.ic_filter else R.drawable.ic_sort, "Trier et filtrer", tint = if (filtered) paper.link else paper.text) { open = true }
    DropdownMenu(open, { open = false }) {
        @Composable
        fun entry(title: String, on: Boolean, run: () -> Unit) =
            DropdownMenuItem({ Text(title) }, { run(); open = false }, trailingIcon = { if (on) Glyph(R.drawable.ic_check, tint = paper.link, size = 18.dp) })
        MenuTitle("Montrer seulement")
        entry("Non lus", desk.unread) { desk.only(unread = !desk.unread) }
        entry("Signalés", desk.flagged) { desk.only(flagged = !desk.flagged) }
        entry("Avec pièce jointe", desk.attachment) { desk.only(attachment = !desk.attachment) }
        HorizontalDivider(color = paper.line)
        MenuTitle("Trier")
        for (s in sorts) entry(s.title, desk.sort == s.key) { desk.sortBy(s.key) }
        HorizontalDivider(color = paper.line)
        entry("Liste compacte", desk.compact) { desk.set("density", if (desk.compact) "comfortable" else "compact") }
    }
}

@Composable
fun MenuTitle(text: String) = Text(text, Modifier.padding(start = 12.dp, top = 8.dp, bottom = 2.dp), color = paper.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)

@Composable
private fun Selected(desk: Desk) = Row(Modifier.fillMaxWidth().background(paper.bar).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
    val ids = desk.selection.toList()
    val rows = desk.page?.rows.orEmpty()
    Press(R.drawable.ic_close, "Annuler la sélection") { desk.selection.clear() }
    Text("${ids.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
    Press(R.drawable.ic_archive, "Archiver") { desk.act(ids, "archive") }
    Bin(desk, ids)
    Press(R.drawable.ic_move, "Déplacer") { desk.ask = Ask.Move(ids, rows.firstOrNull { it.id == ids.first() }?.account ?: desk.account) }
    val unread = rows.any { it.id in ids && !it.isRead }
    Press(if (unread) R.drawable.ic_read_mail else R.drawable.ic_unread_mail, if (unread) "Marquer comme lus" else "Marquer comme non lus") { desk.act(ids, "read") }
    Box {
        var open by remember { mutableStateOf(false) }
        Press(R.drawable.ic_more, "Autres actions") { open = true }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun entry(icon: Int, title: String, run: () -> Unit) = DropdownMenuItem({ Text(title) }, { open = false; run() }, leadingIcon = { Glyph(icon) })
            entry(R.drawable.ic_select, "Tout sélectionner") { desk.selection.clear(); desk.selection.addAll(rows.map { it.id }) }
            entry(R.drawable.ic_flag, "Signaler") { desk.act(ids, "flag") }
            entry(R.drawable.ic_tag, "Étiqueter") { desk.ask = Ask.Tag(ids) }
            entry(R.drawable.ic_later, "Rappeler plus tard") { desk.ask = Ask.Snooze(ids) }
            entry(R.drawable.ic_filters, "Changer la catégorie") { desk.ask = Ask.Classify(ids, "") }
            if (desk.view == "spam") entry(R.drawable.ic_restore, "Pas un pourriel") { desk.act(ids, "inbox") }
            else entry(R.drawable.ic_spam, "Indésirable") { desk.act(ids, "spam") }
        }
    }
}

/** Corbeille ; dans la Corbeille et le Pourriel, suppression définitive après confirmation. */
@Composable
fun Bin(desk: Desk, ids: List<Long>) {
    val last = desk.view == "trash" || desk.view == "spam"
    Press(R.drawable.ic_trash, if (last) "Supprimer définitivement" else "Supprimer") { if (last) desk.ask = Ask.Delete(ids) else desk.act(ids, "trash") }
}

@Composable
private fun Tabs(tabs: List<Tab>, chosen: String, choose: (String) -> Unit) =
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(tabs, { it.key }) { t ->
            val on = t.key == chosen
            Surface(
                Modifier.clip(CircleShape).combinedClickable(role = Role.Tab) { choose(t.key) }.semantics { selected = on },
                CircleShape, if (on) paper.field else Color.Transparent, paper.text, border = BorderStroke(1.dp, if (on) paper.line else paper.soft),
            ) {
                Row(Modifier.heightIn(min = 34.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                    Text(t.title, fontSize = 13.5.sp, fontWeight = if (on || t.unread > 0) FontWeight.Bold else FontWeight.Normal)
                    Count(t.unread, quiet = !on)
                }
            }
        }
    }

@Composable
private fun SearchBar(desk: Desk) = Column {
    var text by remember { mutableStateOf(TextFieldValue(desk.search, TextRange(desk.search.length))) }
    var filters by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Une recherche enregistrée arrive déjà remplie.
    LaunchedEffect(desk.search) { if (desk.search != text.text.trim()) text = TextFieldValue(desk.search, TextRange(desk.search.length)) }
    LaunchedEffect(text.text) { delay(250); desk.find(text.text.trim()) }
    LaunchedEffect(Unit) { if (desk.search.isEmpty()) runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Press(R.drawable.ic_back, "Fermer la recherche") { desk.searching = false; desk.find("") }
        Box(Modifier.weight(1f)) {
            if (text.text.isEmpty()) Text("Rechercher dans le courrier", color = paper.muted, fontSize = 16.sp)
            BasicTextField(
                text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, textStyle = TextStyle(paper.text, 16.sp), cursorBrush = SolidColor(paper.wax),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            )
        }
        if (text.text.isNotEmpty()) Press(R.drawable.ic_close, "Effacer") { text = TextFieldValue("") }
        Press(R.drawable.ic_filters, "Filtres de recherche", tint = paper.link) { filters = true }
    }
    if (desk.search.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(desk.page?.subtitle ?: "", Modifier.weight(1f), color = paper.muted, fontSize = 12.5.sp, maxLines = 2)
        if (desk.nav.searches.none { it.query == desk.search }) Say("Enregistrer") { saving = true }
    }
    if (filters) SearchForm({ filters = false }) { q -> filters = false; text = TextFieldValue(q, TextRange(q.length)); keyboard?.hide() }
    if (saving) AskText("Enregistrer la recherche", "Nom", desk.search.take(40), "Enregistrer", { saving = false }) { name ->
        saving = false
        desk.run { desk.ask { it.saveSearch(name, desk.search) }; desk.refresh(); desk.say("Recherche ajoutée à la colonne") }
    }
}

/** Glisser à droite archive, à gauche supprime. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Swipe(desk: Desk, r: Mail, content: @Composable () -> Unit) {
    if (desk.selection.isNotEmpty() || desk.view == "trash" || desk.view == "spam") return content()
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { it * .38f })
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> desk.act(listOf(r.id), "archive")
            SwipeToDismissBoxValue.EndToStart -> desk.act(listOf(r.id), "trash")
            SwipeToDismissBoxValue.Settled -> return@LaunchedEffect
        }
        // Si le message reste (action refusée, annulée), la ligne revient.
        delay(900)
        state.reset()
    }
    SwipeToDismissBox(state, {
        val archive = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
        if (state.dismissDirection != SwipeToDismissBoxValue.Settled) Row(
            Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 2.dp).clip(RoundedCornerShape(14.dp)).background(if (archive) Color(0xFF2F7138) else paper.wax).padding(horizontal = 24.dp),
            if (archive) Arrangement.Start else Arrangement.End, Alignment.CenterVertically,
        ) { Glyph(if (archive) R.drawable.ic_archive else R.drawable.ic_trash, tint = Color.White, size = 26.dp) }
    }) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MailRow(desk: Desk, r: Mail) {
    val picked = r.id in desk.selection
    val on = desk.opened == r.id && desk.wide || picked
    val ink = if (on) paper.onWax else paper.text
    val faint = if (on) paper.onWax.copy(alpha = .86f) else paper.muted
    val bold = if (r.isRead) FontWeight.Normal else FontWeight.Bold
    Row(
        Modifier.fillMaxWidth().background(paper.list).padding(horizontal = 6.dp, vertical = if (desk.compact) 0.dp else 2.dp).clip(RoundedCornerShape(14.dp)).background(if (on) paper.wax else Color.Transparent)
            .combinedClickable(onLongClickLabel = "Sélectionner", onLongClick = { desk.toggle(r.id) }) { desk.tap(r) }
            .semantics {
                selected = on
                stateDescription = if (r.isRead) "Lu" else "Non lu"
                customActions = listOf(
                    CustomAccessibilityAction("Archiver") { desk.act(listOf(r.id), "archive"); true },
                    CustomAccessibilityAction("Supprimer") { desk.act(listOf(r.id), "trash"); true },
                )
            }
            .padding(start = 6.dp, end = 12.dp, top = if (desk.compact) 6.dp else 10.dp, bottom = if (desk.compact) 6.dp else 10.dp),
    ) {
        Box(Modifier.width(12.dp).padding(top = if (desk.compact) 6.dp else 15.dp)) { if (!r.isRead) Disc(8.dp, if (on) paper.onWax else paper.wax) {} }
        val size = if (desk.compact) 28.dp else 42.dp
        Box(Modifier.padding(end = 12.dp).clip(CircleShape).combinedClickable(onClickLabel = "Sélectionner") { desk.toggle(r.id) }) {
            if (picked) Disc(size, paper.onWax) { Glyph(R.drawable.ic_check, tint = paper.wax, size = size * .6f) } else SenderFace(r.who, r.fromAddr, r.logo, size, desk.logos)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.who, Modifier.weight(1f, fill = false), color = ink, fontWeight = bold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (r.isVip) Glyph(R.drawable.ic_star, Modifier.padding(start = 5.dp), if (on) paper.onWax else Color(0xFFD89B1D), 14.dp)
                    if (r.threadCount > 1) Text("${r.threadCount}", Modifier.padding(start = 6.dp).clip(CircleShape).background(if (on) paper.onWax.copy(alpha = .22f) else paper.field).padding(horizontal = 6.dp), color = if (on) paper.onWax else paper.muted, fontSize = 11.sp, lineHeight = 16.sp)
                }
                Row(Modifier.padding(start = 8.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                    if (r.isAnswered) Glyph(R.drawable.ic_reply, tint = faint, size = 15.dp)
                    if (r.hasAttachment) Glyph(R.drawable.ic_attach, tint = faint, size = 15.dp)
                    if (r.isFlagged) Glyph(R.drawable.ic_flag, tint = if (on) paper.onWax else paper.link, size = 15.dp)
                    Text(r.time, color = faint, fontSize = 12.5.sp)
                }
            }
            Text(r.subject.ifEmpty { "(sans objet)" }, color = ink, fontWeight = bold, fontSize = 14.5.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val parcel = r.parcel
            if (parcel != null) Badge(parcel)
            else if (!desk.compact && r.snippet.isNotEmpty()) Text(r.snippet, color = faint, fontSize = 13.5.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val box = if (desk.account == 0L && desk.nav.accounts.size > 1) desk.nav.accounts.find { it.id == r.account } else null
            if (box != null || r.hints.isNotEmpty() && !desk.compact) Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                if (box != null) Pill(box.label) { AccountFace(box, 17.dp) }
                if (!desk.compact) r.hints.forEach { h ->
                    Pill(h, icon = when { "YouTube" in h -> R.drawable.ic_video; "Maps" in h -> R.drawable.ic_map; "Image" in h -> R.drawable.ic_image; else -> R.drawable.ic_link })
                }
            }
        }
    }
}

/** État d'un colis, avec ses étapes ; lisible aussi sur la ligne choisie. */
@Composable
private fun Badge(p: Parcel) {
    val dark = paper.dark
    val (back, ink, step) = when (p.tone) {
        "delivered" -> if (dark) Triple(Color(0xFF1E3B2A), Color(0xFFA9E2BF), Color(0xFF3BAF72)) else Triple(Color(0xFFDCF3E5), Color(0xFF0F5132), Color(0xFF198754))
        "late" -> if (dark) Triple(Color(0xFF4A211D), Color(0xFFF6B7AE), Color(0xFFE2594B)) else Triple(Color(0xFFFDE2DF), Color(0xFF8A1C12), Color(0xFFD13B2E))
        "cancelled" -> if (dark) Triple(Color(0xFF3A3A3A), Color(0xFFD0D0D0), Color(0xFF8A8A8A)) else Triple(Color(0xFFE9E9E9), Color(0xFF444444), Color(0xFF8A8A8A))
        else -> if (dark) Triple(Color(0xFF4A3A16), Color(0xFFF6D68B), Color(0xFFE8890C)) else Triple(Color(0xFFFFF3D1), Color(0xFF6B4500), Color(0xFFE8890C))
    }
    Surface(Modifier.padding(top = 4.dp), CircleShape, back, ink, border = BorderStroke(1.dp, step.copy(alpha = .45f))) {
        Row(Modifier.padding(horizontal = 9.dp, vertical = 3.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Glyph(R.drawable.ic_package, tint = ink, size = 14.dp)
            Text(p.text, Modifier.weight(1f, fill = false), fontSize = 11.5.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.tone != "cancelled") Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(p.steps.toInt()) { i -> Box(Modifier.size(10.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(if (i < p.step.toInt()) step else ink.copy(alpha = .18f))) }
            }
        }
    }
}
