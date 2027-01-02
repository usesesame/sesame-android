use std::collections::HashSet;

use super::*;
use crate::error::MobileError;
use crate::fixtures::{add_all_kinds, build_vault, EXCLUDED_NEEDLES, FIXTURE_PASSWORD};
use crate::session::{open_vault, SessionCore};
use crate::test_support::TestDir;
use sesame_core::password_analysis::check_new_master_password;
use sesame_core::types::{TaggedItem, VaultEntry, VaultPayload};
use sesame_core::util::unix_timestamp;

const REUSED_ALPHA: &str = "Vq8!needlereusedalpha#Lm29";
const REUSED_BETA: &str = "Hx3$needlereusedbeta&Wp70";
const WEAK_SHORT: &str = "wk4Q!zx";
const COMMON: &str = "letmein";
const PATTERN: &str = "Rt5#qwerty-needlerun-9Zb";
const ACCOUNT_TOKEN: &str = "Wk2!harbor-needlenote-Vn83";
const OLD: &str = "Gp6%needleoldpw=Tc14";
const CLEAN: &str = "Mn4^needlefresh+Rb52";
const UNMIGRATED: &str = "Sd9&needleunmigrated-Fh64";
const TRASHED: &str = "tr4!needletrashedweak";

const PLANTED: [&str; 10] = [
    REUSED_ALPHA,
    REUSED_BETA,
    WEAK_SHORT,
    COMMON,
    PATTERN,
    ACCOUNT_TOKEN,
    OLD,
    CLEAN,
    UNMIGRATED,
    TRASHED,
];

fn entry(id: &str, title: &str, username: &str, password: &str) -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = id.to_string();
    entry.title = title.to_string();
    entry.username = username.to_string();
    entry.url = "https://service.example.test".to_string();
    entry.password = password.to_string();
    entry.totp = Some("JBSWY3DPEHPK3PXP".into());
    entry.recovery_not_applicable = true;
    entry.revision = 1;
    entry.password_updated_at = unix_timestamp();
    entry
}

fn plant(payload: &mut VaultPayload) {
    add_all_kinds(payload);
    let mut old = entry("old-1", "Ivy Archive", "ivy.person", OLD);
    old.password_updated_at = 1;
    let mut unmigrated = entry("unmigrated-1", "Juniper Desk", "juniper.person", UNMIGRATED);
    unmigrated.password_updated_at = 0;
    let mut code_only = entry("code-only", "Kestrel Codes", "kestrel.person", "");
    code_only.totp = Some("JBSWY3DPEHPK3PXP".to_string());
    payload.entries.extend([
        entry("reuse-1", "Birch Shop", "birch.person", REUSED_ALPHA),
        entry("reuse-2", "aspen Forum", "aspen.person", REUSED_ALPHA),
        entry("reuse-3", "Cedar Cloud", "cedar.person", REUSED_ALPHA),
        entry("reuse-4", "Elm Router", "elm.person", REUSED_BETA),
        entry("reuse-5", "Dune Router", "dune.person", REUSED_BETA),
        entry("weak-1", "Fjord Weak", "fjord.person", WEAK_SHORT),
        entry("common-1", "Glacier Common", "glacier.person", COMMON),
        entry("pattern-1", "Hazel Pattern", "hazel.person", PATTERN),
        entry("token-1", "Harbor Token", "token.person", ACCOUNT_TOKEN),
        old,
        unmigrated,
        code_only,
        entry("clean-1", "Lantern Clean", "lantern.person", CLEAN),
    ]);
    let trashed = entry("trashed-1", "Trashed Weak", "trashed.person", TRASHED);
    sesame_core::trash::trash_item(payload, TaggedItem::Login(trashed));
}

fn planted_vault(directory: &TestDir) -> String {
    let path = directory.path("health.sesame");
    build_vault(&path, plant).expect("planted vault");
    path.to_string_lossy().into_owned()
}

fn report() -> HealthReport {
    let directory = TestDir::new();
    let path = planted_vault(&directory);
    let vault =
        open_vault(std::path::Path::new(&path), FIXTURE_PASSWORD.as_bytes()).expect("vault");
    health(&vault).expect("report")
}

