//! Pont entre le cœur d'Epistola et l'application Android.
//!
//! Kotlin garde l'état de navigation et dessine ; tout ce qui touche au courrier passe par `Core`.

mod folders;
mod letters;
mod reading;
#[cfg(test)]
mod tests;
mod types;

pub use folders::FolderChange;
pub use letters::Reply;
pub use types::*;

use epistola_core::{Account, AccountState, Address, AuthKind, Category, FolderRole, MessageId, Security, Signature, SmartMailbox, View, text};
use epistola_store::{Action, ListQuery, NewAccount, Only, Sort, Store, Target, now};
use epistola_sync::{Engine, Scanner, Secrets, SyncEvent, Vault};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex, MutexGuard};

uniffi::setup_scaffolding!();

struct Bridge(Arc<dyn SecretVault>);

impl Vault for Bridge {
    fn get(&self, key: &str) -> std::result::Result<Option<String>, String> {
        Ok(self.0.get(key.to_owned()))
    }
    fn set(&self, key: &str, secret: &str) -> std::result::Result<(), String> {
        if self.0.set(key.to_owned(), secret.to_owned()) { Ok(()) } else { Err("le coffre du téléphone a refusé le mot de passe".into()) }
    }
    fn delete(&self, key: &str) -> std::result::Result<(), String> {
        self.0.delete(key.to_owned());
        Ok(())
    }
}

#[derive(uniffi::Object)]
pub struct Core {
    store: Mutex<Store>,
    engine: Mutex<Option<Engine>>,
    scanner: Mutex<Option<Scanner>>,
    secrets: Secrets,
    data: PathBuf,
    cache: PathBuf,
    listener: Arc<dyn Listener>,
    undo: Mutex<(u64, HashMap<u64, epistola_store::Undo>)>,
    demo: bool,
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    // Une panique passée ne rend pas la base incohérente : SQLite garde ses propres garanties.
    m.lock().unwrap_or_else(|e| e.into_inner())
}

fn some(id: i64) -> Option<i64> {
    (id != 0).then_some(id)
}

fn view_of(key: &str) -> View {
    match key.strip_prefix("label:") {
        Some(name) => View::Label(name.to_owned()),
        None => View::FOLDERS.into_iter().chain(View::SMART).find(|v| v.key() == key).unwrap_or(View::Inbox),
    }
}

pub(crate) fn plural(n: usize) -> &'static str {
    if n > 1 { "s" } else { "" }
}

fn event(e: SyncEvent) -> Option<Event> {
    Some(match e {
        SyncEvent::State(account, state) => {
            let (state, detail) = match state {
                AccountState::Connecting => (Link::Connecting, String::new()),
                AccountState::Syncing => (Link::Syncing, String::new()),
                AccountState::Connected => (Link::Connected, String::new()),
                AccountState::Offline(e) => (Link::Offline, e),
                AccountState::AuthError(e) => (Link::AuthError, e),
            };
            Event::State { account, state, detail }
        }
        SyncEvent::Changed | SyncEvent::Scanned(_) => Event::Changed,
        SyncEvent::NewMail(ids) => Event::NewMail { ids },
        SyncEvent::BodyReady(id) => Event::BodyReady { id },
        SyncEvent::BodyFailed(id, reason) => Event::BodyFailed { id, reason },
        SyncEvent::ActionFailed(text) => Event::Notice { text },
        SyncEvent::Antivirus(_) | SyncEvent::Threat(..) => return None,
    })
}

/// Suite du journal dans celui du téléphone.
fn log_to_system() {
    #[cfg(target_os = "android")]
    {
        use tracing_subscriber::prelude::*;
        // Déjà installé si l'application rouvre son cœur.
        let _ = tracing_subscriber::registry().with(paranoid_android::layer("Epistola")).with(tracing_subscriber::filter::LevelFilter::INFO).try_init();
    }
}

