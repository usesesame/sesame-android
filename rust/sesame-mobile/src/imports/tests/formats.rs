use super::*;
use crate::imports::{import_formats, ImportReason, MAX_IMPORT_BYTES};

const DESKTOP_FORMATS: [(&str, &str); 19] = [
    ("bitwarden-json", "Bitwarden JSON (recommended)"),
    ("bitwarden-csv", "Bitwarden CSV"),
    ("dashlane-csv", "Dashlane CSV"),
    ("lastpass-csv", "LastPass CSV"),
    ("onepassword-csv", "1Password CSV"),
    ("keepass-kdbx", "KeePassXC"),
    ("keepass-csv", "KeePass CSV"),
    ("chrome-csv", "Google Chrome CSV"),
    ("edge-csv", "Microsoft Edge CSV"),
    ("brave-csv", "Brave CSV"),
    ("google-csv", "Google Password Manager CSV"),
    ("apple-csv", "Apple Passwords CSV"),
    ("firefox-csv", "Firefox CSV"),
    ("proton-pass-csv", "Proton Pass CSV"),
    ("keeper-csv", "Keeper CSV"),
    ("nordpass-csv", "NordPass CSV"),
    ("otpauth-txt", "Authenticator app (otpauth links)"),
    ("aegis-json", "Aegis JSON"),
    ("2fas-json", "2FAS JSON"),
];

struct Expected {
    format: &'static str,
    export: &'static str,
    logins: u32,
    notes: u32,
    accepted: u32,
    retained: u32,
    unsupported: u32,
    malformed: u32,
}

const CHROME: &str = include_str!("../../../tests/fixtures/imports/chrome.csv");

const EXPECTED: [Expected; 18] = [
    Expected {
        format: "bitwarden-json",
        export: include_str!("../../../tests/fixtures/imports/bitwarden.json"),
        logins: 2,
        notes: 1,
        accepted: 2,
        retained: 1,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "bitwarden-csv",
        export: include_str!("../../../tests/fixtures/imports/bitwarden.csv"),
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 1,
        malformed: 0,
    },
    Expected {
        format: "dashlane-csv",
        export: include_str!("../../../tests/fixtures/imports/dashlane.csv"),
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "lastpass-csv",
        export: include_str!("../../../tests/fixtures/imports/lastpass.csv"),
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "onepassword-csv",
        export: include_str!("../../../tests/fixtures/imports/onepassword.csv"),
        logins: 2,
        notes: 0,
        accepted: 0,
        retained: 2,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "keepass-csv",
        export: include_str!("../../../tests/fixtures/imports/keepass.csv"),
        logins: 1,
        notes: 0,
        accepted: 1,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "chrome-csv",
        export: CHROME,
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "edge-csv",
        export: CHROME,
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "brave-csv",
        export: CHROME,
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "google-csv",
        export: CHROME,
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "apple-csv",
        export: include_str!("../../../tests/fixtures/imports/apple-passwords.csv"),
        logins: 1,
        notes: 0,
        accepted: 1,
        retained: 0,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "firefox-csv",
        export: include_str!("../../../tests/fixtures/imports/firefox.csv"),
        logins: 1,
        notes: 0,
        accepted: 0,
        retained: 1,
        unsupported: 0,
        malformed: 0,
    },
    Expected {
        format: "proton-pass-csv",
        export: include_str!("../../../tests/fixtures/imports/proton-pass.csv"),
        logins: 3,
        notes: 0,
        accepted: 3,
        retained: 0,
        unsupported: 1,
        malformed: 0,
    },
    Expected {
        format: "keeper-csv",
        export: include_str!("../../../tests/fixtures/imports/keeper.csv"),
        logins: 1,
        notes: 0,
        accepted: 0,
        retained: 1,
        unsupported: 1,
        malformed: 0,
    },
    Expected {
        format: "nordpass-csv",
        export: include_str!("../../../tests/fixtures/imports/nordpass.csv"),
        logins: 1,
        notes: 0,
        accepted: 0,
        retained: 1,
        unsupported: 3,
        malformed: 0,
    },
    Expected {
        format: "otpauth-txt",
        export: include_str!("../../../tests/fixtures/imports/otpauth-list-mixed.txt"),
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 3,
        malformed: 1,
    },
    Expected {
        format: "aegis-json",
        export: include_str!("../../../tests/fixtures/imports/aegis-vault-1-db-3-mixed.json"),
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 2,
        malformed: 2,
    },
    Expected {
        format: "2fas-json",
        export: include_str!("../../../tests/fixtures/imports/2fas-schema-4-mixed.json"),
        logins: 2,
        notes: 0,
        accepted: 2,
        retained: 0,
        unsupported: 3,
        malformed: 1,
    },
];

#[test]
fn the_list_has_the_desktop_formats_in_the_desktop_order() {
    let listed: Vec<(String, String)> = import_formats()
        .into_iter()
        .map(|format| (format.id, format.name))
        .collect();
    let expected: Vec<(String, String)> = DESKTOP_FORMATS
        .iter()
        .map(|(id, name)| (id.to_string(), name.to_string()))
        .collect();
    assert_eq!(listed, expected);
}

