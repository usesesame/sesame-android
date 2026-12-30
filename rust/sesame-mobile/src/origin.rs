use sesame_core::types::{MatchRule, VaultEntry};
use url::{Host, Url};

const MAX_HOST_CHARS: usize = 253;
pub(crate) const MAX_CREDENTIAL_FIELD_BYTES: usize = 4096;
pub(crate) const MAX_MATCHING_LOGINS: usize = 32;

#[derive(uniffi::Record, Debug, Clone, PartialEq, Eq)]
pub struct WebOrigin {
    pub origin: String,
    pub host: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub(crate) struct NormalizedOrigin {
    scheme: &'static str,
    hostname: String,
    port: u16,
}

impl NormalizedOrigin {
    pub(crate) fn from_request(value: &str) -> Option<Self> {
        let url = Url::parse(value).ok()?;
        if url.path() != "/"
            || url.query().is_some()
            || url.fragment().is_some()
            || !url.username().is_empty()
            || url.password().is_some()
        {
            return None;
        }
        Self::from_url(&url)
    }

    pub(crate) fn from_saved_url(value: &str) -> Option<Self> {
        let url = Url::parse(value.trim()).ok()?;
        if !url.username().is_empty() || url.password().is_some() {
            return None;
        }
        Self::from_url(&url)
    }

    pub(crate) fn from_page(scheme: &str, domain: &str) -> Option<Self> {
        let scheme = match scheme {
            "https" | "HTTPS" => "https",
            "http" | "HTTP" => "http",
            _ => return None,
        };
        let forbidden = |character: char| {
            character.is_whitespace()
                || character.is_control()
                || matches!(character, '/' | '\\' | '?' | '#' | '@' | '%')
        };
        if domain.is_empty() || domain.len() > MAX_HOST_CHARS || domain.chars().any(forbidden) {
            return None;
        }
        let bracketed = domain.starts_with('[') && domain.ends_with(']');
        if domain.contains(':') && !bracketed {
            return None;
        }
        Self::from_request(&format!("{scheme}://{domain}/"))
    }

    fn from_url(url: &Url) -> Option<Self> {
        let host = url.host()?;
        let local_development_host = matches!(
            &host,
            Host::Domain(domain) if domain.eq_ignore_ascii_case("localhost")
        ) || matches!(&host, Host::Ipv4(address) if address.octets() == [127, 0, 0, 1])
            || matches!(&host, Host::Ipv6(address) if address.is_loopback());
        let scheme = match url.scheme() {
            "https" => "https",
            "http" if local_development_host => "http",
            _ => return None,
        };
        let hostname = match host {
            Host::Domain(domain) if domain.ends_with('.') => return None,
            Host::Domain(domain) => domain.to_ascii_lowercase(),
            Host::Ipv4(address) => address.to_string(),
            Host::Ipv6(address) => address.to_string(),
        };
        if hostname.is_empty()
            || hostname.len() > MAX_HOST_CHARS
            || hostname.chars().any(char::is_control)
        {
            return None;
        }
        Some(Self {
            scheme,
            hostname,
            port: url.port_or_known_default()?,
        })
    }

    fn uses_default_port(&self) -> bool {
        (self.scheme == "https" && self.port == 443) || (self.scheme == "http" && self.port == 80)
    }

    pub(crate) fn host(&self) -> String {
        let hostname = if self.hostname.contains(':') {
            format!("[{}]", self.hostname)
        } else {
            self.hostname.clone()
        };
        if self.uses_default_port() {
            hostname
        } else {
            format!("{}:{}", hostname, self.port)
        }
    }

    pub(crate) fn canonical(&self) -> String {
        format!("{}://{}", self.scheme, self.host())
    }

