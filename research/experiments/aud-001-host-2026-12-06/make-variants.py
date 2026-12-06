"""Create reproducible silence, noise and truncated synthetic speech fixtures."""

import csv
import random
import struct
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3] / ".tools" / "aud-001" / "fixtures"


def read(path):
    with wave.open(str(path)) as audio:
        assert (audio.getnchannels(), audio.getsampwidth(), audio.getframerate()) == (1, 2, 16_000)
        return [value for (value,) in struct.iter_unpack("<h", audio.readframes(audio.getnframes()))]


def write(path, frames):
    with wave.open(str(path), "wb") as audio:
        audio.setparams((1, 2, 16_000, 0, "NONE", "not compressed"))
        audio.writeframes(struct.pack(f"<{len(frames)}h", *frames))


with (ROOT / "sapi.csv").open(encoding="utf-8-sig", newline="") as source:
    labels = list(csv.DictReader(source))

rng = random.Random(701)
variants = [
    ("silence", "", "UNKNOWN", "Digital silence", [0] * 32000),
    ("noise-only", "", "UNKNOWN", "Synthetic uniform noise amplitude 1800",
     [rng.randrange(-1800, 1801) for _ in range(32000)]),
]
for voice in ("david", "zira"):
    for command in ("stop", "pause", "pack"):
        fixture = f"{voice}-{command}"
        original = read(ROOT / f"{fixture}.wav")
        label = next(label for label in labels if label["id"] == fixture)
        mixed = [max(-32768, min(32767, value + rng.randrange(-1800, 1801))) for value in original]
        variants.append((f"{fixture}-noise", label["reference"], label["expected"],
                         f"{label['source']} and synthetic uniform noise amplitude 1800", mixed))
    original = read(ROOT / f"{voice}-stop-session.wav")
    speech_start = next(i for i, value in enumerate(original) if abs(value) > 120)
    variants.append((f"{voice}-truncated", "", "UNKNOWN", f"{voice} clipped 100 ms after speech onset",
                     original[:speech_start + 1600]))

for key, reference, expected, source, samples in variants:
    write(ROOT / f"{key}.wav", samples)
    labels.append({"id": key, "reference": reference, "expected": expected, "source": source})
recorded = ROOT / "upstream-0.wav"
if recorded.is_file():
    reference = (ROOT.parent / "upstream-trans.txt").read_text(encoding="utf-8").splitlines()[0].split(" ", 1)[1]
    labels.append({"id": recorded.stem, "reference": reference, "expected": "UNKNOWN",
                   "source": "Upstream recorded test 0"})
with (ROOT / "labels.csv").open("w", encoding="utf-8", newline="") as target:
    writer = csv.DictWriter(target, fieldnames=["id", "reference", "expected", "source"])
    writer.writeheader()
    writer.writerows(labels)
