package io.github.mrp1xel.epistola2

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.mrp1xel.epistola2.core.AccountInfo
import io.github.mrp1xel.epistola2.core.Core
import io.github.mrp1xel.epistola2.core.Done
import io.github.mrp1xel.epistola2.core.Event
import io.github.mrp1xel.epistola2.core.Letter
import io.github.mrp1xel.epistola2.core.Navigation
import io.github.mrp1xel.epistola2.core.Page
import io.github.mrp1xel.epistola2.core.Query
import io.github.mrp1xel.epistola2.core.ReadOptions
import io.github.mrp1xel.epistola2.core.Reading
import io.github.mrp1xel.epistola2.core.Reply
import io.github.mrp1xel.epistola2.core.Row
import io.github.mrp1xel.epistola2.core.Sending
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Un écran posé au-dessus du courrier. */
sealed interface Screen {
    data object AddAccount : Screen
    data class Account(val id: Long) : Screen
    data class Settings(val page: String = "") : Screen
    data object Scheduled : Screen
    data class Folders(val account: Long) : Screen
    data class Help(val chapter: Int = -1) : Screen
    data object About : Screen
}

/** Un choix à faire sur des messages. */
sealed interface Ask {
    val ids: List<Long>

    data class Move(override val ids: List<Long>, val account: Long) : Ask
    data class Tag(override val ids: List<Long>) : Ask
    data class Snooze(override val ids: List<Long>) : Ask
    data class Classify(override val ids: List<Long>, val from: String) : Ask
    data class Delete(override val ids: List<Long>) : Ask
    data class Unsubscribe(override val ids: List<Long>, val reading: Reading) : Ask
}

/** Annonce en bas de l'écran. */
class Toast(val text: String, val action: String = "", val seconds: Long = 4, val run: () -> Unit = {})

/** Le message en cours d'écriture. */
class Writing(letter: Letter) {
    var letter by mutableStateOf(letter)
    var state by mutableStateOf("")
    var dirty = false
    var saving: Job? = null

    /** Change quand l'éditeur doit repartir d'un autre texte. */
    val key = System.nanoTime()
}

/** État de l'écran. Tout ce qui touche au courrier passe par [core]. */
class Desk(app: Application) : AndroidViewModel(app) {
    val core: Core get() = Mailbox.core

    var ready by mutableStateOf(false)
        private set
    var broken by mutableStateOf("")
        private set
    var account by mutableLongStateOf(0)
        private set
    var view by mutableStateOf("inbox")
        private set
    var category by mutableStateOf("")
        private set
    var search by mutableStateOf("")
        private set
    var searching by mutableStateOf(false)
    var sort by mutableStateOf("")
        private set
    var unread by mutableStateOf(false)
        private set
    var attachment by mutableStateOf(false)
        private set
    var flagged by mutableStateOf(false)
        private set
    private var limit = PAGE

    var nav by mutableStateOf(Navigation(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0u, 0))
        private set
    var page by mutableStateOf<Page?>(null)
        private set
    var refreshing by mutableStateOf(false)
        private set
    val selection = mutableStateListOf<Long>()

    var opened by mutableStateOf<Long?>(null)
        private set
    var reading by mutableStateOf<Reading?>(null)
        private set
    var options by mutableStateOf(ReadOptions(images = false, original = false, forceText = false, dark = false))
        private set
    var bodyError by mutableStateOf("")
        private set

    /** Réponse courte commencée sous chaque message. */
    val begun = androidx.compose.runtime.mutableStateMapOf<Long, String>()

    val screens = mutableStateListOf<Screen>()
    var ask by mutableStateOf<Ask?>(null)
    var writing by mutableStateOf<Writing?>(null)
        private set

    var theme by mutableStateOf("system")
        private set
    var compact by mutableStateOf(false)
        private set
    var logos by mutableStateOf(true)
        private set
    var players by mutableStateOf("auto")
        private set

    /** Augmente à chaque changement du courrier : les écrans de réglages se relisent. */
    var tick by mutableIntStateOf(0)
        private set

    val toasts = Channel<Toast>(Channel.UNLIMITED)
    val said = toasts.receiveAsFlow()