    pub(crate) fn describe(&self) -> WebOrigin {
        WebOrigin {
            origin: self.canonical(),
            host: self.host(),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) enum OriginMatchKind {
    Exact,
    WwwAlias,
    Site,
}

pub(crate) fn origin_match_kind(
    saved: &NormalizedOrigin,
    requested: &NormalizedOrigin,
) -> Option<OriginMatchKind> {
    if saved == requested {
        return Some(OriginMatchKind::Exact);
    }
    if saved.scheme != requested.scheme || saved.port != requested.port {
        return None;
    }
    let saved_without_www = saved.hostname.strip_prefix("www.");
    let requested_without_www = requested.hostname.strip_prefix("www.");
    let base = match (saved_without_www, requested_without_www) {
        (Some(saved_base), None) if saved_base == requested.hostname => saved_base,
        (None, Some(requested_base)) if saved.hostname == requested_base => requested_base,
        _ => return None,
    };
    base.contains('.').then_some(OriginMatchKind::WwwAlias)
}

pub(crate) fn registrable_domain(hostname: &str) -> Option<&str> {
    if !hostname.contains('.') || hostname.contains(':') {
        return None;
    }
    match Host::parse(hostname) {
        Ok(Host::Domain(domain)) if domain == hostname => psl::domain_str(hostname),
        _ => None,
    }
}

fn same_site(saved: &NormalizedOrigin, requested: &NormalizedOrigin) -> bool {
    saved.scheme == requested.scheme
        && saved.port == requested.port
        && registrable_domain(&saved.hostname)
            .zip(registrable_domain(&requested.hostname))
            .is_some_and(|(saved_site, requested_site)| saved_site == requested_site)
}

pub(crate) fn login_match(
    entry: &VaultEntry,
    requested: &NormalizedOrigin,
) -> Option<OriginMatchKind> {
    if entry.match_rule == MatchRule::Never || !credential_fields_valid(entry) {
        return None;
    }
    if let Some(kind) = NormalizedOrigin::from_saved_url(&entry.url)
        .and_then(|saved| origin_match_kind(&saved, requested))
    {
        return Some(kind);
    }
    (entry.match_rule == MatchRule::Site && saved_on_site(entry, requested))
        .then_some(OriginMatchKind::Site)
}

pub(crate) fn whole_site_would_match(entry: &VaultEntry, requested: &NormalizedOrigin) -> bool {
    entry.match_rule == MatchRule::Exact
        && credential_fields_valid(entry)
        && login_match(entry, requested).is_none()
        && saved_on_site(entry, requested)
}

fn saved_origins(entry: &VaultEntry) -> impl Iterator<Item = NormalizedOrigin> + '_ {
    std::iter::once(&entry.url)
        .chain(entry.urls.iter())
        .filter_map(|url| NormalizedOrigin::from_saved_url(url))
}

fn saved_on_site(entry: &VaultEntry, requested: &NormalizedOrigin) -> bool {
    saved_origins(entry).any(|saved| same_site(&saved, requested))
}

pub(crate) fn saved_sites(entry: &VaultEntry) -> Vec<String> {
    saved_origins(entry)
        .filter_map(|saved| registrable_domain(&saved.hostname).map(str::to_string))
        .collect()
}

fn credential_fields_valid(entry: &VaultEntry) -> bool {
    entry.username.len() <= MAX_CREDENTIAL_FIELD_BYTES
        && !entry.password.is_empty()
        && entry.password.len() <= MAX_CREDENTIAL_FIELD_BYTES
}

#[uniffi::export]
pub fn web_origin(scheme: String, domain: String) -> Option<WebOrigin> {
    NormalizedOrigin::from_page(&scheme, &domain).map(|origin| origin.describe())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn page(domain: &str) -> Option<String> {
        web_origin("https".to_string(), domain.to_string()).map(|origin| origin.origin)
    }

    fn requested(domain: &str) -> NormalizedOrigin {
        NormalizedOrigin::from_page("https", domain).expect("page origin")
    }

    fn entry(url: &str, rule: MatchRule) -> VaultEntry {
        let mut entry = VaultEntry::default();
        entry.id = "login-a".to_string();
        entry.url = url.to_string();
        entry.username = "river@example.test".to_string();
        entry.password = "fictional-otter-meadow-42".to_string();
        entry.match_rule = rule;
        entry
    }

    fn kind(url: &str, rule: MatchRule, domain: &str) -> Option<OriginMatchKind> {
        login_match(&entry(url, rule), &requested(domain))
    }

    #[test]
    fn a_page_origin_is_the_https_host_on_the_default_port() {
        assert_eq!(
            web_origin("https".to_string(), "Login.Northwind.Test".to_string()),
            Some(WebOrigin {
                origin: "https://login.northwind.test".to_string(),
                host: "login.northwind.test".to_string(),
            })
        );
        assert_eq!(
            web_origin("HTTPS".to_string(), "northwind.test".to_string()).map(|it| it.origin),
            Some("https://northwind.test".to_string())
        );
    }

    #[test]
    fn a_missing_or_unknown_scheme_is_refused() {
        for scheme in ["", "ftp", "file", "javascript", "data", "chrome", "Https "] {
            assert_eq!(
                web_origin(scheme.to_string(), "northwind.test".to_string()),
                None,
                "{scheme:?}"
            );
        }
    }

    #[test]
    fn a_plain_http_page_is_refused_unless_it_is_this_device() {
        let http = |domain: &str| web_origin("http".to_string(), domain.to_string());
        assert_eq!(http("northwind.test"), None);
        assert_eq!(http("192.0.2.10"), None);
        assert_eq!(
            http("localhost").map(|it| it.origin),
            Some("http://localhost".to_string())
        );
        assert_eq!(
            http("127.0.0.1").map(|it| it.origin),
            Some("http://127.0.0.1".to_string())
        );
        assert_eq!(
            http("[::1]").map(|it| it.origin),
            Some("http://[::1]".to_string())
        );
    }

    #[test]
    fn a_malformed_domain_is_refused() {
        for domain in [
            "",
            " ",
            "northwind.test ",
            "north wind.test",
            "northwind.\ntest",
            "northwind.\ttest",
            "evil.test/northwind.test",
            "evil.test\\northwind.test",
            "northwind.test@evil.test",
            "evil.test?northwind.test",
            "evil.test#northwind.test",
            "northwind%2etest",
            "northwind.test:443",
            "northwind.test:8443",
            "northwind.test.",
            "2001:db8::1",
            "[2001:db8::1",
            "exa\u{0}mple.test",
            &format!("{}.test", "a".repeat(250)),
        ] {
            assert_eq!(page(domain), None, "{domain:?}");
        }
    }

    #[test]
    fn ip_address_pages_keep_their_address() {
        assert_eq!(page("192.0.2.10"), Some("https://192.0.2.10".to_string()));
        assert_eq!(
            page("[2001:DB8::1]"),
            Some("https://[2001:db8::1]".to_string())
        );
        assert_eq!(
            web_origin("https".to_string(), "[2001:db8::1]".to_string()).map(|it| it.host),
            Some("[2001:db8::1]".to_string())
        );
    }

    #[test]
    fn a_unicode_host_becomes_its_punycode_form() {
        assert_eq!(
            page("nörthwind.test"),
            Some("https://xn--nrthwind-n4a.test".to_string())
        );
        assert_eq!(
            page("xn--nrthwind-n4a.test"),
            Some("https://xn--nrthwind-n4a.test".to_string())
        );
        assert_eq!(
            web_origin("https".to_string(), "nörthwind.test".to_string()).map(|it| it.host),
            Some("xn--nrthwind-n4a.test".to_string())
        );
    }

    #[test]
    fn the_same_host_matches_exactly() {
        assert_eq!(
            kind("https://northwind.test", MatchRule::Exact, "northwind.test"),
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            kind(
                "https://northwind.test/sign-in?next=1",
                MatchRule::Exact,
                "northwind.test"
            ),
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            kind(
                "  HTTPS://NorthWind.Test/  ",
                MatchRule::Exact,
                "northwind.test"
            ),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn a_leading_www_counts_as_the_same_host() {
        assert_eq!(
            kind(
                "https://www.northwind.test",
                MatchRule::Exact,
                "northwind.test"
            ),
            Some(OriginMatchKind::WwwAlias)
        );
        assert_eq!(
            kind(
                "https://northwind.test",
                MatchRule::Exact,
                "www.northwind.test"
            ),
            Some(OriginMatchKind::WwwAlias)
        );
        assert_eq!(
            kind("https://www.localhost", MatchRule::Exact, "localhost"),
            None
        );
        assert_eq!(kind("https://www.test", MatchRule::Exact, "test"), None);
    }

    #[test]
    fn a_look_alike_host_never_matches() {
        for domain in [
            "northwind.test.evil.test",
            "northwind-test.evil.test",
            "evilnorthwind.test",
            "northwlnd.test",
            "nörthwind.test",
            "xn--nrthwind-n4a.test",
            "northwind.tests",
            "www.www.northwind.test",
        ] {
            assert_eq!(
                kind("https://northwind.test", MatchRule::Exact, domain),
                None,
                "{domain}"
            );
        }
    }

    #[test]
    fn a_subdomain_or_parent_matches_only_through_the_site_rule() {
        assert_eq!(
            kind(
                "https://northwind.test",
                MatchRule::Exact,
                "login.northwind.test"
            ),
            None
        );
        assert_eq!(
            kind(
                "https://login.northwind.test",
                MatchRule::Exact,
                "northwind.test"
            ),
            None
        );
        assert_eq!(
            kind(
                "https://northwind.test",
                MatchRule::Site,
                "login.northwind.test"
            ),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            kind(
                "https://login.northwind.test",
                MatchRule::Site,
                "login.northwind.test"
            ),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn an_ip_address_matches_only_the_same_address() {
        assert_eq!(
            kind("https://192.0.2.10/login", MatchRule::Exact, "192.0.2.10"),
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            kind("https://192.0.2.10", MatchRule::Exact, "192.0.2.11"),
            None
        );
        assert_eq!(
            kind("https://northwind.test", MatchRule::Exact, "192.0.2.10"),
            None
        );
        assert_eq!(
            kind("https://[2001:db8::1]", MatchRule::Site, "[2001:db8::1]"),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn scheme_and_port_must_match() {
        assert_eq!(
            kind("http://northwind.test", MatchRule::Exact, "northwind.test"),
            None
        );
        assert_eq!(
            kind(
                "https://northwind.test:8443",
                MatchRule::Exact,
                "northwind.test"
            ),
            None
        );
        assert_eq!(
            kind(
                "https://northwind.test:443",
                MatchRule::Exact,
                "northwind.test"
            ),
            Some(OriginMatchKind::Exact)
        );
        let local = NormalizedOrigin::from_page("http", "localhost").expect("local page");
        assert_eq!(
            login_match(&entry("http://localhost", MatchRule::Exact), &local),
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            login_match(&entry("https://localhost", MatchRule::Exact), &local),
            None
        );
    }

    #[test]
    fn a_saved_address_without_a_scheme_or_with_credentials_never_matches() {
        assert_eq!(
            kind("northwind.test", MatchRule::Exact, "northwind.test"),
            None
        );
        assert_eq!(
            kind("//northwind.test", MatchRule::Exact, "northwind.test"),
            None
        );
        assert_eq!(
            kind(
                "https://river:secret@northwind.test",
                MatchRule::Exact,
                "northwind.test"
            ),
            None
        );
        assert_eq!(kind("", MatchRule::Exact, "northwind.test"), None);
        assert_eq!(
            kind(
                "https://northwind.test.",
                MatchRule::Exact,
                "northwind.test"
            ),
            None
        );
    }

    #[test]
    fn the_never_rule_and_unusable_credentials_never_match() {
        assert_eq!(
            kind("https://northwind.test", MatchRule::Never, "northwind.test"),
            None
        );
        let mut empty = entry("https://northwind.test", MatchRule::Exact);
        empty.password.clear();
        assert_eq!(login_match(&empty, &requested("northwind.test")), None);
        let mut long = entry("https://northwind.test", MatchRule::Exact);
        long.password = "a".repeat(MAX_CREDENTIAL_FIELD_BYTES + 1);
        assert_eq!(login_match(&long, &requested("northwind.test")), None);
        let mut long_name = entry("https://northwind.test", MatchRule::Exact);
        long_name.username = "a".repeat(MAX_CREDENTIAL_FIELD_BYTES + 1);
        assert_eq!(login_match(&long_name, &requested("northwind.test")), None);
    }

    fn with_extra(main: &str, extra: &[&str]) -> VaultEntry {
        let mut login = entry(main, MatchRule::Site);
        login.urls = extra.iter().map(|url| url.to_string()).collect();
        login
    }

    #[test]
    fn an_exact_rule_login_uses_only_its_main_address() {
        let mut login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test/sign-in"],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
        login.match_rule = MatchRule::Exact;
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            None
        );
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn an_extra_address_matches_its_whole_site() {
        let login = with_extra(
            "https://northwind.test",
            &[
                "https://accounts.northwind-id.test/sign-in",
                "https://www.shop.example.test",
            ],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            login_match(&login, &requested("shop.example.test")),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn the_main_address_is_matched_before_the_extra_addresses() {
        let login = with_extra("https://www.northwind.test", &["https://northwind.test"]);
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::WwwAlias)
        );
    }

    #[test]
    fn a_page_that_matches_no_saved_address_never_matches() {
        let login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test"],
        );
        for domain in [
            "northwind-id.example.test",
            "northwind.test.evil.test",
            "northwind-test.evil.test",
            "192.0.2.10",
        ] {
            assert_eq!(login_match(&login, &requested(domain)), None, "{domain}");
        }
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
    }

    #[test]
    fn a_look_alike_of_an_extra_address_never_matches() {
        let login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test"],
        );
        for domain in [
            "accounts.northwind-id.test.evil.test",
            "accounts-northwind-id.test",
            "accounts.northwind-ld.test",
            "accounts.northwind-id.test.evil.test",
            "northwind-id.test.evil.test",
        ] {
            assert_eq!(login_match(&login, &requested(domain)), None, "{domain}");
        }
        assert_eq!(
            login_match(&login, &requested("www.accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
    }

    #[test]
    fn a_plain_http_or_other_port_extra_address_never_matches_an_https_page() {
        let login = with_extra(
            "https://northwind.test",
            &[
                "http://accounts.northwind-id.test",
                "https://accounts.northwind-id.test:8443",
            ],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            None
        );
        let with_https = with_extra(
            "https://northwind.test",
            &[
                "http://accounts.northwind-id.test",
                "https://portal.northwind-id.test",
            ],
        );
        assert_eq!(
            login_match(&with_https, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            login_match(&with_https, &requested("portal.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
    }

    #[test]
    fn a_malformed_extra_address_is_skipped_and_the_others_still_match() {
        let login = with_extra(
            "https://northwind.test",
            &[
                "",
                "not a url",
                "//accounts.northwind-id.test",
                "https://river:secret@accounts.northwind-id.test",
                "https://accounts.northwind-id.test.",
                "https://accounts.northwind-id.test",
            ],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::Exact)
        );
        let only_malformed = with_extra(
            "https://northwind.test",
            &[
                "",
                "not a url",
                "//accounts.northwind-id.test",
                "https://river:secret@accounts.northwind-id.test",
                "https://accounts.northwind-id.test.",
            ],
        );
        assert_eq!(
            login_match(&only_malformed, &requested("accounts.northwind-id.test")),
            None
        );
    }

    #[test]
    fn the_never_rule_skips_every_address() {
        let mut login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test"],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
        login.match_rule = MatchRule::Never;
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            None
        );
        assert_eq!(login_match(&login, &requested("northwind.test")), None);
    }

    #[test]
    fn an_extra_address_widens_only_within_its_own_site() {
        let login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test"],
        );
        assert_eq!(
            login_match(&login, &requested("sso.northwind-id.test")),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            login_match(&login, &requested("sso.northwind-sso.test")),
            None
        );
    }

    #[test]
    fn a_request_origin_must_be_a_bare_origin() {
        assert!(NormalizedOrigin::from_request("https://northwind.test").is_some());
        assert!(NormalizedOrigin::from_request("https://northwind.test/").is_some());
        for value in [
            "https://northwind.test/path",
            "https://northwind.test/?q",
            "https://northwind.test/#f",
            "https://river@northwind.test",
            "http://northwind.test",
            "northwind.test",
        ] {
            assert!(NormalizedOrigin::from_request(value).is_none(), "{value}");
        }
    }

    #[test]
    fn a_non_default_port_is_part_of_the_origin() {
        let origin = NormalizedOrigin::from_request("https://northwind.test:8443").expect("origin");
        assert_eq!(origin.canonical(), "https://northwind.test:8443");
        assert_eq!(origin.host(), "northwind.test:8443");
    }

    #[test]
    fn an_extra_address_on_a_host_without_a_registrable_domain_never_matches() {
        let cases = [
            ("https://192.0.2.10/login", "192.0.2.10"),
            ("https://[2001:db8::1]/login", "[2001:db8::1]"),
            ("https://intranet/login", "intranet"),
            ("https://localhost/login", "localhost"),
            ("https://github.io/login", "github.io"),
            ("https://co.uk/login", "co.uk"),
        ];
        let mut matched = Vec::new();
        for (extra, page) in cases {
            let login = with_extra("https://northwind.test", &[extra]);
            if login_match(&login, &requested(page)).is_some() {
                matched.push(page);
            }
        }
        assert!(
            matched.is_empty(),
            "an extra address on a host without a registrable domain matched {matched:?}"
        );
    }

    #[test]
    fn an_extra_loopback_http_address_never_matches() {
        let login = with_extra("https://northwind.test", &["http://localhost"]);
        let page = NormalizedOrigin::from_page("http", "localhost").expect("loopback page");
        assert_eq!(
            login_match(&login, &page),
            None,
            "an extra address needs a registrable domain to match"
        );
    }

    fn origin(value: &str) -> NormalizedOrigin {
        NormalizedOrigin::from_request(value).expect("origin")
    }

    fn site_kind(login: &VaultEntry, requested: &str) -> Option<OriginMatchKind> {
        login_match(login, &origin(requested))
    }

    fn site_login(url: &str) -> VaultEntry {
        entry(url, MatchRule::Site)
    }

    #[test]
    fn a_sibling_host_matches_only_a_login_whose_rule_is_site() {
        let site = site_login("https://app.northwind.test");
        let exact = entry("https://app.northwind.test", MatchRule::Exact);
        assert_eq!(
            site_kind(&site, "https://evil.northwind.test"),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(
            site_kind(&site, "https://northwind.test"),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(site_kind(&exact, "https://evil.northwind.test"), None);
        assert_eq!(site_kind(&exact, "https://northwind.test"), None);
        assert_eq!(
            site_kind(&site, "https://app.northwind.test"),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn a_private_suffix_tenant_never_matches_another_tenant() {
        let site = site_login("https://alice.github.io");
        assert_eq!(site_kind(&site, "https://bob.github.io"), None);
        assert_eq!(site_kind(&site, "https://alice.github.io.evil.test"), None);
        assert_eq!(
            site_kind(&site, "https://docs.alice.github.io"),
            Some(OriginMatchKind::Site)
        );
        assert!(!same_site(
            &origin("https://alice.blogspot.com"),
            &origin("https://bob.blogspot.com")
        ));
    }

    #[test]
    fn a_public_suffix_host_never_gets_a_site_match() {
        let saved_suffix = site_login("https://github.io");
        assert_eq!(site_kind(&saved_suffix, "https://bob.github.io"), None);

        let saved_tenant = site_login("https://shop.example.co.uk");
        assert_eq!(site_kind(&saved_tenant, "https://co.uk"), None);
        assert_eq!(site_kind(&saved_tenant, "https://other.co.uk"), None);
        assert_eq!(
            site_kind(&saved_tenant, "https://login.example.co.uk"),
            Some(OriginMatchKind::Site)
        );

        let saved_top_level = site_login("https://test");
        assert_eq!(site_kind(&saved_top_level, "https://northwind.test"), None);
    }

    #[test]
    fn ip_addresses_localhost_and_single_label_hosts_never_get_a_site_match() {
        let ipv4 = site_login("https://192.0.2.10");
        assert_eq!(site_kind(&ipv4, "https://192.0.2.11"), None);

        let ipv6 = site_login("https://[2001:db8::1]");
        assert_eq!(site_kind(&ipv6, "https://[2001:db8::2]"), None);

        let local = site_login("http://localhost:3000");
        assert_eq!(site_kind(&local, "https://app.localhost:3000"), None);
        assert_eq!(
            site_kind(&local, "http://localhost:3000"),
            Some(OriginMatchKind::Exact)
        );

        let single = site_login("https://intranet");
        assert_eq!(site_kind(&single, "https://wiki.intranet"), None);
    }

    #[test]
    fn a_different_port_or_scheme_never_gets_a_site_match() {
        let site = site_login("https://northwind.test");
        assert_eq!(site_kind(&site, "https://login.northwind.test:8443"), None);

        let custom_port = site_login("https://northwind.test:8443");
        assert_eq!(
            site_kind(&custom_port, "https://login.northwind.test"),
            None
        );
        assert_eq!(
            site_kind(&custom_port, "https://login.northwind.test:8443"),
            Some(OriginMatchKind::Site)
        );

        let plain_http = site_login("http://northwind.test");
        assert_eq!(site_kind(&plain_http, "https://login.northwind.test"), None);
        assert!(NormalizedOrigin::from_request("http://login.northwind.test").is_none());
    }

    #[test]
    fn a_site_rule_also_covers_the_other_saved_addresses() {
        let mut site = site_login("https://northwind.test");
        site.urls = vec!["https://accounts.northwind-id.test/sign-in".to_string()];
        let mut exact = site.clone();
        exact.match_rule = MatchRule::Exact;
        assert_eq!(
            site_kind(&site, "https://sso.northwind-id.test"),
            Some(OriginMatchKind::Site)
        );
        assert_eq!(site_kind(&exact, "https://sso.northwind-id.test"), None);
        assert_eq!(
            site_kind(&exact, "https://accounts.northwind-id.test"),
            None
        );
    }

    #[test]
    fn a_never_login_matches_no_site() {
        let mut never = site_login("https://app.northwind.test");
        never.match_rule = MatchRule::Never;
        assert_eq!(site_kind(&never, "https://app.northwind.test"), None);
        assert_eq!(site_kind(&never, "https://evil.northwind.test"), None);
    }

    #[test]
    fn a_site_match_ranks_after_an_exact_and_an_alias_match() {
        assert!(OriginMatchKind::Exact < OriginMatchKind::WwwAlias);
        assert!(OriginMatchKind::WwwAlias < OriginMatchKind::Site);
    }

    fn desktop_origin_match_kind(
        saved: &NormalizedOrigin,
        requested: &NormalizedOrigin,
    ) -> Option<OriginMatchKind> {
        if saved == requested {
            return Some(OriginMatchKind::Exact);
        }
        if saved.scheme != requested.scheme || saved.port != requested.port {
            return None;
        }
        let saved_without_www = saved.hostname.strip_prefix("www.");
        let requested_without_www = requested.hostname.strip_prefix("www.");
        let base = match (saved_without_www, requested_without_www) {
            (Some(saved_base), None) if saved_base == requested.hostname => saved_base,
            (None, Some(requested_base)) if saved.hostname == requested_base => requested_base,
            _ => return None,
        };
        base.contains('.').then_some(OriginMatchKind::WwwAlias)
    }

    fn desktop_registrable_domain(hostname: &str) -> Option<&str> {
        if !hostname.contains('.') || hostname.contains(':') {
            return None;
        }
        match Host::parse(hostname) {
            Ok(Host::Domain(domain)) if domain == hostname => psl::domain_str(hostname),
            _ => None,
        }
    }

    fn desktop_same_site(saved: &NormalizedOrigin, requested: &NormalizedOrigin) -> bool {
        saved.scheme == requested.scheme
            && saved.port == requested.port
            && desktop_registrable_domain(&saved.hostname)
                .zip(desktop_registrable_domain(&requested.hostname))
                .is_some_and(|(saved_site, requested_site)| saved_site == requested_site)
    }

    fn desktop_login_match(
        entry: &VaultEntry,
        requested: &NormalizedOrigin,
    ) -> Option<OriginMatchKind> {
        if entry.match_rule == MatchRule::Never {
            return None;
        }
        if let Some(saved) = NormalizedOrigin::from_saved_url(&entry.url) {
            if let Some(kind) = desktop_origin_match_kind(&saved, requested) {
                return Some(kind);
            }
        }
        if entry.match_rule != MatchRule::Site {
            return None;
        }
        std::iter::once(&entry.url)
            .chain(entry.urls.iter())
            .filter_map(|url| NormalizedOrigin::from_saved_url(url))
            .find(|saved| desktop_same_site(saved, requested))
            .map(|_| OriginMatchKind::Site)
    }

    #[test]
    fn login_match_never_matches_wider_than_a_copy_of_the_desktop_matcher() {
        let saved = [
            "https://northwind.test",
            "https://www.northwind.test",
            "https://login.northwind.test",
            "https://northwind.test:8443",
            "http://localhost",
            "http://localhost:3000",
            "https://192.0.2.10",
            "https://[2001:db8::1]",
            "https://alice.github.io",
            "https://github.io",
            "https://shop.example.co.uk",
            "https://co.uk",
            "https://intranet",
            "https://xn--nrthwind-n4a.test",
            "https://alice.blogspot.com",
            "https://northwind.test.",
            "https://river:secret@northwind.test",
            "not a url",
            "",
        ];
        let mut pages: Vec<NormalizedOrigin> = [
            "northwind.test",
            "www.northwind.test",
            "login.northwind.test",
            "evil.northwind.test",
            "www.login.northwind.test",
            "192.0.2.10",
            "[2001:db8::1]",
            "localhost",
            "intranet",
            "github.io",
            "alice.github.io",
            "bob.github.io",
            "docs.alice.github.io",
            "co.uk",
            "example.co.uk",
            "shop.example.co.uk",
            "other.co.uk",
            "xn--nrthwind-n4a.test",
            "northwind.test.evil.test",
            "alice.blogspot.com",
            "bob.blogspot.com",
            "a.b.c.d.example.com",
        ]
        .iter()
        .filter_map(|domain| NormalizedOrigin::from_page("https", domain))
        .collect();
        pages.extend(NormalizedOrigin::from_page("http", "localhost"));
        pages.extend(NormalizedOrigin::from_page("http", "127.0.0.1"));
        for value in [
            "https://northwind.test:8443",
            "https://login.northwind.test:8443",
            "http://localhost:3000",
        ] {
            pages.extend(NormalizedOrigin::from_request(value));
        }
        let mut wider = Vec::new();
        let mut checked = 0;
        for main in saved {
            for extra in saved {
                for rule in [MatchRule::Exact, MatchRule::Site, MatchRule::Never] {
                    let mut login = entry(main, rule);
                    login.urls = vec![extra.to_string()];
                    for page in &pages {
                        checked += 1;
                        let android = login_match(&login, page);
                        let desktop = desktop_login_match(&login, page);
                        if android.is_some() && android != desktop {
                            wider.push(format!(
                                "{main} + {extra} {rule:?} on {}: android {android:?}, desktop {desktop:?}",
                                page.canonical()
                            ));
                        }
                    }
                }
            }
        }
        assert!(checked > 10_000, "{checked}");
        assert!(
            wider.is_empty(),
            "{} cases: {:#?}",
            wider.len(),
            &wider[..wider.len().min(10)]
        );
    }
}
