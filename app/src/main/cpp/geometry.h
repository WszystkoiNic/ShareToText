// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include <cstdint>
#include <vector>

#include "ocr.h"

namespace ocr {

// Turns the detector's text probability map (0..255 per pixel) into rotated text line boxes,
// in map coordinates.
std::vector<Quad> findTextBoxes(const std::vector<uint8_t>& map, int width, int height);

// The boxes that are long enough to be a line of text for sure, turned so that the line runs along their longer side.
std::vector<Quad> likelyLines(const std::vector<Quad>& boxes);

} // namespace ocr
