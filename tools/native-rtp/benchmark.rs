#![forbid(unsafe_code)]

mod rtp;

use std::borrow::Cow;
use std::hint::black_box;
use std::time::Instant;

const PACKETS: usize = 64;
const ROUNDS: usize = 32;
const WARMUP: usize = 5;
const SAMPLES: usize = 21;

fn fixtures(size: usize) -> Vec<Vec<u8>> {
    (0..PACKETS).map(|i| {
        let mut raw = vec![0; 12 + size];
        raw[0] = 128;
        raw[1] = (if i % 8 == 0 { 97 } else { 96 }) | (if i % 2 == 0 { 128 } else { 0 });
        raw[2..4].copy_from_slice(&(i as u16).to_be_bytes());
        raw[4..8].copy_from_slice(&(i as u32 * 9000 + 123).to_be_bytes());
        raw[8..12].copy_from_slice(&7_u32.to_be_bytes());
        for j in 0..size {
            raw[12 + j] = ((i * 17 + j * 31) & 255) as u8;
        }
        raw
    }).collect()
}

fn batch<const COPY: bool>(packets: &[Vec<u8>]) -> (usize, u64) {
    let mut slots: Vec<Option<(u16, u32, bool, Cow<'_, [u8]>)>> =
        (0..PACKETS).map(|_| None).collect();
    let mut accepted = 0;
    let mut checksum = 0_u64;
    for _ in 0..ROUNDS {
        for (index, raw) in packets.iter().enumerate() {
            slots[index] = rtp::parse(black_box(raw.as_slice()), 96, 7).map(|p| {
                accepted += 1;
                let data = if COPY { Cow::Owned(p.payload.to_vec()) } else { Cow::Borrowed(p.payload) };
                checksum += u64::from(p.sequence) + u64::from(p.timestamp) + u64::from(p.marker)
                    + data.len() as u64 + u64::from(data[0]) + u64::from(data[data.len() - 1]);
                (p.sequence, p.timestamp, p.marker, data)
            });
        }
        black_box(&slots);
    }
    (accepted, checksum)
}

fn measure<const COPY: bool>(packets: &[Vec<u8>], size: usize, mode: &str) {
    let expected = batch::<COPY>(packets);
    assert_eq!(expected.0, 56 * ROUNDS);
    for _ in 0..WARMUP {
        assert_eq!(batch::<COPY>(packets), expected);
    }
    let mut samples = Vec::with_capacity(SAMPLES);
    for _ in 0..SAMPLES {
        let start = Instant::now();
        let actual = batch::<COPY>(packets);
        let nanos = start.elapsed().as_nanos();
        assert_eq!(actual, expected);
        assert!(nanos > 0);
        samples.push(nanos.to_string());
    }
    println!("{mode}\t{size}\t{}\t{}\t{}\t{}", PACKETS * ROUNDS, expected.0, expected.1, samples.join(","));
}

fn main() {
    for size in [320, 1400, 16384] {
        let packets = fixtures(size);
        measure::<true>(&packets, size, "rust-copy");
        measure::<false>(&packets, size, "rust-borrow");
    }
}
