//! Écriture : réponses, brouillons, envois immédiats ou programmés.

use crate::{Core, Failure, Letter, Moment, Result, Sending, Waiting};
use epistola_core::compose::{Draft, Original, ReplyKind, format_addresses, parse_addresses, reply};
use epistola_core::{Address, Signature, mime, rich, signature, text};
use epistola_store::now;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Copy, uniffi::Enum)]
pub enum Reply {
    Sender,
    All,
    Forward,
}

impl From<Reply> for ReplyKind {
    fn from(r: Reply) -> Self {
        match r {
            Reply::Sender => Self::Sender,
            Reply::All => Self::All,
            Reply::Forward => Self::Forward,
        }
    }
}

#[uniffi::export]
impl Core {
    /// Message vide, signé pour ce compte. `to` et `subject` viennent d'un lien `mailto:`.
    pub fn new_letter(&self, account: i64, to: String, subject: String, body: String) -> Result<Letter> {
        let accounts = self.store().accounts()?;
        let account = accounts.iter().find(|a| a.id == account).or(accounts.first()).ok_or_else(|| Failure::Message("Ajoute d'abord un compte".into()))?.id;
        let draft = Draft { to: parse_addresses(&to).unwrap_or_default(), subject, body, ..Default::default() };
        self.letter(account, draft, true)
    }

    /// `begun` : début de réponse déjà écrit sous le message.
    pub fn reply_letter(&self, id: i64, kind: Reply, begun: String) -> Result<Letter> {
        let (account, draft) = self.answer(id, kind, &begun)?;
        self.letter(account, draft, true)
    }

    pub fn resume_draft(&self, id: i64) -> Result<Letter> {
        let account = self.store().message(id)?.row.account_id;
        let (draft, key) = epistola_sync::read_draft(&self.store(), id, &self.cache)?;
        Ok(Letter { draft: key.unwrap_or_default(), ..self.letter(account, draft, false)? })
    }

    /// Bloc à mettre à la place de la signature : classe, puis contenu. Vide sans signature.
    pub fn signature_block(&self, id: i64) -> Result<Vec<String>> {
        Ok(match self.store().signatures()?.into_iter().find(|s| s.id == id) {
            Some(s) => vec![rich::signature_class(s.id), rich::signature_html(&s.body)],
            None => vec![String::new(), String::new()],
        })
    }

    /// Signature automatique d'un compte, 0 s'il n'en a pas.
    pub fn default_signature(&self, account: i64) -> Result<i64> {
        Ok(self.store().default_signature(account)?.map_or(0, |s| s.id))
    }

    pub fn editor_script(&self) -> String {
        rich::EDITOR_JS.to_owned()
    }

    /// Enregistre le brouillon et rend son identifiant, à repasser la fois suivante.
    pub fn save_letter(&self, l: Letter) -> Result<String> {
        let draft = self.draft(&l)?;
        let previous = self.leave_other_account(&l)?;
        let id = epistola_sync::save_draft(&mut self.store(), &self.outbox(), l.account, &draft, previous)?;
        self.push();
        Ok(id)
    }

    pub fn discard_letter(&self, l: Letter) -> Result<()> {
        if !l.draft.is_empty() {
            epistola_sync::discard_draft(&mut self.store(), l.draft_account, &l.draft)?;
            self.push();
        }
        Ok(())
    }

    /// `at` à 0 : tout de suite, après le délai d'annulation.
    pub fn send_letter(&self, l: Letter, at: i64) -> Result<Sending> {
        let draft = self.draft(&l)?;
        if draft.to.is_empty() && draft.cc.is_empty() && draft.bcc.is_empty() {
            return Err(Failure::Message("Ajoute au moins un destinataire".into()));
        }
        let draft_id = self.leave_other_account(&l)?;
        self.queue(l.account, &draft, draft_id, at)
    }

    pub fn quick_reply(&self, id: i64, body: String) -> Result<Sending> {
        let (account, mut draft) = self.answer(id, Reply::Sender, &body)?;
        self.sign(account, &mut draft)?;
        self.queue(account, &draft, None, 0)
    }