#[uniffi::export]
impl Core {
    /// `demo` : boîtes fictives, sans réseau.
    #[uniffi::constructor]
    pub fn open(data: String, cache: String, vault: Arc<dyn SecretVault>, listener: Arc<dyn Listener>, demo: bool) -> Result<Arc<Self>> {
        log_to_system();
        let (data, cache) = (PathBuf::from(data), PathBuf::from(cache));
        std::fs::create_dir_all(&data)?;
        std::fs::create_dir_all(&cache)?;
        let mut store = Store::open(&data.join("epistola.db"))?;
        if demo && store.accounts()?.is_empty() {
            epistola_demo::fill(&mut store, &data)?;
        }
        Ok(Arc::new(Self {
            store: Mutex::new(store),
            engine: Mutex::default(),
            scanner: Mutex::default(),
            secrets: if demo { Secrets::Memory(Arc::default()) } else { Secrets::Vault(Arc::new(Bridge(vault))) },
            data,
            cache,
            listener,
            undo: Mutex::default(),
            demo,
        }))
    }

    // --- Relève ------------------------------------------------------------

    /// Relève et écoute les boîtes jusqu'à `stop`. Sans effet si c'est déjà le cas.
    pub fn start(&self) -> Result<()> {
        if self.demo {
            return Ok(());
        }
        let mut engine = lock(&self.engine);
        if engine.is_none() {
            let store = self.store().reopen()?;
            let l = self.listener.clone();
            *engine = Some(Engine::start(store, self.cache.clone(), self.secrets.clone(), move |e| {
                if let Some(e) = event(e) {
                    l.on_event(e);
                }
            })?);
            // Sans antivirus sur Android, il relève encore les signes de danger des fichiers.
            let store = self.store().reopen()?;
            let l = self.listener.clone();
            *lock(&self.scanner) = Some(Scanner::start(store, move |e| {
                if matches!(e, SyncEvent::Scanned(_)) {
                    l.on_event(Event::Changed);
                }
            })?);
        }
        Ok(())
    }

    pub fn stop(&self) {
        lock(&self.scanner).take();
        let engine = lock(&self.engine).take();
        drop(engine);
    }

    pub fn sync_now(&self) {
        if let Some(e) = lock(&self.engine).as_ref() {
            e.sync_now();
        }
    }

    /// Quand réveiller l'application : 0 si rien n'attend, une date passée s'il y a du travail tout de suite.
    pub fn next_wake(&self) -> Result<i64> {
        let mut s = self.store();
        let mut next = s.next_reminder()?;
        for a in s.accounts()? {
            if s.next_pending(a.id)?.is_some() {
                return Ok(now());
            }
            next = next.into_iter().chain(s.next_send_at(a.id)?).min();
        }
        Ok(next.unwrap_or(0))
    }

    /// Rappels arrivés à échéance, remis en réception.
    pub fn wake_reminders(&self) -> Result<Vec<i64>> {
        let due = self.store().wake_reminders()?;
        if !due.is_empty() {
            self.push();
        }
        Ok(due)
    }

    /// Ce qu'il faut annoncer pour ces messages, selon les réglages.
    pub fn notices(&self, ids: Vec<i64>, reminder: bool) -> Result<Vec<Notice>> {
        let s = self.store();
        let mode = s.setting("notify")?.unwrap_or_else(|| "all".into());
        let wanted = |r: &epistola_store::MessageRow| reminder || mode == "all" || r.is_vip || r.category == Some(Category::Primary);
        if mode == "none" && !reminder {
            return Ok(Vec::new());
        }
        Ok(ids
            .into_iter()
            .filter_map(|id| s.message(id).ok())
            .filter(|m| !m.row.is_read && wanted(&m.row))
            .map(|m| Notice {
                id: m.row.id,
                account: m.row.account_id,
                who: m.row.from.display().to_owned(),
                subject: if m.row.subject.is_empty() { "(sans objet)".into() } else { m.row.subject },
                snippet: text::tidy(&m.row.snippet).0,
            })
            .collect())
    }

