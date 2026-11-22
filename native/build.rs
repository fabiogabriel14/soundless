fn main() {
    let files = ["denoise.c", "rnn.c", "rnn_data.c", "pitch.c", "kiss_fft.c", "celt_lpc.c"];
    let mut b = cc::Build::new();
    b.include("rnnoise").opt_level(3).warnings(false);
    for f in files {
        b.file(format!("rnnoise/{f}"));
        println!("cargo:rerun-if-changed=rnnoise/{f}");
    }
    b.compile("rnnoise");
}
