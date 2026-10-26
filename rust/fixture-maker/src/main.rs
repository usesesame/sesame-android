use std::path::PathBuf;
use std::process::ExitCode;

use sesame_mobile::fixtures::{build_fixture_vault, FIXTURE_PASSWORD};

struct Arguments {
    out: PathBuf,
    logins: usize,
}

fn parse_arguments() -> Result<Arguments, String> {
    let mut out = None;
    let mut logins = None;
    let mut arguments = std::env::args().skip(1);
    while let Some(flag) = arguments.next() {
        let value = arguments
            .next()
            .ok_or_else(|| format!("{flag} needs a value"))?;
        match flag.as_str() {
            "--out" => out = Some(PathBuf::from(value)),
            "--logins" => {
                logins = Some(
                    value
                        .parse::<usize>()
                        .map_err(|_| "--logins needs a whole number".to_string())?,
                )
            }
            _ => return Err(format!("unknown argument {flag}")),
        }
    }
    Ok(Arguments {
        out: out.ok_or("usage: fixture-maker --out <path.sesame> --logins <N>")?,
        logins: logins.ok_or("usage: fixture-maker --out <path.sesame> --logins <N>")?,
    })
}

fn run() -> Result<(), String> {
    let arguments = parse_arguments()?;
    let out = if arguments.out.is_absolute() {
        arguments.out
    } else {
        std::env::current_dir()
            .map_err(|_| "could not read the current folder".to_string())?
            .join(arguments.out)
    };
    build_fixture_vault(&out, arguments.logins)?;
    println!(
        "wrote {} logins to {} with master password {}",
        arguments.logins,
        out.display(),
        FIXTURE_PASSWORD
    );
    Ok(())
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(message) => {
            eprintln!("{message}");
            ExitCode::FAILURE
        }
    }
}
