# SPDX-License-Identifier: GPL-3.0-or-later
"""Cuts the PP-OCRv6 recognizer down to Latin script.

The last layer has one output per character, 18708 in the original. Keeping only the columns
of the characters below changes nothing for them and makes the model 40% smaller.

usage: prune.py inference.onnx inference.yml out.onnx charset.txt
"""
import sys

import numpy as np
import onnx
import yaml
from onnx import numpy_helper

SYMBOLS = "≈≠≤≥∞√−∑•●■□▪★☆✓✔✕"


def keep(char):
    if len(char) != 1:
        return False
    code = ord(char)
    return (
        code < 0x250  # Latin up to Extended-B
        or 0x1E00 <= code < 0x1F00  # Latin Extended Additional
        or 0x2010 <= code < 0x20D0  # punctuation, super- and subscripts, currencies
        or 0x2100 <= code < 0x2200  # letterlike symbols, number forms, arrows
        or char in SYMBOLS
    )


source, config, target, charset = sys.argv[1:]
with open(config, encoding="utf-8") as f:
    chars = [str(c) for c in yaml.safe_load(f)["PostProcess"]["character_dict"]]
kept = [i for i, c in enumerate(chars) if keep(c)]
# Class 0 is the CTC blank, the class after the last character is the space.
classes = np.array([0] + [i + 1 for i in kept] + [len(chars) + 1])

model = onnx.load(source)
for tensor in model.graph.initializer:
    if tensor.name == "linear_8.w_0":
        tensor.CopyFrom(numpy_helper.from_array(numpy_helper.to_array(tensor)[:, classes].copy(), tensor.name))
    elif tensor.name == "linear_8.b_0":
        tensor.CopyFrom(numpy_helper.from_array(numpy_helper.to_array(tensor)[classes].copy(), tensor.name))
for output in model.graph.output:
    output.type.tensor_type.shape.dim[-1].dim_value = len(classes)
del model.graph.value_info[:]
onnx.save(model, target)
with open(charset, "w", encoding="utf-8") as f:
    f.write("\n".join(chars[i] for i in kept))
print(f"{len(chars)} -> {len(kept)} characters")
