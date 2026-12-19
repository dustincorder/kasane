# Optional neural audio analysis (Discogs-EffNet + MTG-Jamendo Mood/Theme)

The shared `DiscogsEffNet` analyzer runs locally with Microsoft ONNX Runtime 1.20.0 (MIT).
Open Settings > Playback > Neural audio analysis > View pack. Review the license and
checksums, download while online, then enable Discogs-EffNet + Mood/Theme. Disable to stop
analysis without losing results, or delete the pack and its cached results. Disabling hides
cached features from ranking. No model is required for playback, mood classification or Smart Mix.

## Ranking

Smart Mix uses L2-normalized 1280-d embedding cosine (`acousticSimilarity`) when both tracks have
valid vectors. The acoustic adjustment is bounded to 16% in either direction. Decayed listener
affinity and early skips contribute separately. A manual target halves both adjustments. Offline
radio and personal mixes combine local metadata, listening signals, mood and acoustic proximity.
Online Home shelves are not ranked here. Ordinary queues are not edited by the scorer.

`DiscogsEffNet` maps the 56 MTG-Jamendo Mood/Theme classes plus 400 Discogs style priors onto
all 7 `Mood` categories (`ENERGETIC`, `RELAXED`, `MELANCHOLIC`, `EUPHORIC`, `AGGRESSIVE`,
`ATMOSPHERIC`, `FOCUSED`) and derives `valence`/`arousal`/`danceable` scores. When all 7 neural
mood scores are present, `TrackMoodClassifier` (`MOOD_ALGO_VERSION = 3`) blends each category
with weight 0.45 and raises confidence up to 0.92. Timing, harmony and transitions remain DSP-based.

### Paired ranking check

`MusicTasteTest.realSelections` compares DSP-only and enhanced ranking with the same
30 recordings, one seed per recording, seven manual moods and five successive picks
per seed. Independent, non-overlapping excerpts from the same recordings are scored
by the same model. Mean adjacent cosine rose from 0.672 to 0.732. The energetic minus
relaxed arousal gap rose from 0.192 to 0.382. For local radio, mean seed-to-pick cosine
rose from 0.700 to 0.812. This isolates the feature contribution, not listener satisfaction:
artist IDs are anonymized per recording, with no history, and no independent mood labels.
Higher similarity can also reduce variety.

To repeat, set `KASANE_RANK_CORPUS` to a private directory containing `dsp.jsonl`
(one serialized TrackAnalysis per track) and `features` (four space-separated numeric
rows per track: prefix and structure, then shifted prefix and shifted structure).
Rows contain 200 embedding coordinates followed by valence, arousal, happy, sad,
relaxed, aggressive and danceability. No audio or private listening data is bundled.

The low-priority worker samples up to twelve three-second windows during a streaming
decode (3,175,200 bytes of 22.05 kHz mono candidate PCM). When full, the sampler keeps
alternate windows and doubles the stride. It selects two or three separated windows near
25%, 50% and 75%, preferring body sections and rhythmic activity. Silence, long pauses
and likely spoken introductions are filtered heuristically. Voice alone does not identify
speech. With fewer than two usable windows, no neural result is stored.

Each 3-second excerpt gets two 128-frame (96-band Slaney mel, hop 256, patch hop 59) patches at 16 kHz;
neither mel frames nor predictions cross an excerpt boundary.
A DSP cache hit now requires streaming through the local file rather than just decoding
the prefix, but does not recompute DSP. Android playback uses captured PCM at track
completion or transition and rejects captures shorter than 80% of a known duration.
Cache revision `mono22050-structure-v3` (`v3-` keys) invalidates old MusiCNN prefix results.
No additional stream is requested. Audio excerpts are not persisted. Results are keyed by
track ID, pack version and preprocessing revision, capped at 4096 files and aged out at
startup after 90 days. Disabling stops work between inference calls; each graph is closed
after use. Native runtime libraries can remain mapped for the lifetime of the process.

## Android packaging

The default `:app:assembleNightlyRelease` and `:app:assembleRelease` tasks produce the
same universal filenames as before. Android extracts compressed JNI libraries for the
matching ABI at install time. Download size falls, but the installed size includes both
the compressed APK and the extracted libraries. Allow for installation time and storage.

For local distribution, run from `android/`:

```sh
./gradlew :app:assembleNightlyRelease -PkasaneAbiSplits=true
```

This produces four standalone APKs instead of the universal APK. Select the correct
ABI (e.g. `app-arm64-v8a-nightlyRelease.apk` for ARM64). Copy them out before rebuilding
without the flag. Do not publish these alongside updater assets: the existing updater
matches product and channel, not ABI. Use universal builds in the release workflow.

The runtime stays inside the signed APK. A native-code downloader would need a separate
secure update, ABI selection and rollback mechanism. Only the pinned weights are downloaded.