    /// Parmi ces messages, ceux qui attendent encore d'être lus.
    pub fn still_unread(&self, ids: Vec<i64>) -> Vec<i64> {
        let s = self.store();
        ids.into_iter().filter(|id| s.message(*id).is_ok_and(|m| !m.row.is_read)).collect()
    }

    // --- Colonne et liste --------------------------------------------------

    pub fn navigation(&self, account: i64) -> Result<Navigation> {
        let s = self.store();
        let counts = s.counts(some(account))?;
        let accounts = s.accounts()?.iter().map(|a| info(a, counts.inbox_by_account.get(&a.id).copied().unwrap_or(0))).collect();
        let item = |v: &View, color: &str| NavItem {
            key: v.key(),
            title: v.title(),
            count: match v {
                View::Label(name) => counts.labels.iter().find(|l| l.0 == *name).map_or(0, |l| l.2),
                // Un total d'archives n'appelle aucune action.
                View::Archive => 0,
                v => counts.views.get(v).copied().unwrap_or(0),
            },
            color: color.to_owned(),
        };
        let keys = s.favourites(some(account))?;
        let chosen = |v: &View| match &keys {
            Some(k) => *v == View::Inbox || k.contains(&v.key()),
            None => View::FOLDERS.contains(v),
        };
        // Aucun antivirus ne tourne sur Android : « Menaces » serait toujours vide.
        let smart = || View::SMART.iter().filter(|v| **v != View::Threats);
        let labels: Vec<_> = counts.labels.iter().map(|(n, c, _)| (View::Label(n.clone()), c.as_str())).collect();
        let fixed = View::FOLDERS.iter().chain(smart()).map(|v| (v.clone(), ""));
        Ok(Navigation {
            accounts,
            favourites: fixed.chain(labels.iter().cloned()).filter(|(v, _)| chosen(v)).map(|(v, c)| item(&v, c)).collect(),
            smart: smart().filter(|v| !chosen(v)).map(|v| item(v, "")).collect(),
            labels: labels.iter().filter(|(v, _)| !chosen(v)).map(|(v, c)| item(v, c)).collect(),
            others: View::FOLDERS.iter().filter(|v| !chosen(v)).map(|v| item(v, "")).collect(),
            searches: s.searches()?.into_iter().map(|(name, query)| SavedSearch { name, query }).collect(),
            scheduled: s.scheduled()?.len() as u32,
            unread: counts.inbox_by_account.values().sum(),
        })
    }

    pub fn list(&self, q: Query) -> Result<Page> {
        let s = self.store();
        let view = view_of(&q.view);
        let search = q.search.trim().to_owned();
        let account = some(q.account);
        let inbox = view == View::Inbox && search.is_empty();
        let sort = Sort::ALL.iter().find(|x| x.1 == q.sort).map_or(Sort::Newest, |x| x.0);
        let only = Only { unread: q.unread, attachment: q.attachment, flagged: q.flagged };
        let limit = q.limit.max(1) as usize;
        let rows = s.list(&ListQuery { account, view: view.clone(), category: Category::parse(&q.category).filter(|_| inbox), search: search.clone(), limit, sort, only })?;
        let more = rows.len() == limit;
        let accounts = s.accounts()?;
        let place = account.and_then(|id| accounts.iter().find(|a| a.id == id)).map_or("toutes les boîtes".to_owned(), |a| a.address.clone());
        let filter: Vec<&str> = [(only.unread, "non lus"), (only.attachment, "avec pièce jointe"), (only.flagged, "signalés")].iter().filter(|f| f.0).map(|f| f.1).collect();
        let place = if filter.is_empty() { place } else { format!("filtre : {} · {place}", filter.join(", ")) };
        let subtitle = if !search.is_empty() {
            format!("{}{} résultat{} · {place}", rows.len(), if more { "+" } else { "" }, plural(rows.len()))
        } else if matches!(view, View::Inbox | View::Unread) {
            let n = s.count(account, &view, true)?;
            // Un historique incomplet doit se voir, pas se deviner.
            let absent = if inbox { s.inbox_absent(account)? } else { 0 };
            let absent = if absent > 0 { format!("{absent} à télécharger · ") } else { String::new() };
            format!("{n} non lu{} · {absent}{place}", plural(n as usize))
        } else {
            place
        };
        let empty = match &view {
            _ if accounts.is_empty() => "Ajoute un compte pour commencer",
            _ if only.any() => "Aucun message avec ce filtre",
            _ if !search.is_empty() => "Aucun résultat",
            View::Inbox => "Rien ici, le bureau est propre",
            _ => "Aucun message",
        };
        let tabs = if inbox {
            let counts = s.counts(account)?.categories;
            let mut tabs = vec![Tab { key: String::new(), title: "Tout".into(), unread: 0 }];
            tabs.extend(Category::ALL.iter().map(|c| Tab { key: c.as_str().into(), title: c.label().into(), unread: counts.get(c).copied().unwrap_or(0) }));
            tabs
        } else {
            Vec::new()
        };
        Ok(Page {
            title: if search.is_empty() { view.title() } else { "Recherche".into() },
            subtitle,
            empty: empty.into(),
            tabs,
            rows: reading::rows(rows, &view, sort),
            more,
        })
    }

