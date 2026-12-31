//! CPU-only host experiment. The C adapter validates sizes and owns all data.
//! The exported functions borrow its distinct aligned buffers only for the call.
//! No callbacks, allocations, locks or blocking calls inside the Rust kernels.
use std::mem::MaybeUninit;
use std::slice;

const EDGE: usize = 320;

/// # Safety
/// Read-only input contains w*h ARGB pixels; output is an exclusive, writable
/// 320*320 RGB canvas prefilled with 0x7f. Both axes are in 1..=320.
#[no_mangle]
pub unsafe extern "C" fn pack_rgb(input: *const i32, output: *mut u8, w: usize, h: usize) {
    let source = unsafe { slice::from_raw_parts(input, w * h) };
    let canvas = unsafe { slice::from_raw_parts_mut(output, EDGE * EDGE * 3) };
    let left = (EDGE - w) / 2;
    let top = (EDGE - h) / 2;
    for (y, row) in source.chunks_exact(w).enumerate() {
        let start = ((y + top) * EDGE + left) * 3;
        let dest = &mut canvas[start..start + w * 3];
        for (&pixel, triple) in row.iter().zip(dest.chunks_exact_mut(3)) {
            let [_, r, g, b] = pixel.to_be_bytes();
            triple.copy_from_slice(&[r, g, b]);
        }
    }
}

/// # Safety
/// Input has 320 PCM16 samples. Output has space for 320 A-law bytes.
#[no_mangle]
pub unsafe extern "C" fn encode_alaw(input: *const i16, output: *mut u8) {
    let samples = unsafe { slice::from_raw_parts(input, 320) };
    let bytes = unsafe { slice::from_raw_parts_mut(output.cast::<MaybeUninit<u8>>(), 320) };
    for (&sample, out) in samples.iter().zip(bytes) {
        let magnitude = if sample < 0 { !sample } else { sample } as u16;
        let segment = (15 - (magnitude | 1).leading_zeros()).saturating_sub(7);
        let fraction = (magnitude >> (3 + segment.max(1))) & 15;
        let mask = if sample < 0 { 0x55 } else { 0xd5 };
        out.write((((segment as u8) << 4) | fraction as u8) ^ mask);
    }
}

/// # Safety
/// Input has 320 A-law bytes. Output has space for 320 PCM16 samples.
#[no_mangle]
pub unsafe extern "C" fn decode_alaw(input: *const u8, output: *mut i16) {
    let bytes = unsafe { slice::from_raw_parts(input, 320) };
    let samples = unsafe { slice::from_raw_parts_mut(output.cast::<MaybeUninit<i16>>(), 320) };
    for (&byte, sample) in bytes.iter().zip(samples) {
        let code = byte ^ 0x55;
        let segment = (code >> 4) & 7;
        let fraction = ((code & 15) as i16) << 4;
        let magnitude = if segment == 0 { fraction + 8 } else { (fraction + 264) << (segment - 1) };
        sample.write(if code & 0x80 == 0 { -magnitude } else { magnitude });
    }
}

/// # Safety
/// Input is a readable Annex B buffer of n bytes. Stop at the first VCL unit.
#[no_mangle]
pub unsafe extern "C" fn random_access(input: *const u8, n: usize, hevc: i32) -> i32 {
    let bytes = unsafe { slice::from_raw_parts(input, n) };
    for span in bytes.windows(4) {
        if span[..3] != [0, 0, 1] { continue; }
        if hevc != 0 {
            let kind = (span[3] >> 1) & 63;
            if kind <= 31 { return (16..=21).contains(&kind) as i32; }
        } else {
            let kind = span[3] & 31;
            if (1..=5).contains(&kind) { return (kind == 5) as i32; }
        }
    }
    0
}

/// # Safety
/// Readable video and audio arrays contain strictly increasing timestamps.
/// Output has room for v+a indices. Video comes first on ties.
#[no_mangle]
pub unsafe extern "C" fn merge_units(
    video: *const i64, v: usize, audio: *const i64, a: usize, output: *mut i32,
) -> usize {
    if v < 2 { return 0; }
    let frames = unsafe { slice::from_raw_parts(video, v) };
    let sound = unsafe { slice::from_raw_parts(audio, a) };
    let order = unsafe { slice::from_raw_parts_mut(output.cast::<MaybeUninit<i32>>(), v + a) };
    let mut pos = 0;
    let mut j = 0;
    for (i, &time) in frames.iter().enumerate() {
        while j < a && sound[j] < time {
            if sound[j] >= frames[0] {
                order[pos].write(!(j as i32));
                pos += 1;
            }
            j += 1;
        }
        order[pos].write(i as i32);
        pos += 1;
    }
    if j < a && sound[j] == frames[v - 1] {
        order[pos].write(!(j as i32));
        pos += 1;
    }
    pos
}
