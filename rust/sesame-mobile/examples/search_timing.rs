use std::path::PathBuf;
use std::time::{Duration, Instant};

use sesame_core::random_id;
use sesame_mobile::fixtures::{build_mixed_vault, measure_index_build, FIXTURE_PASSWORD};
use sesame_mobile::VaultSession;

const ITEM_COUNT: usize = 5_000;
const SEARCH_COUNT: usize = 200;
const SEARCH_LIMIT: u32 = 50;

const QUERIES: [&str; 20] = [
    "harbor",
    "quillwork studio",
    "lantern",
    "mail",
    "marlow fennick",
    "kaunas",
    "hrbor",
    "ed25519",
    "residence card",
    "travel desk",
    "finance",
    "user04",
    "willow ledger",
    "zzzz",
    "fictional visa",
    "brightmarket",
    "northwind portal",
    "ember",
    "a",
    "service0123 example test",
];

fn percentile(sorted: &[Duration], fraction: f64) -> Duration {
    let rank = ((sorted.len() as f64) * fraction).ceil() as usize;
    sorted[rank.clamp(1, sorted.len()) - 1]
}

fn milliseconds(duration: Duration) -> f64 {
    duration.as_secs_f64() * 1000.0
}

fn main() -> Result<(), String> {
    let directory = std::env::args()
        .nth(1)
        .map(PathBuf::from)
        .unwrap_or_else(std::env::temp_dir)
        .join(format!("sesame-search-timing-{}", random_id()));
    std::fs::create_dir(&directory).map_err(|error| error.to_string())?;
    let path = directory.join("vault.sesame");
    let outcome = run(&path);
    let _ = std::fs::remove_dir_all(&directory);
    outcome
}

fn run(path: &std::path::Path) -> Result<(), String> {
    let started = Instant::now();
    build_mixed_vault(path, ITEM_COUNT)?;
    println!(
        "built a fictional vault of {ITEM_COUNT} mixed items in {:.0} ms",
        milliseconds(started.elapsed())
    );

    let index_build = measure_index_build(path)?;
    println!("index build {:.1} ms", milliseconds(index_build));

    let started = Instant::now();
    let session = VaultSession::unlock(
        path.to_string_lossy().into_owned(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    )
    .map_err(|error| error.to_string())?;
    println!(
        "unlock including key derivation and index {:.0} ms",
        milliseconds(started.elapsed())
    );

    let mut all: Vec<Duration> = Vec::with_capacity(SEARCH_COUNT);
    let mut per_query: Vec<Vec<Duration>> = vec![Vec::new(); QUERIES.len()];
    let mut hits = vec![0_usize; QUERIES.len()];
    for run in 0..SEARCH_COUNT {
        let slot = run % QUERIES.len();
        let started = Instant::now();
        let results = session
            .search(QUERIES[slot].to_string(), None, SEARCH_LIMIT)
            .map_err(|error| error.to_string())?;
        let elapsed = started.elapsed();
        hits[slot] = results.len();
        per_query[slot].push(elapsed);
        all.push(elapsed);
    }

    println!(
        "{:<28} {:>5} {:>10} {:>10} {:>10}",
        "query", "hits", "median ms", "p95 ms", "max ms"
    );
    for (slot, query) in QUERIES.iter().enumerate() {
        let mut timings = per_query[slot].clone();
        timings.sort();
        println!(
            "{:<28} {:>5} {:>10.2} {:>10.2} {:>10.2}",
            query,
            hits[slot],
            milliseconds(percentile(&timings, 0.5)),
            milliseconds(percentile(&timings, 0.95)),
            milliseconds(timings[timings.len() - 1]),
        );
    }
    all.sort();
    println!(
        "all {SEARCH_COUNT} searches: median {:.2} ms, p95 {:.2} ms, max {:.2} ms",
        milliseconds(percentile(&all, 0.5)),
        milliseconds(percentile(&all, 0.95)),
        milliseconds(all[all.len() - 1]),
    );
    Ok(())
}
