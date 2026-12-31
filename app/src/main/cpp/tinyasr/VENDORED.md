# TinyASR

Unmodified copy of `src`, `include/tinyasr.h`, `Cargo.toml`, `Cargo.lock` and `LICENSE` from
<https://github.com/dkaraush/tinyasr>, commit `c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (Apache-2.0).
Copied instead of a submodule, as that repository also holds more than 1 GB of models. The crate has no dependencies.

`app/src/main/assets/silero_vad.onnx` (Silero VAD, MIT) comes from the `models` folder of the same commit; TinyASR
needs it to find speech and does not work without it.
It is cut down to the 16 kHz weights, the only ones TinyASR reads, with `tools/trim_silero_vad.py` (2.2 MB to 1.2 MB, weights unchanged).
