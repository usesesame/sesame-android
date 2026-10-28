use std::collections::{HashMap, HashSet};

use super::*;

const WORDLIST_BYTES: usize = 62_144;
const WORDLIST_CHECKSUM: u64 = 0xd8c9_60f6_0306_3976;

fn password_options() -> PasswordOptions {
    PasswordOptions::default()
}

fn passphrase_options() -> PassphraseOptions {
    PassphraseOptions::default()
}

fn only(lowercase: bool, uppercase: bool, numbers: bool, symbols: bool) -> PasswordOptions {
    PasswordOptions {
        lowercase,
        uppercase,
        numbers,
        symbols,
        avoid_ambiguous: false,
        ..password_options()
    }
}

fn password(options: &PasswordOptions) -> String {
    generate_password(options.clone()).unwrap()
}

fn passphrase(options: &PassphraseOptions) -> String {
    generate_passphrase(options.clone()).unwrap()
}

fn is_symbol(character: char) -> bool {
    SYMBOLS.contains(character)
}

fn fnv1a(text: &str) -> u64 {
    text.bytes().fold(0xcbf2_9ce4_8422_2325, |hash, byte| {
        (hash ^ u64::from(byte)).wrapping_mul(0x0000_0100_0000_01b3)
    })
}

fn scripted(values: Vec<u32>) -> impl FnMut() -> Result<u32, MobileError> {
    let mut remaining = values.into_iter();
    move || remaining.next().ok_or(MobileError::Internal)
}

fn counting(seed: u64) -> impl FnMut() -> Result<u32, MobileError> {
    let mut state = seed | 1;
    move || {
        state ^= state << 13;
        state ^= state >> 7;
        state ^= state << 17;
        Ok((state >> 16) as u32)
    }
}

fn assert_even(counts: &[u32], draws: u32) {
    let expected = f64::from(draws) / counts.len() as f64;
    for count in counts {
        let deviation = (f64::from(*count) - expected).abs() / expected;
        assert!(
            deviation < 0.05,
            "bucket of {count} is more than 5% from {expected}"
        );
    }
}

#[test]
fn defaults_match_the_desktop_generator() {
    assert_eq!(
        password_options(),
        PasswordOptions {
            length: 20,
            lowercase: true,
            uppercase: true,
            numbers: true,
            symbols: true,
            avoid_ambiguous: true,
        }
    );
    assert_eq!(
        passphrase_options(),
        PassphraseOptions {
            word_count: 6,
            separator: "-".to_string(),
            capitalize: true,
            include_number: true,
        }
    );
}

#[test]
fn wordlist_has_the_expected_size_and_checksum() {
    let words = wordlist();
    assert_eq!(words.len(), 7776);
    assert_eq!(words.iter().collect::<HashSet<_>>().len(), 7776);
    assert!(words.iter().all(|word| !word.is_empty()
        && word
            .bytes()
            .all(|byte| byte.is_ascii_lowercase() || byte == b'-')));
    assert_eq!(WORDLIST_TEXT.len(), WORDLIST_BYTES);
    assert_eq!(fnv1a(WORDLIST_TEXT), WORDLIST_CHECKSUM);
}

#[test]
fn uniform_index_rejects_values_that_would_bias_the_result() {
    let limit = DRAW_RANGE / 6 * 6;
    assert_eq!(limit, 4_294_967_292);
    let mut draw = scripted(vec![u32::MAX, 4_294_967_292, 4_294_967_291]);
    assert_eq!(uniform_index(6, &mut draw).unwrap(), 5);
    assert!(matches!(draw(), Err(MobileError::Internal)));

    let mut draw = scripted(vec![4_294_967_292, 7]);
    assert_eq!(uniform_index(6, &mut draw).unwrap(), 1);
}

