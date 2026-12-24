//! Dossiers et étiquettes : créer, renommer, ranger, masquer, supprimer.

use crate::{Core, LabelState, Result, some};
use epistola_core::text::fold;
use epistola_core::{AccountId, LABEL_KEEP};
use epistola_store::{PendingKind, Store};

#[derive(Debug, Clone, uniffi::Enum)]
pub enum FolderChange {
    Create { account: i64, name: String, on_server: bool },
    Rename { old: String, new: String },
    Delete { name: String },
    Move { name: String, up: bool },
    Hide { name: String, hide: bool },
}

#[uniffi::export]
impl Core {
    pub fn labels(&self, account: i64) -> Result<Vec<LabelState>> {
        let s = self.store();
        let hidden = s.hidden_labels()?;
        Ok(s.label_names(some(account))?.into_iter().map(|name| LabelState { hidden: hidden.contains(&name), fixed: name == LABEL_KEEP, name }).collect())
    }

    /// `account` à 0 : dans tous les comptes. Rend ce qu'il faut annoncer.
    pub fn change_folder(&self, account: i64, change: FolderChange) -> Result<String> {
        let mut s = self.store();
        let accounts: Vec<AccountId> = match some(account) {
            Some(a) => vec![a],
            None => s.accounts()?.iter().map(|a| a.id).collect(),
        };
        let said = apply(&mut s, &accounts, change)?;
        drop(s);
        self.push();
        Ok(said)
    }
}

fn taken(s: &Store, account: AccountId, name: &str) -> Result<bool> {
    Ok(s.label_names(Some(account))?.iter().any(|n| fold(n) == fold(name)))
}

fn apply(s: &mut Store, accounts: &[AccountId], change: FolderChange) -> Result<String> {
    match change {
        FolderChange::Create { account, name, on_server } => {
            let name = name.trim();
            if taken(s, account, name)? {
                return Ok(format!("« {name} » existe déjà"));
            }
            if on_server {
                s.enqueue(account, None, &PendingKind::CreateFolder { name: name.into() })?;
                return Ok(format!("Création du dossier « {name} »"));
            }
            s.upsert_label(account, name, None)?;
        }
        FolderChange::Rename { old, new } => {
            let new = new.trim();
            for &a in accounts {
                if old == new || !s.label_names(Some(a))?.contains(&old) {
                    continue;
                }
                if taken(s, a, new)? && fold(&old) != fold(new) {
                    return Ok(format!("« {new} » existe déjà"));
                }
                match s.label_folder(a, &old)? {
                    Some(f) => {
                        s.enqueue(a, None, &PendingKind::RenameFolder { folder: f.id, name: new.into() })?;
                    }
                    None => s.rename_label(a, &old, new)?,
                }
            }
        }
        FolderChange::Delete { name } => {
            for &a in accounts {
                match s.label_folder(a, &name)? {
                    Some(f) => {
                        s.enqueue(a, None, &PendingKind::DeleteFolder { folder: f.id })?;
                    }
                    None => s.delete_label(a, &name)?,
                }
            }
        }
        FolderChange::Move { name, up } => s.move_label(&name, up)?,
        FolderChange::Hide { name, hide } => {
            s.hide_label(&name, hide)?;
            if hide {
                return Ok(format!("« {name} » est masqué. Il reste dans « Dossiers et étiquettes »."));
            }
        }
    }
    Ok(String::new())
}
