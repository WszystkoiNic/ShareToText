// SPDX-License-Identifier: GPL-3.0-or-later
// PC only. Prints failed checks and returns their number.
#include <chrono>
#include <cmath>
#include <cstdio>

#include "geometry.h"

static int failures = 0;

static void check(bool ok, const char* what) {
    if (!ok) printf("FAILED: %s\n", what), failures++;
}

struct Map {
    int width, height;
    std::vector<uint8_t> pixels = std::vector<uint8_t>((size_t)width * height);

    // Fills a w x h rectangle centered at (cx, cy) and turned by `angle` radians.
    void draw(float cx, float cy, float w, float h, float angle, uint8_t value = 255) {
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float dx = x - cx, dy = y - cy;
                float u = dx * std::cos(angle) + dy * std::sin(angle), v = dy * std::cos(angle) - dx * std::sin(angle);
                if (std::abs(u) <= w / 2 && std::abs(v) <= h / 2) pixels[(size_t)y * width + x] = value;
            }
        }
    }

    std::vector<ocr::Quad> boxes() const { return ocr::findTextBoxes(pixels, width, height); }
};

static bool near(ocr::Point p, float x, float y) {
    return std::hypot(p.x - x, p.y - y) < 2;
}

// Corners a detected w x h region should get after growing.
static bool matches(const ocr::Quad& q, float cx, float cy, float w, float h, float angle) {
    float grow = 1.4f * w * h / (2 * (w + h)), a = w / 2 + grow, b = h / 2 + grow, c = std::cos(angle), s = std::sin(angle);
    return near(q.p[0], cx - a * c + b * s, cy - a * s - b * c) && near(q.p[1], cx + a * c + b * s, cy + a * s - b * c) &&
           near(q.p[2], cx + a * c - b * s, cy + a * s + b * c) && near(q.p[3], cx - a * c - b * s, cy - a * s + b * c);
}

int main() {
    {
        Map map{320, 160};
        check(map.boxes().empty(), "empty map has no boxes");
        map.draw(160, 80, 200, 20, 0);
        auto boxes = map.boxes();
        check(boxes.size() == 1 && matches(boxes[0], 160, 80, 200, 20, 0), "straight line");
    }
    for (float angle : {-0.5f, -0.1f, 0.1f, 0.5f}) {
        Map map{320, 320};
        map.draw(160, 160, 200, 20, angle);
        auto boxes = map.boxes();
        check(boxes.size() == 1 && matches(boxes[0], 160, 160, 200, 20, angle), "tilted line");
    }
    {
        // Corners start at the top left of the image also for vertical lines, the reader turns them itself.
        Map map{160, 320};
        map.draw(80, 160, 20, 200, 0);
        auto boxes = map.boxes();
        check(boxes.size() == 1 && matches(boxes[0], 80, 160, 20, 200, 0), "vertical line");
    }
    {
        Map map{320, 160};
        map.draw(160, 40, 200, 16, 0);
        map.draw(160, 80, 200, 16, 0);
        map.draw(160, 120, 200, 16, 0, 40);
        check(map.boxes().size() == 2, "separate lines stay separate, faint ones are ignored");
    }
    {
        Map map{320, 160};
        map.draw(160, 80, 200, 20, 0, 90);
        check(map.boxes().empty(), "unsure region is dropped");
    }
    {
        // A "V": its two arms only meet in the last row.
        Map map{64, 64};
        for (int y = 0; y < 30; y++) {
            for (int x = 0; x < 6; x++) map.pixels[y * 64 + 1 + y + x] = map.pixels[y * 64 + 60 - y - x] = 255;
        }
        check(map.boxes().size() <= 1, "branches that meet later are one region");
    }
    {
        Map map{64, 64};
        for (auto& p : map.pixels) p = 255;
        check(map.boxes().size() == 1, "full map is one box");
        map.pixels.assign(map.pixels.size(), 0);
        map.pixels[0] = map.pixels[64 * 64 - 1] = 255;
        check(map.boxes().empty(), "single pixels are not text");
    }
    {
        Map map{400, 400};
        for (int size = 40; size <= 380; size += 20) {
            map.draw(200, 200, size, size, 0, 255);
            map.draw(200, 200, size - 6, size - 6, 0, 0);
        }
        check(map.boxes().empty(), "a hollow frame is not text");
    }
    {
        // A crafted image can look like this to the detector. It used to take minutes, which cannot be cancelled.
        Map map{992, 19392};
        for (int y = 0; y < map.height; y++) {
            for (int x = 0; x < map.width; x++) map.pixels[(size_t)y * map.width + x] = (x + y) % 6 < 3 ? 255 : 0;
        }
        auto start = std::chrono::steady_clock::now();
        map.boxes();
        check(std::chrono::steady_clock::now() - start < std::chrono::seconds(15), "thousands of long stripes are quick");
    }
    {
        std::vector<ocr::Quad> lines = ocr::likelyLines({
            {{{0, 0}, {90, 0}, {90, 20}, {0, 20}}}, {{{0, 0}, {20, 0}, {20, 90}, {0, 90}}}, {{{0, 0}, {25, 0}, {25, 20}, {0, 20}}}});
        check(lines.size() == 2, "short boxes may be icons");
        check(lines[0].p[1].x == 90 && lines[0].p[3].y == 20, "a line stays as it is");
        check(lines[1].p[0].x == 20 && lines[1].p[1].y == 90 && lines[1].p[3].x == 0, "a vertical line runs along its longer side");
    }
    printf("%d failed\n", failures);
    return failures;
}
