// SPDX-License-Identifier: GPL-3.0-or-later
// PC only: ocr_cli assets_dir threads tile_pixels < list
// With GLANCE=1 in the environment it also glances at each image while reading it, which must not change the text.
// The list has one "raw_rgba_file width height" per line. Prints one line of JSON per image.
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <future>
#include <iostream>
#include <sstream>

#include <sys/resource.h>

#include "ocr.h"

static std::string readFile(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        std::cerr << "cannot read " << path << "\n";
        exit(1);
    }
    std::stringstream s;
    s << in.rdbuf();
    return s.str();
}

static std::string quoted(const std::string& s) {
    std::string r = "\"";
    for (char c : s) {
        if (c == '"' || c == '\\') r += '\\';
        r += c;
    }
    return r + "\"";
}

int main(int argc, char** argv) {
    if (argc != 4) return 2;
    std::string dir = argv[1], det = readFile(dir + "/det.bin"), rec = readFile(dir + "/rec.bin");
    // The strings outlive every engine, so nobody has to own the weights.
    auto model = [&](const std::string& name, const std::string& weights) {
        return ocr::Model{readFile(dir + "/" + name + ".param"), {std::shared_ptr<void>(), (const uint8_t*)weights.data()}};
    };
    ocr::Options options;
    options.findThreads = options.readThreads = atoi(argv[2]);
    options.maxTilePixels = atoi(argv[3]);
    if (const char* tiles = getenv("TILES_AT_ONCE")) options.tilesAtOnce = atoi(tiles);
    std::string path;
    for (int w, h; std::cin >> path >> w >> h;) {
        std::string pixels = readFile(path);
        if (pixels.size() != (size_t)w * h * 4) return 3;
        std::vector<ocr::Line> lines;
        std::vector<ocr::Quad> found;
        ocr::Timings timings;
        ocr::Image image{(const uint8_t*)pixels.data(), w, h, (size_t)w * 4};
        image.backdrop = ocr::pickBackdrop(image);
        ocr::Engine engine([&] { return model("det", det); }, [&] { return model("rec", rec); }, readFile(dir + "/charset.txt"), w, h, options);
        std::future<std::vector<ocr::Quad>> glancing;
        if (getenv("GLANCE")) glancing = std::async(std::launch::async, [&] { return engine.glance(image, [] { return false; }); });
        auto status = engine.recognize(image, [] { return false; }, [&](const std::vector<ocr::Quad>& places) { found = places; }, lines, timings);
        size_t glimpsed = glancing.valid() ? glancing.get().size() : 0;
        rusage usage{};
        getrusage(RUSAGE_SELF, &usage);
        printf("{\"path\":%s,\"status\":%d,\"det_ms\":%.0f,\"rec_ms\":%.0f,\"peak_mib\":%ld,\"glimpsed\":%zu,\"lines\":[", quoted(path).c_str(),
               (int)status, timings.detectMs, timings.recognizeMs, usage.ru_maxrss / 1024, glimpsed);
        for (size_t i = 0; i < lines.size(); i++) {
            const ocr::Line& l = lines[i];
            printf("%s{\"text\":%s,\"conf\":%.3f,\"box\":[", i ? "," : "", quoted(l.text).c_str(), l.confidence);
            for (int k = 0; k < 4; k++) printf("%s[%.1f,%.1f]", k ? "," : "", l.quad.p[k].x, l.quad.p[k].y);
            printf("],\"pos\":[");
            for (size_t k = 0; k < l.positions.size(); k++) printf("%s%.4f", k ? "," : "", l.positions[k]);
            printf("]}");
        }
        printf("],\"found\":[");
        for (size_t i = 0; i < found.size(); i++) {
            printf("%s[", i ? "," : "");
            for (int k = 0; k < 4; k++) printf("%s[%.1f,%.1f]", k ? "," : "", found[i].p[k].x, found[i].p[k].y);
            printf("]");
        }
        printf("]}\n");
        fflush(stdout);
    }
}
