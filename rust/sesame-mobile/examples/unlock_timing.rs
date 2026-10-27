use std::path::PathBuf;
use std::time::{Duration, Instant};

use sesame_mobile::fixtures::{build_fixture_vault, FIXTURE_PASSWORD};
use sesame_mobile::VaultSession;

const LOGINS: usize = 1000;
const RUNS: usize = 20;

fn milliseconds(duration: Duration) -> f64 {
    duration.as_secs_f64() * 1000.0
}

fn main() {
    let directory: PathBuf = std::env::temp_dir().join(format!(
        "sesame-mobile-unlock-timing-{}",
        std::process::id()
    ));
    std::fs::create_dir_all(&directory).expect("timing directory");
    let vault_path = directory.join("vault.sesame");
    build_fixture_vault(&vault_path, LOGINS).expect("fixture vault");
    let vault_text = vault_path.to_string_lossy().into_owned();

    let mut timings: Vec<f64> = Vec::with_capacity(RUNS);
    for _ in 0..RUNS {
        let password = FIXTURE_PASSWORD.as_bytes().to_vec();
        let started = Instant::now();
        let session = VaultSession::unlock(vault_text.clone(), password).expect("unlock");
        timings.push(milliseconds(started.elapsed()));
        drop(session);
    }
    std::fs::remove_dir_all(&directory).expect("timing cleanup");

    timings.sort_by(f64::total_cmp);
    let median = (timings[RUNS / 2 - 1] + timings[RUNS / 2]) / 2.0;
    println!(
        "zeroing-allocator={} logins={LOGINS} runs={RUNS} median_ms={median:.1} min_ms={:.1} max_ms={:.1}",
        cfg!(feature = "zeroing-allocator"),
        timings[0],
        timings[RUNS - 1],
    );
}
