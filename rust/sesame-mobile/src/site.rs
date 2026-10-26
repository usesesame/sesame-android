pub(crate) fn site_of(url: &str) -> String {
    let trimmed = url.trim();
    let after_scheme = trimmed.split_once("://").map_or(trimmed, |(_, rest)| rest);
    let authority = after_scheme
        .split(['/', '?', '#'])
        .next()
        .unwrap_or_default();
    let host_and_port = authority
        .rsplit_once('@')
        .map_or(authority, |(_, host)| host);
    let host = match host_and_port.strip_prefix('[') {
        Some(bracketed) => bracketed.split(']').next().unwrap_or_default(),
        None => host_and_port.split(':').next().unwrap_or_default(),
    };
    let lowered = host.to_ascii_lowercase();
    lowered.strip_prefix("www.").unwrap_or(&lowered).to_string()
}

#[cfg(test)]
mod tests {
    use super::site_of;

    #[test]
    fn extracts_the_host() {
        assert_eq!(site_of("https://login.example.test"), "login.example.test");
        assert_eq!(
            site_of("https://login.example.test/a/b?x=1#top"),
            "login.example.test"
        );
        assert_eq!(
            site_of("  HTTP://Login.Example.Test  "),
            "login.example.test"
        );
    }

    #[test]
    fn drops_www_port_and_credentials() {
        assert_eq!(
            site_of("https://www.example.test:8443/path"),
            "example.test"
        );
        assert_eq!(
            site_of("https://river:fictional-secret@login.example.test/"),
            "login.example.test"
        );
        assert_eq!(site_of("example.test:8443/path"), "example.test");
        assert_eq!(site_of("example.test"), "example.test");
    }

    #[test]
    fn handles_bracketed_addresses() {
        assert_eq!(site_of("https://[2001:db8::1]:8443/x"), "2001:db8::1");
    }

    #[test]
    fn returns_an_empty_string_when_there_is_no_host() {
        assert_eq!(site_of(""), "");
        assert_eq!(site_of("   "), "");
        assert_eq!(site_of("https://"), "");
        assert_eq!(site_of("https:///path"), "");
        assert_eq!(site_of("https://user@/path"), "");
    }
}
