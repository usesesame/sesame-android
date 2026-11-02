use super::*;
use crate::error::MobileError;
use crate::imports::MAX_IMPORT_BYTES;

const ERRORS: [MobileError; 4] = [
    MobileError::ImportUnknownFormat,
    MobileError::ImportTooLarge,
    MobileError::ImportParseFailed,
    MobileError::ImportStale,
];

#[test]
fn an_unknown_format_is_refused_without_reading_the_file() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    for format in [
        "",
        "csv",
        "Bitwarden-JSON",
        "bitwarden-json ",
        "../bitwarden-json",
        "keepassxc-xml",
    ] {
        assert_eq!(
            core.preview_import(format, CHROME_CSV.as_bytes()).err(),
            Some(MobileError::ImportUnknownFormat),
            "{format:?}"
        );
    }
}

#[test]
fn a_file_over_25_mib_is_too_large_and_one_at_the_limit_is_read() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let over = vec![b'a'; MAX_IMPORT_BYTES + 1];
    assert_eq!(
        core.preview_import("chrome-csv", &over).err(),
        Some(MobileError::ImportTooLarge)
    );
    drop(over);
    let exact = vec![b'a'; MAX_IMPORT_BYTES];
    assert_eq!(
        core.preview_import("chrome-csv", &exact).err(),
        Some(MobileError::ImportParseFailed)
    );
}

#[test]
fn text_that_is_not_utf8_or_not_the_chosen_format_fails_to_parse() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let mut not_text = CHROME_CSV.as_bytes().to_vec();
    not_text.push(0xff);
    assert_eq!(
        core.preview_import("chrome-csv", &not_text).err(),
        Some(MobileError::ImportParseFailed)
    );
    assert_eq!(
        core.preview_import("chrome-csv", b"").err(),
        Some(MobileError::ImportParseFailed)
    );
    assert_eq!(
        core.preview_import("aegis-json", CHROME_CSV.as_bytes())
            .err(),
        Some(MobileError::ImportParseFailed)
    );
    assert_eq!(
        core.preview_import("bitwarden-json", LASTPASS_CSV.as_bytes())
            .err(),
        Some(MobileError::ImportParseFailed)
    );
}

#[test]
fn a_parse_failure_echoes_none_of_the_file() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let broken_json = r#"{"items": [{"type": 1, "name": "echo-needle-title", "login": {"password": "echo-needle-password""#;
    let wrong_csv = "echo-needle-header,echo-needle-other\necho-needle-cell,echo-needle-secret\n";
    for (format, content) in [
        ("bitwarden-json", broken_json),
        ("lastpass-csv", wrong_csv),
        ("aegis-json", broken_json),
    ] {
        let error = core
            .preview_import(format, content.as_bytes())
            .expect_err("a parse failure");
        assert_eq!(error, MobileError::ImportParseFailed);
        let shown = format!("{error:?} {error}");
        assert!(!shown.contains("echo-needle"), "{shown}");
    }
}

#[test]
fn the_import_errors_have_fixed_messages_that_name_no_content() {
    for error in ERRORS {
        let shown = error.to_string();
        assert!(!shown.is_empty());
        assert!(!shown.contains('{') && !shown.contains('"'), "{shown}");
    }
}

#[test]
fn a_locked_session_refuses_before_looking_at_the_format_or_the_file() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    core.lock();
    for (format, content) in [
        ("chrome-csv", CHROME_CSV.as_bytes()),
        ("not-a-format", CHROME_CSV.as_bytes()),
        ("chrome-csv", &[0xff, 0xfe][..]),
    ] {
        assert_eq!(
            core.preview_import(format, content).err(),
            Some(MobileError::Locked)
        );
    }
    assert_eq!(
        core.commit_import("anything", true).err(),
        Some(MobileError::Locked)
    );
}
