package io.github.mrp1xel.epistola2

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.net.MailTo
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val desk: Desk by viewModels()
    private var toSave: List<String> = emptyList()

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val save = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@registerForActivityResult
        val from = toSave.firstOrNull() ?: return@registerForActivityResult
        copy(listOf(from to { uri }))
    }
    private val saveAll = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@registerForActivityResult
        val dir = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))
        copy(toSave.map { p -> p to { android.provider.DocumentsContract.createDocument(contentResolver, dir, mime(p), File(p).name) } })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Réservé aux essais : la version publiée ignore cette option.
        if (BuildConfig.DEBUG && intent.getBooleanExtra("demo", false)) Mailbox.demo = true
        toSave = savedInstanceState?.getStringArrayList(SAVING).orEmpty()
        setContent {
            val dark = isDark(desk.theme)
            // La barre de rédaction est rouge dans les deux thèmes.
            val light = !dark && desk.writing == null
            SideEffect {
                val style = if (!light) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(style, style)
            }
            LaunchedEffect(dark) { desk.paper(dark) }
            EpistolaTheme(dark) { Epistola(desk) }
        }
        lifecycleScope.launch { desk.orders.collect(::obey) }
        lifecycleScope.launch {
            Mailbox.events // Le cœur s'ouvre hors du fil de l'écran, par le premier appel de `Desk`.
            while (!desk.ready) { if (desk.broken.isNotEmpty()) return@launch; delay(50) }
            withContext(Dispatchers.IO) { Background.watch(this@MainActivity) }
        }
        if (savedInstanceState == null) take(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(SAVING, ArrayList(toSave))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    override fun onStart() {
        super.onStart()
        if (desk.ready) {
            desk.run { desk.ask { it.wakeReminders() } }
            desk.refresh()
        }
    }

    override fun onStop() {
        super.onStop()
        // Android peut fermer l'application à tout moment une fois cachée.
        desk.writing?.let { w -> desk.run { desk.keep(w) } }
    }

    /** Notification touchée, lien mailto, fichiers partagés depuis une autre application. */
    private fun take(intent: Intent) {
        lifecycleScope.launch {
            while (!desk.ready) { if (desk.broken.isNotEmpty()) return@launch; delay(50) }
            if (Build.VERSION.SDK_INT >= 33 && !Notices.allowed(this@MainActivity) && desk.nav.accounts.isNotEmpty()) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            when (intent.action) {
                OPEN -> intent.getLongExtra(MESSAGE, 0).takeIf { it > 0 }?.let {
                    desk.screens.clear()
                    desk.open(it)
                }
                Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> {
                    val m = intent.dataString?.takeIf { it.startsWith("mailto:", true) }?.let { runCatching { MailTo.parse(it) }.getOrNull() } ?: return@launch
                    write(m.to.orEmpty(), m.subject.orEmpty(), m.body.orEmpty(), emptyList())
                }
                Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                    val uris = if (intent.action == Intent.ACTION_SEND) listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                    else androidx.core.content.IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                    val files = withContext(Dispatchers.IO) { uris.mapNotNull { bring(this@MainActivity, it) } }
                    if (files.size < uris.size) desk.say("Un fichier n'a pas pu être lu")
                    write(intent.getStringArrayExtra(Intent.EXTRA_EMAIL)?.joinToString(", ").orEmpty(), intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty(), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty(), files)
                }
            }
        }
    }

    private fun write(to: String, subject: String, body: String, files: List<String>) {
        if (desk.nav.accounts.isEmpty()) return desk.say("Ajoute d'abord un compte")
        desk.screens.clear()
        desk.compose(to, subject, body, files)
    }

    private fun obey(o: Order) {
        try {
            when (o) {
                is Order.Link -> {
                    val uri = o.url.toUri()
                    when (uri.scheme?.lowercase()) {
                        "http", "https", "tel" -> startActivity(Intent(Intent.ACTION_VIEW, uri))
                        "mailto" -> runCatching { MailTo.parse(o.url) }.getOrNull()?.let { write(it.to.orEmpty(), it.subject.orEmpty(), it.body.orEmpty(), emptyList()) }
                        else -> desk.say("Ce lien n'est pas pris en charge")
                    }
                }
                is Order.Open -> startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri(o.path), type(o.path, o.mime)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                is Order.Share -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type(o.paths[0], o.mime)).putExtra(Intent.EXTRA_STREAM, uri(o.paths[0])).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
                is Order.Save -> {
                    toSave = listOf(o.path)
                    save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type(o.path, o.mime)).putExtra(Intent.EXTRA_TITLE, File(o.path).name))
                }
                is Order.SaveAll -> { toSave = o.paths; saveAll.launch(null) }
            }
        } catch (_: ActivityNotFoundException) {
            desk.say("Aucune application ne sait ouvrir ceci")
        }
    }

    private fun uri(path: String) = FileProvider.getUriForFile(this, "$packageName.files", File(path))
    private fun mime(path: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(File(path).extension.lowercase()) ?: "application/octet-stream"
    private fun type(path: String, said: String) = mime(path).takeIf { it != "application/octet-stream" } ?: said.ifEmpty { "application/octet-stream" }

    private fun copy(files: List<Pair<String, () -> Uri?>>) = desk.run {
        val ok = withContext(Dispatchers.IO) {
            files.count { (path, target) -> runCatching { contentResolver.openOutputStream(target()!!, "wt")!!.use { out -> File(path).inputStream().use { it.copyTo(out) } } }.isSuccess }
        }
        desk.say(if (ok < files.size) "${files.size - ok} fichier(s) non enregistré(s)" else if (ok > 1) "$ok fichiers enregistrés" else "Fichier enregistré")
    }

    companion object {
        const val OPEN = "io.github.mrp1xel.epistola2.OPEN"
        const val MESSAGE = "message"
        private const val SAVING = "saving"
    }
}

