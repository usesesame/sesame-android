use std::time::Instant;

use sesame_core::api::open_vault_with_recovery_kit;
use sesame_core::loader::VaultLoader;

use super::*;
use crate::fixtures::FIXTURE_PASSWORD;
use crate::setup::create_vault;
use crate::test_support::TestDir;

fn clock(seconds: u64) -> BootClock {
    BootClock {
        boot_id: "12345678-1234-1234-1234-123456789abc".into(),
        seconds,
    }
}

fn ready(directory: &TestDir) -> (SessionCore, Vec<u8>) {
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = create_vault(
        path.clone(),
        "Fictional vault".into(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    let kit = created.recovery_kit.clone();
    created
        .session
        .complete_recovery_setup(kit.clone())
        .expect("setup");
    created.session.lock();
    (
        SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("unlocked"),
        kit,
    )
}

#[test]
fn a_request_waits_the_full_delay_and_repeated_requests_keep_the_start() {
    let directory = TestDir::new();
    let (core, _) = ready(&directory);
    let now = Instant::now();
    let requested = core
        .request_recovery_replacement(now, &clock(100))
        .expect("request");
    assert_eq!(requested.seconds_remaining, RECOVERY_REPLACEMENT_DELAY_SECS);
    let repeated = core
        .request_recovery_replacement(now, &clock(160))
        .expect("same request");
    assert_eq!(
        repeated.seconds_remaining,
        RECOVERY_REPLACEMENT_DELAY_SECS - 60
    );
    assert!(
        !status(
            core.vault_ref().expect("vault"),
            &clock(99 + RECOVERY_REPLACEMENT_DELAY_SECS)
        )
        .expect("status")
        .ready
    );
    assert!(
        status(
            core.vault_ref().expect("vault"),
            &clock(100 + RECOVERY_REPLACEMENT_DELAY_SECS)
        )
        .expect("status")
        .ready
    );
}

#[test]
fn a_reboot_or_reversed_uptime_restarts_the_wait() {
    let directory = TestDir::new();
    let (core, _) = ready(&directory);
    core.request_recovery_replacement(Instant::now(), &clock(100))
        .expect("request");
    let mut reboot = clock(900_000);
    reboot.boot_id = "abcdefab-1234-1234-1234-123456789abc".into();
    assert_eq!(
        status(core.vault_ref().expect("vault"), &reboot)
            .expect("reboot")
            .seconds_remaining,
        RECOVERY_REPLACEMENT_DELAY_SECS
    );
    assert_eq!(
        status(
            core.vault_ref().expect("vault"),
            &BootClock {
                seconds: 1,
                ..reboot
            }
        )
        .expect("reversed")
        .seconds_remaining,
        RECOVERY_REPLACEMENT_DELAY_SECS
    );
}

#[test]
fn a_completed_request_rotates_the_kit_and_cannot_be_replayed() {
    let directory = TestDir::new();
    let (mut core, kit) = ready(&directory);
    let now = Instant::now();
    core.request_recovery_replacement(now, &clock(100))
        .expect("request");
    let saved_request = std::fs::read(directory.path(REQUEST_FILE)).expect("request bytes");
    let changed = core
        .complete_recovery_replacement(
            now,
            &clock(100 + RECOVERY_REPLACEMENT_DELAY_SECS),
            FIXTURE_PASSWORD.as_bytes(),
        )
        .expect("replaced");
    let file = VaultLoader::read(&directory.path("vault.sesame")).expect("vault");
    assert!(open_vault_with_recovery_kit(
        &file,
        std::str::from_utf8(&changed.recovery_kit).expect("kit")
    )
    .is_ok());
    assert!(
        open_vault_with_recovery_kit(&file, std::str::from_utf8(&kit).expect("old kit")).is_err()
    );
    assert!(!directory.path(REQUEST_FILE).exists());
    std::fs::write(directory.path(REQUEST_FILE), saved_request).expect("replayed");
    assert_eq!(
        status(core.vault_ref().expect("vault"), &clock(999_999)).unwrap_err(),
        MobileError::RecoveryRequestInvalid
    );
    assert_eq!(
        core.require_presence(now),
        Err(MobileError::PresenceRequired)
    );
}

#[test]
fn early_wrong_password_and_locked_attempts_change_nothing() {
    let directory = TestDir::new();
    let (mut core, _) = ready(&directory);
    let now = Instant::now();
    core.request_recovery_replacement(now, &clock(100))
        .expect("request");
    let before = std::fs::read(directory.path("vault.sesame")).expect("vault");
    assert!(matches!(
        core.complete_recovery_replacement(now, &clock(101), FIXTURE_PASSWORD.as_bytes()),
        Err(MobileError::RecoveryNotReady)
    ));
    assert!(matches!(
        core.complete_recovery_replacement(
            now,
            &clock(100 + RECOVERY_REPLACEMENT_DELAY_SECS),
            b"fictional wrong password"
        ),
        Err(MobileError::PasswordIncorrect)
    ));
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("unchanged"),
        before
    );
    assert!(directory.path(REQUEST_FILE).exists());
    core.lock();
    assert_eq!(
        core.request_recovery_replacement(now, &clock(100)),
        Err(MobileError::Locked)
    );
}

#[test]
fn malformed_or_cross_vault_requests_never_become_ready() {
    let first = TestDir::new();
    let second = TestDir::new();
    let (core, _) = ready(&first);
    let (other, _) = ready(&second);
    core.request_recovery_replacement(Instant::now(), &clock(100))
        .expect("request");
    let bytes = std::fs::read(first.path(REQUEST_FILE)).expect("bytes");
    std::fs::write(second.path(REQUEST_FILE), bytes).expect("cross vault");
    assert_eq!(
        status(other.vault_ref().expect("vault"), &clock(999_999)).unwrap_err(),
        MobileError::RecoveryRequestInvalid
    );
    for bytes in [b"malformed".to_vec(), vec![0; 1025], vec![255; 10]] {
        std::fs::write(first.path(REQUEST_FILE), bytes).expect("malformed");
        assert_eq!(
            status(core.vault_ref().expect("vault"), &clock(999_999)).unwrap_err(),
            MobileError::RecoveryRequestInvalid
        );
    }
}

#[test]
fn clock_parsing_refuses_malformed_or_overflowed_values() {
    assert!(BootClock::parse("bad", "100.00 0.00").is_err());
    for value in [
        "-1.0",
        "NaN",
        "18446744073709551616.00",
        "1.bad",
        "1.",
        ".00",
    ] {
        assert!(
            BootClock::parse(&clock(0).boot_id, value).is_err(),
            "{value}"
        );
    }
}

#[test]
fn a_process_restart_keeps_the_request_but_cancel_removes_it() {
    let directory = TestDir::new();
    let (core, _) = ready(&directory);
    core.request_recovery_replacement(Instant::now(), &clock(100))
        .expect("request");
    drop(core);
    let reopened = SessionCore::open(
        &directory.path("vault.sesame").to_string_lossy(),
        FIXTURE_PASSWORD.as_bytes(),
    )
    .expect("reopened");
    assert_eq!(
        status(reopened.vault_ref().expect("vault"), &clock(200))
            .expect("status")
            .seconds_remaining,
        RECOVERY_REPLACEMENT_DELAY_SECS - 100
    );
    remove(&directory.path(REQUEST_FILE)).expect("cancel");
    assert!(
        !status(reopened.vault_ref().expect("vault"), &clock(999_999))
            .expect("none")
            .pending
    );
}

#[cfg(unix)]
#[test]
fn a_linked_request_is_refused_and_cancel_does_not_change_its_target() {
    let directory = TestDir::new();
    let (core, _) = ready(&directory);
    let elsewhere = directory.path("unrelated");
    std::fs::write(&elsewhere, b"fictional original").expect("target");
    std::os::unix::fs::symlink(&elsewhere, directory.path(REQUEST_FILE)).expect("link");
    assert_eq!(
        status(core.vault_ref().expect("vault"), &clock(999_999)).unwrap_err(),
        MobileError::RecoveryRequestInvalid
    );
    remove(&directory.path(REQUEST_FILE)).expect("cancel");
    assert_eq!(
        std::fs::read(&elsewhere).expect("unchanged"),
        b"fictional original"
    );
}

#[test]
fn failed_storage_preserves_the_vault_and_a_retryable_request() {
    let directory = TestDir::new();
    let (mut core, _) = ready(&directory);
    let now = Instant::now();
    core.request_recovery_replacement(now, &clock(100))
        .expect("request");
    let path = directory.path("vault.sesame");
    let saved = directory.path("saved.sesame");
    std::fs::rename(&path, &saved).expect("saved");
    std::fs::create_dir(&path).expect("obstruction");
    assert!(core
        .complete_recovery_replacement(
            now,
            &clock(100 + RECOVERY_REPLACEMENT_DELAY_SECS),
            FIXTURE_PASSWORD.as_bytes()
        )
        .is_err());
    std::fs::remove_dir(&path).expect("removed");
    std::fs::rename(saved, &path).expect("restored");
    assert!(
        status(
            core.vault_ref().expect("vault"),
            &clock(100 + RECOVERY_REPLACEMENT_DELAY_SECS)
        )
        .expect("retryable")
        .ready
    );
    assert!(SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).is_ok());
}

#[test]
fn repeated_wrong_passwords_apply_the_presence_cooldown() {
    let directory = TestDir::new();
    let (mut core, _) = ready(&directory);
    let now = Instant::now();
    core.request_recovery_replacement(now, &clock(100))
        .expect("request");
    let ready = clock(100 + RECOVERY_REPLACEMENT_DELAY_SECS);
    for _ in 0..3 {
        assert!(matches!(
            core.complete_recovery_replacement(now, &ready, b"fictional wrong password"),
            Err(MobileError::PasswordIncorrect)
        ));
    }
    assert!(matches!(
        core.complete_recovery_replacement(now, &ready, FIXTURE_PASSWORD.as_bytes()),
        Err(MobileError::PresenceCooldown)
    ));
}
