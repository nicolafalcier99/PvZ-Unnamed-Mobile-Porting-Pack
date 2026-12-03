// PVZU: engine side of the Almanac's touch fit (rules in Mod/AlmanacTouch.h).
//
// AlmanacDialog calls these from one `// PVZU:` line each. A mouse keeps vanilla's immediate pick on a press; only the
// buttons, the text box and the hold-for-info panel are new for every pointer.
//
// Hold-for-info (touch only): a finger held on a plant packet or a zombie window shows the seed chooser's big panel
// (name, picture, text) in the middle of the screen until the finger lifts or leaves; the lift then changes nothing.
// A quick tap picks on the lift. The same panel opens in the seed chooser on a zombie of the lawn preview (a hold
// shows it, a tap opens that zombie's Almanac page as before).
//
// Mac check: "-pvzu-input" with fdown / fup on a packet or a window; stderr prints "PVZU almanac touch: ..." lines.
#pragma once

#include "ConstEnums.h"
#include "misc/Rect.h"

#include <string>

class AlmanacDialog;
class LawnApp;
class SeedChooserScreen;
namespace Sexy {
class Graphics;
} // namespace Sexy

namespace pvzu::engine {

// --- AlmanacDialog -------------------------------------------------------------------------------------------------
void AlmanacTouchReset(AlmanacDialog* theDialog);                 // a new page, or another plant / zombie: text back to its start
bool AlmanacTouchDown(AlmanacDialog* theDialog, int x, int y);    // true: a button, the text box or a held cell took the press
bool AlmanacTouchUp(AlmanacDialog* theDialog, int x, int y);      // true: handled (the dialog may be gone: do not touch it after)
void AlmanacTouchDrag(AlmanacDialog* theDialog, int x, int y);
void AlmanacTouchWheel(AlmanacDialog* theDialog, int theDelta);
void AlmanacTouchUpdate(AlmanacDialog* theDialog);                // hold timing
// The page text, clipped to theBox: as vanilla draws it when it fits; otherwise it scrolls and a bar shows.
// theAlign is a DrawStringJustification (ConstEnums.h), passed as an int.
void DrawAlmanacText(AlmanacDialog* theDialog, Sexy::Graphics* g, const std::string& theText, const Sexy::Rect& theBox, int theAlign);
void DrawAlmanacTouch(AlmanacDialog* theDialog, Sexy::Graphics* g); // the hold panel, last (over everything)

// --- seed chooser: a zombie of the lawn preview --------------------------------------------------------------------
// SeedChooserScreen::MouseDown at the zombie test: true = a touch press, the Almanac opens on a quick lift.
bool ChooserZombieHoldDown(SeedChooserScreen* theScreen, ZombieType theZombie, int x, int y, int theClickCount);
// SeedChooserScreen::MouseUp: true = a quick tap (open that zombie's Almanac page); *theZombie is its type.
bool ChooserZombieHoldUp(SeedChooserScreen* theScreen, int x, int y, ZombieType* theZombie);
void ChooserZombieHoldUpdate(SeedChooserScreen* theScreen);
void DrawChooserZombieHoldInfo(SeedChooserScreen* theScreen, Sexy::Graphics* g);
void ChooserZombieHoldReset();

} // namespace pvzu::engine
