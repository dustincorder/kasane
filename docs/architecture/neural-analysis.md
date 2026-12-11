# Optional neural audio analysis (MusiCNN)

The shared `Musicnn` analyzer runs locally with Microsoft ONNX Runtime 1.20.0 (MIT).
It is not yet exposed in Settings or connected to recommendations. DSP remains independent.

## Runtime selection

The Linux JAR retains Linux x64 and ARM64 natives (11,804,558 bytes instead of 92,987,839).
Android ARM64 native libraries total 18,487,128 bytes uncompressed. Weights are separate.
With one CPU thread and 40 synthetic input patches, disabling the CPU arena reduced process
peak RSS from 181 to 164 MiB on a Mi Pad 4 and from 120 to 111 MiB on Linux x64.
The second 20 patches took 5.93 vs 5.71 seconds on Android and 3.22 vs 3.32 seconds on Linux
(disabled vs enabled). These are standalone process measurements, not incremental player memory.

Set `KASANE_TEST_MODELS` to the parent of an enabled `essentia-musicnn` directory when running
`:shared:jvmTest --tests '*MusicnnTest' --rerun-tasks`. No weights are downloaded by tests.
Standalone JVM and Android ART runs on the same three-second sine wave produced a 200-element
embedding and all seven scalar outputs agreed within 0.00001. This checks portability, not accuracy.

## What exists
- `NeuralModelPack` / `NeuralModelPack.ESSENTIA_MUSICNN` (`shared/commonMain/.../neural/NeuralAnalysis.kt`): the pinned file list
  (size and SHA-256 of the official ONNX files), version, license and license note shown to the user before a download.
- `NeuralModelStore` (`shared/jvmCommonMain`): explicit download with progress, size + checksum verification, atomic install (a
  failed download leaves nothing), enable/disable, delete, re-verify. Reading an installed pack needs no network, so Offline Only is
  unaffected. Tests: `NeuralModelStoreTest`.
- `NeuralAudioAnalyzer` interface (mono 16 kHz PCM in, `NeuralFeatures` out, each value optional, tied to `packId`/`packVersion` so a
  versioned cache can be invalidated). Android and desktop will share it; each supplies a runtime.

## Model pack (all from https://essentia.upf.edu/models/, ONNX)
| File | Size |
|---|---|
| `msd-musicnn-1.onnx` (embedding 200-d, 50 tags, 3 s patches) | 3,168,334 B |
| `deam-msd-musicnn-2.onnx` (valence, arousal, 1-9) | 82,032 B |
| `mood_happy / mood_sad / mood_relaxed / mood_aggressive / danceability -msd-musicnn-1.onnx` | ~82 KB each |
Total about 3.7 MB. Class order differs per head (`mood_sad` = [non_sad, sad]; `mood_happy` = [happy, non_happy]); read it from the
head's JSON, not by position.

## Licenses
- Weights: **CC BY-NC-SA 4.0** (Music Technology Group, UPF; a proprietary license is available on request). Non-commercial,
  attribution, share-alike. The weights are never part of Kasane's source or binaries: downloaded by the user, stored separately, so
  they do not touch the GPL-3.0-only status of the code; the UI must show the license before download and Kasane must not bundle
  or redistribute them. Anyone distributing Kasane commercially would need the proprietary license.
- Runtime candidates: ONNX Runtime is MIT.

## Measurements (desktop, Python onnxruntime 1.32 single thread, evaluation only — Python is not part of the app)
- Pre-processing: 16 kHz mono, 512/256 STFT, 96 slaney mel bands to 8 kHz, log10(1+10000x), 187-frame patches (hop 93). Tag output
  is sane on real tracks (electronic/dance/House for Caravan Palace; ambient for an ambient piece), so the front end matches.
- CPU: ~14 s for 60 s of audio (39 patches), i.e. ~0.23x real time on one thread; a 3.5 min track would take ~50 s. Analyze a 60 s
  excerpt (middle of the track) in the background, never during a transition.
- RAM: max RSS 340 MB with batches of 4 patches (Python + onnxruntime, not representative of a trimmed JVM/Android binding);
  an arena-free single-patch run should be far lower and must be measured on the real runtime.
- Runtime size: ONNX Runtime JVM jar 93 MB (all desktop natives) and Android AAR 27.9 MB (all ABIs, ~7 MB per ABI after splits):
  too heavy to ship by default. Alternatives: a trimmed ONNX Runtime build with only the needed ops, or a small purpose-built
  interpreter (MusiCNN uses Conv, pooling, batch-norm, dense and a few reshapes). Decision pending.

## Quality (16 real tracks of the owner's library, no labels; heads read with the correct class order)
- Discriminates: arousal (DEAM) 3.96-5.08 for the two ambient pieces vs 5.5-6.9 for dance/pop; `mood_relaxed` 0.70/0.55 for the
  ambient pieces vs 0.00-0.02 for dance; `mood_happy` ranges 0.00-0.99; `mood_sad` is ~0 everywhere (this library has little sad music).
- Saturates or is weak on this corpus: `danceability` ~1.0 for everything (including ambient), `mood_aggressive` 0.8-0.99 for almost
  every track, valence 5.3-6.2 (narrow). Do not use these two heads for ranking without a labelled evaluation.
- No labelled-dataset evaluation has been run (DEAM/emoMusic audio is not available offline here); numbers above are sanity checks, not
  accuracy. Essentia reports ROC-AUC 0.88 / PR-AUC 0.29 for the underlying MSD tagger.

## Next steps
1. Check mel preprocessing against reference Essentia outputs on labelled audio.
2. Settings screen on both clients: size/version/license, Download, Verify, Enable/Disable, Delete (uses `NeuralModelStore`).
3. Versioned neural cache keyed by `packId:packVersion:ALGO_VERSION`, separate from the DSP cache; DSP stays the fallback.
4. Evaluate against a labelled set (DEAM/emoMusic) before letting Mood Engine or Smart Mix use neural values.
