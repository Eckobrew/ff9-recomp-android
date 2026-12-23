#!/usr/bin/env python3
"""Stage the verified personal FFIX archive as bounded APK assets."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PART_BYTES = 64*1024*1024
p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--archive', type=Path, default=ROOT/'out/FF9-Android.zip')
p.add_argument('--compressed', type=Path, default=ROOT/'out/compression-tests/FF9-Android.zip.zst')
p.add_argument('--report', type=Path, default=ROOT/'out/compression-tests/zstd9-long29-report.json')
a = p.parse_args()
output = ROOT/'out/bundled-assets/bundled'
output.mkdir(parents=True, exist_ok=True)
signature = {'archive': [a.archive.stat().st_size, a.archive.stat().st_mtime_ns],
             'compressed': [a.compressed.stat().st_size, a.compressed.stat().st_mtime_ns], 'partSize': PART_BYTES}
manifest_path = output/'manifest.json'
old = None
if manifest_path.exists():
    old = json.loads(manifest_path.read_text())
    if old.get('inputSignature') == signature and all((output/x['name']).is_file() and (output/x['name']).stat().st_size == x['size'] for x in old['parts']):
        print('Bundled game assets already staged.', flush=True)
        raise SystemExit(0)
report = json.loads(a.report.read_text())
assert report['completeArchiveVerified']
same_inputs = old is not None and all(old.get('inputSignature', {}).get(k) == signature[k] for k in ('archive', 'compressed'))
if same_inputs:
    archive_hash = old['archiveSHA256']
    files = old['files']
    print('Reusing the verified source file manifest.', flush=True)
else:
    print('Verifying source ZIP and creating the file manifest.', flush=True)
    with a.archive.open('rb') as src:
        archive_hash = hashlib.file_digest(src, 'sha256').hexdigest()
    assert archive_hash == report['originalArchiveSHA256'], 'Source ZIP changed since compression verification'
    files = []
    with zipfile.ZipFile(a.archive) as z:
        for entry in z.infolist():
            if entry.is_dir():
                continue
            assert entry.filename.startswith('FF9/')
            path = entry.filename[4:]
            assert path and not any(x in ('', '.', '..') for x in path.split('/')) and '\\' not in path and ':' not in path
            with z.open(entry) as src:
                digest = hashlib.file_digest(src, 'sha256').hexdigest()
            files.append({'path': path, 'size': entry.file_size, 'sha256': digest})
    assert len({x['path'] for x in files}) == len(files)
print(f'Staging compressed data for {len(files)} files.', flush=True)
parts = []
combined = hashlib.sha256()
with a.compressed.open('rb') as src:
    index = 0
    while True:
        first = src.read(4*1024*1024)
        if not first:
            break
        name = f'part-{index:03d}.zst'
        part = output/(name+'.partial')
        digest = hashlib.sha256()
        size = 0
        with part.open('wb') as dst:
            block = first
            while block:
                dst.write(block); digest.update(block); combined.update(block); size += len(block)
                if size == PART_BYTES:
                    break
                block = src.read(min(4*1024*1024, PART_BYTES-size))
        part.replace(output/name)
        parts.append({'name': name, 'size': size, 'sha256': digest.hexdigest()})
        print(f'Staged {name} ({size} bytes)', flush=True)
        index += 1
assert sum(x['size'] for x in parts) == report['outputBytes']
if same_inputs:
    assert combined.hexdigest() == old['compressedSHA256'], 'Compressed payload changed while restaging'
manifest = {'schema': 1, 'id': 'base-memoria-'+archive_hash[:16], 'codec': 'zstd-zip',
            'windowLog': 29, 'archiveSHA256': archive_hash, 'compressedSHA256': combined.hexdigest(),
            'uncompressedBytes': sum(x['size'] for x in files), 'compressedBytes': sum(x['size'] for x in parts),
            'includesMoguri': any(x['path'].lower().startswith(('moguri/', 'mogurimain/')) for x in files), 'parts': parts, 'files': files, 'inputSignature': signature}
part = manifest_path.with_suffix('.json.partial')
part.write_text(json.dumps(manifest, separators=(',', ':'))+'\n')
part.replace(manifest_path)
for stale in output.glob('part-*.zst'):
    if stale.name not in {x['name'] for x in parts}:
        stale.unlink()
print(f"Ready: {manifest['compressedBytes']} compressed bytes, {manifest['uncompressedBytes']} extracted bytes.", flush=True)
