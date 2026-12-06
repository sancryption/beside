"""Stage the pinned Android voice evaluation kit from locally downloaded files."""

import argparse
import hashlib
import shutil
import tarfile
import zipfile
from pathlib import Path

AAR = "sherpa-onnx-2.0.3.aar"
KOKORO = "kokoro-int8.tar.bz2"
PINS = {
    AAR: "4c766e2e74c9d33d595338c21fe3b305c73ba45d47e96a235675c33142a2ec50",
    KOKORO: "259c9c8bc906d6078e4e0570421885dabb68b539c2f970fcbb890a58eeaf3e9c",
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


def stage_kokoro(source, root):
    retained = {"model.int8.onnx", "voices.bin", "tokens.txt", "lexicon-us-en.txt", "lexicon-zh.txt"}
    with tarfile.open(source, "r:bz2") as archive:
        for entry in archive:
            prefix, separator, name = entry.name.partition("/")
            if prefix != "kokoro-int8-multi-lang-v1_1" or not separator:
                continue
            path = Path(name)
            if path.is_absolute() or ".." in path.parts or "\\" in name:
                raise ValueError(f"unexpected Kokoro archive path {name}")
            if not entry.isfile() or name not in retained:
                continue
            destination = root / path
            destination.parent.mkdir(parents=True, exist_ok=True)
            with archive.extractfile(entry) as source_file, destination.open("wb") as target:
                shutil.copyfileobj(source_file, target)
    if not all((root / filename).is_file() for filename in retained):
        raise ValueError("Kokoro archive is missing model or pronunciation assets")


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
    stage_kokoro(args.downloads / KOKORO, assets / "tts")
    stage_runtime(args.downloads / AAR, args.destination / "sherpa-onnx-beside-2.0.3.aar")
    for file in sorted(args.destination.rglob("*")):
        if file.is_file():
            print(f"{digest(file)}  {file.stat().st_size:>10}  {file.relative_to(args.destination).as_posix()}")


if __name__ == "__main__":
    main()
