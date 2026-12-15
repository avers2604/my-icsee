#![forbid(unsafe_code)]

// Pure scalar G.711 candidate; no Android AudioTrack, microphone, RTP state or JNI.
pub fn encode_alaw(sample: i16) -> u8 {
    let mut pcm = i32::from(sample) >> 3;
    let mask = if pcm >= 0 { 0xd5 } else { pcm = -pcm-1; 0x55 };
    let mut segment = 0;
    let mut end = 31;
    while pcm > end && segment < 7 {
        segment += 1;
        end = (end << 1) | 1;
    }
    let quantization = (pcm >> if segment < 2 { 1 } else { segment }) & 15;
    (((segment << 4) | quantization) as u8) ^ mask
}

pub fn decode_alaw(value: u8) -> i16 {
    let a = value ^ 0x55;
    let segment = (a >> 4) & 7;
    let mut magnitude = i32::from(a & 15) << 4;
    magnitude += if segment == 0 { 8 } else { 264 };
    if segment > 1 { magnitude <<= segment - 1; }
    (if a & 128 != 0 { magnitude } else { -magnitude }) as i16
}

pub fn decode_mulaw(value: u8) -> i16 {
    let u = value ^ 255;
    let magnitude = (((i32::from(u & 15) << 3) + 132) << ((u >> 4) & 7)) - 132;
    (if u & 128 != 0 { -magnitude } else { magnitude }) as i16
}

pub fn encode_talk_block(samples: &[i16]) -> Option<Vec<u8>> {
    if samples.len() != 320 { return None; }
    Some(samples.iter().copied().map(encode_alaw).collect())
}

pub fn decode_archive_block(bytes: &[u8]) -> Option<Vec<i16>> {
    if !(1..=4096).contains(&bytes.len()) { return None; }
    Some(bytes.iter().copied().map(decode_alaw).collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn known_endpoints_and_signs() {
        assert_eq!(encode_alaw(0),0xd5);
        assert_eq!(encode_alaw(-1),0x55);
        assert_eq!(encode_alaw(i16::MAX),0xaa);
        assert_eq!(encode_alaw(i16::MIN),0x2a);
        assert_eq!(decode_alaw(0xd5),8);
        assert_eq!(decode_alaw(0x55),-8);
        assert_eq!(decode_mulaw(0xff),0);
        assert_eq!(decode_mulaw(0x7f),0);
        assert_eq!(decode_mulaw(0x80),32124);
        assert_eq!(decode_mulaw(0x00),-32124);
    }

    #[test]
    fn bounded_blocks() {
        for size in [0,319,321,4096] { assert!(encode_talk_block(&vec![0;size]).is_none()); }
        let input: Vec<i16> = (0..320).map(|i| (i*193-32000) as i16).collect();
        let encoded = encode_talk_block(&input).unwrap();
        assert_eq!(encoded, input.iter().copied().map(encode_alaw).collect::<Vec<_>>());
        assert!(decode_archive_block(&[]).is_none());
        assert!(decode_archive_block(&vec![0;4097]).is_none());
        assert_eq!(decode_archive_block(&vec![0xd5;4096]).unwrap(),vec![8;4096]);
    }
}
