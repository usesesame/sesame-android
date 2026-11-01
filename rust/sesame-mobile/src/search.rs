use std::cmp::Reverse;

use sesame_core::types::{Folder, TaggedItem, VaultPayload};
use sesame_core::UnlockedVault;
use unicode_normalization::char::is_combining_mark;
use unicode_normalization::UnicodeNormalization;
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::site::site_of;

const MAX_QUERY_CHARS: usize = 256;
const MIN_LIMIT: u32 = 1;
const MAX_LIMIT: u32 = 500;
const RECENT_COUNT: usize = 10;

const TITLE_WEIGHT: i64 = 100;
const TAG_WEIGHT: i64 = 60;
const HANDLE_WEIGHT: i64 = 40;
const FOLDER_WEIGHT: i64 = 30;
const DETAIL_WEIGHT: i64 = 20;
const EXACT_BONUS: i64 = 24;
const PREFIX_BONUS: i64 = 16;
const CONTAINS_BONUS: i64 = 8;
const POSITION_PENALTY_STEP: i64 = 2;
const POSITION_PENALTY_LIMIT: usize = 16;
const TYPO_MINIMUM_LENGTH: usize = 4;
const WIDE_TYPO_MINIMUM_LENGTH: usize = 8;
const NARROW_TYPO_DISTANCE: usize = 1;
const WIDE_TYPO_DISTANCE: usize = 2;

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ItemKind {
    Login,
    Identity,
    SecureNote,
    Card,
    WifiNetwork,
    SshKey,
    SoftwareLicense,
    Document,
    CustomRecord,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ItemSummary {
    pub id: String,
    pub kind: ItemKind,
    pub title: String,
    pub subtitle: String,
    pub favourite: bool,
    pub last_used_at: Option<u64>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Home {
    pub favourites: Vec<ItemSummary>,
    pub recent: Vec<ItemSummary>,
}

#[derive(Clone, Copy)]
enum Tier {
    Title,
    Tag,
    Handle,
    Folder,
    Detail,
}

impl Tier {
    fn weight(self) -> i64 {
        match self {
            Tier::Title => TITLE_WEIGHT,
            Tier::Tag => TAG_WEIGHT,
            Tier::Handle => HANDLE_WEIGHT,
            Tier::Folder => FOLDER_WEIGHT,
            Tier::Detail => DETAIL_WEIGHT,
        }
    }
}

fn fold(text: &str) -> Zeroizing<String> {
    let stripped: Zeroizing<String> =
        Zeroizing::new(text.nfd().filter(|c| !is_combining_mark(*c)).collect());
    Zeroizing::new(stripped.to_lowercase())
}

struct Word {
    start: usize,
    end: usize,
    offset: usize,
}

struct IndexedField {
    tier: Tier,
    text: Zeroizing<String>,
    words: Vec<Word>,
}

impl IndexedField {
    fn new(tier: Tier, text: &str) -> Option<Self> {
        let text = fold(text);
        if text.is_empty() {
            return None;
        }
        let words = word_spans(&text);
        Some(Self { tier, text, words })
    }
}

fn word_spans(text: &str) -> Vec<Word> {
    let mut words = Vec::new();
    let mut open: Option<(usize, usize)> = None;
    for (offset, (start, character)) in text.char_indices().enumerate() {
        if character.is_alphanumeric() {
            open.get_or_insert((start, offset));
        } else if let Some((word_start, word_offset)) = open.take() {
            words.push(Word {
                start: word_start,
                end: start,
                offset: word_offset,
            });
        }
    }
    if let Some((word_start, word_offset)) = open {
        words.push(Word {
            start: word_start,
            end: text.len(),
            offset: word_offset,
        });
    }
    words
}

struct Token<'a> {
    text: &'a str,
    length: usize,
    max_distance: usize,
}

fn query_tokens(folded_query: &str) -> Vec<Token<'_>> {
    let mut tokens: Vec<Token<'_>> = Vec::new();
    for word in folded_query.split_whitespace() {
        if tokens.iter().any(|token| token.text == word) {
            continue;
        }
        let length = word.chars().count();
        tokens.push(Token {
            text: word,
            length,
            max_distance: max_edit_distance(length),
        });
    }
    tokens
}

fn max_edit_distance(length: usize) -> usize {
    if length >= WIDE_TYPO_MINIMUM_LENGTH {
        WIDE_TYPO_DISTANCE
    } else if length >= TYPO_MINIMUM_LENGTH {
        NARROW_TYPO_DISTANCE
    } else {
        0
    }
}

fn position_penalty(offset: usize) -> i64 {
    (offset.min(POSITION_PENALTY_LIMIT) as i64) / POSITION_PENALTY_STEP
}

fn typo_distance(word: &str, token: &Token<'_>) -> Option<usize> {
    if token.max_distance == 0 || word.chars().next() != token.text.chars().next() {
        return None;
    }
    let word_length = word.chars().count();
    if word_length.abs_diff(token.length) > token.max_distance {
        return None;
    }
    let distance = edit_distance(word, token.text);
    (distance <= token.max_distance).then_some(distance)
}

