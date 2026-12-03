// PVZU: touch fit for the Almanac (phone test 2026-12-01: "I can't access the almanac about zombies and plants since it
// still uses the PC click UI", "sometimes the text is so long that it goes out of the box: it should scroll or be
// packed inside", "keep the hold feature for quick info of plants, and add it for zombies").
//
// What vanilla's Almanac did with a finger, and what this does instead:
//   - Its buttons were found by "is the mouse over me" at the moment of the click; a finger has no hover, and the
//     bottom buttons (Index, Close) are 26 px tall. Now every button is a tap target of at least kMinTouchSize,
//     found by where the finger went down and came up (a tap is down and up on the same button).
//   - Its packets and zombie windows were picked by a press. Now a quick tap picks (on the lift), and a finger held
//     on one shows the big info panel (the seed chooser's, Mod/HoldInfo.h) without changing the page.
//   - Its text box was a fixed rectangle: a long text ran out of the card, over the cost line. Now the text is
//     clipped to its box and scrolls (finger drag, mouse wheel, or a mouse drag), with a small scroll bar.
// A mouse keeps vanilla's immediate pick on press.
//
// Pure parts here; the engine side is Mod/Engine/AlmanacTouch.h.
#pragma once

#include "Mod/HoldInfo.h"
#include "Mod/Touch.h"

#include <vector>

namespace pvzu {

// --- the buttons ---------------------------------------------------------------------------------------------------
enum class AlmanacPageKind { Index, Plants, Zombies };
enum class AlmanacNav { None, Close, Index, Plants, Zombies };

constexpr int kAlmanacW = 800; // the dialog's own coordinates (the dialog is centred on a wide screen)
constexpr int kAlmanacH = 600;

struct AlmanacNavRect {
	AlmanacNav nav = AlmanacNav::None;
	InfoRect rect;
};
// The tap rects (dialog coordinates) of the buttons the page shows: vanilla's rects grown to kMinTouchSize, cut apart
// where they meet and kept inside the dialog. The Index page shows Plants, Zombies and Close; the others Index and Close.
std::vector<AlmanacNavRect> AlmanacNavRects(AlmanacPageKind thePage);
AlmanacNav AlmanacNavAt(AlmanacPageKind thePage, int x, int y);

// A press on a button: the tap counts when the finger comes up on the button it went down on.
class NavPress {
public:
	void Down(AlmanacNav theNav) { mTarget = theNav; }
	// The lift: the button to activate, or None (nothing was pressed, or the finger moved to another button / off).
	AlmanacNav Up(AlmanacNav theUnder) {
		const AlmanacNav aTarget = mTarget;
		mTarget = AlmanacNav::None;
		return aTarget != AlmanacNav::None && aTarget == theUnder ? aTarget : AlmanacNav::None;
	}
	AlmanacNav Target() const { return mTarget; }
	void Reset() { mTarget = AlmanacNav::None; }

private:
	AlmanacNav mTarget = AlmanacNav::None;
};

// --- the packets and zombie windows -------------------------------------------------------------------------------
// The cell (index into theCells) a tap at (x, y) belongs to: each cell grown to kMinTouchSize and cut apart from its
// neighbours at the middle of the gap, and a tap in a gap or just outside the grid goes to the nearest cell within a
// few px, so the grid has no dead strips between its pictures. -1 when (x, y) is on none.
int AlmanacCellAt(const std::vector<HitRect>& theCells, int x, int y);

// HoldPress targets: a plant packet (its seed type) and a zombie window (its type) never collide.
constexpr int kAlmanacZombieKey = 1000;
inline int AlmanacSeedKey(int theSeed) { return theSeed; }
inline int AlmanacZombieKey(int theZombie) { return kAlmanacZombieKey + theZombie; }
inline bool AlmanacKeyIsZombie(int theKey) { return theKey >= kAlmanacZombieKey; }
inline int AlmanacKeyValue(int theKey) { return AlmanacKeyIsZombie(theKey) ? theKey - kAlmanacZombieKey : theKey; }

// --- the scrolling text --------------------------------------------------------------------------------------------
constexpr int kScrollSlop = 8;       // logical px a press may move before it is a drag (a tap, not a scroll)
constexpr int kScrollWheelStep = 36; // px per wheel notch (three lines of the Almanac's 12 pt text)
constexpr int kScrollBarW = 5;       // the scroll bar's width
constexpr int kScrollThumbMin = 18;  // its thumb never gets shorter than this

// A box showing part of a taller text. The offset is how far the text has moved up (0 = its start).
class TextScroll {
public:
	// The box's height and the text's: re-clamps the offset (a new text, or a shorter one, may leave it past the end).
	void SetMetrics(int theViewH, int theContentH);
	int ViewHeight() const { return mViewH; }
	int ContentHeight() const { return mContentH; }
	int Offset() const { return mOffset; }
	int MaxOffset() const;
	bool Scrollable() const { return MaxOffset() > 0; }

	// A press in the box. Nothing moves until it has travelled more than kScrollSlop.
	void Down(int y);
	// The pointer moved with the press held: the text follows it, from the point where the slop was passed.
	void Drag(int y);
	// The lift: true when the press became a drag.
	bool Up();
	bool Pressed() const { return mPressed; }
	bool Dragging() const { return mPressed && mDragging; }
	// A wheel notch: positive (wheel up) moves the text down toward its start.
	void Wheel(int theNotches);
	void Reset(); // a new page or text: back to the start, no press

	// The thumb inside the track (the bar's full height): its size is the view's share of the text, its place the offset's.
	InfoRect Thumb(const InfoRect& theTrack) const;

private:
	int mViewH = 0, mContentH = 0, mOffset = 0;
	bool mPressed = false, mDragging = false;
	int mDownY = 0, mAnchorY = 0, mAnchorOffset = 0;
};

// All of the Almanac dialog's touch state (a member of the dialog: a new dialog starts clean).
struct AlmanacTouchState {
	NavPress nav;
	HoldPress hold;      // on a packet or a zombie window (touch only)
	TextScroll scroll;
	InfoRect textBox;    // where this page's text is drawn (dialog coordinates), set by the draw; w = 0: none yet
	int downX = 0, downY = 0;
	bool logged = false; // "panel" logged for this press
};

} // namespace pvzu
