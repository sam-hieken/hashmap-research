#!/usr/bin/env python3
"""Writes a copy of java.base.jmod with the classes of target/jdkpatch/classes replacing the JDK's own.

usage: image.py original/java.base.jmod classes-dir new/java.base.jmod
Standard library only.
"""
import pathlib
import re
import sys
import zipfile

original, classes, new = map(pathlib.Path, sys.argv[1:])
replaced = re.compile(r"classes/java/util/(Linked)?HashMap(\$[^/]*)?\.class")
new.parent.mkdir(parents=True, exist_ok=True)
with open(new, "wb") as out:
    out.write(original.read_bytes()[:4])  # the jmod magic number, in front of the zip
    with zipfile.ZipFile(original) as src, zipfile.ZipFile(out, "a", zipfile.ZIP_DEFLATED) as dst:
        for info in src.infolist():
            if not replaced.fullmatch(info.filename):
                dst.writestr(info, src.read(info))
        for f in sorted(classes.rglob("*.class")):
            dst.write(f, "classes/" + f.relative_to(classes).as_posix())