fn edit_distance(left: &str, right: &str) -> usize {
    let left: Vec<char> = left.chars().collect();
    let right: Vec<char> = right.chars().collect();
    let mut previous: Vec<usize> = (0..=right.len()).collect();
    let mut current = vec![0; right.len() + 1];
    for (row, left_character) in left.iter().enumerate() {
        current[0] = row + 1;
        for (column, right_character) in right.iter().enumerate() {
            let substitution = previous[column] + usize::from(left_character != right_character);
            current[column + 1] = (previous[column + 1] + 1)
                .min(current[column] + 1)
                .min(substitution);
        }
        std::mem::swap(&mut previous, &mut current);
    }
    previous[right.len()]
}

fn field_score(field: &IndexedField, token: &Token<'_>) -> Option<i64> {
    let mut best: Option<i64> = None;
    for word in &field.words {
        let text = &field.text[word.start..word.end];
        let bonus = if text == token.text {
            EXACT_BONUS
        } else if text.starts_with(token.text) {
            PREFIX_BONUS
        } else if text.contains(token.text) {
            CONTAINS_BONUS
        } else {
            match typo_distance(text, token) {
                Some(distance) => -(distance as i64),
                None => continue,
            }
        };
        let score = field.tier.weight() + bonus - position_penalty(word.offset);
        best = Some(best.map_or(score, |current| current.max(score)));
    }
    if best.is_none() {
        if let Some(position) = field.text.find(token.text) {
            let offset = field.text[..position].chars().count();
            best = Some(field.tier.weight() + CONTAINS_BONUS - position_penalty(offset));
        }
    }
    best
}

struct IndexedItem {
    summary: ItemSummary,
    sort_title: String,
    fields: Vec<IndexedField>,
}

pub(crate) fn summarize(item: &TaggedItem) -> ItemSummary {
    let metadata = item.metadata();
    ItemSummary {
        id: item.id().to_string(),
        kind: kind_of(item),
        title: metadata.item_title().to_string(),
        subtitle: subtitle_of(item),
        favourite: metadata.item_favourite(),
        last_used_at: metadata.item_last_used_at(),
    }
}

impl IndexedItem {
    fn new(item: &TaggedItem, folders: &[Folder]) -> Self {
        let metadata = item.metadata();
        let summary = summarize(item);
        let sort_title = summary.title.to_lowercase();
        let mut fields = Vec::new();
        let mut add = |tier: Tier, text: &str| {
            fields.extend(IndexedField::new(tier, text));
        };
        add(Tier::Title, metadata.item_title());
        for tag in metadata.item_tags() {
            add(Tier::Tag, tag);
        }
        if let Some(folder) = metadata
            .item_folder_id()
            .and_then(|id| folders.iter().find(|folder| folder.id == id))
        {
            add(Tier::Folder, &folder.name);
        }
        match item {
            TaggedItem::Login(entry) => {
                add(Tier::Handle, &entry.username);
                add(Tier::Handle, &entry.email);
                add(Tier::Handle, &site_of(&entry.url));
            }
            TaggedItem::Identity(identity) => {
                add(Tier::Handle, &identity.full_name);
                add(Tier::Handle, &identity.email);
                add(Tier::Detail, &identity.phone);
                add(Tier::Detail, &identity.city);
                add(Tier::Detail, &identity.country);
            }
            TaggedItem::SecureNote(_) => {}
            TaggedItem::Card(card) => {
                add(Tier::Detail, &card.brand);
                add(Tier::Detail, &card.cardholder_name);
            }
            TaggedItem::WifiNetwork(network) => add(Tier::Handle, &network.ssid),
            TaggedItem::SshKey(key) => add(Tier::Detail, &key.key_type),
            TaggedItem::SoftwareLicense(license) => {
                add(Tier::Detail, &license.product_name);
                add(Tier::Detail, &license.purchased_from);
            }
            TaggedItem::Document(document) => {
                add(Tier::Detail, &document.document_type);
                add(Tier::Detail, &document.issuing_authority);
            }
            TaggedItem::CustomRecord(record) => {
                for field in &record.fields {
                    add(Tier::Detail, &field.label);
                }
            }
        }
        Self {
            summary,
            sort_title,
            fields,
        }
    }

