#![forbid(unsafe_code)]

mod demux;

use std::hint::black_box;
use std::time::Instant;

const FRAMES: usize = 64;
const SIZE: usize = 65536;
const WARMUP: usize = 8;
const SAMPLES: usize = 21;
const DATE: u32 = (28 << 26) | (2 << 22) | (29 << 17);

fn fixtures(chunk: usize) -> Vec<Vec<u8>> {
    let mut raw = Vec::with_capacity(FRAMES * SIZE + 16 + (FRAMES - 1) * 8);
    for i in 0..FRAMES {
        if i == 0 {
            raw.extend([0,0,1,0xfc,3,25,80,45]);
            raw.extend(DATE.to_le_bytes());
        } else {
            raw.extend([0,0,1,0xfd]);
        }
        raw.extend((SIZE as u32).to_le_bytes());
        raw.extend((0..SIZE).map(|j| ((i * 17 + j * 31) & 255) as u8));
    }
    raw.chunks(chunk).map(|b| b.to_vec()).collect()
}

fn expected() -> u64 {
    u64::from(DATE) + (0..FRAMES).map(|i| {
        (SIZE + 640 + 360 + 25 + 3 + (i*17 & 255) + ((i*17+(SIZE-1)*31)&255)) as u64
    }).sum::<u64>()
}

fn run(chunks: &[Vec<u8>]) -> u64 {
    let mut d = demux::Demux::new(false);
    let mut out = Vec::new();
    let mut retained = None;
    let mut count = 0;
    let mut checksum = 0;
    for chunk in chunks {
        assert!(d.feed(black_box(chunk.as_slice()), &mut out));
        for unit in out.drain(..) {
            let demux::Unit::Video(config, time, ref bytes) = unit else { panic!("Expected video") };
            assert_eq!((config.codec, config.fps, config.width, config.height), (3,25,640,360));
            assert_eq!(time, if count == 0 { Some(DATE) } else { None });
            assert_eq!(bytes.len(), SIZE);
            assert_eq!(usize::from(bytes[0]), count*17 & 255);
            assert_eq!(usize::from(bytes[SIZE-1]), (count*17+(SIZE-1)*31)&255);
            checksum += bytes.len() as u64 + u64::from(config.width) + u64::from(config.height)
                + u64::from(config.fps) + u64::from(config.codec) + u64::from(bytes[0])
                + u64::from(bytes[SIZE-1]) + u64::from(time.unwrap_or(0));
            count += 1;
            retained = Some(unit);
            black_box(&retained);
        }
    }
    assert!(d.finish());
    assert_eq!(d.buffered(), 0);
    assert_eq!(count, FRAMES);
    black_box(retained);
    checksum
}

fn main() {
    for chunk in [1024, 16384, 65536] {
        let chunks = fixtures(chunk);
        let checksum = expected();
        for _ in 0..WARMUP { assert_eq!(run(&chunks), checksum); }
        let mut times = Vec::with_capacity(SAMPLES);
        for _ in 0..SAMPLES {
            let start = Instant::now();
            let actual = run(&chunks);
            let elapsed = start.elapsed().as_nanos();
            assert_eq!(actual, checksum);
            assert!(elapsed > 0);
            times.push(elapsed.to_string());
        }
        println!("rust\t{chunk}\t{FRAMES}\t{}\t{}\t{checksum}\t{}", chunks.len(), FRAMES*SIZE, times.join(","));
    }
}
