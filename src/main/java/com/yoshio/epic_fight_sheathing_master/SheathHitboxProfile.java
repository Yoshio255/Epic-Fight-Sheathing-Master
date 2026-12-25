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

import java.util.HashMap;
import java.util.Map;

// Per-weapon-tag collision-box layout for SheathCollisionSystem. Each
// tag ("tachi", "uchigatana", "sword", "longsword" — dagger never calls in,
// see SheathCollisionSystem) gets its own independent set of values, since
// each sheath's visible size/shape along the blade is different and needs
// its own /efsm hitbox <tag> ... tuning pass. Boxes are chained along the
// sheath in LOCAL space: box i sits at (offset + i*step), see
// SheathCollisionSystem.localPointToWorldPos.
public class SheathHitboxProfile {

    public volatile float halfSizeX, halfSizeY, halfSizeZ;
    public volatile float offsetX, offsetY, offsetZ;
    public volatile float stepX, stepY, stepZ;
    public volatile int count;

    private final float defHalfSizeX, defHalfSizeY, defHalfSizeZ;
    private final float defOffsetX, defOffsetY, defOffsetZ;
    private final float defStepX, defStepY, defStepZ;
    private final int defCount;

    public SheathHitboxProfile(
            float halfSizeX, float halfSizeY, float halfSizeZ,
            float offsetX, float offsetY, float offsetZ,
            float stepX, float stepY, float stepZ,
            int count) {
        this.halfSizeX = this.defHalfSizeX = halfSizeX;
        this.halfSizeY = this.defHalfSizeY = halfSizeY;
        this.halfSizeZ = this.defHalfSizeZ = halfSizeZ;
        this.offsetX = this.defOffsetX = offsetX;
        this.offsetY = this.defOffsetY = offsetY;
        this.offsetZ = this.defOffsetZ = offsetZ;
        this.stepX = this.defStepX = stepX;
        this.stepY = this.defStepY = stepY;
        this.stepZ = this.defStepZ = stepZ;
        this.count = this.defCount = count;
    }

    public void reset() {
        halfSizeX = defHalfSizeX;
        halfSizeY = defHalfSizeY;
        halfSizeZ = defHalfSizeZ;
        offsetX = defOffsetX;
        offsetY = defOffsetY;
        offsetZ = defOffsetZ;
        stepX = defStepX;
        stepY = defStepY;
        stepZ = defStepZ;
        count = defCount;
    }

    public void setHalfSize(String axis, float value) {
        switch (axis) {
            case "x" -> halfSizeX = value;
            case "y" -> halfSizeY = value;
            case "z" -> halfSizeZ = value;
        }
    }

    public void setOffset(String axis, float value) {
        switch (axis) {
            case "x" -> offsetX = value;
            case "y" -> offsetY = value;
            case "z" -> offsetZ = value;
        }
    }

    public void setStep(String axis, float value) {
        switch (axis) {
            case "x" -> stepX = value;
            case "y" -> stepY = value;
            case "z" -> stepZ = value;
        }
    }

    public void setCount(int value) {
        count = Math.max(1, value);
    }

    @Override
    public String toString() {
        return String.format("halfSize=(%.3f, %.3f, %.3f) offset=(%.3f, %.3f, %.3f) step=(%.3f, %.3f, %.3f) count=%d",
                halfSizeX, halfSizeY, halfSizeZ, offsetX, offsetY, offsetZ, stepX, stepY, stepZ, count);
    }

    public static final Map<String, SheathHitboxProfile> REGISTRY = new HashMap<>();