    pub fn sorts(&self) -> Vec<Choice> {
        Sort::ALL.iter().map(|s| Choice { key: s.1.into(), title: s.2.into() }).collect()
    }

    pub fn save_search(&self, name: String, query: String) -> Result<()> {
        // Sans texte, la recherche est retirée.
        Ok(self.store().save_search(&name, Some(query.as_str()).filter(|q| !q.is_empty()))?)
    }

    // --- Gestes ------------------------------------------------------------

    /// `archive`, `trash`, `spam`, `inbox`, `flag`, `read`, `delete`, `folder:<id>` ou `label:<nom>`.
    pub fn act(&self, ids: Vec<i64>, what: String) -> Result<Done> {
        let rows: Vec<_> = {
            let s = self.store();
            ids.iter().filter_map(|id| s.message(*id).ok()).collect()
        };
        let n = rows.len();
        if n == 0 {
            return Ok(Done { text: String::new(), undo: 0 });
        }
        let say = |one: &str, many: &str| if n == 1 { one.to_owned() } else { format!("{n} {many}") };
        let (action, text) = match what.as_str() {
            "archive" => (Action::Move(Target::Archive), say("Message archivé", "messages archivés")),
            "trash" => (Action::Move(Target::Trash), say("Message mis à la corbeille", "messages mis à la corbeille")),
            "spam" => (Action::Move(Target::Spam), say("Message classé en Pourriel", "messages classés en Pourriel")),
            "inbox" => (Action::Move(Target::Inbox), say("Message remis en réception", "messages remis en réception")),
            "delete" => (Action::DeleteForever, say("Message supprimé", "messages supprimés")),
            // Tout le lot prend le même état : signalé si l'un ne l'est pas.
            "flag" => (Action::SetFlagged(rows.iter().any(|m| !m.row.is_flagged)), String::new()),
            "read" => (Action::SetRead(rows.iter().any(|m| !m.row.is_read)), String::new()),
            other => {
                if let Some(id) = other.strip_prefix("folder:").and_then(|i| i.parse().ok()) {
                    (Action::Move(Target::Folder(id)), say("Message déplacé", "messages déplacés"))
                } else if let Some(name) = other.strip_prefix("label:") {
                    let add = rows.iter().any(|m| !m.labels.iter().any(|l| l == name));
                    (Action::Label { name: name.to_owned(), add }, format!("Étiquette {name} {}", if add { "ajoutée" } else { "retirée" }))
                } else {
                    return Err(Failure::Message(format!("geste inconnu : {other}")));
                }
            }
        };
        self.apply(&ids, &action, text)
    }

