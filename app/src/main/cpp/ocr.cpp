// SPDX-License-Identifier: GPL-3.0-or-later
// PP-OCR pipeline: text detection -> straightened line crops -> CTC recognition.
#include "ocr.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <numeric>
#include <thread>
#include <utility>

#include <unistd.h>

#include "cpu.h"
#include "datareader.h"
#include "geometry.h"
#include "net.h"

namespace ocr {

struct Network {
    Model model; // the net points into its weights
    ncnn::Net net;
};

namespace {

// Long side of the image as seen by the detector. Smaller is faster but loses small print.
constexpr float DETECTOR_LONG_SIDE = 2240;
// Long screenshots are not squeezed below this width.
constexpr float DETECTOR_MIN_SHORT_SIDE = 995;
// The part of that resolution that is enough for a first look. Text in screenshots and on signs is big enough for it.
constexpr float GLANCE = 640 / DETECTOR_LONG_SIDE;
constexpr int DETECTOR_STRIDE = 32;
// Thinner images hold no readable text, but padded to the detector's stride they could take a huge amount of memory.
constexpr int MIN_IMAGE_SIDE = 16;
constexpr int TILE_OVERLAP = 128;

constexpr int LINE_HEIGHT = 48;
constexpr int MAX_LINE_WIDTH = 6400;
// Unsure lines are read again stretched: condensed letters need more recognition steps.
constexpr float RETRY_BELOW = 0.93f;
constexpr float RETRY_STRETCH = 1.5f;
// Letters made of dots look like rows of zeros until the dots run together. In pixels of the recognizer's input.
constexpr float DOTS_BLUR = 1.8f;
// How much of the contrast is left after that. Dots fade more than solid shapes, and a blurred icon can look like a letter.
// On the test images letters keep up to 0.69 and icons 0.73 or more.
constexpr float DOTS_FADE = 0.7f;

// Icons and textures tend to be read as one to three unsure letters, so short text has to be surer.
// On the test images these limits drop all such noise and practically no real text.
constexpr float MIN_CONFIDENCE = 0.5f;
constexpr float MIN_CONFIDENCE_SHORT = 0.9f;
constexpr int SHORT_TEXT = 3;

double now() {
    using namespace std::chrono;
    return duration<double, std::milli>(steady_clock::now().time_since_epoch()).count();
}

// Futures rather than threads: an exception in one of them reaches the caller instead of ending the process.
void onThreads(int count, const std::function<void()>& work) {
    std::vector<std::future<void>> workers;
    for (int i = 0; i < count; i++) workers.push_back(std::async(std::launch::async, work));
    for (auto& worker : workers) worker.get();
}

// OpenMP shuts down when the last thread that has used it ends, and the version in the NDK (LLVM 19) aborts the process when
// it is started again after that, so the second image would crash the app. One thread that sleeps forever prevents it.
void keepOpenMpRunning() {
    static const bool running = [] {
        auto started = std::make_shared<std::promise<void>>();
        auto isStarted = started->get_future();
        std::thread([started] {
            ncnn::set_omp_num_threads(1); // any call will do, it makes the thread known to OpenMP
            started->set_value();
            for (;;) pause();
        }).detach();
        isStarted.wait();
        return true;
    }();
    (void)running;
}

// Models expect BGR.
inline void readBgr(const uint8_t* p, float backdrop, float weight, float* bgr) {
    float behind = backdrop * (255 - p[3]);
    bgr[0] += weight * (p[2] + behind);
    bgr[1] += weight * (p[1] + behind);
    bgr[2] += weight * (p[0] + behind);
}

// Which source pixels, and how much of each, make up one target pixel when shrinking.
struct Span {
    int first;
    std::vector<float> weights;
};

std::vector<Span> spans(int source, int target, int from, int count) {
    double scale = (double)source / target;
    std::vector<Span> result(count);
    for (int i = 0; i < count; i++) {
        double a = (from + i) * scale, b = std::min<double>(source, a + scale);
        Span& span = result[i];
        span.first = std::min(source - 1, (int)a);
        for (int s = span.first; s < b && s < source; s++) {
            double part = std::min(b, s + 1.0) - std::max(a, (double)s);
            if (part > 1e-6) span.weights.push_back((float)(part / (b - a)));
            else if (span.weights.empty()) span.first++;
        }
    }
    return result;
}

// Shrinks the image to mapWidth x mapHeight and returns the tile at (x, y) as normalized detector input.
ncnn::Mat detectorInput(const Image& image, int mapWidth, int mapHeight, int x, int y, int width, int height, int threads) {
    static constexpr float MEAN[3] = {0.485f * 255, 0.456f * 255, 0.406f * 255};
    static constexpr float STD[3] = {0.229f * 255, 0.224f * 255, 0.225f * 255};
    constexpr int ROWS_AT_ONCE = 32;
    std::vector<Span> columns = spans(image.width, mapWidth, x, width), rows = spans(image.height, mapHeight, y, height);
    ncnn::Mat input(width, height, 3);
    if (input.empty()) return input;
    int left = columns.front().first, right = columns.back().first + (int)columns.back().weights.size();
    auto shrinkRow = [&](int ty, std::vector<float>& sum) {
        // Whole rows are added up before columns, because that is what processors are fastest at.
        std::fill(sum.begin(), sum.end(), 0.f);
        for (size_t i = 0; i < rows[ty].weights.size(); i++) {
            const uint8_t* from = image.pixels + (rows[ty].first + i) * image.stride + 4 * (size_t)left;
            float weight = rows[ty].weights[i];
            float* to = sum.data();
            for (size_t k = 0, count = sum.size(); k < count; k++) to[k] += weight * from[k];
        }
        float* out[3] = {input.channel(0).row(ty), input.channel(1).row(ty), input.channel(2).row(ty)};
        for (int tx = 0; tx < width; tx++) {
            float rgba[4] = {0, 0, 0, 0};
            const float* p = &sum[4 * (size_t)(columns[tx].first - left)];
            for (float weight : columns[tx].weights) {
                for (int c = 0; c < 4; c++) rgba[c] += weight * p[c];
                p += 4;
            }
            float behind = image.backdrop * (255 - rgba[3]);
            // Models expect BGR.
            for (int c = 0; c < 3; c++) out[c][tx] = (rgba[2 - c] + behind - MEAN[c]) / STD[c];
        }
    };
    std::atomic<int> next{0};
    onThreads(threads, [&] {
        std::vector<float> sum(4 * (size_t)(right - left));
        for (int first; (first = next.fetch_add(ROWS_AT_ONCE)) < height;) {
            for (int ty = first; ty < std::min(height, first + ROWS_AT_ONCE); ty++) shrinkRow(ty, sum);
        }
    });
    return input;
}

int roundToStride(float v) {
    return std::max(1, (int)std::lround(v / DETECTOR_STRIDE)) * DETECTOR_STRIDE;
}

// Length of equal overlapping tiles that cover `total` with as few of them as possible.
int tileLength(int total, int longest) {
    for (int count = 1;; count++) {
        int length = (total + (count - 1) * TILE_OVERLAP + count - 1) / count;
        length = (length + DETECTOR_STRIDE - 1) / DETECTOR_STRIDE * DETECTOR_STRIDE;
        if (length <= longest) return length;
    }
}

// How an image goes through the detector, which needs hundreds of bytes of memory per pixel: big ones in overlapping tiles.
struct Tiling {
    // A tile starts at `start` along the longer side. Its result is used between `from` and `to`.
    struct Tile {
        int start, from, to;
    };
    int width, height; // of the whole image as the detector sees it
    bool tall;
    int length; // of each tile, across the image they are as wide as it is
    std::vector<Tile> tiles;
};

// The resolution is a part of the usual one, from 0 to 1.
Tiling cutIntoTiles(int imageWidth, int imageHeight, float resolution, int maxTilePixels) {
    float longSide = std::max(imageWidth, imageHeight), shortSide = std::min(imageWidth, imageHeight);
    float scale = std::min(1.f, resolution * std::max(DETECTOR_LONG_SIDE / longSide, DETECTOR_MIN_SHORT_SIDE / shortSide));
    Tiling tiling;
    tiling.width = roundToStride(imageWidth * scale);
    tiling.height = roundToStride(imageHeight * scale);
    tiling.tall = tiling.height >= tiling.width;
    int total = std::max(tiling.width, tiling.height), across = std::min(tiling.width, tiling.height);
    tiling.length = tileLength(total, std::max(maxTilePixels / across, 2 * TILE_OVERLAP));
    for (int start = 0, done = 0; done < total; start += tiling.length - TILE_OVERLAP) {
        start = std::min(start, total - tiling.length);
        int end = start + tiling.length == total ? total : start + tiling.length - TILE_OVERLAP / 2;
        tiling.tiles.push_back({start, done, end});
        done = end;
    }
    return tiling;
}

Status detect(const Image& image, float resolution, const ncnn::Net& net, const Options& options,
              const std::function<bool()>& isCancelled, std::vector<Quad>& boxes) {
    const Tiling tiling = cutIntoTiles(image.width, image.height, resolution, options.maxTilePixels);
    const int width = tiling.width, height = tiling.height;
    const bool tall = tiling.tall;
    // Tiles are joined as probability maps, not as boxes: a line that crosses a seam stays in one piece.
    std::vector<uint8_t> map((size_t)width * height);
    std::atomic<size_t> next{0};
    std::atomic<bool> failed{false};
    auto findIn = [&](const Tiling::Tile& tile, ncnn::PoolAllocator& blobs, ncnn::PoolAllocator& workspace) {
        int x = tall ? 0 : tile.start, y = tall ? tile.start : 0, w = tall ? width : tiling.length, h = tall ? tiling.length : height;
        ncnn::Extractor extractor = net.create_extractor();
        extractor.set_blob_allocator(&blobs);
        extractor.set_workspace_allocator(&workspace);
        ncnn::Mat output;
        {
            ncnn::Mat input = detectorInput(image, width, height, x, y, w, h, options.findThreads);
            if (input.empty() || extractor.input("in0", input) != 0) return false;
        }
        if (extractor.extract("out0", output) != 0 || output.w != w || output.h != h) return false;
        int left = tall ? 0 : tile.from, right = tall ? width : tile.to, top = tall ? tile.from : 0, bottom = tall ? tile.to : height;
        for (int my = top; my < bottom; my++) {
            const float* from = output.channel(0).row(my - y);
            uint8_t* to = map.data() + (size_t)my * width;
            for (int mx = left; mx < right; mx++) to[mx] = (uint8_t)std::lround(std::clamp(from[mx - x], 0.f, 1.f) * 255);
        }
        return true;
    };
    onThreads(std::min(options.tilesAtOnce, (int)tiling.tiles.size()), [&] {
        try {
            ncnn::PoolAllocator blobs, workspace;
            for (size_t i; !failed && !isCancelled() && (i = next++) < tiling.tiles.size();) {
                if (!findIn(tiling.tiles[i], blobs, workspace)) failed = true;
            }
        } catch (...) {
            failed = true; // stops the other threads
            throw;
        }
    });
    if (isCancelled()) return Status::Cancelled;
    if (failed) return Status::Failed;

    boxes = findTextBoxes(map, width, height);
    float sx = (float)image.width / width, sy = (float)image.height / height;
    for (Quad& box : boxes) {
        for (Point& p : box.p) p = {(p.x + 0.5f) * sx - 0.5f, (p.y + 0.5f) * sy - 0.5f};
    }
    return Status::Ok;
}

float distance(Point a, Point b) {
    return std::hypot(a.x - b.x, a.y - b.y);
}

void sampleBilinear(const Image& image, float x, float y, float weight, float* bgr) {
    x = std::clamp(x, 0.f, image.width - 1.f);
    y = std::clamp(y, 0.f, image.height - 1.f);
    int x0 = (int)x, y0 = (int)y, x1 = std::min(x0 + 1, image.width - 1), y1 = std::min(y0 + 1, image.height - 1);
    float fx = x - x0, fy = y - y0;
    const uint8_t *top = image.pixels + y0 * image.stride, *bottom = image.pixels + y1 * image.stride;
    readBgr(top + 4 * (size_t)x0, image.backdrop, weight * (1 - fx) * (1 - fy), bgr);
    readBgr(top + 4 * (size_t)x1, image.backdrop, weight * fx * (1 - fy), bgr);
    readBgr(bottom + 4 * (size_t)x0, image.backdrop, weight * (1 - fx) * fy, bgr);
    readBgr(bottom + 4 * (size_t)x1, image.backdrop, weight * fx * fy, bgr);
}

// Straightens the quad into a line of the recognizer's fixed height.
ncnn::Mat recognizerInput(const Image& image, const Quad& quad, int width, int paddedWidth) {
    ncnn::Mat input(paddedWidth, LINE_HEIGHT, 3);
    if (input.empty()) return input;
    input.fill(0.f);
    // Averaging several samples per pixel keeps thin strokes of large text.
    int nx = std::clamp((int)std::ceil(distance(quad.p[0], quad.p[1]) / width), 1, 8);
    int ny = std::clamp((int)std::ceil(distance(quad.p[0], quad.p[3]) / LINE_HEIGHT), 1, 8);
    Point o = quad.p[0], u{quad.p[1].x - o.x, quad.p[1].y - o.y}, v{quad.p[3].x - o.x, quad.p[3].y - o.y};
    float weight = 1.f / (nx * ny);
    for (int y = 0; y < LINE_HEIGHT; y++) {
        float* rows[3] = {input.channel(0).row(y), input.channel(1).row(y), input.channel(2).row(y)};
        for (int x = 0; x < width; x++) {
            float bgr[3] = {0, 0, 0};
            for (int j = 0; j < ny; j++) {
                float t = (y + (j + 0.5f) / ny) / LINE_HEIGHT;
                for (int i = 0; i < nx; i++) {
                    float s = (x + (i + 0.5f) / nx) / width;
                    sampleBilinear(image, o.x + s * u.x + t * v.x, o.y + s * u.y + t * v.y, weight, bgr);
                }
            }
            for (int c = 0; c < 3; c++) rows[c][x] = bgr[c] / 127.5f - 1;
        }
    }
    return input;
}

// How long a line is compared to its height, which decides how long reading it takes.
float elongation(const Quad& quad) {
    float a = distance(quad.p[0], quad.p[1]), b = distance(quad.p[0], quad.p[3]);
    return std::max(a, b) / std::max(1.f, std::min(a, b));
}

struct Reading {
    std::string text;
    float confidence = 0;
    std::vector<float> positions;
};

bool isText(const Line& line) {
    // Counts characters, not bytes: UTF-8 continuation bytes start with the bits 10.
    auto letters = std::count_if(line.text.begin(), line.text.end(), [](char c) { return c != ' ' && (c & 0xC0) != 0x80; });
    return letters > 0 && line.confidence >= (letters <= SHORT_TEXT ? MIN_CONFIDENCE_SHORT : MIN_CONFIDENCE);
}

// How much the brightness varies in the first columns of a picture.
double contrast(const ncnn::Mat& picture, int width) {
    double sum = 0, squares = 0, count = (double)width * picture.h;
    for (int y = 0; y < picture.h; y++) {
        const float* green = picture.channel(1).row(y);
        for (int x = 0; x < width; x++) {
            sum += green[x];
            squares += (double)green[x] * green[x];
        }
    }
    return squares / count - (sum / count) * (sum / count);
}

// Blurs a picture with a bell curve, first along the rows and then along the columns.
void blur(ncnn::Mat& picture, float sigma) {
    const int reach = (int)std::ceil(3 * sigma), width = picture.w, height = picture.h;
    std::vector<float> weights(reach + 1);
    float sum = 0;
    for (int i = 0; i <= reach; i++) sum += (i ? 2 : 1) * (weights[i] = std::exp(-i * i / (2 * sigma * sigma)));
    for (float& weight : weights) weight /= sum;
    std::vector<float> rows((size_t)width * height);
    for (int c = 0; c < picture.c; c++) {
        ncnn::Mat channel = picture.channel(c);
        for (int y = 0; y < height; y++) {
            const float* from = channel.row(y);
            for (int x = 0; x < width; x++) {
                float& to = rows[(size_t)y * width + x] = weights[0] * from[x];
                for (int i = 1; i <= reach; i++) to += weights[i] * (from[std::max(x - i, 0)] + from[std::min(x + i, width - 1)]);
            }
        }
        for (int y = 0; y < height; y++) {
            float* to = channel.row(y);
            const float* from = &rows[(size_t)y * width];
            for (int x = 0; x < width; x++) to[x] = weights[0] * from[x];
            for (int i = 1; i <= reach; i++) {
                const float *above = &rows[(size_t)std::max(y - i, 0) * width], *below = &rows[(size_t)std::min(y + i, height - 1) * width];
                for (int x = 0; x < width; x++) to[x] += weights[i] * (above[x] + below[x]);
            }
        }
    }
}

class LineReader {
public:
    LineReader(const Image& image, const ncnn::Net& net, const std::vector<std::string>& classes)
        : image(image), net(net), classes(classes) {}

