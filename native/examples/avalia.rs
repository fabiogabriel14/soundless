// Bancada de avaliação: cargo run --release --example avalia -- entrada.wav saida.wav eng atten minDb pfBeta preserve dereverb
// Mono, 48 kHz, 16 bit. Saída alinhada amostra a amostra com a entrada.
use soundless::{Core, Engine, Params};

fn read_wav(p: &str) -> Vec<f32> {
    let b = std::fs::read(p).unwrap();
    let mut i = 12;
    let mut ch = 1u16;
    loop {
        let id = &b[i..i + 4];
        let sz = u32::from_le_bytes(b[i + 4..i + 8].try_into().unwrap()) as usize;
        if id == b"fmt " { ch = u16::from_le_bytes(b[i + 10..i + 12].try_into().unwrap()); }
        if id == b"data" {
            let d = &b[i + 8..(i + 8 + sz).min(b.len())];
            let s: Vec<f32> = d.chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect();
            return s.chunks(ch as usize).map(|f| f.iter().sum::<f32>() / ch as f32).collect();
        }
        i += 8 + sz + (sz & 1);
    }
}

fn write_wav(p: &str, x: &[f32]) {
    let n = x.len() as u32;
    let mut b = Vec::with_capacity(44 + x.len() * 2);
    b.extend(b"RIFF"); b.extend(&(36 + n * 2).to_le_bytes()); b.extend(b"WAVEfmt ");
    b.extend(&16u32.to_le_bytes()); b.extend(&1u16.to_le_bytes()); b.extend(&1u16.to_le_bytes());
    b.extend(&48000u32.to_le_bytes()); b.extend(&96000u32.to_le_bytes()); b.extend(&2u16.to_le_bytes()); b.extend(&16u16.to_le_bytes());
    b.extend(b"data"); b.extend(&(n * 2).to_le_bytes());
    for v in x { b.extend(&((v.clamp(-1.0, 1.0) * 32767.0) as i16).to_le_bytes()); }
    std::fs::write(p, b).unwrap();
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let f = |i: usize, d: f32| a.get(i).and_then(|s| s.parse().ok()).unwrap_or(d);
    let eng = match a.get(3).map(|s| s.as_str()) { Some("rn") => Engine::RNNoise, Some("off") => Engine::Off, _ => Engine::DeepFilter };
    let p = Params {
        engine: eng, atten_lim_db: f(4, 100.0), min_db_thresh: f(5, -15.0), pf_beta: f(6, 0.0),
        max_db_erb_thresh: f(7, 35.0), max_db_df_thresh: f(7, 35.0), dereverb: f(8, 0.0), stereo: false,
        focus: f(9, 0.0), voice_ref_db: f(10, -100.0),
        ..Default::default()
    };
    let x = read_wav(&a[1]);
    let mut c = Core::new(1).unwrap();
    c.set_params(p);
    let mut out = Vec::new();
    for ch in x.chunks(1024) { c.process(ch, &mut out); }
    c.flush(&mut out);
    write_wav(&a[2], &out);
}
