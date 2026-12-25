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

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import yesman.epicfight.world.capabilities.item.CapabilityItem.WeaponCategories;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * The weapons of "Fantasy Weapons" ({@code fantasy_weapons}) and where each is carried. The rule is the weapon's Japanese
 * name: with 短剣 in it, at the waist like a sword, and so are the レイピア, the エストック (not 肉の饗宴者の刺剣) and the 曲剣; with 刀 in it (not the 薙刀, which are pole arms), at the waist (TACHI,
 * the Hand of Malenia at the uchigatana's place); the 脇差 is tucked in at the uchigatana's place too, at another angle
 * (two swords at the belt); everything else on the back, carried like a vanilla sword (SWORD),
 * whose display transform these pictures share. The waist / back settings do not apply to any of them.
 * This table wins over whatever category another mod gives them (the addon "Fantasy Weapons EpicFied" registers, among
 * others, spears as shields). Names only: the mod is not needed to compile or to run.
 */
public final class FantasyWeapons {

    private static final Map<String, WeaponCategories> CATEGORIES = new HashMap<>();

    static {
        put(WeaponCategories.TACHI,
                "black_katana", "great_katana", "ronin_katana", "nagakiba", "rivers_of_blood");
        put(WeaponCategories.UCHIGATANA,
                "hand_of_malenia", "wakizashi");
        put(WeaponCategories.SWORD,
                "ashen_judgment_battleaxe", "banished_knight_greatsword", "chess_board_knight_polearm",
                "crimson_reaper", "crucible_greatsword", "cursed_blade", "dancing_blade_of_ranah", "dark_cover_sword",
                "dark_lord_sword", "dark_moon_greatsword", "dawncrest_glaive", "dead_gladiator_sword", "desert_wind",
                "dragons_doom", "dragonslayer_halberd", "eclipse_soldier_spear", "estoc", "fates_beacon",
                "flesh_of_the_feaster_rapier", "fog_guard_sword", "forgotten_trace_spear", "frostbite_axe",
                "fury_of_the_storm", "generic_rapier", "golden_execution_battleaxe", "golden_halberd",
                "golden_horns_battleaxe", "grave_sentinel_halberd", "hefty_club", "hero_claymore",
                "infected_sharp_curved_sword", "infected_sharp_spear", "infected_sharp_sword", "kingslayer",
                "knight_greatsword", "knight_halberd", "lady_maria_blade", "marai_executioner_sword", "marika_hammer",
                "old_blade", "old_broadsword", "old_knight_hammer", "ornstein_spear", "phantom_needle",
                "redeemer_sword", "royal_greatsword", "savage_hammer", "savage_spear",
                "savage_sword", "sharp_curved_sword", "sharp_spear", "sharp_sword", "silver_knight_sword",
                "soldier_greatspear", "spark_of_dawn_polearm", "spider_fang", "sunset_wings_claymore",
                "twinned_glaive", "volcano_flame", "wandering_wizard_sword", "watchdog_greatsword",
                "wind_worshipper_sword", "zweihander");
    }

    // The 短剣: far too long for the thigh, so at the waist, like a vanilla sword (SWORD).
    private static final Set<String> DAGGERS = Set.of(
            "fantasy_weapons:weapon_evening_ghost_dagger", "fantasy_weapons:weapon_fog_guard_dagger",
            "fantasy_weapons:weapon_misericorde", "fantasy_weapons:weapon_old_dagger",
            "fantasy_weapons:weapon_savage_dagger", "fantasy_weapons:weapon_thief_dagger");

    static {
        for (String dagger : DAGGERS) CATEGORIES.put(dagger, WeaponCategories.SWORD);
    }

    // Two of the thrusting swords and the curved swords: at the left hip too, like a vanilla sword (the right hip in the off
    // hand).
    private static final Set<String> WAIST_SWORDS = Set.of(
            "fantasy_weapons:weapon_generic_rapier", "fantasy_weapons:weapon_estoc", "fantasy_weapons:weapon_dark_lord_sword",
            "fantasy_weapons:weapon_sharp_curved_sword", "fantasy_weapons:weapon_desert_wind",
            "fantasy_weapons:weapon_infected_sharp_curved_sword");

    // How far (blocks) such a sword is slid along itself towards the hilt at the waist, so that its guard sits where the
    // vanilla sword's does. Measured from the pictures (the thrusting swords' already do).
    private static final Map<String, Float> WAIST_SLIDE = Map.of("fantasy_weapons:weapon_dark_lord_sword", 0.15f,
            "fantasy_weapons:weapon_sharp_curved_sword", 0.075f, "fantasy_weapons:weapon_desert_wind", 0.075f,
            "fantasy_weapons:weapon_infected_sharp_curved_sword", 0.075f);

    private FantasyWeapons() {}

    /** Waist (true: the 短剣, two of the 刺剣, the 曲剣, the 刀 and the 脇差) or back, for one of these weapons. */
    public static boolean atWaist(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && (DAGGERS.contains(id.toString()) || WAIST_SWORDS.contains(id.toString())
                || categoryOf(id) == WeaponCategories.TACHI
                || categoryOf(id) == WeaponCategories.UCHIGATANA);
    }

    private static void put(WeaponCategories category, String... names) {
        for (String name : names) CATEGORIES.put("fantasy_weapons:weapon_" + name, category);
    }

    /** Every item id in the table. */
    public static Set<String> ids() {
        return CATEGORIES.keySet();
    }

    /** The category the item is carried as, or null when it is not one of these weapons. */
    public static WeaponCategories categoryOf(ResourceLocation id) {
        return id == null ? null : CATEGORIES.get(id.toString());
    }

    // How far (blocks) a long weapon on the back is slid along itself towards the hilt, so that its far end clears the
    // ground: the amount by which it reaches further from the middle of the picture than the sharp spear does (1.127,
    // which was seen to clear it in game). Measured from the pictures.
    private static final Map<String, Float> BACK_LIFT = new HashMap<>();

    static {
        lift(0.639f, "ornstein_spear");
        lift(0.563f, "grave_sentinel_halberd");
        lift(0.488f, "flesh_of_the_feaster_rapier", "crucible_greatsword", "zweihander");
        lift(0.413f, "fog_guard_sword", "dawncrest_glaive", "watchdog_greatsword", "fury_of_the_storm",
                "chess_board_knight_polearm", "royal_greatsword", "dancing_blade_of_ranah", "knight_halberd",
                "dark_moon_greatsword");
        lift(0.376f, "dark_lord_sword", "spark_of_dawn_polearm");
        lift(0.338f, "knight_greatsword", "volcano_flame", "marai_executioner_sword", "golden_halberd",
                "cursed_blade", "hero_claymore", "dark_cover_sword", "banished_knight_greatsword");
        lift(0.263f, "sharp_sword", "crimson_reaper", "silver_knight_sword", "sunset_wings_claymore",
                "wandering_wizard_sword", "infected_sharp_sword", "redeemer_sword");
        lift(0.225f, "marika_hammer");
        lift(0.188f, "forgotten_trace_spear", "twinned_glaive", "kingslayer", "dragonslayer_halberd",
                "soldier_greatspear");
        // A 刀 by its looks, but far too long for the waist: on the back, with a little more room than the others.
        lift(0.550f, "lady_maria_blade");
    }

    private static void lift(float blocks, String... names) {
        for (String name : names) BACK_LIFT.put("fantasy_weapons:weapon_" + name, blocks);
    }

    // A display transform of a flat item model in the third person right hand (rotation in degrees, translation in pixels,
    // scale) and the hilt end of its picture, on the diagonal, as a fraction of the picture from its centre.
    private record Display(float rotX, float rotZ, float ty, float tz, float scale, float hilt) {
        private Quaternionf rotation() {
            return new Quaternionf().rotationXYZ((float) Math.toRadians(rotX), (float) Math.toRadians(-90.0),
                    (float) Math.toRadians(rotZ));
        }

        private Vector3f hiltEnd() {
            return new Vector3f(hilt * scale, hilt * scale, 0.0f).rotate(rotation()).add(0.0f, ty / 16.0f, tz / 16.0f);
        }
    }

    // What the tachi waist position was tuned for: Epic Fight's tachi.
    private static final Display EF_TACHI = new Display(20.0f, 55.0f, 11.5f, 2.5f, 1.7f, -0.4375f);

    /**
     * Turns and shifts a 刀 so that it lies where Epic Fight's tachi would at the same position (hilt end on hilt end,
     * blade along blade), and slides a long weapon on the back up (see BACK_LIFT). Does nothing for any other item.
     */
    public static void alignModel(PoseStack postStack, ItemStack stack) {
        if (stack.isEmpty()) return;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (categoryOf(id) == WeaponCategories.SWORD) {
            // On the back: along the picture's diagonal (0, 0.9848, -0.1736 after the display transform, the far end down
            // on the body) towards the hilt.
            float lift = (atWaist(stack) ? WAIST_SLIDE : BACK_LIFT).getOrDefault(id.toString(), 0.0f);
            if (lift != 0.0f) postStack.translate(0.0f, -0.9848f * lift, 0.1736f * lift);
            return;
        }
        if (categoryOf(id) != WeaponCategories.TACHI) return;
        float hilt = switch (id.getPath()) {
            case "weapon_black_katana", "weapon_rivers_of_blood" -> -0.1979f;
            case "weapon_great_katana", "weapon_nagakiba" -> -0.2188f;
            default -> -0.2292f; // ronin katana
        };
        Display from = new Display(0.0f, 55.0f, 4.0f, 0.5f, 2.55f, hilt);
        Quaternionf turn = EF_TACHI.rotation().mul(from.rotation().invert(), new Quaternionf());
        Vector3f shift = EF_TACHI.hiltEnd().sub(from.hiltEnd().rotate(turn));
        postStack.translate(shift.x, shift.y, shift.z);
        postStack.mulPose(turn);
    }

    /** True for a weapon that has a sheath of our own (Epic_fight_sheathing_master.FANTASY_SHEATHS). */
    public static boolean hasSheath(ResourceLocation id) {
        return id != null && Epic_fight_sheathing_master.FANTASY_SHEATHS.containsKey(id.toString());
    }

    public static boolean contains(ItemStack stack) {
        return !stack.isEmpty() && categoryOf(ForgeRegistries.ITEMS.getKey(stack.getItem())) != null;
    }
}