fn category(report: &HealthReport, kind: FindingKind) -> &HealthCategory {
    report
        .categories
        .iter()
        .find(|category| category.kind == kind)
        .expect("category")
}

fn ids(category: &HealthCategory) -> Vec<&str> {
    category.items.iter().map(|item| item.id.as_str()).collect()
}

#[test]
fn the_report_lists_categories_in_order() {
    let report = report();
    let order: Vec<FindingKind> = report.categories.iter().map(|c| c.kind).collect();
    assert_eq!(
        order,
        vec![
            FindingKind::Weak,
            FindingKind::Common,
            FindingKind::Reused,
            FindingKind::CompromisedPattern,
            FindingKind::ExpiredCard,
            FindingKind::ExpiringCard,
            FindingKind::Old,
            FindingKind::Duplicate,
            FindingKind::MissingWebsite,
            FindingKind::MissingTwoFactor,
            FindingKind::MissingRecovery,
            FindingKind::TwoFactorSite,
        ]
    );
    for category in &report.categories {
        assert_eq!(category.count as usize, category.items.len());
    }
}

#[test]
fn each_finding_kind_lists_the_logins_the_core_flags_in_title_order() {
    let report = report();
    assert_eq!(
        ids(category(&report, FindingKind::Reused)),
        vec!["reuse-2", "reuse-1", "reuse-3", "reuse-5", "reuse-4"]
    );
    assert_eq!(
        ids(category(&report, FindingKind::CompromisedPattern)),
        vec!["pattern-1"]
    );
    assert_eq!(
        ids(category(&report, FindingKind::Weak)),
        vec!["weak-1", "common-1"]
    );
    assert_eq!(
        ids(category(&report, FindingKind::Common)),
        vec!["common-1"]
    );
    assert_eq!(ids(category(&report, FindingKind::Old)), vec!["old-1"]);
}

#[test]
fn items_carry_the_title_the_username_and_every_kind_they_have() {
    let report = report();
    let common = category(&report, FindingKind::Common);
    assert_eq!(
        common.items,
        vec![HealthItem {
            id: "common-1".to_string(),
            item_kind: ItemKind::Login,
            title: "Glacier Common".to_string(),
            subtitle: "glacier.person".to_string(),
            kinds: vec![FindingKind::Weak, FindingKind::Common],
        }]
    );
}

#[test]
fn reused_logins_come_back_as_numbered_groups_in_title_order() {
    let report = report();
    assert_eq!(
        report.reuse_groups,
        vec![
            ReuseGroup {
                group: 1,
                item_ids: vec!["reuse-2".into(), "reuse-1".into(), "reuse-3".into()],
            },
            ReuseGroup {
                group: 2,
                item_ids: vec!["reuse-5".into(), "reuse-4".into()],
            },
        ]
    );
}

#[test]
fn an_unmigrated_age_a_code_only_login_a_site_name_and_a_trashed_login_are_not_findings() {
    let report = report();
    let flagged: Vec<&str> = report
        .categories
        .iter()
        .flat_map(|category| category.items.iter().map(|item| item.id.as_str()))
        .collect();
    for id in [
        "unmigrated-1",
        "code-only",
        "token-1",
        "clean-1",
        "trashed-1",
    ] {
        assert!(!flagged.contains(&id), "{id} was flagged");
    }
}

#[test]
fn only_a_password_problem_makes_a_login_need_a_look() {
    let mut payload = VaultPayload::default();
    let mut imported = entry("imported", "Imported", "imported.person", CLEAN);
    imported.url = String::new();
    imported.totp = None;
    imported.recovery_not_applicable = false;
    imported.password_updated_at = 1;
    let copies = ["copy-1", "copy-2"].map(|id| entry(id, "Copy", "copy.person", REUSED_ALPHA));
    payload.entries.push(imported);
    payload.entries.extend(copies);
    let report = report_for(&payload).expect("report");
    for kind in [
        FindingKind::Old,
        FindingKind::MissingWebsite,
        FindingKind::MissingTwoFactor,
        FindingKind::MissingRecovery,
    ] {
        assert_eq!(ids(category(&report, kind)), vec!["imported"]);
    }
    assert_eq!(report.login_count, 3);
    assert_eq!(report.clean_count, 1);
}