    // Returns false when the network fails.
    bool read(const Quad& quad, Line& line) {
        float width = std::max(distance(quad.p[0], quad.p[1]), distance(quad.p[3], quad.p[2]));
        float height = std::max(distance(quad.p[0], quad.p[3]), distance(quad.p[1], quad.p[2]));
        if (std::min(width, height) < 4) return true;
        const Point* p = quad.p;
        // Only a single narrow character like "1" is taller than wide without being vertical text.
        bool upright = height < 3 * width;
        if (upright && !readBest(quad, 1, line)) return false;
        // Vertical text could be turned either way, the surest reading stays.
        if (height >= 1.5f * width &&
            !(readBest({{p[1], p[2], p[3], p[0]}}, 1, line) && readBest({{p[3], p[0], p[1], p[2]}}, 1, line))) {
            return false;
        }
        // Stretching has never helped where nothing at all was read.
        if (line.confidence > 0 && line.confidence < RETRY_BELOW && !readBest(Quad(line.quad), RETRY_STRETCH, line)) return false;
        return !upright || isText(line) || readDots(quad, line);
    }

private:
    // Replaces the line if this reading is surer.
    bool readBest(const Quad& quad, float stretch, Line& line) {
        Reading reading;
        if (!readOnce(quad, inputWidth(quad, stretch), 0, reading)) return false;
        if (reading.confidence > line.confidence) replace(line, quad, reading);
        return true;
    }

