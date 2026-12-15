#![forbid(unsafe_code)]

// Host-only candidate. Borrowed payload; no socket, JNI, codec, or production use.
#[derive(Debug, PartialEq, Eq)]
pub struct Packet<'a> {
    pub sequence: u16,
    pub timestamp: u32,
    pub marker: bool,
    pub payload: &'a [u8],
}

pub fn parse(raw: &[u8], pt: i32, ssrc: i64) -> Option<Packet<'_>> {
    if !(14..=65535).contains(&raw.len())
        || !(0..=127).contains(&pt)
        || !(0..=0xffff_ffff).contains(&ssrc)
    {
        return None;
    }
    let source = u32::from_be_bytes(raw.get(8..12)?.try_into().ok()?);
    if raw[0] >> 6 != 2 || raw[1] & 127 != pt as u8 || source != ssrc as u32 {
        return None;
    }
    let mut start = 12 + 4 * usize::from(raw[0] & 15);
    if start > raw.len() {
        return None;
    }
    if raw[0] & 16 != 0 {
        let header = raw.get(start..start.checked_add(4)?)?;
        let words = u16::from_be_bytes([header[2], header[3]]);
        start = start.checked_add(4 + 4 * usize::from(words))?;
    }
    let pad = if raw[0] & 32 != 0 {
        let count = usize::from(*raw.last()?);
        if count == 0 {
            return None;
        }
        count
    } else {
        0
    };
    let end = raw.len().checked_sub(pad)?;
    let payload = raw.get(start..end)?;
    if payload.len() < 2 {
        return None;
    }
    Some(Packet {
        sequence: u16::from_be_bytes([raw[2], raw[3]]),
        timestamp: u32::from_be_bytes(raw.get(4..8)?.try_into().ok()?),
        marker: raw[1] & 128 != 0,
        payload,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    static RAW: [u8; 15] = [128, 224, 255, 255, 0, 0, 0, 2, 0, 0, 0, 7, 38, 1, 5];

    #[test]
    fn exact_metadata_and_borrowed_payload() {
        let result = parse(&RAW, 96, 7).unwrap();
        assert_eq!(result.sequence, 65535);
        assert_eq!(result.timestamp, 2);
        assert!(result.marker);
        assert_eq!(result.payload, &RAW[12..]);
        assert_eq!(result.payload.as_ptr(), RAW[12..].as_ptr());
    }

    #[test]
    fn reject_invalid_identifiers_and_lengths() {
        assert!(parse(&RAW, 128, 7).is_none());
        assert!(parse(&RAW, 96, -1).is_none());
        assert!(parse(&RAW, 96, 0x1_0000_0000).is_none());
        assert!(parse(&RAW, 96, 8).is_none());
        for len in 0..14 {
            assert!(parse(&RAW[..len], 96, 7).is_none());
        }
        assert!(parse(&vec![0; 65536], 96, 7).is_none());
    }

    #[test]
    fn extension_and_padding() {
        let mut raw = vec![0; 12 + 4 + 4 + 4 + 3 + 2];
        raw[..12].copy_from_slice(&RAW[..12]);
        raw[0] = 128 | 1 | 16 | 32;
        raw[18..20].copy_from_slice(&[0, 1]);
        raw[24..27].copy_from_slice(&[38, 1, 5]);
        raw[28] = 2;
        assert_eq!(parse(&raw, 96, 7).unwrap().payload, &[38, 1, 5]);
        raw[28] = 0;
        assert!(parse(&raw, 96, 7).is_none());
        raw[28] = 2;
        raw[18..20].copy_from_slice(&[255, 255]);
        assert!(parse(&raw, 96, 7).is_none());
    }
}