    /// `at` à 0 annule le rappel.
    pub fn snooze(&self, ids: Vec<i64>, at: i64) -> Result<Done> {
        let text = if at == 0 { "Rappel annulé".into() } else { format!("Rappel {}", text::full_time(at, now())) };
        self.apply(&ids, &Action::Snooze(some(at)), text)
    }

    pub fn undo(&self, id: u64) -> Result<()> {
        let undo = lock(&self.undo).1.remove(&id);
        if let Some(u) = undo {
            self.store().undo(&u)?;
            self.push();
        }
        Ok(())
    }

    pub fn toggle_vip(&self, id: i64) -> Result<Done> {
        let s = self.store();
        let r = s.message(id)?.row;
        s.set_vip(&r.from.addr, !r.is_vip)?;
        Ok(Done { text: format!("{} {}", r.from.display(), if r.is_vip { "retiré des VIP" } else { "ajouté aux VIP" }), undo: 0 })
    }

    pub fn categories(&self) -> Vec<Choice> {
        let known = [("transactions:colis", "Transactions, boîte Colis"), ("transactions:factures", "Transactions, boîte Factures")];
        Category::ALL.iter().map(|c| (c.as_str(), c.label())).chain(known).map(|(k, t)| Choice { key: k.into(), title: t.into() }).collect()
    }

    /// `always` applique ce choix à tous les mails de l'expéditeur.
    pub fn classify(&self, ids: Vec<i64>, choice: String, always: bool) -> Result<Done> {
        let (category, mailbox) = choice.split_once(':').unwrap_or((&choice, ""));
        let mailbox = SmartMailbox::parse(mailbox);
        let category = Category::parse(category).ok_or_else(|| Failure::Message("catégorie inconnue".into()))?;
        let mut s = self.store();
        for id in &ids {
            s.classify_manually(*id, category, mailbox)?;
        }
        let mut text = format!("Classé dans {}", category.label());
        if let (true, [id]) = (always, ids.as_slice()) {
            let from = s.message(*id)?.row.from.addr;
            s.learn_sender(&from, category, mailbox)?;
            text = format!("Les mails de {from} iront dans {}", category.label());
        }
        Ok(Done { text, undo: 0 })
    }

    pub fn move_targets(&self, account: i64) -> Result<Vec<FolderChoice>> {
        let hidden = [FolderRole::All, FolderRole::Drafts, FolderRole::Sent];
        Ok(self
            .store()
            .folders(account)?
            .into_iter()
            .filter(|f| f.role.is_none_or(|r| !hidden.contains(&r)))
            .map(|f| FolderChoice { id: f.id, name: if f.role == Some(FolderRole::Inbox) { "Boîte de réception".into() } else { f.display_name } })
            .collect())
    }

    // --- Comptes et réglages -----------------------------------------------

