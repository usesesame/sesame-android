use super::*;

const EPOCH: u64 = 7;

fn after(base: Instant, seconds: u64) -> Instant {
    base + Duration::from_secs(seconds)
}

fn granted(base: Instant) -> Presence {
    let mut presence = Presence::default();
    presence.grant(base, EPOCH).expect("grant");
    presence
}

fn fail(presence: &mut Presence, now: Instant, times: u32) {
    for _ in 0..times {
        presence.record_failure(now).expect("failure recorded");
    }
}

fn is_required(result: Result<(), MobileError>) -> bool {
    matches!(result, Err(MobileError::PresenceRequired))
}

fn is_cooldown(result: Result<(), MobileError>) -> bool {
    matches!(result, Err(MobileError::PresenceCooldown))
}

#[test]
fn without_a_grant_presence_is_required() {
    let presence = Presence::default();
    assert!(is_required(presence.require(Instant::now(), EPOCH)));
}

#[test]
fn a_grant_lasts_until_exactly_120_seconds_and_does_not_slide() {
    let base = Instant::now();
    let presence = granted(base);
    assert_eq!(PRESENCE_LIFETIME, Duration::from_secs(120));
    assert!(presence.require(base, EPOCH).is_ok());
    assert!(presence.require(after(base, 60), EPOCH).is_ok());
    assert!(presence
        .require(base + Duration::from_millis(119_999), EPOCH)
        .is_ok());
    assert!(presence.require(after(base, 60), EPOCH).is_ok());
    assert!(is_required(presence.require(after(base, 120), EPOCH)));
    assert!(is_required(presence.require(after(base, 121), EPOCH)));
}

#[test]
fn a_grant_covers_its_epoch_only() {
    let base = Instant::now();
    let presence = granted(base);
    assert!(presence.require(base, EPOCH).is_ok());
    assert!(is_required(presence.require(base, EPOCH + 1)));
    assert!(is_required(presence.require(base, EPOCH - 1)));
}

#[test]
fn revoking_ends_the_grant() {
    let base = Instant::now();
    let mut presence = granted(base);
    presence.revoke();
    assert!(is_required(presence.require(base, EPOCH)));
}

#[test]
fn a_new_grant_replaces_an_expired_one() {
    let base = Instant::now();
    let mut presence = granted(base);
    assert!(is_required(presence.require(after(base, 500), EPOCH)));
    presence.grant(after(base, 500), EPOCH).expect("grant");
    assert!(presence.require(after(base, 619), EPOCH).is_ok());
    assert!(is_required(presence.require(after(base, 620), EPOCH)));
}

#[test]
fn two_failures_start_no_cooldown() {
    let base = Instant::now();
    let mut presence = Presence::default();
    fail(&mut presence, base, 2);
    assert!(presence.ensure_not_cooling(base).is_ok());
}

#[test]
fn the_cooldown_starts_at_five_seconds_doubles_and_stops_at_300() {
    let base = Instant::now();
    let mut presence = Presence::default();
    fail(&mut presence, base, 2);
    let mut now = base;
    let expected = [5_u64, 10, 20, 40, 80, 160, 300, 300, 300];
    for wait in expected {
        presence.record_failure(now).expect("failure recorded");
        assert!(
            is_cooldown(presence.ensure_not_cooling(now)),
            "cooling for {wait}"
        );
        assert!(
            is_cooldown(presence.ensure_not_cooling(now + Duration::from_millis(wait * 1000 - 1))),
            "still cooling just before {wait}"
        );
        now += Duration::from_secs(wait);
        assert!(
            presence.ensure_not_cooling(now).is_ok(),
            "free at exactly {wait}"
        );
    }
}

#[test]
fn a_success_resets_the_failure_count_and_the_cooldown() {
    let base = Instant::now();
    let mut presence = Presence::default();
    fail(&mut presence, base, 5);
    assert!(is_cooldown(presence.ensure_not_cooling(base)));
    let later = after(base, 600);
    presence.grant(later, EPOCH).expect("grant");
    assert!(presence.ensure_not_cooling(later).is_ok());
    fail(&mut presence, later, 2);
    assert!(presence.ensure_not_cooling(later).is_ok());
    presence.record_failure(later).expect("failure recorded");
    assert!(is_cooldown(presence.ensure_not_cooling(later)));
    assert!(presence
        .ensure_not_cooling(later + Duration::from_secs(5))
        .is_ok());
}

#[test]
fn a_cooldown_ends_a_live_grant() {
    let base = Instant::now();
    let mut presence = granted(base);
    fail(&mut presence, base, 2);
    assert!(presence.require(base, EPOCH).is_ok());
    presence.record_failure(base).expect("failure recorded");
    assert!(is_cooldown(presence.require(base, EPOCH)));
}

#[test]
fn require_reports_the_cooldown_only_while_it_lasts() {
    let base = Instant::now();
    let mut presence = Presence::default();
    fail(&mut presence, base, 3);
    assert!(is_cooldown(presence.require(base, EPOCH)));
    assert!(is_required(presence.require(after(base, 5), EPOCH)));
}

#[test]
fn a_huge_failure_count_stays_at_the_cap() {
    let base = Instant::now();
    let mut presence = Presence::default();
    fail(&mut presence, base, 5_000);
    assert!(is_cooldown(
        presence.ensure_not_cooling(base + Duration::from_secs(299))
    ));
    assert!(presence
        .ensure_not_cooling(base + Duration::from_secs(300))
        .is_ok());
}
