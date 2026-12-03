// PVZU: see AlmanacTouch.h.
#include "Mod/Engine/AlmanacTouch.h"

#include "Mod/AlmanacTouch.h"
#include "Mod/Engine/HoldInfo.h"
#include "Mod/Engine/ModAlmanac.h"
#include "Mod/Engine/ModPlants.h"
#include "Mod/Engine/OptionsPanel.h"
#include "Mod/Engine/World7EliteZombies.h"
#include "Mod/Layout.h"
#include "Mod/Touch.h"
#include "Mod/Unnamed/ModAlmanac.h"

#include "LawnApp.h"
#include "Resources.h"
#include "Lawn/Board.h"
#include "Lawn/Plant.h"
#include "Lawn/SeedPacket.h"
#include "Lawn/Zombie.h"
#include "Lawn/Widget/AlmanacDialog.h"
#include "Lawn/Widget/SeedChooserScreen.h"
#include "PvzpLib/PvzpCommon.h"
#include "PvzpLib/PvzpStringFile.h"
#include "graphics/Font.h"
#include "graphics/Graphics.h"
#include "widget/WidgetManager.h"

#include <cstdio>
#include <format>
#include <functional>

namespace pvzu::engine {

namespace {

bool TouchPress() { return HoverEndsOnLift(LastPointer()); }
bool VanillaInput(LawnApp* theApp) { return theApp->mPlayingDemoBuffer || theApp->mRecordingDemoBuffer; }
int Frame(LawnApp* theApp) { return static_cast<int>(theApp->mUpdateCount); }
std::string Translated(std::string_view s) { return std::string(PvzpStringTranslate(s)); }

AlmanacPageKind PageKind(const AlmanacDialog* d) {
	switch (d->mOpenPage) {
	case AlmanacPage::ALMANAC_PAGE_PLANTS: return AlmanacPageKind::Plants;
	case AlmanacPage::ALMANAC_PAGE_ZOMBIES: return AlmanacPageKind::Zombies;
	default: return AlmanacPageKind::Index;
	}
}

// The finger's (or mouse's) point in the dialog's own coordinates.
void LocalMouse(const AlmanacDialog* d, int& x, int& y) {
	x = d->mApp->mWidgetManager->mLastMouseX - d->mX;
	y = d->mApp->mWidgetManager->mLastMouseY - d->mY;
}

// What is under (x, y): a plant packet or a zombie window, as a HoldPress target.
int KeyAt(AlmanacDialog* d, int x, int y) {
	if (d->mOpenPage == AlmanacPage::ALMANAC_PAGE_PLANTS) {
		const SeedType aSeed = d->SeedHitTest(x, y);
		return aSeed == SeedType::SEED_NONE ? kHoldNoTarget : AlmanacSeedKey(static_cast<int>(aSeed));
	}
	if (d->mOpenPage == AlmanacPage::ALMANAC_PAGE_ZOMBIES) {
		const ZombieType aZombie = d->ZombieHitTest(x, y);
		return aZombie == ZombieType::ZOMBIE_INVALID ? kHoldNoTarget : AlmanacZombieKey(static_cast<int>(aZombie));
	}
	return kHoldNoTarget;
}

// A quick tap on a cell picks it (what vanilla's press did at once).
void Select(AlmanacDialog* d, int theKey) {
	if (AlmanacKeyIsZombie(theKey)) {
		const ZombieType aZombie = static_cast<ZombieType>(AlmanacKeyValue(theKey));
		if (aZombie != d->mSelectedZombie) {
			d->mSelectedZombie = aZombie;
			d->SetupZombie();
			d->mApp->PlaySample(Sexy::SOUND_TAP);
		}
	} else {
		const SeedType aSeed = static_cast<SeedType>(AlmanacKeyValue(theKey));
		if (aSeed != d->mSelectedSeed) {
			d->mSelectedSeed = aSeed;
			d->SetupPlant();
			d->mApp->PlaySample(Sexy::SOUND_TAP);
		}
	}
}

bool InBox(const InfoRect& r, int x, int y, int theSlackRight) {
	return x >= r.x && x < r.x + r.w + theSlackRight && y >= r.y && y < r.y + r.h;
}

// --- the info panel (the seed chooser's, for plants and zombies) ---------------------------------------------------
struct PanelInfo {
	std::string title;
	std::string body; // the game's colour codes
	bool hasStats = false;
	std::string cost, wait; // {KEYWORD}Cost:{STAT} 100
	std::function<void(Sexy::Graphics*, const InfoRect&)> picture; // drawn in the card art's place (at 2x the packet)
};

std::string PlantBody(SeedType theSeed) {
	std::string aPage;
	if (IsModSeed(theSeed))
		aPage = ModAlmanacPageText(theSeed);
	else if (const std::string aKey = std::format("[{}_DESCRIPTION]", GetPlantDefinition(theSeed).mPlantName); PvzpStringListExists(aKey))
		aPage = Translated(aKey);
	return "{NORMAL}" + (aPage.empty() ? Translated(Plant::GetToolTip(theSeed)) : aPage);
}

PanelInfo PlantPanel(SeedType theSeed) {
	PanelInfo p;
	p.title = Plant::GetNameString(theSeed, SeedType::SEED_NONE);
	p.body = PlantBody(theSeed);
	if (theSeed != SeedType::SEED_IMITATER) {
		const PlantDefinition& aDef = GetPlantDefinition(theSeed);
		const std::string aWait = aDef.mRefreshTime == 750 ? Translated("[WAIT_TIME_SHORT]") : aDef.mRefreshTime == 3000 ? Translated("[WAIT_TIME_LONG]")
			: aDef.mRefreshTime == 5000 ? Translated("[WAIT_TIME_VERY_LONG]")
			: unnamed::ModAlmanacRechargeSeconds(aDef.mRefreshTime) + " " + ModAlmanacSecondsWord();
		p.hasStats = true;
		p.cost = std::format("{{KEYWORD}}{}:{{STAT}} {}", Translated("[COST]"), aDef.mSeedCost);
		p.wait = std::format("{{KEYWORD}}{}:{{STAT}} {}", Translated("[WAIT_TIME]"), aWait);
	}
	p.picture = [theSeed](Sexy::Graphics* g, const InfoRect& r) {
		Sexy::Graphics aCard(*g);
		aCard.SetScale(kInfoPictureScale, kInfoPictureScale, static_cast<float>(r.x), static_cast<float>(r.y));
		DrawSeedPacket(&aCard, static_cast<float>(r.x), static_cast<float>(r.y), theSeed, SeedType::SEED_NONE, 0, 255, true, false);
	};
	return p;
}

PanelInfo ZombiePanel(LawnApp* theApp, ZombieType theZombie) {
	PanelInfo p;
	const bool aSilhouette = AlmanacZombieHasSilhouette(theApp, theZombie);
	const std::string aKey = AlmanacZombieNameKey(theZombie, GetZombieDefinition(theZombie).mZombieName);
	p.title = aSilhouette ? "???" : Translated(std::format("[{}]", aKey));
	if (AlmanacZombieHasDescription(theApp, theZombie)) {
		if (const std::string aText = std::format("[{}_DESCRIPTION]", aKey); PvzpStringListExists(aText))
			p.body = "{NORMAL}" + Translated(aText);
	} else {
		p.body = "{NORMAL}" + Translated("[NOT_ENCOUNTERED_YET]");
	}
	p.picture = [theApp, theZombie, aSilhouette](Sexy::Graphics* g, const InfoRect& r) {
		// the Almanac's window (76 px) at the card art's width, in the middle of the card art's height
		const float aScale = static_cast<float>(r.w) / 76.0f;
		const int aY = r.y + static_cast<int>((r.h - 76 * aScale) / 2);
		AlmanacDrawZombieWindow(theApp, g, theZombie, r.x, aY, aScale, false, aSilhouette);
	};
	return p;
}

// Draws the panel in screen space (theGraphics already shifted so that (0, 0) is the screen's corner).
void DrawInfoPanel(Sexy::Graphics& sg, const PanelInfo& theInfo) {
	const PlayLayout& pl = CurrentLayout();
	const bool aWide = pl.width > kVanillaWidth;
	const int aSafeL = aWide ? pl.safeLeft : 0, aSafeR = aWide ? pl.safeRight : 0;
	const InfoFit aFit = FitInfoText(theInfo.body, InfoBodyWidth(pl.width, aSafeL, aSafeR), InfoBodyMaxHeight(kLogicalHeight, false),
		HoldBodyLineHeight(), HoldBodyMeasure);
	const InfoPanelLayout l = LayoutInfoPanel(pl.width, kLogicalHeight, aSafeL, aSafeR, aFit.height, false);

	sg.SetColor(Sexy::Color(0, 0, 0, 120)); // dim what is behind it
	sg.FillRect(0, 0, pl.width, kLogicalHeight);
	PanelDrawFrame(&sg, l.panel.x, l.panel.y, l.panel.w, l.panel.h);

	Sexy::_Font* tf = Sexy::FONT_DWARVENTODCRAFT24;
	PvzpDrawString(&sg, theInfo.title, l.title.x + l.title.w / 2, l.title.y + (l.title.h + tf->GetAscent()) / 2 - 4, tf, Sexy::Color(224, 187, 98),
		DS_ALIGN_CENTER);
	if (theInfo.picture)
		theInfo.picture(&sg, l.picture);

	if (theInfo.hasStats) { // cost and recharge on the ledge's stone, centred, a wide gap between them
		const int aMaxW = static_cast<int>(l.stats.w / kInfoTextScale) / 2;
		const std::vector<InfoLine> aCost = WrapInfoText(theInfo.cost, aMaxW, HoldBodyMeasure);
		const std::vector<InfoLine> aWait = WrapInfoText(theInfo.wait, aMaxW, HoldBodyMeasure);
		if (!aCost.empty() && !aWait.empty()) {
			auto aWidth = [](const InfoLine& line) {
				int w = 0;
				for (const InfoRun& r : line.runs)
					w += HoldBodyMeasure(r.text);
				return static_cast<int>(w * kInfoTextScale);
			};
			constexpr int kGap = 48;
			const int aCostW = aWidth(aCost.front()), aWaitW = aWidth(aWait.front());
			const int aX = l.stats.x + (l.stats.w - aCostW - kGap - aWaitW) / 2;
			const int aY = l.stats.y + (l.stats.h - static_cast<int>(HoldBodyLineHeight() * kInfoTextScale)) / 2;
			DrawHoldLines(&sg, {aCost.front()}, aX, aY, kInfoTextScale, true);
			DrawHoldLines(&sg, {aWait.front()}, aX + aCostW + kGap, aY, kInfoTextScale, true);
		}
	}
	DrawHoldLines(&sg, aFit.lines, l.body.x, l.body.y, aFit.scale);
	if (aFit.clipped)
		std::fprintf(stderr, "PVZU almanac touch: panel text \"%s\" CLIPPED (%d lines)\n", theInfo.title.c_str(), static_cast<int>(aFit.lines.size()));
}

} // namespace

// --- AlmanacDialog -------------------------------------------------------------------------------------------------
void AlmanacTouchReset(AlmanacDialog* theDialog) {
	AlmanacTouchState& s = theDialog->mPvzu;
	s.scroll.Reset();
	s.hold.Reset();
	s.nav.Reset();
	s.textBox = {};
	s.logged = false;
}

bool AlmanacTouchDown(AlmanacDialog* theDialog, int x, int y) {
	AlmanacTouchState& s = theDialog->mPvzu;
	if (const AlmanacNav aNav = AlmanacNavAt(PageKind(theDialog), x, y); aNav != AlmanacNav::None) {
		s.nav.Down(aNav);
		theDialog->mApp->PlaySample(aNav == AlmanacNav::Zombies ? Sexy::SOUND_GRAVEBUTTON : Sexy::SOUND_TAP);
		return true;
	}
	if (s.textBox.w > 0 && s.scroll.Scrollable() && InBox(s.textBox, x, y, kScrollBarW + 8)) {
		s.scroll.Down(y);
		return true;
	}
	if (TouchPress() && !VanillaInput(theDialog->mApp)) {
		if (const int aKey = KeyAt(theDialog, x, y); aKey != kHoldNoTarget) {
			s.hold.Down(aKey, Frame(theDialog->mApp));
			s.downX = x;
			s.downY = y;
			s.logged = false;
			std::fprintf(stderr, "PVZU almanac touch: down on %s %d frame %d\n", AlmanacKeyIsZombie(aKey) ? "zombie" : "plant", AlmanacKeyValue(aKey),
				Frame(theDialog->mApp));
			return true;
		}
	}
	return false;
}

bool AlmanacTouchUp(AlmanacDialog* theDialog, int x, int y) {
	AlmanacTouchState& s = theDialog->mPvzu;
	bool aHandled = false;
	if (s.scroll.Pressed()) {
		s.scroll.Up();
		aHandled = true;
	}
	if (s.hold.Active()) {
		aHandled = true;
		const int aKey = s.hold.Target();
		const HoldPress::Lift aLift = s.hold.Up(Frame(theDialog->mApp), KeyAt(theDialog, x, y));
		std::fprintf(stderr, "PVZU almanac touch: lift %s %d frame %d %s\n", AlmanacKeyIsZombie(aKey) ? "zombie" : "plant", AlmanacKeyValue(aKey),
			Frame(theDialog->mApp), aLift == HoldPress::Lift::Tap ? "tap (picked)" : "hold (no change)");
		if (aLift == HoldPress::Lift::Tap)
			Select(theDialog, aKey);
	}
	if (s.nav.Target() != AlmanacNav::None) {
		switch (s.nav.Up(AlmanacNavAt(PageKind(theDialog), x, y))) {
		case AlmanacNav::Plants: theDialog->SetPage(AlmanacPage::ALMANAC_PAGE_PLANTS); break;
		case AlmanacNav::Zombies: theDialog->SetPage(AlmanacPage::ALMANAC_PAGE_ZOMBIES); break;
		case AlmanacNav::Index: theDialog->SetPage(AlmanacPage::ALMANAC_PAGE_INDEX); break;
		case AlmanacNav::Close: theDialog->mApp->KillAlmanacDialog(); break; // the dialog is gone: touch nothing of it after this
		case AlmanacNav::None: break;
		}
		return true;
	}
	return aHandled;
}

void AlmanacTouchDrag(AlmanacDialog* theDialog, int /*x*/, int y) {
	AlmanacTouchState& s = theDialog->mPvzu;
	if (s.scroll.Pressed())
		s.scroll.Drag(y);
}

void AlmanacTouchWheel(AlmanacDialog* theDialog, int theDelta) {
	AlmanacTouchState& s = theDialog->mPvzu;
	if (s.scroll.Scrollable())
		s.scroll.Wheel(theDelta);
}

void AlmanacTouchUpdate(AlmanacDialog* theDialog) {
	AlmanacTouchState& s = theDialog->mPvzu;
	if (!s.hold.Active())
		return;
	if ((theDialog->mApp->mWidgetManager->mDownButtons & 1) == 0) { // the lift went elsewhere (another dialog took it)
		s.hold.Reset();
		return;
	}
	int x, y;
	LocalMouse(theDialog, x, y);
	s.hold.Update(Frame(theDialog->mApp), KeyAt(theDialog, x, y));
	if (s.hold.PanelShown() && !s.logged) {
		s.logged = true;
		std::fprintf(stderr, "PVZU almanac touch: panel %s %d frame %d\n", AlmanacKeyIsZombie(s.hold.Target()) ? "zombie" : "plant",
			AlmanacKeyValue(s.hold.Target()), Frame(theDialog->mApp));
	}
}

void DrawAlmanacText(AlmanacDialog* theDialog, Sexy::Graphics* g, const std::string& theText, const Sexy::Rect& theBox, int theAlign) {
	AlmanacTouchState& s = theDialog->mPvzu;
	const DrawStringJustification aAlign = static_cast<DrawStringJustification>(theAlign);
	const Sexy::Color aInk(40, 50, 90);
	const std::string aFinal(PvzpStringTranslate(theText));
	// the whole text laid out in the box's width: how tall it is (the height of the rect only matters for vertical centring)
	const Sexy::Rect aTall(theBox.mX, theBox.mY, theBox.mWidth, 4000);
	const int aContentH = PvzpDrawStringWrappedHelper(g, aFinal, aTall, Sexy::FONT_BRIANNETOD12, aInk, aAlign, false);
	s.textBox = {theBox.mX, theBox.mY, theBox.mWidth, theBox.mHeight};
	s.scroll.SetMetrics(theBox.mHeight, aContentH);
	if (!s.scroll.Scrollable()) { // it fits: exactly as vanilla draws it
		PvzpDrawStringWrapped(g, theText, theBox, Sexy::FONT_BRIANNETOD12, aInk, aAlign);
		return;
	}
	{ // clipped to the box, moved up by the scroll (the clip is set first: it is kept in screen coordinates)
		Sexy::Graphics aClipped(*g);
		aClipped.SetClipRect(theBox.mX, theBox.mY, theBox.mWidth, theBox.mHeight);
		aClipped.mTransY -= static_cast<float>(s.scroll.Offset());
		PvzpDrawStringWrappedHelper(&aClipped, aFinal, aTall, Sexy::FONT_BRIANNETOD12, aInk, aAlign, true);
	}
	// the scroll bar, just right of the box: a faint track and a darker thumb
	const InfoRect aTrack{theBox.mX + theBox.mWidth + 3, theBox.mY, kScrollBarW, theBox.mHeight};
	const InfoRect aThumb = s.scroll.Thumb(aTrack);
	Sexy::Graphics aBar(*g);
	aBar.SetColor(Sexy::Color(40, 50, 90, 50));
	aBar.FillRect(aTrack.x, aTrack.y, aTrack.w, aTrack.h);
	aBar.SetColor(Sexy::Color(40, 50, 90, 200));
	aBar.FillRect(aThumb.x, aThumb.y, aThumb.w, aThumb.h);
}

void DrawAlmanacTouch(AlmanacDialog* theDialog, Sexy::Graphics* g) {
	AlmanacTouchState& s = theDialog->mPvzu;
	if (!s.hold.PanelShown())
		return;
	const int aKey = s.hold.Target();
	Sexy::Graphics sg(*g); // screen space
	sg.mTransX -= static_cast<float>(theDialog->mX);
	sg.mTransY -= static_cast<float>(theDialog->mY);
	if (AlmanacKeyIsZombie(aKey))
		DrawInfoPanel(sg, ZombiePanel(theDialog->mApp, static_cast<ZombieType>(AlmanacKeyValue(aKey))));
	else
		DrawInfoPanel(sg, PlantPanel(static_cast<SeedType>(AlmanacKeyValue(aKey))));
}

// --- seed chooser: a zombie of the lawn preview ----------------------------------------------------------------------
namespace {

struct ZombieHold {
	HoldPress press;
	ZombieType type = ZombieType::ZOMBIE_INVALID;
	bool logged = false;
} gZombieHold;

// The preview zombie under a chooser-local point (what the chooser's own press tests: the cutscene's zombies).
ZombieType PreviewZombieAt(SeedChooserScreen* theScreen, int x, int y) {
	if (!theScreen->mBoard)
		return ZombieType::ZOMBIE_INVALID;
	Zombie* aZombie = theScreen->mBoard->ZombieHitTest(x - theScreen->mBoard->mX, y - theScreen->mBoard->mY);
	return aZombie && aZombie->mFromWave == Zombie::ZOMBIE_WAVE_CUTSCENE && aZombie->mZombieType != ZombieType::ZOMBIE_REDEYE_GARGANTUAR
		? aZombie->mZombieType : ZombieType::ZOMBIE_INVALID; // (the chooser does not open the red-eyed Gargantuar either)
}

} // namespace

bool ChooserZombieHoldDown(SeedChooserScreen* theScreen, ZombieType theZombie, int /*x*/, int /*y*/, int theClickCount) {
	if (theZombie == ZombieType::ZOMBIE_INVALID || theClickCount <= 0 || !TouchPress() || VanillaInput(theScreen->mApp))
		return false;
	gZombieHold = ZombieHold{};
	gZombieHold.type = theZombie;
	gZombieHold.press.Down(static_cast<int>(theZombie), Frame(theScreen->mApp));
	std::fprintf(stderr, "PVZU almanac touch: chooser down on zombie %d frame %d\n", static_cast<int>(theZombie), Frame(theScreen->mApp));
	return true;
}

bool ChooserZombieHoldUp(SeedChooserScreen* theScreen, int x, int y, ZombieType* theZombie) {
	if (!gZombieHold.press.Active())
		return false;
	const ZombieType aType = gZombieHold.type;
	const HoldPress::Lift aLift = gZombieHold.press.Up(Frame(theScreen->mApp), static_cast<int>(PreviewZombieAt(theScreen, x, y)));
	std::fprintf(stderr, "PVZU almanac touch: chooser lift zombie %d frame %d %s\n", static_cast<int>(aType), Frame(theScreen->mApp),
		aLift == HoldPress::Lift::Tap ? "tap (opens the Almanac)" : "hold (no change)");
	gZombieHold.logged = false;
	if (aLift != HoldPress::Lift::Tap)
		return false;
	if (theZombie)
		*theZombie = aType;
	return true;
}

void ChooserZombieHoldUpdate(SeedChooserScreen* theScreen) {
	if (!gZombieHold.press.Active())
		return;
	if ((theScreen->mApp->mWidgetManager->mDownButtons & 1) == 0) { // the lift went elsewhere (a dialog took it)
		gZombieHold.press.Reset();
		return;
	}
	gZombieHold.press.Update(Frame(theScreen->mApp), static_cast<int>(PreviewZombieAt(theScreen, theScreen->mLastMouseX, theScreen->mLastMouseY)));
	if (gZombieHold.press.PanelShown() && !gZombieHold.logged) {
		gZombieHold.logged = true;
		std::fprintf(stderr, "PVZU almanac touch: chooser panel zombie %d frame %d\n", static_cast<int>(gZombieHold.type), Frame(theScreen->mApp));
	}
}

void DrawChooserZombieHoldInfo(SeedChooserScreen* theScreen, Sexy::Graphics* g) {
	if (!gZombieHold.press.PanelShown())
		return;
	Sexy::Graphics sg(*g); // screen space (the chooser sits right of the left safe inset on a wide screen)
	sg.mTransX -= static_cast<float>(theScreen->mX);
	sg.mTransY -= static_cast<float>(theScreen->mY);
	DrawInfoPanel(sg, ZombiePanel(theScreen->mApp, gZombieHold.type));
}

void ChooserZombieHoldReset() { gZombieHold = ZombieHold{}; }

} // namespace pvzu::engine