    // Only for lines that would be dropped otherwise: blurring makes the recognizer sure of itself even where it wipes out
    // a dot or a comma.
    bool readDots(const Quad& quad, Line& line) {
        Reading reading;
        if (!readOnce(quad, inputWidth(quad, 1), DOTS_BLUR, reading)) return false;
        if (reading.confidence >= MIN_CONFIDENCE_SHORT) replace(line, quad, reading);
        return true;
    }

    static void replace(Line& line, const Quad& quad, Reading& reading) {
        line = {std::move(reading.text), reading.confidence, quad, std::move(reading.positions)};
    }

    static int inputWidth(const Quad& quad, float stretch) {
        float ratio = distance(quad.p[0], quad.p[1]) / distance(quad.p[0], quad.p[3]);
        return (int)std::clamp(std::ceil(LINE_HEIGHT * ratio * stretch), 16.f, (float)MAX_LINE_WIDTH);
    }

    bool readOnce(const Quad& quad, int width, float blurring, Reading& reading) {
        ncnn::Mat output;
        int paddedWidth = std::max(width, LINE_HEIGHT);
        {
            ncnn::Mat input = recognizerInput(image, quad, width, paddedWidth);
            if (blurring > 0 && !input.empty()) {
                double before = contrast(input, width);
                blur(input, blurring);
                if (contrast(input, width) > DOTS_FADE * before) return true; // not made of dots
            }
            ncnn::Extractor extractor = net.create_extractor();
            extractor.set_blob_allocator(&blobs);
            extractor.set_workspace_allocator(&workspace);
            if (input.empty() || extractor.input("in0", input) != 0 || extractor.extract("out0", output) != 0) return false;
        }
        if (output.w != (int)classes.size()) return false;
        // CTC: take the best class per step, merge repeats, drop blanks (class 0).
        float sum = 0;
        int letters = 0, previous = 0;
        for (int step = 0; step < output.h; step++) {
            const float* scores = output.row(step);
            int best = (int)(std::max_element(scores, scores + output.w) - scores);
            if (best != 0 && best != previous) {
                reading.text += classes[best];
                // Steps are spread evenly over the padded input.
                reading.positions.push_back(std::min(1.f, (step + 0.5f) / output.h * paddedWidth / width));
                sum += scores[best];
                letters++;
            }
            previous = best;
        }
        reading.confidence = letters ? sum / letters : 0;
        return true;
    }

