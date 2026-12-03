// PVZU: the Almanac's touch rules (Mod/AlmanacTouch.h): tap targets, packet cells, the scrolling text box.
#include "doctest/doctest.h"
#include "Mod/AlmanacTouch.h"

#include <algorithm>

using namespace pvzu;

namespace {
InfoRect RectOf(AlmanacPageKind p, AlmanacNav n) {
	for (const AlmanacNavRect& r : AlmanacNavRects(p))
		if (r.nav == n)
			return r.rect;
	return {};
}
} // namespace

// --- the buttons ---------------------------------------------------------------------------------------------------
TEST_CASE("AlmanacButtonsAreFingerSized") {
	for (AlmanacPageKind page : {AlmanacPageKind::Index, AlmanacPageKind::Plants, AlmanacPageKind::Zombies})
		for (const AlmanacNavRect& r : AlmanacNavRects(page)) {
			CHECK(r.rect.w >= kMinTouchSize);
			// the bottom buttons hang over the dialog's edge when grown: they keep at least 50 px inside it
			CHECK(r.rect.h >= 50);
			CHECK(r.rect.x >= 0);
			CHECK(r.rect.y >= 0);
			CHECK(r.rect.x + r.rect.w <= kAlmanacW);
			CHECK(r.rect.y + r.rect.h <= kAlmanacH);
		}
}

TEST_CASE("AlmanacIndexPageHasThreeButtons") {
	const auto r = AlmanacNavRects(AlmanacPageKind::Index);
	REQUIRE(r.size() == 3);
	CHECK(AlmanacNavAt(AlmanacPageKind::Index, 200, 366) == AlmanacNav::Plants);   // the middle of vanilla's View Plants
	CHECK(AlmanacNavAt(AlmanacPageKind::Index, 590, 369) == AlmanacNav::Zombies);  // and View Zombies
	CHECK(AlmanacNavAt(AlmanacPageKind::Index, 720, 580) == AlmanacNav::Close);
	CHECK(AlmanacNavAt(AlmanacPageKind::Index, 100, 100) == AlmanacNav::None);
	CHECK(AlmanacNavAt(AlmanacPageKind::Index, 100, 580) == AlmanacNav::None); // Index is not on its own page
}

TEST_CASE("AlmanacOtherPagesHaveIndexAndClose") {
	for (AlmanacPageKind page : {AlmanacPageKind::Plants, AlmanacPageKind::Zombies}) {
		CHECK(AlmanacNavRects(page).size() == 2);
		CHECK(AlmanacNavAt(page, 100, 580) == AlmanacNav::Index);
		CHECK(AlmanacNavAt(page, 720, 580) == AlmanacNav::Close);
		CHECK(AlmanacNavAt(page, 590, 369) == AlmanacNav::None); // the Zombies button is the Index page's
	}
}

TEST_CASE("AlmanacButtonsGrowAroundVanillasRects") {
	// vanilla's rect is always inside the grown one, so every tap that worked before still works
	const InfoRect aClose = RectOf(AlmanacPageKind::Plants, AlmanacNav::Close);
	CHECK(InfoRect{676, 567, 89, 26}.Inside(aClose));
	const InfoRect aIndex = RectOf(AlmanacPageKind::Zombies, AlmanacNav::Index);
	CHECK(InfoRect{32, 567, 164, 26}.Inside(aIndex));
	const InfoRect aPlants = RectOf(AlmanacPageKind::Index, AlmanacNav::Plants);
	CHECK(InfoRect{130, 345, 156, 42}.Inside(aPlants));
	const InfoRect aZombies = RectOf(AlmanacPageKind::Index, AlmanacNav::Zombies);
	CHECK(InfoRect{487, 345, 210, 48}.Inside(aZombies));
}

TEST_CASE("AlmanacButtonsNeverOverlap") {
	for (AlmanacPageKind page : {AlmanacPageKind::Index, AlmanacPageKind::Plants}) {
		const auto r = AlmanacNavRects(page);
		for (size_t i = 0; i < r.size(); ++i)
			for (size_t j = i + 1; j < r.size(); ++j) {
				const InfoRect &a = r[i].rect, &b = r[j].rect;
				const bool aOverlap = a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
				CHECK_FALSE(aOverlap);
			}
	}
}

TEST_CASE("AlmanacButtonsDoNotReachTheMorePlantsButton") {
	// the mod plants' "More plants" button (Mod/Unnamed/ModAlmanac.h: 290,556 220 x 44) sits between Index and Close
	for (AlmanacPageKind page : {AlmanacPageKind::Plants, AlmanacPageKind::Zombies})
		for (const AlmanacNavRect& r : AlmanacNavRects(page)) {
			const bool aOverlap = r.rect.x < 290 + 220 && 290 < r.rect.x + r.rect.w && r.rect.y < 556 + 44 && 556 < r.rect.y + r.rect.h;
			CHECK_FALSE(aOverlap);
		}
}

