//! Núcleo nativo do LimpaSom: DeepFilterNet3 (padrão, melhor qualidade) e
//! RNNoise (leve), com compensação de latência, mistura dry/wet e
//! troca de motor ao vivo sem perder o alinhamento com o vídeo.

use std::collections::VecDeque;
use std::os::raw::{c_float, c_int, c_void};

use df::tract::{DfParams, DfTract, RuntimeParams};
use ndarray::{ArrayView2, ArrayViewMut2};

pub mod jni_api;

pub const HOP: usize = 480; // 10 ms a 48 kHz (igual para os dois motores)
pub const SAMPLE_RATE: usize = 48_000;
const RN_LATENCY: usize = 480;

extern "C" {
    fn rnnoise_create(model: *mut c_void) -> *mut c_void;
    fn rnnoise_destroy(st: *mut c_void);
    fn rnnoise_process_frame(st: *mut c_void, out: *mut c_float, inp: *const c_float) -> c_float;
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Engine {
    DeepFilter = 0,
    RNNoise = 1,
    Bypass = 2,
}

impl Engine {
    pub fn from_int(v: c_int) -> Self {
        match v {
            1 => Engine::RNNoise,
            2 => Engine::Bypass,
            _ => Engine::DeepFilter,
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct Params {
    pub engine: Engine,
    /// Redução máxima de ruído em dB (6..100; 100 = sem limite).
    pub atten_lim_db: f32,
    /// Pós-filtro do DeepFilterNet (0 = desligado, ~0.02 = padrão forte).
    pub pf_beta: f32,
    /// Abaixo deste SNR local (dB) o quadro é tratado como só ruído.
    pub min_db_thresh: f32,
    /// Acima deste SNR local (dB) o quadro é considerado limpo e não é tocado.
    pub max_db_erb_thresh: f32,
    /// Acima deste SNR local (dB) pula o 2º estágio (deep filtering).
    pub max_db_df_thresh: f32,
    /// Mistura 0..1 (1 = só sinal processado).
    pub mix: f32,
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
        }
    }
}

/// Linha de atraso de tamanho fixo.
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

pub struct Core {
    df: DfTract,
    rn: *mut c_void,
    params: Params,
    active: Engine,
    latency: usize,
    inbuf: [f32; HOP],
    fill: usize,
    dry_delay: Delay,
    rn_pad: Delay,
    skip: usize,
    total_in: u64,
    total_out: u64,
    pub last_lsnr: f32,
}

unsafe impl Send for Core {}

impl Core {
    pub fn new() -> Result<Self, String> {
        let rp = RuntimeParams::default_with_ch(1)
            .with_atten_lim(100.0)
            .with_post_filter(0.0);
        let dfp = DfParams::default();
        let df = DfTract::new(dfp, &rp).map_err(|e| format!("DeepFilterNet: {e}"))?;
        // Latência algorítmica do DeepFilterNet: (fft - hop) + lookahead * hop.
        let df_latency = (df.fft_size - df.hop_size) + df.lookahead * df.hop_size;
        assert_eq!(df.hop_size, HOP);
        let latency = df_latency.max(RN_LATENCY);
        let rn = unsafe { rnnoise_create(std::ptr::null_mut()) };
        let mut c = Core {
            df,
            rn,
            params: Params::default(),
            active: Engine::DeepFilter,
            latency,
            inbuf: [0.0; HOP],
            fill: 0,
            dry_delay: Delay::new(latency),
            rn_pad: Delay::new(latency - RN_LATENCY),
            skip: latency,
            total_in: 0,
            total_out: 0,
            last_lsnr: 0.0,
        };
        c.set_params(Params::default());
        Ok(c)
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

    /// Zera buffers (após seek). O estado interno das redes se readapta em poucos quadros.
    pub fn reset(&mut self) {
        self.fill = 0;
        self.dry_delay.clear();
        self.rn_pad.clear();
        self.skip = self.latency;
        self.total_in = 0;
        self.total_out = 0;
    }

    fn run_frame(&mut self, out: &mut Vec<f32>) {
        let frame = self.inbuf;
        let mut dry = [0f32; HOP];
        self.dry_delay.push_pop(&frame, &mut dry);
        let mut wet = [0f32; HOP];
        let p = self.params;
        match self.active {
            Engine::DeepFilter => {
                let mut f = frame;
                let inp = ArrayView2::from_shape((1, HOP), &mut f[..]).unwrap();
                let outp = ArrayViewMut2::from_shape((1, HOP), &mut wet[..]).unwrap();
                match self.df.process(inp, outp) {
                    Ok(l) => self.last_lsnr = l,
                    Err(_) => wet = dry,
                }
            }
            Engine::RNNoise => {
                let mut scaled = [0f32; HOP];
                for (s, x) in scaled.iter_mut().zip(frame.iter()) {
                    *s = *x * 32768.0;
                }
                let mut r = [0f32; HOP];
                let vad = unsafe { rnnoise_process_frame(self.rn, r.as_mut_ptr(), scaled.as_ptr()) };
                self.last_lsnr = vad * 35.0;
                // RNNoise não tem limite de atenuação nativo: emulamos com piso de mistura.
                let floor = if p.atten_lim_db >= 100.0 { 0.0 } else { 10f32.powf(-p.atten_lim_db / 20.0) };
                let mut r2 = [0f32; HOP];
                self.rn_pad.push_pop(&r, &mut r2);
                for i in 0..HOP {
                    let w = r2[i] / 32768.0;
                    wet[i] = w + floor * (dry[i] - w);
                }
            }
            Engine::Bypass => wet = dry,
        }
        let mix = p.mix.clamp(0.0, 1.0);
        for i in 0..HOP {
            let y = mix * wet[i] + (1.0 - mix) * dry[i];
            if self.skip > 0 {
                self.skip -= 1;
            } else {
                out.push(y);
            }
        }
    }

    /// Processa amostras mono (-1..1). As saídas são anexadas a `out` e ficam
    /// alinhadas com a entrada (latência já compensada).
    pub fn process(&mut self, input: &[f32], out: &mut Vec<f32>) {
        let before = out.len();
        for &x in input {
            self.inbuf[self.fill] = x;
            self.fill += 1;
            if self.fill == HOP {
                self.run_frame(out);
                self.fill = 0;
            }
        }
        self.total_in += input.len() as u64;
        self.total_out += (out.len() - before) as u64;
    }

    /// Fim do fluxo: empurra zeros até devolver todas as amostras pendentes.
    pub fn flush(&mut self, out: &mut Vec<f32>) {
        let start = out.len();
        let want = (self.total_in - self.total_out) as usize;
        let zeros = [0f32; HOP];
        let mut produced = 0;
        let mut guard = 0;
        while produced < want && guard < 64 {
            let before = out.len();
            for &x in zeros.iter() {
                self.inbuf[self.fill] = x;
                self.fill += 1;
                if self.fill == HOP {
                    self.run_frame(out);
                    self.fill = 0;
                }
            }
            produced += out.len() - before;
            guard += 1;
        }
        out.truncate(start + want);
        self.reset();
    }
}

impl Drop for Core {
    fn drop(&mut self) {
        unsafe { rnnoise_destroy(self.rn) };
    }
}
