#![forbid(unsafe_code)]

mod demux;
use std::io::{self, Read};

fn unhex(s: &str) -> Option<Vec<u8>> {
    if s.len() > 2 * demux::MAX_UNIT || s.len() % 2 != 0 { return None; }
    fn digit(b: u8) -> Option<u8> {
        match b {
            b'0'..=b'9' => Some(b-b'0'),
            b'a'..=b'f' => Some(b-b'a'+10),
            _ => None,
        }
    }
    s.as_bytes().chunks_exact(2)
        .map(|pair| Some((digit(pair[0])? << 4) | digit(pair[1])?)).collect()
}

fn hex_append(out: &mut String, data: &[u8]) {
    const HEX: &[u8;16] = b"0123456789abcdef";
    for &byte in data {
        out.push(HEX[usize::from(byte>>4)] as char);
        out.push(HEX[usize::from(byte&15)] as char);
    }
}

fn serialize(units: &[demux::Unit]) -> String {
    use demux::Unit::*;
    let mut result = String::new();
    for (i, unit) in units.iter().enumerate() {
        if i != 0 { result.push(';'); }
        match unit {
            Video(c,t,b) => {
                result.push_str(&format!("v,{},{},{},{},{},",c.codec,c.fps,c.width,c.height,t.map(i64::from).unwrap_or(-1)));
                hex_append(&mut result,b);
            }
            Alaw(b) => { result.push_str("a,"); hex_append(&mut result,b); }
            Metadata(k,b) => { result.push_str(&format!("m,{k},")); hex_append(&mut result,b); }
            UnsupportedAudio => result.push('u'),
        }
    }
    result
}

fn run() -> Result<(), String> {
    let args: Vec<_> = std::env::args_os().collect();
    if args.len()!=2 { return Err("Expected synthetic corpus path".into()); }
    let limit = 32 * 1024 * 1024;
    let mut corpus = String::new();
    std::fs::File::open(&args[1]).map_err(|_| "Cannot open corpus")?
        .take(limit+1).read_to_string(&mut corpus).map_err(|_| "Cannot read corpus")?;
    if corpus.len() as u64 > limit { return Err("Oversized corpus".into()); }
    let mut d = demux::Demux::new(false);
    let (mut streams, mut chunks, mut emitted, mut rejected) = (0,0,0,0);
    let mut active = false;
    for line in corpus.lines() {
        if line.len() > 9_000_000 { return Err("Oversized record".into()); }
        let f: Vec<_> = line.splitn(6,'\t').collect();
        match f.as_slice() {
            ["reset", leading] if !active => {
                let leading = match *leading { "0"=>false,"1"=>true,_=>return Err("Invalid mode".into()) };
                streams += 1;
                if streams>215 { return Err("Too many streams".into()); }
                d = demux::Demux::new(leading);
                active = true;
            }
            ["feed", input, status, prefix, buffered, expected] if active => {
                chunks += 1;
                if chunks>10000 { return Err("Too many chunks".into()); }
                let bytes = unhex(input).ok_or("Invalid packet hex")?;
                let mut out = Vec::new();
                let ok = d.feed(&bytes,&mut out);
                emitted += out.len();
                let same = if ok {
                    *status=="ok" && prefix.parse::<usize>().ok()==Some(d.prefix())
                        && buffered.parse::<usize>().ok()==Some(d.buffered())
                } else {
                    active=false; rejected+=1;
                    *status=="error" && *prefix=="-" && *buffered=="-"
                };
                if !same || serialize(&out)!=*expected {
                    return Err(format!("XM Kotlin/Rust mismatch at chunk {chunks}"));
                }
            }
            ["finish", status] if active => {
                let ok = d.finish();
                if !ok { rejected+=1; }
                if *status != if ok { "ok" } else { "error" } {
                    return Err(format!("XM finish mismatch at stream {streams}"));
                }
                active=false;
            }
            _ => return Err("Invalid corpus sequence".into()),
        }
    }
    if active || streams!=215 || chunks<=1000 || emitted==0 || rejected==0 {
        return Err("Incomplete corpus".into());
    }
    println!("XM Rust parity: {streams} streams, {chunks} chunks, {emitted} units, {rejected} rejected; all match Kotlin");
    Ok(())
}

fn main() -> io::Result<()> {
    run().map_err(|msg| io::Error::new(io::ErrorKind::InvalidData,msg))
}
