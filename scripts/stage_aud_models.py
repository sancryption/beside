"""Stage the pinned Android voice evaluation kit from locally downloaded files."""

import argparse
import hashlib
import shutil
import tarfile
import zipfile
from pathlib import Path

AAR = "sherpa-onnx-2.0.3.aar"
KWS_MODEL = "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
KWS_ARCHIVE = f"{KWS_MODEL}.tar.bz2"
VAD_MODEL = "silero_vad.onnx"
PINS = {
    AAR: "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50",
    KWS_ARCHIVE: "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a",
    VAD_MODEL: "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
    "asr-base/encoder-epoch-99-avg-1.int8.onnx": "0d072fd4ef956294ba9db9e9a71a541ac70659095ec4934c8453d8b2fe740187",
    "asr-base/decoder-epoch-99-avg-1.int8.onnx": "98da299f471e38bb4e1a8df579b8cc9122d6039576a77e357b3c60f17dd83b02",
    "asr-base/joiner-epoch-99-avg-1.int8.onnx": "d944208d660d67c8d72cd2acaeac971fa5ceb8c80e76c1968148846fedd6e297",
    "asr-base/tokens.txt": "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb",
}


def digest(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()


def stage_runtime(source, destination):
    # The pinned AAR's ELF dynamic string table has one exact SONAME/NEEDED entry
    # per library. Keeping the byte length leaves all offsets unchanged. Camera's
    # existing ORT 1.22.0 and its Java bindings keep their original library name.
    upstream = b"libonnxruntime.so\0"
    private = b"libbesidevoice.so\0"
    assert len(upstream) == len(private)
    native_entries = 0
    with zipfile.ZipFile(source) as aar, zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED) as output:
        for name in aar.namelist():
            payload = aar.read(name)
            if name.startswith("jni/") and name.endswith(".so"):
                if not payload.startswith(b"\x7fELF") or payload.count(upstream) != 1:
                    raise ValueError(f"unexpected native runtime reference in {name}")
                payload = payload.replace(upstream, private)
                name = name.replace("libonnxruntime.so", "libbesidevoice.so")
                native_entries += 1
            output.writestr(zipfile.ZipInfo(name), payload, compress_type=zipfile.ZIP_DEFLATED)
    if native_entries != 16:
        raise ValueError("unexpected ABI/library count")


def stage_wake_word(source, root):
    root.mkdir(parents=True)
    with tarfile.open(source, "r:bz2") as archive:
        for role in ("encoder", "decoder", "joiner"):
            name = f"{role}-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
            payload = archive.extractfile(f"{KWS_MODEL}/{name}")
            with payload, (root / f"{role}.int8.onnx").open("wb") as target:
                shutil.copyfileobj(payload, target)
        for name in ("tokens.txt", "README.md"):
            (root / name).write_bytes(archive.extractfile(f"{KWS_MODEL}/{name}").read())
    # Verified with the archive's SentencePiece model. The score and threshold
    # apply only to this phrase, which cannot directly control a session.
    (root / "keywords.txt").write_text(
        "▁HE Y ▁BE SIDE :2.0 #0.25 @Hey_Beside\n", encoding="utf-8"
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("downloads", type=Path)
    parser.add_argument("destination", type=Path, help="New directory for the staged kit")
    args = parser.parse_args()
    for name, expected in PINS.items():
        if digest(args.downloads / name) != expected:
            parser.error(f"upstream checksum mismatch for {name}")
    args.destination.mkdir(parents=True)
    assets = args.destination / "assets/voice"
    (assets / "asr").mkdir(parents=True)
    for name in PINS:
        if name.startswith("asr-base/"):
            shutil.copyfile(args.downloads / name, assets / "asr" / Path(name).name)
    # Bias complete pause/resume phrases. Stop and task actions get no bias.
    (assets / "asr" / "hotwords.txt").write_text(
        "▁PA U SE ▁THE ▁SE S S ION\n"
        "▁RE S U ME ▁THE ▁SE S S ION\n", encoding="utf-8"
    )
    stage_wake_word(args.downloads / KWS_ARCHIVE, assets / "wake")
    (assets / "vad").mkdir()
    shutil.copyfile(args.downloads / VAD_MODEL, assets / "vad" / VAD_MODEL)
    stage_runtime(args.downloads / AAR, args.destination / "sherpa-onnx-beside-2.0.3.aar")
    for file in sorted(args.destination.rglob("*")):
        if file.is_file():
            print(f"{digest(file)}  {file.stat().st_size:>10}  {file.relative_to(args.destination).as_posix()}")


if __name__ == "__main__":
    main()
