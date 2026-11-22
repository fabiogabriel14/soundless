// Bancada: cargo run --release --example bench -- voz_limpa.wav ruido.wav
// Verifica qualidade, alinhamento, estéreo, modo delta e velocidade.
use soundless::{Core, Engine, Params};
use std::time::Instant;

fn read_wav(p: &str) -> Vec<f32> {
    let b = std::fs::read(p).unwrap();
    let mut i = 12;
    let mut ch = 1u16;
    loop {
        let id = &b[i..i + 4];
        let sz = u32::from_le_bytes(b[i + 4..i + 8].try_into().unwrap()) as usize;
        if id == b"fmt " {
            ch = u16::from_le_bytes(b[i + 10..i + 12].try_into().unwrap());
        }
        if id == b"data" {
            let d = &b[i + 8..(i + 8 + sz).min(b.len())];
            let s: Vec<f32> = d.chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect();
            return s.chunks(ch as usize).map(|f| f.iter().sum::<f32>() / ch as f32).collect();
        }
        i += 8 + sz + (sz & 1);
    }
}

fn snr(clean: &[f32], est: &[f32]) -> f32 {
    let (mut s, mut n) = (0f64, 0f64);
    for (c, e) in clean.iter().zip(est) {
        s += (*c as f64).powi(2);
        n += ((*c - *e) as f64).powi(2);
    }
    (10.0 * (s / n).log10()) as f32
}

fn sisdr(clean: &[f32], est: &[f32]) -> f32 {
    let dot: f64 = clean.iter().zip(est).map(|(a, b)| *a as f64 * *b as f64).sum();
    let e: f64 = clean.iter().map(|a| (*a as f64).powi(2)).sum();
    let a = dot / e;
    let (mut s, mut n) = (0f64, 0f64);
    for (c, x) in clean.iter().zip(est) {
        let t = a * *c as f64;
        s += t * t;
        n += (*x as f64 - t).powi(2);
    }
    (10.0 * (s / n).log10()) as f32
}

fn lag(a: &[f32], b: &[f32]) -> i32 {
    let mut best = (0i32, f64::MIN);
    for l in -600i32..600 {
        let mut s = 0f64;
        for i in 48000..(a.len() - 48000).min(48000 * 6) {
            s += a[i] as f64 * b[(i as i32 + l) as usize] as f64;
        }
        if s > best.1 {
            best = (l, s);
        }
    }
    best.0
}

fn run(ch: usize, input: &[f32], p: Params) -> (Vec<f32>, f32) {
    let mut c = Core::new(ch).unwrap();
    c.set_params(p);
    let mut out = Vec::new();
    let t = Instant::now();
    for chunk in input.chunks(1024 * ch) {
        c.process(chunk, &mut out);
    }
    c.flush(&mut out);
    (out, t.elapsed().as_secs_f32())
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let clean = read_wav(&a[1]);
    let noise = read_wav(&a[2]);
    let n = clean.len().min(noise.len());
    let clean = &clean[..n];
    let noisy: Vec<f32> = (0..n).map(|i| clean[i] + 0.5 * noise[i]).collect();
    let secs = n as f32 / 48000.0;
    println!("entrada: SNR {:.2} dB, {:.1}s", snr(clean, &noisy), secs);

    for eng in [Engine::DeepFilter, Engine::RNNoise, Engine::Off] {
        let (out, el) = run(1, &noisy, Params { engine: eng, ..Default::default() });
        assert_eq!(out.len(), n);
        println!("{:?} mono: SNR {:.2} dB, desalinhamento {}, RTF {:.3}", eng, snr(clean, &out), lag(clean, &out), el / secs);
    }

    // Estéreo: R = 0.5 * L. A imagem (proporção) precisa ser preservada.
    let st: Vec<f32> = noisy.iter().flat_map(|&x| [x, 0.5 * x]).collect();
    let (out, el) = run(2, &st, Params::default());
    assert_eq!(out.len(), n * 2);
    let l: Vec<f32> = out.iter().step_by(2).copied().collect();
    let r: Vec<f32> = out.iter().skip(1).step_by(2).copied().collect();
    let el2: f64 = l.iter().map(|x| (*x as f64).powi(2)).sum();
    let er2: f64 = r.iter().map(|x| (*x as f64).powi(2)).sum();
    println!("estéreo: SNR L {:.2} dB, R/L {:.3} (esperado 0.500), RTF {:.3}", snr(clean, &l), (er2 / el2).sqrt(), el / secs);

    // Delta: processado + delta == original (atrasado/compensado)
    let (proc_, _) = run(1, &noisy, Params::default());
    let (delta, _) = run(1, &noisy, Params { delta: true, ..Default::default() });
    let rec: Vec<f32> = proc_.iter().zip(&delta).map(|(a, b)| a + b).collect();
    println!("delta: reconstrução do original SNR {:.1} dB (alto = exato)", snr(&noisy, &rec));

    // Original (mix 0) precisa sair idêntico à entrada
    let (orig, _) = run(1, &noisy, Params { mix: 0.0, ..Default::default() });
    println!("bypass: fidelidade {:.1} dB", snr(&noisy, &orig));

    // Redução de eco: aplica reverberação sintética e mede
    let mut rev = clean.to_vec();
    let mut seed = 1u32;
    let t60 = 0.7f32;
    let len = (t60 * 48000.0) as usize;
    let ir: Vec<f32> = (0..len)
        .map(|i| {
            seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
            let r = (seed >> 9) as f32 / (1u32 << 23) as f32 - 0.5;
            r * (-6.9 * i as f32 / len as f32).exp() * 0.08
        })
        .collect();
    let early = 2400; // 50 ms
    let mut target = clean.to_vec();
    for i in 0..n {
        let x = clean[i];
        if x.abs() > 1e-4 {
            for (k, h) in ir.iter().enumerate().step_by(7) {
                if i + k < n {
                    rev[i + k] += x * h;
                    if k < early {
                        target[i + k] += x * h;
                    }
                }
            }
        }
    }
    let clean = &target[..];
    println!("eco: entrada SI-SDR {:.2} dB", sisdr(clean, &rev));
    for eng in [Engine::Off, Engine::DeepFilter] {
        for amt in [0.0f32, 0.3, 0.6, 1.0] {
            let (a, _) = run(1, &rev, Params { engine: eng, dereverb: amt, t60, ..Default::default() });
            println!("  {:?} eco {:.1}: SI-SDR {:.2} dB", eng, amt, sisdr(clean, &a));
        }
    }
}
