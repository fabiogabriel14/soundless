//! Núcleo nativo do Soundless.
//!
//! Pipeline por quadro de 10 ms (480 amostras a 48 kHz):
//!
//! ```text
//!  L,R ─► mid/side ─► mid ─► IA (DeepFilterNet3 | RNNoise | nada) ─► W ─┐
//!                     │                                                  ├─► STFT ─► redução de eco em W
//!                     ├─ mid atrasado (seco) ─────────────────────────► D ─┤        ─► máscara |W|/|D| aplicada no side
//!                     └─ side atrasado ───────────────────────────────► S ─┘        ─► mistura seco/processado ─► ISTFT ─► L,R
//! ```
//!
//! Assim o estéreo é preservado com o custo de uma única passada da rede.
//! A latência total é constante (independe do motor e dos ajustes) e é
//! compensada: a saída fica alinhada amostra a amostra com a entrada.

use std::collections::VecDeque;
use std::os::raw::{c_float, c_int, c_void};
use std::sync::Arc;

use df::tract::{DfParams, DfTract, RuntimeParams};
use ndarray::{ArrayView2, ArrayViewMut2};
use realfft::num_complex::Complex32;
use realfft::{ComplexToReal, RealFftPlanner, RealToComplex};

pub mod jni_api;

pub const HOP: usize = 480;
pub const SAMPLE_RATE: usize = 48_000;
const RN_LATENCY: usize = 480;
const WIN: usize = 2 * HOP;
const NF: usize = WIN / 2 + 1;