#[test]
fn uniform_index_maps_accepted_values_by_remainder() {
    for (value, expected) in [(0, 0), (5, 5), (6, 0), (13, 1)] {
        assert_eq!(
            uniform_index(6, &mut scripted(vec![value])).unwrap(),
            expected
        );
    }
    assert_eq!(uniform_index(1, &mut scripted(vec![u32::MAX])).unwrap(), 0);
    assert_eq!(
        uniform_index(DRAW_RANGE as usize, &mut scripted(vec![u32::MAX])).unwrap(),
        u32::MAX as usize
    );
}

#[test]
fn uniform_index_refuses_a_range_it_cannot_draw_from() {
    let mut draw = scripted(vec![0]);
    assert!(matches!(
        uniform_index(0, &mut draw),
        Err(MobileError::InvalidInput)
    ));
    assert!(matches!(
        uniform_index(DRAW_RANGE as usize + 1, &mut draw),
        Err(MobileError::InvalidInput)
    ));
}

#[test]
fn uniform_index_passes_on_a_failing_random_source() {
    assert!(matches!(
        uniform_index(10, &mut scripted(vec![])),
        Err(MobileError::Internal)
    ));
}

#[test]
fn uniform_index_stays_in_range_and_reaches_every_value() {
    let mut seen = HashSet::new();
    for _ in 0..2000 {
        let value = uniform_index(10, &mut system_draw).unwrap();
        assert!(value < 10);
        seen.insert(value);
    }
    assert_eq!(seen.len(), 10);
}

#[test]
fn uniform_index_is_even_over_many_draws() {
    let mut counts = [0_u32; 7];
    for _ in 0..70_000 {
        counts[uniform_index(7, &mut system_draw).unwrap()] += 1;
    }
    assert_even(&counts, 70_000);
}

#[test]
fn password_has_exactly_the_requested_length() {
    for length in [12, 20, 33, 64] {
        let options = PasswordOptions {
            length,
            ..password_options()
        };
        assert_eq!(password(&options).chars().count(), length as usize);
    }
}

#[test]
fn password_length_bounds_are_enforced() {
    for length in [0, 1, 11, 65, 1000, u32::MAX] {
        let options = PasswordOptions {
            length,
            ..password_options()
        };
        assert!(matches!(
            generate_password(options.clone()),
            Err(MobileError::InvalidInput)
        ));
        assert!(matches!(
            password_entropy_bits(options),
            Err(MobileError::InvalidInput)
        ));
    }
    for length in [12, 64] {
        let options = PasswordOptions {
            length,
            ..password_options()
        };
        assert!(generate_password(options).is_ok());
    }
}

#[test]
fn password_needs_at_least_one_character_class() {
    let options = only(false, false, false, false);
    assert!(matches!(
        generate_password(options.clone()),
        Err(MobileError::InvalidInput)
    ));
    assert!(matches!(
        password_entropy_bits(options),
        Err(MobileError::InvalidInput)
    ));
}

#[test]
fn password_includes_every_selected_class_at_least_once() {
    let options = PasswordOptions {
        length: 12,
        ..only(true, true, true, true)
    };
    for _ in 0..300 {
        let value = password(&options);
        assert!(value.chars().any(|c| c.is_ascii_lowercase()), "{value}");
        assert!(value.chars().any(|c| c.is_ascii_uppercase()), "{value}");
        assert!(value.chars().any(|c| c.is_ascii_digit()), "{value}");
        assert!(value.chars().any(is_symbol), "{value}");
    }
}

#[test]
fn password_guarantee_holds_when_a_deterministic_source_never_picks_a_class_twice() {
    for seed in 1..200 {
        let options = PasswordOptions {
            length: 12,
            ..only(true, true, true, true)
        };
        let value = password_with(&options, &mut counting(seed)).unwrap();
        assert!(value.chars().any(|c| c.is_ascii_lowercase()));
        assert!(value.chars().any(|c| c.is_ascii_uppercase()));
        assert!(value.chars().any(|c| c.is_ascii_digit()));
        assert!(value.chars().any(is_symbol));
    }
}

