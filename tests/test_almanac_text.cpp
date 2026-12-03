// The pack's English Almanac pages for every plant and zombie (strings/en-corrections-zz-almanac.txt): the file exists
// for all 49 plants and 33 zombies, uses only the game's colour codes, is plain ASCII (the fonts have no other letters)
// and stays a size a page can show (a longer page scrolls, but a wall of text is not a page).
#include "doctest/doctest.h"

#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <map>
#include <regex>
#include <set>
#include <sstream>
#include <string>
#include <vector>

namespace fs = std::filesystem;

namespace {

fs::path PackDir() {
	const char* home = std::getenv("HOME");
	return std::getenv("PVZU_PACK_DIR") ? fs::path(std::getenv("PVZU_PACK_DIR")) : fs::path(home ? home : "") / "pvz-unnamed-pack";
}

// "[KEY]" starts an entry; its text runs to the next "[KEY]" (comment lines "#" and blank trailing lines are not text).
std::map<std::string, std::string> ReadEntries(const fs::path& theFile, std::vector<std::string>* theOrder = nullptr) {
	std::ifstream in(theFile, std::ios::binary);
	std::map<std::string, std::string> out;
	std::string line, key;
	const std::regex aKey("^\\[([A-Z0-9_]+)\\]\\s*$");
	std::smatch m;
	while (std::getline(in, line)) {
		if (!line.empty() && line.back() == '\r')
			line.pop_back();
		if (std::regex_match(line, m, aKey)) {
			key = m[1];
			REQUIRE_MESSAGE(out.count(key) == 0, "duplicate key " << key);
			out[key] = "";
			if (theOrder)
				theOrder->push_back(key);
		} else if (!key.empty() && !line.starts_with("#")) {
			std::string& text = out[key];
			text += (text.empty() ? "" : "\n") + line;
		}
	}
	for (auto& [k, v] : out)
		while (!v.empty() && v.back() == '\n')
			v.pop_back();
	return out;
}

// What a page shows: the text without its {COLOUR} codes.
std::string Visible(const std::string& s) { return std::regex_replace(s, std::regex("\\{[A-Z]+\\}"), ""); }

const std::vector<std::string> kPlants = {
	"PEASHOOTER", "SUNFLOWER", "CHERRY_BOMB", "WALL_NUT", "POTATO_MINE", "SNOW_PEA", "CHOMPER", "REPEATER", "PUFF_SHROOM",
	"SUN_SHROOM", "FUME_SHROOM", "GRAVE_BUSTER", "HYPNO_SHROOM", "SCAREDY_SHROOM", "ICE_SHROOM", "DOOM_SHROOM", "LILY_PAD",
	"SQUASH", "THREEPEATER", "TANGLE_KELP", "JALAPENO", "SPIKEWEED", "TORCHWOOD", "TALL_NUT", "SEA_SHROOM", "PLANTERN", "CACTUS",
	"BLOVER", "SPLIT_PEA", "STARFRUIT", "PUMPKIN", "MAGNET_SHROOM", "CABBAGE_PULT", "FLOWER_POT", "KERNEL_PULT", "COFFEE_BEAN",
	"GARLIC", "UMBRELLA_LEAF", "MARIGOLD", "MELON_PULT", "GATLING_PEA", "TWIN_SUNFLOWER", "GLOOM_SHROOM", "CATTAIL",
	"WINTER_MELON", "GOLD_MAGNET", "SPIKEROCK", "COB_CANNON", "IMITATER"};

// The Almanac's 26 zombie pages, the six ZomBotany zombies and the Giga-gargantuar (33 windows).
const std::vector<std::string> kZombies = {
	"ZOMBIE", "FLAG_ZOMBIE", "CONEHEAD_ZOMBIE", "POLE_VAULTING_ZOMBIE", "BUCKETHEAD_ZOMBIE", "NEWSPAPER_ZOMBIE",
	"SCREEN_DOOR_ZOMBIE", "FOOTBALL_ZOMBIE", "DANCING_ZOMBIE", "BACKUP_DANCER", "DUCKY_TUBE_ZOMBIE", "SNORKEL_ZOMBIE", "ZOMBONI",
	"ZOMBIE_BOBSLED_TEAM", "DOLPHIN_RIDER_ZOMBIE", "JACK_IN_THE_BOX_ZOMBIE", "BALLOON_ZOMBIE", "DIGGER_ZOMBIE", "POGO_ZOMBIE",
	"ZOMBIE_YETI", "BUNGEE_ZOMBIE", "LADDER_ZOMBIE", "CATAPULT_ZOMBIE", "GARGANTUAR", "IMP", "BOSS", "PEASHOOTER_ZOMBIE",
	"WALLNUT_ZOMBIE", "JALAPENO_ZOMBIE", "GATLING_PEA_ZOMBIE", "SQUASH_ZOMBIE", "TALLNUT_ZOMBIE", "REDEYED_GARGANTUAR"};

} // namespace

