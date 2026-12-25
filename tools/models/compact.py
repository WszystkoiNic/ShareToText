# SPDX-License-Identifier: GPL-3.0-or-later
"""Stores the weights of an ncnn model in one byte each instead of two.

Every big layer gets a table of the 256 values that describe its weights best, and each weight becomes a position in
that table. ncnn reads this format by itself and turns it back into ordinary numbers when it loads the model, so only
the file gets smaller. Reading an image takes as long as before.

usage: compact.py model.param model.bin out.bin
"""
import sys

import numpy as np

FP16 = b"\x47\x6b\x30\x01"  # how ncnn marks a block of 16-bit weights
TABLE = b"\x01\x00\x00\x00"  # any other tag means a table of 256 floats, then one byte per weight
MIN_WEIGHTS = 4096  # below that the table costs more than it saves


def blocks(layer, p):
    """How many numbers each block of a layer holds, and whether the block starts with a tag."""
    number = lambda key: int(p.get(key, 0))
    if layer in ("Convolution", "ConvolutionDepthWise", "Deconvolution"):
        return [(number(6), True)] + [(number(0), False)] * number(5)
    if layer == "InnerProduct":
        return [(number(2), True)] + [(number(0), False)] * number(1)
    if layer == "LayerNorm":
        return [(number(0), False)] * 2
    if layer == "Gemm":
        return [(number(8) * number(9), True), (number(8), True)]
    if layer == "MultiHeadAttention":
        return [(number(0) ** 2, True), (number(0), False)] * 4
    return []


def best_table(weights, rounds=60):
    """The 256 values with the smallest squared error: k-means, which is simple for sorted numbers."""
    ordered = np.sort(weights.astype(np.float64))
    total = np.concatenate([[0], np.cumsum(ordered)])
    # Half of the values follow the weights, the other half covers the rare large ones.
    table = np.sort(np.concatenate([np.quantile(ordered, np.linspace(0, 1, 128)), np.linspace(ordered[0], ordered[-1], 128)]))
    for _ in range(rounds):
        cuts = np.concatenate([[0], np.searchsorted(ordered, (table[1:] + table[:-1]) / 2), [len(ordered)]])
        count = np.diff(cuts)
        used = count > 0
        table[used] = np.diff(total[cuts])[used] / count[used]
        table.sort()
    return table.astype("<f4")


param, source, target = sys.argv[1:]
data = open(source, "rb").read()
out, offset, worst = [], 0, (np.inf, "")
for line in open(param, encoding="utf-8").read().splitlines()[2:]:
    layer, name, inputs, outputs, *rest = line.split()
    params = {int(key): value for key, value in (item.split("=", 1) for item in rest[int(inputs) + int(outputs):])}
    for count, tagged in blocks(layer, params):
        if not tagged:
            size = 4 * count
        else:
            assert data[offset:offset + 4] == FP16, f"{name}: expected 16-bit weights"
            size = 4 + (2 * count + 3) // 4 * 4
        block = data[offset:offset + size]
        offset += size
        if tagged and count >= MIN_WEIGHTS:
            weights = np.frombuffer(block, "<f2", count, 4).astype(np.float32)
            table = best_table(weights)
            index = np.searchsorted((table[1:] + table[:-1]) / 2, weights).astype(np.uint8)
            quality = 10 * np.log10(np.square(weights, dtype=np.float64).sum() / np.square(table[index] - weights, dtype=np.float64).sum())
            worst = min(worst, (quality, name))
            block = TABLE + table.tobytes() + index.tobytes() + bytes(-count % 4)
        out.append(block)
assert offset == len(data), "the weights do not match the .param file"
with open(target, "wb") as f:
    f.write(b"".join(out))
print(f"{source}: {len(data)} -> {sum(map(len, out))} bytes, least exact layer: {worst[1]} with {worst[0]:.1f} dB")