    /// Vérifie la connexion, garde le mot de passe dans le coffre, puis ajoute le compte.
    pub fn add_account(&self, f: NewAccountForm) -> Result<i64> {
        let address = f.address.trim().to_lowercase();
        let Some((local, domain)) = address.split_once('@').filter(|(l, d)| !l.is_empty() && d.contains('.')) else {
            return Err(Failure::Message("Vérifie l'adresse mail".into()));
        };
        let gmail = is_gmail(domain);
        // Google affiche ce mot de passe par groupes séparés d'espaces.
        let secret = if gmail { f.password.replace(' ', "") } else { f.password };
        let (imap, smtp) = (f.imap.trim().to_owned(), f.smtp.trim().to_owned());
        if secret.is_empty() || imap.is_empty() || smtp.is_empty() {
            return Err(Failure::Message("Le mot de passe et les deux serveurs sont nécessaires".into()));
        }
        self.is_new(&address)?;
        let security = |tls: bool, host: &str| match tls {
            true => Security::Tls,
            // Serveur de test sur la machine de développement seulement.
            false if cfg!(test) && host == "127.0.0.1" => Security::Plain,
            false => Security::StartTls,
        };
        let login = f.login.trim();
        let new = NewAccount {
            display_name: Some(f.name.trim().to_owned()).filter(|n| !n.is_empty()),
            short_label: domain.split('.').next().unwrap_or(local).to_owned(),
            imap: (imap.clone(), f.imap_port, security(f.imap_tls, &imap)),
            smtp: (smtp.clone(), f.smtp_port, security(f.smtp_tls, &smtp)),
            login: if login.is_empty() { address.clone() } else { login.to_owned() },
            auth_kind: AuthKind::Password,
            is_gmail: gmail,
            secret_ref: None,
            address: address.clone(),
        };
        // Compte provisoire en mémoire : rien n'est gardé si la vérification échoue.
        let mut scratch = Store::open_in_memory()?;
        let id = scratch.add_account(&new)?;
        let account = scratch.account(id)?;
        let typed = Secrets::Memory(Arc::new(Mutex::new(HashMap::from([(account.secret_ref.clone(), secret.clone())]))));
        epistola_sync::check_account_blocking(&account, &typed)?;
        epistola_sync::runtime()?.block_on(self.secrets.set(&account.secret_ref, &secret))?;
        let id = self.store().add_account(&new)?;
        self.reload();
        Ok(id)
    }

    /// Ajoute une boîte que l'utilisateur vient d'autoriser chez Google. Le coffre donne son jeton.
    pub fn add_google_account(&self, address: String, name: String) -> Result<i64> {
        let new = google_account(&address, &name).ok_or_else(|| Failure::Message("Ce compte Google n'a pas d'adresse mail".into()))?;
        self.is_new(&new.address)?;
        let mut scratch = Store::open_in_memory()?;
        let id = scratch.add_account(&new)?;
        epistola_sync::check_account_blocking(&scratch.account(id)?, &self.secrets)?;
        let id = self.store().add_account(&new)?;
        self.reload();
        Ok(id)
    }

    /// Nouveau mot de passe d'un compte déjà là, vérifié avant d'être gardé.
    pub fn change_password(&self, account: i64, password: String) -> Result<()> {
        let a = self.store().account(account)?;
        let secret = if a.is_gmail { password.replace(' ', "") } else { password };
        let typed = Secrets::Memory(Arc::new(Mutex::new(HashMap::from([(a.secret_ref.clone(), secret.clone())]))));
        epistola_sync::check_account_blocking(&a, &typed)?;
        epistola_sync::runtime()?.block_on(self.secrets.set(&a.secret_ref, &secret))?;
        self.sync_now();
        Ok(())
    }

    /// Serveurs probables d'une adresse, à corriger au besoin.
    pub fn guess_servers(&self, address: String) -> Vec<String> {
        let address = address.trim().to_lowercase();
        match address.split_once('@').map(|(_, d)| d) {
            Some(d) if is_gmail(d) => vec!["imap.gmail.com".into(), "smtp.gmail.com".into()],
            Some(d) if d.contains('.') => vec![format!("imap.{d}"), format!("smtp.{d}")],
            _ => vec![String::new(), String::new()],
        }
    }

    pub fn remove_account(&self, account: i64) -> Result<()> {
        let a = self.store().account(account)?;
        self.store().delete_account(account)?;
        self.reload();
        epistola_sync::runtime()?.block_on(self.secrets.delete(&a.secret_ref))?;
        self.forget_picture(&a);
        let cache = self.cache.join(account.to_string());
        if cache.is_dir() {
            std::fs::remove_dir_all(cache)?;
        }
        Ok(())
    }

    /// Nom, couleur et image d'un compte.
    pub fn customize_account(&self, a: AccountInfo) -> Result<()> {
        let s = self.store();
        let old = s.account(a.id)?;
        let filled = |t: &str| Some(t.trim().to_owned()).filter(|t| !t.is_empty());
        let new = Account {
            short_label: filled(&a.label).unwrap_or_else(|| old.short_label.clone()),
            display_name: filled(&a.display_name),
            color: a.color,
            avatar: filled(&a.avatar),
            ..old.clone()
        };
        s.customize_account(&new)?;
        drop(s);
        if old.avatar != new.avatar {
            self.forget_picture(&old);
        }
        Ok(())
    }

