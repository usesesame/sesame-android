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

pub(crate) fn login_match(
    entry: &VaultEntry,
    requested: &NormalizedOrigin,
) -> Option<OriginMatchKind> {
    if entry.match_rule == MatchRule::Never || !credential_fields_valid(entry) {
        return None;
    }
    let main = NormalizedOrigin::from_saved_url(&entry.url)
        .and_then(|saved| origin_match_kind(&saved, requested));
    if entry.match_rule != MatchRule::Site {
        return main;
    }
    entry
        .urls
        .iter()
        .filter_map(|url| NormalizedOrigin::from_saved_url(url))
        .filter_map(|saved| origin_match_kind(&saved, requested))
        .chain(main)
        .min()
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
    fn a_subdomain_or_parent_never_matches_without_the_site_rule_list() {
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
            None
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
            Some(OriginMatchKind::Exact)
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
    fn an_extra_address_matches_like_the_main_address() {
        let login = with_extra(
            "https://northwind.test",
            &[
                "https://accounts.northwind-id.test/sign-in",
                "https://www.shop.example.test",
            ],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            login_match(&login, &requested("shop.example.test")),
            Some(OriginMatchKind::WwwAlias)
        );
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn the_best_match_among_all_addresses_is_reported() {
        let login = with_extra("https://www.northwind.test", &["https://northwind.test"]);
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::Exact)
        );
    }

    #[test]
    fn a_page_that_matches_no_saved_address_never_matches() {
        let login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test"],
        );
        for domain in [
            "login.northwind.test",
            "northwind-id.test",
            "login.accounts.northwind-id.test",
            "192.0.2.10",
        ] {
            assert_eq!(login_match(&login, &requested(domain)), None, "{domain}");
        }
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Exact)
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
            "accöunts.northwind-id.test",
            "www.www.accounts.northwind-id.test",
            "evilaccounts.northwind-id.test",
        ] {
            assert_eq!(login_match(&login, &requested(domain)), None, "{domain}");
        }
        assert_eq!(
            login_match(&login, &requested("www.accounts.northwind-id.test")),
            Some(OriginMatchKind::WwwAlias)
        );
    }

    #[test]
    fn a_plain_http_or_other_port_extra_address_never_matches_an_https_page() {
        let login = with_extra(
            "https://northwind.test",
            &[
                "http://accounts.northwind-id.test",
                "https://accounts.northwind-id.test:8443",
                "https://portal.northwind-id.test",
            ],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            None
        );
        assert_eq!(
            login_match(&login, &requested("portal.northwind-id.test")),
            Some(OriginMatchKind::Exact)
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
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            login_match(&login, &requested("northwind.test")),
            Some(OriginMatchKind::Exact)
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
            Some(OriginMatchKind::Exact)
        );
        login.match_rule = MatchRule::Never;
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            None
        );
        assert_eq!(login_match(&login, &requested("northwind.test")), None);
    }

    #[test]
    fn an_extra_address_does_not_widen_to_its_subdomains() {
        let login = with_extra(
            "https://northwind.test",
            &["https://accounts.northwind-id.test"],
        );
        assert_eq!(
            login_match(&login, &requested("accounts.northwind-id.test")),
            Some(OriginMatchKind::Exact)
        );
        assert_eq!(
            login_match(&login, &requested("sso.northwind-id.test")),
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
}
