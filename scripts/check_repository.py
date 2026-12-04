"""Repository hygiene checks only; these do not validate assistive functionality."""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import tomllib
from urllib.parse import unquote
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
FORBIDDEN_SUFFIXES = {
    '.pdf', '.docx', '.pptx', '.zip', '.mp4', '.mov', '.wav', '.mp3',
    '.onnx', '.tflite', '.pt', '.pth', '.safetensors', '.db', '.sqlite', '.sqlite3',
    '.pem', '.p12', '.pfx', '.jks', '.keystore',
}
SECRET_PATTERNS = (
    re.compile(rb'gh[pousr]_[A-Za-z0-9]{30,}'),
    re.compile(rb'github_pat_[A-Za-z0-9_]{50,}'),
    re.compile(rb'AKIA[A-Z0-9]{16}'),
    re.compile(rb'-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----'),
)


def candidates(root: Path = ROOT, staged: bool = False) -> list[str]:
    command = ['git', 'ls-files', '-z', '--cached']
    if not staged:
        command += ['--others', '--exclude-standard']
    result = subprocess.run(command, cwd=root, check=True, capture_output=True)
    return sorted(set(result.stdout.decode('utf-8').split('\0')) - {''})


def read_candidate(name: str, root: Path = ROOT, staged: bool = False) -> bytes:
    if staged:
        return subprocess.run(
            ['git', 'show', ':' + name], cwd=root, check=True, capture_output=True
        ).stdout
    return (root / name).read_bytes()


def content_issues(name: str, data: bytes, wrapper_hash: str = '') -> list[str]:
    """Return issue categories only; never echo suspected secret content."""
    path = Path(name)
    issues = []
    if path.suffix.lower() in FORBIDDEN_SUFFIXES:
        issues.append('prohibited artifact extension')
    if 'architecture c' in path.name.lower() or 'architecture-c' in path.name.lower():
        issues.append('confidential source filename')
    if path.name == '.env' or (
        path.name.startswith('.env.') and not path.name.endswith('.example')
    ):
        issues.append('local environment file')
    if any(part in {'raw', 'private', 'recordings', 'confidential'} for part in path.parts):
        issues.append('sensitive artifact directory')
    if data.startswith(b'%PDF-'):
        issues.append('PDF signature regardless of extension')
    if len(data) > 1024 * 1024:
        issues.append('artifact over 1 MiB requires review')
    if name == 'gradle/wrapper/gradle-wrapper.jar':
        if not wrapper_hash or hashlib.sha256(data).hexdigest() != wrapper_hash:
            issues.append('Gradle wrapper checksum mismatch')
        return issues
    if b'\x00' in data:
        issues.append('unexpected binary artifact')
        return issues
    for pattern in SECRET_PATTERNS:
        if pattern.search(data):
            issues.append('possible credential or private key')
            break
    try:
        text = data.decode('utf-8')
    except UnicodeDecodeError:
        return issues + ['non-UTF-8 artifact']
    if path.suffix in {'.json', '.toml', '.xml'}:
        try:
            if path.suffix == '.json':
                json.loads(text)
            elif path.suffix == '.toml':
                tomllib.loads(text)
            else:
                ET.fromstring(text)
        except (ValueError, ET.ParseError):
            issues.append('invalid structured document')
    return issues


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--staged', action='store_true', help='Inspect actual index contents')
    args = parser.parse_args()
    names = candidates(staged=args.staged)
    if not names:
        print('FAIL: no repository candidates to inspect')
        return 1
    files = {name: read_candidate(name, staged=args.staged) for name in names}
    manifest = json.loads(files['data/manifests/tooling.json'])
    wrapper_hash = next(
        item['sha256'] for item in manifest['artifacts']
        if item['path'] == 'gradle/wrapper/gradle-wrapper.jar'
    )
    errors = []
    for name, data in files.items():
        errors.extend(f'{name}: {issue}' for issue in content_issues(name, data, wrapper_hash))
        if name.endswith('.md'):
            text = data.decode('utf-8')
            for link in re.findall(r'\]\(([^)]+)\)', text):
                if '://' in link or link.startswith(('#', 'mailto:')):
                    continue
                target = (ROOT / name).parent / unquote(link.split('#')[0])
                relative = target.resolve().relative_to(ROOT).as_posix()
                if relative not in files:
                    errors.append(f'{name}: missing local link target {relative}')
    modules = json.loads(files['data/manifests/modules.json'])
    for area in modules['core_areas']:
        required = f'core/{area}/src/main/kotlin/com/beside/core/{area}/Package.kt'
        if required not in files or f'core/{area}/README.md' not in files:
            errors.append(f'missing core source/documentation boundary: {area}')
    for required in modules['required_files']:
        if required not in files:
            errors.append(f'missing required foundation file: {required}')
    for error in errors:
        print('FAIL:', error)
    if errors:
        return 1
    print(f'PASS: {len(files)} repository files; confidentiality patterns, wrapper hash, '
          'structured files, local links and required boundaries checked.')
    print('Scope: foundation hygiene only; human review and feature acceptance remain required.')
    return 0


if __name__ == '__main__':
    sys.exit(main())
