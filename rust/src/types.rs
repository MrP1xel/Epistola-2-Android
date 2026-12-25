//! Ce que Kotlin reçoit : des valeurs prêtes à afficher, sans logique de courrier.

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum Failure {
    #[error("{0}")]
    Message(String),
}

impl From<epistola_store::Error> for Failure {
    fn from(e: epistola_store::Error) -> Self {
        Self::Message(e.to_string())
    }
}
impl From<epistola_sync::Error> for Failure {
    fn from(e: epistola_sync::Error) -> Self {
        Self::Message(e.to_string())
    }
}
impl From<std::io::Error> for Failure {
    fn from(e: std::io::Error) -> Self {
        Self::Message(format!("fichier local : {e}"))
    }
}
pub type Result<T> = std::result::Result<T, Failure>;

/// Coffre du téléphone, écrit en Kotlin au-dessus du Keystore.
#[uniffi::export(with_foreign)]
pub trait SecretVault: Send + Sync {
    fn get(&self, key: String) -> Option<String>;
    /// Faux si le secret n'a pas pu être gardé.
    fn set(&self, key: String, secret: String) -> bool;
    fn delete(&self, key: String);
}

#[derive(Debug, Clone, uniffi::Enum)]
pub enum Event {
    /// Ce qui est affiché peut avoir changé.
    Changed,
    State { account: i64, state: Link, detail: String },
    NewMail { ids: Vec<i64> },
    BodyReady { id: i64 },
    BodyFailed { id: i64, reason: String },
    /// Une action refusée par le serveur, déjà annulée ici.
    Notice { text: String },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum Link {
    Connecting,
    Syncing,
    Connected,
    Offline,
    AuthError,
}

#[uniffi::export(with_foreign)]
pub trait Listener: Send + Sync {
    fn on_event(&self, event: Event);
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AccountInfo {
    pub id: i64,
    pub address: String,
    pub display_name: String,
    pub label: String,
    pub color: String,
    /// « icon:… », « image:… », « file:… » ou vide.
    pub avatar: String,
    pub host: String,
    pub is_gmail: bool,
    /// Connecté par les services Google du téléphone, sans mot de passe.
    pub google: bool,
    pub unread: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct NavItem {
    pub key: String,
    pub title: String,
    pub count: i64,
    /// Seulement pour les étiquettes.
    pub color: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SavedSearch {
    pub name: String,
    pub query: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Navigation {
    pub accounts: Vec<AccountInfo>,
    pub favourites: Vec<NavItem>,
    pub smart: Vec<NavItem>,
    pub labels: Vec<NavItem>,
    pub others: Vec<NavItem>,
    pub searches: Vec<SavedSearch>,
    pub scheduled: u32,
    /// Non lus de toutes les réceptions.
    pub unread: i64,
}

/// Ce que l'écran demande à la liste.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Query {
    /// 0 : toutes les boîtes.
    pub account: i64,
    pub view: String,
    /// Vide : toute la réception.
    pub category: String,
    pub search: String,
    pub sort: String,
    pub unread: bool,
    pub attachment: bool,
    pub flagged: bool,
    pub limit: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Row {
    pub id: i64,
    pub account: i64,
    /// Titre de jour, sur la première ligne de ce jour.
    pub day: String,
    pub who: String,
    pub from_addr: String,
    /// Domaine dont le logo peut être montré ; vide sinon.
    pub logo: String,
    pub subject: String,
    pub snippet: String,
    pub time: String,
    pub is_read: bool,
    pub is_flagged: bool,
    pub is_answered: bool,
    pub has_attachment: bool,
    pub is_vip: bool,
    pub thread_count: i64,
    pub category: String,
    pub hints: Vec<String>,
    pub parcel: Option<Parcel>,
}

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Parcel {
    pub text: String,
    pub step: u8,
    pub steps: u8,
    /// « way », « delivered », « late » ou « cancelled ».
    pub tone: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Tab {
    pub key: String,
    pub title: String,
    pub unread: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Page {
    pub title: String,
    pub subtitle: String,
    pub empty: String,
    /// Vide hors de la réception.
    pub tabs: Vec<Tab>,
    pub rows: Vec<Row>,
    pub more: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Choice {
    pub key: String,
    pub title: String,
}

#[derive(Debug, Clone, Default, uniffi::Record)]
pub struct ReadOptions {
    pub images: bool,
    pub original: bool,
    pub force_text: bool,
    pub dark: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ThreadPart {
    pub id: i64,
    pub who: String,
    pub when: String,
    pub text: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FileInfo {
    pub part: u32,
    pub name: String,
    pub mime: String,
    pub detail: String,
    pub is_image: bool,
    pub is_program: bool,
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Player {
    pub link: String,
    pub video: bool,
    /// Adresse à intégrer ; vide pour un lien court, à suivre d'abord.
    pub embed: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Reading {
    pub id: i64,
    pub account: i64,
    pub subject: String,
    pub from: String,
    pub from_addr: String,
    pub logo: String,
    pub line: String,
    pub details: String,
    pub role: String,
    pub is_read: bool,
    pub is_flagged: bool,
    pub is_vip: bool,
    pub is_snoozed: bool,
    pub labels: Vec<String>,
    /// Vide pour ce qui n'est pas du courrier reçu.
    pub classified: String,
    /// « one-click », « mail », « page » ou vide.
    pub unsubscribe: String,
    pub unsubscribe_target: String,
    pub unsubscribed: String,
    pub thread: Vec<ThreadPart>,
    /// Vrai quand le corps est là.
    pub ready: bool,
    pub has_html: bool,
    pub has_source: bool,
    /// Page à afficher ; vide : le texte.
    pub html: String,
    pub text: String,
    pub blocked_images: bool,
    pub files: Vec<FileInfo>,
    pub invitation: String,
    pub invitation_part: u32,
    pub players: Vec<Player>,
    pub can_reply: bool,
    pub reply_hint: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Done {
    /// Texte à annoncer, vide s'il n'y a rien à dire.
    pub text: String,
    /// 0 : rien à annuler.
    pub undo: u64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SignatureInfo {
    pub id: i64,
    pub name: String,
    pub body: String,
}

/// Message en cours d'écriture. Les fichiers sont des chemins dans le cache.
#[derive(Debug, Clone, uniffi::Record)]
pub struct Letter {
    pub account: i64,
    pub to: String,
    pub cc: String,
    pub bcc: String,
    pub subject: String,
    pub html: String,
    pub files: Vec<String>,
    pub in_reply_to: String,
    pub references: Vec<String>,
    /// Brouillon déjà enregistré, et compte où il l'est.
    pub draft: String,
    pub draft_account: i64,
    /// Signature en place, 0 sans signature.
    pub signature: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Sending {
    pub text: String,
    pub pending: i64,
    /// Secondes pendant lesquelles on peut annuler.
    pub delay: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Waiting {
    pub id: i64,
    pub subject: String,
    pub detail: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Moment {
    pub title: String,
    pub at: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct NewAccountForm {
    pub address: String,
    pub name: String,
    pub password: String,
    pub login: String,
    pub imap: String,
    pub imap_port: u16,
    pub imap_tls: bool,
    pub smtp: String,
    pub smtp_port: u16,
    pub smtp_tls: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Rule {
    pub pattern: String,
    pub detail: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Refused {
    pub id: i64,
    pub title: String,
    pub reason: String,
    pub can_retry: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FolderState {
    pub account: String,
    pub name: String,
    pub state: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct FolderChoice {
    pub id: i64,
    pub name: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct LabelState {
    pub name: String,
    pub hidden: bool,
    /// Le classement automatique compte sur son nom.
    pub fixed: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct Notice {
    pub id: i64,
    pub account: i64,
    pub who: String,
    pub subject: String,
    pub snippet: String,
}
