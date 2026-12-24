//! Lecture : lignes de la liste, message ouvert, pièces jointes.

use crate::{Core, Failure, FileInfo, Parcel, Player, ReadOptions, Reading, Result, Row, ThreadPart, addresses, lock};
use epistola_core::compose::{format_addresses, parse_addresses};
use epistola_core::html::{RenderOptions, render};
use epistola_core::media::{self, Embed};
use epistola_core::parcel::{STEPS, Tone};
use epistola_core::text::{Hint, full_time, human_size};
use epistola_core::unsubscribe::{self, Way};
use epistola_core::{Attachment, Category, FolderRole, View, danger, ics, mime, text};
use epistola_store::{Action, MessageDetail, MessageRow, Sort, now};
use std::path::PathBuf;

pub(crate) fn rows(rows: Vec<MessageRow>, view: &View, sort: Sort) -> Vec<Row> {
    let now = now();
    let outgoing = matches!(view, View::Sent | View::Drafts);
    let mut previous = String::new();
    rows.into_iter()
        .map(|r| {
            let who = if outgoing {
                let to = r.to.iter().map(|a| a.display()).collect::<Vec<_>>().join(", ");
                if to.is_empty() { "Sans destinataire".into() } else { format!("À : {to}") }
            } else {
                r.from.display().to_owned()
            };
            let day = match sort {
                Sort::Newest | Sort::Oldest => text::day_label(r.date, now),
                Sort::Sender if !outgoing => who.to_uppercase(),
                _ => String::new(),
            };
            let first = day != previous;
            previous.clone_from(&day);
            let (snippet, hints) = text::tidy(&r.snippet);
            let hint = |h: &Hint| match h {
                Hint::Image => "Image",
                Hint::Map => "Lien Maps",
                Hint::Video => "Vidéo YouTube",
                Hint::Link => "Lien",
            };
            Row {
                id: r.id,
                account: r.account_id,
                day: if first { day } else { String::new() },
                who,
                from_addr: r.from.addr.clone(),
                // Un expéditeur que le serveur dit usurpé n'emprunte pas le logo de la marque.
                logo: if outgoing || *view == View::Spam || r.authenticated == Some(false) { String::new() } else { r.from.domain().to_lowercase() },
                subject: if r.subject.is_empty() { "(sans objet)".into() } else { r.subject },
                snippet,
                time: r.snoozed_until.filter(|t| *t > now).map_or_else(|| text::short_time(r.date, now), |t| full_time(t, now)),
                is_read: r.is_read,
                is_flagged: r.is_flagged,
                is_answered: r.is_answered,
                has_attachment: r.has_attachment,
                is_vip: r.is_vip,
                thread_count: r.thread_count,
                category: r.category.filter(|c| *c != Category::Primary).map_or(String::new(), |c| c.label().into()),
                hints: hints.iter().map(|h| hint(h).to_owned()).collect(),
                parcel: r.parcel.map(|b| Parcel {
                    text: b.text,
                    step: b.step,
                    steps: STEPS,
                    tone: match b.tone {
                        Tone::OnItsWay => "way",
                        Tone::Delivered => "delivered",
                        Tone::Late => "late",
                        Tone::Cancelled => "cancelled",
                    }
                    .into(),
                }),
            }
        })
        .collect()
}

fn kind(a: &Attachment) -> &'static str {
    match a.mime_type.as_str() {
        "application/pdf" => "PDF",
        t if t.starts_with("image/") => "Image",
        t if t.contains("spreadsheet") || t.contains("excel") => "Tableur",
        t if t.contains("wordprocessing") || t.contains("msword") => "Document",
        t if t.starts_with("text/") => "Texte",
        "message/rfc822" => "Message",
        _ => "Fichier",
    }
}

fn is_image(a: &Attachment) -> bool {
    let ext = a.filename.rsplit_once('.').map(|(_, e)| e.to_ascii_lowercase()).unwrap_or_default();
    let known = ["png", "jpg", "jpeg", "jfif", "gif", "webp", "bmp", "heic", "heif", "avif"];
    (a.mime_type.starts_with("image/") && a.mime_type != "image/svg+xml") || known.contains(&ext.as_str())
}

/// Moyen de quitter la liste. Rien pour un expéditeur que le serveur dit usurpé.
fn way_out(m: &MessageDetail, raw: Option<&[u8]>) -> Option<Way> {
    let header = m.list_unsubscribe.as_deref().filter(|_| m.row.authenticated != Some(false))?;
    unsubscribe::parse(header, raw.is_some_and(unsubscribe::announces_one_click))
}

#[uniffi::export]
impl Core {
    /// Ouvre un message : le marque lu et demande son corps s'il manque.
    pub fn open_message(&self, id: i64, dark: bool) -> Result<ReadOptions> {
        let m = self.store().message(id)?;
        let spam = m.folder.role == Some(FolderRole::Spam);
        if !m.row.is_read && !spam {
            self.store().apply(&[id], &Action::SetRead(true))?;
            self.push();
        }
        if m.body_state != "cached" {
            self.fetch(&m)?;
        }
        let trusted = !spam && self.store().setting(&format!("images:{}", m.row.from.addr.to_lowercase()))?.as_deref() == Some("1");
        Ok(ReadOptions { images: trusted, dark, ..Default::default() })
    }

