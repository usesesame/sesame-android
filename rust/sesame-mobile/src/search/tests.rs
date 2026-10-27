use super::*;
use crate::fixtures::{add_all_kinds, add_mixed_items};
use sesame_core::types::{
    Card, CustomFieldEntry, CustomRecord, DocumentMetadata, Folder, Identity, SecureNote,
    SoftwareLicense, SshKey, VaultEntry, WifiNetwork,
};

fn login_item(id: &str, title: &str) -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = id.to_string();
    entry.title = title.to_string();
    entry.revision = 1;
    entry
}

fn login(id: &str, title: &str) -> TaggedItem {
    TaggedItem::Login(login_item(id, title))
}

fn login_with_username(id: &str, title: &str, username: &str) -> TaggedItem {
    let mut entry = login_item(id, title);
    entry.username = username.to_string();
    TaggedItem::Login(entry)
}

fn tagged(id: &str, title: &str, tag: &str) -> TaggedItem {
    let mut entry = login_item(id, title);
    entry.tags = vec![tag.to_string()];
    TaggedItem::Login(entry)
}

fn index_of(items: Vec<TaggedItem>) -> SearchIndex {
    let mut payload = VaultPayload::default();
    for mut item in items {
        payload.insert_active_item(&mut item).expect("inserted");
    }
    SearchIndex::from_payload(&payload)
}

fn index_with_folder(items: Vec<TaggedItem>) -> SearchIndex {
    let mut payload = VaultPayload::default();
    payload.folders = vec![Folder {
        id: "folder-1".to_string(),
        name: "Harbor".to_string(),
    }];
    for mut item in items {
        payload.insert_active_item(&mut item).expect("inserted");
    }
    SearchIndex::from_payload(&payload)
}

fn ids(results: Vec<ItemSummary>) -> Vec<String> {
    results.into_iter().map(|summary| summary.id).collect()
}

fn found(index: &SearchIndex, query: &str) -> Vec<String> {
    ids(index.search(query, None, 500).expect("search"))
}

fn score(item: TaggedItem, query: &str) -> Option<i64> {
    let id = item.id().to_string();
    index_of(vec![item]).score_of(&id, query)
}

#[test]
fn a_title_that_equals_the_word_scores_the_title_weight_and_the_exact_bonus() {
    assert_eq!(score(login("a", "Harbor"), "harbor"), Some(124));
}

#[test]
fn a_title_word_that_starts_with_the_query_scores_the_prefix_bonus() {
    assert_eq!(score(login("a", "Harbor"), "harb"), Some(116));
}

#[test]
fn a_title_word_that_contains_the_query_scores_the_substring_bonus() {
    assert_eq!(score(login("a", "Harbor"), "arbo"), Some(108));
}

#[test]
fn a_query_that_spans_a_word_break_falls_back_to_a_substring_of_the_whole_field() {
    assert_eq!(score(login("a", "mail.example"), "il.ex"), Some(107));
}

#[test]
fn a_typo_scores_minus_its_edit_distance() {
    assert_eq!(score(login("a", "Harbor"), "harbr"), Some(99));
    assert_eq!(score(login("a", "Northwind"), "nxrthwxnd"), Some(98));
}

#[test]
fn the_tag_tier_weighs_60() {
    assert_eq!(score(tagged("a", "Zzz", "harbor"), "harbor"), Some(84));
}

#[test]
fn the_handle_tier_weighs_40() {
    assert_eq!(
        score(login_with_username("a", "Zzz", "harbor"), "harbor"),
        Some(64)
    );
    let mut entry = login_item("b", "Zzz");
    entry.email = "harbor@mailbox.example.test".to_string();
    assert_eq!(score(TaggedItem::Login(entry), "harbor"), Some(64));
    let mut entry = login_item("c", "Zzz");
    entry.url = "https://harbor.example.test/inbox".to_string();
    assert_eq!(score(TaggedItem::Login(entry), "harbor"), Some(64));
    let mut identity = Identity::default();
    identity.id = "d".to_string();
    identity.label = "Zzz".to_string();
    identity.full_name = "Harbor".to_string();
    assert_eq!(score(TaggedItem::Identity(identity), "harbor"), Some(64));
    let mut wifi = WifiNetwork::default();
    wifi.id = "e".to_string();
    wifi.title = "Zzz".to_string();
    wifi.ssid = "Harbor".to_string();
    assert_eq!(score(TaggedItem::WifiNetwork(wifi), "harbor"), Some(64));
}

