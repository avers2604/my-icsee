#![forbid(unsafe_code)]

mod rtp;

use std::fs;
use std::io::{self, Read};

fn unhex(s: &str) -> Option<Vec<u8>> {
    if s.len() > 131072 || s.len() % 2 != 0 {
        return None;
    }
    fn digit(b: u8) -> Option<u8> {
        match b {
            b'0'..=b'9' => Some(b - b'0'),
            b'a'..=b'f' => Some(b - b'a' + 10),
            _ => None,
        }
    }
    s.as_bytes().chunks_exact(2)
        .map(|pair| Some((digit(pair[0])? << 4) | digit(pair[1])?))
        .collect()
}

fn run() -> Result<(), String> {
    let args: Vec<_> = std::env::args_os().collect();
    if args.len() != 2 {
        return Err("Expected one synthetic corpus path".into());
    }
    let mut corpus = String::new();
    let limit = 16 * 1024 * 1024;
    fs::File::open(&args[1]).map_err(|_| "Cannot open corpus")?
        .take(limit + 1).read_to_string(&mut corpus).map_err(|_| "Cannot read corpus")?;
    if corpus.len() as u64 > limit {
        return Err("Corpus too large".into());
    }
    let mut count = 0;
    let mut accepted = 0;
    for line in corpus.lines() {
        count += 1;
        if count > 3259 || line.len() > 263000 {
            return Err("Invalid corpus bounds".into());
        }
        let fields: Vec<_> = line.split('\t').collect();
        if fields.len() != 4 {
            return Err(format!("Invalid fields at case {count}"));
        }
        let pt: i32 = fields[0].parse().map_err(|_| "Invalid payload type")?;
        let ssrc: i64 = fields[1].parse().map_err(|_| "Invalid SSRC")?;
        let raw = unhex(fields[2]).ok_or("Invalid packet hex")?;
        let actual = rtp::parse(&raw, pt, ssrc);
        let matches = if fields[3] == "reject" {
            actual.is_none()
        } else {
            let expected: Vec<_> = fields[3].split(',').collect();
            if expected.len() != 4 {
                return Err("Invalid expected packet".into());
            }
            let sequence: u16 = expected[0].parse().map_err(|_| "Invalid sequence")?;
            let timestamp: u32 = expected[1].parse().map_err(|_| "Invalid timestamp")?;
            let marker = match expected[2] {
                "0" => false, "1" => true, _ => return Err("Invalid marker".into()),
            };
            let payload = unhex(expected[3]).ok_or("Invalid expected payload")?;
            actual.as_ref().is_some_and(|p| p.sequence == sequence && p.timestamp == timestamp
                && p.marker == marker && p.payload == payload.as_slice())
        };
        if !matches {
            return Err(format!("Kotlin/Rust mismatch at synthetic case {count}"));
        }
        if actual.is_some() {
            accepted += 1;
        }
    }
    if count != 3259 || accepted == 0 || accepted == count {
        return Err("Incomplete corpus".into());
    }
    println!("Rust parity: {count} cases, {accepted} accepted; all match Kotlin");
    Ok(())
}

fn main() -> io::Result<()> {
    run().map_err(|message| io::Error::new(io::ErrorKind::InvalidData, message))
}