#[test]
fn password_guarantee_holds_for_every_combination_of_classes() {
    for mask in 1_u8..16 {
        let options = PasswordOptions {
            length: 12,
            ..only(mask & 1 != 0, mask & 2 != 0, mask & 4 != 0, mask & 8 != 0)
        };
        for _ in 0..40 {
            let value = password(&options);
            assert_eq!(
                value.chars().any(|c| c.is_ascii_lowercase()),
                options.lowercase,
                "{value}"
            );
            assert_eq!(
                value.chars().any(|c| c.is_ascii_uppercase()),
                options.uppercase,
                "{value}"
            );
            assert_eq!(
                value.chars().any(|c| c.is_ascii_digit()),
                options.numbers,
                "{value}"
            );
            assert_eq!(value.chars().any(is_symbol), options.symbols, "{value}");
        }
    }
}

#[test]
fn password_uses_only_the_selected_classes() {
    let options = PasswordOptions {
        length: 64,
        ..only(true, false, true, false)
    };
    for _ in 0..50 {
        assert!(password(&options)
            .chars()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit()));
    }
    let symbols = PasswordOptions {
        length: 64,
        ..only(false, false, false, true)
    };
    assert!(password(&symbols).chars().all(is_symbol));
}

#[test]
fn password_character_sets_match_the_desktop() {
    assert_eq!(LOWERCASE, "abcdefghijklmnopqrstuvwxyz");
    assert_eq!(UPPERCASE, "ABCDEFGHIJKLMNOPQRSTUVWXYZ");
    assert_eq!(NUMBERS, "0123456789");
    assert_eq!(SYMBOLS, "!@#$%^&*()-_=+[]{};:,.?");
    assert_eq!(AMBIGUOUS, "Il1O0o");
}

#[test]
fn password_can_contain_every_ambiguous_character_unless_asked_to_avoid_them() {
    let options = PasswordOptions {
        length: 64,
        avoid_ambiguous: false,
        ..password_options()
    };
    let mut seen = HashSet::new();
    for _ in 0..400 {
        seen.extend(password(&options).chars());
    }
    for character in AMBIGUOUS.chars() {
        assert!(seen.contains(&character), "{character} never appeared");
    }
}

#[test]
fn password_leaves_out_ambiguous_characters_when_asked() {
    let options = PasswordOptions {
        length: 64,
        avoid_ambiguous: true,
        ..password_options()
    };
    for _ in 0..100 {
        assert!(!password(&options).chars().any(|c| AMBIGUOUS.contains(c)));
    }
}

#[test]
fn password_still_has_every_class_when_ambiguous_characters_are_left_out() {
    let options = PasswordOptions {
        length: 12,
        avoid_ambiguous: true,
        ..password_options()
    };
    for _ in 0..200 {
        let value = password(&options);
        assert!(value.chars().any(|c| c.is_ascii_lowercase()));
        assert!(value.chars().any(|c| c.is_ascii_uppercase()));
        assert!(value.chars().any(|c| c.is_ascii_digit()));
        assert!(value.chars().any(is_symbol));
    }
}

#[test]
fn passwords_are_not_repeated() {
    let seen: HashSet<String> = (0..50).map(|_| password(&password_options())).collect();
    assert_eq!(seen.len(), 50);
}

#[test]
fn password_does_not_keep_the_guaranteed_characters_in_fixed_positions() {
    let options = PasswordOptions {
        length: 12,
        ..password_options()
    };
    let firsts: HashSet<char> = (0..100)
        .filter_map(|_| password(&options).chars().next())
        .collect();
    assert!(firsts.len() > 3);
}

#[test]
fn password_letters_are_evenly_spread() {
    let options = PasswordOptions {
        length: 64,
        ..only(true, false, false, false)
    };
    let mut counts = [0_u32; 26];
    for _ in 0..4000 {
        for byte in password(&options).bytes() {
            counts[usize::from(byte - b'a')] += 1;
        }
    }
    assert_even(&counts, 4000 * 64);
}