TEST_CASE("AlmanacTextListsHaveTheGamesCounts") {
	CHECK(kPlants.size() == 49);
	CHECK(kZombies.size() == 33);
	CHECK(std::set<std::string>(kPlants.begin(), kPlants.end()).size() == kPlants.size());
	CHECK(std::set<std::string>(kZombies.begin(), kZombies.end()).size() == kZombies.size());
}

TEST_CASE("AlmanacTextEveryPlantAndZombieHasAPage") {
	const fs::path aFile = PackDir() / "strings" / "en-corrections-zz-almanac.txt";
	if (!fs::exists(aFile)) {
		MESSAGE("pack not here, skipped: " << aFile.string());
		return;
	}
	const auto aEntries = ReadEntries(aFile);
	const std::set<std::string> aCodes = {"NORMAL", "KEYWORD", "STAT", "NOCTURNAL", "AQUATIC", "SHORTLINE"};
	const std::regex aCode("\\{([A-Za-z0-9]+)\\}");
	std::set<std::string> aWanted;
	for (const auto& n : kPlants)
		aWanted.insert(n + "_DESCRIPTION");
	for (const auto& n : kZombies)
		aWanted.insert(n + "_DESCRIPTION");
	for (const std::string& aKey : aWanted) {
		INFO(aKey);
		REQUIRE(aEntries.count(aKey) == 1);
		const std::string& aText = aEntries.at(aKey);
		CHECK_FALSE(aText.empty());
		CHECK(aText.starts_with("{NORMAL}") == false); // the first line is the facts line (or the sleeping / water note)
		for (std::sregex_iterator it(aText.begin(), aText.end(), aCode), end; it != end; ++it)
			CHECK_MESSAGE(aCodes.count((*it)[1]) == 1, "unknown colour code {" << (*it)[1] << "}");
		for (unsigned char c : aText)
			CHECK_MESSAGE(c < 0x80, "non-ASCII byte in " << aKey);
		const std::string aVisible = Visible(aText);
		CHECK(aVisible.size() <= 520); // about 12 lines of the 258 px box: a longer page scrolls, but should not need to
		CHECK(aVisible.size() >= 30);
	}
	// nothing else in the file: no stray keys that the game would never look up
	for (const auto& [aKey, aText] : aEntries)
		CHECK_MESSAGE(aWanted.count(aKey) == 1, "unused key " << aKey);
}

TEST_CASE("AlmanacTextPlantPagesSayWhatTheyNeed") {
	const fs::path aFile = PackDir() / "strings" / "en-corrections-zz-almanac.txt";
	if (!fs::exists(aFile)) {
		MESSAGE("pack not here, skipped: " << aFile.string());
		return;
	}
	const auto aEntries = ReadEntries(aFile);
	// the upgrade plants state what goes under them
	for (const auto& [aPlant, aBase] : std::vector<std::pair<std::string, std::string>>{{"GATLING_PEA", "Repeater"},
		     {"TWIN_SUNFLOWER", "Sunflower"}, {"GLOOM_SHROOM", "Fume-shroom"}, {"WINTER_MELON", "Melon-pult"},
		     {"GOLD_MAGNET", "Magnet-shroom"}, {"SPIKEROCK", "Spikeweed"}}) {
		INFO(aPlant);
		const std::string aText = Visible(aEntries.at(aPlant + "_DESCRIPTION"));
		CHECK(aText.find("Needs:") != std::string::npos);
		CHECK(aText.find(aBase) != std::string::npos);
	}
	// the zombies' toughness uses the port's rules (SOURCES-*.md): these three are the ones that differ from vanilla
	CHECK(Visible(aEntries.at("FLAG_ZOMBIE_DESCRIPTION")).find("640") != std::string::npos);
	CHECK(Visible(aEntries.at("FOOTBALL_ZOMBIE_DESCRIPTION")).find("3070") != std::string::npos);
	CHECK(Visible(aEntries.at("REDEYED_GARGANTUAR_DESCRIPTION")).find("7200") != std::string::npos);
}
