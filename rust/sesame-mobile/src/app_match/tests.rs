use super::*;

fn kind(package: &str, label: &str, title: &str, url: &str) -> Option<AppMatchKind> {
    let mut entry = VaultEntry::default();
    entry.title = title.to_string();
    entry.url = url.to_string();
    AppNames::new(package, label).match_kind(&entry)
}

#[test]
fn a_package_name_points_at_the_site_it_is_built_from() {
    for (package, url) in [
        ("com.northwind.android", "https://northwind.com/sign-in"),
        ("com.Northwind.Mobile", "https://accounts.northwind.com"),
        ("uk.co.northwind.app", "https://www.northwind.co.uk"),
        ("com.northwind", "https://northwind.com"),
        ("io.github.river.notes", "https://river.github.io"),
    ] {
        assert_eq!(
            kind(package, "", "Saved", url),
            Some(AppMatchKind::Site),
            "{package}"
        );
    }
}

#[test]
fn an_extra_address_counts_for_the_package_name() {
    let mut entry = VaultEntry::default();
    entry.url = "https://sso.test".to_string();
    entry.urls = vec!["https://login.northwind.com".to_string()];
    let app = AppNames::new("com.northwind.android", "");
    assert_eq!(app.match_kind(&entry), Some(AppMatchKind::Site));
}

#[test]
fn the_app_name_finds_a_login_by_its_title_or_its_site() {
    for (package, label, title, url) in [
        ("com.zeta.musically", "Northwind", "northwind", ""),
        ("com.zeta.musically", "Northwind Maps", "Northwind", ""),
        ("com.zeta.musically", "Northwind", "Northwind (work)", ""),
        (
            "com.zeta.musically",
            "Northwind",
            "Saved",
            "https://northwind.lt",
        ),
        ("lt.northwind.app", "", "Saved", "https://northwind.com"),
        ("com.zeta.musically", "X", "X", ""),
        (
            "com.zeta.musically",
            "\u{160}iaur\u{117}",
            "\u{161}iaur\u{117}",
            "",
        ),
    ] {
        assert_eq!(
            kind(package, label, title, url),
            Some(AppMatchKind::Name),
            "{package} {label} {title} {url}"
        );
    }
}

#[test]
fn an_unrelated_or_empty_name_is_not_likely() {
    for (package, label, title, url) in [
        ("com.zeta.app", "Zeta", "Northwind", "https://northwind.com"),
        ("com.zeta.app", "", "", ""),
        ("com.zeta.app", "...", "!!!", "not a url"),
        ("com.zeta.app", "X", "X mail", ""),
        (
            "com.zeta.app",
            "Bank",
            "Harbor Bank",
            "https://harborbank.test",
        ),
        (
            "com.zeta.app",
            "North",
            "Northwind",
            "https://northwind.com",
        ),
        ("com.zeta.northwind", "", "Saved", "https://northwind.com"),
    ] {
        assert_eq!(kind(package, label, title, url), None, "{label} {title}");
    }
}
