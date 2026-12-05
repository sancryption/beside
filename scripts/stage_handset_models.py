"""Provision checksummed DET-001 experiments in a debuggable app's no-backup directory."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import urllib.request


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("downloads", type=Path)
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    pins = Path(__file__).resolve().parents[1] / "data/manifests/det-001-candidates.json"
    candidates = json.loads(pins.read_text(encoding="utf-8"))["candidates"]
    args.downloads.mkdir(parents=True, exist_ok=True)
    for model in candidates:
        name = model["id"] + ".onnx"
        path = args.downloads / name
        if not path.exists():
            with urllib.request.urlopen(model["artifact_url"], timeout=60) as response:
                data = response.read(model["bytes"] + 1)
        else:
            with path.open("rb") as source:
                data = source.read(model["bytes"] + 1)
        if len(data) != model["bytes"] or hashlib.sha256(data).hexdigest() != model["sha256"]:
            raise SystemExit(f"Artifact mismatch: {name}")
        if not path.exists():
            path.write_bytes(data)
        remote = "no_backup/perception-models"
        subprocess.run([args.adb, "shell", "-T",
                        f"run-as com.beside.android sh -c 'mkdir -p {remote} && cat > {remote}/{name}.staging"
                        f" && mv {remote}/{name}.staging {remote}/{name}'"], input=data, check=True)
        print(f"Verified and staged {name} ({model['sha256']})", flush=True)


if __name__ == "__main__":
    main()