TEST_CASE("NavPressTapsOnTheSameButton") {
	NavPress p;
	p.Down(AlmanacNav::Close);
	CHECK(p.Up(AlmanacNav::Close) == AlmanacNav::Close);
	CHECK(p.Target() == AlmanacNav::None);
	p.Down(AlmanacNav::Close);
	CHECK(p.Up(AlmanacNav::Index) == AlmanacNav::None); // slid onto another button
	p.Down(AlmanacNav::Plants);
	CHECK(p.Up(AlmanacNav::None) == AlmanacNav::None);  // slid off
	CHECK(p.Up(AlmanacNav::Plants) == AlmanacNav::None); // no press now
}

// --- the cells -----------------------------------------------------------------------------------------------------
namespace {
// vanilla's plant grid: 8 columns, packets 50 x 70 on a 52 x 78 pitch from (26, 92)
std::vector<HitRect> PlantGrid() {
	std::vector<HitRect> c;
	for (int i = 0; i < 48; ++i)
		c.push_back({i % 8 * 52 + 26, i / 8 * 78 + 92, 50, 70});
	return c;
}
} // namespace

TEST_CASE("AlmanacCellsHaveNoDeadStrips") {
	const auto cells = PlantGrid();
	// the 2 px gap between two packets and the 8 px gap between two rows both go to a packet
	CHECK(AlmanacCellAt(cells, 26 + 50 + 1, 92 + 30) >= 0);
	CHECK(AlmanacCellAt(cells, 26 + 25, 92 + 70 + 4) >= 0);
	// every point of the grid's area belongs to some cell
	for (int y = 92; y < 92 + 6 * 78 - 8; y += 3)
		for (int x = 26; x < 26 + 8 * 52 - 2; x += 3)
			CHECK(AlmanacCellAt(cells, x, y) >= 0);
}

TEST_CASE("AlmanacCellGoesToTheNearerPacket") {
	const auto cells = PlantGrid();
	CHECK(AlmanacCellAt(cells, 26 + 49, 92 + 30) == 0);  // inside the first packet, by its right edge
	CHECK(AlmanacCellAt(cells, 26 + 52, 92 + 30) == 1);  // the second packet's left edge
	CHECK(AlmanacCellAt(cells, 26 + 25, 92 + 78 + 30) == 8);
	CHECK(AlmanacCellAt(cells, 5, 5) == -1);
	CHECK(AlmanacCellAt({}, 50, 50) == -1);
}

TEST_CASE("AlmanacZombieWindowsAreFingerSizedToo") {
	// Unnamed's 33 zombies are drawn smaller (0.7): 53 px windows on an 85 x 80 pitch still get a 64 px target
	std::vector<HitRect> cells;
	for (int i = 0; i < 33; ++i)
		cells.push_back({i % 6 * 62 + 22, i / 6 * 60 + 86, 53, 53});
	for (int i = 0; i < 33; ++i) {
		const HitRect c = cells[static_cast<size_t>(i)];
		CHECK(AlmanacCellAt(cells, c.x + c.w / 2, c.y + c.h / 2) == i);
	}
	CHECK(AlmanacCellAt(cells, 22 + 53 + 4, 86 + 20) >= 0); // the gap to its right
}

TEST_CASE("AlmanacKeysDoNotCollide") {
	CHECK(AlmanacSeedKey(48) != AlmanacZombieKey(0));
	CHECK_FALSE(AlmanacKeyIsZombie(AlmanacSeedKey(0x7f)));
	CHECK(AlmanacKeyIsZombie(AlmanacZombieKey(32)));
	CHECK(AlmanacKeyValue(AlmanacZombieKey(32)) == 32);
	CHECK(AlmanacKeyValue(AlmanacSeedKey(0x7f)) == 0x7f);
}

// --- the scrolling text --------------------------------------------------------------------------------------------
TEST_CASE("ScrollIsOffWhenTheTextFits") {
	TextScroll s;
	s.SetMetrics(200, 150);
	CHECK_FALSE(s.Scrollable());
	CHECK(s.MaxOffset() == 0);
	s.Wheel(-5);
	CHECK(s.Offset() == 0);
	s.SetMetrics(200, 200);
	CHECK_FALSE(s.Scrollable());
}

