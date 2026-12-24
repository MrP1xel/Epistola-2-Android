package io.github.mrp1xel.epistola2

import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.toColorInt
import io.github.mrp1xel.epistola2.core.AccountInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun Glyph(@DrawableRes icon: Int, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 22.dp) =
    Icon(painterResource(icon), null, modifier.size(size), tint)

/** Bouton à icône ; un appui long dit ce qu'il fait. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Press(@DrawableRes icon: Int, what: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = LocalContentColor.current, run: () -> Unit) {
    TooltipBox(TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(what) } }, rememberTooltipState(), modifier) {
        IconButton(run, enabled = enabled) { Icon(painterResource(icon), what, Modifier.size(22.dp), if (enabled) tint else tint.copy(alpha = .38f)) }
    }
}

@Composable
fun Wax(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, @DrawableRes icon: Int? = null, run: () -> Unit) =
    Button(run, modifier, enabled, colors = ButtonDefaults.buttonColors(paper.wax, paper.onWax)) {
        if (icon != null) {
            Glyph(icon, size = 18.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontWeight = FontWeight.Bold, maxLines = 1)
    }

@Composable
fun Say(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, run: () -> Unit) =
    TextButton(run, modifier, enabled, colors = ButtonDefaults.textButtonColors(contentColor = paper.link)) { Text(text, fontWeight = FontWeight.SemiBold) }

fun hue(hex: String, other: Color = Color(0xFF7A6546)) = runCatching { Color(hex.toColorInt()) }.getOrDefault(other)

fun initials(name: String): String {
    val words = name.split(' ', '.', '-', '_', '@').filter { w -> w.any { it.isLetterOrDigit() } }.map { w -> w.first { it.isLetterOrDigit() }.uppercase() }
    return words.take(2).joinToString("").ifEmpty { "?" }
}

@Composable
fun Disc(size: Dp, color: Color, content: @Composable () -> Unit) =
    Box(Modifier.size(size).clip(CircleShape).background(color), Alignment.Center) { content() }

val COLORS = listOf("#2563EB", "#0E7490", "#0D9488", "#15803D", "#A16207", "#C2410C", "#B3312A", "#BE185D", "#7C3AED", "#475569")

val ICONS = listOf(
    Triple("home", "Maison", R.drawable.ic_avatar_home), Triple("work", "Travail", R.drawable.ic_avatar_work), Triple("family", "Famille", R.drawable.ic_avatar_family),
    Triple("heart", "Cœur", R.drawable.ic_avatar_heart), Triple("star", "Étoile", R.drawable.ic_avatar_star), Triple("mail", "Courrier", R.drawable.ic_avatar_mail),
    Triple("bank", "Banque", R.drawable.ic_avatar_bank), Triple("shop", "Achats", R.drawable.ic_avatar_shop), Triple("school", "École", R.drawable.ic_avatar_school),
    Triple("book", "Livre", R.drawable.ic_avatar_book), Triple("code", "Code", R.drawable.ic_avatar_code), Triple("tools", "Outils", R.drawable.ic_avatar_tools),
    Triple("rocket", "Fusée", R.drawable.ic_avatar_rocket), Triple("travel", "Voyage", R.drawable.ic_avatar_travel), Triple("world", "Monde", R.drawable.ic_avatar_world),
    Triple("nature", "Nature", R.drawable.ic_avatar_nature), Triple("pet", "Animal", R.drawable.ic_avatar_pet), Triple("sport", "Sport", R.drawable.ic_avatar_sport),
    Triple("health", "Santé", R.drawable.ic_avatar_health), Triple("game", "Jeux", R.drawable.ic_avatar_game), Triple("music", "Musique", R.drawable.ic_avatar_music),
    Triple("photo", "Photo", R.drawable.ic_avatar_photo), Triple("coffee", "Café", R.drawable.ic_avatar_coffee), Triple("key", "Clé", R.drawable.ic_avatar_key),
)

val IMAGES = listOf(
    Triple("cachet", "Cachet d'Epistola", R.drawable.avatar_cachet), Triple("montagne", "Montagne", R.drawable.avatar_montagne), Triple("mer", "Mer", R.drawable.avatar_mer),
    Triple("foret", "Forêt", R.drawable.avatar_foret), Triple("desert", "Désert", R.drawable.avatar_desert), Triple("nuit", "Nuit", R.drawable.avatar_nuit),
    Triple("ville", "Ville", R.drawable.avatar_ville), Triple("ballon", "Montgolfière", R.drawable.avatar_ballon), Triple("fleur", "Fleur", R.drawable.avatar_fleur),
    Triple("cafe", "Tasse de café", R.drawable.avatar_cafe), Triple("chat", "Chat", R.drawable.avatar_chat), Triple("chien", "Chien", R.drawable.avatar_chien),
    Triple("renard", "Renard", R.drawable.avatar_renard),
)

/** Image, icône ou initiale d'un compte. */
@Composable
fun AccountFace(a: AccountInfo, size: Dp) {
    val (kind, name) = a.avatar.split(":", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
    val image = if (kind == "image") IMAGES.find { it.first == name }?.third else null
    val icon = if (kind == "icon") ICONS.find { it.first == name }?.third else null
    val file by produceState<ImageBitmap?>(null, a.avatar) {
        value = if (kind == "file") withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(name)?.asImageBitmap() }.getOrNull() } else null
    }
    val picture = file
    Disc(size, if (image == null && picture == null) hue(a.color) else Color.Transparent) {
        when {
            image != null -> Image(painterResource(image), null, Modifier.size(size), contentScale = ContentScale.Crop)
            picture != null -> Image(picture, null, Modifier.size(size), contentScale = ContentScale.Crop)
            icon != null -> Glyph(icon, tint = Color.White, size = size * .56f)
            else -> Text(initials(a.label).take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * .46f).sp, lineHeight = (size.value * .5f).sp)
        }
    }
}

