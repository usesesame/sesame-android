use std::sync::OnceLock;

use sesame_core::fill_secret;

use crate::error::MobileError;

const WORDLIST_TEXT: &str = include_str!("../assets/eff-large-wordlist.txt");
const DRAW_RANGE: u64 = 1 << 32;

pub const MIN_PASSWORD_LENGTH: u32 = 12;
pub const MAX_PASSWORD_LENGTH: u32 = 64;
pub const MIN_WORD_COUNT: u32 = 4;
pub const MAX_WORD_COUNT: u32 = 12;
pub const SEPARATORS: [&str; 4] = ["-", "_", ".", " "];

const LOWERCASE: &str = "abcdefghijklmnopqrstuvwxyz";
const UPPERCASE: &str = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
const NUMBERS: &str = "0123456789";
const SYMBOLS: &str = "!@#$%^&*()-_=+[]{};:,.?";
const AMBIGUOUS: &str = "Il1O0o";

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct PasswordOptions {
    pub length: u32,
    pub lowercase: bool,
    pub uppercase: bool,
    pub numbers: bool,
    pub symbols: bool,
    pub avoid_ambiguous: bool,
}

impl Default for PasswordOptions {
    fn default() -> Self {
        Self {
            length: 20,
            lowercase: true,
            uppercase: true,
            numbers: true,
            symbols: true,
            avoid_ambiguous: true,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct PassphraseOptions {
    pub word_count: u32,
    pub separator: String,
    pub capitalize: bool,
    pub include_number: bool,
}

impl Default for PassphraseOptions {
    fn default() -> Self {
        Self {
            word_count: 6,
            separator: "-".to_string(),
            capitalize: true,
            include_number: true,
        }
    }
}

fn wordlist() -> &'static [&'static str] {
    static WORDS: OnceLock<Vec<&'static str>> = OnceLock::new();
    WORDS.get_or_init(|| WORDLIST_TEXT.lines().collect())
}

fn system_draw() -> Result<u32, MobileError> {
    let mut bytes = [0_u8; 4];
    fill_secret(&mut bytes).map_err(|_| MobileError::Internal)?;
    Ok(u32::from_le_bytes(bytes))
}

fn uniform_index(
    max: usize,
    draw: &mut impl FnMut() -> Result<u32, MobileError>,
) -> Result<usize, MobileError> {
    let max = u64::try_from(max).map_err(|_| MobileError::InvalidInput)?;
    if max == 0 || max > DRAW_RANGE {
        return Err(MobileError::InvalidInput);
    }
    let limit = DRAW_RANGE / max * max;
    loop {
        let value = u64::from(draw()?);
        if value < limit {
            return usize::try_from(value % max).map_err(|_| MobileError::Internal);
        }
    }
}

fn character_sets(options: &PasswordOptions) -> Result<Vec<Vec<u8>>, MobileError> {
    if !(MIN_PASSWORD_LENGTH..=MAX_PASSWORD_LENGTH).contains(&options.length) {
        return Err(MobileError::InvalidInput);
    }
    let sets: Vec<Vec<u8>> = [
        (options.lowercase, LOWERCASE),
        (options.uppercase, UPPERCASE),
        (options.numbers, NUMBERS),
        (options.symbols, SYMBOLS),
    ]
    .into_iter()
    .filter(|(selected, _)| *selected)
    .map(|(_, characters)| {
        characters
            .bytes()
            .filter(|byte| !(options.avoid_ambiguous && AMBIGUOUS.as_bytes().contains(byte)))
            .collect::<Vec<u8>>()
    })
    .filter(|set| !set.is_empty())
    .collect();
    if sets.is_empty() {
        return Err(MobileError::InvalidInput);
    }
    Ok(sets)
}

fn password_with(
    options: &PasswordOptions,
    draw: &mut impl FnMut() -> Result<u32, MobileError>,
) -> Result<String, MobileError> {
    let sets = character_sets(options)?;
    let pool: Vec<u8> = sets.iter().flatten().copied().collect();
    let length = usize::try_from(options.length).map_err(|_| MobileError::InvalidInput)?;
    let mut characters = Vec::with_capacity(length.max(sets.len()));
    for set in &sets {
        characters.push(set[uniform_index(set.len(), draw)?]);
    }
    while characters.len() < length {
        characters.push(pool[uniform_index(pool.len(), draw)?]);
    }
    for index in (1..characters.len()).rev() {
        let replacement = uniform_index(index + 1, draw)?;
        characters.swap(index, replacement);
    }
    characters.truncate(length);
    String::from_utf8(characters).map_err(|_| MobileError::Internal)
}

fn checked_passphrase_options(options: &PassphraseOptions) -> Result<usize, MobileError> {
    if !(MIN_WORD_COUNT..=MAX_WORD_COUNT).contains(&options.word_count)
        || !SEPARATORS.contains(&options.separator.as_str())
    {
        return Err(MobileError::InvalidInput);
    }
    usize::try_from(options.word_count).map_err(|_| MobileError::InvalidInput)
}

fn capitalised(word: &str) -> String {
    let mut characters = word.chars();
    match characters.next() {
        Some(first) => first.to_uppercase().chain(characters).collect(),
        None => String::new(),
    }
}

fn passphrase_with(
    options: &PassphraseOptions,
    draw: &mut impl FnMut() -> Result<u32, MobileError>,
) -> Result<String, MobileError> {
    let count = checked_passphrase_options(options)?;
    let words = wordlist();
    let mut picked = Vec::with_capacity(count);
    for _ in 0..count {
        let word = words[uniform_index(words.len(), draw)?];
        picked.push(if options.capitalize {
            capitalised(word)
        } else {
            word.to_string()
        });
    }
    if options.include_number {
        let index = uniform_index(picked.len(), draw)?;
        let digit = uniform_index(10, draw)?;
        picked[index].push_str(&digit.to_string());
    }
    Ok(picked.join(&options.separator))
}

fn rounded_bits(bits: f64) -> Result<u32, MobileError> {
    if !bits.is_finite() || bits < 0.0 {
        return Err(MobileError::Internal);
    }
    Ok(bits.round() as u32)
}

#[uniffi::export]
pub fn generate_password(options: PasswordOptions) -> Result<String, MobileError> {
    password_with(&options, &mut system_draw)
}

#[uniffi::export]
pub fn generate_passphrase(options: PassphraseOptions) -> Result<String, MobileError> {
    passphrase_with(&options, &mut system_draw)
}

#[uniffi::export]
pub fn password_entropy_bits(options: PasswordOptions) -> Result<u32, MobileError> {
    let pool: usize = character_sets(&options)?.iter().map(Vec::len).sum();
    rounded_bits(f64::from(options.length) * (pool as f64).log2())
}

#[uniffi::export]
pub fn passphrase_entropy_bits(options: PassphraseOptions) -> Result<u32, MobileError> {
    let count = checked_passphrase_options(&options)?;
    let word_bits = count as f64 * (wordlist().len() as f64).log2();
    let number_bits = if options.include_number {
        (count as f64 * 10.0).log2()
    } else {
        0.0
    };
    rounded_bits(word_bits + number_bits)
}

#[cfg(test)]
mod tests;
