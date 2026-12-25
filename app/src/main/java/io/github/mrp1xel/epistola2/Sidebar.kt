package io.github.mrp1xel.epistola2

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mrp1xel.epistola2.core.Link
import io.github.mrp1xel.epistola2.core.NavItem

/** Comptes, dossiers et boîtes intelligentes. `done` referme le tiroir, sur téléphone. */
@Composable
fun Sidebar(desk: Desk, modifier: Modifier = Modifier, done: () -> Unit) {
    val nav = desk.nav
    val here = if (desk.search.isEmpty()) desk.view else ""
    fun go(key: String) { desk.go(key); done() }

    Column(modifier) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item { Section("COMPTE") }
            item {
                LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                    if (nav.accounts.size > 1) item { Face("Toutes", nav.unread, desk.account == 0L, { desk.choose(0) }, { desk.screens += Screen.Account(0); done() }) { Disc(44.dp, paper.wax) { Glyph(R.drawable.ic_inbox, tint = paper.onWax) } } }
                    items(nav.accounts, { it.id }) { a ->
                        Face(a.label, a.unread, desk.account == a.id || nav.accounts.size == 1, { desk.choose(a.id) }, { desk.screens += Screen.Account(a.id); done() }) { AccountFace(a, 44.dp) }
                    }
                    item { Face("Ajouter", 0, false, { desk.screens += Screen.AddAccount; done() }) { Disc(44.dp, paper.field) { Glyph(R.drawable.ic_add, tint = paper.muted) } } }
                }
            }
            item { State(desk) }
            item { HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = paper.line) }
            item { Section("FAVORIS") }
            items(nav.favourites, { "f" + it.key }) { Entry(it, it.key == here) { go(it.key) } }
            if (nav.smart.isNotEmpty()) {
                item { Section("BOÎTES INTELLIGENTES") }
                items(nav.smart, { "s" + it.key }) { Entry(it, it.key == here) { go(it.key) } }
            }
            if (nav.accounts.isNotEmpty()) item {
                Section("DOSSIERS ET ÉTIQUETTES") { Press(R.drawable.ic_edit, "Gérer les dossiers", Modifier.size(36.dp), tint = paper.muted) { desk.screens += Screen.Folders(desk.account); done() } }
            }
            items(nav.labels, { "l" + it.key }) { Entry(it, it.key == here) { go(it.key) } }
            if (nav.searches.isNotEmpty()) {
                item { Section("RECHERCHES") }
                items(nav.searches, { "r" + it.name }) { s ->
                    val on = desk.search == s.query
                    Item(R.drawable.ic_search, s.name, 0, on, { desk.searching = true; desk.find(s.query); done() }) {
                        Press(R.drawable.ic_close, "Retirer cette recherche", Modifier.size(36.dp), tint = if (on) paper.onWax else paper.muted) { desk.run { desk.ask { it.saveSearch(s.name, "") }; desk.refresh() } }
                    }
                }
            }
            if (nav.others.isNotEmpty()) {
                item { Section("AUTRES DOSSIERS") }
                items(nav.others, { "o" + it.key }) { Entry(it, it.key == here) { go(it.key) } }
            }
            item { Spacer(Modifier.size(12.dp)) }
        }
        HorizontalDivider(color = paper.line)
        if (nav.scheduled > 0u) Box(Modifier.padding(top = 4.dp)) {
            Item(R.drawable.ic_clock, "Envois programmés", nav.scheduled.toLong(), false, { desk.screens += Screen.Scheduled; done() })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.SpaceBetween) {
            Press(R.drawable.ic_settings, "Réglages") { desk.screens += Screen.Settings(); done() }
            Press(R.drawable.ic_sync, "Relever le courrier") { desk.sync() }
            Press(R.drawable.ic_help, "Aide") { desk.screens += Screen.Help(); done() }
        }
    }
}

@Composable
private fun Section(title: String, end: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 10.dp).heightIn(min = 30.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, color = paper.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
        end()
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Face(name: String, unread: Long, on: Boolean, choose: () -> Unit, settings: (() -> Unit)? = null, face: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier.width(74.dp).clip(shape)
            .combinedClickable(onClickLabel = "Afficher", role = Role.Tab, onLongClickLabel = settings?.let { "Paramètres du compte" }, onLongClick = settings, onClick = choose)
            .semantics { selected = on }.padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Box(Modifier.border(2.dp, if (on) paper.wax else Color.Transparent, CircleShape).padding(4.dp)) { face() }
            Box(Modifier.align(Alignment.TopEnd).offset(4.dp, (-2).dp)) { Count(unread) }
        }
        Text(name, Modifier.padding(horizontal = 3.dp, vertical = 2.dp), fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (on) paper.link else paper.text, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
    }
}

/** Ce qui empêche ou occupe la synchro, en une ligne. */
@Composable
private fun State(desk: Desk) {
    val links by Mailbox.links.collectAsState()
    val seen = desk.nav.accounts.filter { desk.account == 0L || it.id == desk.account }
    val bad = seen.firstOrNull { links[it.id]?.first == Link.AUTH_ERROR }
    val off = seen.firstOrNull { links[it.id]?.first == Link.OFFLINE }
    val busy = seen.any { links[it.id]?.first in setOf(Link.SYNCING, Link.CONNECTING) }
    val text = when {
        bad != null -> if (bad.google) "${bad.label} : reconnecte-toi à Google" else "${bad.label} : mot de passe refusé"
        off != null -> links[off.id]?.second?.ifEmpty { null }?.let { "Hors ligne · $it" } ?: "Hors ligne"
        busy -> "Synchronisation…"
        else -> return
    }
    Text(
        text,
        Modifier.fillMaxWidth().then(if (bad != null) Modifier.combinedClickable { desk.screens += Screen.Account(bad.id) } else Modifier).padding(horizontal = 20.dp, vertical = 4.dp),
        color = if (bad != null) paper.link else paper.muted, fontSize = 12.5.sp, lineHeight = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Entry(item: NavItem, on: Boolean, go: () -> Unit) =
    Item(viewIcon(item.key), item.title, item.count, on, go, item.color.takeIf { it.isNotEmpty() }?.let { hue(it) })

@Composable
private fun Item(icon: Int, title: String, count: Long, on: Boolean, go: () -> Unit, color: Color? = null, end: @Composable () -> Unit = {}) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 1.dp).clip(shape).background(if (on) paper.wax else Color.Transparent)
            .combinedClickable(role = Role.Tab, onClick = go).semantics { selected = on }.heightIn(min = 44.dp).padding(start = 12.dp, end = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Glyph(icon, tint = if (on) paper.onWax else color ?: paper.muted, size = 20.dp)
        Text(title, Modifier.weight(1f), color = if (on) paper.onWax else paper.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
        if (on && count > 0) Text("$count", color = paper.onWax, fontSize = 13.sp, fontWeight = FontWeight.Bold) else Count(count, quiet = true)
        end()
    }
}
