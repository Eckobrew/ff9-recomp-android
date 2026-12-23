#!/usr/bin/env python3
"""Verify the personal APK, all payload parts and the preserved FFIX runtime."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
p = argparse.ArgumentParser(description=__doc__)
p.add_argument('apk', type=Path)
p.add_argument('--baseline', type=Path, default=ROOT/'out/bundled-build/ff9-before-bundled.apk')
p.add_argument('--package', default='com.ff9recomp')
p.add_argument('--runtime-only', action='store_true')
p.add_argument('--version-code', type=int, default=131)
p.add_argument('--report', type=Path, default=ROOT/'out/bundled-build/apk-verification.json')
a = p.parse_args()
tools = Path(os.environ.get('ANDROID_HOME', '/opt/android-sdk'))/'build-tools/35.0.0'
def certificate(apk):
    text = subprocess.check_output([str(tools/'apksigner'), 'verify', '--print-certs', str(apk)], text=True)
    match = re.search(r'certificate SHA-256 digest: ([0-9a-f]+)', text)
    assert match, 'No signing certificate'
    return match.group(1)
print("Verifying APK signature and signing identity.", flush=True)
cert = certificate(a.apk)
assert cert == certificate(a.baseline), 'Signing certificate changed from the existing APK'
subprocess.run([str(tools/'zipalign'), '-c', '-P', '16', '4', str(a.apk)], check=True)
info = subprocess.check_output([str(tools/'aapt'), 'dump', 'badging', str(a.apk)], text=True)
assert "name='"+a.package+"'" in info.splitlines()[0]
assert "versionCode='"+str(a.version_code)+"'" in info.splitlines()[0]
assert a.apk.stat().st_size < 2**32, 'APK exceeds classic ZIP limits'
if a.runtime_only:
    assert a.apk.stat().st_size < 128*1024*1024, 'Runtime APK has not shed the bundled payload space'
with a.apk.open('rb') as stream:
    stream.seek(-min(a.apk.stat().st_size, 65557+20), 2)
    tail = stream.read()
    end = tail.rfind(b'PK\x05\x06')
    assert end >= 0 and tail[max(0,end-20):end-16] != b'PK\x06\x07', 'ZIP64 APK is unsupported'
print("Verifying stored payload parts and runtime build inputs.", flush=True)
with zipfile.ZipFile(a.apk) as apk, zipfile.ZipFile(a.baseline) as old:
    manifest = None
    combined = hashlib.sha256()
    if a.runtime_only:
        assert not any(n.startswith('assets/bundled/') for n in apk.namelist()), 'Runtime APK still contains game data'
    else:
        manifest = json.loads(apk.read('assets/bundled/manifest.json'))
        assert manifest['schema'] == 1 and manifest['codec'] == 'zstd-zip'
        combined = hashlib.sha256()
        for part in manifest['parts']:
            name = 'assets/bundled/'+part['name']
            entry = apk.getinfo(name)
            assert entry.file_size == part['size'] and entry.compress_type == zipfile.ZIP_STORED
            digest = hashlib.sha256()
            with apk.open(entry) as data:
                while block := data.read(4*1024*1024):
                    digest.update(block); combined.update(block)
            assert digest.hexdigest() == part['sha256'], name
            print('Verified '+part['name'], flush=True)
        assert combined.hexdigest() == manifest['compressedSHA256']
    native = [n for n in apk.namelist() if n.startswith('lib/') and n.endswith('.so')]
    assert native and all(n.startswith('lib/arm64-v8a/') for n in native)
    preserved = True
    stripped = ROOT/'android/app/build/intermediates/stripped_native_libs/release/stripReleaseDebugSymbols/out/lib'
    for name in native:
        staged = stripped/name[4:]
        assert staged.is_file(), 'Missing native build input: '+name
        with apk.open(name) as data, staged.open('rb') as staged_data:
            actual = hashlib.file_digest(data, 'sha256').digest()
            assert actual == hashlib.file_digest(staged_data, 'sha256').digest(), name
        if name in old.namelist():
            with old.open(name) as previous:
                preserved = preserved and actual == hashlib.file_digest(previous, 'sha256').digest()
        else:
            preserved = False
    with apk.open('assets/runtime.zip') as data, (ROOT/'build/apk/assets/runtime.zip').open('rb') as staged:
        runtime_hash = hashlib.file_digest(data, 'sha256').digest()
        assert runtime_hash == hashlib.file_digest(staged, 'sha256').digest()
    with old.open('assets/runtime.zip') as previous:
        preserved = preserved and runtime_hash == hashlib.file_digest(previous, 'sha256').digest()

report = {'apk':str(a.apk), 'package':a.package, 'versionCode':a.version_code,'kind':'runtime' if a.runtime_only else 'full', 'apkSizeBytes':a.apk.stat().st_size,
          'headroomBytes':2**32-a.apk.stat().st_size,'payloadParts':len(manifest['parts']) if manifest else 0,
          'gameFiles':len(manifest['files']) if manifest else 0,'extractedGameBytes':manifest['uncompressedBytes'] if manifest else 0,
          'payloadSHA256':combined.hexdigest() if manifest else None,'signatureMatchesPrevious':True,'zipAlignmentVerified':True,
          'runtimeStagingVerified':True,'nativeRuntimePreserved':preserved,'allPayloadPartsVerified':True,'includesMoguri':manifest['includesMoguri'] if manifest else False}
a.report.write_text(json.dumps(report, indent=2)+'\n')
print(json.dumps(report, indent=2))