    static {
        REGISTRY.put("tachi",      new SheathHitboxProfile(0.12f, 0.12f, 0.12f, 0f, 0f, 0f, -0.35f, -0.3f, 0f, 3));
        REGISTRY.put("uchigatana", new SheathHitboxProfile(0.10f, 0.12f, 0.12f, 0f, 0f, -0.1f, 0f, -0.45f, -0.01f, 3));
        REGISTRY.put("sword",      new SheathHitboxProfile(0.12f, 0.12f, 0.12f, 0f, 0f, 0f, 0f, 0.3f, -0.05f, 3));
        REGISTRY.put("longsword",  new SheathHitboxProfile(0.12f, 0.12f, 0.12f, 0f, 0f, 0f, 0f, 0.5f, 0.07f, 3));
        // Weapon BODIES (no sheath) — collision is checked at the body's own
        // render origin. Untuned single-box starting point: tune the
        // count/step per weapon with /efsm hitbox <tag> ....
        REGISTRY.put("greatsword", new SheathHitboxProfile(0.15f, 0.15f, 0.15f, 0f, -0.5f, 0f, 0f, 0.3f, -0.05f, 7));
        // EFN mesh weapon bodies, keyed like TuneableOffset (item id with ':' → '.').
        // Local frame = the weapon's Tool_R joint space: the blade runs along -z
        // from the grip, rising slightly in +y. Untuned starting point.
        REGISTRY.put("efn.air_tachi", new SheathHitboxProfile(0.10f, 0.10f, 0.10f, 0f, 0.1f, -0.35f, 0f, 0.025f, -0.25f, 5)); // tuned in game
        // co_tachi: boxes sit on the SCABBARD, in its Torso-joint frame (model space
        // minus the joint at y=0.814): from the mouth (-0.25, 0.156, -0.58) towards the
        // tip (-0.25, -0.314, 1.19), starting 0.2 in, 0.33 apart. Computed from the
        // mesh, then tuned in game (step z 0.3, count 6).
        REGISTRY.put("efn.co_tachi", new SheathHitboxProfile(0.10f, 0.10f, 0.10f, -0.25f, 0.105f, -0.387f, 0f, -0.085f, 0.30f, 6));
        // sword_of_pioneer: scabbard boxes in its Torso-joint frame, mouth (-0.29, 0.21, -0.45)
        // towards the tip (-0.29, -0.41, 0.97). Computed from the mesh, untuned.
        REGISTRY.put("efn.sword_of_pioneer", new SheathHitboxProfile(0.10f, 0.10f, 0.10f, -0.29f, 0.126f, -0.267f, 0f, -0.12f, 0.275f, 5));
        // ruinsgreatsword: bare blade in the Tool_R frame, running along -z from the
        // guard (z≈-0.8) to the tip (z≈-2.6) and dropping slightly (y -0.2 → -0.4);
        // the blade is wide (0.45) and thin (0.1). Tuned in game (8 boxes from the grip).
        REGISTRY.put("efn.ruinsgreatsword", new SheathHitboxProfile(0.07f, 0.20f, 0.12f, 0f, 0f, 0f, 0f, 0f, -0.37f, 8));
        // nf_shortsword(_2): the boxes sit on the box SHEATH, in the sheath's own frame (centre of
        // the sheath, z along its axis, +z = mouth, ~1.04 long): 4 boxes from just behind the
        // mouth to the tip. Computed from the sheath size, untuned in this frame.
        for (String key : new String[]{"efn.nf_shortsword", "efn.nf_shortsword_2"}) {
            REGISTRY.put(key, new SheathHitboxProfile(0.08f, 0.08f, 0.08f, 0f, 0f, 0.36f, 0f, 0f, -0.28f, 4));
        }
        // meen_spear: a 4.5-long spear in the Tool_R frame; the shaft rises ~10 degrees towards the
        // tip: butt at z +2.0 (y -0.35) to tip at z -2.4 (y +0.40). 16 boxes. Untuned.
        REGISTRY.put("efn.meen_spear", new SheathHitboxProfile(0.09f, 0.09f, 0.14f, 0f, -0.35f, 1.9f, 0f, 0.05f, -0.28f, 16));
        // crescent_moon: 3.8 long in the Tool_R frame, butt at z +1.14 to the tip at z -2.7, axis at
        // y ~ +0.04; handle half-width 0.05, the head (z -1.4..-1.8) 0.14 wide. 14 boxes. Untuned.
        REGISTRY.put("efn.crescent_moon", new SheathHitboxProfile(0.12f, 0.12f, 0.14f, 0f, 0.04f, 1.0f, 0f, 0f, -0.28f, 14));
        // thornwheel: Tool_R frame, pole butt at z +1.25, the wheel (1.5 across, 0.4 thick, centre
        // y ~ +0.22) from z -0.8 to the end at z -2.45. 11 boxes from the butt. Untuned.
        REGISTRY.put("efn.thornwheel", new SheathHitboxProfile(0.2f, 0.3f, 0.2f, 0.02f, 0.05f, 1.0f, 0f, 0f, -0.33f, 11));
        // crimson_moon (scythe), Tool_R frame. Shaft: x -0.05..0, y ~0, from the butt (z +2.04) to z ~0,
        // 7 boxes. Blade head ("_blade"): a crescent in the y-z plane, thin in x (0.11); one straight chain
        // from the upper tip (y +0.6, z -0.75) down to the lower tip (y -1.1, z -0.35), 7 boxes. Untuned.
        REGISTRY.put("efn.crimson_moon", new SheathHitboxProfile(0.09f, 0.09f, 0.16f, -0.025f, 0f, 1.9f, 0f, 0f, -0.3f, 7));
        REGISTRY.put("efn.crimson_moon_blade", new SheathHitboxProfile(0.10f, 0.14f, 0.12f, -0.025f, 0.6f, -0.75f, 0f, -0.26f, 0.065f, 7));
        // exsiliumgladius / fire_exsiliumgladius (Exile Blade pair): bare blades in the Tool_R frame, grip near z 0,
        // blade from z -0.3 to the tip at z -2.19, rising from y ~0.1 to ~0.5. The boxes do not rotate with the
        // weapon, so they are cubes (half size 0.09, a bit smaller than the 0.4-wide blade), chained 0.2 apart:
        // 10 boxes. Untuned. "_off" = the left-side weapon (own tag: each tag keeps its own collision state).
        REGISTRY.put("efn.exsiliumgladius", new SheathHitboxProfile(0.09f, 0.09f, 0.09f, 0f, 0.1f, -0.3f, 0f, 0.048f, -0.2f, 10));
        REGISTRY.put("efn.exsiliumgladius_off", new SheathHitboxProfile(0.09f, 0.09f, 0.09f, 0f, 0.1f, -0.3f, 0f, 0.048f, -0.2f, 10));
        // nf_dual_sword (two blades, own tag each: "_l" = left blade): both are 1.6 long in their own Tool_R / Tool_L
        // frame (same orientation), blade from z -0.3 to the tip at z -1.44, curving up from y ~0.1 to ~0.65.
        // Cubes (the boxes do not rotate with the weapon), half size 0.08, 0.2 apart, 5 boxes. Untuned.
        for (String tag : new String[]{"efn.nf_dual_sword", "efn.nf_dual_sword_l"}) {
            REGISTRY.put(tag, new SheathHitboxProfile(0.08f, 0.08f, 0.08f, 0f, 0.1f, -0.3f, 0f, 0.09f, -0.2f, 5));
        }
        // EpicFight Awaken's darknight pursuiters (own tag per side), in the item-local frame: the same boxes as the sculk
        // twinblades (half size 0.08, 5 of them) spread along its blade, computed from its OBJ model. Untuned.
        for (String tag : new String[]{"epicfight_awaken.darknight_pursuiters", "epicfight_awaken.darknight_pursuiters_off"}) {
            REGISTRY.put(tag, new SheathHitboxProfile(0.08f, 0.08f, 0.08f, 0f, 0.2f, 0.025f, 0f, 0.213f, 0.012f, 5));
        }
        // broadblade: Tool_R frame; the blade from z -0.4 to the tip at z -1.85, the grip behind it up to z ~+0.2
        // (the swaying cord beyond that, to z +0.89, is not covered), axis at y ~0.15. Cubes (the boxes do not
        // rotate with the weapon), half size 0.1, 0.3 apart, 6 boxes from the grip. Untuned.
        REGISTRY.put("efn.broadblade", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, -0.02f, 0.15f, 0.2f, 0f, 0f, -0.3f, 6));
        // hf_murasama (sheathed, Tool_L frame): hilt at z -0.8, guard ~-0.2, the sheath running to the tail at z +1.83,
        // axis at y ~-0.09. Cubes (half 0.1) 0.2 apart from z -0.4: 11 boxes. Untuned.
        REGISTRY.put("efn.hf_murasama", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0f, -0.09f, -0.4f, 0f, 0f, 0.2f, 11));
        // hf_blade (the blue one): the sheathed mesh is the same size (z -0.95..1.71), same boxes. Untuned.
        REGISTRY.put("efn.hf_blade", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0f, -0.09f, -0.4f, 0f, 0f, 0.2f, 11));
        // yamato_dmc(4)_in_sheath (Tool_L frame): the long part from z -1.4 (y ~+0.35, curving up) to the hilt end at
        // z +0.85 (y ~-0.1). Cubes (half 0.1) 0.25 apart from z -1.3: 9 boxes. Untuned.
        REGISTRY.put("efn.yamato_dmc_in_sheath", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0f, 0.3f, -1.3f, 0f, -0.047f, 0.25f, 9));
        REGISTRY.put("efn.yamato_dmc4_in_sheath", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0f, 0.35f, -1.4f, 0f, -0.05f, 0.25f, 9));
        // kusabimaru (sheathed, Sheath1 frame): the sheath runs along local +y from -0.44 (hilt) to +1.3 (tip), only
        // +-0.07 / +-0.09 thick. Cubes (half 0.08) 0.2 apart from y -0.2: 8 boxes. Untuned.
        REGISTRY.put("efn.kusabimaru", new SheathHitboxProfile(0.08f, 0.08f, 0.08f, 0f, -0.2f, 0f, 0f, 0.2f, 0f, 8));
        REGISTRY.put("spear", new SheathHitboxProfile(0.12f, 0.12f, 0.12f, 0f, -1.4f, -0.2f, 0f, 0.19f, 0.04f, 17));
        // Weapons of Miracles, keyed like TuneableOffset ("wom.<item id>"). Agony is a SPEAR-category item: tuned in game, drawn at its own back position (see TuneableOffset "wom.agony_back"). Tune: /efsm hitbox wom.agony ...
        REGISTRY.put("wom.agony", new SheathHitboxProfile(0.12f, 0.12f, 0.12f, 0f, -1.7f, 0.1f, 0f, 0.2f, -0.01f, 17)); // tuned in game
        // nova: computed from its OBJ model (item-local frame = model * thirdperson_righthand display transform):
        // the blade runs along +y from y -0.98 to the tip at 2.76, its axis at x -0.03, z 0.09 (grip) .. 0.12 (tip).
        // Cubes (half 0.12) 0.205 apart from y -0.85: 17 boxes (count set in game). Right-hand display.
        REGISTRY.put("wom.nova", new SheathHitboxProfile(0.12f, 0.12f, 0.12f, -0.03f, -0.85f, 0.09f, 0f, 0.205f, 0.002f, 17));
        // tormented_mind (own WeaponCategory, drawn by renderCustomCategoryBody): computed from its OBJ model like nova.
        // Along +y from y -1.58 (pommel) to the tip at 1.81, axis at x -0.03, z ~0; thin in x (+-0.03..0.09), the blade
        // head wide in z (+-0.25..0.43 from y 0.4). Boxes 0.12 x 0.13 x 0.2 half size, 0.25 apart from y -1.45:
        // 13 boxes (count set in game). Untuned otherwise.
        REGISTRY.put("wom.tormented_mind", new SheathHitboxProfile(0.12f, 0.13f, 0.2f, -0.03f, -1.45f, 0.03f, 0f, 0.25f, 0f, 13));
        // blackstar (SPEAR category), computed from its OBJ model like nova: a double-ended spear along y from -2.43 to
        // 2.12 (4.55 long), axis at x -0.03, z 0.09, a thin shaft in the middle and a wide head (1.2 across) at each
        // end. Cubes of half size 0.2, 0.35 apart from y -2.25: 13 boxes to y 1.95. Untuned in game.
        REGISTRY.put("wom.blackstar", new SheathHitboxProfile(0.2f, 0.2f, 0.2f, -0.03f, -2.25f, 0.09f, 0f, 0.35f, 0f, 13));
        // napoleon (own WeaponCategory, drawn by renderCustomCategoryBody), computed from its OBJ model like nova: a
        // polearm along y from -1.88 to 2.73 (4.6 long), axis at x 0.01, z ~0, the head wide in z (+-0.35 around
        // y 0.4..1.2). Boxes 0.12 x 0.1 x 0.2 half size (y set in game), 0.3 apart from y -1.75: 15 boxes to y 2.45.
        REGISTRY.put("wom.napoleon", new SheathHitboxProfile(0.12f, 0.1f, 0.2f, 0.01f, -1.75f, 0f, 0f, 0.3f, 0f, 15));
        // evil_tachi's own 3D sheath (tag "<item>_sheath"), in the blade's item-local frame: the sheath runs along +y from the
        // mouth at y 0.43 to the tip at 2.81, axis at x -0.03, z -0.01. Cubes (half 0.1, y 0.12) 0.25 apart from y 0.55:
        // 10 boxes to y 2.8. Untuned in game.
        REGISTRY.put("wom.evil_tachi_sheath", new SheathHitboxProfile(0.1f, 0.12f, 0.1f, -0.03f, 0.55f, -0.01f, 0f, 0.25f, 0f, 10));
        // ruine (LONGSWORD category, body drawn by renderSwordBody; the longsword body itself has no collision, an item with its
        // own profile does), computed from its OBJ model like nova: along +y from the pommel at -1.03 to the tip at 2.22,
        // axis at x 0, z 0; the cross guard is wide in z (+-0.36 around y 0). Cubes (half 0.08 x 0.13 x 0.12) 0.26 apart
        // from y -0.9: 12 boxes (one fewer than the 13 that reach the tip, tuned in game).
        REGISTRY.put("wom.ruine", new SheathHitboxProfile(0.08f, 0.13f, 0.12f, 0f, -0.9f, 0f, 0f, 0.26f, 0f, 12));
        // solar (own WeaponCategory, drawn by renderCustomCategoryBody), computed from its OBJ model like nova: a staff
        // along +y from -0.91 to 2.70 (3.6 long), axis at x -0.03, z 0.05, thin in the middle and wide in z (+-0.43)
        // around y 0..0.9 and at the tip (+-0.37). A few big boxes (half 0.15 x 0.38 x 0.15, z set in game), 0.74 apart
        // from y -0.55: 5 boxes to y 2.79.
        REGISTRY.put("wom.solar", new SheathHitboxProfile(0.15f, 0.38f, 0.15f, -0.03f, -0.55f, 0.05f, 0f, 0.74f, 0f, 5));
        // hollow_longsword's own 3D sheath (tag "<item>_sheath", see PatchedItemInHandLayerMixin#renderLongswordSheathOf), in the
        // blade's item-local frame: the sheath runs along +y from the mouth at y 0.15 to the tip at 1.85, axis at x -0.031,
        // z 0.035. Cubes (half 0.1) 0.2 apart from y 0.35: 8 boxes to y 1.75 (+0.1). Untuned in game.
        REGISTRY.put("wom.hollow_longsword_sheath", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, -0.031f, 0.35f, 0.035f, 0f, 0.2f, 0f, 8));
        // staff: one profile for all six Weapons of Miracles staffs (wooden .. netherite share staff.obj and the same display, so
        // PatchedItemInHandLayerMixin#itemHitboxTag maps every "wom.<tier>_staff" to "wom.staff"). A long thin pole along y
        // from -1.92 to 1.71 (3.63 long), 0.03 thick (x +-0.03), axis at x 0; the display is rotated 86 deg, so the
        // pole leans: z = 0.0133 - 0.0699 * y (0.14 at the lower end, -0.09 at the top). Cubes (half 0.1) 0.25 apart from
        // y -1.8: 14 boxes (count set in game) to y 1.45, z following the lean (step z -0.0175).
        REGISTRY.put("wom.staff", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0f, -1.8f, 0.139f, 0f, 0.25f, -0.0175f, 14));
        // "Reforge the Sword Edge" meshes (see MeshWeaponIdleRenderer), computed from the iron meshes; the other tiers are alike.
        // Tachi and sword: boxes on the scabbard, in its Torso-joint frame (x right, y up, z back; the scabbard hangs from its
        // mouth back and down at the left hip): the tachi's mouth at (-0.275, 0.116, -0.459), its tip at (-0.275, -0.314, 1.061)
        // (1.58 long), 6 cubes 0.268 apart from 0.12 below the mouth; the sword's mouth (-0.275, 0.126, -0.289) to the tip
        // (-0.275, -0.384, 0.711) (1.12 long), 5 cubes 0.23 apart. Untuned in game. Tune: /efsm hitbox reforge.tachi ...
        REGISTRY.put("reforge.tachi", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.275f, 0.083f, -0.344f, 0f, -0.0729f, 0.2578f, 6));
        REGISTRY.put("reforge.sword", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.275f, 0.0805f, -0.2f, 0f, -0.1045f, 0.205f, 5));
        // One set per weapon ("reforge.<type>.<tier>", the six tiers have different shapes), generated from each mesh: tachi and
        // sword = cubes along the weapon's own scabbard (centre line of its mesh, from 0.12 below the mouth to 0.12 above the tip,
        // 0.27 apart, in the Torso frame); the other types = cubes along the blade from the grip (-z, 0.25 apart; the lengths:
        // longsword 1.77-1.85, greatsword 2.07-2.1, dagger and spear see the mesh). The shared "reforge.<type>" tags above are
        // the fallback when a weapon has none.
        // One set per weapon ("reforge.<type>.<tier>", the six tiers have different shapes), generated from each mesh: tachi, sword,
        // longsword, greatsword and dagger = cubes along the weapon's own scabbard (centre line of its mesh, 0.1-0.12 from the mouth
        // to 0.1-0.12 from the tip, 0.18-0.27 apart, in the Torso frame); the spear and the plain wooden / stone greatsword =
        // cubes along the blade from the grip (-z, 0.25 apart). The shared "reforge.<type>" tags below are the fallback.
        // The off-hand (dual wield) meshes "reforge.<type>.<tier>_l" (sword, dagger): the same, for the scabbard at the other hip.
        REGISTRY.put("reforge.sword.wooden_l", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, 0.24624f, 0.03165f, -0.16725f, 0.0f, -0.06126f, 0.22929f, 4));
        REGISTRY.put("reforge.sword.stone_l", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, 0.2459f, 0.03677f, -0.16371f, 0.0f, -0.06578f, 0.23645f, 4));
        REGISTRY.put("reforge.sword.iron_l", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, 0.25814f, 0.02991f, -0.17142f, 0.0f, -0.07428f, 0.27322f, 4));
        REGISTRY.put("reforge.sword.golden_l", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, 0.25876f, 0.04825f, -0.2076f, -0.00021f, -0.0737f, 0.27375f, 4));
        REGISTRY.put("reforge.sword.diamond_l", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, 0.25703f, 0.03522f, -0.17942f, 0.00008f, -0.08408f, 0.26889f, 4));
        REGISTRY.put("reforge.sword.netherite_l", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, 0.25743f, 0.05079f, -0.19053f, 0.0f, -0.09432f, 0.26371f, 4));
        REGISTRY.put("reforge.dagger.wooden_l", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, -0.26114f, 0.14462f, 0.21933f, 0.21783f, -0.02108f, -0.02016f, 3));
        REGISTRY.put("reforge.dagger.stone_l", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, -0.25721f, 0.15021f, 0.21894f, 0.20954f, -0.02114f, -0.02106f, 3));
        REGISTRY.put("reforge.dagger.iron_l", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, -0.25937f, 0.14445f, 0.21584f, 0.1769f, -0.01671f, -0.01521f, 4));
        REGISTRY.put("reforge.dagger.golden_l", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, -0.2634f, 0.15296f, 0.21916f, 0.17946f, -0.02015f, -0.01441f, 4));
        REGISTRY.put("reforge.dagger.diamond_l", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, -0.27423f, 0.14477f, 0.21574f, 0.16775f, -0.01458f, -0.0151f, 4));
        REGISTRY.put("reforge.dagger.netherite_l", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, -0.2777f, 0.13943f, 0.21321f, 0.17312f, -0.01681f, -0.01707f, 4));
        REGISTRY.put("reforge.tachi.wooden", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.28262f, 0.0863f, -0.34405f, -0.00011f, -0.06161f, 0.25769f, 6));
        REGISTRY.put("reforge.tachi.stone", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.28352f, 0.08679f, -0.34156f, -0.00011f, -0.06215f, 0.25755f, 6));
        REGISTRY.put("reforge.tachi.iron", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.27944f, 0.06336f, -0.3305f, -0.00006f, -0.06363f, 0.2539f, 6));
        REGISTRY.put("reforge.tachi.golden", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.28341f, 0.08079f, -0.35045f, -0.00006f, -0.0702f, 0.26359f, 6));
        // Reforge's sheathed katana (ReforgeUchigatana): in the blade's frame, along the sheath from the guard to the tip
        REGISTRY.put("reforge.uchigatana", new SheathHitboxProfile(0.08f, 0.12f, 0.12f, -0.038f, 0.25f, 0.079f, 0.0f, 0.35f, 0.04f, 5));
        REGISTRY.put("reforge.tachi.diamond", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.28336f, 0.0609f, -0.32875f, -0.00006f, -0.06062f, 0.25464f, 6));
        REGISTRY.put("reforge.tachi.netherite", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.28315f, 0.08345f, -0.37852f, 0.00004f, -0.06839f, 0.27563f, 6));
        REGISTRY.put("reforge.sword.wooden", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.28039f, 0.05297f, -0.13729f, 0.0f, -0.08954f, 0.21979f, 4));
        REGISTRY.put("reforge.sword.stone", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.27972f, 0.05471f, -0.13777f, 0.0f, -0.09341f, 0.22695f, 4));
        REGISTRY.put("reforge.sword.iron", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.27762f, 0.05184f, -0.15894f, 0.0f, -0.12511f, 0.25399f, 4));
        REGISTRY.put("reforge.sword.golden", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.27597f, 0.05854f, -0.15876f, -0.00021f, -0.12129f, 0.25624f, 4));
        REGISTRY.put("reforge.sword.diamond", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.27998f, 0.05567f, -0.14123f, 0.00008f, -0.12051f, 0.25466f, 4));
        REGISTRY.put("reforge.sword.netherite", new SheathHitboxProfile(0.08f, 0.12f, 0.14f, -0.2811f, 0.07371f, -0.13448f, 0.0f, -0.12964f, 0.24826f, 4));
        REGISTRY.put("reforge.longsword.wooden", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.51357f, 0.73663f, 0.18083f, -0.20928f, -0.18586f, 0.0f, 6));
        REGISTRY.put("reforge.longsword.stone", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.51151f, 0.73705f, 0.18481f, -0.21133f, -0.18894f, 0.0f, 6));
        REGISTRY.put("reforge.longsword.iron", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.50947f, 0.72615f, 0.17882f, -0.20496f, -0.18109f, 0.0f, 6));
        REGISTRY.put("reforge.longsword.golden", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.51468f, 0.73828f, 0.17952f, -0.18725f, -0.16581f, 0.0f, 7));
        REGISTRY.put("reforge.longsword.diamond", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, -0.25207f, 0.14674f, -0.39425f, 0.00006f, -0.13209f, 0.25518f, 6));
        REGISTRY.put("reforge.longsword.netherite", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.53387f, 0.74103f, 0.17354f, -0.22159f, -0.19723f, -0.00019f, 6));
        REGISTRY.put("reforge.greatsword.iron", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.58921f, 0.80699f, 0.16975f, -0.19938f, -0.18779f, -0.00016f, 7));
        REGISTRY.put("reforge.greatsword.golden", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.58717f, 0.80474f, 0.16803f, -0.19381f, -0.18357f, -0.00005f, 7));
        REGISTRY.put("reforge.greatsword.diamond", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.58779f, 0.81893f, 0.1743f, -0.19621f, -0.19892f, -0.00026f, 7));
        REGISTRY.put("reforge.greatsword.netherite", new SheathHitboxProfile(0.1f, 0.1f, 0.06f, 0.60601f, 0.80467f, 0.17075f, -0.19919f, -0.18283f, -0.00013f, 7));
        REGISTRY.put("reforge.dagger.wooden", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, 0.25226f, 0.24585f, 0.16176f, -0.20203f, -0.08652f, 0.0f, 3));
        REGISTRY.put("reforge.dagger.stone", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, 0.25063f, 0.24815f, 0.15748f, -0.19441f, -0.08368f, 0.0f, 3));
        REGISTRY.put("reforge.dagger.iron", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, 0.25626f, 0.24788f, 0.16034f, -0.16479f, -0.06818f, 0.0f, 4));
        REGISTRY.put("reforge.dagger.golden", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, 0.25659f, 0.24557f, 0.16248f, -0.16672f, -0.07088f, 0.00004f, 4));
        REGISTRY.put("reforge.dagger.diamond", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, 0.25373f, 0.23268f, 0.16449f, -0.15716f, -0.06231f, -0.00016f, 4));
        REGISTRY.put("reforge.dagger.netherite", new SheathHitboxProfile(0.08f, 0.08f, 0.06f, 0.27431f, 0.25098f, 0.16046f, -0.16115f, -0.06763f, -0.00015f, 4));
        REGISTRY.put("reforge.greatsword.wooden", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0.0f, 0.05f, -0.35f, 0.0f, 0.0f, -0.25f, 7));
        REGISTRY.put("reforge.greatsword.stone", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0.0f, 0.05f, -0.35f, 0.0f, 0.0f, -0.25f, 7));
        REGISTRY.put("reforge.spear.wooden", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0.0f, 0.05f, -0.4f, 0.0f, 0.0f, -0.25f, 6));
        REGISTRY.put("reforge.spear.stone", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0.0f, 0.05f, -0.4f, 0.0f, 0.0f, -0.25f, 6));
        REGISTRY.put("reforge.spear.iron", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0.0f, 0.05f, -0.4f, 0.0f, 0.0f, -0.25f, 6));
        REGISTRY.put("reforge.spear.golden", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0.0f, 0.05f, -0.4f, 0.0f, 0.0f, -0.25f, 6));
        REGISTRY.put("reforge.spear.diamond", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0.0f, 0.05f, -0.4f, 0.0f, 0.0f, -0.25f, 6));
        REGISTRY.put("reforge.spear.netherite", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0.0f, 0.05f, -0.4f, 0.0f, 0.0f, -0.25f, 6));
        // The other types: boxes along the blade in the weapon's own frame (the blade runs along -z from the grip), like
        // efn.air_tachi: longsword 1.79 long, greatsword 2.09, dagger 0.87, spear (a 1.85 long head and shaft ahead of the hand).
        REGISTRY.put("reforge.longsword", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0f, 0.05f, -0.35f, 0f, 0.0f, -0.25f, 6));
        REGISTRY.put("reforge.greatsword", new SheathHitboxProfile(0.1f, 0.1f, 0.1f, 0f, 0.05f, -0.35f, 0f, 0.0f, -0.25f, 7));
        REGISTRY.put("reforge.dagger", new SheathHitboxProfile(0.06f, 0.06f, 0.08f, 0f, 0.05f, -0.3f, 0f, 0.0f, -0.2f, 3));
        REGISTRY.put("reforge.spear", new SheathHitboxProfile(0.08f, 0.08f, 0.1f, 0f, 0.05f, -0.4f, 0f, 0.0f, -0.25f, 7));
        // EpicFight-Resurrection (cdmoveset), computed from the OBJ models like nova (frame = model * display of the third person
        // right hand). Untuned in game. Tune: /efsm hitbox cdmoveset.katana_sheath ...
        // katana's sheath (renderResurrectionBlade; the frame is then turned half a turn about z and lifted onto the blade): it
        // hangs along y from its mouth at 0.38 down to -1.13, axis at x 0.012, z 0, thin (x +-0.03, z +-0.05).
        // Cubes (half 0.05 x 0.1 x 0.07) 0.2 apart from y -1.0: 7 boxes to y 0.2 (+0.1).
        REGISTRY.put("cdmoveset.katana_sheath", new SheathHitboxProfile(0.05f, 0.1f, 0.07f, 0.012f, -1.0f, 0f, 0f, 0.2f, 0f, 7));
        // phantom katana's sheath: from the mouth at 0.40 down to -1.32, axis at x 0.02, z 0.03 at the mouth to 0.18 at the tip
        // (it curves). Cubes (half 0.05 x 0.12 x 0.12) 0.2 apart from y -1.2: 8 boxes to y 0.2 (+0.12).
        REGISTRY.put("cdmoveset.phantom_katana_sheath", new SheathHitboxProfile(0.05f, 0.12f, 0.12f, 0.02f, -1.2f, 0.1f, 0f, 0.2f, 0f, 8));
        // yamato (one model, the sword in its sheath, tip down): from the tip at -1.48 up to the hilt end at 0.90, axis at
        // x 0.02, z 0.05 (0.16 at the tip), the guard 0.28 wide around y 0.1..0.3. Cubes (half 0.07 x 0.12 x 0.1) 0.2 apart from
        // y -1.4: 12 boxes to y 0.8 (+0.12).
        REGISTRY.put("cdmoveset.yamato", new SheathHitboxProfile(0.07f, 0.12f, 0.1f, 0.02f, -1.4f, 0.1f, 0f, 0.2f, 0f, 12));
        // satsujin's own scabbard (tag "wom.satsujin_sheath", see PatchedItemInHandLayerMixin#renderSatsujin), computed from its OBJ
        // model like nova, in the scabbard's own frame (model * display; the frame is then turned half a turn about z and lifted
        // onto the blade): it hangs along y from the mouth at 0.08 down to the tip at -1.70, axis at x -0.025, z 0.02..0.07,
        // thin (x +-0.03, z +-0.06). Cubes (half 0.06 x 0.07 x 0.08, height set in game) 0.2 apart from y -1.6: 9 boxes to y 0.0.
        // Untuned in game. Tune: /efsm hitbox wom.satsujin_sheath ...
        REGISTRY.put("wom.satsujin_sheath", new SheathHitboxProfile(0.06f, 0.07f, 0.08f, -0.025f, -1.6f, 0.04f, 0f, 0.2f, 0f, 9));
        // herrscher (SWORD category, body drawn by renderSwordBody; an item with its own profile has collision, the sword body
        // itself has none), computed from its OBJ model like nova: along +y from the pommel at -0.67 to the tip at 1.46
        // (2.13 long), axis at x 0, z 0.19; the cross guard is 0.3 wide in z around y -0.1..0.2, the blade above it is thin.
        // Kept a little small: cubes (half 0.07 x 0.11 x 0.1) 0.22 apart from y -0.5, 9 boxes to y 1.26 (+0.11).
        // Untuned in game. Tune: /efsm hitbox wom.herrscher ...
        REGISTRY.put("wom.herrscher", new SheathHitboxProfile(0.07f, 0.11f, 0.1f, 0f, -0.5f, 0.19f, 0f, 0.22f, 0f, 9));
        // orbit (own WeaponCategory, drawn by renderCustomCategoryBody), computed from its OBJ model like nova: a staff along +y
        // from -2.19 to 2.66 (4.85 long), axis at x -0.03, z 0.05, thin in the middle and wide in z (+-0.48) over the head at
        // y 1.5..2.66 (the pommel at the bottom is 0.2 wide). Big boxes (half 0.12 x 0.3 x 0.15) 0.6 apart from y -1.9:
        // 8 boxes to y 2.6. Untuned in game. Tune: /efsm hitbox wom.orbit ...
        REGISTRY.put("wom.orbit", new SheathHitboxProfile(0.12f, 0.3f, 0.15f, -0.03f, -1.9f, 0.05f, 0f, 0.6f, 0f, 8));
        // moonless' blade (back-only TACHI item, drawn by renderMoonless; the handle at the hip has no boxes), computed from its OBJ
        // model like nova. In the frame the boxes live in (model * display) the blade runs along +z from -0.58 to the tip at
        // 1.75 (2.33 long), axis at x 0.01, thin in x (+-0.02) and 0.1..0.2 wide in y, curving from y -0.32 at the hilt
        // to -0.20 at the tip (a straight line at y -0.36 is used). Cubes (half 0.1 x 0.1 x 0.14) 0.25 apart from z -0.4:
        // 9 boxes to z 1.74. Untuned in game. Tune: /efsm hitbox wom.moonless ...
        REGISTRY.put("wom.moonless", new SheathHitboxProfile(0.1f, 0.1f, 0.14f, 0.01f, -0.36f, -0.4f, 0f, 0f, 0.25f, 9));
        // nova in the OFF hand (drawn with the THIRD_PERSON_LEFT_HAND display: its translation x -8.5 vs +7.5, and
        // the left-hand flag flips it, so the model sits 1/16 further to +x than in the right hand): same boxes,
        // offset x +0.0625. Own tag, so a main-hand and an off-hand Nova keep separate collision state.
        REGISTRY.put("wom.nova_off", new SheathHitboxProfile(0.12f, 0.12f, 0.12f, 0.03f, -0.85f, 0.09f, 0f, 0.205f, 0.002f, 17));
    }
}
