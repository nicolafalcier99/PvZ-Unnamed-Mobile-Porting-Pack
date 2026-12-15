// PVZU: restart the whole app after a change that needs a fresh start (Unnamed Mode, Chinese Text, imported mod art),
// so players never have to close and reopen the game themselves (easy start, 2026-12-15).
// Android: asks PvZPortableActivity.pvzuRestartApp() (a tiny activity in its own process starts the game again).
// Other platforms: returns false and the caller shows its "close and reopen" message as before.
#pragma once

namespace pvzu::engine {

// True when a restart is on its way (the process ends soon after).
bool RestartApp();

}