    /// Faux : trop tard, le message est parti.
    pub fn cancel_send(&self, pending: i64) -> Result<bool> {
        Ok(self.store().cancel_pending(pending)?)
    }

    pub fn scheduled(&self) -> Result<Vec<Waiting>> {
        let now = now();
        Ok(self
            .store()
            .scheduled()?
            .into_iter()
            .map(|s| {
                let subject = std::fs::read(&s.eml_path).map(|raw| mime::parse_headers(&raw).subject).unwrap_or_default();
                let error = s.error.map_or(String::new(), |e| format!("\nDernier essai : {e}"));
                Waiting {
                    id: s.id,
                    subject: if subject.is_empty() { "(sans objet)".into() } else { subject },
                    detail: format!("À {} · {}{error}", s.recipients.join(", "), text::full_time(s.at, now)),
                }
            })
            .collect())
    }

    pub fn send_now(&self, id: i64) -> Result<()> {
        self.store().send_now(id)?;
        self.push();
        Ok(())
    }

    /// Retire un envoi programmé et le garde en brouillon, prêt à modifier.
    pub fn take_back(&self, id: i64) -> Result<Letter> {
        let late = || Failure::Message("Trop tard, le message est parti".into());
        let mut s = self.store();
        let waiting = s.scheduled()?.into_iter().find(|s| s.id == id).ok_or_else(late)?;
        let draft = epistola_sync::reopen_scheduled(&mut s, &waiting, &self.cache)?.ok_or_else(late)?;
        // Enregistré d'abord : le texte ne dépend plus de l'écran.
        let saved = epistola_sync::save_draft(&mut s, &self.outbox(), waiting.account_id, &draft, None)?;
        drop(s);
        self.push();
        Ok(Letter { draft: saved, ..self.letter(waiting.account_id, draft, false)? })
    }

    /// Échéances proposées, pour un rappel ou un envoi.
    pub fn moments(&self, sending: bool) -> Vec<Moment> {
        use chrono::{Datelike, Duration, Local};
        let now = Local::now();
        let at = |days: i64, hour: u32| {
            (now.date_naive() + Duration::days(days)).and_hms_opt(hour, 0, 0).and_then(|d| d.and_local_timezone(Local).earliest()).map(|d| d.timestamp())
        };
        let monday = 7 - i64::from(now.weekday().num_days_from_monday());
        let soon = sending.then_some(("Dans une heure", Some(now.timestamp() + 3600)));
        soon.into_iter()
            .chain([("Ce soir (18 h)", at(0, 18)), ("Demain matin (8 h)", at(1, 8)), ("Lundi matin (8 h)", at(monday, 8))])
            .filter_map(|(title, t)| Some(Moment { title: title.into(), at: t.filter(|t| *t > now.timestamp())? }))
            .collect()
    }

    /// Adresses déjà utilisées qui commencent ainsi.
    pub fn complete(&self, prefix: String) -> Vec<String> {
        if prefix.trim().chars().count() < 2 {
            return Vec::new();
        }
        self.store().complete_address(prefix.trim(), 6).unwrap_or_default().iter().map(|a| format_addresses(std::slice::from_ref(a))).collect()
    }
}

impl Core {
    pub(crate) fn outbox(&self) -> PathBuf {
        self.data.join("outbox")
    }

    fn sign(&self, account: i64, d: &mut Draft) -> Result<()> {
        if let Some(s) = self.store().default_signature(account)? {
            d.body = signature::replace(&d.body, Some(&s.body));
        }
        Ok(())
    }

    fn letter(&self, account: i64, mut d: Draft, sign: bool) -> Result<Letter> {
        if sign {
            self.sign(account, &mut d)?;
        }
        let known: Vec<Signature> = self.store().signatures()?;
        let html = match &d.html {
            Some(h) => rich::clean(h),
            None => rich::from_text(&d.body, &known),
        };
        let signature = known.iter().find(|s| html.contains(&format!("class=\"{}\"", rich::signature_class(s.id)))).map_or(0, |s| s.id);
        Ok(Letter {
            account,
            to: format_addresses(&d.to),
            cc: format_addresses(&d.cc),
            bcc: format_addresses(&d.bcc),
            subject: d.subject,
            html,
            files: d.attachments.iter().map(|p| p.to_string_lossy().into_owned()).collect(),
            in_reply_to: d.in_reply_to.unwrap_or_default(),
            references: d.references,
            draft: String::new(),
            draft_account: account,
            signature,
        })
    }

