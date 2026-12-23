#!/usr/bin/env python3
"""Makes app/src/main/assets/emoji.list: which characters together are one emoji.

AndroidX's emoji library reads its list from a font. The font it brings for that
(androidx.emoji2:emoji2-bundled) is over 10 MB, and Matty draws emoji with the phone's own.
So only the list is taken out of it: the font's `meta` table, behind the header of a font
that holds nothing else. Run it again when the emoji2 version in app/build.gradle.kts changes.

usage: make-emoji-list.py <emoji2-bundled-VERSION.aar> <emoji.list>
"""
import io
import struct
import sys
import zipfile

if len(sys.argv) != 3:
    sys.exit(__doc__)
with zipfile.ZipFile(sys.argv[1]) as aar:
    font = io.BytesIO(aar.read("assets/NotoColorEmojiCompat.ttf")).getvalue()
tables = struct.unpack_from(">H", font, 4)[0]
for i in range(tables):
    tag, checksum, offset, length = struct.unpack_from(">4sLLL", font, 12 + 16 * i)
    if tag == b"meta":
        break
else:
    sys.exit("no meta table in this font")
header = struct.pack(">LHHHH", 0x00010000, 1, 16, 0, 0)
record = struct.pack(">4sLLL", b"meta", checksum, 28, length)
with open(sys.argv[2], "wb") as out:
    out.write(header + record + font[offset:offset + length])
