// Complete-frame checks at the Rust API boundary. No Java object or socket is involved.
use super::{assemble, MAX_PACKED};

fn packet(index: usize, last: bool, payload: &[u8]) -> Vec<u8> {
    let mut bytes = ((12 + payload.len()) as u32).to_be_bytes().to_vec();
    bytes.extend([128, if last { 224 } else { 96 }]);
    bytes.extend((65520_u16.wrapping_add(index as u16)).to_be_bytes());
    bytes.extend(13_u32.to_be_bytes());
    bytes.extend(7_u32.to_be_bytes());
    bytes.extend(payload);
    bytes
}

#[test]
fn packet_count_wrap_exact_output_and_no_partial_write() {
    let mut expected = 13_u32.to_be_bytes().to_vec();
    expected.extend([0, 0, 0, 1, 38, 1]);
    let mut input = Vec::new();
    for i in 0..64 {
        let flags = match i {
            0 => 147,
            63 => 83,
            _ => 19,
        };
        input.extend(packet(i, i == 63, &[98, 1, flags, i as u8]));
        expected.push(i as u8);
    }

    let size = expected.len();
    let mut out = vec![0x5a; size + 8];
    let original = out.clone();
    assert_eq!(assemble(&input, 64, &mut out[..size - 1]), None);
    assert_eq!(out, original);
    assert_eq!(assemble(&input, 64, &mut out[..size]), Some(size));
    assert_eq!(&out[..size], expected);
    assert_eq!(&out[size..], &original[size..]);
}

#[test]
fn aggregate_count_and_atomic_rejection() {
    let mut ap = vec![96, 1];
    let mut expected = 13_u32.to_be_bytes().to_vec();
    for i in 0..=255 {
        ap.extend([0, 3, 38, 1, i]);
        expected.extend([0, 0, 0, 1, 38, 1, i]);
    }
    let mut out = vec![0; expected.len() + 16];
    let n = assemble(&packet(0, true, &ap), 1, &mut out).unwrap();
    assert_eq!(&out[..n], expected);

    let previous = out.clone();
    ap.extend([0, 3, 38, 1, 0]);
    assert_eq!(assemble(&packet(0, true, &ap), 1, &mut out), None);
    assert_eq!(out, previous);
}

#[test]
fn largest_envelope_and_one_more_byte() {
    let mut input = Vec::new();
    let mut nal = vec![7; 65_520];
    nal[..2].copy_from_slice(&[38, 1]);
    for i in 0..16 {
        input.extend(packet(i, i == 15, &nal));
    }
    assert_eq!(input.len(), MAX_PACKED);
    let mut out = vec![0; MAX_PACKED];
    let n = assemble(&input, 16, &mut out).unwrap();
    assert_eq!(n, 4 + 16 * (nal.len() + 4));
    assert_eq!(&out[..4], &13_u32.to_be_bytes());
    for unit in out[4..n].chunks_exact(nal.len() + 4) {
        assert_eq!(&unit[..4], &[0, 0, 0, 1]);
        assert_eq!(&unit[4..], &nal);
    }

    // Grow the last payload and length together, keeping the envelope otherwise valid.
    input.push(1);
    let start = 15 * 65_536;
    input[start..start + 4].copy_from_slice(&65_533_u32.to_be_bytes());
    out.fill(0x5a);
    assert_eq!(assemble(&input, 16, &mut out), None);
    assert!(out.iter().all(|&b| b == 0x5a));
}
