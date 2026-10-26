const MAX_PACKAGE_NAME_CHARS: usize = 255;
const MAX_DIGESTS: usize = 16;
const DIGEST_HEX_CHARS: usize = 64;

#[derive(uniffi::Record)]
pub struct FillTarget {
    pub package_name: String,
    pub signing_cert_sha256: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct CanonicalTarget {
    package_name: String,
    digests: Vec<String>,
}

impl CanonicalTarget {
    pub(crate) fn new(target: &FillTarget) -> Option<Self> {
        let package_name = &target.package_name;
        let name_is_valid = !package_name.is_empty()
            && package_name.len() <= MAX_PACKAGE_NAME_CHARS
            && package_name.contains('.')
            && package_name
                .bytes()
                .all(|byte| byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'.');
        if !name_is_valid {
            return None;
        }
        if target.signing_cert_sha256.is_empty() || target.signing_cert_sha256.len() > MAX_DIGESTS {
            return None;
        }
        let mut digests = Vec::with_capacity(target.signing_cert_sha256.len());
        for digest in &target.signing_cert_sha256 {
            if digest.len() != DIGEST_HEX_CHARS
                || !digest.bytes().all(|byte| byte.is_ascii_hexdigit())
            {
                return None;
            }
            digests.push(digest.to_ascii_lowercase());
        }
        digests.sort();
        digests.dedup();
        Some(Self {
            package_name: package_name.clone(),
            digests,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn digest(seed: char) -> String {
        seed.to_string().repeat(DIGEST_HEX_CHARS)
    }

    fn target(package: &str, digests: &[String]) -> FillTarget {
        FillTarget {
            package_name: package.to_string(),
            signing_cert_sha256: digests.to_vec(),
        }
    }

    #[test]
    fn sorts_deduplicates_and_lowercases_digests() {
        let canonical = CanonicalTarget::new(&target(
            "test.example.app",
            &[digest('B'), digest('a'), digest('b')],
        ))
        .map(|canonical| canonical.digests);
        assert_eq!(canonical, Some(vec![digest('a'), digest('b')]));
    }

    #[test]
    fn equal_targets_match_regardless_of_order_and_case() {
        let first = CanonicalTarget::new(&target("test.example.app", &[digest('a'), digest('B')]));
        let second = CanonicalTarget::new(&target("test.example.app", &[digest('b'), digest('A')]));
        assert!(first.is_some());
        assert_eq!(first, second);
    }

    #[test]
    fn rejects_bad_package_names() {
        let digests = [digest('a')];
        for package in [
            "",
            "nodots",
            "test.example app",
            "test.example/app",
            "test.exämple",
            "test.example\n",
            &format!("a.{}", "b".repeat(254)),
        ] {
            assert!(
                CanonicalTarget::new(&target(package, &digests)).is_none(),
                "{package:?}"
            );
        }
        assert!(CanonicalTarget::new(&target("Test_1.example.App2", &digests)).is_some());
        assert!(
            CanonicalTarget::new(&target(&format!("a.{}", "b".repeat(253)), &digests)).is_some()
        );
    }

    #[test]
    fn rejects_bad_digest_lists() {
        assert!(CanonicalTarget::new(&target("test.example.app", &[])).is_none());
        assert!(CanonicalTarget::new(&target("test.example.app", &["abc".to_string()])).is_none());
        assert!(CanonicalTarget::new(&target(
            "test.example.app",
            &[format!("{}g", "a".repeat(63))]
        ))
        .is_none());
        assert!(
            CanonicalTarget::new(&target("test.example.app", &[format!("{}a", digest('a'))]))
                .is_none()
        );
        let sixteen: Vec<String> = "0123456789abcdef".chars().map(digest).collect();
        assert!(CanonicalTarget::new(&target("test.example.app", &sixteen)).is_some());
        let mut seventeen = sixteen;
        seventeen.push(digest('A'));
        assert!(CanonicalTarget::new(&target("test.example.app", &seventeen)).is_none());
    }
}