#[test]
fn password_entropy_follows_the_pool_and_the_length() {
    assert_eq!(password_entropy_bits(password_options()).unwrap(), 126);
    let full = PasswordOptions {
        avoid_ambiguous: false,
        ..password_options()
    };
    assert_eq!(password_entropy_bits(full.clone()).unwrap(), 128);
    let shorter = PasswordOptions {
        length: 12,
        ..full.clone()
    };
    assert_eq!(password_entropy_bits(shorter).unwrap(), 77);
    let letters = PasswordOptions {
        lowercase: true,
        uppercase: false,
        numbers: false,
        symbols: false,
        ..full
    };
    assert_eq!(password_entropy_bits(letters).unwrap(), 94);
}

#[test]
fn passphrase_has_the_requested_number_of_words() {
    for word_count in 4..=12 {
        for separator in SEPARATORS {
            let options = PassphraseOptions {
                word_count,
                separator: separator.to_string(),
                capitalize: false,
                include_number: false,
            };
            let value = passphrase(&options);
            let words = word_count as usize;
            if separator != "-" {
                assert_eq!(value.split(separator).count(), words);
            } else {
                assert!(value.split(separator).count() >= words);
            }
        }
    }
}

#[test]
fn passphrase_bounds_are_enforced() {
    for word_count in [0, 1, 3, 13, 100, u32::MAX] {
        let options = PassphraseOptions {
            word_count,
            ..passphrase_options()
        };
        assert!(matches!(
            generate_passphrase(options.clone()),
            Err(MobileError::InvalidInput)
        ));
        assert!(matches!(
            passphrase_entropy_bits(options),
            Err(MobileError::InvalidInput)
        ));
    }
    for word_count in [4, 12] {
        let options = PassphraseOptions {
            word_count,
            ..passphrase_options()
        };
        assert!(generate_passphrase(options).is_ok());
    }
}

#[test]
fn passphrase_accepts_only_the_four_separators_of_the_desktop() {
    for separator in ["-", "_", ".", " "] {
        let options = PassphraseOptions {
            separator: separator.to_string(),
            ..passphrase_options()
        };
        assert!(generate_passphrase(options).is_ok());
    }
    for separator in ["", "--", "x", ",", "a-", "\n", "\u{2014}"] {
        let options = PassphraseOptions {
            separator: separator.to_string(),
            ..passphrase_options()
        };
        assert!(matches!(
            generate_passphrase(options.clone()),
            Err(MobileError::InvalidInput)
        ));
        assert!(matches!(
            passphrase_entropy_bits(options),
            Err(MobileError::InvalidInput)
        ));
    }
}

#[test]
fn passphrase_words_come_from_the_wordlist() {
    let known: HashSet<&str> = wordlist().iter().copied().collect();
    let options = PassphraseOptions {
        word_count: 12,
        separator: " ".to_string(),
        capitalize: false,
        include_number: false,
    };
    for _ in 0..100 {
        for word in passphrase(&options).split(' ') {
            assert!(known.contains(word), "{word}");
        }
    }
}

#[test]
fn passphrase_capitalises_every_word_or_none() {
    let capitalised = PassphraseOptions {
        word_count: 12,
        separator: " ".to_string(),
        capitalize: true,
        include_number: false,
    };
    for _ in 0..50 {
        for word in passphrase(&capitalised).split(' ') {
            assert!(word.chars().next().is_some_and(|c| c.is_ascii_uppercase()));
            assert!(word.chars().skip(1).all(|c| !c.is_ascii_uppercase()));
        }
    }
    let plain = PassphraseOptions {
        capitalize: false,
        ..capitalised
    };
    for _ in 0..50 {
        assert!(!passphrase(&plain).chars().any(|c| c.is_ascii_uppercase()));
    }
}