#[test]
fn the_folder_tier_weighs_30() {
    let mut entry = login_item("a", "Zzz");
    entry.folder_id = Some("folder-1".to_string());
    let index = index_with_folder(vec![TaggedItem::Login(entry)]);
    assert_eq!(index.score_of("a", "harbor"), Some(54));
}

#[test]
fn the_detail_tier_weighs_20() {
    let mut identity = Identity::default();
    identity.id = "a".to_string();
    identity.label = "Zzz".to_string();
    identity.city = "Harbor".to_string();
    assert_eq!(score(TaggedItem::Identity(identity), "harbor"), Some(44));
    let mut card = Card::default();
    card.id = "b".to_string();
    card.title = "Zzz".to_string();
    card.cardholder_name = "Harbor".to_string();
    assert_eq!(score(TaggedItem::Card(card), "harbor"), Some(44));
}

#[test]
fn each_remaining_detail_and_handle_field_is_searched() {
    let mut identity = Identity::default();
    identity.id = "a".to_string();
    identity.label = "Zzz".to_string();
    identity.phone = "plover".to_string();
    identity.country = "wombat".to_string();
    let mut card = Card::default();
    card.id = "b".to_string();
    card.title = "Zzz".to_string();
    card.brand = "quokka".to_string();
    let mut ssh = SshKey::default();
    ssh.id = "c".to_string();
    ssh.title = "Zzz".to_string();
    ssh.key_type = "ocelot".to_string();
    let mut license = SoftwareLicense::default();
    license.id = "d".to_string();
    license.title = "Zzz".to_string();
    license.product_name = "pangolin".to_string();
    license.purchased_from = "narwhal".to_string();
    let mut document = DocumentMetadata::default();
    document.id = "e".to_string();
    document.title = "Zzz".to_string();
    document.document_type = "tapir".to_string();
    document.issuing_authority = "marmot".to_string();
    let mut record = CustomRecord::default();
    record.id = "f".to_string();
    record.title = "Zzz".to_string();
    record.fields = vec![CustomFieldEntry {
        label: "numbat".to_string(),
        value: "dingo".to_string(),
        kind: String::new(),
    }];
    let index = index_of(vec![
        TaggedItem::Identity(identity),
        TaggedItem::Card(card),
        TaggedItem::SshKey(ssh),
        TaggedItem::SoftwareLicense(license),
        TaggedItem::Document(document),
        TaggedItem::CustomRecord(record),
    ]);
    let expected = [
        ("plover", "a"),
        ("wombat", "a"),
        ("quokka", "b"),
        ("ocelot", "c"),
        ("pangolin", "d"),
        ("narwhal", "d"),
        ("tapir", "e"),
        ("marmot", "e"),
        ("numbat", "f"),
    ];
    for (query, id) in expected {
        assert_eq!(found(&index, query), vec![id.to_string()], "{query}");
        assert_eq!(index.score_of(id, query), Some(44), "{query}");
    }
    assert!(found(&index, "dingo").is_empty());
}

#[test]
fn the_best_field_of_each_word_counts_once() {
    let mut entry = login_item("a", "Harbor");
    entry.tags = vec!["harbor".to_string()];
    entry.username = "harbor".to_string();
    assert_eq!(score(TaggedItem::Login(entry), "harbor"), Some(124));
}