    fn score(&self, tokens: &[Token<'_>]) -> Option<i64> {
        let mut total = 0;
        for token in tokens {
            total += self
                .fields
                .iter()
                .filter_map(|field| field_score(field, token))
                .max()?;
        }
        Some(total)
    }
}

pub(crate) fn kind_of(item: &TaggedItem) -> ItemKind {
    match item {
        TaggedItem::Login(_) => ItemKind::Login,
        TaggedItem::Identity(_) => ItemKind::Identity,
        TaggedItem::SecureNote(_) => ItemKind::SecureNote,
        TaggedItem::Card(_) => ItemKind::Card,
        TaggedItem::WifiNetwork(_) => ItemKind::WifiNetwork,
        TaggedItem::SshKey(_) => ItemKind::SshKey,
        TaggedItem::SoftwareLicense(_) => ItemKind::SoftwareLicense,
        TaggedItem::Document(_) => ItemKind::Document,
        TaggedItem::CustomRecord(_) => ItemKind::CustomRecord,
    }
}

fn subtitle_of(item: &TaggedItem) -> String {
    match item {
        TaggedItem::Login(entry) => entry.username.clone(),
        TaggedItem::Identity(identity) => identity.full_name.clone(),
        TaggedItem::Card(card) => card.brand.clone(),
        TaggedItem::WifiNetwork(network) => network.ssid.clone(),
        TaggedItem::SshKey(key) => key.key_type.clone(),
        TaggedItem::SoftwareLicense(license) => license.product_name.clone(),
        TaggedItem::Document(document) => document.document_type.clone(),
        TaggedItem::SecureNote(_) | TaggedItem::CustomRecord(_) => String::new(),
    }
}

pub(crate) struct SearchIndex {
    items: Vec<IndexedItem>,
}

impl SearchIndex {
    pub(crate) fn from_vault(vault: &UnlockedVault) -> Result<Self, MobileError> {
        let snapshot = vault.snapshot();
        let ids = snapshot
            .entries
            .iter()
            .map(|entry| entry.id.as_str())
            .chain(snapshot.items.iter().map(|item| item.id.as_str()));
        let mut items = Vec::with_capacity(snapshot.entries.len() + snapshot.items.len());
        for id in ids {
            let item = vault.open_item(id).map_err(|_| MobileError::Internal)?;
            items.push(IndexedItem::new(&item, &snapshot.folders));
        }
        Ok(Self::sorted(items))
    }

    pub(crate) fn from_payload(payload: &VaultPayload) -> Self {
        let items = payload
            .item_views()
            .iter()
            .map(|item| IndexedItem::new(item, &payload.folders))
            .collect();
        Self::sorted(items)
    }

    pub(crate) fn summary(&self, id: &str) -> Option<ItemSummary> {
        self.items
            .iter()
            .find(|item| item.summary.id == id)
            .map(|item| item.summary.clone())
    }

    fn sorted(mut items: Vec<IndexedItem>) -> Self {
        items.sort_by(|left, right| {
            left.sort_title
                .cmp(&right.sort_title)
                .then_with(|| left.summary.id.cmp(&right.summary.id))
        });
        Self { items }
    }

    fn of_kind(&self, kind: Option<ItemKind>) -> impl Iterator<Item = &IndexedItem> {
        self.items
            .iter()
            .filter(move |item| kind.is_none_or(|wanted| item.summary.kind == wanted))
    }

    #[cfg(test)]
    pub(crate) fn score_of(&self, id: &str, query: &str) -> Option<i64> {
        let folded = fold(query);
        let tokens = query_tokens(&folded);
        if tokens.is_empty() {
            return None;
        }
        self.items
            .iter()
            .find(|item| item.summary.id == id)
            .and_then(|item| item.score(&tokens))
    }

    pub(crate) fn items(&self, kind: Option<ItemKind>) -> Vec<ItemSummary> {
        self.of_kind(kind)
            .map(|item| item.summary.clone())
            .collect()
    }

    pub(crate) fn home(&self) -> Home {
        let favourites = self
            .items
            .iter()
            .filter(|item| item.summary.favourite)
            .map(|item| item.summary.clone())
            .collect();
        let mut used: Vec<(u64, usize)> = self
            .items
            .iter()
            .enumerate()
            .filter_map(|(position, item)| Some((item.summary.last_used_at?, position)))
            .collect();
        used.sort_by_key(|&(last_used_at, position)| (Reverse(last_used_at), position));
        let recent = used
            .into_iter()
            .take(RECENT_COUNT)
            .map(|(_, position)| self.items[position].summary.clone())
            .collect();
        Home { favourites, recent }
    }

    pub(crate) fn search(
        &self,
        query: &str,
        kind: Option<ItemKind>,
        limit: u32,
    ) -> Result<Vec<ItemSummary>, MobileError> {
        if query.chars().count() > MAX_QUERY_CHARS {
            return Err(MobileError::InvalidInput);
        }
        let limit = limit.clamp(MIN_LIMIT, MAX_LIMIT) as usize;
        let folded = fold(query);
        let tokens = query_tokens(&folded);
        if tokens.is_empty() {
            return Ok(Vec::new());
        }
        let mut matches: Vec<(i64, usize)> = self
            .items
            .iter()
            .enumerate()
            .filter(|(_, item)| kind.is_none_or(|wanted| item.summary.kind == wanted))
            .filter_map(|(position, item)| Some((item.score(&tokens)?, position)))
            .collect();
        matches.sort_by_key(|&(score, position)| (Reverse(score), position));
        Ok(matches
            .into_iter()
            .take(limit)
            .map(|(_, position)| self.items[position].summary.clone())
            .collect())
    }
}

#[cfg(test)]
mod tests;