extern "C" {
    fn rnnoise_create(model: *mut c_void) -> *mut c_void;
    fn rnnoise_destroy(st: *mut c_void);
    fn rnnoise_process_frame(st: *mut c_void, out: *mut c_float, inp: *const c_float) -> c_float;
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Engine {
    DeepFilter = 0,
    RNNoise = 1,
    Off = 2,
}

impl Engine {
    pub fn from_int(v: c_int) -> Self {
        match v {
            1 => Engine::RNNoise,
            2 => Engine::Off,
            _ => Engine::DeepFilter,
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct Params {
    pub engine: Engine,
    /// Redução máxima de ruído em dB (100 = sem limite).
    pub atten_lim_db: f32,
    pub pf_beta: f32,
    pub min_db_thresh: f32,
    pub max_db_erb_thresh: f32,
    pub max_db_df_thresh: f32,
    /// 0..1 — 1 = só processado.
    pub mix: f32,
    /// 0..1 — intensidade da redução de eco (reverberação tardia).
    pub dereverb: f32,
    /// Tempo de reverberação estimado da sala (s).
    pub t60: f32,
    /// Se false, a saída é mono (mid) em todos os canais.
    pub stereo: bool,
    /// Se true, a saída é só o que foi removido (original − processado).
    pub delta: bool,
    /// 0..1: foco na voz principal. Quando ela não está falando, o resto que a IA deixou
    /// passar (música, vozes ao fundo, chiado com cara de metal) vira só o ambiente
    /// original bem baixo. 0 = desligado.
    pub focus: f32,
    /// Nível típico da voz principal no arquivo (dBFS), medido antes pelo app.
    /// Abaixo de -99 = aprende sozinho durante a reprodução.
    pub voice_ref_db: f32,
}

impl Default for Params {
    fn default() -> Self {
        Params {
            engine: Engine::DeepFilter,
            atten_lim_db: 100.0,
            pf_beta: 0.0,
            min_db_thresh: -15.0,
            max_db_erb_thresh: 35.0,
            max_db_df_thresh: 35.0,
            mix: 1.0,
            dereverb: 0.0,
            t60: 0.6,
            stereo: true,
            delta: false,
            focus: 0.0,
            voice_ref_db: -100.0,
        }
    }
}

struct Delay {
    q: VecDeque<f32>,
    len: usize,
}

impl Delay {
    fn new(len: usize) -> Self {
        let mut q = VecDeque::with_capacity(len + HOP);
        q.extend(std::iter::repeat(0.0).take(len));
        Delay { q, len }
    }
    fn push_pop(&mut self, x: &[f32], out: &mut [f32]) {
        self.q.extend(x.iter().copied());
        for o in out.iter_mut() {
            *o = self.q.pop_front().unwrap_or(0.0);
        }
    }
    fn clear(&mut self) {
        self.q.clear();
        self.q.extend(std::iter::repeat(0.0).take(self.len));
    }
}

/// STFT com janela sqrt-Hann (960/480): análise + síntese = reconstrução perfeita.
struct Stft {
    fwd: Arc<dyn RealToComplex<f32>>,
    inv: Arc<dyn ComplexToReal<f32>>,
    win: Vec<f32>,
    scratch_in: Vec<f32>,
    scratch_out: Vec<f32>,
}

impl Stft {
    fn new() -> Self {
        let mut p = RealFftPlanner::<f32>::new();
        let win = (0..WIN)
            .map(|n| {
                let h = 0.5 - 0.5 * (2.0 * std::f32::consts::PI * n as f32 / WIN as f32).cos();
                h.sqrt()
            })
            .collect();
        Stft {
            fwd: p.plan_fft_forward(WIN),
            inv: p.plan_fft_inverse(WIN),
            win,
            scratch_in: vec![0.0; WIN],
            scratch_out: vec![0.0; WIN],
        }
    }
    /// `hist` = últimas 960 amostras.
    fn analyze(&mut self, hist: &[f32], spec: &mut [Complex32]) {
        for i in 0..WIN {
            self.scratch_in[i] = hist[i] * self.win[i];
        }
        let _ = self.fwd.process(&mut self.scratch_in, spec);
    }
    /// Soma o quadro sintetizado em `ola` (960) e devolve os 480 primeiros prontos em `out`.
    fn synth(&mut self, spec: &mut [Complex32], ola: &mut [f32], out: &mut [f32]) {
        spec[0].im = 0.0;
        spec[NF - 1].im = 0.0;
        let _ = self.inv.process(spec, &mut self.scratch_out);
        let norm = 1.0 / WIN as f32;
        for i in 0..WIN {
            ola[i] += self.scratch_out[i] * self.win[i] * norm;
        }
        out.copy_from_slice(&ola[..HOP]);
        ola.copy_within(HOP.., 0);
        for v in ola[HOP..].iter_mut() {
            *v = 0.0;
        }
    }
}

/// Supressão de reverberação tardia (modelo estatístico de Lebart/Habets).
struct Dereverb {
    psd: Vec<f32>,
    hist: VecDeque<Vec<f32>>,
    gain: Vec<f32>,
}

const DEREV_DELAY_FRAMES: usize = 5; // 50 ms: separa reflexões iniciais (úteis) da cauda

impl Dereverb {
    fn new() -> Self {
        let mut hist = VecDeque::new();
        for _ in 0..DEREV_DELAY_FRAMES {
            hist.push_back(vec![0.0; NF]);
        }
        Dereverb { psd: vec![0.0; NF], hist, gain: vec![1.0; NF] }
    }
    fn reset(&mut self) {
        self.psd.iter_mut().for_each(|v| *v = 0.0);
        self.gain.iter_mut().for_each(|v| *v = 1.0);
        for h in self.hist.iter_mut() {
            h.iter_mut().for_each(|v| *v = 0.0);
        }
    }
    fn process(&mut self, spec: &mut [Complex32], amount: f32, t60: f32) {
        let alpha = 0.55f32;
        for k in 0..NF {
            let p = spec[k].norm_sqr();
            self.psd[k] = alpha * self.psd[k] + (1.0 - alpha) * p;
        }
        let old = self.hist.pop_front().unwrap();
        if amount > 0.001 {
            let t_l = DEREV_DELAY_FRAMES as f32 * HOP as f32 / SAMPLE_RATE as f32;
            let delta = 3.0 * std::f32::consts::LN_10 / t60.max(0.1);
            let decay = (-2.0 * delta * t_l).exp();
            let beta = 0.5 + 0.8 * amount;
            let gmin = 10f32.powf(-(3.0 + 9.0 * amount) / 20.0);
            for k in 0..NF {
                let late = decay * old[k];
                let g = (1.0 - beta * late / (self.psd[k] + 1e-10)).max(gmin);
                // ataque rápido, liberação suave: evita "musical noise"
                let s = if g < self.gain[k] { 0.5 } else { 0.8 };
                self.gain[k] = s * self.gain[k] + (1.0 - s) * g;
                spec[k] *= self.gain[k];
            }
        }
        let mut cur = old;
        cur.copy_from_slice(&self.psd);
        self.hist.push_back(cur);
    }
}

pub struct Core {
    channels: usize,
    df: DfTract,
    rn: *mut c_void,
    params: Params,
    active: Engine,
    latency: usize,
    inbuf: Vec<f32>, // [ch][HOP]
    fill: usize,
    dry_delay: Delay,
    side_delay: Delay,
    rn_pad: Delay,
    // STFT
    stft: Stft,
    hist_w: Vec<f32>,
    hist_d: Vec<f32>,
    hist_s: Vec<f32>,
    ola_m: Vec<f32>,
    ola_s: Vec<f32>,
    sw: Vec<Complex32>,
    sd: Vec<Complex32>,
    ss: Vec<Complex32>,
    ss0: Vec<Complex32>,
    side_gain: Vec<f32>,
    derev: Dereverb,
    skip: usize,
    total_in: u64,
    total_out: u64,
    pub last_lsnr: f32,
    /// Presença da voz principal (0..1), suavizada.
    presence: f32,
    /// Nível da voz principal aprendido durante a reprodução (dBFS).
    auto_ref: f32,
    lsnr_s: f32,
}

unsafe impl Send for Core {}

fn shift_in(hist: &mut [f32], frame: &[f32]) {
    hist.copy_within(HOP.., 0);
    hist[HOP..].copy_from_slice(frame);
}

impl Core {
    pub fn new(channels: usize) -> Result<Self, String> {
        let channels = channels.clamp(1, 2);
        let rp = RuntimeParams::default_with_ch(1).with_atten_lim(100.0).with_post_filter(0.0);
        let df = DfTract::new(DfParams::default(), &rp).map_err(|e| format!("DeepFilterNet: {e}"))?;
        assert_eq!(df.hop_size, HOP);
        let df_latency = (df.fft_size - df.hop_size) + df.lookahead * df.hop_size;
        let ai_latency = df_latency.max(RN_LATENCY);
        let latency = ai_latency + (WIN - HOP);
        let rn = unsafe { rnnoise_create(std::ptr::null_mut()) };
        let mut c = Core {
            channels,
            df,
            rn,
            params: Params::default(),
            active: Engine::DeepFilter,
            latency,
            inbuf: vec![0.0; channels * HOP],
            fill: 0,
            dry_delay: Delay::new(ai_latency),
            side_delay: Delay::new(ai_latency),
            rn_pad: Delay::new(ai_latency - RN_LATENCY),
            stft: Stft::new(),
            hist_w: vec![0.0; WIN],
            hist_d: vec![0.0; WIN],
            hist_s: vec![0.0; WIN],
            ola_m: vec![0.0; WIN],
            ola_s: vec![0.0; WIN],
            sw: vec![Complex32::new(0.0, 0.0); NF],
            sd: vec![Complex32::new(0.0, 0.0); NF],
            ss: vec![Complex32::new(0.0, 0.0); NF],
            ss0: vec![Complex32::new(0.0, 0.0); NF],
            side_gain: vec![1.0; NF],
            derev: Dereverb::new(),
            skip: latency,
            total_in: 0,
            total_out: 0,
            last_lsnr: 0.0,
            presence: 1.0,
            auto_ref: -24.0,
            lsnr_s: 0.0,
        };
        c.set_params(Params::default());
        Ok(c)
    }

    pub fn channels(&self) -> usize {
        self.channels
    }

    pub fn latency(&self) -> usize {
        self.latency
    }

    pub fn set_params(&mut self, p: Params) {
        self.df.set_atten_lim(p.atten_lim_db.clamp(0.5, 100.0));
        self.df.set_pf_beta(p.pf_beta.max(0.0));
        self.df.min_db_thresh = p.min_db_thresh;
        self.df.max_db_erb_thresh = p.max_db_erb_thresh;
        self.df.max_db_df_thresh = p.max_db_df_thresh;
        if p.engine != self.active {
            if p.engine == Engine::RNNoise {
                self.rn_pad.clear();
            }
            self.active = p.engine;
        }
        self.params = p;
    }

    pub fn reset(&mut self) {
        self.fill = 0;
        self.dry_delay.clear();
        self.side_delay.clear();
        self.rn_pad.clear();
        for v in [&mut self.hist_w, &mut self.hist_d, &mut self.hist_s, &mut self.ola_m, &mut self.ola_s] {
            v.iter_mut().for_each(|x| *x = 0.0);
        }
        self.side_gain.iter_mut().for_each(|x| *x = 1.0);
        self.derev.reset();
        self.presence = 1.0;
        self.lsnr_s = 0.0;
        self.skip = self.latency;
        self.total_in = 0;
        self.total_out = 0;
    }

    fn run_frame(&mut self, out: &mut Vec<f32>) {
        let p = self.params;
        let ch = self.channels;
        // mid / side
        let mut mid = [0f32; HOP];
        let mut side = [0f32; HOP];
        if ch == 2 {
            for i in 0..HOP {
                let l = self.inbuf[i];
                let r = self.inbuf[HOP + i];
                mid[i] = 0.5 * (l + r);
                side[i] = 0.5 * (l - r);
            }
        } else {
            mid.copy_from_slice(&self.inbuf[..HOP]);
        }

        let mut dry = [0f32; HOP];
        self.dry_delay.push_pop(&mid, &mut dry);
        let mut side_d = [0f32; HOP];
        if ch == 2 {
            self.side_delay.push_pop(&side, &mut side_d);
        }

        // passo de IA no mid
        let mut wet = [0f32; HOP];
        match self.active {
            Engine::DeepFilter => {
                let mut f = mid;
                let inp = ArrayView2::from_shape((1, HOP), &mut f[..]).unwrap();
                let outp = ArrayViewMut2::from_shape((1, HOP), &mut wet[..]).unwrap();
                match self.df.process(inp, outp) {
                    Ok(l) => self.last_lsnr = l,
                    Err(_) => wet = dry,
                }
            }
            Engine::RNNoise => {
                let mut scaled = [0f32; HOP];
                for (s, x) in scaled.iter_mut().zip(mid.iter()) {
                    *s = *x * 32768.0;
                }
                let mut r = [0f32; HOP];
                let vad = unsafe { rnnoise_process_frame(self.rn, r.as_mut_ptr(), scaled.as_ptr()) };
                self.last_lsnr = vad * 35.0;
                let floor = if p.atten_lim_db >= 100.0 { 0.0 } else { 10f32.powf(-p.atten_lim_db / 20.0) };
                let mut r2 = [0f32; HOP];
                self.rn_pad.push_pop(&r, &mut r2);
                for i in 0..HOP {
                    let w = r2[i] / 32768.0;
                    wet[i] = w + floor * (dry[i] - w);
                }
            }
            Engine::Off => wet = dry,
        }

        // estágio espectral
        shift_in(&mut self.hist_w, &wet);
        shift_in(&mut self.hist_d, &dry);
        self.stft.analyze(&self.hist_w, &mut self.sw);
        self.stft.analyze(&self.hist_d, &mut self.sd);
        self.derev.process(&mut self.sw, p.dereverb, p.t60);

        // foco na voz principal: sem ela, o resíduo da IA dá lugar ao ambiente original baixinho
        if p.focus > 0.0 && !p.delta && self.active != Engine::Off {
            let e: f32 = self.hist_w.iter().map(|v| v * v).sum::<f32>() / WIN as f32;
            let lvl = 10.0 * (e + 1e-12).log10();
            self.lsnr_s = 0.7 * self.lsnr_s + 0.3 * self.last_lsnr;
            let r = if p.voice_ref_db > -99.0 {
                p.voice_ref_db
            } else {
                if self.lsnr_s > 12.0 {
                    let a = if lvl > self.auto_ref { 0.06 } else { 0.003 };
                    self.auto_ref += a * (lvl - self.auto_ref);
                }
                self.auto_ref
            };
            let f = p.focus.clamp(0.0, 1.0);
            // começa a fechar a (r - abaixo) dB e fecha de vez 10 dB depois
            let below = 22.0 - 10.0 * f;
            let t_level = ((lvl - (r - below - 10.0)) / 10.0).clamp(0.0, 1.0);
            let t_snr = ((self.lsnr_s + 2.0) / 12.0).clamp(0.0, 1.0);
            let target = t_level * (1.0 - f + f * t_snr);
            let k = if target > self.presence { 0.5 } else { 0.06 };
            self.presence += k * (target - self.presence);
            let floor = if p.atten_lim_db >= 99.0 { 0.0 } else { 10f32.powf(-p.atten_lim_db / 20.0) };
            let g = self.presence;
            for k in 0..NF {
                self.sw[k] = self.sw[k] * g + self.sd[k] * ((1.0 - g) * floor);
            }
        }

        let mix = p.mix.clamp(0.0, 1.0);
        let stereo = ch == 2 && p.stereo;
        if stereo {
            shift_in(&mut self.hist_s, &side_d);
            self.stft.analyze(&self.hist_s, &mut self.ss);
            self.ss0.copy_from_slice(&self.ss);
            for k in 0..NF {
                let g = (self.sw[k].norm() / (self.sd[k].norm() + 1e-7)).min(1.0);
                self.side_gain[k] = 0.6 * self.side_gain[k] + 0.4 * g;
            }
            for k in 0..NF {
                let gs = mix * self.side_gain[k] + (1.0 - mix);
                self.ss[k] *= gs;
            }
        }
        for k in 0..NF {
            self.sw[k] = self.sw[k] * mix + self.sd[k] * (1.0 - mix);
        }
        if p.delta {
            for k in 0..NF {
                self.sw[k] = self.sd[k] - self.sw[k];
            }
            if stereo {
                for k in 0..NF {
                    self.ss[k] = self.ss0[k] - self.ss[k];
                }
            }
        }
        let mut m_out = [0f32; HOP];
        self.stft.synth(&mut self.sw, &mut self.ola_m, &mut m_out);
        let mut s_out = [0f32; HOP];
        if stereo {
            self.stft.synth(&mut self.ss, &mut self.ola_s, &mut s_out);
        }

        for i in 0..HOP {
            if self.skip > 0 {
                self.skip -= 1;
                continue;
            }
            if ch == 2 {
                out.push(m_out[i] + s_out[i]);
                out.push(m_out[i] - s_out[i]);
            } else {
                out.push(m_out[i]);
            }
        }
    }

    /// Entrada intercalada (`channels` canais), -1..1. Saída intercalada anexada a `out`.
    pub fn process(&mut self, input: &[f32], out: &mut Vec<f32>) {
        let ch = self.channels;
        let before = out.len();
        for frame in input.chunks_exact(ch) {
            for c in 0..ch {
                self.inbuf[c * HOP + self.fill] = frame[c];
            }
            self.fill += 1;
            if self.fill == HOP {
                self.run_frame(out);
                self.fill = 0;
            }
        }
        self.total_in += (input.len() / ch) as u64;
        self.total_out += ((out.len() - before) / ch) as u64;
    }

    /// Fim do fluxo: devolve o que ainda está no pipeline.
    pub fn flush(&mut self, out: &mut Vec<f32>) {
        let ch = self.channels;
        let start = out.len();
        let want = (self.total_in - self.total_out) as usize;
        let mut produced = 0;
        let mut guard = 0;
        while produced < want && guard < 64 {
            let before = out.len();
            for _ in 0..HOP {
                for c in 0..ch {
                    self.inbuf[c * HOP + self.fill] = 0.0;
                }
                self.fill += 1;
                if self.fill == HOP {
                    self.run_frame(out);
                    self.fill = 0;
                }
            }
            produced += (out.len() - before) / ch;
            guard += 1;
        }
        out.truncate(start + want * ch);
        self.reset();
    }
}

impl Drop for Core {
    fn drop(&mut self) {
        unsafe { rnnoise_destroy(self.rn) };
    }
}
