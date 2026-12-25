package io.github.mrp1xel.epistola2

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Accès aux boîtes Gmail par les services Google du téléphone.
 *
 * Google garde l'autorisation. Epistola ne reçoit qu'un jeton d'une heure, redemandé à chaque connexion et jamais écrit.
 * Google reconnaît l'application à son identifiant et à sa clé de signature : aucun secret n'est dans le code.
 */
object Google {
    /** Début du nom que le cœur donne au coffre pour ces comptes. Le même que dans `rust/src/lib.rs`. */
    const val PREFIX = "google:"
    private const val TYPE = "com.google"
    private const val MAIL = "https://mail.google.com/"
    private const val PAUSE = 10 * 60_000L

    /** Dernier jeton donné pour chaque adresse. */
    private val given = mutableMapOf<String, String>()
    private val retried = mutableMapOf<String, Long>()

    fun available(context: Context) = App.testing || GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    /** Fenêtre d'Android qui liste les comptes Google du téléphone, et permet d'en ajouter un. */
    fun chooser() = AccountManager.newChooseAccountIntent(null, null, arrayOf(TYPE), null, null, null, null)

    private fun client() = Identity.getAuthorizationClient(App.app)

    /** Bloquant : jamais depuis le fil de l'écran. */
    fun authorize(address: String): AuthorizationResult = try {
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(MAIL))).setAccount(Account(address, TYPE)).build()
        Tasks.await(client().authorize(request), 20, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    /** Vrai si l'utilisateur a bien accordé l'accès au courrier. */
    fun granted(r: AuthorizationResult) = r.accessToken != null && MAIL in r.grantedScopes

    /** Jeton du moment, demandé par le cœur à chaque connexion. Rien : Google veut revoir l'utilisateur. */
    fun token(address: String): String? = try {
        val r = authorize(address)
        val token = r.accessToken.takeIf { !r.hasResolution() && granted(r) }
        synchronized(given) { if (token != null) given[address] = token else given -= address }
        token
    } catch (e: Exception) {
        Log.w("Epistola", "jeton Google indisponible : ${(e as? ApiException)?.statusCode ?: e.javaClass.simpleName}")
        // Souvent une coupure. Avec l'ancien jeton, le cœur constate lui-même la coupure et réessaie plus tard ;
        // sans rien, il croirait l'accès refusé et s'arrêterait. Un jeton périmé passe ensuite par `refused`.
        synchronized(given) { given.getOrPut(address) { "aucun" } }
    }

    /** Le serveur a refusé ce compte. Vrai s'il faut réessayer, avec un jeton neuf. */
    fun refused(address: String): Boolean {
        val old = synchronized(given) {
            val now = System.currentTimeMillis()
            if (now - (retried[address] ?: 0) < PAUSE) return false
            val token = given.remove(address) ?: return false
            retried[address] = now
            token
        }
        runCatching { Tasks.await(client().clearToken(ClearTokenRequest.builder().setToken(old).build()), 20, TimeUnit.SECONDS) }
        return true
    }

    fun forget(address: String) = synchronized(given) { given -= address; retried -= address; Unit }

    /** Raison à montrer, ou rien si l'utilisateur a seulement fermé la fenêtre. */
    fun reason(e: Throwable): String {
        val code = (e as? ApiException)?.statusCode ?: return "Google ne répond pas. Vérifie la connexion, puis réessaie."
        return when (code) {
            CommonStatusCodes.CANCELED -> ""
            CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT -> "Google ne répond pas. Vérifie la connexion, puis réessaie."
            else -> "Google refuse cette connexion (code $code). Si c'est la première, l'application n'est peut-être pas encore déclarée chez Google : voir « Gmail » dans l'aide."
        }
    }
}

/**
 * Connexion à Google, étape par étape. L'action rendue reçoit l'adresse, ou rien pour laisser choisir un compte.
 * `done` reçoit l'adresse autorisée, ou une raison d'échec, vide si l'utilisateur a renoncé.
 */
@Composable
fun rememberGoogle(desk: Desk, done: (address: String?, reason: String) -> Unit): (String?) -> Unit {
    val context = LocalContext.current
    val finish by rememberUpdatedState(done)
    // Android peut recréer l'écran pendant que la fenêtre de Google est devant.
    var asked by rememberSaveable { mutableStateOf("") }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK && r.data == null) return@rememberLauncherForActivityResult finish(null, "")
        try {
            val ok = Google.granted(Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(r.data))
            if (ok) finish(asked, "") else finish(null, "Epistola a besoin de l'accès à Gmail pour lire et envoyer ton courrier.")
        } catch (e: ApiException) {
            finish(null, Google.reason(e))
        }
    }
    val authorize = { address: String ->
        asked = address
        desk.run {
            try {
                val r = withContext(Dispatchers.IO) { Google.authorize(address) }
                val window = r.pendingIntent
                when {
                    r.hasResolution() && window != null -> consent.launch(IntentSenderRequest.Builder(window.intentSender).build())
                    Google.granted(r) -> finish(address, "")
                    else -> finish(null, "Epistola a besoin de l'accès à Gmail pour lire et envoyer ton courrier.")
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                finish(null, Google.reason(e))
            }
        }
        Unit
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val name = r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
        if (r.resultCode == Activity.RESULT_OK && name != null) authorize(name) else finish(null, "")
    }
    return { address -> if (address == null) choose.launch(Google.chooser()) else authorize(address) }
}