#[test]
fn only_logins_are_counted_and_the_rest_have_no_password_problem() {
    let report = report();
    let flagged: HashSet<&str> = report
        .categories
        .iter()
        .filter(|category| category.kind.needs_a_look())
        .flat_map(|category| category.items.iter().map(|item| item.id.as_str()))
        .collect();
    assert_eq!(report.login_count, 14);
    assert_eq!(report.clean_count as usize, 14 - flagged.len());
}

#[test]
fn the_kinds_match_the_cores_own_snapshot_for_every_login() {
    let directory = TestDir::new();
    let path = planted_vault(&directory);
    let vault =
        open_vault(std::path::Path::new(&path), FIXTURE_PASSWORD.as_bytes()).expect("vault");
    let report = health(&vault).expect("report");
    let snapshot = vault.snapshot();
    assert_eq!(snapshot.entries.len(), report.login_count as usize);
    for summary in snapshot.entries {
        let mut expected: Vec<FindingKind> = summary
            .password_issues
            .iter()
            .filter_map(|issue| FindingKind::from_core(issue.kind))
            .collect();
        expected.sort();
        let observed: Vec<FindingKind> = report
            .categories
            .iter()
            .flat_map(|category| {
                category
                    .items
                    .iter()
                    .filter(|item| item.id == summary.id)
                    .map(move |_| category.kind)
            })
            .collect();
        assert_eq!(observed, expected, "kinds differ for {}", summary.id);
    }
}

#[test]
fn the_report_holds_no_password_hash_or_fragment_of_one() {
    let text = format!("{:?}", report()).to_lowercase();
    for password in PLANTED {
        let lowered = password.to_lowercase();
        assert!(!text.contains(&lowered), "the report holds {password}");
        let characters: Vec<char> = lowered.chars().collect();
        let window = characters.len().min(8);
        for fragment in characters.windows(window) {
            let fragment: String = fragment.iter().collect();
            assert!(
                !text.contains(&fragment),
                "the report holds a piece of {password}"
            );
        }
    }
    for needle in EXCLUDED_NEEDLES {
        assert!(!text.contains(needle), "the report holds {needle}");
    }
    let mut run = 0;
    for character in text.chars() {
        run = if character.is_ascii_hexdigit() {
            run + 1
        } else {
            0
        };
        assert!(run < 16, "the report holds a long hexadecimal run");
    }
}

#[test]
fn the_session_reports_health_and_refuses_after_lock() {
    let directory = TestDir::new();
    let path = planted_vault(&directory);
    let mut core = SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("core");
    let report = core.health().expect("report");
    assert_eq!(report.login_count, 14);
    core.lock();
    assert!(matches!(core.health(), Err(MobileError::Locked)));
}

#[test]
fn an_empty_vault_has_empty_categories() {
    let directory = TestDir::new();
    let path = directory.path("empty.sesame");
    build_vault(&path, |payload| payload.entries.clear()).expect("vault");
    let vault = open_vault(&path, FIXTURE_PASSWORD.as_bytes()).expect("vault");
    let report = health(&vault).expect("report");
    assert_eq!(report.login_count, 0);
    assert_eq!(report.clean_count, 0);
    assert!(report.reuse_groups.is_empty());
    assert_eq!(report.categories.len(), 12);
    assert!(report
        .categories
        .iter()
        .all(|c| c.count == 0 && c.items.is_empty()));
}

#[test]
fn strength_scores_and_names_the_findings() {
    let weak = password_strength(WEAK_SHORT.as_bytes().to_vec()).expect("strength");
    assert_eq!(weak.kinds, vec![FindingKind::Weak]);
    let common = password_strength(COMMON.as_bytes().to_vec()).expect("strength");
    assert_eq!(common.kinds, vec![FindingKind::Weak, FindingKind::Common]);
    assert!(common.score <= 1);
    let pattern = password_strength(PATTERN.as_bytes().to_vec()).expect("strength");
    assert_eq!(pattern.kinds, vec![FindingKind::CompromisedPattern]);
    let strong = password_strength(CLEAN.as_bytes().to_vec()).expect("strength");
    assert!(strong.kinds.is_empty());
    assert!(strong.score >= 3);
    let empty = password_strength(Vec::new()).expect("strength");
    assert_eq!(empty.score, 0);
    assert_eq!(empty.kinds, vec![FindingKind::Weak]);
}

