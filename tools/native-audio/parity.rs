#![forbid(unsafe_code)]

mod g711;

use std::io::{self, Read};

fn run() -> Result<(), String> {
    let args: Vec<_> = std::env::args_os().collect();
    if args.len() != 2 { return Err("Expected reference file".into()); }
    let mut reference = Vec::new();
    std::fs::File::open(&args[1]).map_err(|_| "Cannot open reference")?
        .take(66561).read_to_end(&mut reference).map_err(|_| "Cannot read reference")?;
    if reference.len() != 66560 { return Err("Invalid reference size".into()); }
    for (i,sample) in (i16::MIN..=i16::MAX).enumerate() {
        if g711::encode_alaw(sample) != reference[i] {
            return Err(format!("A-law encode mismatch at sample index {i}"));
        }
    }
    for value in 0..=255_u8 {
        let i = usize::from(value)*2;
        for (start,actual) in [(65536,g711::decode_alaw(value)),(66048,g711::decode_mulaw(value))] {
            if actual.to_be_bytes() != reference[start+i..start+i+2] {
                return Err(format!("G711 decode mismatch at code {value}"));
            }
        }
    }
    // Exercise bounded block adapters against the exhaustive table too.
    let samples: Vec<i16> = (0..320).map(|i| (i*193-32000) as i16).collect();
    let block = g711::encode_talk_block(&samples).ok_or("Missing talk block")?;
    for (sample,code) in samples.iter().zip(block) {
        if code != reference[(i32::from(*sample)+32768) as usize] {
            return Err("Talk block mismatch".into());
        }
    }
    let encoded: Vec<u8> = (0..4096).map(|i| (i&255) as u8).collect();
    let pcm = g711::decode_archive_block(&encoded).ok_or("Missing archive block")?;
    for (code,sample) in encoded.iter().zip(pcm) {
        let i=65536+usize::from(*code)*2;
        if sample.to_be_bytes()!=reference[i..i+2] { return Err("Archive block mismatch".into()); }
    }
    println!("G711 Rust parity: 66048 scalar values and bounded block adapters match Kotlin");
    Ok(())
}

fn main() -> io::Result<()> {
    run().map_err(|message| io::Error::new(io::ErrorKind::InvalidData,message))
}