    fn draft(&self, l: &Letter) -> Result<Draft> {
        let list = |t: &str| -> Result<Vec<Address>> { parse_addresses(t).map_err(|bad| Failure::Message(format!("Adresse à corriger : {bad}"))) };
        let html = rich::clean(&l.html);
        Ok(Draft {
            to: list(&l.to)?,
            cc: list(&l.cc)?,
            bcc: list(&l.bcc)?,
            subject: l.subject.trim().into(),
            body: rich::to_text(&html),
            html: Some(html),
            in_reply_to: Some(l.in_reply_to.clone()).filter(|r| !r.is_empty()),
            references: l.references.clone(),
            attachments: l.files.iter().map(PathBuf::from).collect(),
        })
    }

    /// Brouillon à remplacer. Enregistré sous un autre compte, il est retiré là-bas.
    fn leave_other_account(&self, l: &Letter) -> Result<Option<String>> {
        if l.draft.is_empty() || l.draft_account == l.account {
            return Ok(Some(l.draft.clone()).filter(|d| !d.is_empty()));
        }
        epistola_sync::discard_draft(&mut self.store(), l.draft_account, &l.draft)?;
        Ok(None)
    }

    fn queue(&self, account: i64, draft: &Draft, draft_id: Option<String>, at: i64) -> Result<Sending> {
        let mut s = self.store();
        let undo: i64 = s.setting("undo_send")?.and_then(|v| v.parse().ok()).unwrap_or(5);
        let scheduled = at > 0;
        let wait = if scheduled { (at - now()).max(undo) } else { undo };
        let pending = epistola_sync::queue_send(&mut s, &self.outbox(), account, draft, draft_id.clone(), wait)?;
        if let (true, Some(id)) = (scheduled, draft_id) {
            // Le message programmé remplace son brouillon, qui pourrait sinon partir une seconde fois.
            epistola_sync::discard_draft(&mut s, account, &id)?;
        }
        drop(s);
        self.push();
        let to = draft.to.iter().chain(&draft.cc).chain(&draft.bcc).next().map(|a| a.display().to_owned()).unwrap_or_default();
        Ok(Sending {
            text: if scheduled { format!("Message pour {to} programmé : {}", text::full_time(at, now())) } else { format!("Message pour {to} en cours d'envoi") },
            pending,
            delay: if scheduled { 8 } else { undo },
        })
    }

    fn answer(&self, id: i64, kind: Reply, begun: &str) -> Result<(i64, Draft)> {
        let (m, raw) = self.detail(id)?;
        let original = Original {
            message_id: m.message_id.clone(),
            references: m.references.clone(),
            from: m.row.from.clone(),
            reply_to: raw.as_deref().map(|r| mime::parse_headers(r).reply_to).unwrap_or_default(),
            to: m.row.to.clone(),
            cc: m.cc.clone(),
            subject: m.row.subject.clone(),
            date: m.row.date,
            text: m.text.clone().unwrap_or_else(|| m.row.snippet.clone()),
        };
        let own: Vec<String> = self.store().accounts()?.into_iter().map(|a| a.address).collect();
        let mut d = reply(&original, kind.into(), &own, now());
        d.body = format!("{begun}{}", d.body);
        if matches!(kind, Reply::Forward)
            && let Some(raw) = &raw
        {
            for a in m.attachments.iter().filter(|a| !a.is_inline) {
                d.attachments.push(self.keep(&format!("transferts/{id}-{}", a.part), &a.filename, &mime::attachment_bytes(raw, a.part).unwrap_or_default())?);
            }
        }
        Ok((m.row.account_id, d))
    }

    fn keep(&self, dir: &str, name: &str, data: &[u8]) -> Result<PathBuf> {
        let dir = self.cache.join(Path::new(dir));
        std::fs::create_dir_all(&dir)?;
        let file = dir.join(mime::safe_filename(name));
        std::fs::write(&file, data)?;
        Ok(file)
    }
}
