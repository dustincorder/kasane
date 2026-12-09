#!/usr/bin/env python3
"""Analyze a recorded transition: usage analyze_transition.py file.wav [window_start_s window_end_s].
Reports per-50ms RMS dips, silence gaps, clicks (sample jumps) and loudness continuity."""
import sys, wave
import numpy as np
w = wave.open(sys.argv[1]); sr = w.getframerate(); ch = w.getnchannels()
x = np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768
x = x.reshape(-1, ch).mean(axis=1)
hop = int(sr * 0.05); n = len(x) // hop
rms = np.sqrt((x[:n * hop].reshape(n, hop) ** 2).mean(axis=1)) + 1e-9
db = 20 * np.log10(rms)
t0, t1 = (float(sys.argv[2]), float(sys.argv[3])) if len(sys.argv) > 3 else (0, len(x) / sr)
a, b = int(t0 / 0.05), min(n, int(t1 / 0.05))
seg = db[a:b]
print(f"duration {len(x)/sr:.1f}s window {t0:.1f}-{t1:.1f}s median {np.median(seg):.1f} dBFS")
silent = seg < -55
runs, start = [], None
for i, s in enumerate(silent):
    if s and start is None: start = i
    if not s and start is not None:
        if i - start >= 3: runs.append(((a + start) * 0.05, (i - start) * 0.05))
        start = None
print("silence gaps >=150ms:", [(round(s, 2), round(d, 2)) for s, d in runs] or "none")
dips = [(round((a + i) * 0.05, 2), round(float(seg[i]), 1)) for i in range(2, len(seg) - 2)
        if seg[i] < np.median(seg) - 12 and seg[i] < min(seg[i - 2], seg[i + 2]) - 6]
print("sudden dips (>12 dB under median):", dips[:10] or "none")
d = np.abs(np.diff(x[int(t0 * sr):int(t1 * sr)]))
clicks = np.where(d > 0.5)[0]
print("hard sample jumps (>0.5 FS):", len(clicks))
sec = [float(np.mean(db[a + k:a + k + 20])) for k in range(0, b - a - 20, 20)]
print("1s loudness (dB):", [round(v, 1) for v in sec])
