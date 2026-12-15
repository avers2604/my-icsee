#![forbid(unsafe_code)]

// Host-only candidate mirroring the existing ordered, single-layer Kotlin assembler.
const LIMIT: usize = 2 * 1024 * 1024;
const MAX_NALS: usize = 256;

#[derive(Debug, PartialEq, Eq)]
pub struct AccessUnit {
    pub timestamp: i64,
    pub nals: Vec<Vec<u8>>,
    pub discontinuity: bool,
}

#[derive(Default)]
pub struct Assembler {
    next: Option<u16>,
    timestamp: Option<i64>,
    dropped: Option<i64>,
    completed: Option<i64>,
    discontinuity: bool,
    nals: Vec<Vec<u8>>,
    total: usize,
    fragment: Option<Vec<u8>>,
    header: Option<[u8; 2]>,
}

fn valid(nal: &[u8]) -> bool {
    nal.len() >= 3 && nal[0] & 129 == 0 && nal[1] & 248 == 0 && nal[1] & 7 != 0
}

fn nal_type(nal: &[u8]) -> u8 {
    (nal[0] >> 1) & 63
}

impl Assembler {
    fn clear(&mut self) {
        self.nals.clear();
        self.total = 0;
        self.fragment = None;
        self.header = None;
        self.timestamp = None;
    }

    fn reject(&mut self, ts: i64) -> Option<AccessUnit> {
        self.clear();
        self.dropped = Some(ts);
        self.discontinuity = true;
        None
    }

    fn add(&mut self, nal: Vec<u8>) -> Option<()> {
        if !valid(&nal) || nal_type(&nal) > 40 || self.nals.len() >= MAX_NALS
            || nal.len() + 4 > LIMIT.checked_sub(self.total)?
        {
            return None;
        }
        self.total += nal.len() + 4;
        self.nals.push(nal);
        Some(())
    }

    fn payload(&mut self, nal: &[u8]) -> Option<()> {
        match nal_type(nal) {
            0..=40 => {
                if self.fragment.is_some() { return None; }
                self.add(nal.to_vec())?;
            }
            48 => {
                if self.fragment.is_some() { return None; }
                let mut remaining = &nal[2..];
                let mut count = 0;
                while !remaining.is_empty() {
                    let len = usize::from(u16::from_be_bytes(remaining.get(..2)?.try_into().ok()?));
                    if len < 3 { return None; }
                    self.add(remaining.get(2..2 + len)?.to_vec())?;
                    remaining = &remaining[2 + len..];
                    count += 1;
                }
                if count < 2 { return None; }
            }
            49 => {
                if nal.len() < 4 { return None; }
                let flags = nal[2];
                let start = flags & 128 != 0;
                let end = flags & 64 != 0;
                let kind = flags & 63;
                if kind > 40 || (start && end) { return None; }
                let header = [(nal[0] & 129) | (kind << 1), nal[1]];
                if start {
                    if self.fragment.is_some() { return None; }
                    self.header = Some(header);
                    self.fragment = Some(header.to_vec());
                }
                if self.header != Some(header) { return None; }
                {
                    let fragment = self.fragment.as_mut()?;
                    let available = LIMIT.checked_sub(self.total)?.checked_sub(4)?
                        .checked_sub(fragment.len())?;
                    if nal.len() - 3 > available { return None; }
                    fragment.extend_from_slice(&nal[3..]);
                }
                if end {
                    let completed = self.fragment.take()?;
                    self.add(completed)?;
                    self.header = None;
                }
            }
            _ => return None,
        }
        Some(())
    }

    pub fn accept(&mut self, seq: i32, ts: i64, marker: bool, nal: &[u8]) -> Option<AccessUnit> {
        if !(0..=65535).contains(&seq) || !(0..=0xffff_ffff).contains(&ts) {
            return self.reject(ts);
        }
        let seq = seq as u16;
        let expected = self.next;
        self.next = Some(seq.wrapping_add(1));
        if expected.is_some_and(|x| x != seq) { return self.reject(ts); }
        if self.dropped == Some(ts) || self.completed == Some(ts) { return None; }
        if self.timestamp.is_some_and(|x| x != ts) {
            self.clear();
            self.discontinuity = true;
        }
        self.dropped = None;
        self.timestamp = Some(ts);
        if !(3..=65535).contains(&nal.len()) || !valid(nal) || self.payload(nal).is_none() {
            return self.reject(ts);
        }
        if !marker { return None; }
        if self.fragment.is_some() || self.nals.is_empty() { return self.reject(ts); }
        let result = AccessUnit {
            timestamp: ts,
            nals: std::mem::take(&mut self.nals),
            discontinuity: self.discontinuity,
        };
        self.clear();
        self.completed = Some(ts);
        self.discontinuity = false;
        Some(result)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn fragment_wrap_and_recovery() {
        let mut a = Assembler::default();
        assert!(a.accept(65535, 1, false, &[98,1,147,8]).is_none());
        let unit = a.accept(0, 1, true, &[98,1,83,9]).unwrap();
        assert_eq!(unit.nals, vec![vec![38,1,8,9]]);
        assert!(!unit.discontinuity);
        assert!(a.accept(2, 2, true, &[38,1,1]).is_none());
        assert!(a.accept(3, 3, true, &[38,1,2]).unwrap().discontinuity);
    }

    #[test]
    fn aggregation_is_atomic_on_malformed_tail() {
        let mut a = Assembler::default();
        assert!(a.accept(0, 1, true, &[96,1,0,3,64,1,1,0,4,66,1,2]).is_none());
        let unit = a.accept(1, 2, true, &[38,1,3]).unwrap();
        assert_eq!(unit.nals, vec![vec![38,1,3]]);
        assert!(unit.discontinuity);
    }

    #[test]
    fn nal_and_size_limits() {
        let mut a = Assembler::default();
        for seq in 0..256 {
            let result = a.accept(seq, 1, seq == 255, &[38,1,1]);
            if seq == 255 { assert_eq!(result.unwrap().nals.len(), 256); }
            else { assert!(result.is_none()); }
        }
        let mut a = Assembler::default();
        for seq in 0..257 {
            assert!(a.accept(seq, 1, seq == 256, &[38,1,1]).is_none());
        }
        let mut a = Assembler::default();
        let mut nal = vec![0; 65532];
        nal[0] = 38; nal[1] = 1;
        for seq in 0..32 {
            let result = a.accept(seq, 1, seq == 31, &nal);
            if seq == 31 {
                assert_eq!(result.unwrap().nals.iter().map(|n| n.len()+4).sum::<usize>(), LIMIT);
            } else { assert!(result.is_none()); }
        }
        let mut a = Assembler::default();
        for seq in 0..32 { assert!(a.accept(seq, 1, false, &nal).is_none()); }
        assert!(a.accept(32, 1, true, &[38,1,1]).is_none());
        assert!(a.accept(33, 2, true, &[38,1,2]).unwrap().discontinuity);
    }

    #[test]
    fn invalid_fragment_and_timestamp() {
        let mut a = Assembler::default();
        assert!(a.accept(0, 1, true, &[98,1,211,4]).is_none());
        assert!(a.accept(1, -1, true, &[38,1,3]).is_none());
        assert!(a.accept(1, 0xffff_ffff, true, &[38,1,3]).unwrap().discontinuity);
        assert!(a.accept(2, 0, true, &[38,1,4]).is_some());
    }
}
