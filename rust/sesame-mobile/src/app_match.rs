use sesame_core::types::VaultEntry;

use crate::origin::{registrable_domain, saved_sites};

const MIN_NAME_CHARS: usize = 3;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) enum AppMatchKind {
    Site,
    Name,
}

pub(crate) struct AppNames {
    site: Option<String>,
    names: Vec<Vec<String>>,
}

impl AppNames {
    pub(crate) fn new(package_name: &str, app_label: &str) -> Self {
        let reversed: Vec<&str> = package_name.split('.').rev().collect();
        let host = reversed.join(".").to_ascii_lowercase();
        let site = registrable_domain(&host).map(str::to_string);
        let names = [Some(words(app_label)), site.as_deref().map(brand)]
            .into_iter()
            .flatten()
            .collect();
        Self { site, names }
    }

    pub(crate) fn match_kind(&self, entry: &VaultEntry) -> Option<AppMatchKind> {
        let sites = saved_sites(entry);
        if self.site.as_ref().is_some_and(|site| sites.contains(site)) {
            return Some(AppMatchKind::Site);
        }
        std::iter::once(words(&entry.title))
            .chain(sites.iter().map(|site| brand(site)))
            .any(|saved| self.names.iter().any(|name| share_name(name, &saved)))
            .then_some(AppMatchKind::Name)
    }
}

fn brand(site: &str) -> Vec<String> {
    words(site.split('.').next().unwrap_or_default())
}

fn words(text: &str) -> Vec<String> {
    text.split(|character: char| !character.is_alphanumeric())
        .filter(|word| !word.is_empty())
        .map(str::to_lowercase)
        .collect()
}

fn share_name(left: &[String], right: &[String]) -> bool {
    if left.is_empty() || right.is_empty() {
        return false;
    }
    if left == right {
        return true;
    }
    let (short, long) = if left.len() < right.len() {
        (left, right)
    } else {
        (right, left)
    };
    let chars: usize = short.iter().map(|word| word.chars().count()).sum();
    chars >= MIN_NAME_CHARS && long.starts_with(short)
}

#[cfg(test)]
mod tests;
