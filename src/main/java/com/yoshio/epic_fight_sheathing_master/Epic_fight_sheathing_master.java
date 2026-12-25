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

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.Item;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.slf4j.Logger;

@Mod(Epic_fight_sheathing_master.MODID)
public class Epic_fight_sheathing_master {

    public static final String MODID = "epic_fight_sheathing_master";
    private static final Logger LOGGER = LogUtils.getLogger();

    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, MODID);

    // Display-only item for the tachi's back/waist sheath, rendered manually by
    // PatchedItemInHandLayerMixin alongside the tachi blade. Never placed in an
    // inventory slot by normal gameplay.
    public static final RegistryObject<Item> TACHI_SHEATH = ITEMS.register("tachi_sheath",
            () -> new Item(new Item.Properties()));

    // Same as TACHI_SHEATH but with a carry-string texture, used for the
    // WAIST-mode display instead of TACHI_SHEATH.
    public static final RegistryObject<Item> GREAT_TACHI_SHEATH = ITEMS.register("great_tachi_sheath",
            () -> new Item(new Item.Properties()));
    // Same as GREAT_TACHI_SHEATH with the carry string, for the WAIST-mode display. The sheaths of EpicFight-Resurrection's great
    // tachi (cdmoveset:great_tachi), the same pattern as the two tachi sheaths here. Display-only.
    public static final RegistryObject<Item> GREAT_TACHI_SHEATH_WITH_STRING = ITEMS.register("great_tachi_sheath_with_string",
            () -> new Item(new Item.Properties()));

    public static final RegistryObject<Item> TACHI_SHEATH_WITH_STRING = ITEMS.register("tachi_sheath_with_string",
            () -> new Item(new Item.Properties()));

    // Display-only item for the dagger's thigh sheath, rendered manually by
    // PatchedItemInHandLayerMixin at HumanoidArmature.thighR/thighL. Never
    // placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> DAGGER_SHEATH = ITEMS.register("dagger_sheath",
            () -> new Item(new Item.Properties()));

    // Display-only item for the vanilla sword's waist/back sheath, rendered
    // manually by PatchedItemInHandLayerMixin at the Torso (WAIST) or Chest
    // (BACK) bone. Never placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> SWORD_SHEATH = ITEMS.register("sword_sheath",
            () -> new Item(new Item.Properties()));

    // Display-only sheath of Fantasy Weapons' wakizashi (tools/make_wakizashi_sheath.js), drawn by
    // PatchedItemInHandLayerMixin where the blade is. Never placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> WAKIZASHI_SHEATH = ITEMS.register("wakizashi_sheath",
            () -> new Item(new Item.Properties()));

    // Display-only sheaths of Fantasy Weapons' katanas, two of its greatswords, its rapiers, curved swords, daggers and straight swords (tools/make_katana_sheath.js), drawn by PatchedItemInHandLayerMixin
    // (ownSheathItem) where the blade is. Key: the id of the blade. Never placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> NAGAKIBA_SHEATH = ITEMS.register("nagakiba_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> RIVERS_OF_BLOOD_SHEATH = ITEMS.register("rivers_of_blood_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> GREAT_KATANA_SHEATH = ITEMS.register("great_katana_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> BLACK_KATANA_SHEATH = ITEMS.register("black_katana_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> RONIN_KATANA_SHEATH = ITEMS.register("ronin_katana_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> KNIGHT_GREATSWORD_SHEATH = ITEMS.register("knight_greatsword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> BANISHED_KNIGHT_GREATSWORD_SHEATH =
            ITEMS.register("banished_knight_greatsword_sheath", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> GENERIC_RAPIER_SHEATH = ITEMS.register("generic_rapier_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> ESTOC_SHEATH = ITEMS.register("estoc_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> FEASTER_RAPIER_SHEATH = ITEMS.register("flesh_of_the_feaster_rapier_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> DARK_LORD_SWORD_SHEATH = ITEMS.register("dark_lord_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> SHARP_CURVED_SWORD_SHEATH = ITEMS.register("sharp_curved_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> DESERT_WIND_SHEATH = ITEMS.register("desert_wind_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> THIEF_DAGGER_SHEATH = ITEMS.register("thief_dagger_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> OLD_DAGGER_SHEATH = ITEMS.register("old_dagger_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> MISERICORDE_SHEATH = ITEMS.register("misericorde_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> EVENING_GHOST_DAGGER_SHEATH = ITEMS.register("evening_ghost_dagger_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> FATES_BEACON_SHEATH = ITEMS.register("fates_beacon_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> WANDERING_WIZARD_SWORD_SHEATH = ITEMS.register("wandering_wizard_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> CURSED_BLADE_SHEATH = ITEMS.register("cursed_blade_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> KINGSLAYER_SHEATH = ITEMS.register("kingslayer_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> OLD_BLADE_SHEATH = ITEMS.register("old_blade_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> OLD_BROADSWORD_SHEATH = ITEMS.register("old_broadsword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> SHARP_SWORD_SHEATH = ITEMS.register("sharp_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> FOG_GUARD_SWORD_SHEATH = ITEMS.register("fog_guard_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> DARK_COVER_SWORD_SHEATH = ITEMS.register("dark_cover_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> DEAD_GLADIATOR_SWORD_SHEATH = ITEMS.register("dead_gladiator_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> REDEEMER_SWORD_SHEATH = ITEMS.register("redeemer_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> SILVER_KNIGHT_SWORD_SHEATH = ITEMS.register("silver_knight_sword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> DANCING_BLADE_OF_RANAH_SHEATH = ITEMS.register("dancing_blade_of_ranah_sheath",
            () -> new Item(new Item.Properties()));
    public static final java.util.Map<String, RegistryObject<Item>> FANTASY_SHEATHS = java.util.Map.ofEntries(
            java.util.Map.entry("fantasy_weapons:weapon_nagakiba", NAGAKIBA_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_rivers_of_blood", RIVERS_OF_BLOOD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_great_katana", GREAT_KATANA_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_black_katana", BLACK_KATANA_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_ronin_katana", RONIN_KATANA_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_knight_greatsword", KNIGHT_GREATSWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_banished_knight_greatsword", BANISHED_KNIGHT_GREATSWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_generic_rapier", GENERIC_RAPIER_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_estoc", ESTOC_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_flesh_of_the_feaster_rapier", FEASTER_RAPIER_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_dark_lord_sword", DARK_LORD_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_sharp_curved_sword", SHARP_CURVED_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_desert_wind", DESERT_WIND_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_dancing_blade_of_ranah", DANCING_BLADE_OF_RANAH_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_thief_dagger", THIEF_DAGGER_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_old_dagger", OLD_DAGGER_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_misericorde", MISERICORDE_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_evening_ghost_dagger", EVENING_GHOST_DAGGER_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_fates_beacon", FATES_BEACON_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_wandering_wizard_sword", WANDERING_WIZARD_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_cursed_blade", CURSED_BLADE_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_kingslayer", KINGSLAYER_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_old_blade", OLD_BLADE_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_old_broadsword", OLD_BROADSWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_sharp_sword", SHARP_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_fog_guard_sword", FOG_GUARD_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_dark_cover_sword", DARK_COVER_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_dead_gladiator_sword", DEAD_GLADIATOR_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_redeemer_sword", REDEEMER_SWORD_SHEATH),
            java.util.Map.entry("fantasy_weapons:weapon_silver_knight_sword", SILVER_KNIGHT_SWORD_SHEATH));

    // Display-only item for the longsword's waist/back sheath, same pattern
    // as SWORD_SHEATH. Never placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> LONGSWORD_SHEATH = ITEMS.register("longsword_sheath",
            () -> new Item(new Item.Properties()));

    // Same for the longswords of EpicFight-Resurrection (cdmoveset:s_<tier>_longsword), whose model the vanilla longsword sheath
    // does not fit. Display-only, never placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> S_LONGSWORD_SHEATH = ITEMS.register("s_longsword_sheath",
            () -> new Item(new Item.Properties()));

    // Display-only tapered sheaths (Forge OBJ models, generated by tools/make_nf_sheath_obj.js)
    // for EFN's nf_shortsword / nf_shortsword_2, drawn by MeshWeaponIdleRenderer around the
    // 3D blade. Never placed in an inventory slot by normal gameplay.
    public static final RegistryObject<Item> NF_SHORTSWORD_SHEATH = ITEMS.register("nf_shortsword_sheath",
            () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> NF_SHORTSWORD_2_SHEATH = ITEMS.register("nf_shortsword_2_sheath",
            () -> new Item(new Item.Properties()));

    // Display-only 3D sheath (Forge OBJ model, generated by tools/make_evil_tachi_sheath_obj.js) for Weapons of
    // Miracles' Evil Tachi, drawn by PatchedItemInHandLayerMixin in the same frame as the blade. Never placed in an
    // inventory slot by normal gameplay.
    public static final RegistryObject<Item> EVIL_TACHI_SHEATH = ITEMS.register("evil_tachi_sheath",
            () -> new Item(new Item.Properties()));
    // Same sheath with a cord wound round it, used for the WAIST-mode display (as if tied to the belt).
    public static final RegistryObject<Item> EVIL_TACHI_SHEATH_WITH_BAND = ITEMS.register("evil_tachi_sheath_with_band",
            () -> new Item(new Item.Properties()));

    // Same for Weapons of Miracles' Hollow Longsword (generated by tools/make_hollow_longsword_sheath_obj.js): a grey
    // sheath in the blade's own frame with a cord round it, used in both WAIST and BACK mode.
    public static final RegistryObject<Item> HOLLOW_LONGSWORD_SHEATH_WITH_BAND = ITEMS.register("hollow_longsword_sheath_with_band",
            () -> new Item(new Item.Properties()));

    public Epic_fight_sheathing_master() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();

        ITEMS.register(modEventBus);
        modEventBus.addListener(this::commonSetup);

        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.addListener(EfsmCommand::register);

        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, Config.SPEC);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
    }

    @Mod.EventBusSubscriber(modid = MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static class ClientModEvents {

        @SubscribeEvent
        public static void onClientSetup(FMLClientSetupEvent event) {

            // Read the sheath allowlist up front (creates the template file on
            // first run) so the first rendered frame doesn't do file I/O.
            SheathAllowlist.reload();

            ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory((mc, screen) -> new EfsmConfigScreen(screen)));
        }

        // After every resource (re)load — resource packs may have changed the vanilla
        // textures the automatic allow check compares against — forget its results.
        @SubscribeEvent
        public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) resourceManager -> SheathAllowlist.clearCaches());
        }
    }

    // Epic Fight's item data (weapon categories) arrives after joining a world:
    // forget automatic allow results from before it.
    @Mod.EventBusSubscriber(modid = MODID, value = Dist.CLIENT)
    public static class ClientForgeEvents {

        @SubscribeEvent
        public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
            SheathAllowlist.clearCaches();
        }
    }
}