    const Image& image;
    const ncnn::Net& net;
    const std::vector<std::string>& classes;
    // Declared per reader: readers run in parallel and must not wait for each other's allocations.
    ncnn::PoolAllocator blobs, workspace;
};

// Class 0 is the CTC blank, the last one is the space.
std::vector<std::string> parseCharset(const std::string& charset) {
    std::vector<std::string> classes{""};
    for (size_t start = 0; start < charset.size();) {
        size_t end = std::min(charset.find('\n', start), charset.size());
        classes.push_back(charset.substr(start, end - start));
        start = end + 1;
    }
    classes.push_back(" ");
    return classes;
}

// Returns null when the network cannot be loaded.
std::shared_ptr<Network> load(const Engine::Source& source, int threads, bool saveMemory) {
    // Otherwise the threads keep spinning for 200 ms after every layer, while the photo is still being opened.
    ncnn::set_kmp_blocktime(0);
    auto network = std::make_shared<Network>();
    network->model = source();
    ncnn::Net* net = &network->net;
    net->opt.num_threads = threads;
    // Milliseconds that threads spin for the next layer before they go to sleep. That has to outlast the moment between two
    // layers, but the usual 20 only heat up the phone, and a warm phone reads slower.
    net->opt.openmp_blocktime = 1;
    // These trade memory for speed.
    net->opt.use_winograd_convolution = !saveMemory;
    net->opt.use_sgemm_convolution = !saveMemory;
    // The shorter load_model(weights) does not tell when memory ran out halfway.
    const unsigned char* weights = network->model.weights.get();
    ncnn::DataReaderFromMemory reader(weights);
    if (net->load_param_mem(network->model.param.c_str()) != 0 || net->load_model(reader) != 0) return nullptr;
    return network;
}

} // namespace

float pickBackdrop(const Image& image) {
    // Most images are solid even if they could be transparent, which is quick to find out.
    uint8_t opaque = 255;
    for (int y = 0; y < image.height && opaque == 255; y++) {
        const uint8_t* p = image.pixels + y * image.stride;
        for (int x = 0; x < image.width; x++) opaque &= p[4 * (size_t)x + 3];
    }
    if (opaque == 255) return 0;
    uint64_t light = 0, alpha = 0, solidLight = 0, solid = 0;
    for (int y = 0; y < image.height; y++) {
        const uint8_t* p = image.pixels + y * image.stride;
        for (int x = 0; x < image.width; x++, p += 4) {
            int brightness = p[0] + 2 * p[1] + p[2];
            if (p[3] == 255) {
                solidLight += brightness;
                solid++;
            } else {
                light += brightness;
                alpha += 4 * p[3];
            }
        }
    }
    // The soft edges of letters are the pixels that are partly transparent, so their brightness tells which text it is.
    // Images without any, like GIFs, are judged by everything they show.
    if (alpha == 0) light = solidLight, alpha = 4 * 255 * solid;
    return 2 * light > alpha ? 0 : 1;
}

Engine::Engine(Source detectorSource, Source recognizerSource, std::string charset, int width, int height, const Options& given)
    : options(given), charset(std::move(charset)) {
    // Tiles next to each other keep the threads busier than the layers of one tile do: many layers cannot be split among more
    // than two or three. The threads are shared out now, because a network is loaded for a certain number of them.
    int tiles = (int)cutIntoTiles(width, height, 1, options.maxTilePixels).tiles.size();
    options.tilesAtOnce = std::clamp(std::min(tiles, options.tilesAtOnce), 1, std::max(1, options.findThreads / 2));
    options.findThreads /= options.tilesAtOnce;
    // ncnn looks up what the processor can do on first use, which must not happen on two threads at once.
    ncnn::get_cpu_count();
    keepOpenMpRunning();
    auto start = [&](Source& source, int threads) {
        return std::async(std::launch::async, [source = std::move(source), threads, saveMemory = options.saveMemory] {
            return load(source, threads, saveMemory);
        });
    };
    detector = start(detectorSource, options.findThreads).share();
    recognizer = start(recognizerSource, 1);
}

Engine::~Engine() = default;

Engine::Loading Engine::detectorLoading() {
    std::lock_guard<std::mutex> lock(detectorLock);
    return detector;
}

std::vector<Quad> Engine::glance(const Image& image, const std::function<bool()>& isCancelled) {
    if (std::min(image.width, image.height) < MIN_IMAGE_SIDE) return {};
    Loading loading = detectorLoading();
    if (!loading.valid()) return {};
    std::shared_ptr<Network> network = loading.get();
    if (!network) return {};
    Options gentle = options;
    gentle.tilesAtOnce = 1;
    std::vector<Quad> boxes;
    // When it fails, recognize() is still there to find the text.
    if (detect(image, GLANCE, network->net, gentle, [&] { return isFound || isCancelled(); }, boxes) != Status::Ok) return {};
    return likelyLines(boxes);
}

Status Engine::recognize(const Image& image, const std::function<bool()>& isCancelled,
                         const std::function<void(const std::vector<Quad>&)>& onFound, std::vector<Line>& lines, Timings& timings) {
    if (std::min(image.width, image.height) < MIN_IMAGE_SIDE) return Status::Ok;
    double start = now();
    std::vector<Quad> boxes;
    double detected;
    // Giving back the memory of the detector takes a moment. Only the end of this function waits for it, the reading does not.
    std::future<void> cleaning;
    {
        std::shared_ptr<Network> network = detectorLoading().get();
        if (!network) return Status::Failed;
        Status status = detect(image, 1, network->net, options, isCancelled, boxes);
        isFound = true;
        if (status != Status::Ok) return status;
        detected = now();
        timings.detectMs = detected - start;
        onFound(likelyLines(boxes));
        {
            std::lock_guard<std::mutex> lock(detectorLock);
            detector = {};
        }
        if (!options.saveMemory) cleaning = std::async(std::launch::async, [old = std::move(network)]() mutable { old.reset(); });
    }
    std::shared_ptr<Network> network = recognizer.get();
    if (!network) return Status::Failed;

    std::vector<std::string> classes = parseCharset(charset);
    // Longest lines first: one that is left for last would keep a single thread busy while the others have nothing to do.
    std::vector<size_t> order(boxes.size());
    std::iota(order.begin(), order.end(), 0);
    std::sort(order.begin(), order.end(), [&](size_t a, size_t b) { return elongation(boxes[a]) > elongation(boxes[b]); });
    std::vector<Line> found(boxes.size());
    std::atomic<size_t> next{0};
    std::atomic<bool> failed{false};
    onThreads(options.readThreads, [&] {
        try {
            LineReader reader(image, network->net, classes);
            for (size_t i; !failed && !isCancelled() && (i = next++) < order.size();) {
                if (!reader.read(boxes[order[i]], found[order[i]])) failed = true;
            }
        } catch (...) {
            failed = true; // stops the other threads
            throw;
        }
    });
    if (isCancelled()) return Status::Cancelled;
    if (failed) return Status::Failed;

    for (Line& line : found) {
        if (isText(line)) lines.push_back(std::move(line));
    }
    timings.recognizeMs = now() - detected;
    timings.lines = (int)boxes.size();
    return Status::Ok;
}

} // namespace ocr