TEST_CASE("ScrollDragFollowsTheFinger") {
	TextScroll s;
	s.SetMetrics(200, 500);
	CHECK(s.MaxOffset() == 300);
	s.Down(300);
	s.Drag(300 - kScrollSlop); // not past the slop yet
	CHECK(s.Offset() == 0);
	CHECK_FALSE(s.Dragging());
	s.Drag(300 - kScrollSlop - 1); // past it: scrolling starts from this point, no jump
	CHECK(s.Dragging());
	CHECK(s.Offset() == 0);
	s.Drag(300 - kScrollSlop - 1 - 50); // finger up 50 px: the text moves up 50 px
	CHECK(s.Offset() == 50);
	s.Drag(300 - kScrollSlop - 1 - 20); // finger back down 30 px
	CHECK(s.Offset() == 20);
	CHECK(s.Up());
	CHECK_FALSE(s.Pressed());
}

TEST_CASE("ScrollQuickTapIsNotADrag") {
	TextScroll s;
	s.SetMetrics(200, 500);
	s.Down(100);
	s.Drag(104);
	CHECK_FALSE(s.Up());
	CHECK(s.Offset() == 0);
}

TEST_CASE("ScrollStaysInsideTheText") {
	TextScroll s;
	s.SetMetrics(200, 500);
	s.Down(500);
	s.Drag(400);
	s.Drag(-5000);
	CHECK(s.Offset() == 300); // the end, not past it
	s.Drag(5000);
	CHECK(s.Offset() == 0);
	s.Up();
	s.Wheel(-100);
	CHECK(s.Offset() == 300);
	s.Wheel(100);
	CHECK(s.Offset() == 0);
}

TEST_CASE("ScrollSecondDragStartsWhereTheFirstStopped") {
	TextScroll s;
	s.SetMetrics(200, 500);
	s.Down(300);
	s.Drag(200);
	s.Drag(100);
	CHECK(s.Offset() == 100);
	s.Up();
	s.Down(300);
	s.Drag(280);
	s.Drag(260);
	CHECK(s.Offset() == 120);
	s.Up();
}

TEST_CASE("ScrollWheelMovesByLines") {
	TextScroll s;
	s.SetMetrics(100, 1000);
	s.Wheel(-1); // wheel down: later text
	CHECK(s.Offset() == kScrollWheelStep);
	s.Wheel(-2);
	CHECK(s.Offset() == 3 * kScrollWheelStep);
	s.Wheel(1);
	CHECK(s.Offset() == 2 * kScrollWheelStep);
}

TEST_CASE("ScrollMetricsReclampTheOffset") {
	TextScroll s;
	s.SetMetrics(100, 1000);
	s.Wheel(-20);
	CHECK(s.Offset() == 720);
	s.SetMetrics(100, 300); // a shorter text
	CHECK(s.Offset() == 200);
	s.SetMetrics(100, 80); // fits now
	CHECK(s.Offset() == 0);
}

TEST_CASE("ScrollResetGoesBackToTheStart") {
	TextScroll s;
	s.SetMetrics(100, 1000);
	s.Down(10);
	s.Drag(-50);
	s.Reset();
	CHECK(s.Offset() == 0);
	CHECK_FALSE(s.Pressed());
	CHECK_FALSE(s.Dragging());
}

TEST_CASE("ScrollThumbShowsTheViewsShare") {
	TextScroll s;
	const InfoRect track{745, 309, 5, 200};
	s.SetMetrics(200, 200);
	CHECK(s.Thumb(track).h == 0); // nothing to scroll: no thumb
	s.SetMetrics(200, 400);
	InfoRect t = s.Thumb(track);
	CHECK(t.h == 100); // half the text is in view
	CHECK(t.y == 309); // at the start
	s.Wheel(-1000);
	t = s.Thumb(track);
	CHECK(t.y + t.h == 309 + 200); // at the end
	s.SetMetrics(200, 100000);     // a huge text: the thumb keeps a size a finger could see
	CHECK(s.Thumb(track).h == kScrollThumbMin);
	CHECK(s.Thumb(track).x == 745);
	CHECK(s.Thumb(track).w == 5);
}

TEST_CASE("ScrollThumbMovesWithTheOffset") {
	TextScroll s;
	const InfoRect track{0, 0, 5, 200};
	s.SetMetrics(100, 300); // max offset 200, thumb 66 px
	int aLast = -1;
	for (int i = 0; i < 6; ++i) {
		const InfoRect t = s.Thumb(track);
		CHECK(t.y >= aLast);
		CHECK(t.y >= 0);
		CHECK(t.y + t.h <= 200);
		aLast = t.y;
		s.Wheel(-1);
	}
}
