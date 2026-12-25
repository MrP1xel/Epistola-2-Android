use super::*;

struct Nothing;
impl SecretVault for Nothing {
    fn get(&self, _: String) -> Option<String> {
        None
    }
    fn set(&self, _: String, _: String) -> bool {
        false
    }
    fn delete(&self, _: String) {}
}
impl Listener for Nothing {
    fn on_event(&self, _: Event) {}
}

fn demo() -> (tempfile::TempDir, Arc<Core>) {
    let dir = tempfile::tempdir().unwrap();
    let at = |n: &str| dir.path().join(n).to_string_lossy().into_owned();
    let core = Core::open(at("data"), at("cache"), Arc::new(Nothing), Arc::new(Nothing), true).unwrap();
    (dir, core)
}

fn inbox() -> Query {
    Query { account: 0, view: "inbox".into(), category: String::new(), search: String::new(), sort: "newest".into(), unread: false, attachment: false, flagged: false, limit: 100 }
}

#[test]
fn the_inbox_shows_everything_first() {
    let (_dir, core) = demo();
    let nav = core.navigation(0).unwrap();
    assert_eq!(nav.accounts.len(), 3);
    assert_eq!(nav.favourites[0].key, "inbox");
    assert!(nav.smart.iter().all(|v| v.key != "threats"));
    let page = core.list(inbox()).unwrap();
    assert_eq!(page.tabs[0].title, "Tout");
    assert_eq!(page.rows.len(), 12);
    assert_eq!(page.rows[0].day, "AUJOURD'HUI");
    assert!(page.rows.iter().any(|r| r.parcel.is_some()));
}

#[test]
fn a_message_is_read_answered_and_undone() {
    let (_dir, core) = demo();
    let id = core.list(inbox()).unwrap().rows[0].id;
    let o = core.open_message(id, false).unwrap();
    let r = core.read(id, o).unwrap();
    assert!(r.is_read && r.ready && r.can_reply);
    assert_eq!(r.files.len(), 2);
    assert!(r.invitation.starts_with("Invitation"));
    assert_eq!(r.thread.len(), 2);
    let file = core.attachment(id, r.files[0].part).unwrap();
    assert!(std::fs::read(file).unwrap().starts_with(b"%PDF"));

    let done = core.act(vec![id], "archive".into()).unwrap();
    assert!(core.list(inbox()).unwrap().rows.iter().all(|x| x.id != id));
    core.undo(done.undo).unwrap();
    assert!(core.list(inbox()).unwrap().rows.iter().any(|x| x.id == id));
}

#[test]
fn a_letter_goes_through_draft_and_queue() {
    let (_dir, core) = demo();
    let id = core.list(inbox()).unwrap().rows[0].id;
    let mut l = core.reply_letter(id, Reply::Sender, "Merci !".into()).unwrap();
    assert!(l.html.contains("Merci") && l.signature != 0, "{}", l.html);
    assert!(l.to.contains("claire@exemple.test"));
    let count = || core.list(Query { view: "drafts".into(), ..inbox() }).unwrap().rows.len();
    let before = count();
    l.draft = core.save_letter(l.clone()).unwrap();
    l.draft = core.save_letter(l.clone()).unwrap();
    assert_eq!(count(), before + 1);
    // Changer de compte déplace le brouillon au lieu de le copier.
    l.account = core.navigation(0).unwrap().accounts[1].id;
    l.draft = core.save_letter(l.clone()).unwrap();
    l.draft_account = l.account;
    assert_eq!(count(), before + 1);

    let at = now() + 7200;
    let sent = core.send_letter(l, at).unwrap();
    assert_eq!(count(), before);
    // Les brouillons attendent d'abord leur propre synchro.
    assert!(core.next_wake().unwrap() > 0);
    let back = core.take_back(sent.pending).unwrap();
    assert!(back.html.contains("Merci") && !back.draft.is_empty());
    assert!(core.take_back(sent.pending).is_err());
}

#[test]
fn folders_and_choices_are_understood() {
    let (_dir, core) = demo();
    let gmail = core.navigation(0).unwrap().accounts[0].id;
    core.change_folder(gmail, FolderChange::Create { account: gmail, name: " Voyages ".into(), on_server: false }).unwrap();
    assert!(core.labels(gmail).unwrap().iter().any(|l| l.name == "Voyages"));
    assert!(core.change_folder(gmail, FolderChange::Create { account: gmail, name: "voyages".into(), on_server: false }).unwrap().contains("existe"));
    let id = core.list(inbox()).unwrap().rows[0].id;
    for c in core.categories() {
        core.classify(vec![id], c.key, false).unwrap();
    }
    assert!(core.act(vec![id], "inconnu".into()).is_err());
    assert_eq!(core.guess_servers("a@gmail.com".into())[0], "imap.gmail.com");
}

#[test]
fn a_google_account_never_holds_a_password() {
    let new = google_account(" Moi.Meme@Entreprise.test ", " Camille ").unwrap();
    assert_eq!((new.address.as_str(), new.short_label.as_str(), new.display_name.as_deref()), ("moi.meme@entreprise.test", "entreprise", Some("Camille")));
    assert_eq!((new.imap.0.as_str(), new.smtp.0.as_str(), new.auth_kind, new.is_gmail), ("imap.gmail.com", "smtp.gmail.com", AuthKind::OAuth2, true));
    assert_eq!(new.secret_ref.as_deref(), Some("google:Moi.Meme@Entreprise.test"));
    assert!(google_account("sans-arobase", "").is_none());

    let mut store = Store::open_in_memory().unwrap();
    let id = store.add_account(&new).unwrap();
    let a = info(&store.account(id).unwrap(), 0);
    assert!(a.google && a.is_gmail);
    let (_dir, core) = demo();
    assert!(core.navigation(0).unwrap().accounts.iter().all(|a| !a.google));
}