#[test]
fn the_position_penalty_is_half_the_character_offset() {
    assert_eq!(score(login("a", "Mail Harbor"), "harbor"), Some(122));
}

#[test]
fn the_position_penalty_stops_growing_at_a_character_offset_of_16() {
    assert_eq!(
        score(login("a", "aaaaaaaaaaaaaaaaaaaa harbor"), "harbor"),
        Some(116)
    );
}

#[test]
fn offsets_count_characters_and_not_bytes() {
    let title = "\u{434}\u{434}\u{434}\u{434}\u{434}\u{434}\u{434} harbor";
    assert_eq!(score(login("a", title), "harbor"), Some(120));
}

#[test]
fn a_four_letter_query_allows_one_edit_and_a_three_letter_query_allows_none() {
    assert_eq!(score(login("a", "Mail"), "mxil"), Some(99));
    assert_eq!(score(login("a", "Mail"), "mial"), None);
    assert_eq!(score(login("a", "Mil"), "mxl"), None);
    assert_eq!(score(login("a", "Mil"), "mil"), Some(124));
}

#[test]
fn a_seven_letter_query_allows_one_edit_and_an_eight_letter_query_allows_two() {
    assert_eq!(score(login("a", "Meadows"), "mxadows"), Some(99));
    assert_eq!(score(login("a", "Meadows"), "mxadoxs"), None);
    assert_eq!(score(login("a", "Northwind"), "nxrthwnd"), Some(98));
    assert_eq!(score(login("a", "Northwind"), "nxrthwxx"), None);
    assert_eq!(score(login("a", "Northwind"), "nxrthwxnx"), None);
}

#[test]
fn a_typo_needs_the_same_first_letter() {
    assert_eq!(score(login("a", "Harbor"), "xarbor"), None);
    assert_eq!(score(login("a", "Harbor"), "harbxr"), Some(99));
}

#[test]
fn a_typo_scores_below_a_prefix_match() {
    let index = index_of(vec![login("typo", "Harbor"), login("prefix", "Harborside")]);
    assert_eq!(found(&index, "harbors"), vec!["prefix", "typo"]);
    assert_eq!(index.score_of("prefix", "harbors"), Some(116));
    assert_eq!(index.score_of("typo", "harbors"), Some(99));
}

#[test]
fn every_query_word_must_match_and_the_best_fields_add_up() {
    let mut entry = login_item("a", "Harbor Mail");
    entry.username = "river.otter".to_string();
    let index = index_of(vec![TaggedItem::Login(entry)]);
    assert_eq!(index.score_of("a", "harbor otter"), Some(124 + 61));
    assert_eq!(index.score_of("a", "otter harbor"), Some(124 + 61));
    assert_eq!(index.score_of("a", "harbor zebra"), None);
    assert_eq!(index.score_of("a", "zebra"), None);
}

#[test]
fn query_words_can_match_different_fields_across_the_item() {
    let mut entry = login_item("a", "Harbor Mail");
    entry.tags = vec!["daily".to_string()];
    entry.folder_id = Some("folder-1".to_string());
    entry.email = "river@mailbox.example.test".to_string();
    let index = index_with_folder(vec![TaggedItem::Login(entry)]);
    assert_eq!(found(&index, "daily mailbox mail"), vec!["a"]);
    assert_eq!(found(&index, "daily mailbox missing"), Vec::<String>::new());
}

#[test]
fn a_repeated_query_word_counts_once() {
    assert_eq!(
        score(login("a", "Harbor"), "harbor harbor HARBOR"),
        Some(124)
    );
}

#[test]
fn folding_removes_accents_and_lowercases() {
    assert_eq!(&*fold("Caf\u{e9}"), "cafe");
    assert_eq!(&*fold("Cafe\u{301}"), "cafe");
    assert_eq!(&*fold("\u{c9}COLE"), "ecole");
    assert_eq!(&*fold("\u{130}stanbul"), "istanbul");
    assert_eq!(&*fold("plain"), "plain");
}

