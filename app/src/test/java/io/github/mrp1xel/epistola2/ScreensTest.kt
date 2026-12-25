package io.github.mrp1xel.epistola2

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Parcourt l'application avec une boîte fictive. `-Pepistola.captures=<dossier>` garde les images. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w411dp-h891dp-port-xhdpi")
class ScreensTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = System.getProperty("epistola.captures").orEmpty().ifEmpty { return }
        val image = rule.runOnUiThread<Bitmap> {
            // Chaque fenêtre à sa place : l'écran, puis les dialogues et les menus.
            val screen = rule.activity.window.decorView
            Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888).also { b ->
                val canvas = Canvas(b)
                WindowInspector.getGlobalWindowViews().filter { it === screen || it.isShown }.forEach { v ->
                    val at = IntArray(2).also(v::getLocationOnScreen)
                    val p = v.layoutParams as? WindowManager.LayoutParams
                    if (v !== screen && p != null && p.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) {
                        canvas.drawColor(0x99000000.toInt())
                        // Robolectric ne centre pas les dialogues.
                        at[0] = (screen.width - v.width) / 2
                        at[1] = (screen.height - v.height) / 2
                    }
                    canvas.save()
                    canvas.translate(at[0].toFloat(), at[1].toFloat())
                    v.draw(canvas)
                    canvas.restore()
                }
            }
        }
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** L'horloge de Robolectric n'avance pas seule : sans cela, un `delay` de l'écran ne finirait jamais. */
    private fun until(done: () -> Boolean) = rule.waitUntil(20_000) {
        ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
        done()
    }

    private fun await(text: String) = until { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun awaitButton(what: String) = until { rule.onAllNodes(hasContentDescription(what)).fetchSemanticsNodes().isNotEmpty() }
    private val desk get() = androidx.lifecycle.ViewModelProvider(rule.activity)[Desk::class.java]
    private fun ui(block: Desk.() -> Unit) { rule.runOnUiThread { desk.block() }; rule.waitForIdle() }

    private fun start(theme: String = "light") {
        awaitButton("Rechercher")
        ui { set("theme", theme); choose(0); go("inbox"); tab("") }
        until { desk.page?.rows?.isNotEmpty() == true }
    }

    private fun row(match: (io.github.mrp1xel.epistola2.core.Row) -> Boolean) = desk.page!!.rows.first(match)

    @Test
    fun phone() {
        start()
        shot("tel-liste")
        rule.onNodeWithContentDescription("Comptes et dossiers").performClick()
        await("FAVORIS")
        shot("tel-colonne")
        rule.onNodeWithText("Factures").performClick()
        until { desk.view == "invoices" && desk.page != null }
        shot("tel-factures")
        ui { back() }
        assertEquals("inbox", desk.view)

        until { desk.page?.rows?.isNotEmpty() == true }
        val mail = row { it.hasAttachment }
        ui { open(mail.id) }
        until { desk.reading?.ready == true }
        shot("tel-lecture")
        assertTrue(desk.reading!!.files.isNotEmpty())
        rule.onNodeWithContentDescription("Autres actions").performClick()
        rule.waitForIdle()
        shot("tel-menu")
        rule.onNodeWithText("Répondre").performClick()
        until { desk.writing != null }
        shot("tel-reponse")
        rule.onNodeWithContentDescription("Supprimer ce message").performClick()
        rule.onNodeWithText("Supprimer").performClick()
        until { desk.writing == null }
    }

    @Test
    fun selection() {
        start()
        val before = desk.page!!.rows.size
        val r = desk.page!!.rows.take(2)
        rule.onAllNodesWithText(r[0].subject).onFirst().performTouchInput { longClick() }
        ui { toggle(r[1].id) }
        assertEquals(2, desk.selection.size)
        shot("tel-selection")
        rule.onNodeWithContentDescription("Archiver").performClick()
        until { desk.page!!.rows.size == before - 2 }
        await("Annuler")
        rule.onNodeWithText("Annuler").performClick()
        until { desk.page!!.rows.size == before }
    }

    @Test
    fun search() {
        start()
        rule.onNodeWithContentDescription("Rechercher").performClick()
        ui { find("has:attachment") }
        until { desk.page?.rows?.isNotEmpty() == true }
        assertTrue(desk.page!!.rows.all { it.hasAttachment })
        shot("tel-recherche")
        rule.onNodeWithContentDescription("Filtres de recherche").performClick()
        await("Expéditeur")
        shot("tel-filtres")
    }

    @Test
    fun asks() {
        start()
        val m = row { it.category.isNotEmpty() }
        for ((name, a) in listOf("deplacer" to Ask.Move(listOf(m.id), m.account), "etiqueter" to Ask.Tag(listOf(m.id)), "rappel" to Ask.Snooze(listOf(m.id)), "classer" to Ask.Classify(listOf(m.id), m.fromAddr))) {
            ui { ask = a }
            Thread.sleep(400)
            shot("tel-$name")
        }
        ui { ask = null; compose("claire@exemple.test", "Bonjour", "Un petit mot.") }
        until { desk.writing != null }
        shot("tel-redaction")
    }

    @Test
    fun settings() {
        start()
        val a = desk.nav.accounts.first().id
        val all = listOf("reglages" to Screen.Settings()) + listOf("look", "alerts", "writing", "privacy", "sorting", "sync").map { it to Screen.Settings(it) } +
            listOf("compte" to Screen.Account(a), "toutes" to Screen.Account(0), "ajouter" to Screen.AddAccount, "dossiers" to Screen.Folders(0), "programmes" to Screen.Scheduled, "aide" to Screen.Help(), "apropos" to Screen.About)
        for ((name, s) in all) {
            ui { screens.clear(); screens += s }
            Thread.sleep(300)
            shot("tel-$name")
        }
        ui { back() }
        assertTrue(desk.screens.isEmpty())
    }

    @Test
    fun googleAccountComesFirst() {
        start()
        ui { screens += Screen.AddAccount }
        await("Se connecter avec Google")
        await("Ou avec une adresse et un mot de passe")
        assertEquals("aucun jeton : rien à réessayer", false, Google.refused("moi@gmail.test"))
    }

    @Test
    @Config(qualifiers = "fr-w1280dp-h800dp-land-hdpi")
    fun tablet() {
        start()
        shot("tab-liste")
        ui { open(row { it.hasAttachment }.id) }
        until { desk.reading?.ready == true }
        shot("tab-lecture")
        ui { compose("claire@exemple.test", "Bonjour", "Un petit mot.") }
        until { desk.writing != null }
        shot("tab-redaction")
        ui { discard(writing!!) }
        until { desk.writing == null }
        ui { screens += Screen.Settings() }
        shot("tab-reglages")
        ui { screens.clear(); set("theme", "dark") }
        shot("tab-sombre")
    }

    @Test
    @Config(qualifiers = "fr-w800dp-h1280dp-port-hdpi")
    fun smallTablet() {
        start("dark")
        ui { open(row { it.hasAttachment }.id) }
        until { desk.reading?.ready == true }
        shot("tab-portrait-sombre")
    }

    companion object {
        @BeforeClass @JvmStatic
        fun demo() {
            App.testing = true
            Mailbox.demo = true
        }
    }
}
