#![deny(unsafe_op_in_unsafe_fn)]

#[path = "../native-rtp/rtp.rs"]
mod rtp;

const LIMIT: usize = 1024 * 1024;
const MAX_COUNT: usize = 64;
const RECORD: usize = 16;

// Input: repeated big-endian u32 length + packet. Output: fixed 16-byte records.
// Offsets are relative to the original packet, not to the packed array.
// An invalid packet is a zero record; a malformed batch fails as a whole.
fn parse_batch(input: &[u8], count: usize, pt: i32, ssrc: i64, output: &mut [u8]) -> bool {
    if !(1..=MAX_COUNT).contains(&count) || input.len() > LIMIT || output.len() != count * RECORD {
        return false;
    }
    output.fill(0);
    let mut remaining = input;
    for record in output.chunks_exact_mut(RECORD) {
        let Some(header) = remaining.get(..4) else { return false };
        let len = u32::from_be_bytes([header[0], header[1], header[2], header[3]]) as usize;
        if len > 65536 {
            return false;
        }
        let Some(raw) = remaining.get(4..4 + len) else { return false };
        remaining = &remaining[4 + len..];
        if let Some(packet) = rtp::parse(raw, pt, ssrc) {
            let padding = if raw[0] & 32 != 0 { usize::from(raw[raw.len() - 1]) } else { 0 };
            // The parser already validated the slice and padding.
            let offset = raw.len() - padding - packet.payload.len();
            record[0] = 1;
            record[1] = u8::from(packet.marker);
            record[2..4].copy_from_slice(&packet.sequence.to_be_bytes());
            record[4..8].copy_from_slice(&packet.timestamp.to_be_bytes());
            record[8..12].copy_from_slice(&(offset as u32).to_be_bytes());
            record[12..16].copy_from_slice(&(packet.payload.len() as u32).to_be_bytes());
        }
    }
    remaining.is_empty()
}

/// # Safety
/// Caller must supply initialized, readable input and writable output buffers of the
/// indicated lengths. Buffers must not overlap and must live until return; no concurrent
/// mutation. The C JNI shim owns both allocations and fulfills this contract.
/// No references or pointers escape this call.
#[no_mangle]
pub unsafe extern "C" fn myicsee_rtp_batch(
    input: *const u8, length: usize, count: i32, pt: i32, ssrc: i64,
    output: *mut u8, output_length: usize,
) -> i32 {
    if input.is_null() || output.is_null() || !(1..=MAX_COUNT as i32).contains(&count)
        || !(4..=LIMIT).contains(&length) || output_length != count as usize * RECORD
    {
        return 0;
    }
    // SAFETY: the C caller owns valid, disjoint allocations for exactly these lengths.
    let input = unsafe { std::slice::from_raw_parts(input, length) };
    let output = unsafe { std::slice::from_raw_parts_mut(output, output_length) };
    // Never let an unwinding Rust panic cross the FFI boundary.
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        parse_batch(input, count as usize, pt, ssrc, output)
    })) {
        Ok(true) => 1,
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn exact_record_and_rejected_packet() {
        let raw = [128, 224, 255, 255, 0, 0, 0, 2, 0, 0, 0, 7, 38, 1, 5];
        let mut packed = vec![0, 0, 0, 15];
        packed.extend_from_slice(&raw);
        packed.extend_from_slice(&[0, 0, 0, 0]);
        let mut result = [255; 32];
        assert!(parse_batch(&packed, 2, 96, 7, &mut result));
        assert_eq!(&result[..16], &[1, 1, 255, 255, 0, 0, 0, 2, 0, 0, 0, 12, 0, 0, 0, 3]);
        assert_eq!(&result[16..], &[0; 16]);
    }
    #[test]
    fn invalid_envelopes_fail() {
        let mut record = [0; 16];
        for bad in [&[][..], &[0,0,0,1][..], &[0,0,0,0,1][..], &[255;4][..]] {
            assert!(!parse_batch(bad, 1, 96, 7, &mut record));
        }
        assert!(!parse_batch(&[0;4], 2, 96, 7, &mut record));
        assert!(!parse_batch(&[0;4], 65, 96, 7, &mut record));
        assert!(!parse_batch(&vec![0; LIMIT+1], 1, 96, 7, &mut record));
    }
}
