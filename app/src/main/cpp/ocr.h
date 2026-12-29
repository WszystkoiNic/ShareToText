// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <future>
#include <memory>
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

struct Model {
    std::string param;
    // Kept for as long as the model is in use.
    std::shared_ptr<const uint8_t> weights;
};

struct Options {
    // Finding the text splits the work evenly and waits for the slowest thread. Reading does not, each thread takes the next
    // line when it is free.
    int findThreads = 4;
    // How many tiles of a big image may be searched at the same time, sharing those threads. Each takes 150 to 250 MB.
    int tilesAtOnce = 1;
    int readThreads = 4;
    int maxTilePixels = 1600000;
    // Same result with less memory, but slower.
    bool saveMemory = false;
};

struct Network;

struct Timings {
    double detectMs = 0;
    double recognizeMs = 0;
    int lines = 0;
};

enum class Status { Ok, Cancelled, Failed };

// Text without a background of its own disappears on one of its own color. Tells what has to be behind the transparent
// pixels to make it stand out: 0 for black, 1 for white. Also 0 when no pixel is transparent.
float pickBackdrop(const Image& image);

// Reads one image. Its models are loaded in the background from the moment it is created, so that they can be ready by the
// time the image is.
class Engine {
public:
    using Source = std::function<Model()>;

    // The sources are called on other threads. When they throw, recognize() does. The charset has one character per line,
    // in the order of the recognizer's output classes. The size is that of the image, only the speed depends on it.
    Engine(Source detector, Source recognizer, std::string charset, int width, int height, const Options& options);
    // Waits for models that are still being loaded.
    ~Engine();

    // To be called once. Lines come back unordered. isCancelled is polled from several threads. onFound gets the places that
    // look like lines of text as soon as they are known, long before they are read. It is called once, on the calling thread.
    // Short lines are missing there, and a few places turn out to hold no text.
    Status recognize(const Image& image, const std::function<bool()>& isCancelled,
                     const std::function<void(const std::vector<Quad>&)>& onFound, std::vector<Line>& lines, Timings& timings);

private:
    Options options;
    std::string charset;
    std::future<std::unique_ptr<Network>> detector, recognizer;
};

} // namespace ocr
