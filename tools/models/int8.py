# SPDX-License-Identifier: GPL-3.0-or-later
"""Marks the layers that ncnn2int8 has turned into 8-bit integers in the .param file the model had before.

The .param file that ncnn2int8 writes itself cannot be used: it leaves out settings of the Reshape layers, so that the
network computes the wrong sizes.

usage: int8.py before.param ncnn2int8.param out.param
"""
import sys

# The setting that tells ncnn which layers hold integers.
KEYS = {"Convolution": "8=", "Gemm": "18="}

before, after = (open(path).read().split("\n") for path in sys.argv[1:3])
assert len(before) == len(after)
lines = []
for old, new in zip(before, after):
    assert old.split()[:2] == new.split()[:2]
    key = KEYS.get(old.split()[0]) if old else None
    marks = [item for item in new.split()[4:] if key and item.startswith(key)]
    assert not any(item.startswith(key) for item in old.split()[4:] if marks)
    lines.append(" ".join([old, *marks]))
with open(sys.argv[3], "w") as out:
    out.write("\n".join(lines))
