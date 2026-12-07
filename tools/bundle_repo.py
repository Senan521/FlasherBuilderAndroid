#!/usr/bin/env python3
"""Flasher_Builder deposunun cihazda build için gereken kısmını app/src/main/assets/repo.zip olarak paketler.

Kullanım:
    python3 tools/bundle_repo.py                                   # koaaN/Flasher_Builder main
    python3 tools/bundle_repo.py --repo https://github.com/Senan521/Flasher_Builder.git --ref main
    python3 tools/bundle_repo.py --repo /yerel/klasör              # yerel kopya

x86 Linux/Windows araçları (lpmake/, otaripper/) ve masaüstü arayüzü dahil edilmez; cihazda arm64 sürümleri kullanılır.
"""
import argparse
import hashlib
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

INCLUDE_DIRS = ['flasher_builder', 'scripts', 'build_scripts', 'build_tools_assets', 'flasher_scripts',
                'Platform-Tools', 'bloat', 'otaripper', 'lpmake']
INCLUDE_FILES = ['.github/workflows/build_tools.yml', 'THIRD-PARTY-NOTICES.md', 'LICENSE', 'LICENSE.md']
EXCLUDE_NAMES = {'gui.py', 'updates.py', '__pycache__', '.git', '.DS_Store'}
# normalize_assets() otaripper/ ve lpmake/ klasörlerini kopyalar; klasörler kalır, x86 binary'leri çıkarılır.
HOST_BINARIES = {'otaripper', 'otaripper.exe', 'lpmake', 'lpmake.exe'}


def git(*args, cwd=None):
    return subprocess.run(['git', *args], cwd=cwd, check=True, capture_output=True, text=True).stdout.strip()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--repo', default='https://github.com/koaaN/Flasher_Builder.git')
    parser.add_argument('--ref', default='main')
    parser.add_argument('--out', default=str(Path(__file__).resolve().parent.parent / 'app/src/main/assets/repo.zip'))
    args = parser.parse_args()

    with tempfile.TemporaryDirectory() as tmp:
        if Path(args.repo).is_dir():
            root = Path(args.repo).resolve()
        else:
            root = Path(tmp) / 'src'
            subprocess.run(['git', 'clone', '--depth', '1', '--branch', args.ref, args.repo, str(root)], check=True)
        try:
            version = git('rev-parse', 'HEAD', cwd=root)
        except (subprocess.CalledProcessError, FileNotFoundError):
            version = 'local'

        out = Path(args.out)
        out.parent.mkdir(parents=True, exist_ok=True)
        count = 0
        seen = {}      # sha256 -> ilk eklenen yol
        dedup = []     # (tekrar eden yol, asıl yol): uygulama ilk açılışta kopyalayarak geri kurar
        with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            def add(path):
                nonlocal count
                rel = path.relative_to(root).as_posix()
                if path.stat().st_size >= 4096 and '\t' not in rel and '\n' not in rel:
                    digest = hashlib.sha256(path.read_bytes()).hexdigest()
                    if digest in seen:
                        dedup.append((rel, seen[digest]))
                        count += 1
                        return
                    seen[digest] = rel
                z.write(path, rel)
                count += 1
            for name in INCLUDE_DIRS:
                base = root / name
                if not base.is_dir():
                    sys.exit(f'Eksik klasör: {name} (depo yapısı değişmiş olabilir)')
                for path in sorted(base.rglob('*')):
                    if not path.is_file() or path.is_symlink() or (set(path.parts) & EXCLUDE_NAMES):
                        continue
                    if name in ('otaripper', 'lpmake') and path.name in HOST_BINARIES:
                        continue
                    add(path)
            for name in INCLUDE_FILES:
                if (root / name).is_file():
                    add(root / name)
            if not (root / '.github/workflows/build_tools.yml').is_file():
                sys.exit('build_tools.yml bulunamadı: Catalog bu dosyayı okur.')
            z.writestr('REPO_VERSION', version + '\n')
            # En sonda yazılır; RepoBundle.kt okuyup tekrar eden dosyaları kopyalar.
            z.writestr('DEDUP.txt', ''.join(f'{d}\t{s}\n' for d, s in dedup))
    print(f'{out}: {count} dosya, {out.stat().st_size / 1e6:.1f} MB, sürüm {version[:12]}')


if __name__ == '__main__':
    main()