    /** Fichiers et intentions demandés à l'activité. */
    val orders = MutableSharedFlow<Order>(extraBufferCapacity = 8)

    private var dark = false
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private var loading: Job? = null

    init {
        viewModelScope.launch {
            try {
                work {
                    core.setting("theme", "system").let { on { theme = it } }
                    val compact = core.setting("density", "comfortable") == "compact"
                    val logos = core.setting("logos", "on") != "off"
                    val players = core.setting("players", "auto")
                    val tab = core.setting("inbox_tab", "").takeIf { t -> core.categories().any { it.key == t } } ?: ""
                    val sort = core.setting("sort", core.sorts().first().key)
                    val account = core.setting("account", "0").toLongOrNull() ?: 0
                    val known = core.navigation(0).accounts.any { it.id == account }
                    on {
                        this@Desk.compact = compact
                        this@Desk.logos = logos
                        this@Desk.players = players
                        category = tab
                        this@Desk.sort = sort
                        this@Desk.account = if (known) account else 0
                    }
                }
            } catch (e: Throwable) {
                // Une base illisible doit se dire, pas fermer l'application sans un mot.
                broken = e.reason()
                return@launch
            }
            load()
            ready = true
            if (nav.accounts.isEmpty()) screens += Screen.AddAccount
            launch { for (x in dirty) { load(); delay(250) } }
            Mailbox.events.collect(::hear)
        }
    }

