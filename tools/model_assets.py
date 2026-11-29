"""Create independently verifiable GitHub Release assets from a converted MuseTalk pack."""
import argparse
import hashlib
import json
import pathlib
import re
import zipfile

CHUNK = 256 * 1024 * 1024
BLOCK = 1024 * 1024


def package(archive, destination):
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive) as source:
        manifest = json.loads(source.read("manifest.json"))
        if manifest["schema"] != 1 or manifest["engine"] != "musetalk15":
            raise ValueError("Unsupported pack")
        output = dict(manifest, modules={}, bytes=0)
        for name, expected in sorted(manifest["files"].items()):
            if not re.fullmatch(r"(?:mel\.bin|(?:audio|encode|predict|decode)\.onnx(?:\.data)?)", name):
                raise ValueError(name)
            pieces = []
            digest = hashlib.sha256()
            with source.open(name) as entry:
                while first := entry.read(BLOCK):
                    piece = hashlib.sha256()
                    length = 0
                    temp = destination / "writing"
                    with temp.open("wb") as target:
                        data = first
                        while data:
                            target.write(data)
                            digest.update(data)
                            piece.update(data)
                            length += len(data)
                            if length == CHUNK:
                                break
                            data = entry.read(min(BLOCK, CHUNK - length))
                    asset = piece.hexdigest()
                    temp.replace(destination / asset)
                    pieces.append({"sha256": asset, "bytes": length})
                    output["bytes"] += length
            if digest.hexdigest() != expected or not pieces:
                raise ValueError("Incorrect member " + name)
            output["modules"][name] = pieces
    (destination / "components.json").write_text(json.dumps(output, sort_keys=True, indent=2) + "\n")
    return output


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("archive", type=pathlib.Path)
    p.add_argument("destination", type=pathlib.Path)
    a = p.parse_args()
    package(a.archive, a.destination)
