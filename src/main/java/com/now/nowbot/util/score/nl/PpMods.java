package com.now.nowbot.util.score.nl;

final class PpMods {
    static final String CEL = "s.mods.all(mod, mod.acronym in ['NF', 'SD', 'PF', 'AC', 'MU']"
            + " || (mod.acronym in ['DT', 'NC'] && (!has(mod.speedChange) || mod.speedChange == 1.5))"
            + " || (mod.acronym in ['HT', 'DC'] && (!has(mod.speedChange) || mod.speedChange == 0.75))"
            + " || (mod.acronym == 'EZ' && (s.mode == 'TAIKO' || !has(mod.retries) || mod.retries == 2.0))"
            + " || (mod.acronym == 'HD' && (s.mode != 'OSU' || !has(mod.onlyFadeApproachCircles) || mod.onlyFadeApproachCircles == false))"
            + " || (mod.acronym == 'FL' && (!has(mod.sizeMultiplier) || mod.sizeMultiplier == 1.0)"
            + " && (!has(mod.comboBasedSize) || mod.comboBasedSize == (s.mode != 'MANIA'))"
            + " && (s.mode != 'OSU' || !has(mod.followDelay) || mod.followDelay == 120.0))"
            + " || (mod.acronym == 'HR' && s.mode in ['OSU', 'TAIKO', 'CATCH'])"
            + " || (mod.acronym == 'NS' && s.mode in ['OSU', 'CATCH'])"
            + " || (mod.acronym == 'SG' && s.mode in ['OSU', 'TAIKO'])"
            + " || (s.mode == 'OSU' && mod.acronym in ['AL', 'BL', 'SO', 'TC', 'TD'])"
            + " || (s.mode == 'TAIKO' && mod.acronym == 'SW')"
            + " || (s.mode == 'MANIA' && mod.acronym in ['MR', 'FI', 'CO', '4K', '5K', '6K', '7K', '8K', '9K']))";
}
