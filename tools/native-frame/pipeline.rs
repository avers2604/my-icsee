#![deny(unsafe_op_in_unsafe_fn)]

#[path = "../native-rtp/rtp.rs"]
mod rtp;
#[path = "../native-hevc/assembler.rs"]
mod assembler;

const MAX_PACKED: usize = 1024 * 1024;
const MAX_OUTPUT: usize = 2 * 1024 * 1024 + 4;

// One complete, ordered timestamp per call. This deliberately is NOT a persistent stream API.
// Envelope: repeated BE u32 length + raw RTP. Result: BE u32 timestamp + Annex B NALs.
fn assemble(input: &[u8], count: usize, output: &mut [u8]) -> Option<usize> {
    if !(1..=64).contains(&count) || !(4..=MAX_PACKED).contains(&input.len())
        || !(4..=MAX_OUTPUT).contains(&output.len())
    {
        return None;
    }
    let mut remaining = input;
    let mut a = assembler::Assembler::default();
    let mut previous: Option<u16> = None;
    let mut timestamp: Option<u32> = None;
    let mut result = None;
    for i in 0..count {
        let size = u32::from_be_bytes(remaining.get(..4)?.try_into().ok()?) as usize;
        if !(14..=65535).contains(&size) { return None; }
        let raw = remaining.get(4..4+size)?;
        remaining = &remaining[4+size..];
        let packet = rtp::parse(raw, 96, 7)?;
        if previous.is_some_and(|x| x.wrapping_add(1) != packet.sequence)
            || timestamp.is_some_and(|x| x != packet.timestamp)
            || packet.marker != (i == count - 1)
        {
            return None;
        }
        previous = Some(packet.sequence);
        timestamp = Some(packet.timestamp);
        let unit = a.accept(i32::from(packet.sequence), i64::from(packet.timestamp), packet.marker, packet.payload);
        if i == count - 1 { result = unit; }
        else if unit.is_some() { return None; }
    }
    if !remaining.is_empty() { return None; }
    let unit = result?;
    if unit.discontinuity || Some(unit.timestamp) != timestamp.map(i64::from) { return None; }
    let bytes = 4 + unit.nals.iter().map(|n| n.len()+4).sum::<usize>();
    if bytes > MAX_OUTPUT || bytes > output.len() { return None; }
    output[..4].copy_from_slice(&(unit.timestamp as u32).to_be_bytes());
    let mut offset = 4;
    for nal in unit.nals {
        output[offset..offset+4].copy_from_slice(&[0,0,0,1]);
        offset += 4;
        output[offset..offset+nal.len()].copy_from_slice(&nal);
        offset += nal.len();
    }
    Some(offset)
}

/// # Safety
/// Caller owns initialized, valid, disjoint input and output buffers of the indicated
/// sizes, with no concurrent mutation. Both live for the duration of this call only.
#[no_mangle]
pub unsafe extern "C" fn myicsee_hevc_frame(input: *const u8, length: usize, count: i32,
                                             output: *mut u8, capacity: usize) -> i32 {
    if input.is_null() || output.is_null() || !(1..=64).contains(&count)
        || !(4..=MAX_PACKED).contains(&length) || !(4..=MAX_OUTPUT).contains(&capacity)
    {
        return 0;
    }
    // SAFETY: the C JNI bridge owns distinct initialized allocations and checks bounds.
    let input = unsafe { std::slice::from_raw_parts(input, length) };
    let output = unsafe { std::slice::from_raw_parts_mut(output, capacity) };
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        assemble(input, count as usize, output)
    })) {
        Ok(Some(written)) => written as i32,
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn packet(seq: u16, marker: bool, nal: &[u8]) -> Vec<u8> {
        let mut raw = vec![128, 96 | if marker {128} else {0}];
        raw.extend(seq.to_be_bytes());
        raw.extend(u32::MAX.to_be_bytes());
        raw.extend(7_u32.to_be_bytes());
        raw.extend(nal);
        let mut packed = (raw.len() as u32).to_be_bytes().to_vec();
        packed.extend(raw);
        packed
    }

    #[test]
    fn exact_wrap_and_owned_annex_b() {
        let mut packed = packet(65535,false,&[98,1,147,8]);
        packed.extend(packet(0,true,&[98,1,83,9]));
        let mut out = [0;64];
        let size = assemble(&packed,2,&mut out).unwrap();
        assert_eq!(&out[..size], &[255,255,255,255,0,0,0,1,38,1,8,9]);
        packed.fill(0);
        assert_eq!(&out[..size], &[255,255,255,255,0,0,0,1,38,1,8,9]);
    }

    #[test]
    fn reject_invalid_envelopes_or_output_capacity() {
        let valid = packet(1,true,&[38,1,7]);
        let mut out = [0;64];
        assert_eq!(assemble(&valid,0,&mut out),None);
        assert_eq!(assemble(&valid,65,&mut out),None);
        assert_eq!(assemble(&valid[..valid.len()-1],1,&mut out),None);
        assert_eq!(assemble(&valid,1,&mut [0;4]),None);
        let mut extra = valid.clone();
        extra.push(0);
        assert_eq!(assemble(&extra,1,&mut out),None);
        let mut gap = packet(1,false,&[98,1,147,8]);
        gap.extend(packet(3,true,&[98,1,83,9]));
        assert_eq!(assemble(&gap,2,&mut out),None);
        assert_eq!(assemble(&packet(1,false,&[38,1,7]),1,&mut out),None);
    }
}

#[cfg(test)]
mod stream_limits;
