// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace ocr {

// Premultiplied RGBA_8888 pixels, as delivered by android.graphics.Bitmap.
struct Image {
    const uint8_t* pixels;
    int width;
    int height;
    size_t stride;
    // What shows through transparent pixels, from 0 (black) to 1 (white), see pickBackdrop().
    float backdrop = 0;
};

struct Point {
    float x, y;
};

// Corners in reading direction: top left, top right, bottom right, bottom left.
struct Quad {
    Point p[4];
};

struct Line {
    std::string text; // UTF-8
    float confidence;
    Quad quad;
    // Middle of each character along the line, from 0 (left edge of the quad) to 1 (right edge).
    std::vector<float> positions;
};

// The weight buffers must stay valid until recognize() returns.
struct Models {
    std::string detParam;
    const uint8_t* detWeights;
    std::string recParam;
    const uint8_t* recWeights;
    std::string charset; // one character per line, in the order of the model's output classes
};

struct Options {
    int threads = 4;
    int maxTilePixels = 1600000;
    // Same result with less memory, but slower.
    bool saveMemory = false;
};

struct Timings {
    double detectMs = 0;
    double recognizeMs = 0;
    int lines = 0;
};

enum class Status { Ok, Cancelled, Failed };

// Text without a background of its own disappears on one of its own color. Tells what has to be behind the transparent
// pixels to make it stand out: 0 for black, 1 for white. Also 0 when no pixel is transparent.
float pickBackdrop(const Image& image);

// Lines come back unordered. isCancelled is polled from several threads. onFound gets the places that look like lines of
// text as soon as they are known, long before they are read. It is called once, on the calling thread. Short lines are
// missing there, and a few places turn out to hold no text.
Status recognize(const Image& image, const Models& models, const Options& options, const std::function<bool()>& isCancelled,
                 const std::function<void(const std::vector<Quad>&)>& onFound, std::vector<Line>& lines, Timings& timings);

} // namespace ocr
