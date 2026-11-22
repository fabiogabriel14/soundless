// Teste de bancada: cargo run --release --example bench -- clean.wav noise.wav
use limpasom::{Core, Engine, Params};
use std::time::Instant;
fn read_wav(p: &str) -> (Vec<f32>, u32, u16) {
    let b = std::fs::read(p).unwrap();
    let mut i = 12; let (mut sr, mut ch) = (0u32, 0u16);
    loop {
        let id = &b[i..i+4]; let sz = u32::from_le_bytes(b[i+4..i+8].try_into().unwrap()) as usize;
        if id == b"fmt " { ch = u16::from_le_bytes(b[i+10..i+12].try_into().unwrap()); sr = u32::from_le_bytes(b[i+12..i+16].try_into().unwrap()); }
        if id == b"data" { let d = &b[i+8..i+8+sz.min(b.len()-i-8)];
            let s: Vec<f32> = d.chunks_exact(2).map(|c| i16::from_le_bytes([c[0],c[1]]) as f32 / 32768.0).collect();
            let mono = s.chunks(ch as usize).map(|f| f.iter().sum::<f32>() / ch as f32).collect();
            return (mono, sr, ch); }
        i += 8 + sz + (sz & 1);
    }
}
fn snr(clean: &[f32], est: &[f32]) -> f32 { let (mut s, mut n) = (0f64, 0f64); for (c, e) in clean.iter().zip(est) { s += (*c as f64).powi(2); n += ((*c - *e) as f64).powi(2);} (10.0 * (s / n).log10()) as f32 }
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let (clean, sr, _) = read_wav(&a[1]); let (noise, sr2, _) = read_wav(&a[2]);
    println!("sr {} {}", sr, sr2);
    let n = clean.len().min(noise.len());
    let noisy: Vec<f32> = (0..n).map(|i| clean[i] + 0.5 * noise[i]).collect();
    println!("entrada: SNR {:.2} dB, {:.1}s", snr(&clean[..n], &noisy), n as f32 / 48000.0);
    for eng in [Engine::DeepFilter, Engine::RNNoise, Engine::Bypass] {
        let mut c = Core::new().unwrap();
        c.set_params(Params { engine: eng, ..Default::default() });
        let mut out = Vec::new(); let t = Instant::now();
        for chunk in noisy.chunks(1024) { c.process(chunk, &mut out); }
        c.flush(&mut out); let el = t.elapsed().as_secs_f32();
        let mut best = (0i32, -1e9f64);
        for lag in -600i32..600 { let mut s = 0f64; for i in 48000..(n - 48000).min(48000*6) { s += clean[i] as f64 * out[(i as i32 + lag) as usize] as f64; } if s > best.1 { best = (lag, s); } }
        println!("{:?}: saída {} amostras (entrada {}), desalinhamento {} amostras, SNR {:.2} dB, RTF {:.3}", eng, out.len(), n, best.0, snr(&clean[..n], &out[..n]), el / (n as f32 / 48000.0));
    }
}