    /// Dossier où l'application range les images de compte choisies.
    pub fn pictures(&self) -> Result<String> {
        let dir = self.data.join("avatars");
        std::fs::create_dir_all(&dir)?;
        Ok(dir.to_string_lossy().into_owned())
    }

    /// Clés des favoris de ce compte (0 : « Toutes »).
    pub fn set_favourites(&self, account: i64, keys: Vec<String>) -> Result<()> {
        Ok(self.store().set_favourites(some(account), &keys)?)
    }

    pub fn setting(&self, key: String, default: String) -> String {
        self.store().setting(&key).ok().flatten().unwrap_or(default)
    }

    /// Une valeur vide remet le réglage d'origine.
    pub fn set_setting(&self, key: String, value: String) -> Result<()> {
        let s = self.store();
        Ok(if value.is_empty() { s.remove_setting(&key)? } else { s.set_setting(&key, &value)? })
    }

    pub fn rules(&self) -> Result<Vec<Rule>> {
        Ok(self.store().learned_rules()?.into_iter().map(|(pattern, c, n)| Rule { pattern, detail: format!("{} · {n} mail{}", c.label(), plural(n as usize)) }).collect())
    }

    pub fn forget_rule(&self, pattern: String) -> Result<()> {
        Ok(self.store().forget_rule(&pattern)?)
    }

    /// Expéditeurs dont les images distantes sont chargées d'office.
    pub fn image_senders(&self) -> Result<Vec<String>> {
        Ok(self.store().settings_with_prefix("images:")?)
    }

    pub fn set_images_for(&self, address: String, always: bool) -> Result<()> {
        let key = format!("images:{}", address.to_lowercase());
        let s = self.store();
        Ok(if always { s.set_setting(&key, "1")? } else { s.remove_setting(&key)? })
    }

    pub fn refused(&self) -> Result<Vec<Refused>> {
        Ok(self
            .store()
            .failed_actions()?
            .into_iter()
            .map(|(id, kind, reason)| {
                let title = match kind.as_str() {
                    "send" => "Envoi",
                    "append_sent" => "Copie dans Envoyés",
                    "save_draft" => "Brouillon",
                    "move" | "delete_forever" => "Déplacement",
                    "create_folder" | "rename_folder" | "delete_folder" => "Dossier",
                    _ => "Drapeau ou étiquette",
                };
                Refused { id, title: title.into(), reason, can_retry: matches!(kind.as_str(), "send" | "append_sent" | "save_draft") }
            })
            .collect())
    }

    pub fn settle_refused(&self, id: i64, retry: bool) -> Result<()> {
        if retry {
            self.store().retry_failed_send(id)?;
            self.push();
        } else {
            self.store().dismiss_failed(id)?;
        }
        Ok(())
    }

    /// Messages présents ici, sur le total du serveur.
    pub fn folder_states(&self) -> Result<Vec<FolderState>> {
        let s = self.store();
        let mut out = Vec::new();
        for a in s.accounts()? {
            for f in s.folders(a.id)? {
                let state = f.server_count.map_or("pas encore relevé".into(), |n| format!("{} / {n}", f.total_count));
                out.push(FolderState { account: a.address.clone(), name: f.display_name, state });
            }
        }
        Ok(out)
    }

    pub fn signatures(&self) -> Result<Vec<SignatureInfo>> {
        Ok(self.store().signatures()?.into_iter().map(|s| SignatureInfo { id: s.id, name: s.name, body: s.body }).collect())
    }