/** Logo d'un expéditeur, sinon ses initiales sur une couleur qui lui est propre. */
@Composable
fun SenderFace(name: String, address: String, domain: String, size: Dp, logos: Boolean) {
    val logo = if (logos && domain.isNotEmpty()) Logos.of(domain) else null
    if (logo != null) return Image(logo, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    val hash = address.lowercase().toByteArray().fold(5381) { h, b -> h * 33 xor b.toInt() }
    Disc(size, hue(COLORS[(hash.toUInt() % COLORS.size.toUInt()).toInt()])) {
        Text(initials(name), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * .36f).sp, lineHeight = (size.value * .4f).sp)
    }
}

@Composable
fun Count(n: Long, quiet: Boolean = false) {
    if (n <= 0) return
    Box(Modifier.defaultMinSize(20.dp, 20.dp).clip(CircleShape).background(if (quiet) paper.field else paper.wax).padding(horizontal = 6.dp), Alignment.Center) {
        Text(if (n > 999) "999+" else "$n", color = if (quiet) paper.text else paper.onWax, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
    }
}

/** Petite étiquette arrondie. */
@Composable
fun Pill(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, color: Color = paper.card, line: Color = paper.line, ink: Color = paper.text, before: (@Composable () -> Unit)? = null) =
    Surface(modifier, CircleShape, color, ink, border = BorderStroke(1.dp, line)) {
        Row(Modifier.padding(start = if (before != null) 2.dp else 7.dp, end = 8.dp, top = 2.dp, bottom = 2.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            before?.invoke()
            if (icon != null) Glyph(icon, tint = paper.link, size = 13.dp)
            Text(text, fontSize = 11.5.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

/** Encadré sous l'en-tête d'un message. */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null, actions: @Composable RowScope.() -> Unit = {}) =
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(12.dp), paper.warn, paper.onWarn, border = BorderStroke(1.dp, paper.line)) {
        Column(Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
            Row(Modifier.padding(bottom = 4.dp, end = 6.dp), Arrangement.spacedBy(10.dp)) {
                if (icon != null) Glyph(icon, size = 20.dp)
                Text(text, fontSize = 14.sp)
            }
            Row(Modifier.align(Alignment.End), content = actions)
        }
    }

// --- Lignes de réglages --------------------------------------------------------

@Composable
fun Group(title: String = "", about: String = "", content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(bottom = 20.dp)) {
    if (title.isNotEmpty()) Text(title, Modifier.padding(start = 4.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
    if (about.isNotEmpty()) Text(about, Modifier.padding(start = 4.dp, bottom = 8.dp), color = paper.muted, fontSize = 13.sp, lineHeight = 18.sp)
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(14.dp), paper.card, paper.text, border = BorderStroke(1.dp, paper.soft)) { Column(content = content) }
}

@Composable
fun Line(title: String, about: String = "", @DrawableRes icon: Int? = null, color: Color = paper.text, run: (() -> Unit)? = null, end: @Composable () -> Unit = {}) =
    Row(
        Modifier.fillMaxWidth().then(if (run != null) Modifier.clickable(onClick = run) else Modifier).heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, tint = if (color == paper.text) paper.muted else color)
        Column(Modifier.weight(1f)) {
            Text(title, color = color, fontSize = 15.sp)
            if (about.isNotEmpty()) Text(about, color = paper.muted, fontSize = 13.sp, lineHeight = 17.sp)
        }
        end()
    }

@Composable
fun Toggle(title: String, about: String = "", on: Boolean, @DrawableRes icon: Int? = null, change: (Boolean) -> Unit) =
    Line(title, about, icon, run = { change(!on) }) { Switch(on, change) }

/** Un choix parmi quelques-uns, tous visibles. */
@Composable
fun Choices(options: List<Pair<String, String>>, chosen: String, choose: (String) -> Unit) = Column {
    for ((key, title) in options) {
        Row(Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { choose(key) }.heightIn(min = 46.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(key == chosen, null, Modifier.padding(10.dp))
            Text(title, fontSize = 15.sp)
        }
    }
}

@DrawableRes
fun viewIcon(key: String) = when (key) {
    "inbox" -> R.drawable.ic_inbox
    "vip" -> R.drawable.ic_star
    "flagged" -> R.drawable.ic_flag
    "sent" -> R.drawable.ic_sent
    "drafts" -> R.drawable.ic_drafts
    "archive" -> R.drawable.ic_archive
    "all" -> R.drawable.ic_list
    "trash" -> R.drawable.ic_trash
    "spam" -> R.drawable.ic_spam
    "reminders" -> R.drawable.ic_bell
    "today" -> R.drawable.ic_today
    "unread" -> R.drawable.ic_unread_mail
    "parcels" -> R.drawable.ic_package
    "invoices" -> R.drawable.ic_receipt
    else -> R.drawable.ic_bookmark
}