#[test]
fn a_precomposed_or_decomposed_accent_matches_on_both_sides() {
    let index = index_of(vec![
        login("precomposed", "Caf\u{e9} Noir"),
        login("decomposed", "Cafe\u{301} Noir"),
        login("plain", "Cafe Noir"),
    ]);
    for query in ["cafe", "caf\u{e9}", "cafe\u{301}", "CAF\u{c9}", "cafe noir"] {
        let mut hits = found(&index, query);
        hits.sort();
        assert_eq!(hits, vec!["decomposed", "plain", "precomposed"], "{query}");
        for id in ["precomposed", "decomposed", "plain"] {
            assert!(index.score_of(id, query).is_some(), "{query}");
        }
    }
    assert_eq!(index.score_of("precomposed", "cafe"), Some(124));
    assert_eq!(index.score_of("decomposed", "caf\u{e9}"), Some(124));
}

#[test]
fn folding_applies_to_every_field_tier() {
    let mut entry = login_item("a", "Zzz");
    entry.username = "Ren\u{e9}e".to_string();
    entry.tags = vec!["Se\u{f1}or".to_string()];
    let index = index_of(vec![TaggedItem::Login(entry)]);
    assert_eq!(index.score_of("a", "renee"), Some(64));
    assert_eq!(index.score_of("a", "senor"), Some(84));
    assert_eq!(index.score_of("a", "se\u{f1}or"), Some(84));
}

#[test]
fn equal_scores_order_by_lowercase_title_then_id() {
    let index = index_of(vec![
        tagged("id-c", "bravo", "shared"),
        tagged("id-b", "Alpha", "shared"),
        tagged("id-a", "alpha", "shared"),
        tagged("id-d", "Zulu", "shared"),
    ]);
    assert_eq!(
        found(&index, "shared"),
        vec!["id-a", "id-b", "id-c", "id-d"]
    );
}

#[test]
fn a_higher_score_beats_title_order() {
    let index = index_of(vec![
        login_with_username("a", "Alpha", "harbor"),
        login("z", "Harbor"),
    ]);
    assert_eq!(found(&index, "harbor"), vec!["z", "a"]);
}

#[test]
fn an_empty_or_blank_query_returns_nothing() {
    let index = index_of(vec![login("a", "Harbor")]);
    for query in ["", " ", "   ", "\t\n", "\u{3000}\u{a0}"] {
        assert!(index.search(query, None, 500).expect("search").is_empty());
    }
    assert_eq!(found(&index, "  harbor  "), vec!["a"]);
}

#[test]
fn the_limit_is_clamped_to_between_1_and_500() {
    let items = (0..600)
        .map(|position| {
            login(
                &format!("id-{position:04}"),
                &format!("Match {position:04}"),
            )
        })
        .collect();
    let index = index_of(items);
    let count = |limit: u32| index.search("match", None, limit).expect("search").len();
    assert_eq!(count(0), 1);
    assert_eq!(count(1), 1);
    assert_eq!(count(2), 2);
    assert_eq!(count(499), 499);
    assert_eq!(count(500), 500);
    assert_eq!(count(501), 500);
    assert_eq!(count(u32::MAX), 500);
}

#[test]
fn a_zero_limit_still_returns_the_best_match() {
    let index = index_of(vec![
        login_with_username("a", "Alpha", "harbor"),
        login("z", "Harbor"),
    ]);
    assert_eq!(
        ids(index.search("harbor", None, 0).expect("search")),
        vec!["z"]
    );
}

#[test]
fn a_query_of_256_characters_is_searched_and_257_is_invalid() {
    let index = index_of(vec![login("a", "Harbor")]);
    let ok = "a".repeat(256);
    assert!(index.search(&ok, None, 10).expect("search").is_empty());
    let too_long = "a".repeat(257);
    assert!(matches!(
        index.search(&too_long, None, 10),
        Err(MobileError::InvalidInput)
    ));
}