#[test]
fn passphrase_number_is_one_digit_appended_to_one_word() {
    let with_number = PassphraseOptions {
        word_count: 12,
        separator: " ".to_string(),
        capitalize: false,
        include_number: true,
    };
    let mut positions = HashSet::new();
    let mut digits = HashSet::new();
    for _ in 0..600 {
        let value = passphrase(&with_number);
        let words: Vec<&str> = value.split(' ').collect();
        let numbered: Vec<usize> = words
            .iter()
            .enumerate()
            .filter(|(_, word)| word.ends_with(|c: char| c.is_ascii_digit()))
            .map(|(index, _)| index)
            .collect();
        assert_eq!(numbered.len(), 1, "{value}");
        assert_eq!(value.chars().filter(char::is_ascii_digit).count(), 1);
        positions.insert(numbered[0]);
        digits.extend(value.chars().filter(char::is_ascii_digit));
    }
    assert_eq!(positions.len(), 12);
    assert_eq!(digits.len(), 10);
    let without = PassphraseOptions {
        include_number: false,
        ..with_number
    };
    for _ in 0..50 {
        assert!(!passphrase(&without).chars().any(|c| c.is_ascii_digit()));
    }
}

#[test]
fn passphrase_joins_with_the_chosen_separator() {
    let options = PassphraseOptions {
        word_count: 5,
        separator: "_".to_string(),
        capitalize: false,
        include_number: false,
    };
    let value = passphrase(&options);
    assert_eq!(value.split('_').count(), 5);
    assert!(!value.contains(' '));
}

#[test]
fn passphrases_are_not_repeated() {
    let seen: HashSet<String> = (0..50).map(|_| passphrase(&passphrase_options())).collect();
    assert_eq!(seen.len(), 50);
}

#[test]
fn passphrase_words_are_evenly_spread_over_the_wordlist() {
    let index: HashMap<&str, usize> = wordlist()
        .iter()
        .enumerate()
        .map(|(position, word)| (*word, position))
        .collect();
    let options = PassphraseOptions {
        word_count: 4,
        separator: " ".to_string(),
        capitalize: false,
        include_number: false,
    };
    let mut counts = [0_u32; 8];
    for _ in 0..20_000 {
        for word in passphrase(&options).split(' ') {
            counts[index[word] * 8 / wordlist().len()] += 1;
        }
    }
    assert_even(&counts, 80_000);
}

#[test]
fn passphrase_entropy_follows_the_word_count_and_the_number() {
    assert_eq!(passphrase_entropy_bits(passphrase_options()).unwrap(), 83);
    let plain = PassphraseOptions {
        include_number: false,
        ..passphrase_options()
    };
    assert_eq!(passphrase_entropy_bits(plain).unwrap(), 78);
    let shortest = PassphraseOptions {
        word_count: 4,
        include_number: false,
        ..passphrase_options()
    };
    assert_eq!(passphrase_entropy_bits(shortest).unwrap(), 52);
    let longest = PassphraseOptions {
        word_count: 12,
        ..passphrase_options()
    };
    assert_eq!(passphrase_entropy_bits(longest).unwrap(), 162);
}

#[test]
fn the_same_scripted_draws_give_the_same_output() {
    let first = password_with(&password_options(), &mut counting(7)).unwrap();
    let second = password_with(&password_options(), &mut counting(7)).unwrap();
    let other = password_with(&password_options(), &mut counting(8)).unwrap();
    assert_eq!(first, second);
    assert_ne!(first, other);
    assert_eq!(first.len(), 20);
}

#[test]
fn a_failing_random_source_returns_an_error_and_no_text() {
    assert!(matches!(
        password_with(&password_options(), &mut scripted(vec![1, 2, 3])),
        Err(MobileError::Internal)
    ));
    assert!(matches!(
        passphrase_with(&passphrase_options(), &mut scripted(vec![1])),
        Err(MobileError::Internal)
    ));
}