#[test]
fn the_three_authenticator_formats_are_marked_and_extensions_follow_the_desktop_picker() {
    for format in import_formats() {
        let authenticator = matches!(
            format.id.as_str(),
            "otpauth-txt" | "aegis-json" | "2fas-json"
        );
        assert_eq!(format.authenticator, authenticator, "{}", format.id);
        let extension = match format.id.as_str() {
            "otpauth-txt" => "txt",
            "keepass-kdbx" => "kdbx",
            "bitwarden-json" | "aegis-json" | "2fas-json" => "json",
            _ => "csv",
        };
        assert_eq!(format.extension, extension, "{}", format.id);
    }
}

#[test]
fn every_listed_export_format_has_a_fixture_in_this_table() {
    let tabled: Vec<&str> = EXPECTED.iter().map(|case| case.format).collect();
    let listed: Vec<String> = import_formats()
        .into_iter()
        .map(|format| format.id)
        .filter(|format| format != "keepass-kdbx")
        .collect();
    assert_eq!(listed, tabled);
}

#[test]
fn each_format_previews_its_fixture_with_the_core_accounting() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    for case in &EXPECTED {
        let preview = core
            .preview_import(case.format, case.export.as_bytes())
            .unwrap_or_else(|error| panic!("{}: {error:?}", case.format));
        assert_eq!(preview.total_entries, case.logins, "{} logins", case.format);
        assert_eq!(preview.secure_notes, case.notes, "{} notes", case.format);
        let accounting = &preview.accounting;
        assert_eq!(
            accounting.accepted, case.accepted,
            "{} accepted",
            case.format
        );
        assert_eq!(
            accounting.retained, case.retained,
            "{} retained",
            case.format
        );
        assert_eq!(
            accounting.unsupported, case.unsupported,
            "{} unsupported",
            case.format
        );
        assert_eq!(
            accounting.malformed, case.malformed,
            "{} malformed",
            case.format
        );
        assert_eq!(
            accounting.supplied,
            accounting.accepted
                + accounting.retained
                + accounting.unsupported
                + accounting.malformed,
            "{} supplied",
            case.format
        );
        let reasons: u32 = accounting.reasons.iter().map(|known| known.count).sum();
        assert_eq!(
            reasons,
            accounting.unsupported + accounting.malformed,
            "{}",
            case.format
        );
        assert_eq!(
            preview.intentionally_omitted_items, accounting.unsupported,
            "{} omitted",
            case.format
        );
        assert!(!preview.token.is_empty());
        assert_eq!(item_count(&core), 0, "{} must not write", case.format);
    }
}

#[test]
fn the_authenticator_fixtures_report_the_core_reasons() {
    let reasons_of = |format: &str, export: &str| {
        let directory = TestDir::new();
        let mut core = empty_core(&directory);
        let preview = core
            .preview_import(format, export.as_bytes())
            .expect("preview");
        let mut reasons: Vec<(ImportReason, u32)> = preview
            .accounting
            .reasons
            .iter()
            .map(|known| (known.reason, known.count))
            .collect();
        reasons.sort_by_key(|(reason, _)| format!("{reason:?}"));
        reasons
    };
    let aegis = reasons_of("aegis-json", EXPECTED[16].export);
    assert_eq!(
        aegis,
        vec![
            (ImportReason::CounterBasedCode, 1),
            (ImportReason::SteamCode, 1),
            (ImportReason::UnknownAlgorithm, 1),
            (ImportReason::UnusableCode, 1),
        ]
    );
    let twofas = reasons_of("2fas-json", EXPECTED[17].export);
    assert_eq!(
        twofas,
        vec![
            (ImportReason::CounterBasedCode, 1),
            (ImportReason::SteamCode, 1),
            (ImportReason::UnsupportedAlgorithm, 1),
            (ImportReason::UnusableCode, 1),
        ]
    );
    let otpauth = reasons_of("otpauth-txt", EXPECTED[15].export);
    assert_eq!(
        otpauth,
        vec![
            (ImportReason::CounterBasedCode, 1),
            (ImportReason::SteamCode, 1),
            (ImportReason::TransferLink, 1),
            (ImportReason::UnusableCode, 1),
        ]
    );
}

#[test]
fn a_bitwarden_json_export_with_every_item_type_counts_each_kind() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let preview = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview");
    assert_eq!(preview.total_entries, 1);
    assert_eq!(preview.secure_notes, 1);
    assert_eq!(preview.cards, 1);
    assert_eq!(preview.identities, 1);
    assert_eq!(preview.ssh_keys, 1);
    assert_eq!(preview.preserved_legacy_fields, 1);
    assert_eq!(preview.accounting.supplied, 5);
    assert_eq!(preview.accounting.accepted, 4);
    assert_eq!(preview.accounting.retained, 1);
    assert_eq!(preview.fidelity.logins.legacy, 1);
    assert!(preview.fidelity.cards.imported > 0);
    assert!(preview.fidelity.ssh_keys.imported > 0);
}

#[test]
fn the_size_limit_is_the_core_limit_of_25_mib() {
    assert_eq!(MAX_IMPORT_BYTES, 25 * 1024 * 1024);
}