#[test]
fn the_query_cap_counts_characters_and_not_bytes() {
    let index = index_of(vec![login("a", "Harbor")]);
    let wide = "\u{e9}".repeat(256);
    assert!(index.search(&wide, None, 10).is_ok());
    let wider = "\u{e9}".repeat(257);
    assert!(matches!(
        index.search(&wider, None, 10),
        Err(MobileError::InvalidInput)
    ));
}

#[test]
fn a_blank_query_over_the_cap_is_still_invalid() {
    let index = index_of(vec![login("a", "Harbor")]);
    assert!(matches!(
        index.search(&" ".repeat(257), None, 10),
        Err(MobileError::InvalidInput)
    ));
}

fn card_named(id: &str, title: &str) -> TaggedItem {
    let mut card = Card::default();
    card.id = id.to_string();
    card.title = title.to_string();
    TaggedItem::Card(card)
}

fn note_named(id: &str, title: &str) -> TaggedItem {
    let mut note = SecureNote::default();
    note.id = id.to_string();
    note.title = title.to_string();
    TaggedItem::SecureNote(note)
}

#[test]
fn the_kind_filter_limits_search_and_listing() {
    let index = index_of(vec![
        login("login", "Harbor login"),
        card_named("card", "Harbor card"),
        note_named("note", "Harbor note"),
    ]);
    assert_eq!(found(&index, "harbor").len(), 3);
    let cards = index
        .search("harbor", Some(ItemKind::Card), 500)
        .expect("search");
    assert_eq!(ids(cards), vec!["card"]);
    let notes = index
        .search("harbor", Some(ItemKind::SecureNote), 500)
        .expect("search");
    assert_eq!(ids(notes), vec!["note"]);
    assert!(index
        .search("harbor", Some(ItemKind::Identity), 500)
        .expect("search")
        .is_empty());
    assert_eq!(ids(index.items(Some(ItemKind::Login))), vec!["login"]);
    assert_eq!(ids(index.items(None)), vec!["card", "login", "note"]);
}

#[test]
fn the_limit_applies_after_the_kind_filter() {
    let index = index_of(vec![
        login("login", "Harbor"),
        card_named("card-1", "Harbor card one"),
        card_named("card-2", "Harbor card two"),
    ]);
    let cards = index
        .search("harbor", Some(ItemKind::Card), 1)
        .expect("search");
    assert_eq!(ids(cards), vec!["card-1"]);
}

#[test]
fn listing_sorts_by_lowercase_title_then_id() {
    let index = index_of(vec![
        login("id-c", "bravo"),
        login("id-b", "Alpha"),
        login("id-a", "alpha"),
        login("id-d", "Zulu"),
    ]);
    assert_eq!(ids(index.items(None)), vec!["id-a", "id-b", "id-c", "id-d"]);
}

#[test]
fn every_kind_maps_to_its_summary_kind_and_subtitle() {
    let mut payload = VaultPayload::default();
    add_all_kinds(&mut payload);
    let index = SearchIndex::from_payload(&payload);
    let rows: Vec<(String, ItemKind, String, String)> = index
        .items(None)
        .into_iter()
        .map(|summary| (summary.id, summary.kind, summary.title, summary.subtitle))
        .collect();
    let row = |id: &str, kind: ItemKind, title: &str, subtitle: &str| {
        (
            id.to_string(),
            kind,
            title.to_string(),
            subtitle.to_string(),
        )
    };
    let expected = vec![
        row("kind-ssh-key", ItemKind::SshKey, "Build Server", "ed25519"),
        row(
            "kind-locked-secure-note",
            ItemKind::SecureNote,
            "Cellar Inventory",
            "",
        ),
        row(
            "kind-license",
            ItemKind::SoftwareLicense,
            "Editor Licence",
            "Quillwork Studio",
        ),
        row("kind-secure-note", ItemKind::SecureNote, "Garden Plans", ""),
        row("kind-login", ItemKind::Login, "Harbor Mail", "river.otter"),
        row(
            "kind-wifi",
            ItemKind::WifiNetwork,
            "Home Router",
            "LanternNet",
        ),
        row(
            "kind-custom-record",
            ItemKind::CustomRecord,
            "Locker Combination",
            "",
        ),
        row(
            "kind-identity",
            ItemKind::Identity,
            "Passport Profile",
            "Marlow Fennick",
        ),
        row(
            "kind-document",
            ItemKind::Document,
            "Residence Permit",
            "Residence card",
        ),
        row("kind-card", ItemKind::Card, "Travel Card", "Fictional Visa"),
    ];
    assert_eq!(rows, expected);
}