#[test]
fn strength_matches_the_cores_analysis() {
    for sample in [
        WEAK_SHORT,
        COMMON,
        PATTERN,
        CLEAN,
        "aaaaaaaaaaaa",
        "Zebra-Lamp-Tide-Copper-81",
    ] {
        let core = analyse_password_value(sample);
        let observed = password_strength(sample.as_bytes().to_vec()).expect("strength");
        assert_eq!(observed.score, core.score, "{sample}");
        assert_eq!(observed.kinds.len(), core.issues.len(), "{sample}");
    }
}

#[test]
fn strength_refuses_bytes_that_are_not_text_or_are_oversized() {
    assert!(matches!(
        password_strength(vec![0xff, 0xfe, 0x41]),
        Err(MobileError::InvalidInput)
    ));
    assert!(matches!(
        password_strength(vec![b'a'; 4097]),
        Err(MobileError::InvalidInput)
    ));
}

#[test]
fn strength_returns_nothing_that_holds_the_password() {
    let text = format!("{:?}", password_strength(PATTERN.as_bytes().to_vec())).to_lowercase();
    assert!(!text.contains("needle"));
    assert!(!text.contains("qwerty-"));
}

#[test]
fn the_policy_names_the_rule_that_failed() {
    let cases: [(&str, PolicyRule); 6] = [
        ("", PolicyRule::TooShort),
        ("Sh0rt!pw", PolicyRule::TooShort),
        ("abababababab", PolicyRule::KnownPattern),
        ("qwertyuiop-needle-9", PolicyRule::KnownPattern),
        ("aaaaaaaaaaaaaaaa", PolicyRule::KnownPattern),
        ("pleasecomein", PolicyRule::TooWeak),
    ];
    for (password, rule) in cases {
        let result = check_master_password(password.as_bytes().to_vec()).expect("policy");
        assert_eq!(
            result,
            PolicyResult {
                passed: false,
                failed_rule: Some(rule)
            },
            "{password}"
        );
    }
}

#[test]
fn the_policy_passes_what_create_vault_accepts() {
    for password in [FIXTURE_PASSWORD, "Zebra-Lamp-Tide-Copper-81", CLEAN] {
        assert!(check_new_master_password(password).is_ok(), "{password}");
        let result = check_master_password(password.as_bytes().to_vec()).expect("policy");
        assert_eq!(
            result,
            PolicyResult {
                passed: true,
                failed_rule: None
            },
            "{password}"
        );
    }
}

#[test]
fn the_policy_agrees_with_the_core_on_every_sample() {
    let samples = [
        "",
        "a",
        "password",
        "password1234",
        "letmeinletmein",
        "abcabcabcabc",
        "Tr0ub4dor&3x",
        "correct horse battery staple",
        "1234567890123",
        "Qm7#vL2$nR9@",
        WEAK_SHORT,
        PATTERN,
        ACCOUNT_TOKEN,
        OLD,
    ];
    for sample in samples {
        let result = check_master_password(sample.as_bytes().to_vec()).expect("policy");
        assert_eq!(
            result.passed,
            check_new_master_password(sample).is_ok(),
            "{sample}"
        );
        assert_eq!(result.passed, result.failed_rule.is_none(), "{sample}");
    }
}

#[test]
fn the_rule_probes_are_distinct_messages_from_the_core() {
    let messages = rule_messages();
    let short = messages.too_short.as_deref().expect("short message");
    let pattern = messages.known_pattern.as_deref().expect("pattern message");
    assert!(!short.is_empty() && !pattern.is_empty());
    assert_ne!(short, pattern);
}

