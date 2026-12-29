# OCR models

The files in `app/src/main/assets/ocr` are data (network structure, weights, character list), not programs.
`build.sh` recreates them byte for byte from the original models:

    tools/models/build.sh /tmp/models

| File | Origin | License |
|---|---|---|
| `det.*` | [PP-OCRv6_small_det](https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx), PaddlePaddle authors | Apache-2.0 |
| `rec.*`, `charset.txt` | [PP-OCRv6_small_rec](https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx), PaddlePaddle authors | Apache-2.0 |

Changes made to the originals:

- The recognizer's output layer keeps 777 Latin letters, digits and symbols out of 18708 characters.
- Both models are converted from ONNX to [ncnn](https://github.com/Tencent/ncnn) format with
  [pnnx](https://github.com/pnnx/pnnx) 20261020, weights rounded to 16 bit floats.
- `compact.py` then stores every weight of the recognizer in one byte, as a position in a table of 256 values that each
  layer has of its own. That halves the file without more reading errors. ncnn turns the weights back into floats when it
  loads the model, so the speed stays the same.
- `ncnn2int8` from the ncnn submodule turns the 1x1 convolutions of both models and the matrix layers of the recognizer into
  8-bit integers, which phones compute faster. Everything else stays in floats: a detector with nothing but integers was not
  faster and took 250 MB more memory. `int8.py` then marks these layers in the `.param` files.
- That needs to know how large the numbers in each layer get. `det.table` and `rec.table` hold this, measured with
  `ncnn2table` (`method=aciq`) on 30 images: screenshots, photos of print and generated pages. The images are private, so they
  are not here. Tested on images that were not used for measuring, the models make about as many mistakes as before (3.0% of the characters, 2.9% before).

ncnn itself (BSD 3-Clause) is built from source, see the `third_party/ncnn` submodule.

## Measuring accuracy on a PC

The native code also builds as a command line tool:

    cmake -S app/src/main/cpp -B build/pc -G Ninja -DCMAKE_BUILD_TYPE=Release
    ninja -C build/pc ocr_cli geometry_test
    build/pc/geometry_test
    echo "image.rgba 1080 2400" | build/pc/ocr_cli app/src/main/assets/ocr 4 1600000