fn used(id: &str, title: &str, last_used_at: Option<u64>, favourite: bool) -> TaggedItem {
    let mut entry = login_item(id, title);
    entry.last_used_at = last_used_at;
    entry.favourite = favourite;
    TaggedItem::Login(entry)
}

#[test]
fn home_lists_favourites_sorted_like_items() {
    let index = index_of(vec![
        used("id-c", "bravo", None, true),
        used("id-b", "Alpha", None, true),
        used("id-a", "alpha", None, true),
        used("id-x", "Zulu", None, false),
    ]);
    let home = index.home();
    assert_eq!(ids(home.favourites), vec!["id-a", "id-b", "id-c"]);
    assert!(home.recent.is_empty());
}

#[test]
fn home_recent_lists_the_newest_used_items_first() {
    let index = index_of(vec![
        used("old", "Old", Some(100), false),
        used("new", "New", Some(300), false),
        used("mid", "Mid", Some(200), true),
        used("never", "Never", None, false),
    ]);
    let home = index.home();
    assert_eq!(ids(home.recent), vec!["new", "mid", "old"]);
    assert_eq!(ids(home.favourites), vec!["mid"]);
}

#[test]
fn home_recent_breaks_equal_times_on_title_then_id() {
    let index = index_of(vec![
        used("id-b", "Same", Some(500), false),
        used("id-a", "Same", Some(500), false),
        used("id-c", "Earlier", Some(500), false),
    ]);
    assert_eq!(ids(index.home().recent), vec!["id-c", "id-a", "id-b"]);
}

#[test]
fn home_recent_holds_at_most_ten_items() {
    let items = (1..=12)
        .map(|position| {
            used(
                &format!("id-{position:02}"),
                &format!("Item {position:02}"),
                Some(position as u64),
                false,
            )
        })
        .collect();
    let home = index_of(items).home();
    let expected: Vec<String> = (3..=12)
        .rev()
        .map(|position| format!("id-{position:02}"))
        .collect();
    assert_eq!(ids(home.recent), expected);
}

#[test]
fn home_does_not_cap_favourites() {
    let items = (1..=15)
        .map(|position| used(&format!("id-{position:02}"), "Fav", None, true))
        .collect();
    assert_eq!(index_of(items).home().favourites.len(), 15);
}

#[test]
fn a_summary_carries_the_favourite_flag_and_last_used_time() {
    let index = index_of(vec![used("a", "Harbor", Some(42), true)]);
    let summary = index.items(None).remove(0);
    assert!(summary.favourite);
    assert_eq!(summary.last_used_at, Some(42));
}

#[test]
fn a_large_mixed_payload_indexes_every_item() {
    let mut payload = VaultPayload::default();
    add_mixed_items(&mut payload, 900);
    let index = SearchIndex::from_payload(&payload);
    assert_eq!(index.items(None).len(), 900);
    for kind in [
        ItemKind::Login,
        ItemKind::Identity,
        ItemKind::SecureNote,
        ItemKind::Card,
        ItemKind::WifiNetwork,
        ItemKind::SshKey,
        ItemKind::SoftwareLicense,
        ItemKind::Document,
        ItemKind::CustomRecord,
    ] {
        assert_eq!(index.items(Some(kind)).len(), 100, "{kind:?}");
    }
}