#[test]
fn the_policy_refuses_bytes_that_are_not_text_or_are_oversized() {
    assert!(matches!(
        check_master_password(vec![0xff, 0xfe, 0x41]),
        Err(MobileError::InvalidInput)
    ));
    assert!(matches!(
        check_master_password(vec![b'a'; 4097]),
        Err(MobileError::InvalidInput)
    ));
}

#[test]
fn the_policy_returns_nothing_that_holds_the_password() {
    let text = format!("{:?}", check_master_password(PATTERN.as_bytes().to_vec())).to_lowercase();
    assert!(!text.contains("needle"));
    assert!(!text.contains("qwerty-"));
}

#[test]
fn checkup_flags_missing_details_but_excludes_code_only_entries() {
    let mut payload = VaultPayload::default();
    let mut missing = entry("missing", "Missing", "person", CLEAN);
    missing.url.clear();
    missing.totp = None;
    missing.recovery_not_applicable = false;
    let mut codes = entry("codes", "Codes", "", "");
    codes.url.clear();
    codes.totp = Some("JBSWY3DPEHPK3PXP".into());
    payload.entries.extend([missing, codes]);
    let report = report_for(&payload).expect("report");
    assert_eq!(
        ids(category(&report, FindingKind::MissingWebsite)),
        vec!["missing"]
    );
    assert_eq!(
        ids(category(&report, FindingKind::MissingTwoFactor)),
        vec!["missing"]
    );
    assert_eq!(
        ids(category(&report, FindingKind::MissingRecovery)),
        vec!["missing"]
    );
}

#[test]
fn duplicates_catalog_sites_and_card_expiry_use_core_rules() {
    let mut payload = VaultPayload::default();
    let mut first = entry("first", "First", "fictional", CLEAN);
    first.url = "https://github.com".into();
    let mut second = entry("second", "Second", "fictional", UNMIGRATED);
    second.url = "https://github.com".into();
    second.urls.push("https://github.com".into());
    payload.entries.extend([first, second]);
    let mut expired = Card::default();
    expired.id = "expired".into();
    expired.title = "Old card".into();
    expired.expiry_month = "01".into();
    expired.expiry_year = "2001".into();
    let mut malformed = Card::default();
    malformed.id = "malformed".into();
    malformed.expiry_month = "13".into();
    malformed.expiry_year = "not a year".into();
    payload.cards.extend([expired, malformed]);
    let report = report_for(&payload).expect("report");
    assert_eq!(
        ids(category(&report, FindingKind::Duplicate)),
        vec!["first", "second"]
    );
    assert_eq!(
        ids(category(&report, FindingKind::TwoFactorSite)),
        vec!["first", "second"]
    );
    let cards = category(&report, FindingKind::ExpiredCard);
    assert_eq!(ids(cards), vec!["expired"]);
    assert_eq!(cards.items[0].item_kind, ItemKind::Card);
    assert!(category(&report, FindingKind::ExpiringCard)
        .items
        .is_empty());
}

#[test]
fn expiring_cards_match_the_core_for_dates_near_today() {
    let seconds = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .expect("clock after epoch")
        .as_secs();
    let approximate_year = 1970 + seconds / 31_556_952;
    let mut payload = VaultPayload::default();
    let mut expected = Vec::new();
    for year in approximate_year - 1..=approximate_year + 1 {
        for month in 1..=12 {
            let mut card = Card::default();
            card.id = format!("{year}-{month}");
            card.title = card.id.clone();
            card.expiry_year = year.to_string();
            card.expiry_month = month.to_string();
            let mut isolated = VaultPayload::default();
            let mut expiry = Card::default();
            expiry.expiry_month.clone_from(&card.expiry_month);
            expiry.expiry_year.clone_from(&card.expiry_year);
            isolated.cards.push(expiry);
            if security_summary(&isolated).expiring_cards > 0 {
                expected.push(card.id.clone());
            }
            payload.cards.push(card);
        }
    }
    assert!(!expected.is_empty());
    expected.sort();
    let report = report_for(&payload).expect("report");
    assert_eq!(ids(category(&report, FindingKind::ExpiringCard)), expected);
}