    pub fn retry_body(&self, id: i64) -> Result<()> {
        let m = self.store().message(id)?;
        self.store().set_body_state(id, "none")?;
        self.fetch(&m)
    }

    pub fn read(&self, id: i64, o: ReadOptions) -> Result<Reading> {
        let (m, raw) = self.detail(id)?;
        let now = now();
        let role = m.folder.role;
        let spam = role == Some(FolderRole::Spam);
        let ready = m.body_state == "cached";
        let received = !matches!(role, Some(FolderRole::Sent | FolderRole::Drafts | FolderRole::Spam | FolderRole::Trash));
        let s = self.store();

        let mut details = vec![format!("De : {}", format_addresses(std::slice::from_ref(&m.row.from))), format!("À : {}", format_addresses(&m.row.to))];
        if !m.cc.is_empty() {
            details.push(format!("Cc : {}", format_addresses(&m.cc)));
        }
        details.push(format!("Dossier : {}", m.folder.display_name));
        if !m.labels.is_empty() {
            details.push(format!("Étiquettes : {}", m.labels.join(", ")));
        }
        if let Some(id) = &m.message_id {
            details.push(format!("Message-ID : {id}"));
        }

        let way = way_out(&m, raw.as_deref()).filter(|_| received);
        let (unsubscribe, target) = match way {
            Some(Way::OneClick(url)) => ("one-click", url),
            Some(Way::Mail { to, .. }) => ("mail", to),
            Some(Way::Page(url)) => ("page", url),
            None => ("", String::new()),
        };
        let asked = s.setting(&format!("unsubscribed:{}", m.row.from.addr.to_lowercase()))?.and_then(|t| t.parse().ok());

        let html = m.html.as_deref().filter(|_| ready && !o.force_text);
        let page = html.map(|h| {
            let inline = raw.as_deref().filter(|_| h.contains("cid:")).map(mime::inline_images).unwrap_or_default();
            render(h, &inline, RenderOptions { remote_images: o.images, dark: o.dark && !o.original })
        });
        let body = m.text.clone().unwrap_or_default();
        // Jamais de contact automatique depuis le Pourriel.
        let players = if ready && !spam && s.setting("players")?.as_deref() != Some("never") {
            media::find(m.html.as_deref().unwrap_or(&body), 3)
        } else {
            Vec::new()
        };
        let safety = s.safety(id)?;
        let calendar = m.attachments.iter().find(|a| matches!(a.mime_type.as_str(), "text/calendar" | "application/ics"));
        let invitation = calendar.and_then(|a| Some((a.part, ics::parse(&String::from_utf8_lossy(&mime::attachment_bytes(raw.as_deref()?, a.part)?))?.describe(now))));
        let to = addresses(&m.row.to);
        let target_of_reply = if role == Some(FolderRole::Sent) { m.row.to.first().unwrap_or(&m.row.from) } else { &m.row.from };
        Ok(Reading {
            id,
            account: m.row.account_id,
            subject: if m.row.subject.is_empty() { "(sans objet)".into() } else { m.row.subject.clone() },
            from: m.row.from.display().into(),
            from_addr: m.row.from.addr.clone(),
            logo: if spam || m.row.authenticated == Some(false) { String::new() } else { m.row.from.domain().to_lowercase() },
            line: format!("À : {} · {}", if to.is_empty() { "—" } else { &to }, full_time(m.row.date, now)),
            details: details.join("\n"),
            role: role.map_or(String::new(), |r| r.as_str().into()),
            is_read: m.row.is_read,
            is_flagged: m.row.is_flagged,
            is_vip: m.row.is_vip,
            is_snoozed: m.row.snoozed_until.is_some_and(|t| t > now),
            labels: m.labels.clone(),
            classified: match m.row.category.filter(|_| received) {
                Some(c) => format!("Classé dans {}{}", c.label(), m.row.reason.as_deref().map_or(String::new(), |r| format!(" · {r}"))),
                None => String::new(),
            },
            unsubscribe: unsubscribe.into(),
            unsubscribe_target: target,
            unsubscribed: asked.map_or(String::new(), |t| format!("Désinscription demandée {}", full_time(t, now))),
            thread: s
                .thread(&m)?
                .into_iter()
                .map(|t| ThreadPart { id: t.id, who: t.from.display().into(), when: full_time(t.date, now), text: t.text.unwrap_or(t.snippet).trim().into() })
                .collect(),
            ready,
            has_html: m.html.is_some(),
            has_source: raw.is_some(),
            blocked_images: page.as_ref().is_some_and(|p| p.blocked_images),
            html: page.map_or(String::new(), |p| p.html),
            text: body.trim_end().into(),
            files: m
                .attachments
                .iter()
                .filter(|a| !a.is_inline && a.mime_type != "text/calendar")
                .map(|a| FileInfo {
                    part: a.part as u32,
                    name: mime::safe_filename(&a.filename),
                    mime: a.mime_type.clone(),
                    detail: format!("{} · {}", kind(a), human_size(a.size)),
                    is_image: is_image(a),
                    is_program: danger::is_program(&a.filename),
                    // Avant le passage de l'analyse, le fichier est examiné ici.
                    warnings: match (safety.iter().find(|x| x.part == a.part), &raw) {
                        (Some(x), _) => x.warnings.clone(),
                        (None, Some(raw)) => mime::attachment_bytes(raw, a.part).map(|b| danger::inspect(&a.filename, &b)).unwrap_or_default(),
                        (None, None) => Vec::new(),
                    },
                })
                .collect(),
            invitation_part: invitation.as_ref().map_or(0, |i| i.0 as u32),
            invitation: invitation.map_or(String::new(), |i| format!("Invitation : {}", i.1)),
            players: players
                .into_iter()
                .map(|p| Player {
                    link: p.link,
                    video: matches!(p.embed, Embed::Video(_)),
                    embed: match p.embed {
                        Embed::Video(u) | Embed::Map(u) => u,
                        Embed::ShortMap => String::new(),
                    },
                })
                .collect(),
            can_reply: !spam && !matches!(role, Some(FolderRole::Drafts | FolderRole::Trash)),
            reply_hint: format!("Répondre à {}…", target_of_reply.display()),
        })
    }

