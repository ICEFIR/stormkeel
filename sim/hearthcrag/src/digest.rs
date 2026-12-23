//! Fingerprints of simulation state. Every type lists *all* its fields, either to be hashed or to be
//! skipped for a stated reason; a field that is in neither list does not compile. So equal hashes keep
//! meaning equal futures when types grow.

/// A running hash. Order matters.
#[derive(Clone, Copy)]
pub struct Digest(pub u64);

impl Default for Digest {
    fn default() -> Self {
        Self(0xcbf2_9ce4_8422_2325)
    }
}

impl Digest {
    pub fn mix(&mut self, v: u64) {
        self.0 = (self.0 ^ v)
            .wrapping_mul(0x9e37_79b9_7f4a_7c15)
            .rotate_left(29);
    }
}

pub trait Digested {
    fn digest(&self, d: &mut Digest);
}

macro_rules! whole_numbers {
    ($($t:ty)*) => { $(impl Digested for $t {
        #[inline]
        fn digest(&self, d: &mut Digest) { d.mix(*self as u64); }
    })* };
}
whole_numbers!(bool u8 u16 u32 u64 usize i32 i64);

impl Digested for f64 {
    #[inline]
    fn digest(&self, d: &mut Digest) {
        d.mix(self.to_bits());
    }
}

macro_rules! vectors {
    ($($t:ty)*) => { $(impl Digested for $t {
        fn digest(&self, d: &mut Digest) { self.to_array().digest(d); }
    })* };
}
vectors!(glam::DVec3 glam::DQuat);

impl<T: Digested, const N: usize> Digested for [T; N] {
    fn digest(&self, d: &mut Digest) {
        self.iter().for_each(|v| v.digest(d));
    }
}

impl<T: Digested> Digested for [T] {
    fn digest(&self, d: &mut Digest) {
        self.len().digest(d);
        self.iter().for_each(|v| v.digest(d));
    }
}

impl<T: Digested> Digested for Box<T> {
    fn digest(&self, d: &mut Digest) {
        (**self).digest(d);
    }
}

impl<T: Digested> Digested for Vec<T> {
    fn digest(&self, d: &mut Digest) {
        self[..].digest(d);
    }
}

impl<T: Digested> Digested for Option<T> {
    fn digest(&self, d: &mut Digest) {
        self.as_slice().digest(d);
    }
}

impl<T: Digested + ?Sized> Digested for &T {
    fn digest(&self, d: &mut Digest) {
        (**self).digest(d);
    }
}

impl<T: Digested> Digested for std::sync::Arc<T> {
    fn digest(&self, d: &mut Digest) {
        (**self).digest(d);
    }
}

macro_rules! tuples {
    ($(($($t:ident)*))*) => { $(impl<$($t: Digested),*> Digested for ($($t,)*) {
        #[expect(non_snake_case)]
        fn digest(&self, d: &mut Digest) {
            let ($($t,)*) = self;
            $($t.digest(d);)*
        }
    })* };
}
tuples!((A B) (A B C) (A B C D));

/// Implements [`Digested`] for a struct from the complete list of its fields.
macro_rules! digested {
    ($t:ty { $($field:ident),* $(,)? } $(skip { $($skipped:ident: $why:literal),* $(,)? })?) => {
        impl $crate::digest::Digested for $t {
            fn digest(&self, d: &mut $crate::digest::Digest) {
                let Self { $($field,)* $($($skipped: _,)*)? } = self;
                $($crate::digest::Digested::digest($field, d);)*
            }
        }
    };
}
pub(crate) use digested;
