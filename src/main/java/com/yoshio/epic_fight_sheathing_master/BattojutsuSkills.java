/*
 * Copyright (C) 2026 Yoshio255
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.yoshio.epic_fight_sheathing_master;

import yesman.epicfight.skill.BattojutsuPassive;
import yesman.epicfight.skill.Skill;
import yesman.epicfight.skill.weaponinnate.BattojutsuSkill;

// The katana's two skills, whoever provides them. EpicFight-Extra (required by Reforge) gives epicfight:uchigatana its own
// copies, which are not subclasses of Epic Fight's classes; they are matched by name so that the mod is not needed to run.
public final class BattojutsuSkills {
    private static final String EXTRA_DRAW = "com.asanginxst.epicfightx.skills.weapon_innate.BattojutsuSkillX";
    private static final String EXTRA_PASSIVE = "com.asanginxst.epicfightx.skills.weapon_passive.BattojutsuPassiveX";

    private BattojutsuSkills() {
    }

    public static boolean isDrawSkill(Skill skill) {
        return skill instanceof BattojutsuSkill || skill != null && EXTRA_DRAW.equals(skill.getClass().getName());
    }

    public static boolean isPassive(Skill skill) {
        return skill instanceof BattojutsuPassive || skill != null && EXTRA_PASSIVE.equals(skill.getClass().getName());
    }
}
