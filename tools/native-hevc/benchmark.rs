#![forbid(unsafe_code)]

mod assembler;

use std::hint::black_box;
use std::time::Instant;

const FRAMES: usize = 128;
const WARMUP: usize = 8;
const SAMPLES: usize = 21;

struct Workload {
    name: &'static str,
    packets: Vec<Vec<u8>>,
    nals: Vec<(usize, u8)>,
}

fn nal(size: usize, first: u8) -> Vec<u8> {
    let mut data = vec![7; size];
    data[0] = first;
    data[1] = 1;
    data
}

fn workloads() -> Vec<Workload> {
    let mut ap = vec![96, 1, 2, 128];
    ap.extend(nal(640, 38));
    ap.extend([2, 128]);
    ap.extend(nal(640, 40));
    let fragments = (0..48).map(|i| {
        let mut data = vec![7; 1400];
        data[0] = 98;
        data[1] = 1;
        data[2] = 19 | (if i == 0 { 128 } else { 0 }) | (if i == 47 { 64 } else { 0 });
        data
    }).collect();
    vec![
        Workload { name: "single", packets: vec![nal(1400, 38)], nals: vec![(1400, 38)] },
        Workload { name: "aggregate", packets: vec![ap], nals: vec![(640, 38), (640, 40)] },
        Workload { name: "fragmented", packets: fragments, nals: vec![(2 + 48 * 1397, 38)] },
    ]
}

fn expected(work: &Workload) -> u64 {
    (0..FRAMES).map(|frame| {
        frame as u64 * 3000 + 1 + work.nals.len() as u64
            + work.nals.iter().map(|&(n, h)| n as u64 + u64::from(h) + 7).sum::<u64>()
    }).sum()
}

fn assemble(work: &Workload) -> u64 {
    let mut assembler = assembler::Assembler::default();
    let mut seq: u16 = 65520;
    let mut checksum = 0_u64;
    let mut retained = None;
    for frame in 0..FRAMES {
        let ts = frame as i64 * 3000 + 1;
        for (index, payload) in work.packets.iter().enumerate() {
            let last = index + 1 == work.packets.len();
            let unit = assembler.accept(i32::from(seq), ts, last, black_box(payload.as_slice()));
            seq = seq.wrapping_add(1);
            if !last {
                assert!(unit.is_none());
            } else {
                let unit = unit.expect("Expected completed access unit");
                assert_eq!(unit.timestamp, ts);
                assert!(!unit.discontinuity);
                assert_eq!(unit.nals.len(), work.nals.len());
                checksum += unit.timestamp as u64 + unit.nals.len() as u64;
                for (nal, &(size, header)) in unit.nals.iter().zip(&work.nals) {
                    assert_eq!((nal.len(), nal[0], nal[nal.len() - 1]), (size, header, 7));
                    checksum += nal.len() as u64 + u64::from(nal[0]) + u64::from(nal[nal.len() - 1]);
                }
                retained = Some(unit);
                black_box(&retained);
            }
        }
    }
    black_box(retained);
    checksum
}

fn main() {
    for work in workloads() {
        let checksum = expected(&work);
        for _ in 0..WARMUP {
            assert_eq!(assemble(&work), checksum);
        }
        let mut times = Vec::with_capacity(SAMPLES);
        for _ in 0..SAMPLES {
            let start = Instant::now();
            let actual = assemble(&work);
            let elapsed = start.elapsed().as_nanos();
            assert_eq!(actual, checksum);
            assert!(elapsed > 0);
            times.push(elapsed.to_string());
        }
        let bytes: usize = work.nals.iter().map(|&(size, _)| size).sum();
        println!("rust\t{}\t{FRAMES}\t{}\t{bytes}\t{checksum}\t{}", work.name, FRAMES * work.packets.len(), times.join(","));
    }
}