/** Un, deux ou trois panneaux selon la largeur : téléphone, petite tablette, grande tablette. */
@Composable
fun Epistola(desk: Desk) = BoxWithConstraints(Modifier.fillMaxSize().background(paper.bar)) {
    val two = maxWidth >= 640.dp
    val three = maxWidth >= 1000.dp
    val width = maxWidth
    SideEffect { desk.wide = two }
    if (desk.broken.isNotEmpty()) return@BoxWithConstraints Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { Text("Le courrier ne s'ouvre pas : ${desk.broken}") }
    if (!desk.ready) return@BoxWithConstraints Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = paper.wax) }

    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val back = { desk.back(); Unit }
    BackHandler(desk.canBack, back)
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    @Composable
    fun panes(menu: (() -> Unit)?) = Row(Modifier.fillMaxSize().background(paper.bar).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
        val opened = desk.opened != null
        if (three) {
            Sidebar(desk, Modifier.width(284.dp).fillMaxHeight().background(paper.side).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {}
            VerticalDivider(color = paper.line)
        }
        // La liste prend toute la place quand rien n'est ouvert.
        if (two || !opened) Box(if (opened) Modifier.width(if (three) 390.dp else width * .42f) else Modifier.weight(1f)) {
            ListPane(desk, Modifier.fillMaxSize(), menu)
            if (desk.selection.isEmpty() && desk.nav.accounts.isNotEmpty()) ExtendedFloatingActionButton(
                { desk.compose() }, Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(16.dp), containerColor = paper.wax, contentColor = paper.onWax,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(R.drawable.ic_edit, size = 20.dp); Text("Nouveau", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            }
        }
        if (opened) {
            if (two) VerticalDivider(color = paper.line)
            Reader(desk, Modifier.weight(1f).fillMaxHeight(), alone = !two)
        }
    }

    if (three) panes(null) else ModalNavigationDrawer(
        { ModalDrawerSheet(drawer, Modifier.widthIn(max = 320.dp), drawerContainerColor = paper.side) { Sidebar(desk, Modifier.fillMaxSize()) { scope.launch { drawer.close() } } } },
        drawerState = drawer, gesturesEnabled = drawer.isOpen || desk.opened == null && desk.writing == null && desk.screens.isEmpty(),
    ) { panes { scope.launch { drawer.open() } } }

    desk.writing?.let { WritePane(desk, it, two) }
    when (val s = desk.screens.lastOrNull()) {
        Screen.AddAccount -> AddAccountSheet(desk, two, back)
        is Screen.Account -> androidx.compose.runtime.key(s.id) { AccountSheet(desk, s.id, two, back) }
        is Screen.Settings -> androidx.compose.runtime.key(s.page) { SettingsSheet(desk, s.page, two, back) }
        Screen.Scheduled -> ScheduledSheet(desk, two, back)
        is Screen.Folders -> FoldersSheet(desk, s.account, two, back)
        is Screen.Help -> androidx.compose.runtime.key(s.chapter) { HelpSheet(desk, s.chapter, two, back) }
        Screen.About -> AboutSheet(desk, two, back)
        null -> Unit
    }
    Asked(desk)

    val bar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        desk.said.collect { t ->
            // La plus récente remplace la précédente.
            bar.currentSnackbarData?.dismiss()
            scope.launch {
                val gone = launch { delay(t.seconds * 1000); bar.currentSnackbarData?.dismiss() }
                if (bar.showSnackbar(t.text, t.action.ifEmpty { null }, duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed) t.run()
                gone.cancel()
            }
        }
    }
    SnackbarHost(bar, Modifier.align(Alignment.BottomCenter).systemBarsPadding().imePadding().padding(bottom = 72.dp).widthIn(max = 560.dp)) { Snackbar(it) }
}
