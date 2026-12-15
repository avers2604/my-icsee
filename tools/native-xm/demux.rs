#![forbid(unsafe_code)]

// Host-only candidate. A stream is terminal after a feed error.
pub const MAX_UNIT: usize = 2 * 1024 * 1024;
const MAX_PENDING: usize = MAX_UNIT + 65536;
const MAX_PREFIX: usize = 4 * 1024 * 1024;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Config {
    pub codec: u8,
    pub fps: u8,
    pub width: u16,
    pub height: u16,
}

#[derive(Debug, PartialEq, Eq)]
pub enum Unit {
    Video(Config, Option<u32>, Vec<u8>),
    Alaw(Vec<u8>),
    Metadata(u8, Vec<u8>),
    UnsupportedAudio,
}

pub struct Demux {
    synced: bool,
    prefix: usize,
    pending: Vec<u8>,
    config: Option<Config>,
    failed: bool,
}

fn le32(b: &[u8]) -> u32 {
    u32::from_le_bytes([b[0], b[1], b[2], b[3]])
}

// Packed calendar timestamp. Validate real dates as Kotlin LocalDateTime does.
fn valid_time(t: u32) -> bool {
    let year = 2000 + (t >> 26);
    let month = (t >> 22) & 15;
    let day = (t >> 17) & 31;
    let leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0);
    let days = match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => if leap { 29 } else { 28 },
        _ => return false,
    };
    (1..=days).contains(&day) && ((t >> 12) & 31) < 24
        && ((t >> 6) & 63) < 60 && (t & 63) < 60
}

fn configuration(h: &[u8]) -> Option<Config> {
    let codec = h[4] & 15;
    let fps = h[5] & 31;
    let width = (u16::from(h[6]) | (u16::from(h[4] & 0x30) << 4)) * 8;
    let height = (u16::from(h[7]) | (u16::from(h[4] & 0xc0) << 2)) * 8;
    if !(2..=3).contains(&codec) || fps == 0 || width == 0 || height == 0 { return None; }
    Some(Config { codec, fps, width, height })
}

fn key_header(h: &[u8]) -> bool {
    h.len() >= 16 && h[..4] == [0,0,1,0xfc] && configuration(h).is_some()
        && valid_time(le32(&h[8..12])) && (1..=MAX_UNIT as u32).contains(&le32(&h[12..16]))
}

impl Demux {
    pub fn new(leading: bool) -> Self {
        Self { synced: !leading, prefix: 0, pending: Vec::new(), config: None, failed: false }
    }

    pub fn prefix(&self) -> usize { self.prefix }
    pub fn buffered(&self) -> usize { self.pending.len() }
    pub fn finish(&self) -> bool { !self.failed && self.synced && self.pending.is_empty() }

    pub fn feed(&mut self, bytes: &[u8], out: &mut Vec<Unit>) -> bool {
        if self.failed { return false; }
        if self.feed_inner(bytes, out).is_none() {
            self.failed = true;
            return false;
        }
        true
    }

    fn feed_inner(&mut self, bytes: &[u8], out: &mut Vec<Unit>) -> Option<()> {
        if bytes.len() > MAX_UNIT || bytes.len() > MAX_PENDING.checked_sub(self.pending.len())? {
            return None;
        }
        self.pending.extend_from_slice(bytes);
        if !self.synced {
            let start = self.pending.windows(16).position(key_header);
            let skip = start.unwrap_or_else(|| self.pending.len().saturating_sub(15));
            self.prefix = self.prefix.checked_add(skip)?;
            if self.prefix > MAX_PREFIX { return None; }
            self.pending.drain(..skip);
            if start.is_none() { return Some(()); }
            self.synced = true;
        }

        let mut offset = 0;
        while self.pending.len() - offset >= 8 {
            if self.pending[offset..offset+4] == [0,0,0,1] { offset += 1; }
            let tail = &self.pending[offset..];
            if tail.len() < 8 { break; }
            if tail[..3] != [0,0,1] { return None; }
            let marker = tail[3];
            let header = match marker {
                0xfc => 16,
                0xfd | 0xfa | 0xf9 => 8,
                _ => return None,
            };
            if tail.len() < header { break; }
            let length = match marker {
                0xfa | 0xf9 => u32::from(u16::from_le_bytes([tail[6], tail[7]])),
                0xfc => le32(&tail[12..16]),
                _ => le32(&tail[4..8]),
            } as usize;
            if !(1..=MAX_UNIT).contains(&length) { return None; }
            if tail.len() < header + length { break; }
            let payload = &tail[header..header+length];
            let unit = match marker {
                0xfc => {
                    let config = configuration(tail)?;
                    let time = le32(&tail[8..12]);
                    if !valid_time(time) { return None; }
                    self.config = Some(config);
                    Unit::Video(config, Some(time), payload.to_vec())
                }
                0xfd => Unit::Video(self.config?, None, payload.to_vec()),
                0xfa if tail[4] == 14 && tail[5] == 2 => Unit::Alaw(payload.to_vec()),
                0xfa => Unit::UnsupportedAudio,
                _ => Unit::Metadata(tail[4], payload.to_vec()),
            };
            out.push(unit);
            offset += header + length;
        }
        self.pending.drain(..offset);
        Some(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn key(data: &[u8], time: u32) -> Vec<u8> {
        let mut packet = vec![0,0,1,0xfc,3,25,80,45];
        packet.extend(time.to_le_bytes());
        packet.extend((data.len() as u32).to_le_bytes());
        packet.extend(data);
        packet
    }
    fn date(year: u32, month: u32, day: u32) -> u32 {
        ((year-2000)<<26) | (month<<22) | (day<<17)
    }
    #[test]
    fn fragmented_key_and_delta() {
        let t = date(2028,2,29);
        let mut p = key(&[7,8], t);
        p.extend([0,0,1,0xfd,1,0,0,0,9]);
        let mut d = Demux::new(false);
        let mut out = Vec::new();
        for byte in p { assert!(d.feed(&[byte], &mut out)); }
        let cfg = Config { codec:3, fps:25, width:640, height:360 };
        assert_eq!(out, vec![Unit::Video(cfg, Some(t), vec![7,8]), Unit::Video(cfg,None,vec![9])]);
        assert!(d.finish());
    }
    #[test]
    fn resync_and_calendar() {
        let t = date(2028,2,29);
        assert!(valid_time(t));
        assert!(!valid_time(date(2027,2,29)));
        assert!(!valid_time(date(2028,4,31)));
        let mut bytes = key(&[1], 0);
        let skip = bytes.len();
        bytes.extend(key(&[2], t));
        let mut d = Demux::new(true);
        let mut out = Vec::new();
        assert!(d.feed(&bytes, &mut out));
        assert_eq!(d.prefix(),skip);
        assert_eq!(out.len(),1);
        assert!(d.finish());
    }
    #[test]
    fn strict_and_terminal_errors() {
        let mut d = Demux::new(false);
        let mut out = Vec::new();
        assert!(!d.feed(&[0,0,1,0xfd,1,0,0,0,9], &mut out));
        assert!(!d.feed(&key(&[1],date(2028,2,29)), &mut out));
        assert!(out.is_empty());
        assert!(!d.finish());
        let mut d = Demux::new(false);
        assert!(!d.feed(&vec![0; MAX_UNIT+1],&mut out));
        let mut d = Demux::new(true);
        for _ in 0..4 { assert!(d.feed(&vec![9; 1024*1024], &mut out)); }
        assert!(!d.feed(&[9;16], &mut out));
    }
}