### Reduced operators

Inspection of all seven original graphs found 17 standard ONNX opset 13 operators:

```text
ai.onnx;13;Add,BatchNormalization,Concat,Conv,Flatten,MatMul,MaxPool,Mul,ReduceMax,ReduceMean,Relu,Reshape,Sigmoid,Softmax,Squeeze,Transpose,Unsqueeze
```

This is **not** a release kernel allowlist. With ONNX Runtime 1.20.0 on Linux x64,
basic optimization also emitted Gemm, extended emitted FusedConv and FusedGemm, and
full optimization used com.microsoft.nchwc Conv and ReorderOutput. Target-specific
optimizations and fallback kernels must be checked on all ABIs. A future custom build
must keep the ONNX reader (`--include_ops_by_config`, not an ORT-only minimal build),
preserve JNI and pass the reference test on every target. No custom binary ships.
See [custom builds](https://onnxruntime.ai/docs/build/custom.html) and
[reduced operator configuration](https://onnxruntime.ai/docs/reference/operators/reduced-operator-config-file.html).

## Offline playback CPU

Android reuses the current DSP version when the measured duration agrees with the track
(within 8% when metadata is available). Missing neural features still trigger excerpt
capture. The tap checks again at completion so a decode that finished while playing wins.
For 48 kHz input the old integer stride produced 24,000 samples per second on a 22,050 Hz
clock. The tap and offline decoder now interpolate on the target clock. At 44.1 kHz they
still select the original even frames. This conversion affects analysis only.

The shared FFT uses immutable cosine and sine tables for 512 and 2,048 samples
(10 KiB of float data in total). A radix-2 stage indexes every N/length element of
its table. FFT size, hop, window, selected excerpts, inference patches and heads are unchanged.

### Measurement method

Mi Pad 4, Android API 36, isolated ART process with debug DEX and a silent output sink.
Decode the same 10-second stereo AAC file (44.1 kHz, synthetic two-tone signal) through
MediaExtractor and MediaCodec at playback speed. Feed PCM to AnalysisTap and the idle
AutomixEchoProcessor. After one unpaced warm-up, run each mode three times. Smart Mix
selects five tracks from 200 offline candidates once per run. The active case also captures
excerpts and runs one concurrent offline decode with DSP and real MusiCNN inference.
The warm-cache case supplies a matching DSP result to the tap and requires no neural work.

Mean CPU is process CPU time divided by elapsed time, with 100% equal to one core.
Peak is the maximum observed over approximately one second using process ticks and uptime.
These figures exclude Compose, the media session, AudioTrack and system codec processes.
They do not predict total CPU use of an installed release or battery life.

| Mode | Mean before | Mean after | Peak before | Peak after |
|---|---:|---:|---:|---:|
| Plain playback | 42.0% | 32.4% | 51.0% | 41.0% |
| Smart Mix | 42.0% | 32.4% | 51.0% | 41.3% |
| Smart Mix with a background MusiCNN job | 72.2% | 64.0% | 134.0% | 126.2% |
| Smart Mix with cached analysis | 43.5% | 29.1% | 51.0% | 33.3% |

On a cache hit the tap used 1224 ms of thread CPU per ten seconds before the change
and 7 ms afterwards. A background job still produces a burst of CPU activity. The test
fixture produced matching DSP and embedding checksums before and after the change.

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
- `NeuralModelPack` / `NeuralModelPack.ESSENTIA_DISCOGS_EFFNET` (`shared/commonMain/.../neural/NeuralAnalysis.kt`): the pinned file list
  (size and SHA-256 of the official ONNX files), version, license and license note shown to the user before a download.
- `NeuralModelStore` (`shared/jvmCommonMain`): explicit download with progress, size + checksum verification, atomic install (a
  failed download leaves nothing), enable/disable, delete, re-verify. Reading an installed pack needs no network, so Offline Only is
  unaffected. Tests: `NeuralModelStoreTest`.
- `NeuralAudioAnalyzer` interface (mono 16 kHz PCM in, `NeuralFeatures` out, each value optional, tied to `packId`/`packVersion` so a
  versioned cache can be invalidated). Both clients share the same implementation (`DiscogsEffNet`).

## Model pack (all from https://essentia.upf.edu/models/, ONNX)
| File | Size |
|---|---|
| `discogs-effnet-bsdynamic-1.onnx` (embedding 1280-d, 400 Discogs styles, 128-frame patches) | 18,027,718 B |
| `mtg_jamendo_moodtheme-discogs-effnet-1.onnx` (56 MTG-Jamendo moods/themes) | 2,739,322 B |
Total about 20.8 MB (2 ONNX files).

## Licenses
- Weights: **CC BY-NC-SA 4.0** (Music Technology Group, UPF; a proprietary license is available on request). Non-commercial,
  attribution, share-alike. The weights are never part of Kasane's source or binaries: downloaded by the user, stored separately, so
  they do not touch the GPL-3.0-only status of the code; the UI must show the license before download and Kasane must not bundle
  or redistribute them. Anyone distributing Kasane commercially would need the proprietary license.
- ONNX Runtime is MIT.

## Measurements (desktop, Python onnxruntime 1.32 single thread, evaluation only — Python is not part of the app)
- Pre-processing: 16 kHz mono, 512/256 STFT, 96 slaney mel bands to 8 kHz, log10(1+10000x), 187-frame patches (hop 93). Tag output
  is sane on real tracks (electronic/dance/House for Caravan Palace; ambient for an ambient piece), so the front end matches.
- CPU: ~14 s for 60 s of audio (39 patches). Peak RSS 340 MB in Python with batches of four.

## Quality (16 real tracks of the owner's library, no labels; heads read with the correct class order)
- Discriminates: arousal (DEAM) 3.96-5.08 for the two ambient pieces vs 5.5-6.9 for dance/pop; `mood_relaxed` 0.70/0.55 for the
  ambient pieces vs 0.00-0.02 for dance; `mood_happy` ranges 0.00-0.99; `mood_sad` is ~0 everywhere (this library has little sad music).
- Saturates or is weak on this corpus: `danceability` ~1.0 for everything (including ambient), `mood_aggressive` 0.8-0.99 for almost
  every track, valence 5.3-6.2 (narrow). Do not use these two heads for ranking without a labelled evaluation.
- No labelled-dataset evaluation has been run (DEAM/emoMusic audio is not available offline here); numbers above are sanity checks, not
  accuracy. Essentia reports ROC-AUC 0.88 / PR-AUC 0.29 for the underlying MSD tagger.

## Reference parity and retrieval

Reference: essentia-tensorflow 2.1b6.dev1389, official frozen graphs, `TensorflowInputMusiCNN`,
`TensorflowPredictMusiCNN` (`model/dense/BiasAdd`) and `TensorflowPredict2D` for each head.
For 30 distinct recordings, both paths received identical mono 16 kHz float PCM from 30-36 s.
Compare three 187-frame mel patches at offsets 0, 93 and 186, then average embeddings and
per-patch head outputs separately. The old implementation reset context at each patch and
averaged only two non-overlapping predictions. The corrected path preserves frame context.
For long clips Kasane still samples at most 20 patches, not the full Essentia average.

| Mean absolute error | Before | After |
|---|---:|---:|
| Mel, matching patch offsets | 0.001857 | 0.00000543 |
| Embedding coordinates | 0.24534 | 0.00001138 |
| DEAM valence | 0.11654 | 0.00000555 |
| DEAM arousal | 0.13285 | 0.00000761 |
| Happy | 0.06553 | 0.00000274 |
| Sad | 0.01232 | 0.00000110 |
| Relaxed | 0.01975 | 0.00000046 |
| Aggressive | 0.03665 | 0.00000193 |
| Danceable | 0.000103 | 0.000000022 |

Using the reference embeddings to retrieve 45-51 s excerpts from the 30-36 s queries by
cosine similarity found the same recording first 22/30 times and in the top five 27/30 times.
This supports testing acoustic similarity, not listener preference or mood accuracy.
Across 60 excerpts, danceability exceeded 0.99 on 59; sad and relaxed were outside
[0.01, 0.99] on 40 and 38 respectively. Happy and aggressive had more spread but no
ground truth. DEAM rank correlations between excerpts were only 0.45 and 0.42.
Do not use these scores as ranking targets without independent validation.

## Excerpt stability

On 30 local recordings (at most 420 seconds each), compare the original input with
the same PCM starting six seconds later. Recompute DSP for each input. All recordings
were longer than 137 seconds: candidate grids were multiples of at least 12 seconds,
so three-second windows never overlapped across the two runs. Each run used three
patches. These are repeatability measurements, not accuracy against mood labels.

| Metric | First six seconds | Structure v2 |
|---|---:|---:|
| Median same-track embedding cosine | 0.884 | 0.969 |
| Median different-track cosine | 0.514 | 0.708 |
| Same-track first among 30 | 21 | 27 |
| Valence mean absolute difference | 0.661 | 0.338 |
| Arousal | 0.711 | 0.318 |
| Happy | 0.236 | 0.122 |
| Sad | 0.221 | 0.076 |
| Relaxed | 0.285 | 0.080 |
| Aggressive | 0.090 | 0.097 |
| Danceability | 0.130 | 0.022 |

## Next steps
1. Validate against labelled music and test longer excerpts.
2. Validate mood hints against independent labels before increasing their influence.