    private suspend fun <T> work(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
    private suspend fun on(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    /** Travail du cœur hors de l'écran ; un échec s'annonce, sans rien casser. */
    fun run(block: suspend () -> Unit): Job = viewModelScope.launch {
        try {
            block()
        } catch (e: io.github.mrp1xel.epistola2.core.Failure) {
            say(e.reason())
        }
    }

    fun say(text: String, action: String = "", seconds: Long = 4, run: () -> Unit = {}) {
        if (text.isNotBlank()) toasts.trySend(Toast(text, action, seconds, run))
    }

    private fun hear(e: Event) {
        when (e) {
            is Event.Changed -> refresh()
            is Event.NewMail -> refresh()
            is Event.BodyReady -> if (e.id == opened) { bodyError = ""; refresh() }
            is Event.BodyFailed -> if (e.id == opened) bodyError = e.reason
            is Event.Notice -> say(e.text, seconds = 6)
            is Event.State -> Unit
        }
    }

    fun refresh() { dirty.trySend(Unit) }

    private suspend fun load() {
        val q = query()
        val id = opened
        val o = options
        try {
            val (n, p, r) = work { Triple(core.navigation(q.account), core.list(q), id?.let { runCatching { core.read(it, o) }.getOrNull() }) }
            nav = n
            if (q == query()) {
                page = p
                selection.retainAll(p.rows.map { it.id }.toSet())
            }
            if (id == opened && o == options) reading = r
            if (id != null && r == null && id == opened) close()
            if (account != 0L && n.accounts.none { it.id == account }) choose(0)
            tick++
        } catch (e: io.github.mrp1xel.epistola2.core.Failure) {
            say(e.reason())
        }
    }

    private fun query() = Query(account, view, category, search, sort, unread, attachment, flagged, limit.toUInt())

    /** Repart du haut de la liste. */
    private fun relist() {
        limit = PAGE
        selection.clear()
        page = null
        loading?.cancel()
        loading = viewModelScope.launch { load() }
    }

    fun more() {
        val p = page ?: return
        if (p.more && p.rows.size >= limit) {
            limit += PAGE
            refresh()
        }
    }

    // --- Où l'on est ------------------------------------------------------------

    fun choose(id: Long) {
        account = id
        // Une étiquette d'un compte n'existe pas forcément dans l'autre.
        if (view.startsWith("label:")) view = "inbox"
        close()
        run { work { core.setSetting("account", id.toString()) } }
        relist()
    }

    fun go(key: String) {
        view = key
        search = ""
        searching = false
        close()
        relist()
    }

    fun tab(key: String) {
        category = key
        run { work { core.setSetting("inbox_tab", key) } }
        relist()
    }

    fun find(text: String) {
        if (text == search) return
        search = text
        close()
        relist()
    }

    fun sortBy(key: String) {
        sort = key
        run { work { core.setSetting("sort", key) } }
        relist()
    }

    fun only(unread: Boolean = this.unread, attachment: Boolean = this.attachment, flagged: Boolean = this.flagged) {
        this.unread = unread
        this.attachment = attachment
        this.flagged = flagged
        relist()
    }

    fun sync() = run {
        refreshing = true
        work { core.wakeReminders(); core.syncNow() }
        delay(1200)
        refreshing = false
        refresh()
    }

    // --- Lecture ----------------------------------------------------------------

    fun paper(dark: Boolean) {
        if (this.dark == dark) return
        this.dark = dark
        opened?.let { show(options.copy(dark = dark)) }
    }

    fun open(id: Long) {
        opened = id
        reading = null
        bodyError = ""
        run {
            try {
                val o = work { core.openMessage(id, dark) }
                if (opened == id) options = o
            } catch (e: io.github.mrp1xel.epistola2.core.Failure) {
                bodyError = e.reason()
            }
            val r = work { core.read(id, options) }
            if (opened == id) reading = r
            refresh()
        }
    }

    fun show(o: ReadOptions) {
        val id = opened ?: return
        options = o
        run {
            val r = work { core.read(id, o) }
            if (opened == id && options == o) reading = r
        }
    }

    fun retry() {
        val id = opened ?: return
        bodyError = ""
        run { work { core.retryBody(id) } }
    }

    fun close() {
        opened = null
        reading = null
        bodyError = ""
    }

    /** Un brouillon s'ouvre dans la rédaction, le reste dans la lecture. */
    fun tap(row: Row) {
        when {
            selection.isNotEmpty() -> toggle(row.id)
            view == "drafts" -> write { core.resumeDraft(row.id) }
            else -> open(row.id)
        }
    }

    fun toggle(id: Long) {
        if (!selection.remove(id)) selection += id
    }

    // --- Actions ----------------------------------------------------------------

    fun act(ids: List<Long>, what: String) {
        if (ids.isEmpty()) return
        done(ids, leaves = what !in STAYS && !what.startsWith("label:")) { core.act(ids, what) }
    }

    fun snooze(ids: List<Long>, at: Long) = done(ids, leaves = at != 0L) { core.snooze(ids, at) }

    fun classify(ids: List<Long>, choice: String, always: Boolean) = done(ids, leaves = false) { core.classify(ids, choice, always) }

    fun vip(id: Long) = done(listOf(id), leaves = false) { core.toggleVip(id) }

    private fun done(ids: List<Long>, leaves: Boolean, block: () -> Done) {
        run {
            // La suite de la liste s'ouvre à la place de ce qui part, si l'écran montre les deux.
            val rows = page?.rows.orEmpty()
            val next = if (leaves && opened in ids && wide) {
                val at = rows.indexOfFirst { it.id == opened }
                (rows.drop(at + 1) + rows.take(at.coerceAtLeast(0)).reversed()).firstOrNull { it.id !in ids }?.id
            } else null
            val d = work { block() }
            selection.clear()
            if (leaves && opened in ids) if (next != null) open(next) else close()
            refresh()
            say(d.text, if (d.undo != 0UL) "Annuler" else "") {
                run { work { core.undo(d.undo) }; refresh() }
            }
        }
    }

    /** Vrai quand la liste et la lecture sont côte à côte. */
    var wide = false

    // --- Écriture ---------------------------------------------------------------

    fun write(make: (Core) -> Letter) = run {
        val l = work { make(core) }
        // Un message déjà en cours n'est jamais remplacé en silence.
        writing?.let { keep(it) }
        writing = Writing(l)
    }

    fun compose(to: String = "", subject: String = "", body: String = "", files: List<String> = emptyList()) = write {
        val l = core.newLetter(account, to, subject, body)
        l.copy(files = l.files + files)
    }

    fun answer(id: Long, kind: Reply) = write { core.replyLetter(id, kind, begun[id].orEmpty()).also { begun.remove(id) } }

    /** Brouillon enregistré ici puis sur le serveur. */
    suspend fun keep(w: Writing) {
        if (!w.dirty) return
        w.dirty = false
        val sent = w.letter
        try {
            val id = work { core.saveLetter(sent) }
            w.letter = w.letter.copy(draft = id, draftAccount = sent.account)
            w.state = "Brouillon enregistré"
        } catch (e: io.github.mrp1xel.epistola2.core.Failure) {
            w.dirty = true
            w.state = e.reason()
        }
    }

    fun touched(w: Writing, change: Letter.() -> Letter) {
        w.letter = w.letter.change()
        w.dirty = true
        w.state = ""
        w.saving?.cancel()
        w.saving = viewModelScope.launch {
            delay(3000)
            // Une fois l'écriture commencée, elle va au bout : pas de brouillon en double.
            withContext(kotlinx.coroutines.NonCancellable) { keep(w) }
        }
    }

    fun put(w: Writing) = run {
        w.saving?.cancel()
        w.saving?.join()
        keep(w)
        if (w.dirty) return@run say(w.state)
        if (writing === w) writing = null
        if (w.letter.draft.isNotEmpty()) say("Brouillon enregistré")
        refresh()
    }

    fun discard(w: Writing) = run {
        w.saving?.cancel()
        w.saving?.join()
        work { core.discardLetter(w.letter) }
        if (writing === w) writing = null
        say("Message supprimé")
        refresh()
    }

    fun send(w: Writing, at: Long = 0) = run {
        w.saving?.cancel()
        w.saving?.join()
        val s = work { core.sendLetter(w.letter, at) }
        w.dirty = false
        if (writing === w) writing = null
        sent(s, w.letter)
    }

    fun quick(id: Long, text: String) = run {
        val s = work { core.quickReply(id, text) }
        begun.remove(id)
        sent(s, null)
    }

    private fun sent(s: Sending, letter: Letter?) {
        refresh()
        if (s.delay <= 0) return say(s.text)
        say(s.text, "Annuler", s.delay) {
            run {
                if (!work { core.cancelSend(s.pending) }) return@run say("Trop tard, le message est parti")
                // Le texte revient à l'écran : annuler un envoi, c'est vouloir le corriger.
                if (letter != null) writing = Writing(letter.copy(draft = "")).also { it.dirty = true } else say("Envoi annulé")
                refresh()
            }
        }
    }

    // --- Réglages ---------------------------------------------------------------

    fun set(key: String, value: String) {
        when (key) {
            "theme" -> theme = value
            "density" -> compact = value == "compact"
            "logos" -> logos = value != "off"
            "players" -> players = value
        }
        run { work { core.setSetting(key, value) }; refresh() }
    }

    fun forget(id: Long) = run {
        work { core.removeAccount(id) }
        screens.removeAll { it == Screen.Account(id) }
        if (account == id) choose(0) else refresh()
        say("Compte retiré")
    }

    fun customize(a: AccountInfo) = run { work { core.customizeAccount(a) }; refresh() }

    /** Lit une valeur du cœur pour un écran de réglages. */
    suspend fun <T> ask(block: (Core) -> T): T = work { block(core) }

    // --- Pièces jointes ---------------------------------------------------------

    fun back(): Boolean {
        when {
            screens.isNotEmpty() -> screens.removeAt(screens.lastIndex)
            writing != null -> put(writing!!)
            selection.isNotEmpty() -> selection.clear()
            opened != null -> close()
            searching || search.isNotEmpty() -> { searching = false; find("") }
            view != "inbox" -> go("inbox")
            else -> return false
        }
        return true
    }

    val canBack get() = screens.isNotEmpty() || writing != null || selection.isNotEmpty() || opened != null || searching || search.isNotEmpty() || view != "inbox"

    private companion object {
        const val PAGE = 60
        val STAYS = setOf("flag", "read")
    }
}

/** Ce que seule l'activité peut faire. */
sealed interface Order {
    data class Link(val url: String) : Order
    data class Open(val path: String, val mime: String) : Order
    data class Share(val paths: List<String>, val mime: String) : Order
    data class Save(val path: String, val mime: String) : Order
    data class SaveAll(val paths: List<String>) : Order
}
