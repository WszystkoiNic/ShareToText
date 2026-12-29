#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Rebuilds app/src/main/assets/ocr from the original models. Needs curl, unzip, uv, cmake and a C++ compiler.
# usage: tools/models/build.sh work_dir [output_dir]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
work=$(mkdir -p "$1" && cd "$1" && pwd)
out=${2:-$here/../../app/src/main/assets/ocr}
mkdir -p "$out"

fetch() { # file sha256 url
    [ -f "$work/$1" ] || curl -fL --retry 3 -o "$work/$1" "$3"
    echo "$2  $work/$1" | sha256sum -c -
}
hf=https://huggingface.co/PaddlePaddle
det=$hf/PP-OCRv6_small_det_onnx/resolve/28fe5895c24fd108c19eb3e8479f4ab385fbfc62
rec=$hf/PP-OCRv6_small_rec_onnx/resolve/b8f84f0b80c529de40b4fbb3544b84fa7233a513
fetch det.onnx d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e $det/inference.onnx
fetch rec-full.onnx 5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634 $rec/inference.onnx
fetch rec-full.yml ab078671bb49f06228eadccd34f1bb501e157f7a047095ffb943ba81512c77d1 $rec/inference.yml
fetch pnnx.zip 6cfff631178e02e62542e72bf14e0045dfce62095bbc1f633176e9c0778ab8a6 \
    https://github.com/pnnx/pnnx/releases/download/20261020/pnnx-20261020-linux.zip
[ -d "$work/pnnx" ] || unzip -q "$work/pnnx.zip" -d "$work/pnnx"

uv run --no-project --with onnx==1.24.0 --with numpy==2.5.5 --with pyyaml==6.0.5 python "$here/prune.py" \
    "$work/rec-full.onnx" "$work/rec-full.yml" "$work/rec.onnx" "$out/charset.txt"

# Two input shapes make width and height dynamic. Weights are stored as fp16.
pnnx=$(echo "$work"/pnnx/*/pnnx)
cd "$work"
"$pnnx" det.onnx 'inputshape=[1,3,640,640]f32' 'inputshape2=[1,3,1280,960]f32' fp16=1 > det.log
"$pnnx" rec.onnx 'inputshape=[1,3,48,320]f32' 'inputshape2=[1,3,48,800]f32' fp16=1 > rec.log
# Not the detector: it would miss some lines.
uv run --no-project --with numpy==2.5.5 python "$here/compact.py" rec.ncnn.param rec.ncnn.bin rec.compact.bin

cmake -S "$here/../../app/src/main/cpp" -B "$work/pc" -DCMAKE_BUILD_TYPE=Release > cmake.log
cmake --build "$work/pc" --target ncnn2int8 --parallel 4 >> cmake.log
"$work/pc/ncnn2int8" det.ncnn.param det.ncnn.bin det.int8.param "$out/det.bin" "$here/det.table" 2> det.int8.log
"$work/pc/ncnn2int8" rec.ncnn.param rec.compact.bin rec.int8.param "$out/rec.bin" "$here/rec.table" 2> rec.int8.log
for model in det rec; do
    uv run --no-project python "$here/int8.py" "$model.ncnn.param" "$model.int8.param" "$out/$model.param"
done
(cd "$out" && sha256sum -- *)
