"""Prepare local T60 copies under target/cr07 without modifying the source library."""
import argparse
from hashlib import sha256
from pathlib import Path
import re
from urllib.parse import unquote

parser = argparse.ArgumentParser()
parser.add_argument("library", type=Path)
root = parser.parse_args().library.resolve(strict=True)
base = Path("target/cr07")
copies = base / "copies"
if copies.resolve().is_relative_to(root):
    parser.error("Choose a source outside the test workspace")
base.mkdir(parents=True, exist_ok=True)
manifest = {}
duplicates = []
missing = []


def copy(source):
    dest = copies / source.relative_to(root)
    if not dest.resolve().is_relative_to(copies.resolve()):
        raise ValueError(dest)
    dest.parent.mkdir(parents=True, exist_ok=True)
    data = source.read_bytes()
    if dest.exists():
        if dest.read_bytes() != data:
            raise ValueError(f"Sample changed, preserve the earlier baseline before rerunning: {dest}")
    else:
        dest.write_bytes(data)
    return dest


for file in sorted(root.rglob("*.md")):
    if set(file.parts) & {".git", "node_modules", "target", ".venv", "vendor"}:
        continue
    if not file.resolve().is_relative_to(root):
        continue
    raw = file.read_bytes()
    digest = sha256(raw).hexdigest()
    if digest in manifest:
        duplicates.append(file.relative_to(root).as_posix())
        continue
    manifest[digest] = copy(file).as_posix()
    for ref in re.findall(r"!\[.*?\]\(([^)]+)\)", raw.decode("utf-8-sig")):
        ref = unquote(ref.strip("<>"))
        if ":" in ref or ref.startswith(("/", "\\")):
            continue
        image = (file.parent / ref).resolve()
        if image.is_relative_to(root) and image.suffix.lower() in {".png", ".jpg", ".jpeg"}:
            if image.is_file():
                copy(image)
            else:
                missing.append(image.relative_to(root).as_posix())
    assert sha256(file.read_bytes()).hexdigest() == digest

(base / "manifest.tsv").write_text("".join(f"{k}\t{v}\n" for k, v in manifest.items()), encoding="utf8")
(base / "duplicates.txt").write_text("\n".join(duplicates), encoding="utf8")
(base / "missing.txt").write_text("\n".join(missing), encoding="utf8")
print(len(manifest), "distinct files,", len(duplicates), "duplicates,", len(missing), "missing images")
