// PVZU: see AlmanacTouch.h.
#include "Mod/AlmanacTouch.h"

#include <algorithm>
#include <cstdlib>

namespace pvzu {

namespace {

// Vanilla's buttons, from AlmanacDialog's constructor (dialog coordinates).
constexpr HitRect kClose{676, 567, 89, 26};
constexpr HitRect kIndex{32, 567, 164, 26};
constexpr HitRect kPlants{130, 345, 156, 42};
constexpr HitRect kZombies{487, 345, 210, 48};

constexpr int kCellSlack = 8; // a tap in the gap between two pictures (2 to 9 px wide) goes to the nearer one

// Keeps r inside the dialog (a grown button at the bottom edge loses what hangs over).
InfoRect InsideDialog(const HitRect& r) {
	const int aLeft = std::max(r.x, 0), aTop = std::max(r.y, 0);
	const int aRight = std::min(r.x + r.w, kAlmanacW), aBottom = std::min(r.y + r.h, kAlmanacH);
	return {aLeft, aTop, std::max(0, aRight - aLeft), std::max(0, aBottom - aTop)};
}

} // namespace

std::vector<AlmanacNavRect> AlmanacNavRects(AlmanacPageKind thePage) {
	std::vector<AlmanacNav> aNavs;
	std::vector<HitRect> aRects;
	if (thePage == AlmanacPageKind::Index) {
		aNavs = {AlmanacNav::Plants, AlmanacNav::Zombies, AlmanacNav::Close};
		aRects = {kPlants, kZombies, kClose};
	} else {
		aNavs = {AlmanacNav::Index, AlmanacNav::Close};
		aRects = {kIndex, kClose};
	}
	const std::vector<HitRect> aGrown = ExpandHitRects(aRects, kMinTouchSize);
	std::vector<AlmanacNavRect> out;
	for (size_t i = 0; i < aNavs.size(); ++i)
		out.push_back({aNavs[i], InsideDialog(aGrown[i])});
	return out;
}

AlmanacNav AlmanacNavAt(AlmanacPageKind thePage, int x, int y) {
	for (const AlmanacNavRect& r : AlmanacNavRects(thePage))
		if (x >= r.rect.x && x < r.rect.x + r.rect.w && y >= r.rect.y && y < r.rect.y + r.rect.h)
			return r.nav;
	return AlmanacNav::None;
}

int AlmanacCellAt(const std::vector<HitRect>& theCells, int x, int y) {
	const std::vector<HitRect> aGrown = ExpandHitRects(theCells, kMinTouchSize);
	for (size_t i = 0; i < aGrown.size(); ++i) {
		const HitRect& r = aGrown[i];
		if (x >= r.x && x < r.x + r.w && y >= r.y && y < r.y + r.h)
			return static_cast<int>(i);
	}
	// not on any cell: the gaps between the pictures belong to the nearest cell, as long as it is close
	int aBest = -1, aBestDist = kCellSlack + 1;
	for (size_t i = 0; i < aGrown.size(); ++i) {
		const HitRect& r = aGrown[i];
		const int dx = std::max({r.x - x, 0, x - (r.x + r.w - 1)});
		const int dy = std::max({r.y - y, 0, y - (r.y + r.h - 1)});
		const int aDist = dx + dy;
		if (aDist < aBestDist) {
			aBestDist = aDist;
			aBest = static_cast<int>(i);
		}
	}
	return aBest;
}

// --- the scrolling text --------------------------------------------------------------------------------------------
int TextScroll::MaxOffset() const { return std::max(0, mContentH - mViewH); }

void TextScroll::SetMetrics(int theViewH, int theContentH) {
	mViewH = std::max(0, theViewH);
	mContentH = std::max(0, theContentH);
	mOffset = std::clamp(mOffset, 0, MaxOffset());
}

void TextScroll::Down(int y) {
	mPressed = true;
	mDragging = false;
	mDownY = y;
}

void TextScroll::Drag(int y) {
	if (!mPressed)
		return;
	if (!mDragging) {
		if (std::abs(y - mDownY) <= kScrollSlop)
			return;
		mDragging = true; // scrolling starts from here, so the text does not jump by the slop
		mAnchorY = y;
		mAnchorOffset = mOffset;
	}
	mOffset = std::clamp(mAnchorOffset + (mAnchorY - y), 0, MaxOffset());
}

bool TextScroll::Up() {
	const bool aDragged = mPressed && mDragging;
	mPressed = false;
	mDragging = false;
	return aDragged;
}

void TextScroll::Wheel(int theNotches) { mOffset = std::clamp(mOffset - theNotches * kScrollWheelStep, 0, MaxOffset()); }

void TextScroll::Reset() {
	mOffset = 0;
	mPressed = false;
	mDragging = false;
}

InfoRect TextScroll::Thumb(const InfoRect& theTrack) const {
	if (!Scrollable() || mContentH <= 0 || theTrack.h <= 0)
		return {theTrack.x, theTrack.y, 0, 0};
	const int aH = std::clamp(static_cast<int>(static_cast<long long>(theTrack.h) * mViewH / mContentH), std::min(kScrollThumbMin, theTrack.h), theTrack.h);
	const int aY = theTrack.y + static_cast<int>(static_cast<long long>(theTrack.h - aH) * mOffset / MaxOffset());
	return {theTrack.x, aY, theTrack.w, aH};
}

} // namespace pvzu
