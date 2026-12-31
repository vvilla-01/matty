#!/usr/bin/env python3
"""Lists the sums in gradle/verification-metadata.xml that no build needs any more.

Run it from the repository's folder after the command that writes the sums (docs/BUILDING.md), with the
Gradle folder that command was given, which has to have been empty: what is not in it was not downloaded, and
belongs to a version Matty has left. A plain build downloads less, so its folder won't do.

    tools/libraries/unused-sums.py <Gradle folder>         # says which
    tools/libraries/unused-sums.py <Gradle folder> fix     # and takes them out
"""
import hashlib
import pathlib
import re
import sys

SUMS = pathlib.Path("gradle/verification-metadata.xml")
COMPONENT = re.compile(r' *<component group="([^"]+)" name="([^"]+)" version="([^"]+)">.*?</component>\n', re.DOTALL)
ARTIFACT = re.compile(r'<artifact name="([^"]+)">\s*<sha256 value="([0-9a-f]+)"')


def main():
    if len(sys.argv) not in (2, 3) or sys.argv[2:] not in ([], ["fix"]):
        sys.exit(__doc__)
    folder = pathlib.Path(sys.argv[1], "caches/modules-2/files-2.1")
    # group/name/version/<sha1>/file
    downloaded = {(*path.relative_to(folder).parts[:3], path.name): path for path in folder.glob("*/*/*/*/*")}
    if not downloaded:
        sys.exit(f"nothing was downloaded to {folder}")
    unused, wrong = [], []

    def look(component):
        library = component.group(1, 2, 3)
        needed = False
        for name, recorded in ARTIFACT.findall(component.group()):
            path = downloaded.get((*library, name))
            if path is None:
                continue
            needed = True
            if hashlib.sha256(path.read_bytes()).hexdigest() != recorded:
                wrong.append(f"{':'.join(library)} {name}")
        if needed:
            return component.group()
        unused.append(":".join(library))
        return ""

    kept = COMPONENT.sub(look, SUMS.read_text(encoding="utf-8"))
    print(*unused, f"{len(unused)} unused, of {len(downloaded)} files downloaded", sep="\n")
    if wrong:
        sys.exit("\n".join(["These are not what is recorded:", *wrong]))
    if sys.argv[2:]:
        SUMS.write_text(kept, encoding="utf-8")


if __name__ == "__main__":
    main()
