// SPDX-License-Identifier: GPL-3.0-or-later
// DB post-processing without OpenCV: connected regions -> smallest rotated rectangle -> grow.
#include "geometry.h"

#include <algorithm>
#include <cmath>
#include <numeric>

namespace ocr {
namespace {

// How many times longer than high a box has to be. Icons, which often look like text at first, are about square.
// On the test images 94% of the boxes this long hold text, and 6% of the lines of text are shorter.
constexpr float LIKELY_LINE = 1.5f;

// Values the PP-OCRv6 small detector was published with (inference.yml).
constexpr int PIXEL_THRESHOLD = 51; // 0.2 * 255
constexpr float BOX_THRESHOLD = 0.45f;
constexpr float UNCLIP_RATIO = 1.4f;
constexpr size_t MAX_BOXES = 3000;

constexpr float MIN_AREA = 9;

// Text fills most of its box. Skipping hollow regions early also bounds the work: without this limit, thousands of
// nested shapes in a crafted image would each be measured over the whole image.
constexpr float MIN_FILL = 0.2f;

struct Run {
    int y, x0, x1; // inclusive
};

struct Rect {
    Point center;
    Point u; // unit vector along `width`
    float width, height;
};

int findRoot(std::vector<int>& parent, int i) {
    while (parent[i] != i) i = parent[i] = parent[parent[i]];
    return i;
}

float cross(Point o, Point a, Point b) {
    return (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x);
}

std::vector<Point> convexHull(std::vector<Point>& points) {
    std::sort(points.begin(), points.end(), [](Point a, Point b) { return a.x < b.x || (a.x == b.x && a.y < b.y); });
    std::vector<Point> hull(2 * points.size());
    size_t n = 0;
    for (size_t i = 0; i < points.size(); i++) {
        while (n >= 2 && cross(hull[n - 2], hull[n - 1], points[i]) <= 0) n--;
        hull[n++] = points[i];
    }
    for (size_t i = points.size() - 1, lower = n + 1; i-- > 0;) {
        while (n >= lower && cross(hull[n - 2], hull[n - 1], points[i]) <= 0) n--;
        hull[n++] = points[i];
    }
    hull.resize(n > 1 ? n - 1 : n);
    return hull;
}

// One side of the smallest enclosing rectangle always lies on a hull edge, so trying every edge is exact.
Rect smallestRect(const std::vector<Point>& hull) {
    Rect best{};
    float bestArea = INFINITY;
    for (size_t i = 0; i < hull.size(); i++) {
        Point a = hull[i], b = hull[(i + 1) % hull.size()];
        float length = std::hypot(b.x - a.x, b.y - a.y);
        if (length == 0) continue;
        Point u{(b.x - a.x) / length, (b.y - a.y) / length};
        float minU = INFINITY, maxU = -INFINITY, minV = INFINITY, maxV = -INFINITY;
        for (Point p : hull) {
            float pu = p.x * u.x + p.y * u.y, pv = -p.x * u.y + p.y * u.x;
            minU = std::min(minU, pu), maxU = std::max(maxU, pu);
            minV = std::min(minV, pv), maxV = std::max(maxV, pv);
        }
        float w = maxU - minU, h = maxV - minV;
        if (w * h < bestArea) {
            bestArea = w * h;
            float cu = (minU + maxU) / 2, cv = (minV + maxV) / 2;
            best = {{cu * u.x - cv * u.y, cu * u.y + cv * u.x}, u, w, h};
        }
    }
    return best;
}

float meanInside(const std::vector<uint8_t>& map, int width, int height, const Rect& r) {
    float ex = (std::abs(r.u.x) * r.width + std::abs(r.u.y) * r.height) / 2;
    float ey = (std::abs(r.u.y) * r.width + std::abs(r.u.x) * r.height) / 2;
    int x0 = std::max(0, (int)std::floor(r.center.x - ex)), x1 = std::min(width - 1, (int)std::ceil(r.center.x + ex));
    int y0 = std::max(0, (int)std::floor(r.center.y - ey)), y1 = std::min(height - 1, (int)std::ceil(r.center.y + ey));
    int64_t sum = 0, count = 0;
    for (int y = y0; y <= y1; y++) {
        float dy = y - r.center.y;
        // Only the part of the row near the rectangle, which matters for long diagonal ones.
        float from = -ex, to = ex;
        auto narrow = [&](float center, float reach, float slope) {
            if (std::abs(slope) < 1e-3f) return;
            from = std::max(from, center / slope - reach / std::abs(slope));
            to = std::min(to, center / slope + reach / std::abs(slope));
        };
        narrow(-dy * r.u.y, r.width / 2 + 2, r.u.x);
        narrow(dy * r.u.x, r.height / 2 + 2, r.u.y);
        if (from > to) continue;
        int first = std::max(x0, (int)std::floor(r.center.x + from)), last = std::min(x1, (int)std::ceil(r.center.x + to));
        for (int x = first; x <= last; x++) {
            float dx = x - r.center.x;
            if (std::abs(dx * r.u.x + dy * r.u.y) > r.width / 2 + 0.5f) continue;
            if (std::abs(dy * r.u.x - dx * r.u.y) > r.height / 2 + 0.5f) continue;
            sum += map[(size_t)y * width + x];
            count++;
        }
    }
    return count ? sum / (255.f * count) : 0;
}

Quad toQuad(const Rect& r, float grow) {
    float w = r.width / 2 + grow, h = r.height / 2 + grow;
    Point u{r.u.x * w, r.u.y * w}, v{-r.u.y * h, r.u.x * h}, c = r.center;
    Point p[4] = {{c.x - u.x - v.x, c.y - u.y - v.y},
                  {c.x + u.x - v.x, c.y + u.y - v.y},
                  {c.x + u.x + v.x, c.y + u.y + v.y},
                  {c.x - u.x + v.x, c.y - u.y + v.y}};
    std::sort(p, p + 4, [](Point a, Point b) { return a.x < b.x; });
    if (p[0].y > p[1].y) std::swap(p[0], p[1]);
    if (p[2].y > p[3].y) std::swap(p[2], p[3]);
    return {{p[0], p[2], p[3], p[1]}};
}

} // namespace

std::vector<Quad> findTextBoxes(const std::vector<uint8_t>& map, int width, int height) {
    // Horizontal runs of text pixels, joined with touching runs (also diagonally) of the previous row.
    std::vector<Run> runs;
    std::vector<int> parent;
    size_t previousRow = 0;
    for (int y = 0; y < height; y++) {
        const uint8_t* row = map.data() + (size_t)y * width;
        size_t currentRow = runs.size(), above = previousRow;
        for (int x = 0; x < width; x++) {
            if (row[x] <= PIXEL_THRESHOLD) continue;
            int start = x;
            while (x + 1 < width && row[x + 1] > PIXEL_THRESHOLD) x++;
            int id = (int)runs.size();
            runs.push_back({y, start, x});
            parent.push_back(id);
            while (above < currentRow && runs[above].x1 < start - 1) above++;
            for (size_t i = above; i < currentRow && runs[i].x0 <= x + 1; i++) {
                parent[findRoot(parent, (int)i)] = findRoot(parent, id);
            }
        }
        previousRow = currentRow;
    }

    std::vector<int> order(runs.size());
    std::iota(order.begin(), order.end(), 0);
    for (int i : order) parent[i] = findRoot(parent, i);
    std::stable_sort(order.begin(), order.end(), [&](int a, int b) { return parent[a] < parent[b]; });

    std::vector<Quad> boxes;
    std::vector<Point> points;
    for (size_t i = 0; i < order.size() && boxes.size() < MAX_BOXES;) {
        int region = parent[order[i]];
        points.clear();
        size_t pixels = 0;
        for (; i < order.size() && parent[order[i]] == region; i++) {
            const Run& run = runs[order[i]];
            pixels += run.x1 - run.x0 + 1;
            points.push_back({(float)run.x0, (float)run.y});
            if (run.x1 != run.x0) points.push_back({(float)run.x1, (float)run.y});
        }
        if (points.size() < 3) continue;
        Rect rect = smallestRect(convexHull(points));
        float area = rect.width * rect.height;
        if (!(area >= MIN_AREA) || pixels < MIN_FILL * area) continue;
        if (meanInside(map, width, height, rect) < BOX_THRESHOLD) continue;
        boxes.push_back(toQuad(rect, area * UNCLIP_RATIO / (2 * (rect.width + rect.height))));
    }
    return boxes;
}

std::vector<Quad> likelyLines(const std::vector<Quad>& boxes) {
    std::vector<Quad> lines;
    for (const Quad& box : boxes) {
        const Point* p = box.p;
        float width = std::hypot(p[1].x - p[0].x, p[1].y - p[0].y), height = std::hypot(p[3].x - p[0].x, p[3].y - p[0].y);
        if (std::max(width, height) < LIKELY_LINE * std::min(width, height)) continue;
        lines.push_back(width >= height ? box : Quad{{p[1], p[2], p[3], p[0]}});
    }
    return lines;
}

} // namespace ocr