    /// `id` à 0 crée la signature. La première devient celle de tous les comptes.
    pub fn save_signature(&self, s: SignatureInfo) -> Result<i64> {
        let store = self.store();
        if s.id != 0 {
            store.update_signature(&Signature { id: s.id, name: s.name, body: s.body })?;
            return Ok(s.id);
        }
        let first = store.signatures()?.is_empty();
        let id = store.add_signature(&s.name, &s.body)?;
        if first {
            store.set_setting("signature", &id.to_string())?;
        }
        Ok(id)
    }

    pub fn delete_signature(&self, id: i64) -> Result<()> {
        Ok(self.store().delete_signature(id)?)
    }
}

impl Core {
    fn store(&self) -> MutexGuard<'_, Store> {
        lock(&self.store)
    }

    /// Prévient le moteur que des actions attendent dans la file.
    fn push(&self) {
        if let Some(e) = lock(&self.engine).as_ref() {
            e.push();
        }
    }

    fn is_new(&self, address: &str) -> Result<()> {
        if self.store().accounts()?.iter().any(|a| a.address == address) {
            return Err(Failure::Message("Ce compte est déjà dans Epistola".into()));
        }
        Ok(())
    }

    fn reload(&self) {
        if let Some(e) = lock(&self.engine).as_ref() {
            e.reload_accounts();
        }
    }

    fn apply(&self, ids: &[MessageId], action: &Action, text: String) -> Result<Done> {
        let undo = self.store().apply(ids, action)?;
        self.push();
        if undo.is_empty() || text.is_empty() {
            return Ok(Done { text, undo: 0 });
        }
        let mut kept = lock(&self.undo);
        kept.0 += 1;
        let id = kept.0;
        // Le bouton « Annuler » ne dure que quelques secondes : les plus anciens ne servent plus.
        kept.1.retain(|k, _| k + 8 > id);
        kept.1.insert(id, undo);
        Ok(Done { text, undo: id })
    }

    fn forget_picture(&self, a: &Account) {
        if let Some(path) = a.avatar.as_deref().and_then(|a| a.strip_prefix("file:")).map(PathBuf::from)
            && path.parent() == Some(&self.data.join("avatars"))
            && let Err(e) = std::fs::remove_file(&path)
        {
            tracing::warn!("image de compte non effacée : {e}");
        }
    }
}

/// Début du nom, dans le coffre, des comptes connectés par les services Google. Le même que dans `Google.kt`.
const GOOGLE: &str = "google:";

/// Boîte Gmail ou Google Workspace, ouverte par un jeton que le coffre renouvelle.
fn google_account(address: &str, name: &str) -> Option<NewAccount> {
    let address = address.trim();
    let (local, domain) = address.split_once('@').filter(|(l, d)| !l.is_empty() && d.contains('.'))?;
    Some(NewAccount {
        address: address.to_lowercase(),
        display_name: Some(name.trim().to_owned()).filter(|n| !n.is_empty()),
        short_label: domain.split('.').next().unwrap_or(local).to_lowercase(),
        imap: ("imap.gmail.com".into(), 993, Security::Tls),
        smtp: ("smtp.gmail.com".into(), 465, Security::Tls),
        login: address.to_owned(),
        auth_kind: AuthKind::OAuth2,
        is_gmail: true,
        // Le téléphone retrouve le compte par son nom exact.
        secret_ref: Some(format!("{GOOGLE}{address}")),
    })
}

fn is_gmail(domain: &str) -> bool {
    matches!(domain, "gmail.com" | "googlemail.com")
}

fn info(a: &Account, unread: i64) -> AccountInfo {
    AccountInfo {
        id: a.id,
        address: a.address.clone(),
        display_name: a.display_name.clone().unwrap_or_default(),
        label: a.short_label.clone(),
        color: a.color.clone(),
        avatar: a.avatar.clone().unwrap_or_default(),
        host: a.imap_host.clone(),
        is_gmail: a.is_gmail,
        google: a.secret_ref.starts_with(GOOGLE),
        unread,
    }
}

pub(crate) fn addresses(list: &[Address]) -> String {
    list.iter().map(|a| a.addr.as_str()).collect::<Vec<_>>().join(", ")
}
