#![forbid(unsafe_code)]

mod assembler;

use std::io::{self, Read};

fn unhex(s: &str) -> Option<Vec<u8>> {
    if s.len() > 131072 || s.len() % 2 != 0 { return None; }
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

fn hex_append(out: &mut String, bytes: &[u8]) {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    for &byte in bytes {
        out.push(HEX[usize::from(byte >> 4)] as char);
        out.push(HEX[usize::from(byte & 15)] as char);
    }
}

fn run() -> Result<(), String> {
    let args: Vec<_> = std::env::args_os().collect();
    if args.len() != 2 { return Err("Expected synthetic corpus path".into()); }
    let limit = 32 * 1024 * 1024;
    let mut corpus = String::new();
    std::fs::File::open(&args[1]).map_err(|_| "Cannot open corpus")?
        .take(limit + 1).read_to_string(&mut corpus).map_err(|_| "Cannot read corpus")?;
    if corpus.len() as u64 > limit { return Err("Corpus too large".into()); }
    let mut a = assembler::Assembler::default();
    let (mut count, mut emitted, mut resets) = (0, 0, 0);
    for line in corpus.lines() {
        if line == "reset" {
            resets += 1;
            if resets > 256 { return Err("Too many streams".into()); }
            a = assembler::Assembler::default();
            continue;
        }
        count += 1;
        if resets == 0 || count > 3598 || line.len() > 4_400_000 {
            return Err("Invalid corpus bounds".into());
        }
        let fields: Vec<_> = line.splitn(5, '\t').collect();
        if fields.len() != 5 { return Err("Invalid record".into()); }
        let seq: i32 = fields[0].parse().map_err(|_| "Invalid sequence")?;
        let ts: i64 = fields[1].parse().map_err(|_| "Invalid timestamp")?;
        let marker = match fields[2] {
            "0" => false, "1" => true, _ => return Err("Invalid marker".into()),
        };
        let payload = unhex(fields[3]).ok_or("Invalid packet hex")?;
        let expected = fields[4];
        let result = a.accept(seq, ts, marker, &payload);
        let matches = if let Some(unit) = result {
            emitted += 1;
            let mut actual = format!("{},{},", unit.timestamp, u8::from(unit.discontinuity));
            for (i, nal) in unit.nals.iter().enumerate() {
                if i != 0 { actual.push(','); }
                hex_append(&mut actual, nal);
            }
            actual == expected
        } else {
            expected == "-"
        };
        if !matches { return Err(format!("HEVC Kotlin/Rust mismatch at packet {count}")); }
    }
    if count != 3598 || resets != 256 || emitted == 0 {
        return Err("Incomplete corpus".into());
    }
    println!("HEVC Rust parity: {count} packets, {emitted} access units, {resets} streams; all match Kotlin");
    Ok(())
}

fn main() -> io::Result<()> {
    run().map_err(|msg| io::Error::new(io::ErrorKind::InvalidData, msg))
}