    /// Carte à intégrer derrière un lien court, une fois sa redirection connue. Vide : pas une carte.
    pub fn map_embed(&self, link: String) -> String {
        match media::classify(&link).map(|m| m.embed) {
            Some(Embed::Map(u)) => u,
            _ => String::new(),
        }
    }

    /// Copie une pièce jointe dans le cache et rend son chemin.
    pub fn attachment(&self, id: i64, part: u32) -> Result<String> {
        let missing = || Failure::Message("Cette pièce jointe n'est pas disponible".into());
        let (m, raw) = self.detail(id)?;
        let a = m.attachments.iter().find(|a| a.part == part as usize).ok_or_else(missing)?;
        let data = mime::attachment_bytes(&raw.ok_or_else(missing)?, a.part).ok_or_else(missing)?;
        let dir = self.opened().join(format!("{id}-{part}"));
        std::fs::create_dir_all(&dir)?;
        let file = dir.join(mime::safe_filename(&a.filename));
        std::fs::write(&file, data)?;
        Ok(file.to_string_lossy().into_owned())
    }

    /// Source du message, tronquée pour rester lisible.
    pub fn source(&self, id: i64) -> Result<String> {
        let raw = self.detail(id)?.1.ok_or_else(|| Failure::Message("Ce message n'est pas encore téléchargé".into()))?;
        Ok(String::from_utf8_lossy(&raw[..raw.len().min(200_000)]).replace('\0', "\u{fffd}"))
    }

    /// À appeler quand la demande est partie : par le site, ou ici par mail.
    pub fn unsubscribed(&self, id: i64, by_mail: bool) -> Result<()> {
        let (m, raw) = self.detail(id)?;
        if by_mail
            && let Some(Way::Mail { to, subject, body }) = way_out(&m, raw.as_deref())
        {
            let draft = epistola_core::compose::Draft { to: parse_addresses(&to).map_err(Failure::Message)?, subject, body, ..Default::default() };
            epistola_sync::queue_send(&mut self.store(), &self.outbox(), m.row.account_id, &draft, None, 0)?;
            self.push();
        }
        Ok(self.store().set_setting(&format!("unsubscribed:{}", m.row.from.addr.to_lowercase()), &now().to_string())?)
    }

    /// Vide les copies de pièces jointes ouvertes lors des sessions passées.
    pub fn clean(&self) {
        let _ = std::fs::remove_dir_all(self.opened());
    }

    /// Page HTML d'un texte Markdown de l'application (aide, nouveautés).
    pub fn markdown(&self, source: String) -> String {
        let mut out = String::new();
        pulldown_cmark::html::push_html(&mut out, pulldown_cmark::Parser::new_ext(&source, pulldown_cmark::Options::ENABLE_TABLES));
        out
    }
}

impl Core {
    fn opened(&self) -> PathBuf {
        self.cache.join("ouverts")
    }

    /// Le message, avec ses pièces jointes relues dans l'original.
    pub(crate) fn detail(&self, id: i64) -> Result<(MessageDetail, Option<Vec<u8>>)> {
        let mut m = self.store().message(id)?;
        let raw = m.eml_path.as_ref().and_then(|p| std::fs::read(p).ok());
        if let Some(p) = raw.as_deref().and_then(mime::parse) {
            m.attachments = p.attachments;
        }
        Ok((m, raw))
    }

    fn fetch(&self, m: &MessageDetail) -> Result<()> {
        match lock(&self.engine).as_ref() {
            Some(e) => e.fetch_body(m.row.account_id, m.row.id),
            None => return Err(Failure::Message("Synchronisation indisponible".into())),
        }
        Ok(())
    }
}
