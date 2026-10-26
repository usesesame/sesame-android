use crate::error::MobileError;

const MAX_PASSWORD_BYTES: usize = 4096;

pub(crate) fn password_text(bytes: &[u8]) -> Result<&str, MobileError> {
    if bytes.is_empty() || bytes.len() > MAX_PASSWORD_BYTES {
        return Err(MobileError::InvalidInput);
    }
    std::str::from_utf8(bytes).map_err(|_| MobileError::InvalidInput)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_text_within_the_limits() {
        assert_eq!(
            password_text(b"fictional passphrase").ok(),
            Some("fictional passphrase")
        );
        assert_eq!(
            password_text(&[b'a'; MAX_PASSWORD_BYTES])
                .map(str::len)
                .ok(),
            Some(MAX_PASSWORD_BYTES)
        );
    }

    #[test]
    fn rejects_empty_oversized_and_non_utf8_input() {
        assert!(matches!(password_text(b""), Err(MobileError::InvalidInput)));
        assert!(matches!(
            password_text(&[b'a'; MAX_PASSWORD_BYTES + 1]),
            Err(MobileError::InvalidInput)
        ));
        assert!(matches!(
            password_text(&[0xff, 0xfe, 0x41]),
            Err(MobileError::InvalidInput)
        ));
    }
}
