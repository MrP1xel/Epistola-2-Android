package io.github.mrp1xel.epistola2

import android.app.Application
import android.system.Os
import android.util.Base64
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import io.github.mrp1xel.epistola2.core.Core
import io.github.mrp1xel.epistola2.core.Event
import io.github.mrp1xel.epistola2.core.Link
import io.github.mrp1xel.epistola2.core.Listener
import java.io.File
import java.security.KeyStore
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        app = this
        Notices.channels(this)
        if (!testing) ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                Mailbox.visible = true
                Mailbox.scope.launch { Mailbox.hold("écran") }
            }

            override fun onStop(owner: LifecycleOwner) {
                Mailbox.visible = false
                Mailbox.scope.launch {
                    Mailbox.release("écran")
                    Background.plan(this@App)
                }
            }
        })
    }

    companion object {
        lateinit var app: App
            private set

        /** Les tests ouvrent eux-mêmes une boîte de démonstration. */
        var testing = false
    }
}

/** Le cœur Rust, unique pour toute l'application, et ce qu'il annonce. */
object Mailbox {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val events = MutableSharedFlow<Event>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** État de la connexion de chaque compte. */
    val links = MutableStateFlow<Map<Long, Pair<Link, String>>>(emptyMap())

    @Volatile var visible = false

    /** Boîtes fictives, pour l'aide et les tests. */
    @Volatile var demo = false

    val core: Core by lazy { open() }

    private val holders = mutableSetOf<String>()

    private fun open(): Core {
        val app = App.app
        // Lu par le cœur à sa première connexion : `trust` remplit ce fichier avant.
        if (!demo) Os.setenv("SSL_CERT_FILE", File(app.noBackupFilesDir, AUTHORITIES).path, true)
        val name = if (demo) "demo" else "mail"
        val core = Core.open(File(app.noBackupFilesDir, name).path, File(app.cacheDir, "mail").path, Vault(app), object : Listener {
            override fun onEvent(event: Event) = hear(event)
        }, demo)
        core.clean()
        return core
    }

    private fun hear(e: Event) {
        when (e) {
            is Event.State -> {
                links.update { it + (e.account to (e.state to e.detail)) }
                if (e.state == Link.AUTH_ERROR) scope.launch { renew(e.account) }
            }
            is Event.NewMail -> scope.launch { Notices.arrived(App.app, e.ids, reminder = false) }
            is Event.Changed -> Notices.tidy(App.app)
            else -> Unit
        }
        events.tryEmit(e)
    }

    /** Un jeton Google périmé ou retiré se remplace sans déranger personne. */
    private fun renew(account: Long) {
        val a = core.navigation(0).accounts.find { it.id == account && it.google } ?: return
        if (Google.refused(a.address)) core.syncNow()
    }

    /** La relève tourne tant que quelqu'un en a besoin : l'écran, une tâche de fond ou la surveillance. */
    @Synchronized
    fun hold(who: String) {
        holders += who
        runCatching { trust(); core.start() }.onFailure { events.tryEmit(Event.Notice(it.reason())) }
    }

    @Synchronized
    fun release(who: String) {
        holders -= who
        if (holders.isEmpty()) {
            core.stop()
            links.value = emptyMap()
        }
    }

    /**
     * Donne au cœur les autorités reconnues par Android, avant toute connexion.
     * Les relire toutes est long : le fichier sert plusieurs jours et se renouvelle en arrière-plan.
     */
    fun trust() {
        if (demo) return
        val pem = File(App.app.noBackupFilesDir, AUTHORITIES)
        synchronized(AUTHORITIES) { if (!pem.exists()) export(pem) }
        if (System.currentTimeMillis() - pem.lastModified() > 3 * 86_400_000L && !renewing) {
            renewing = true
            scope.launch { runCatching { export(pem) } }
        }
    }

    @Volatile private var renewing = false

    /** Seulement les autorités du système : celles que l'on ajoute soi-même n'en sont pas. */
    private fun export(pem: File) {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }
        val issuers = factory.trustManagers.filterIsInstance<X509TrustManager>().first().acceptedIssuers
        val part = File(pem.path + ".part")
        part.bufferedWriter().use { out ->
            for (cert in issuers) {
                out.write("-----BEGIN CERTIFICATE-----\n")
                out.write(Base64.encodeToString(cert.encoded, Base64.DEFAULT))
                out.write("-----END CERTIFICATE-----\n")
            }
        }
        check(issuers.isNotEmpty() && part.renameTo(pem)) { "Les certificats du téléphone sont illisibles" }
    }

    private const val AUTHORITIES = "autorites.pem"
}

/** Raison lisible d'un échec, sans le nom technique de l'exception. */
fun Throwable.reason() = message?.removePrefix("message=")?.takeIf { it.isNotBlank() } ?: "Une erreur est survenue"
