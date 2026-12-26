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

package com.yoshio.epic_fight_sheathing_master.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.yoshio.epic_fight_sheathing_master.Config;
import com.yoshio.epic_fight_sheathing_master.Epic_fight_sheathing_master;
import com.yoshio.epic_fight_sheathing_master.MainHandDeferral;
import com.yoshio.epic_fight_sheathing_master.MeshWeaponIdleRenderer;
import com.yoshio.epic_fight_sheathing_master.FantasyWeapons;
import com.yoshio.epic_fight_sheathing_master.DiscardingBufferSource;
import com.yoshio.epic_fight_sheathing_master.FirstPersonDisplay;
import com.yoshio.epic_fight_sheathing_master.SheathAllowlist;
import com.yoshio.epic_fight_sheathing_master.SheathCollisionSystem;
import com.yoshio.epic_fight_sheathing_master.SheathHitboxProfile;
import com.yoshio.epic_fight_sheathing_master.TuneableOffset;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.utils.math.MathUtils;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.client.ClientEngine;
import yesman.epicfight.client.renderer.patched.item.RenderItemBase;
import yesman.epicfight.client.renderer.patched.layer.PatchedItemInHandLayer;
import yesman.epicfight.model.armature.HumanoidArmature;
import yesman.epicfight.world.capabilities.EpicFightCapabilities;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;
import yesman.epicfight.world.capabilities.item.CapabilityItem;
import yesman.epicfight.world.capabilities.item.WeaponCategory;
import yesman.epicfight.world.item.EpicFightItems;
import com.yoshio.epic_fight_sheathing_master.ReforgeUchigatana;
import yesman.epicfight.world.item.UchigatanaItem;

// priority 500 (default is 1000): Mixin lets the LATER-applied redirect take an instruction two redirects both want, so with a
// lower value than the default this mod is applied first and loses to another addon that redirects the same call (Epic Fight:
// BK's Poise & Stance redirects the main-hand renderItemInHand too): this one is then skipped (see
// redirectMainHandRenderItemInHand's require = 0) instead of the game crashing or the other addon failing. A higher value
// would make it the other way round and crash the other addon.
@Mixin(value = PatchedItemInHandLayer.class, priority = 500)
public abstract class PatchedItemInHandLayerMixin implements com.yoshio.epic_fight_sheathing_master.MainHandHooks {

    // ── Category filter ────────────────────────────────────────────────────────

    // Categories excluded from back-sheathing. CapabilityItem.EMPTY defaults to
    // FIST (see Builder.<init>), so unregistered items are naturally excluded.
    private static final Set<CapabilityItem.WeaponCategories> SKIP_CATEGORIES = Set.of(
            CapabilityItem.WeaponCategories.NOT_WEAPON,
            CapabilityItem.WeaponCategories.FIST,
            CapabilityItem.WeaponCategories.SHIELD,
            CapabilityItem.WeaponCategories.BOW,
            CapabilityItem.WeaponCategories.CROSSBOW
    );

    // Categories that force back-sheathing even when the renderer has alwaysInHand=true
    // (i.e. the item has no dedicated item_skin JSON and falls back to the air renderer).
    // Extend this set to add more categories in the future.
    private static final Set<CapabilityItem.WeaponCategories> FORCE_SHEATH_CATEGORIES = Set.of(
            CapabilityItem.WeaponCategories.PICKAXE,
            CapabilityItem.WeaponCategories.HOE,
            CapabilityItem.WeaponCategories.SHOVEL
    );

    // Sheathed-weapon categories whose sheath is tied to Epic Fight's own
    // native held-in-hand system (i.e. the sheath is only shown while the
    // blade itself is not physically held — same as the pre-existing katana
    // behavior). Currently only Uchigatana.
    //
    // Any other sheathed category (currently just Tachi, handled by
    // renderDetachedSheath) is treated as "detached": its sheath is
    // always shown regardless of whether the blade is held. Add future
    // native-sheath weapons here manually — this is not auto-detected.
    private static final Set<CapabilityItem.WeaponCategories> NATIVE_SHEATH_CATEGORIES = Set.of(
            CapabilityItem.WeaponCategories.UCHIGATANA
    );

    // Set while the off-hand 刀 is drawn (see renderOffhandKatana): it goes where the setting does NOT say, so that it
    // does not sit on the main-hand one. Render thread only.
    private static boolean katanaSettingTurned = false;

    // A 刀's waist (true) / back setting, as it applies to what is being drawn.
    private static boolean katanaSetting(boolean atWaist) {
        return atWaist != katanaSettingTurned;
    }

    // ── Detached sheath (per-category) ──────────────────────────────────────────

    // Per-category configuration for the "detached sheath" system: the sheath
    // for these categories is rendered independently of whether the blade is
    // held (see renderDetachedSheath), and its position is fully parameterized
    // by this spec rather than hardcoded. To add a new weapon to this system
    // (e.g. a dagger), register a new entry here plus its sheath item/model —
    // no other code changes should be needed.
    private record DetachedSheathSpec(
            String waistOffsetKey,       // TuneableOffset key for the blade's WAIST-mode position
            String sheathOffsetKey,      // TuneableOffset key for the sheath's BACK-mode tuning
            String sheathWaistOffsetKey, // TuneableOffset key for the sheath's WAIST-mode tuning
            RegistryObject<Item> backSheathItem,
            RegistryObject<Item> waistSheathItem
    ) {}

    private static final Map<CapabilityItem.WeaponCategories, DetachedSheathSpec> DETACHED_SHEATH_SPECS = Map.of(
            CapabilityItem.WeaponCategories.TACHI, new DetachedSheathSpec(
                    "tachi", "tachi_sheath", "tachi_sheath_waist",
                    Epic_fight_sheathing_master.TACHI_SHEATH,
                    Epic_fight_sheathing_master.TACHI_SHEATH_WITH_STRING
            )
    );

    // Lazily-computed relative sheath offset per detached-sheath category, used
    // in WAIST mode. See computeSheathRelativeOffset.
    private static final Map<CapabilityItem.WeaponCategories, OpenMatrix4f> detachedSheathRelativeOffsets =
            new HashMap<>();

    // ── Fishing rod ───────────────────────────────────────────────────────────

    // X-axis rotation applied after the Chest correction to orient the rod with
    // its handle pointing downward. TODO: tune in-game.
    private static final float ROD_ROT_X = 130.0f;

    // Position offset applied in chest-bone-local space (before the rod's own
    // rotation), so axes behave predictably regardless of rod orientation.
    // TODO: tune in-game.
    private static final float ROD_OFFSET_X = -0.1f;
    private static final float ROD_OFFSET_Y =  0.6f;
    private static final float ROD_OFFSET_Z = -0.2f;

    // ── Chest-overlap offset ───────────────────────────────────────────────────

    // Translation in chest-bone-local space applied when the Chest bone is already
    // occupied by Epic Fight's moveToolBonesToBack. Shifts the whole weapon group
    // as a unit. TODO: tune in-game.
    private static final float OVERLAP_TX = -0.2f;
    private static final float OVERLAP_TY =  0.0f;
    private static final float OVERLAP_TZ =  0.1f;

    // ── Cached relative sheath offset ─────────────────────────────────────────

    // inverse(correction_main) × correction_off, derived once from the Chest-bone
    // matrices. The bone pose cancels out mathematically, so this value is constant
    // regardless of animation frame. null = not yet computed. Uchigatana (native
    // sheath) keeps its own dedicated field; detached-sheath categories share
    // detachedSheathRelativeOffsets above, keyed by category.
    private static OpenMatrix4f katanaSheathRelativeOffset = null;

    // Items that are ALWAYS shown on the back and are deliberately kept out of their category's waist/back setting,
    // sheath and same-category-collision handling (Nova is a TACHI-category item, but not a tachi in looks).
    // Their position is their own "<namespace>.<item id>_back" TuneableOffset.
    // Moonless is a TACHI-category item too (blade only: its handle is a separate item), and is drawn by moonlessParts.
    private static final Set<String> BACK_ONLY_ITEMS = Set.of("wom:nova", "wom:moonless");

    // Weapons this mod supports officially are judged PER ITEM, not by the category another mod (or an addon such as WoM Plus,
    // which gives Evil Tachi, Nova, Hollow Longsword, Blackstar and the greataxes categories of its own) happens to give
    // them: the category each of them has in Weapons of Miracles itself, which all the display code here is built on.
    // Everything not listed is judged by its category as before. (Weapons of Miracles' other weapons have categories of
    // their own and are drawn by renderCustomCategoryBody, they are not listed.)
    private static final java.util.Map<String, CapabilityItem.WeaponCategories> OFFICIAL_CATEGORIES = java.util.Map.ofEntries(
            java.util.Map.entry("wom:evil_tachi", CapabilityItem.WeaponCategories.TACHI),
            java.util.Map.entry("wom:nova", CapabilityItem.WeaponCategories.TACHI),
            java.util.Map.entry("wom:moonless", CapabilityItem.WeaponCategories.TACHI),
            java.util.Map.entry("wom:hollow_longsword", CapabilityItem.WeaponCategories.LONGSWORD),
            java.util.Map.entry("wom:ruine", CapabilityItem.WeaponCategories.LONGSWORD),
            java.util.Map.entry("wom:herrscher", CapabilityItem.WeaponCategories.SWORD),
            java.util.Map.entry("wom:satsujin", CapabilityItem.WeaponCategories.UCHIGATANA),
            java.util.Map.entry("wom:agony", CapabilityItem.WeaponCategories.SPEAR),
            java.util.Map.entry("wom:blackstar", CapabilityItem.WeaponCategories.SPEAR),
            // EpicFight-Resurrection's 3D katanas: own categories (KATANA, PHANTOM_KATANA, YAMATO), carried like a katana.
            java.util.Map.entry("cdmoveset:katana", CapabilityItem.WeaponCategories.UCHIGATANA),
            java.util.Map.entry("cdmoveset:phantom_katana", CapabilityItem.WeaponCategories.UCHIGATANA),
            java.util.Map.entry("cdmoveset:yamato", CapabilityItem.WeaponCategories.UCHIGATANA),
            // The great tachi (category GREAT_TACHI): a flat model with the very display of Epic Fight's tachi, so it is a tachi.
            java.util.Map.entry("cdmoveset:great_tachi", CapabilityItem.WeaponCategories.TACHI),
            java.util.Map.entry("wom:iron_greataxe", CapabilityItem.WeaponCategories.GREATSWORD),
            java.util.Map.entry("wom:golden_greataxe", CapabilityItem.WeaponCategories.GREATSWORD),
            java.util.Map.entry("wom:diamond_greataxe", CapabilityItem.WeaponCategories.GREATSWORD),
            java.util.Map.entry("wom:netherite_greataxe", CapabilityItem.WeaponCategories.GREATSWORD));

    private static WeaponCategory weaponCategoryOf(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id != null) {
            CapabilityItem.WeaponCategories official = OFFICIAL_CATEGORIES.get(id.toString());
            if (official != null) return official;
            // Fantasy Weapons: by shape, whatever an addon registers them as.
            CapabilityItem.WeaponCategories fantasy = FantasyWeapons.categoryOf(id);
            if (fantasy != null) return fantasy;
            // EpicFight-Resurrection's vanilla-textured weapons (cdmoveset:s_<tier>_<type>) have categories of their own
            // (S_SWORD, S_TACHI, ...); they look like, and are carried like, the Epic Fight weapon of their type.
            if ("cdmoveset".equals(id.getNamespace()) && id.getPath().startsWith("s_")) {
                CapabilityItem.WeaponCategories byType = resurrectionVanillaCategory(id.getPath());
                if (byType != null) return byType;
            }
        }
        return EpicFightCapabilities.getItemStackCapability(stack).getWeaponCategory();
    }

    // The renderer whose correction matrices give the CARRIED positions of a stack (never the one that draws it in the hand).
    // A Fantasy Weapons item has either no item skin (Epic Fight's "air" renderer, which ignores the Chest joint) or one of
    // an addon's: both are replaced by the vanilla sword's, so that the positions do not depend on the addon.
    private static RenderItemBase carryRenderer(ItemStack stack, RenderItemBase own) {
        if (!FantasyWeapons.contains(stack)) return own;
        return ClientEngine.getInstance().renderEngine.getItemRenderer(new ItemStack(net.minecraft.world.item.Items.IRON_SWORD));
    }

    private static RenderItemBase rendererFor(ItemStack stack) {
        return carryRenderer(stack, ClientEngine.getInstance().renderEngine.getItemRenderer(stack));
    }

    private static boolean isResurrectionGreatsword(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "cdmoveset".equals(id.getNamespace())
                && id.getPath().startsWith("s_") && id.getPath().endsWith("_greatsword");
    }

    // The collision boxes of the greatsword were laid out for Epic Fight's greatsword model (display transform of
    // epicfight:item/greatsword, third person right hand: rotation 0,-90,55, translation 0,7.5,-2), but EpicFight-Resurrection's
    // greatsword model has a display of its own (cdmoveset:item/greatsword: rotation 0,-90,40, translation 0,10,2; same scale),
    // so its body is drawn a little off the boxes. Applied after the boxes and before the draw (only the model moves): the turn
    // and shift that take the display of the Resurrection model to the one of Epic Fight's, C = T(te) R T(-ts) with
    // R = Re * Rs^-1 (scale cancels), i.e. translate(te - R ts), then turn by R.
    private static void applyResurrectionGreatswordModelFix(PoseStack postStack) {
        org.joml.Quaternionf re = new org.joml.Quaternionf().rotationXYZ(0.0f, (float) Math.toRadians(-90.0), (float) Math.toRadians(55.0));
        org.joml.Quaternionf rs = new org.joml.Quaternionf().rotationXYZ(0.0f, (float) Math.toRadians(-90.0), (float) Math.toRadians(40.0));
        org.joml.Quaternionf r = re.mul(rs.invert(new org.joml.Quaternionf()), new org.joml.Quaternionf());
        org.joml.Vector3f ts = new org.joml.Vector3f(0.0f, 10.0f / 16.0f, 2.0f / 16.0f).rotate(r);
        postStack.translate(0.0f - ts.x, 7.5f / 16.0f - ts.y, -2.0f / 16.0f - ts.z);
        postStack.mulPose(r);
    }

    // "s_iron_longsword" -> LONGSWORD, ...; null for anything else. The longer type names are tested first ("_sword" ends all of them).
    private static CapabilityItem.WeaponCategories resurrectionVanillaCategory(String path) {
        if (path.endsWith("_longsword")) return CapabilityItem.WeaponCategories.LONGSWORD;
        if (path.endsWith("_greatsword")) return CapabilityItem.WeaponCategories.GREATSWORD;
        if (path.endsWith("_sword")) return CapabilityItem.WeaponCategories.SWORD;
        if (path.endsWith("_spear")) return CapabilityItem.WeaponCategories.SPEAR;
        if (path.endsWith("_tachi")) return CapabilityItem.WeaponCategories.TACHI;
        if (path.endsWith("_dagger")) return CapabilityItem.WeaponCategories.DAGGER;
        return null;
    }

    private static boolean isBackOnlyItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && (BACK_ONLY_ITEMS.contains(id.toString()) || isAwakenBlade(stack));
    }

    // ── EpicFight Awaken (epicfight_awaken) ────────────────────────────────────
    // The two swords of the pair are always carried on the back, where the mod itself has them: the blade with the Chest transform of its
    // item skin (Epic Fight's default one for the darknight pursuiters, turned by TuneableOffset to hang like EFN's sculk
    // twinblades), and for the two swords of the pair the mod's own
    // sheath ("epicfight_awaken:sheath"), drawn as its renderer draws it while the sword is held. Right side = main hand,
    // left side = off hand. The darknight pursuiters can be set to the waist instead (first one on the left hip, like the
    // sculk twinblades' first blade). While held (also when climbing) Epic Fight and the mod's renderer draw everything themselves,
    // except the darknight pursuiters while climbing (see renderBypassed).

    private static boolean isAwakenDual(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "epicfight_awaken".equals(id.getNamespace())
                && (id.getPath().equals("will_of_king") || id.getPath().equals("rage_of_flame"));
    }

    private static boolean isAwakenBlade(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return isAwakenDual(stack) || id != null && "epicfight_awaken".equals(id.getNamespace())
                && id.getPath().equals("darknight_pursuiters");
    }

    private static boolean isAwakenAtWaist(ItemStack stack) {
        return Config.awakenDarknightAtWaist && isAwakenBlade(stack) && !isAwakenDual(stack);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderAwaken(
            LivingEntityPatch entitypatch, Player player, ItemStack stack, boolean left, PoseStack postStack,
            MultiBufferSource buffer, int packedLight, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            OpenMatrix4f chestPose, net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        RenderItemBase renderer = rendererFor(stack);
        if (id == null || renderer == null) return;

        // "epicfight_awaken.<item>_back" (left side: "_back_off") moves the blade and its sheath together; "_waist" /
        // "_waist_off" is the hip position, relative to the Torso.
        boolean waist = isAwakenAtWaist(stack);
        OpenMatrix4f chest = new OpenMatrix4f(waist ? poses[humanoidArmature.torso.getId()] : chestPose);
        chest.mulBack(buildOffsetMatrix("epicfight_awaken." + id.getPath()
                + (waist ? "_waist" : "_back") + (left ? "_off" : "")));

        int chestId = humanoidArmature.chest.getId();
        InteractionHand hand = left ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        OpenMatrix4f savedChest = poses[chestId];
        Joint savedJoint = entitypatch.getParentJointOfHand(hand);
        poses[chestId] = chest;
        entitypatch.setParentJointOfHand(hand, humanoidArmature.chest);
        OpenMatrix4f blade = new OpenMatrix4f(renderer.getCorrectionMatrix(entitypatch, hand, poses));
        entitypatch.setParentJointOfHand(hand, savedJoint);
        poses[chestId] = savedChest;

        postStack.pushPose();
        MathUtils.mulStack(postStack, blade);
        if (!isAwakenDual(stack)) {
            SheathCollisionSystem.checkAndPlaySound(player,
                    "epicfight_awaken." + id.getPath() + (left ? "_off" : ""), postStack);
        }
        if (left && !isAwakenDual(stack)) {
            RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                    player, stack, ItemDisplayContext.THIRD_PERSON_LEFT_HAND, true, postStack, buffer, packedLight);
        } else {
            // the pair's own renderer uses the right-hand display for both hands
            itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        }
        postStack.popPose();

        if (!isAwakenDual(stack)) return;
        Item sheath = ForgeRegistries.ITEMS.getValue(new ResourceLocation("epicfight_awaken", "sheath"));
        if (sheath == null || sheath == net.minecraft.world.item.Items.AIR) return;
        postStack.pushPose();
        MathUtils.mulStack(postStack, chest);
        // The sheath model keeps its two places on the back in the "first person" display entries.
        itemRenderer.renderStatic(new ItemStack(sheath),
                left ? ItemDisplayContext.FIRST_PERSON_LEFT_HAND : ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    // Items drawn with a 3D sheath of their own instead of the category's flat tachi sheath. The sheath model is
    // authored in the blade's own frame (same display transform), so it is drawn exactly where the blade is drawn
    // when idle (waist or back, per the item's own setting) and stays there while the blade is in the hand.
    private static Item ownSheathItem(ItemStack stack, boolean waist) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (FantasyWeapons.hasSheath(id)) return Epic_fight_sheathing_master.FANTASY_SHEATHS.get(id.toString()).get();
        if (id != null && "wom:evil_tachi".equals(id.toString())) {
            // WAIST: the sheath with a cord round it (as if tied to the belt); BACK: the plain one.
            return waist ? Epic_fight_sheathing_master.EVIL_TACHI_SHEATH_WITH_BAND.get()
                         : Epic_fight_sheathing_master.EVIL_TACHI_SHEATH.get();
        }
        if (id != null && "wom:hollow_longsword".equals(id.toString())) {
            // Longsword category, drawn along the sword/longsword path (renderLongswordSheaths). The sheath with the
            // cord in both modes (a plain one looked bare).
            return Epic_fight_sheathing_master.HOLLOW_LONGSWORD_SHEATH_WITH_BAND.get();
        }
        return null;
    }

    // Evil Tachi smokes while it is held (Weapons of Miracles spawns vanilla SMOKE along the blade); sheathed, a little of
    // it leaks out of the mouth. The mouth of the sheath in the blade's item-local frame (x, y, z) = (-0.031, 0.40, -0.0125).
    private static final java.util.Map<java.util.UUID, Long> SMOKE_LAST = new java.util.HashMap<>();

    private static void leakSmokeFromMouth(Player owner, PoseStack postStack) {
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        long now = level.getGameTime();
        Long last = SMOKE_LAST.get(owner.getUUID());
        if (last != null && now - last < 4) return; // render runs many times per tick: at most one check per 4 ticks
        SMOKE_LAST.put(owner.getUUID(), now);
        if (level.random.nextFloat() > 0.6f) return;
        net.minecraft.world.phys.Vec3 p = SheathCollisionSystem.worldPosOf(postStack, -0.031f, 0.40f, -0.0125f);
        level.addParticle(net.minecraft.core.particles.ParticleTypes.SMOKE,
                p.x + (level.random.nextFloat() - 0.5f) * 0.03, p.y + (level.random.nextFloat() - 0.5f) * 0.03,
                p.z + (level.random.nextFloat() - 0.5f) * 0.03, 0.0, -0.02 * level.random.nextFloat(), 0.0);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderOwnSheath(
            Item sheathItem, ItemStack bladeStack, CapabilityItem.WeaponCategories category, DetachedSheathSpec spec,
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer, boolean useWaistMode) {

        ItemStack sheathStack = new ItemStack(sheathItem);
        postStack.pushPose();
        if (useWaistMode) {
            // Same placement as the idle blade at the waist: Torso bone + the item's waist key.
            TuneableOffset off = TuneableOffset.REGISTRY.get(
                    resolveWaistOffsetKey(bladeStack, category, spec, entitypatch, humanoidArmature));
            OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            if (off != null) torsoMatrix.translate(off.tx, off.ty, off.tz);
            MathUtils.mulStack(postStack, torsoMatrix);
            if (off != null) {
                postStack.mulPose(Axis.XP.rotationDegrees(off.rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(off.rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(off.rotZ));
            }
            // Fantasy Weapons' katana: the sheath is turned and shifted with the blade's picture (alignModel).
            if (FantasyWeapons.contains(bladeStack)) {
                applyCommonNudge(postStack, bladeStack);
                applyBodyModelNudge(postStack, bladeStack);
            }
        } else {
            // Same placement as the idle blade on the back: Chest-bone main-hand correction, then tachi_back and
            // the item's own back nudge.
            Joint savedMainJoint = entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND);
            OpenMatrix4f matrixMain;
            try {
                entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, humanoidArmature.chest);
                matrixMain = new OpenMatrix4f(renderer.getCorrectionMatrix(entitypatch, InteractionHand.MAIN_HAND, poses));
            } finally {
                entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, savedMainJoint);
            }
            MathUtils.mulStack(postStack, matrixMain);
            applyOffset(postStack, TuneableOffset.REGISTRY.get("tachi_back"), false);
            applyItemBackNudge(postStack, bladeStack);
        }
        // A little smoke from the mouth while the blade is sheathed (not in the hand: held, the weapon makes its own). Held while
        // climbing, the blade is stowed in the sheath (and the weapon's own smoke is dropped, see HeldWeaponSmoke): leak too.
        if (entitypatch.getOriginal() instanceof Player owner
                && "wom:evil_tachi".equals(String.valueOf(ForgeRegistries.ITEMS.getKey(bladeStack.getItem())))
                && (owner.getMainHandItem() != bladeStack || isChestAlreadyOccupied(entitypatch, humanoidArmature))) {
            leakSmokeFromMouth(owner, postStack);
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(bladeStack.getItem());
        if (id != null) {
            String tag = id.getNamespace() + "." + id.getPath() + "_sheath";
            if (SheathHitboxProfile.REGISTRY.containsKey(tag)) {
                SheathCollisionSystem.checkAndPlaySound((Entity) entitypatch.getOriginal(), tag, postStack);
            }
        }
        itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    /**
     * Returns true when Epic Fight has already routed the main-hand weapon to the
     * Chest bone (e.g. via moveToolBonesToBack during ladder climbing). Kept as a
     * separate method so the detection predicate can be replaced without touching
     * the rendering code.
     */
    private static boolean isChestAlreadyOccupied(
            LivingEntityPatch<?> entitypatch, HumanoidArmature humanoidArmature) {
        return entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND) == humanoidArmature.chest;
    }

    // True for any category registered in DETACHED_SHEATH_SPECS (currently:
    // Tachi). Used to generalize the "held item shifts instead of the idle
    // one" ladder-climb overlap handling in redirectMainHandRenderItemInHand.
    private static boolean isDetachedSheathCategory(ItemStack stack) {
        if (isBackOnlyItem(stack)) return false;
        WeaponCategory rawCategory = weaponCategoryOf(stack);
        return rawCategory instanceof CapabilityItem.WeaponCategories category
                && DETACHED_SHEATH_SPECS.containsKey(category);
    }

    // WAIST-mode Torso-bone offset key for a detached-sheath category's blade
    // (and, since the sheath shares this same torso basis, its sheath too —
    // see renderDetachedSheathAtMode's WAIST branch). During ladder-climbing
    // (isChestAlreadyOccupied), Tachi uses a dedicated "tachi_ladder" position
    // instead of its normal standing "tachi" position. Shared by
    // redirectMainHandRenderItemInHand, renderSlot0Weapon, and
    // renderDetachedSheathAtMode so blade and sheath always agree.
    private static String resolveWaistOffsetKey(
            ItemStack stack, CapabilityItem.WeaponCategories category, DetachedSheathSpec spec,
            LivingEntityPatch<?> entitypatch, HumanoidArmature humanoidArmature) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (category == CapabilityItem.WeaponCategories.TACHI
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
            // An item with its own ladder position ("<namespace>.<item id>_ladder", e.g. wom.evil_tachi_ladder).
            if (id != null) {
                String ownLadder = id.getNamespace() + "." + id.getPath() + "_ladder";
                if (TuneableOffset.REGISTRY.containsKey(ownLadder)) return ownLadder;
            }
            return "tachi_ladder";
        }
        // An item with its own WAIST position ("<namespace>.<item id>_waist", e.g. wom.evil_tachi_waist) uses it
        // for the blade and, since the sheath is placed relative to the blade, for the sheath too.
        if (id != null) {
            String own = id.getNamespace() + "." + id.getPath() + "_waist";
            if (TuneableOffset.REGISTRY.containsKey(own)) return own;
        }
        return spec.waistOffsetKey();
    }

    // Per-category replacement for the old single global Config.sheatheAtWaist
    // flag — only categories with an actual BACK-mode implementation have an
    // entry. Used by the DETACHED_SHEATH_SPECS-driven (currently: Tachi)
    // functions, which operate on a generic category variable rather than a
    // hardcoded one. Katana/sword/longsword-specific code instead references
    // their own Config field directly (clearer in already-category-dedicated
    // code), but must stay in sync with this mapping if it's ever extended.
    // Per-item waist/back for a tachi-category item that has its own switch (Weapons of Miracles' Evil Tachi);
    // every other item follows its category.
    private static boolean useWaistConfig(ItemStack stack, CapabilityItem.WeaponCategories category) {
        // Fantasy Weapons ignore the settings (see FantasyWeapons#atWaist).
        if (FantasyWeapons.contains(stack)) return FantasyWeapons.atWaist(stack);
        if (category == CapabilityItem.WeaponCategories.TACHI) {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
            if (id != null && "wom:evil_tachi".equals(id.toString())) return katanaSetting(Config.womEvilTachiAtWaist);
        }
        if (category == CapabilityItem.WeaponCategories.TACHI || category == CapabilityItem.WeaponCategories.UCHIGATANA) {
            return katanaSetting(useWaistConfig(category));
        }
        if (category == CapabilityItem.WeaponCategories.LONGSWORD) return longswordAtWaist(stack);
        if (category == CapabilityItem.WeaponCategories.SWORD) return swordAtWaist(stack);
        return useWaistConfig(category);
    }

    // Waist (true) / back (false) of a sword-category item: Weapons of Miracles' Herrscher has its own switch, every other
    // sword follows Config.sheatheSwordAtWaist.
    private static boolean swordAtWaist(ItemStack stack) {
        if (FantasyWeapons.contains(stack)) return FantasyWeapons.atWaist(stack); // whatever the setting
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id != null && "wom:herrscher".equals(id.toString())) return Config.womHerrscherAtWaist;
        return Config.sheatheSwordAtWaist;
    }

    // Waist (true) / back (false) of a longsword-category item: Weapons of Miracles' Hollow Longsword has its own
    // switch, every other longsword follows Config.sheatheLongswordAtWaist.
    private static boolean longswordAtWaist(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id != null && "wom:hollow_longsword".equals(id.toString())) return Config.womHollowLongswordAtWaist;
        return Config.sheatheLongswordAtWaist;
    }

    private static boolean useWaistConfig(CapabilityItem.WeaponCategories category) {
        return switch (category) {
            case TACHI -> Config.sheatheTachiAtWaist;
            case UCHIGATANA -> Config.sheatheUchigatanaAtWaist;
            case SWORD -> Config.sheatheSwordAtWaist;
            case LONGSWORD -> Config.sheatheLongswordAtWaist;
            default -> true;
        };
    }

    // True when some OTHER idle-weapon slot (Config.idleSlots, excluding the
    // currently selected/held slot) holds `heldCategory` — a genuine "two
    // instances of the same weapon" collision that ladder-climbing display
    // needs to resolve (mode-switch the held one to the opposite mode).
    // With the default idleSlots=[0] this is exactly the old "held item is
    // not slot 0, and slot 0 holds the same category" check.
    // General building block for hasCompetingHeldDetachedSheathWeapon (tachi)
    // and the katana branch in redirectMainHandRenderItemInHand.
    private static boolean hasCompetingIdleWeapon(Player player, CapabilityItem.WeaponCategories heldCategory) {
        int selected = player.getInventory().selected;
        for (int slot : Config.getIdleSlots()) {
            if (slot == selected) continue;
            ItemStack stack = player.getInventory().getItem(slot);
            // A non-allowlisted idle weapon isn't displayed, so it can't collide.
            if (!SheathAllowlist.isAllowed(stack)) continue;
            if (isBackOnlyItem(stack) || isWakizashi(stack)) continue;
            if (weaponCategoryOf(stack) == heldCategory) {
                return true;
            }
        }
        return false;
    }

    // Categories that already have an off-hand ("left") display position in
    // this mod (dagger_offhand/thighL, sword_offhand, longsword_offhand, the mirrored greatsword).
    // Only these can show a second idle weapon; any other category has no
    // left position to put it at.
    private static boolean hasOffhandDisplayPosition(CapabilityItem.WeaponCategories category) {
        return category == CapabilityItem.WeaponCategories.DAGGER
                || category == CapabilityItem.WeaponCategories.SWORD
                || category == CapabilityItem.WeaponCategories.LONGSWORD
                || category == CapabilityItem.WeaponCategories.GREATSWORD;
    }

    // Whether a second idle weapon of this stack's category may be shown at the
    // off-hand position: the category must have such a position (above) AND
    // Epic Fight itself must allow the item in the off-hand. The latter is
    // CapabilityItem#canBePlacedOffhand() — the item's own, held-state-
    // independent flag (default true; the Tachi/Uchigatana/Greatsword/Spear/
    // Longsword presets set it false). Style#canUseOffhand() is deliberately
    // NOT used: it describes the CURRENT main-hand style (e.g. TWO_HAND while
    // something else is wielded), not whether this weapon type can be dual-wielded.
    private static boolean canShowSecondIdle(CapabilityItem.WeaponCategories category, ItemStack stack) {
        return hasOffhandDisplayPosition(category)
                && EpicFightCapabilities.getItemStackCapability(stack).canBePlacedOffhand();
    }

    // First idle-slot stack (ascending slot order) whose weapon is `category`,
    // or ItemStack.EMPTY. Includes the currently held slot on purpose: sheaths
    // are shown regardless of held state. Used for the generic category
    // sheaths (one drawing per side is enough, they are identical for every
    // weapon of the category); the idle weapon BODIES are all drawn (see the
    // idle-slot loop), and the per-item detached sheaths too.
    private static ItemStack findIdleStack(Player player, CapabilityItem.WeaponCategories category) {
        for (int slot : Config.getIdleSlots()) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!SheathAllowlist.isSheathAllowed(stack)) continue;
            if (isBackOnlyItem(stack)) continue;
            if (weaponCategoryOf(stack) == category) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    // Second idle-slot stack of `category` (same scan order/inclusion rules as
    // findIdleStack), or EMPTY when there is none or the category can't be
    // dual-wielded (see canShowSecondIdle). Only the left-side sheath needs it; a
    // third and later weapon's generic sheath would coincide with the first two.
    private static ItemStack findSecondIdleStack(Player player, CapabilityItem.WeaponCategories category) {
        boolean seenFirst = false;
        for (int slot : Config.getIdleSlots()) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!SheathAllowlist.isSheathAllowed(stack)) continue;
            if (isBackOnlyItem(stack)) continue;
            if (weaponCategoryOf(stack) != category) continue;
            if (!seenFirst) {
                seenFirst = true;
                continue;
            }
            return canShowSecondIdle(category, stack) ? stack : ItemStack.EMPTY;
        }
        return ItemStack.EMPTY;
    }

    // True when `owner` (the stack findIdleStack picked as the owner of the main-hand side sheath of `category`) is the
    // weapon currently HELD, and the main-hand side position is taken by another idle weapon of the category that is
    // drawn there but gets no sheath (not sheath-allowed, e.g. a Weapons of Miracles longsword), while no sheathed
    // one shares the spot. Showing the held weapon's empty sheath there would make that other weapon look as if it
    // were sheathed in it, so the sheath is skipped (the held weapon's own side/mode takes over, see
    // hasCompetingIdleWeapon). Side rule as in the idle-slot loop: the rank counts every allowed idle weapon of
    // the category; with a second (off-hand) position, odd ranks are on the left.
    private static boolean sheathSpotTakenByUnsheathed(
            Player player, CapabilityItem.WeaponCategories category, ItemStack owner) {
        if (owner.isEmpty() || owner != player.getMainHandItem()) return false;
        int selected = player.getInventory().selected;
        int rank = 0;
        boolean takenByUnsheathed = false;
        for (int slot : Config.getIdleSlots()) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!SheathAllowlist.isAllowed(stack)) continue;
            if (weaponCategoryOf(stack) != category) continue;
            int r = rank++;
            if (slot == selected) continue;
            boolean left = canShowSecondIdle(category, stack) && r % 2 == 1;
            if (left) continue;
            if (SheathAllowlist.isSheathAllowed(stack)) return false;
            takenByUnsheathed = true;
        }
        return takenByUnsheathed;
    }

    // Detached-sheath-category (currently: tachi) specialization of
    // hasCompetingIdleWeapon: also resolves the held item's own category and
    // gates on it being a detached-sheath one. False whenever there's no such
    // competing pair, including when the held item is the only one of its
    // category among the idle slots, or doesn't have a detached-sheath category.
    // Shared by renderSlot0Weapon,
    // redirectMainHandRenderItemInHand, and renderHeldDetachedSheath so the
    // collision definition stays in one place.
    private static boolean hasCompetingHeldDetachedSheathWeapon(Player player) {
        ItemStack heldStack = player.getMainHandItem();
        if (isBackOnlyItem(heldStack)) return false;
        WeaponCategory rawHeldCategory = weaponCategoryOf(heldStack);
        if (!(rawHeldCategory instanceof CapabilityItem.WeaponCategories heldCategory)) return false;
        if (!DETACHED_SHEATH_SPECS.containsKey(heldCategory)) return false;

        return hasCompetingIdleWeapon(player, heldCategory);
    }

    // Computes inverse(correction_main) × correction_off from the Chest-bone matrices.
    // getCorrectionMatrix returns (poses[joint] × correction), so when we take
    //   inverse(matMain) × matOff = inverse(poses[chest] × corr_main) × (poses[chest] × corr_off)
    //                             = inverse(corr_main) × corr_off
    // the bone pose cancels, yielding a pose-independent constant.
    //
    // sheathOffsetKey, when non-null, applies an extra correction (TuneableOffset
    // lookup by that key) onto matOff before the relative offset is derived, so
    // the resulting cached constant lines up with wherever the sheath needs to
    // sit for the mode this call is computing the cache for. Katana (native
    // sheath) passes null — no such correction exists for it. Tachi passes
    // spec.sheathWaistOffsetKey() ("tachi_sheath_waist") here — a value
    // independent of spec.sheathOffsetKey() ("tachi_sheath", BACK-mode only),
    // since the two modes were found to need different tuning.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static OpenMatrix4f computeSheathRelativeOffset(
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            HumanoidArmature humanoidArmature, OpenMatrix4f[] poses, String sheathOffsetKey) {

        Joint savedMain = entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND);
        Joint savedOff  = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);

        entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, humanoidArmature.chest);
        OpenMatrix4f matMain = new OpenMatrix4f(
                renderer.getCorrectionMatrix(entitypatch, InteractionHand.MAIN_HAND, poses));

        entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
        OpenMatrix4f matOff = new OpenMatrix4f(
                renderer.getCorrectionMatrix(entitypatch, InteractionHand.OFF_HAND, poses));

        entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, savedMain);
        entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOff);

        if (sheathOffsetKey != null) {
            TuneableOffset sheathOff = TuneableOffset.REGISTRY.get(sheathOffsetKey);
            float sTx   = sheathOff != null ? sheathOff.tx   : 0.0f;
            float sTy   = sheathOff != null ? sheathOff.ty   : 0.0f;
            float sTz   = sheathOff != null ? sheathOff.tz   : 0.0f;
            float sRotX = sheathOff != null ? sheathOff.rotX : 0.0f;
            float sRotY = sheathOff != null ? sheathOff.rotY : 0.0f;
            float sRotZ = sheathOff != null ? sheathOff.rotZ : 0.0f;
            matOff.translate(sTx, sTy, sTz);
            matOff.rotateDeg(sRotX, Vec3f.X_AXIS);
            matOff.rotateDeg(sRotY, Vec3f.Y_AXIS);
            matOff.rotateDeg(sRotZ, Vec3f.Z_AXIS);
        }

        // relative = inverse(matMain) × matOff
        OpenMatrix4f relative = new OpenMatrix4f(matMain);
        relative.invert();
        relative.mulBack(matOff);
        return relative;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void ensureKatanaSheathOffsetCached(
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            HumanoidArmature humanoidArmature, OpenMatrix4f[] poses) {
        if (katanaSheathRelativeOffset == null) {
            katanaSheathRelativeOffset = computeSheathRelativeOffset(renderer, entitypatch, humanoidArmature, poses, null);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static OpenMatrix4f ensureDetachedSheathOffsetCached(
            CapabilityItem.WeaponCategories category, DetachedSheathSpec spec,
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            HumanoidArmature humanoidArmature, OpenMatrix4f[] poses) {
        OpenMatrix4f cached = detachedSheathRelativeOffsets.get(category);
        if (cached == null) {
            cached = computeSheathRelativeOffset(renderer, entitypatch, humanoidArmature, poses, spec.sheathWaistOffsetKey());
            detachedSheathRelativeOffsets.put(category, cached);
        }
        return cached;
    }

    // ── Injection ─────────────────────────────────────────────────────────────

    @SuppressWarnings({"rawtypes", "unchecked"})
    @Inject(method = "renderLayer", at = @At("TAIL"), remap = false)
    private void onRenderLayerTail(
            LivingEntityPatch entitypatch,
            LivingEntity entityliving,
            RenderLayer vanillaLayer,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            float bob, float yRot, float xRot, float partialTicks,
            CallbackInfo ci) {

        // Prerequisites shared by both rendering blocks.
        if (!(entityliving instanceof Player player)) return;
        if (!(entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature)) return;

        // Pre-warm the sheath offset caches on any frame a katana/tachi is in the
        // hotbar, before the first ladder-climbing redirect ever needs them.
        // FMLClientSetupEvent is too early (no player/poses exist yet), so the
        // earliest practical moment is the first TAIL render frame with context.
        if (katanaSheathRelativeOffset == null) {
            for (int i = 0; i < 9; i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (!(s.getItem() instanceof UchigatanaItem)) continue;
                RenderItemBase kr = rendererFor(s);
                if (kr != null) ensureKatanaSheathOffsetCached(kr, entitypatch, humanoidArmature, poses);
                break;
            }
        }
        for (Map.Entry<CapabilityItem.WeaponCategories, DetachedSheathSpec> entry : DETACHED_SHEATH_SPECS.entrySet()) {
            CapabilityItem.WeaponCategories detachedCategory = entry.getKey();
            if (detachedSheathRelativeOffsets.containsKey(detachedCategory)) continue;
            for (int i = 0; i < 9; i++) {
                ItemStack s = player.getInventory().getItem(i);
                WeaponCategory rawSlotCategory = weaponCategoryOf(s);
                if (rawSlotCategory != detachedCategory) continue;
                RenderItemBase dr = rendererFor(s);
                if (dr != null) {
                    ensureDetachedSheathOffsetCached(detachedCategory, entry.getValue(), dr, entitypatch, humanoidArmature, poses);
                }
                break;
            }
        }

        // First person with the body display turned off: all of it is drawn into nothing (the worn gloves are on the
        // hands and keep the real buffer).
        MultiBufferSource handBuffer = buffer;
        if (FirstPersonDisplay.hidden()) buffer = DiscardingBufferSource.INSTANCE;

        net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                Minecraft.getInstance().getItemRenderer();
        int chestId = humanoidArmature.chest.getId();
        OpenMatrix4f originalChestPose = poses[chestId];

        // Each block below is independent: early returns inside renderSlot0Weapon
        // do not prevent the fishing rod block from running.
        renderSlot0Weapon(entitypatch, player, postStack, buffer, packedLight, poses,
                humanoidArmature, chestId, originalChestPose, itemRenderer);

        // Gloves / knuckles (FIST) worn on both hands (config fistGlovesWorn, default off).
        if (Config.fistGlovesWorn) {
            renderWornGloves(entitypatch, player, postStack, handBuffer, packedLight, poses, partialTicks);
        }

        // Independent sheath for whatever detached-sheath-category weapon is
        // actually held (if any) — separate from slot0's own display above.
        // Handles both normal holding and ladder-climbing (stowed position).
        // No-ops when the held item is slot0 itself or isn't a
        // detached-sheath category.
        renderHeldDetachedSheath(entitypatch, player, postStack, buffer, packedLight,
                poses, humanoidArmature, itemRenderer);
        // The sheath of the great tachi held (or stowed) in the off hand.
        renderOffhandDetachedSheath(entitypatch, player, postStack, buffer, packedLight,
                poses, humanoidArmature, itemRenderer);

        // Katana dual-wield sheath compensation — not currently reachable
        // (Epic Fight doesn't support katana dual-wielding yet), added
        // preemptively in case it is added later. See
        // renderHeldKatanaDualWieldSheath for why this is needed.
        renderHeldKatanaDualWieldSheath(entitypatch, player, postStack, buffer, packedLight,
                poses, humanoidArmature, itemRenderer);

        // ── Fishing rod on back ────────────────────────────────────────────────
        // Scans hotbar 0-8 for the first rod. Skipped when a rod is in main hand.
        if (!(player.getMainHandItem().getItem() instanceof FishingRodItem)) {
            ItemStack rodStack = null;
            for (int i = 0; i < 9; i++) {
                ItemStack s = player.getInventory().getItem(i);
                if (s.getItem() instanceof FishingRodItem && SheathAllowlist.isAllowed(s)) {
                    rodStack = s;
                    break;
                }
            }

            if (rodStack != null) {
                // Reuse the forceOverride matrix path: look up the Chest correction
                // from the renderer's mainhand maps and mulFront with the original
                // (unshifted) chest bone pose.
                RenderItemBase rodRenderer =
                        rendererFor(rodStack);
                if (rodRenderer != null) {
                    RenderItemBaseAccessor rodAcc = (RenderItemBaseAccessor) rodRenderer;
                    String chestName = humanoidArmature.chest.getName();
                    Map<String, OpenMatrix4f> perItemMap = rodAcc.getMainhandCorrectionTransforms();
                    Map<String, OpenMatrix4f> globalMap =
                            RenderItemBaseAccessor.getGlobalMainhandItemTransforms();
                    OpenMatrix4f correction =
                            perItemMap.getOrDefault(chestName, globalMap.get(chestName));
                    OpenMatrix4f rodMatrix = new OpenMatrix4f(correction);
                    rodMatrix.mulFront(originalChestPose);

                    postStack.pushPose();
                    MathUtils.mulStack(postStack, rodMatrix);
                    postStack.translate(ROD_OFFSET_X, ROD_OFFSET_Y, ROD_OFFSET_Z);
                    postStack.mulPose(Axis.XP.rotationDegrees(ROD_ROT_X));
                    RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                            player, rodStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                            false, postStack, buffer, packedLight);
                    postStack.popPose();
                }
            }
        }

        // ── Bow / Crossbow on back (or bow at waist) ────────────────────────────
        // Scans hotbar 0-8. Each bow/crossbow NOT in the main hand is rendered.
        // Both can appear simultaneously (dual-carry is valid).
        // bow.json / crossbow.json configure offhand.Chest, so the OFF_HAND Chest
        // matrix already carries the correct back-sheathing position and rotation —
        // no extra offsets needed for the (default) BACK mode. BOW alone can
        // instead be carried at the waist (Torso bone + TuneableOffset "bow",
        // same pattern as sword/longsword) when Config.sheatheBowAtWaist is
        // true — CROSSBOW always stays BACK-mode regardless of this flag.
        int selectedSlot = player.getInventory().selected;
        for (int i = 0; i < 9; i++) {
            if (i == selectedSlot) continue;
            ItemStack rangedStack = player.getInventory().getItem(i);
            boolean isBow = rangedStack.getItem() instanceof BowItem;
            if (!isBow && !(rangedStack.getItem() instanceof CrossbowItem)) continue;
            if (!SheathAllowlist.isAllowed(rangedStack)) continue;

            if (isBow && Config.sheatheBowAtWaist) {
                TuneableOffset off = TuneableOffset.REGISTRY.get("bow");
                float tx   = off != null ? off.tx   : 0.0f;
                float ty   = off != null ? off.ty   : 0.0f;
                float tz   = off != null ? off.tz   : 0.0f;
                float rotX = off != null ? off.rotX : 0.0f;
                float rotY = off != null ? off.rotY : 0.0f;
                float rotZ = off != null ? off.rotZ : 0.0f;

                OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
                torsoMatrix.translate(tx, ty, tz);

                postStack.pushPose();
                MathUtils.mulStack(postStack, torsoMatrix);
                postStack.mulPose(Axis.XP.rotationDegrees(rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
                // Same render call as the BACK branch below — only the base
                // transform (Torso vs Chest-correction) differs.
                RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                        player, rangedStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        false, postStack, buffer, packedLight);
                postStack.popPose();
                continue;
            }

            RenderItemBase rangedRenderer =
                    rendererFor(rangedStack);
            if (rangedRenderer == null) continue;

            Joint savedOffJoint = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
            OpenMatrix4f rangedMatrix = new OpenMatrix4f(
                    rangedRenderer.getCorrectionMatrix(entitypatch, InteractionHand.OFF_HAND, poses));
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOffJoint);

            postStack.pushPose();
            MathUtils.mulStack(postStack, rangedMatrix);
            // RenderTwoHandedRangedWeapon uses RIGHT_HAND + leftHand=false even for OFF_HAND.
            RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                    player, rangedStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    false, postStack, buffer, packedLight);
            postStack.popPose();
        }

        // ── Shield on back ─────────────────────────────────────────────────────
        // Scans hotbar 0-8. Skips if:
        //   (a) the slot is the selected (main-hand) slot, or
        //   (b) a shield is already equipped in the off-hand (already visible there).
        // shield.json defines offhand.Chest, so no extra offset is needed.
        // RenderShield.alwaysInHand is false (not set in shield.json → default false),
        // so setParentJointOfHand correctly routes the correction matrix to Chest.
        boolean shieldInOffHand = player.getOffhandItem().getItem() instanceof ShieldItem;
        for (int i = 0; i < 9; i++) {
            if (i == selectedSlot) continue;
            if (shieldInOffHand) continue;
            ItemStack shieldStack = player.getInventory().getItem(i);
            if (!(shieldStack.getItem() instanceof ShieldItem)) continue;
            if (!SheathAllowlist.isAllowed(shieldStack)) continue;

            RenderItemBase shieldRenderer =
                    rendererFor(shieldStack);
            if (shieldRenderer == null) continue;

            Joint savedOffJoint = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
            OpenMatrix4f shieldMatrix = new OpenMatrix4f(
                    shieldRenderer.getCorrectionMatrix(entitypatch, InteractionHand.OFF_HAND, poses));
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOffJoint);

            postStack.pushPose();
            MathUtils.mulStack(postStack, shieldMatrix);
            // Per-item nudge ("<namespace>.<id>_back", e.g. "wom.gesetz_back"), for shields whose own display is not
            // the vanilla shield's (Epic Fight's shield-on-back correction is made for the vanilla one).
            applyItemBackNudge(postStack, shieldStack);
            BakedModel shieldModel = itemRenderer.getItemModelShaper().getItemModel(shieldStack);
            itemRenderer.render(shieldStack, ItemDisplayContext.THIRD_PERSON_LEFT_HAND,
                    true, postStack, buffer, packedLight, OverlayTexture.NO_OVERLAY, shieldModel);
            postStack.popPose();

            renderShieldHandleAtWrist(shieldStack, shieldRenderer, poses, humanoidArmature,
                    postStack, buffer, packedLight, itemRenderer);
        }

        // ── Off-hand weapon on back (when main-hand style disables offhand) ────
        // getStyle().canUseOffhand() returns false when the main-hand weapon is in
        // a style that prevents dual-wielding (e.g. TWO_HAND greatsword). The off-
        // hand weapon is then idle, so we show it on the back at the Chest bone.
        // Shields in the off-hand are excluded (already handled by the block above).
        // alwaysInHand=true weapons (no dedicated item_skin JSON) are skipped — they
        // fall back to the air renderer whose getCorrectionMatrix ignores the joint
        // override; add them to FORCE_SHEATH_CATEGORIES if needed after in-game test.
        if (!shieldInOffHand) {
            ItemStack offhandStack = player.getOffhandItem();
            if (!offhandStack.isEmpty() && SheathAllowlist.isAllowed(offhandStack)) {
                CapabilityItem offCap = EpicFightCapabilities.getItemStackCapability(offhandStack);
                WeaponCategory offRawCat = weaponCategoryOf(offhandStack);
                if (offRawCat instanceof CapabilityItem.WeaponCategories offCat
                        && !SKIP_CATEGORIES.contains(offCat)) {

                    if (!entitypatch.isOffhandItemValid()) {

                        if (isAwakenBlade(offhandStack)) {
                            renderAwaken(entitypatch, player, offhandStack, true, postStack, buffer, packedLight,
                                    poses, humanoidArmature, originalChestPose, itemRenderer);
                        } else if (MeshWeaponIdleRenderer.tryRender(offhandStack, player, postStack, buffer,
                                packedLight, poses, humanoidArmature, originalChestPose,
                                () -> computeEfCarryCorrection(humanoidArmature), true, false)) {
                            // EFN 3D mesh weapon (e.g. the Exile Blade) in the off-hand: drawn as a mesh at
                            // the left position, never as the flat item icon.
                        } else if (isWakizashi(offhandStack)) {
                            // The 脇差 in the left hand: at the left hip, its two-sword place.
                            renderWakizashi(offhandStack, true, postStack, buffer, packedLight, poses, humanoidArmature,
                                    itemRenderer);
                        } else if (isOffhandKatana(offhandStack)) {
                            renderOffhandKatana(entitypatch, player, offhandStack, true, postStack, buffer, packedLight, poses,
                                    humanoidArmature, itemRenderer);
                        } else if (offCat == CapabilityItem.WeaponCategories.DAGGER) {
                            // DAGGER offhand uses its own key so position can differ from slot-0.
                            renderDaggerAtWaist("dagger_offhand", offhandStack, player, postStack,
                                    buffer, packedLight, poses, humanoidArmature.thighL);
                        } else if (offCat == CapabilityItem.WeaponCategories.SWORD) {
                            // Off-hand sword shown here only while dual-wield isn't
                            // actually valid (see isOffhandItemValid() check above) —
                            // always the left position, no evacuation concept needed.
                            boolean useWaist = swordAtWaist(offhandStack);
                            OpenMatrix4f baseMatrix;
                            if (useWaist) {
                                baseMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
                            } else {
                                RenderItemBase offSwordRenderer =
                                        rendererFor(offhandStack);
                                if (offSwordRenderer == null) {
                                    baseMatrix = null;
                                } else {
                                    baseMatrix = resolveChestCorrectionViaOffHand(
                                            offSwordRenderer, entitypatch, humanoidArmature, poses);
                                }
                            }
                            if (baseMatrix != null) {
                                renderSwordBody(useWaist ? "sword_offhand" : "sword_offhand_back",
                                        offhandStack, baseMatrix, postStack, buffer, packedLight, itemRenderer);
                            }
                        } else if (offCat == CapabilityItem.WeaponCategories.LONGSWORD) {
                            // Exact duplicate of the SWORD offhand branch above
                            // (unreachable in current gameplay — LONGSWORD has
                            // canBePlacedOffhand(false) — kept for consistency).
                            boolean useWaist = longswordAtWaist(offhandStack);
                            OpenMatrix4f baseMatrix;
                            if (useWaist) {
                                baseMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
                            } else {
                                RenderItemBase offLongswordRenderer =
                                        rendererFor(offhandStack);
                                if (offLongswordRenderer == null) {
                                    baseMatrix = null;
                                } else {
                                    baseMatrix = resolveChestCorrectionViaOffHand(
                                            offLongswordRenderer, entitypatch, humanoidArmature, poses);
                                }
                            }
                            if (baseMatrix != null) {
                                renderSwordBody(useWaist ? "longsword_offhand" : "longsword_offhand_back",
                                        offhandStack, baseMatrix, postStack, buffer, packedLight, itemRenderer);
                            }
                        } else if (offCat == CapabilityItem.WeaponCategories.GREATSWORD && isMirrorableGreatsword(offhandStack)) {
                            renderOffhandGreatsword(entitypatch, player, offhandStack, postStack, buffer, packedLight, poses,
                                    humanoidArmature, itemRenderer);
                        } else if (isOffhandMirrorTachi(offhandStack) && offCat == CapabilityItem.WeaponCategories.TACHI
                                && SheathAllowlist.isSheathAllowed(offhandStack)) {
                            // EpicFight-Resurrection's great tachi: stowed in the opposite mode of the setting (see
                            // isOffhandMirrorTachi); its sheath is drawn by renderOffhandDetachedSheath.
                            renderOffhandTachiBody(entitypatch, offhandStack, postStack, buffer, packedLight, poses,
                                    humanoidArmature, itemRenderer);
                        } else {
                            RenderItemBase offRenderer =
                                    rendererFor(offhandStack);
                            if (offRenderer != null
                                    && !((RenderItemBaseAccessor) offRenderer).getAlwaysInHand()) {

                                Joint savedOffJoint =
                                        entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
                                entitypatch.setParentJointOfHand(
                                        InteractionHand.OFF_HAND, humanoidArmature.chest);
                                OpenMatrix4f offMatrix = new OpenMatrix4f(
                                        offRenderer.getCorrectionMatrix(
                                                entitypatch, InteractionHand.OFF_HAND, poses));
                                entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOffJoint);

                                postStack.pushPose();
                                MathUtils.mulStack(postStack, offMatrix);
                                // Back-only items (Nova): the left copy of the right-hand display. tachi_back mirrored,
                                // then the item's own off-hand key "<namespace>.<item id>_back_off" (tuned separately);
                                // without such a key, the main-hand key mirrored.
                                if (isBackOnlyItem(offhandStack)) {
                                    if (offCat == CapabilityItem.WeaponCategories.TACHI) {
                                        applyOffset(postStack, TuneableOffset.REGISTRY.get("tachi_back"), true);
                                    }
                                    ResourceLocation offId = ForgeRegistries.ITEMS.getKey(offhandStack.getItem());
                                    if (offId != null) {
                                        String base = offId.getNamespace() + "." + offId.getPath() + "_back";
                                        TuneableOffset own = TuneableOffset.REGISTRY.get(base + "_off");
                                        if (own != null) applyOffset(postStack, own, false);
                                        else applyOffset(postStack, TuneableOffset.REGISTRY.get(base), true);
                                    }
                                }
                                // Collision boxes of an item with its own profile; the off-hand copy uses "<tag>_off" when registered.
                                String offHitboxTag = itemHitboxTag(offhandStack, null);
                                if (offHitboxTag != null) {
                                    String offOwn = offHitboxTag + "_off";
                                    SheathCollisionSystem.checkAndPlaySound(player,
                                            SheathHitboxProfile.REGISTRY.containsKey(offOwn) ? offOwn : offHitboxTag, postStack);
                                }
                                // Match RenderItemBase.renderItemInHand: hand==OFF_HAND → LEFT_HAND, leftHand=true.
                                RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                                        player, offhandStack, ItemDisplayContext.THIRD_PERSON_LEFT_HAND,
                                        true, postStack, buffer, packedLight);
                                postStack.popPose();
                            }
                        }
                    }
                } else if (isThighItem(offhandStack) && !entitypatch.isOffhandItemValid()) {
                    // Ender Blaster (custom category) in the off hand while Epic Fight does not draw it there:
                    // the left thigh, like the off-hand dagger. Own key "wom.ender_blaster_thigh_off".
                    renderDaggerAtWaist("wom.ender_blaster_thigh_off", offhandStack, player, postStack,
                            buffer, packedLight, poses, humanoidArmature.thighL);
                }
            }
        }
    }

    // ── Worn gloves / knuckles ────────────────────────────────────────────────
    //
    // A "glove" here is a FIST item on the body list whose Epic Fight renderer is a plain vanilla-model one
    // that is always drawn in the hand (alwaysInHand, e.g. epicfight:glove: a small cube drawn at the hand
    // bone). Mesh items (EFN's claws, handled by MeshWeaponIdleRenderer) are excluded. One glove covers one
    // hand only (see renderWornGloves); drawn with Epic Fight's own renderItemInHand, so the placement is
    // exactly what Epic Fight uses for a held glove. Visual only.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static RenderItemBase gloveRenderer(ItemStack stack) {
        if (stack.isEmpty() || !SheathAllowlist.isAllowed(stack) || FantasyWeapons.contains(stack)) return null;
        // Epic Fight gives every item it does not know (arrows, blocks, food, ...) the EMPTY capability, whose
        // category is FIST too: only items that really are registered as fist weapons count.
        CapabilityItem cap = EpicFightCapabilities.getItemStackCapability(stack);
        if (cap.isEmpty() || cap.getWeaponCategory() != CapabilityItem.WeaponCategories.FIST) return null;
        RenderItemBase renderer = rendererFor(stack);
        if (renderer == null || MeshWeaponIdleRenderer.isAvalonMeshRenderer(renderer)) return null;
        if (!((RenderItemBaseAccessor) renderer).getAlwaysInHand()) return null;
        return renderer;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderWornGloves(
            LivingEntityPatch entitypatch, Player player, PoseStack postStack, MultiBufferSource buffer,
            int packedLight, OpenMatrix4f[] poses, float partialTicks) {
        ItemStack main = player.getMainHandItem();
        ItemStack off = player.getOffhandItem();
        RenderItemBase mainR = gloveRenderer(main);
        RenderItemBase offR = gloveRenderer(off);
        // One glove = one hand. A held glove is drawn by Epic Fight on its own hand only. The gloves of the
        // idle hotbar slots fill the hands that hold no glove: the first one the right hand, the next one the
        // left hand. Both hands show a glove only when there are two gloves.
        boolean rightFree = mainR == null;
        boolean leftFree = offR == null;
        // A glove in the off hand counts as equipped on the left hand, like an off-hand sword or dagger. Epic
        // Fight draws an off-hand item only while the off hand is valid for the current main-hand weapon;
        // otherwise (and only then) it is drawn here, visually only.
        if (offR != null && !entitypatch.isOffhandItemValid()) {
            offR.renderItemInHand(off, entitypatch, InteractionHand.OFF_HAND, poses, buffer, postStack, packedLight, partialTicks);
        }
        int selected = player.getInventory().selected;
        for (int i = 0; i < 9 && (rightFree || leftFree); i++) {
            if (i == selected || !Config.isIdleSlot(i)) continue;
            ItemStack s = player.getInventory().getItem(i);
            RenderItemBase r = gloveRenderer(s);
            if (r == null) continue;
            if (rightFree) {
                r.renderItemInHand(s, entitypatch, InteractionHand.MAIN_HAND, poses, buffer, postStack, packedLight, partialTicks);
                rightFree = false;
            } else {
                r.renderItemInHand(s, entitypatch, InteractionHand.OFF_HAND, poses, buffer, postStack, packedLight, partialTicks);
                leftFree = false;
            }
        }
    }

    // ── Katana ladder-climb redirect ──────────────────────────────────────────
    //
    // When moveToolBonesToBack is active (MAIN_HAND joint == chest), Epic Fight
    // calls renderItemInHand and positions the katana at the Chest bone. We
    // intercept that call (ordinal=0 = MAIN_HAND) and replace it with the same
    // Torso-based rendering used for the sheathed back-display, so position is
    // identical whether the player is holding the katana or not.
    //
    // Condition-false path: fall through to the original renderItemInHand call.

    // The hook itself is in MainHandRedirectMixin (a plain @Redirect, the default) or MainHandModifyArgMixin (a @ModifyArg on the buffer,
    // when Epic Fight: BK's Poise & Stance, which redirects the same call, is installed); EfsmMixinPlugin picks one. They call these
    // two methods, which this mixin adds to the target class through the MainHandHooks interface.

    // The @Redirect way: draws the item here, a pass-through right away.
    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void efsm$mainHand(
            RenderItemBase renderer, ItemStack stack, LivingEntityPatch entitypatch, InteractionHand hand, OpenMatrix4f[] poses,
            MultiBufferSource buffer, PoseStack postStack, int packedLight, float partialTicks) {
        redirectMainHandRenderItemInHand(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
    }

    // The @ModifyArg way: the original call is still made, so a pass-through is not drawn here, only reported (true): the
    // original call then draws it with the real buffer, untouched. Otherwise this mod has drawn it (false), and the original
    // call is given a buffer that discards everything.
    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public boolean efsm$mainHandDeferred(
            ItemStack stack, LivingEntityPatch entitypatch, InteractionHand hand, OpenMatrix4f[] poses,
            MultiBufferSource buffer, PoseStack postStack, int packedLight, float partialTicks) {
        RenderItemBase renderer = ClientEngine.getInstance().renderEngine.getItemRenderer(stack);
        if (renderer == null) return true;
        mainHandHook = true;
        mainHandPassedThrough = false;
        try {
            redirectMainHandRenderItemInHand(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
        } finally {
            mainHandHook = false;
        }
        return mainHandPassedThrough;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void redirectMainHandRenderItemInHand(
            RenderItemBase renderer,
            ItemStack stack,
            LivingEntityPatch entitypatch,
            InteractionHand hand,
            OpenMatrix4f[] poses,
            MultiBufferSource buffer,
            PoseStack postStack,
            int packedLight,
            float partialTicks) {

        if (hiddenOnBack(entitypatch, hand)) buffer = DiscardingBufferSource.INSTANCE;

        // Moonless: glides from the back to the hand right after it was drawn (moonlessHeld).
        if (isMoonless(stack) && entitypatch.getOriginal() instanceof Player moonlessPlayer
                && moonlessHeld(stack, entitypatch, moonlessPlayer, poses, buffer, postStack, packedLight)) {
            return;
        }

        // Ladder-climb weapon handling below only applies to allowlisted
        // items; everything else keeps Epic Fight/the pre-allowlist native path.
        if (bypassClimbHandling(renderer, stack)) {
            renderBypassed(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
            return;
        }

        boolean stackIsKatana = stack.getItem() instanceof UchigatanaItem;

        if (stackIsKatana
                && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
            // A competing idle katana in slot0 no longer flips this held one
            // to the opposite mode — it evacuates to a fixed left-belt
            // position instead (same concept as vanilla sword's/dagger's
            // offhand position), regardless of Config.sheatheUchigatanaAtWaist. The
            // non-competing case (climbing while holding the only katana) is
            // completely unaffected — still the configured WAIST/BACK mode.
            boolean hasCompeting = entitypatch.getOriginal() instanceof Player katanaPlayer
                    && hasCompetingIdleWeapon(katanaPlayer, CapabilityItem.WeaponCategories.UCHIGATANA);

            if (hasCompeting) {
                ensureKatanaSheathOffsetCached(renderer, entitypatch, humanoidArmature, poses);
                renderKatanaLeftBeltEvacuation(stack, (Entity) entitypatch.getOriginal(), humanoidArmature, poses, postStack, buffer, packedLight);
            } else if (Config.sheatheUchigatanaAtWaist) {
                ensureKatanaSheathOffsetCached(renderer, entitypatch, humanoidArmature, poses);

                TuneableOffset off = TuneableOffset.REGISTRY.get("uchigatana");
                float tx   = off != null ? off.tx   : 0.0f;
                float ty   = off != null ? off.ty   : 0.0f;
                float tz   = off != null ? off.tz   : 0.0f;
                float rotX = off != null ? off.rotX : 0.0f;
                float rotY = off != null ? off.rotY : 0.0f;
                float rotZ = off != null ? off.rotZ : 0.0f;

                int torsoId = humanoidArmature.torso.getId();
                OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[torsoId]);
                torsoMatrix.translate(tx, ty, tz);

                net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                        Minecraft.getInstance().getItemRenderer();

                postStack.pushPose();
                MathUtils.mulStack(postStack, torsoMatrix);
                postStack.mulPose(Axis.XP.rotationDegrees(rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));

                applyCommonNudge(postStack, stack);
                applyBodyModelNudge(postStack, stack);
                ItemStack sheathed = katanaSheathRelativeOffset != null
                        ? ReforgeUchigatana.sheathedModel(stack) : ItemStack.EMPTY;
                if (!sheathed.isEmpty()) {
                    ReforgeUchigatana.drawSheathed((Entity) entitypatch.getOriginal(), sheathed, false,
                            postStack, buffer, packedLight);
                } else {
                    itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                            packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);

                    if (katanaSheathRelativeOffset != null) {
                        ItemStack sheathStack = new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get());
                        postStack.pushPose();
                        MathUtils.mulStack(postStack, katanaSheathRelativeOffset);
                        SheathCollisionSystem.checkAndPlaySound((Entity) entitypatch.getOriginal(), "uchigatana", postStack);
                        itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
                        postStack.popPose();
                    }
                }

                postStack.popPose();
            } else {
                // Native BACK-mode passthrough — identical to Epic Fight's own
                // default climbing render, same as the non-competing case. (Not for Reforge's katana, whose blade and sheath
                // do not lie along each other that way: its sheathed model is drawn.)
                ItemStack sheathed = ReforgeUchigatana.sheathedModel(stack);
                if (!sheathed.isEmpty()) {
                    postStack.pushPose();
                    MathUtils.mulStack(postStack, renderer.getCorrectionMatrix(entitypatch, hand, poses));
                    ReforgeUchigatana.drawSheathed((Entity) entitypatch.getOriginal(), sheathed, true,
                            postStack, buffer, packedLight);
                    postStack.popPose();
                } else {
                    passThroughDraw(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
                }
            }
        } else if (isDetachedSheathCategory(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
            // Detached-sheath category (currently: tachi) actually held,
            // climbing (either Config mode). Chooses WAIST (Torso) or BACK
            // (native Chest) stowed rendering based on whether hotbar slot 0
            // has a competing weapon of the same category — mode-switching
            // instead of an OVERLAP_TX/TY/TZ positional shift, symmetric with
            // renderHeldDetachedSheath's collision handling for the
            // independent sheath. Non-player holders (mobs) have no
            // hotbar/slot0 concept, so they never have a competing item and
            // always use the configured mode. Katana is unaffected (handled
            // above; its BACK-mode climbing stays native/unmodified).
            WeaponCategory rawHeldCategory = weaponCategoryOf(stack);
            if (!(rawHeldCategory instanceof CapabilityItem.WeaponCategories heldCategory)) return;
            DetachedSheathSpec spec = DETACHED_SHEATH_SPECS.get(heldCategory);
            if (spec == null) return;

            // Evil Tachi puffs smoke along its blade at the hand (Weapons of Miracles): not where this mod draws it now.
            ResourceLocation heldId = ForgeRegistries.ITEMS.getKey(stack.getItem());
            if (heldId != null && "wom:evil_tachi".equals(heldId.toString())
                    && entitypatch.getOriginal() instanceof Player smokePlayer) {
                com.yoshio.epic_fight_sheathing_master.HeldWeaponSmoke.mark(smokePlayer);
            }

            if (entitypatch.getOriginal() instanceof Player mirrorPlayer && isMirroredFantasyKatana(mirrorPlayer, stack)) {
                int chestId = humanoidArmature.chest.getId();
                drawMirrored(new OpenMatrix4f(poses[humanoidArmature.torso.getId()]), 42, postStack, buffer,
                        mirrored -> renderIdleWeaponBody(entitypatch, mirrorPlayer, stack, heldCategory, false, postStack,
                                mirrored, packedLight, poses, humanoidArmature, chestId, poses[chestId],
                                Minecraft.getInstance().getItemRenderer()));
                return;
            }

            boolean hasCompeting = entitypatch.getOriginal() instanceof Player player
                    && hasCompetingHeldDetachedSheathWeapon(player);
            boolean configuredWaist = useWaistConfig(stack, heldCategory);
            // (Fantasy Weapons keep their place)
            boolean useWaistMode = hasCompeting && !FantasyWeapons.contains(stack) ? !configuredWaist : configuredWaist;

            if (useWaistMode) {
                TuneableOffset off = TuneableOffset.REGISTRY.get(
                        resolveWaistOffsetKey(stack, heldCategory, spec, entitypatch, humanoidArmature));
                float tx   = off != null ? off.tx   : 0.0f;
                float ty   = off != null ? off.ty   : 0.0f;
                float tz   = off != null ? off.tz   : 0.0f;
                float rotX = off != null ? off.rotX : 0.0f;
                float rotY = off != null ? off.rotY : 0.0f;
                float rotZ = off != null ? off.rotZ : 0.0f;

                int torsoId = humanoidArmature.torso.getId();
                OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[torsoId]);
                torsoMatrix.translate(tx, ty, tz);

                net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                        Minecraft.getInstance().getItemRenderer();

                postStack.pushPose();
                MathUtils.mulStack(postStack, torsoMatrix);
                postStack.mulPose(Axis.XP.rotationDegrees(rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));

                applyCommonNudge(postStack, stack);
                applyBodyModelNudge(postStack, stack);
                itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);

                postStack.popPose();
            } else {
                // Explicit Chest-bone (main-hand correction) position, same as
                // renderSlot0Weapon's idle rendering — no OVERLAP needed, since
                // any collision was already resolved by switching mode instead.
                // tachi_back is applied AFTER matrixMain (i.e. in the blade's
                // own corrected local frame), matching renderSlot0Weapon. Using
                // renderer.renderItemInHand(...) directly here would apply
                // tachi_back as an outer transform around that call's own
                // internal correction matrix instead — a different, incorrect
                // frame (previously diagnosed as the cause of a positioning bug
                // in the non-competing held-tachi BACK-mode case).
                Joint savedMainJoint = entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND);
                entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, humanoidArmature.chest);
                OpenMatrix4f matrixMain = new OpenMatrix4f(
                        carryRenderer(stack, renderer).getCorrectionMatrix(entitypatch, InteractionHand.MAIN_HAND, poses));
                entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, savedMainJoint);
                matrixMain = withCommonBoneNudge(matrixMain, poses[humanoidArmature.chest.getId()], stack);

                net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                        Minecraft.getInstance().getItemRenderer();

                postStack.pushPose();
                MathUtils.mulStack(postStack, matrixMain);
                if (heldCategory == CapabilityItem.WeaponCategories.TACHI) {
                    TuneableOffset backOff = TuneableOffset.REGISTRY.get("tachi_back");
                    if (backOff != null) {
                        postStack.translate(backOff.tx, backOff.ty, backOff.tz);
                        postStack.mulPose(Axis.XP.rotationDegrees(backOff.rotX));
                        postStack.mulPose(Axis.YP.rotationDegrees(backOff.rotY));
                        postStack.mulPose(Axis.ZP.rotationDegrees(backOff.rotZ));
                    }
                }
                applyItemBackNudge(postStack, stack);
                applyBodyModelNudge(postStack, stack);
                itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
                postStack.popPose();
            }
        } else if (isResurrectionBlade(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature resurrectionArmature
                && isChestAlreadyOccupied(entitypatch, resurrectionArmature)
                && entitypatch.getOriginal() instanceof Player resurrectionPlayer) {
            // EpicFight-Resurrection's katana / phantom katana / yamato held while climbing: where they are when idle.
            renderResurrectionBlade(entitypatch, resurrectionPlayer, stack, postStack, buffer, packedLight, poses,
                    resurrectionArmature, Minecraft.getInstance().getItemRenderer());
        } else if (isWakizashi(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature wakizashiArmature
                && isChestAlreadyOccupied(entitypatch, wakizashiArmature)) {
            renderRightHandWakizashi(stack, true, postStack, buffer, packedLight, poses, wakizashiArmature,
                    Minecraft.getInstance().getItemRenderer());
        } else if (isHandOfMalenia(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature maleniaArmature
                && isChestAlreadyOccupied(entitypatch, maleniaArmature)) {
            if (entitypatch.getOriginal() instanceof Player maleniaPlayer && isMirroredFantasyKatana(maleniaPlayer, stack)) {
                drawMirrored(new OpenMatrix4f(poses[maleniaArmature.torso.getId()]), 42, postStack, buffer,
                        mirrored -> renderHandOfMalenia(stack, postStack, mirrored, packedLight, poses, maleniaArmature,
                                Minecraft.getInstance().getItemRenderer()));
            } else {
                renderHandOfMalenia(stack, postStack, buffer, packedLight, poses, maleniaArmature,
                        Minecraft.getInstance().getItemRenderer());
            }
        } else if (isSatsujin(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature satsujinArmature
                && isChestAlreadyOccupied(entitypatch, satsujinArmature)
                && entitypatch.getOriginal() instanceof Player satsujinPlayer) {
            // Satsujin held while climbing: blade and its scabbard where they are when it is idle (waist or back, per the config).
            renderSatsujin(entitypatch, satsujinPlayer, stack, postStack, buffer, packedLight, poses, satsujinArmature,
                    Minecraft.getInstance().getItemRenderer());
        } else if (isBackOnlyItem(stack) && !isMoonless(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature backOnlyArmature
                && isChestAlreadyOccupied(entitypatch, backOnlyArmature)
                && entitypatch.getOriginal() instanceof Player backOnlyPlayer) {
            // A back-only item (Nova) held while climbing goes to the very place it has when it is idle on the back.
            renderHeldBackOnlyItem(renderer, stack, entitypatch, backOnlyArmature, backOnlyPlayer, poses, postStack,
                    buffer, packedLight, false);
        } else if (weaponCategoryOf(stack)
                == CapabilityItem.WeaponCategories.SWORD
                && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)
                && entitypatch.getOriginal() instanceof Player swordPlayer) {
            // A competing idle sword in slot0 would otherwise collide with
            // this held one at the same right position — evacuate the held
            // one to the left position instead (sword has no WAIST/BACK mode
            // to switch between here, unlike tachi/katana — the mode is
            // still Config-driven, only the side changes). Off-hand-is-sword
            // (genuine dual-wield) is excluded: the left position is already
            // the off-hand's own position in that case.
            boolean offhandIsSword = weaponCategoryOf(swordPlayer.getOffhandItem()) == CapabilityItem.WeaponCategories.SWORD;
            boolean evacuateToLeft = !offhandIsSword
                    && hasCompetingIdleWeapon(swordPlayer, CapabilityItem.WeaponCategories.SWORD);

            boolean useWaist = swordAtWaist(stack);
            OpenMatrix4f baseMatrix = resolveSwordBaseMatrix(carryRenderer(stack, renderer), entitypatch, humanoidArmature, poses, useWaist, evacuateToLeft);
            String offsetKey = evacuateToLeft
                    ? (useWaist ? "sword_offhand" : "sword_offhand_back")
                    : (useWaist ? "sword" : "sword_back");

            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                    Minecraft.getInstance().getItemRenderer();
            renderSwordBody(offsetKey, stack, baseMatrix, postStack, buffer, packedLight, itemRenderer);
        } else if (weaponCategoryOf(stack)
                == CapabilityItem.WeaponCategories.LONGSWORD
                && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)
                && entitypatch.getOriginal() instanceof Player longswordPlayer) {
            // Exact duplicate of the SWORD evacuation branch above. Offhand
            // dual-wield is unreachable for LONGSWORD (canBePlacedOffhand(false)
            // in Epic Fight's own preset), so evacuateToLeft is effectively
            // always driven by hasCompetingIdleWeapon alone — kept in this
            // form for consistency and in case that restriction changes later.
            boolean offhandIsLongsword = weaponCategoryOf(longswordPlayer.getOffhandItem()) == CapabilityItem.WeaponCategories.LONGSWORD;
            boolean evacuateToLeft = !offhandIsLongsword
                    && hasCompetingIdleWeapon(longswordPlayer, CapabilityItem.WeaponCategories.LONGSWORD);

            boolean useWaist = longswordAtWaist(stack);
            OpenMatrix4f baseMatrix = resolveSwordBaseMatrix(carryRenderer(stack, renderer), entitypatch, humanoidArmature, poses, useWaist, evacuateToLeft);
            String offsetKey = evacuateToLeft
                    ? (useWaist ? "longsword_offhand" : "longsword_offhand_back")
                    : (useWaist ? "longsword" : "longsword_back");

            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                    Minecraft.getInstance().getItemRenderer();
            renderSwordBody(offsetKey, stack, baseMatrix, postStack, buffer, packedLight, itemRenderer);
        } else if (weaponCategoryOf(stack)
                == CapabilityItem.WeaponCategories.DAGGER
                && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)
                && entitypatch.getOriginal() instanceof Player daggerPlayer) {
            // A competing idle dagger in slot0 would otherwise collide with
            // this held one at the same thighR position — evacuate the held
            // one to thighL instead (dagger has no WAIST/BACK mode to switch
            // between, unlike tachi/katana). Off-hand-is-dagger (genuine
            // dual-wield) is excluded: thighL is already the off-hand's own
            // position in that case, and must not be confused with this.
            boolean offhandIsDagger = weaponCategoryOf(daggerPlayer.getOffhandItem()) == CapabilityItem.WeaponCategories.DAGGER;
            boolean evacuateToLeftThigh = !offhandIsDagger
                    && hasCompetingIdleWeapon(daggerPlayer, CapabilityItem.WeaponCategories.DAGGER);
            if (evacuateToLeftThigh) {
                renderDaggerAtWaist("dagger_offhand", stack, daggerPlayer, postStack, buffer, packedLight, poses, humanoidArmature.thighL);
            } else {
                renderDaggerAtWaist("dagger", stack, daggerPlayer, postStack, buffer, packedLight, poses, humanoidArmature.thighR);
            }
        } else {
            renderNativeItemInHand(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
        }
    }

    // A back-only item (Nova) that is HELD while the player climbs (Epic Fight then carries held weapons on the Chest bone with
    // its own correction): drawn where it is drawn when it is idle on the back, i.e. the tuned positions —
    // main hand: Chest correction x "tachi_back" x "<item>_back"; off hand: the off-hand Chest correction x "tachi_back"
    // mirrored x "<item>_back_off" (or the main-hand key mirrored), and the same collision boxes ("<tag>_off" for the off hand).
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderHeldBackOnlyItem(
            RenderItemBase renderer, ItemStack stack, LivingEntityPatch entitypatch, HumanoidArmature humanoidArmature,
            Player player, OpenMatrix4f[] poses, PoseStack postStack, MultiBufferSource buffer, int packedLight,
            boolean offHand) {
        boolean tachi = weaponCategoryOf(stack) == CapabilityItem.WeaponCategories.TACHI;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String base = id != null ? id.getNamespace() + "." + id.getPath() + "_back" : null;
        String hitboxTag = itemHitboxTag(stack, null);

        postStack.pushPose();
        try {
            if (!offHand) {
                MathUtils.mulStack(postStack, resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses));
                if (tachi) applyOffset(postStack, TuneableOffset.REGISTRY.get("tachi_back"), false);
                applyItemBackNudge(postStack, stack);
                if (hitboxTag != null) {
                    SheathCollisionSystem.instanceSlot = player.getInventory().selected;
                    SheathCollisionSystem.checkAndPlaySound(player, hitboxTag, postStack);
                }
                Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            } else {
                MathUtils.mulStack(postStack, resolveChestCorrectionViaOffHand(renderer, entitypatch, humanoidArmature, poses));
                if (tachi) applyOffset(postStack, TuneableOffset.REGISTRY.get("tachi_back"), true);
                if (base != null) {
                    TuneableOffset own = TuneableOffset.REGISTRY.get(base + "_off");
                    if (own != null) applyOffset(postStack, own, false);
                    else applyOffset(postStack, TuneableOffset.REGISTRY.get(base), true);
                }
                if (hitboxTag != null) {
                    String offOwn = hitboxTag + "_off";
                    SheathCollisionSystem.instanceSlot = 40; // the off-hand slot: its own collision state
                    SheathCollisionSystem.checkAndPlaySound(player,
                            SheathHitboxProfile.REGISTRY.containsKey(offOwn) ? offOwn : hitboxTag, postStack);
                }
                RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                        player, stack, ItemDisplayContext.THIRD_PERSON_LEFT_HAND, true, postStack, buffer, packedLight);
            }
        } finally {
            SheathCollisionSystem.instanceSlot = 0;
            postStack.popPose();
        }
    }

    // First person with the body display turned off, and this hand's weapon moved to the back (ladder etc.).
    private static boolean hiddenOnBack(LivingEntityPatch<?> entitypatch, InteractionHand hand) {
        return FirstPersonDisplay.hidden() && entitypatch.getArmature() instanceof HumanoidArmature armature
                && entitypatch.getParentJointOfHand(hand) == armature.chest;
    }

    // True when the held-weapon ladder-climb handling in the two
    // renderItemInHand redirects must NOT run for this item:
    //  - it is not on the body allowlist, or
    //  - its renderer is Avalon's mesh_item: that renderer draws a real 3D mesh
    //    (and handles the moved-to-back Tool_R bone itself), whereas every
    //    branch below can only draw the flat item icon via renderStatic.
    private static boolean bypassClimbHandling(RenderItemBase renderer, ItemStack stack) {
        return !SheathAllowlist.isAllowed(stack)
                || isAwakenBlade(stack)
                || MeshWeaponIdleRenderer.isAvalonMeshRenderer(renderer);
    }

    // The bypassed render: not-allowlisted items go through renderNativeItemInHand
    // (unchanged dagger scale tweak etc.), Avalon mesh items through Epic
    // Fight's own renderItemInHand untouched.
    @SuppressWarnings({"rawtypes", "unchecked"})
    // C_chest · C_tool⁻¹ of Epic Fight's default item renderer: what turns a weapon held at
    // Tool_R into the same weapon carried the way Epic Fight carries a plain item on the Chest
    // (e.g. its spear) — see MeshWeaponIdleRenderer's EF_STYLE. Null when unavailable.
    private static OpenMatrix4f computeEfCarryCorrection(HumanoidArmature armature) {
        try {
            RenderItemBase def = ClientEngine.getInstance().renderEngine.getItemRenderer(new ItemStack(net.minecraft.world.item.Items.AIR));
            Map<String, OpenMatrix4f> perItem = ((RenderItemBaseAccessor) def).getMainhandCorrectionTransforms();
            Map<String, OpenMatrix4f> global = RenderItemBaseAccessor.getGlobalMainhandItemTransforms();
            OpenMatrix4f chest = perItem.getOrDefault(armature.chest.getName(), global.get(armature.chest.getName()));
            OpenMatrix4f tool = perItem.getOrDefault(armature.toolR.getName(), global.get(armature.toolR.getName()));
            if (chest == null || tool == null) return null;
            OpenMatrix4f result = new OpenMatrix4f(chest);
            OpenMatrix4f toolInv = new OpenMatrix4f(tool);
            toolInv.invert();
            result.mulBack(toolInv);
            return result;
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    // While the main-hand hook runs (efsm$mainHandRenderItemInHand), a "pass-through" (draw it the normal way) is not done here: it
    // is only noted, and the original call, which then keeps the real buffer, does the drawing. Otherwise (off hand, or no hook) it
    // draws right away.
    private static boolean mainHandHook = false;
    private static boolean mainHandPassedThrough = false;

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void passThroughDraw(
            RenderItemBase renderer, ItemStack stack, LivingEntityPatch entitypatch,
            InteractionHand hand, OpenMatrix4f[] poses, MultiBufferSource buffer,
            PoseStack postStack, int packedLight, float partialTicks) {
        // A "Reforge the Sword Edge" weapon whose scabbard this mod moves (to the setting's place, with the tunings): drawn here with
        // the Torso pose moved (its renderer takes its poses from the armature, so they cannot be handed over). Counts as drawn by
        // this mod: with the main-hand hook the original call is then silenced, as for the stowed display.
        // (a mesh renderer of another mod would ignore the discarding buffer: nothing is drawn at all)
        if (hiddenOnBack(entitypatch, hand)) return;
        if (MeshWeaponIdleRenderer.drawHeldReforge(renderer, stack, entitypatch, hand, buffer, postStack, packedLight, partialTicks)) {
            return;
        }
        if (mainHandHook && hand == InteractionHand.MAIN_HAND) {
            mainHandPassedThrough = true;
            return;
        }
        renderer.renderItemInHand(stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
    }

    private static void renderBypassed(
            RenderItemBase renderer, ItemStack stack, LivingEntityPatch entitypatch,
            InteractionHand hand, OpenMatrix4f[] poses, MultiBufferSource buffer,
            PoseStack postStack, int packedLight, float partialTicks) {
        // EpicFight Awaken's darknight pursuiters while climbing: where they are when idle (Epic Fight would hang them over the
        // other shoulder). The pair stays with its own renderer, which puts it in its sheaths.
        if (isAwakenBlade(stack) && !isAwakenDual(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature awakenArmature
                && isChestAlreadyOccupied(entitypatch, awakenArmature)
                && entitypatch.getOriginal() instanceof Player awakenPlayer) {
            renderAwaken(entitypatch, awakenPlayer, stack, hand == InteractionHand.OFF_HAND, postStack, buffer,
                    packedLight, poses, awakenArmature, poses[awakenArmature.chest.getId()],
                    Minecraft.getInstance().getItemRenderer());
            return;
        }
        if (MeshWeaponIdleRenderer.isAvalonMeshRenderer(renderer)) {
            // Held allowlisted mesh weapon while climbing a ladder (Epic Fight has
            // routed the main-hand tool bone to the Chest): stow it like the idle
            // display — waist or back per the config — instead of Epic Fight's
            // native render, which would leave the mesh at its bind-pose hand spot.
            if (hand == InteractionHand.MAIN_HAND) {
                MeshWeaponIdleRenderer.logLadderState("bypassed", entitypatch, stack,
                        entitypatch.getArmature() instanceof HumanoidArmature h && isChestAlreadyOccupied(entitypatch, h));
            }
            // The off-hand weapon (dual wield, e.g. the Exile Blade pair) is stowed too, at the left
            // position; Epic Fight may route either hand's tool bone to the Chest.
            if (SheathAllowlist.isAllowed(stack)
                    && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                    && MeshWeaponIdleRenderer.climbingStowed(entitypatch, stack,
                            isChestAlreadyOccupied(entitypatch, humanoidArmature)
                            || entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND) == humanoidArmature.chest)
                    && MeshWeaponIdleRenderer.tryRender(stack, (Entity) entitypatch.getOriginal(), postStack, buffer, packedLight,
                            poses, humanoidArmature, poses[humanoidArmature.chest.getId()],
                            () -> computeEfCarryCorrection(humanoidArmature), hand == InteractionHand.OFF_HAND, true)) {
                return;
            }
            passThroughDraw(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
            // Held: the mesh's own waist scabbard (co_tachi) still clanks against blocks.
            if (hand == InteractionHand.MAIN_HAND
                    && SheathAllowlist.isAllowed(stack)
                    && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature) {
                MeshWeaponIdleRenderer.checkHeldScabbardCollision(
                        stack, (Entity) entitypatch.getOriginal(), postStack,
                        MeshWeaponIdleRenderer.heldScabbardPoses(stack, poses, humanoidArmature, false), humanoidArmature);
                // Blades with a separate box sheath: the empty sheath stays on the body.
                MeshWeaponIdleRenderer.drawHeldSheath(
                        stack, (Entity) entitypatch.getOriginal(), postStack, buffer, packedLight, poses, humanoidArmature);
            }
        } else {
            renderNativeItemInHand(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
        }
    }

    // Held katana's ladder-climbing evacuation position when it competes with
    // a slot0 katana (see redirectMainHandRenderItemInHand) — a fixed
    // left-belt (Torso-bone) position, independent of Config.sheatheUchigatanaAtWaist,
    // same concept as vanilla sword's/dagger's offhand position. The body is
    // directly tuned via "uchigatana_offhand"; the sheath auto-follows via
    // the same katanaSheathRelativeOffset used by the normal WAIST-mode
    // katana sheath (caller must call ensureKatanaSheathOffsetCached first)
    // — that relative offset is a fixed local blade-to-sheath transform
    // (see computeSheathRelativeOffset), independent of where the blade's
    // own torsoMatrix+rotation places it in world space, so it applies
    // equally well here without needing its own separate tuning key.
    private static void renderKatanaLeftBeltEvacuation(
            ItemStack stack, Entity entity, HumanoidArmature humanoidArmature, OpenMatrix4f[] poses,
            PoseStack postStack, MultiBufferSource buffer, int packedLight) {
        net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                Minecraft.getInstance().getItemRenderer();
        int torsoId = humanoidArmature.torso.getId();

        TuneableOffset bodyOff = TuneableOffset.REGISTRY.get("uchigatana_offhand");
        float tx   = bodyOff != null ? bodyOff.tx   : 0.0f;
        float ty   = bodyOff != null ? bodyOff.ty   : 0.0f;
        float tz   = bodyOff != null ? bodyOff.tz   : 0.0f;
        float rotX = bodyOff != null ? bodyOff.rotX : 0.0f;
        float rotY = bodyOff != null ? bodyOff.rotY : 0.0f;
        float rotZ = bodyOff != null ? bodyOff.rotZ : 0.0f;

        OpenMatrix4f bodyMatrix = new OpenMatrix4f(poses[torsoId]);
        bodyMatrix.translate(tx, ty, tz);

        postStack.pushPose();
        MathUtils.mulStack(postStack, bodyMatrix);
        postStack.mulPose(Axis.XP.rotationDegrees(rotX));
        postStack.mulPose(Axis.YP.rotationDegrees(rotY));
        postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
        ItemStack sheathed = katanaSheathRelativeOffset != null ? ReforgeUchigatana.sheathedModel(stack) : ItemStack.EMPTY;
        if (!sheathed.isEmpty()) {
            ReforgeUchigatana.drawSheathed(entity, sheathed, false, postStack, buffer, packedLight);
            postStack.popPose();
            return;
        }
        itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);

        if (katanaSheathRelativeOffset != null) {
            ItemStack sheathStack = new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get());
            postStack.pushPose();
            MathUtils.mulStack(postStack, katanaSheathRelativeOffset);
            SheathCollisionSystem.checkAndPlaySound(entity, "uchigatana", postStack);
            itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            postStack.popPose();
        }

        postStack.popPose();
    }

    // Native (actually-drawn-in-hand) rendering, scaled down for Epic Fight's own daggers only
    // via "dagger"/"dagger_offhand".scale (live-tunable — /efsm tune dagger
    // scale <value>, /efsm tune dagger_offhand scale <value>), plus a small
    // manual position/rotation nudge on top of Epic Fight's own hand
    // positioning via "dagger_held"/"dagger_offhand_held" (independent of
    // "dagger"/"dagger_offhand", which only govern the thigh-stowed position)
    // — everything else passes through completely unmodified via the
    // original renderItemInHand call.
    //
    // For daggers, renderItemInHand's own logic is replicated by hand instead
    // of calling it directly — confirmed via decompilation to be exactly
    // `getCorrectionMatrix` -> `MathUtils.mulStack` -> `ItemInHandRenderer.
    // renderItem` — so the nudge/scale can be inserted AFTER the
    // hand-positioning matrix (i.e. purely around the hand's own local
    // origin) instead of wrapping the whole call as an outer transform. The
    // outer-wrap approach was tried first and confirmed broken: it also
    // scaled the hand's translation, pulling the item toward the entity's
    // root instead of just shrinking it in place.
    private static void renderNativeItemInHand(
            RenderItemBase renderer, ItemStack stack, LivingEntityPatch entitypatch,
            InteractionHand hand, OpenMatrix4f[] poses, MultiBufferSource buffer,
            PoseStack postStack, int packedLight, float partialTicks) {
        // Epic Fight's own daggers only: other mods' are drawn untouched.
        boolean isDagger = isEpicFightItem(stack)
                && weaponCategoryOf(stack) == CapabilityItem.WeaponCategories.DAGGER;
        if (isDagger) {
            boolean isMainHand = hand == InteractionHand.MAIN_HAND;
            TuneableOffset scaleOff = TuneableOffset.REGISTRY.get(isMainHand ? "dagger" : "dagger_offhand");
            float scale = scaleOff != null ? scaleOff.scale : 1.0f;

            TuneableOffset heldOff = TuneableOffset.REGISTRY.get(isMainHand ? "dagger_held" : "dagger_offhand_held");
            float tx   = heldOff != null ? heldOff.tx   : 0.0f;
            float ty   = heldOff != null ? heldOff.ty   : 0.0f;
            float tz   = heldOff != null ? heldOff.tz   : 0.0f;
            float rotX = heldOff != null ? heldOff.rotX : 0.0f;
            float rotY = heldOff != null ? heldOff.rotY : 0.0f;
            float rotZ = heldOff != null ? heldOff.rotZ : 0.0f;

            OpenMatrix4f matrix = renderer.getCorrectionMatrix(entitypatch, hand, poses);
            ItemDisplayContext context = isMainHand
                    ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                    : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
            boolean leftHand = !isMainHand;

            postStack.pushPose();
            MathUtils.mulStack(postStack, matrix);
            postStack.translate(tx, ty, tz);
            postStack.mulPose(Axis.XP.rotationDegrees(rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
            postStack.scale(scale, scale, scale);
            RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                    (LivingEntity) entitypatch.getOriginal(), stack, context, leftHand, postStack, buffer, packedLight);
            postStack.popPose();
        } else {
            passThroughDraw(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
        }
    }

    // ── Off-hand dagger ladder-climb redirect ────────────────────────────────
    //
    // renderLayer's ordinal=1 renderItemInHand call (OFF_HAND) is itself
    // guarded by Epic Fight with `if (entitypatch.isOffhandItemValid())` —
    // it only ever executes when dual-wielding is actually allowed, which is
    // exactly the case the existing `!isOffhandItemValid()` "off-hand on
    // back" block in onRenderLayerTail does NOT cover. Without this redirect,
    // a valid off-hand dagger had no ladder-climbing handling at all (it fell
    // through to Epic Fight's unmodified native rendering), unlike the
    // main-hand dagger above. Mirrors that branch exactly, using
    // "dagger_offhand"/thighL instead of "dagger"/thighR.
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(
        method = "renderLayer",
        at = @At(
            value = "INVOKE",
            target = "Lyesman/epicfight/client/renderer/patched/item/RenderItemBase;" +
                     "renderItemInHand(Lnet/minecraft/world/item/ItemStack;" +
                     "Lyesman/epicfight/world/capabilities/entitypatch/LivingEntityPatch;" +
                     "Lnet/minecraft/world/InteractionHand;" +
                     "[Lyesman/epicfight/api/utils/math/OpenMatrix4f;" +
                     "Lnet/minecraft/client/renderer/MultiBufferSource;" +
                     "Lcom/mojang/blaze3d/vertex/PoseStack;IF)V",
            ordinal = 1
        ),
        remap = false
    )
    private void redirectOffHandRenderItemInHand(
            RenderItemBase renderer,
            ItemStack stack,
            LivingEntityPatch entitypatch,
            InteractionHand hand,
            OpenMatrix4f[] poses,
            MultiBufferSource buffer,
            PoseStack postStack,
            int packedLight,
            float partialTicks) {

        if (hiddenOnBack(entitypatch, hand)) buffer = DiscardingBufferSource.INSTANCE;

        // Same bypass as the main-hand redirect (see bypassClimbHandling).
        if (bypassClimbHandling(renderer, stack)) {
            renderBypassed(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
            return;
        }

        if (isOffhandMirrorTachi(stack)
                && weaponCategoryOf(stack) == CapabilityItem.WeaponCategories.TACHI
                && SheathAllowlist.isSheathAllowed(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature greatTachiArmature
                && isChestAlreadyOccupied(entitypatch, greatTachiArmature)) {
            // Dual-wielding great tachis while climbing: the second one is stowed in the opposite mode of the setting, like
            // the main-hand one stowed in the setting's mode (its sheath is drawn by renderOffhandDetachedSheath).
            renderOffhandTachiBody(entitypatch, stack, postStack, buffer, packedLight, poses, greatTachiArmature,
                    Minecraft.getInstance().getItemRenderer());
        } else if (weaponCategoryOf(stack)
                == CapabilityItem.WeaponCategories.DAGGER
                && entitypatch.getArmature() instanceof HumanoidArmature humanoidArmature
                && isChestAlreadyOccupied(entitypatch, humanoidArmature)
                && entitypatch.getOriginal() instanceof Player daggerPlayer) {
            renderDaggerAtWaist("dagger_offhand", stack, daggerPlayer, postStack, buffer, packedLight, poses, humanoidArmature.thighL);
        } else if (isBackOnlyItem(stack) && !isMoonless(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature backOnlyArmature
                && isChestAlreadyOccupied(entitypatch, backOnlyArmature)
                && entitypatch.getOriginal() instanceof Player backOnlyPlayer) {
            // Dual-wielding back-only items (Nova) while climbing: the off-hand one goes to its idle off-hand place.
            renderHeldBackOnlyItem(renderer, stack, entitypatch, backOnlyArmature, backOnlyPlayer, poses, postStack,
                    buffer, packedLight, true);
        } else if (weaponCategoryOf(stack)
                == CapabilityItem.WeaponCategories.SWORD
                && entitypatch.getArmature() instanceof HumanoidArmature swordHumanoidArmature
                && isChestAlreadyOccupied(entitypatch, swordHumanoidArmature)) {
            // Only reached while genuinely dual-wielding (this ordinal=1 call
            // is itself guarded by Epic Fight's own isOffhandItemValid()
            // check) — always the left position, no evacuation needed.
            boolean useWaist = swordAtWaist(stack);
            OpenMatrix4f baseMatrix = resolveSwordBaseMatrix(carryRenderer(stack, renderer), entitypatch, swordHumanoidArmature, poses, useWaist, true);
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                    Minecraft.getInstance().getItemRenderer();
            renderSwordBody(useWaist ? "sword_offhand" : "sword_offhand_back", stack, baseMatrix,
                    postStack, buffer, packedLight, itemRenderer);
        } else if (isWakizashi(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature offWakizashiArmature
                && isChestAlreadyOccupied(entitypatch, offWakizashiArmature)) {
            renderWakizashi(stack, true, postStack, buffer, packedLight, poses, offWakizashiArmature,
                    Minecraft.getInstance().getItemRenderer());
        } else if (isOffhandKatana(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature offKatanaArmature
                && isChestAlreadyOccupied(entitypatch, offKatanaArmature)
                && entitypatch.getOriginal() instanceof Player offKatanaPlayer) {
            renderOffhandKatana(entitypatch, offKatanaPlayer, stack, true, postStack, buffer, packedLight, poses,
                    offKatanaArmature, Minecraft.getInstance().getItemRenderer());
        } else if (weaponCategoryOf(stack) == CapabilityItem.WeaponCategories.GREATSWORD
                && isMirrorableGreatsword(stack)
                && entitypatch.getArmature() instanceof HumanoidArmature greatswordArmature
                && isChestAlreadyOccupied(entitypatch, greatswordArmature)
                && entitypatch.getOriginal() instanceof Player greatswordPlayer) {
            // Dual-wielding greatswords while climbing: the off-hand one mirrored, like the longsword above.
            renderOffhandGreatsword(entitypatch, greatswordPlayer, stack, postStack, buffer, packedLight, poses,
                    greatswordArmature, Minecraft.getInstance().getItemRenderer());
        } else if (weaponCategoryOf(stack)
                == CapabilityItem.WeaponCategories.LONGSWORD
                && entitypatch.getArmature() instanceof HumanoidArmature longswordHumanoidArmature
                && isChestAlreadyOccupied(entitypatch, longswordHumanoidArmature)) {
            // Exact duplicate of the SWORD branch above — unreachable in
            // current gameplay (canBePlacedOffhand(false)), kept for
            // consistency and in case that restriction changes later.
            boolean useWaist = longswordAtWaist(stack);
            OpenMatrix4f baseMatrix = resolveSwordBaseMatrix(carryRenderer(stack, renderer), entitypatch, longswordHumanoidArmature, poses, useWaist, true);
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer =
                    Minecraft.getInstance().getItemRenderer();
            renderSwordBody(useWaist ? "longsword_offhand" : "longsword_offhand_back", stack, baseMatrix,
                    postStack, buffer, packedLight, itemRenderer);
        } else {
            renderNativeItemInHand(renderer, stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
        }
    }

    // Thigh-bone (matches the dagger sheath — see renderDaggerSheathAtThigh)
    // idle/stowed dagger body render. registryKey/thighJoint pairing follows
    // the same main-hand ("dagger"/thighR) vs off-hand ("dagger_offhand"/
    // thighL) split as the sheath.
    private static void renderDaggerAtWaist(
            String registryKey, ItemStack stack, Player player,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, Joint thighJoint) {
        TuneableOffset off = TuneableOffset.REGISTRY.get(registryKey);
        float tx    = off != null ? off.tx    : 0.0f;
        float ty    = off != null ? off.ty    : 0.0f;
        float tz    = off != null ? off.tz    : 0.0f;
        float rotX  = off != null ? off.rotX  : 0.0f;
        float rotY  = off != null ? off.rotY  : 0.0f;
        float rotZ  = off != null ? off.rotZ  : 0.0f;
        // "dagger"/"dagger_offhand".scale shrinks Epic Fight's own daggers only (other keys, e.g. Ender Blaster's, keep theirs).
        boolean shrink = !registryKey.startsWith("dagger") || isEpicFightItem(stack);
        float scale = off != null && shrink ? off.scale : 1.0f;

        int thighId = thighJoint.getId();
        OpenMatrix4f thighMatrix = new OpenMatrix4f(poses[thighId]);
        thighMatrix.translate(tx, ty, tz);

        postStack.pushPose();
        MathUtils.mulStack(postStack, thighMatrix);
        postStack.mulPose(Axis.XP.rotationDegrees(rotX));
        postStack.mulPose(Axis.YP.rotationDegrees(rotY));
        postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
        postStack.scale(scale, scale, scale);
        RenderItemBaseAccessor.getItemInHandRenderer().renderItem(
                player, stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                false, postStack, buffer, packedLight);
        postStack.popPose();
    }

    /**
     * Renders the dagger's thigh sheaths (HumanoidArmature.thighR / thighL),
     * completely independently of whether the dagger itself is physically
     * held — mirroring renderDetachedSheath's "always shown" behavior for
     * Tachi. Main-hand dagger (hotbar slot 0) uses thighR / "dagger_sheath_right"
     * (independently tuned); off-hand dagger uses thighL, following
     * "dagger_sheath_right"'s confirmed offset from "dagger" and reapplying
     * it onto "dagger_offhand" — see renderDaggerSheathLeftFollowing.
     *
     * The thighR sheath is also shown for a held (not slot0) main-hand dagger
     * that ISN'T being evacuated to thighL (see below) — e.g. holding a
     * dagger from a non-zero slot while slot0 has some other, non-dagger
     * weapon. Without this, the held dagger's sheath would vanish entirely
     * whenever slot0 doesn't itself hold a dagger.
     *
     * The thighL sheath is also shown — always, not just while ladder-climbing
     * — for a held (not slot0) main-hand dagger that competes with a slot0
     * dagger (see redirectMainHandRenderItemInHand, whose thighR/thighL body
     * switch IS climbing-only, since only then does the held body attempt to
     * render at the thigh at all). The sheath itself must stay
     * held-state-independent like every other dagger sheath here, so gating
     * it on climbing would make it pop in/out of existence for no visible
     * reason. Not shown when the off-hand IS a dagger (genuine dual-wield
     * already covers thighL; evacuation must not double up with it).
     */
    private static void renderDaggerSheaths(
            Player player, PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        ItemStack idleDagger = findIdleStack(player, CapabilityItem.WeaponCategories.DAGGER);
        boolean slot0IsDagger = !idleDagger.isEmpty()
                && !sheathSpotTakenByUnsheathed(player, CapabilityItem.WeaponCategories.DAGGER, idleDagger);

        // Held / off-hand daggers only get a sheath when sheath-allowlisted.
        boolean offhandIsDagger = SheathAllowlist.isSheathAllowed(player.getOffhandItem())
                && weaponCategoryOf(player.getOffhandItem())
                == CapabilityItem.WeaponCategories.DAGGER;
        boolean mainHandIsDagger = SheathAllowlist.isSheathAllowed(player.getMainHandItem())
                && weaponCategoryOf(player.getMainHandItem())
                == CapabilityItem.WeaponCategories.DAGGER;
        boolean evacuatingHeldDagger = !offhandIsDagger
                && mainHandIsDagger
                && hasCompetingIdleWeapon(player, CapabilityItem.WeaponCategories.DAGGER);

        if (slot0IsDagger || (mainHandIsDagger && !evacuatingHeldDagger)) {
            renderDaggerSheathAtThigh("dagger_sheath_right", humanoidArmature.thighR,
                    poses, postStack, buffer, packedLight, itemRenderer);
        }

        // A second idle dagger (dual-wieldable category) also uses the left slot.
        boolean secondIdleDagger = !findSecondIdleStack(player, CapabilityItem.WeaponCategories.DAGGER).isEmpty();

        if (offhandIsDagger || evacuatingHeldDagger || secondIdleDagger) {
            renderDaggerSheathLeftFollowing(humanoidArmature.thighL,
                    poses, postStack, buffer, packedLight, itemRenderer);
        }
    }

    // Builds an Identity-based local matrix (translate then X/Y/Z rotate, same
    // order as the postStack sequence elsewhere in this class) directly from a
    // TuneableOffset entry, with no bone-pose dependency.
    private static OpenMatrix4f buildOffsetMatrix(String key) {
        TuneableOffset off = TuneableOffset.REGISTRY.get(key);
        float tx   = off != null ? off.tx   : 0.0f;
        float ty   = off != null ? off.ty   : 0.0f;
        float tz   = off != null ? off.tz   : 0.0f;
        float rotX = off != null ? off.rotX : 0.0f;
        float rotY = off != null ? off.rotY : 0.0f;
        float rotZ = off != null ? off.rotZ : 0.0f;

        OpenMatrix4f matrix = new OpenMatrix4f();
        matrix.translate(tx, ty, tz);
        matrix.rotateDeg(rotX, Vec3f.X_AXIS);
        matrix.rotateDeg(rotY, Vec3f.Y_AXIS);
        matrix.rotateDeg(rotZ, Vec3f.Z_AXIS);
        return matrix;
    }

    // inverse(dagger) × dagger_sheath_right, derived once directly from the
    // two TuneableOffset entries (no bone pose involved — the relationship is
    // fixed regardless of where the thigh bone actually is). Reapplied as-is
    // (no X mirroring) onto the off-hand body position in
    // renderDaggerSheathLeftFollowing: thighR/thighL share the same local
    // axis orientation, only their own base offset ("dagger" vs
    // "dagger_offhand") differs in sign to mirror sides.
    private static OpenMatrix4f daggerSheathRelativeOffset;

    private static void ensureDaggerSheathOffsetCached() {
        if (daggerSheathRelativeOffset == null) {
            OpenMatrix4f relative = buildOffsetMatrix("dagger");
            relative.invert();
            relative.mulBack(buildOffsetMatrix("dagger_sheath_right"));
            daggerSheathRelativeOffset = relative;
        }
    }

    // Off-hand dagger sheath, positioned by following the right-thigh
    // sheath's confirmed offset from its own body, reapplied on top of the
    // off-hand body's own ("dagger_offhand") position — mirrors how
    // WAIST-mode tachi's sheath follows the blade via a cached relative
    // offset. No separate "dagger_sheath_left" TuneableOffset needed.
    private static void renderDaggerSheathLeftFollowing(
            Joint thighJoint, OpenMatrix4f[] poses,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        ensureDaggerSheathOffsetCached();

        OpenMatrix4f localMatrix = buildOffsetMatrix("dagger_offhand");
        localMatrix.mulBack(daggerSheathRelativeOffset);

        int thighId = thighJoint.getId();
        OpenMatrix4f thighMatrix = new OpenMatrix4f(poses[thighId]);
        thighMatrix.mulBack(localMatrix);

        postStack.pushPose();
        MathUtils.mulStack(postStack, thighMatrix);

        ItemStack sheathStack = new ItemStack(Epic_fight_sheathing_master.DAGGER_SHEATH.get());
        itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    private static void renderDaggerSheathAtThigh(
            String offsetKey, Joint thighJoint, OpenMatrix4f[] poses,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        TuneableOffset off = TuneableOffset.REGISTRY.get(offsetKey);
        float tx   = off != null ? off.tx   : 0.0f;
        float ty   = off != null ? off.ty   : 0.0f;
        float tz   = off != null ? off.tz   : 0.0f;
        float rotX = off != null ? off.rotX : 0.0f;
        float rotY = off != null ? off.rotY : 0.0f;
        float rotZ = off != null ? off.rotZ : 0.0f;

        int thighId = thighJoint.getId();
        OpenMatrix4f thighMatrix = new OpenMatrix4f(poses[thighId]);
        thighMatrix.translate(tx, ty, tz);

        postStack.pushPose();
        MathUtils.mulStack(postStack, thighMatrix);
        postStack.mulPose(Axis.XP.rotationDegrees(rotX));
        postStack.mulPose(Axis.YP.rotationDegrees(rotY));
        postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));

        ItemStack sheathStack = new ItemStack(Epic_fight_sheathing_master.DAGGER_SHEATH.get());
        itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    // ── Vanilla sword (SWORD category) ────────────────────────────────────────
    //
    // Unlike dagger (two distinct thigh bones) or tachi/katana (mode-switch
    // between WAIST/BACK), sword shares ONE bone per mode (Torso for WAIST,
    // Chest for BACK) between both left/right positions — the split is purely
    // a tx sign difference between "sword"/"sword_offhand" (and their "_back"
    // counterparts). Genuine dual-wield (offhand also SWORD) uses the left
    // position permanently; a single held sword competing with a slot0 sword
    // during ladder-climbing evacuates to the left position instead (mirrors
    // dagger's thighL evacuation, but via tx sign instead of a distinct bone).

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static OpenMatrix4f resolveChestCorrectionViaMainHand(
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            HumanoidArmature humanoidArmature, OpenMatrix4f[] poses) {
        Joint saved = entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND);
        entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, humanoidArmature.chest);
        OpenMatrix4f matrix = new OpenMatrix4f(renderer.getCorrectionMatrix(
                entitypatch, InteractionHand.MAIN_HAND, poses));
        entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, saved);
        return matrix;
    }

    // Epic Fight's own GLOBAL_OFFHAND_ITEM_TRANSFORMS."Chest" entry is a
    // distinct, already-mirrored matrix from GLOBAL_MAINHAND_ITEM_TRANSFORMS.
    // "Chest" (confirmed via decompilation: translation.x and several
    // rotation components are sign-flipped) — Epic Fight already solves the
    // BACK-mode left/right split natively. Used for the LEFT (offhand) side's
    // BACK-mode base matrix instead of reusing the main-hand one with a
    // manual tx flip, which would double up on (and, with a nonzero manual
    // rotation, fight against) the native mirroring.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static OpenMatrix4f resolveChestCorrectionViaOffHand(
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            HumanoidArmature humanoidArmature, OpenMatrix4f[] poses) {
        Joint saved = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
        entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
        OpenMatrix4f matrix = new OpenMatrix4f(renderer.getCorrectionMatrix(
                entitypatch, InteractionHand.OFF_HAND, poses));
        entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, saved);
        return matrix;
    }

    // WAIST mode: Torso bone pose directly (no native left/right split exists
    // at this shared bone, so the caller's tx-sign TuneableOffset does that
    // job — see the "sword"/"sword_offhand" registry comment). BACK mode:
    // Epic Fight's own native mainhand/offhand Chest correction, selected by
    // isLeftSide (all vanilla sword tiers share the same item_skin-less
    // global Chest correction — see mainhandCorrectionTransforms fallback —
    // so any sword-category renderer yields the same result regardless of
    // which specific stack it came from).
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static OpenMatrix4f resolveSwordBaseMatrix(
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            HumanoidArmature humanoidArmature, OpenMatrix4f[] poses,
            boolean useWaist, boolean isLeftSide) {
        if (useWaist) {
            return new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
        }
        return isLeftSide
                ? resolveChestCorrectionViaOffHand(renderer, entitypatch, humanoidArmature, poses)
                : resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses);
    }

    private static void renderSwordBody(
            String offsetKey, ItemStack stack, OpenMatrix4f baseMatrix,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        renderSwordBody(offsetKey, stack, baseMatrix, postStack, buffer, packedLight, itemRenderer, null, null);
    }

    // collisionTag != null: also run the block-collision/sound check for this
    // body (SheathHitboxProfile tag) at its final render transform.
    private static void renderSwordBody(
            String offsetKey, ItemStack stack, OpenMatrix4f baseMatrix,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer,
            Entity collisionEntity, String collisionTag) {
        renderSwordBody(offsetKey, stack, stack, baseMatrix, postStack, buffer, packedLight, itemRenderer,
                collisionEntity, collisionTag);
    }

    // The wakizashi in the RIGHT hand (its sheath; blade too while stowed): at the right hip, the two-sword placement
    // mirrored. Idle or in the left hand it is at the left hip, over the uchigatana (renderWakizashi as it is).
    private static void renderRightHandWakizashi(
            ItemStack stack, boolean blade, PoseStack postStack, MultiBufferSource buffer, int packedLight, OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature, net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        drawMirrored(new OpenMatrix4f(poses[humanoidArmature.torso.getId()]), 41, postStack, buffer,
                mirrored -> renderWakizashi(stack, blade, postStack, mirrored, packedLight, poses, humanoidArmature,
                        itemRenderer));
    }

    // A 刀 of Fantasy Weapons (the Hand of Malenia included; the 脇差 has its own rule).
    private static boolean isFantasyKatana(ItemStack stack) {
        return FantasyWeapons.contains(stack) && isKatanaCategory(stack) && !isWakizashi(stack);
    }

    private static boolean isKatanaCategory(ItemStack stack) {
        WeaponCategory category = weaponCategoryOf(stack);
        return category == CapabilityItem.WeaponCategories.TACHI || category == CapabilityItem.WeaponCategories.UCHIGATANA;
    }

    // Some other 刀 (not the 脇差) that is carried at the waist.
    private static boolean isWaistKatana(ItemStack stack) {
        if (stack.isEmpty() || !SheathAllowlist.isAllowed(stack) || !isKatanaCategory(stack) || isWakizashi(stack)
                || isBackOnlyItem(stack)) return false;
        if (FantasyWeapons.contains(stack)) return FantasyWeapons.atWaist(stack);
        if (stack.getItem() instanceof UchigatanaItem) return Config.sheatheUchigatanaAtWaist;
        if (isSatsujin(stack)) return Config.womSatsujinAtWaist;
        return useWaistConfig(stack, (CapabilityItem.WeaponCategories) weaponCategoryOf(stack));
    }

    /**
     * Whether this Fantasy Weapons 刀 (idle, or held in the main hand) is the second sword at the belt, and so is shown
     * mirrored on the right side. Held: when another 刀 is carried at the waist. Idle: when another mod's 刀 is (also one
     * that is Epic Fight's own, held: its sheath is at the left hip), or a Fantasy Weapons one in an earlier slot.
     */
    private static boolean isMirroredFantasyKatana(Player player, ItemStack stack) {
        if (!isFantasyKatana(stack)) return false;
        ItemStack main = player.getMainHandItem();
        boolean held = stack == main;
        if (!held && main.getItem() instanceof UchigatanaItem && isWaistKatana(main)) return true;
        int selected = player.getInventory().selected;
        boolean earlier = true;
        for (int slot : Config.getIdleSlots()) {
            ItemStack other = player.getInventory().getItem(slot);
            if (other == stack) {
                earlier = false;
                continue;
            }
            if (slot == selected || !isWaistKatana(other)) continue;
            if (held || earlier || !FantasyWeapons.contains(other)) return true;
        }
        return false;
    }

    // A 刀 in the left hand that this mod places itself (the 脇差, Resurrection's great tachi and the back-only ones have
    // their own ways).
    private static boolean isOffhandKatana(ItemStack stack) {
        return !stack.isEmpty() && SheathAllowlist.isAllowed(stack) && isKatanaCategory(stack) && !isWakizashi(stack)
                && !isBackOnlyItem(stack) && !isMoonless(stack) && !isOffhandMirrorTachi(stack);
    }

    /**
     * The 刀 in the left hand. Fantasy Weapons': its place mirrored to the right side. Any other: at the place the setting
     * does not say (waist setting: on the back; back setting: at the waist), blade and sheath where the main-hand one
     * would be there. blade false: the blade is in the hand, only the empty sheath.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderOffhandKatana(
            LivingEntityPatch entitypatch, Player player, ItemStack stack, boolean blade, PoseStack postStack,
            MultiBufferSource buffer, int packedLight, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        if (!(weaponCategoryOf(stack) instanceof CapabilityItem.WeaponCategories category)) return;
        RenderItemBase renderer = rendererFor(stack);
        DetachedSheathSpec spec = DETACHED_SHEATH_SPECS.get(category);
        int chestId = humanoidArmature.chest.getId();
        boolean fantasy = FantasyWeapons.contains(stack);
        java.util.function.Consumer<MultiBufferSource> draw = target -> {
            boolean waist = useWaistConfig(stack, category); // (Fantasy Weapons: their own, fixed place)
            if (spec != null && renderer != null && SheathAllowlist.isSheathAllowed(stack)) {
                renderDetachedSheathAtMode(stack, category, spec, renderer, entitypatch, postStack, target, packedLight,
                        poses, humanoidArmature, itemRenderer, waist);
            }
            if (blade) {
                renderIdleWeaponBody(entitypatch, player, stack, category, false, postStack, target, packedLight, poses,
                        humanoidArmature, chestId, poses[chestId], itemRenderer);
            } else if (stack.getItem() instanceof UchigatanaItem && renderer != null && waist) {
                // Epic Fight's uchigatana: its sheath where renderIdleWeaponBody draws it, at the waist...
                ensureKatanaSheathOffsetCached(renderer, entitypatch, humanoidArmature, poses);
                if (katanaSheathRelativeOffset == null) return;
                TuneableOffset off = TuneableOffset.REGISTRY.get("uchigatana");
                OpenMatrix4f torso = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
                if (off != null) torso.translate(off.tx, off.ty, off.tz);
                postStack.pushPose();
                MathUtils.mulStack(postStack, torso);
                if (off != null) {
                    postStack.mulPose(Axis.XP.rotationDegrees(off.rotX));
                    postStack.mulPose(Axis.YP.rotationDegrees(off.rotY));
                    postStack.mulPose(Axis.ZP.rotationDegrees(off.rotZ));
                }
                MathUtils.mulStack(postStack, katanaSheathRelativeOffset);
                itemRenderer.renderStatic(new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get()),
                        ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, packedLight, OverlayTexture.NO_OVERLAY, postStack,
                        target, null, 0);
                postStack.popPose();
            } else if (stack.getItem() instanceof UchigatanaItem && renderer != null) {
                // ...or on the back.
                Joint saved = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
                entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
                OpenMatrix4f matrix = new OpenMatrix4f(
                        renderer.getCorrectionMatrix(entitypatch, InteractionHand.OFF_HAND, poses));
                entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, saved);
                postStack.pushPose();
                MathUtils.mulStack(postStack, matrix);
                itemRenderer.renderStatic(new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get()),
                        ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, packedLight, OverlayTexture.NO_OVERLAY, postStack,
                        target, null, 0);
                postStack.popPose();
            }
        };
        if (fantasy) {
            drawMirrored(new OpenMatrix4f(poses[FantasyWeapons.atWaist(stack) ? humanoidArmature.torso.getId() : chestId]),
                    40, postStack, buffer, draw);
            return;
        }
        int slot = SheathCollisionSystem.instanceSlot;
        SheathCollisionSystem.instanceSlot = 40; // the off-hand one: its own collision state
        katanaSettingTurned = true;
        try {
            draw.accept(buffer);
        } finally {
            katanaSettingTurned = false;
            SheathCollisionSystem.instanceSlot = slot;
        }
    }

    // Runs "draw" mirrored left to right in the joint's frame (joint * S * joint^-1), with a buffer that keeps the faces
    // the right way round. collisionSlot: its own collision state for what is drawn there.
    private static void drawMirrored(OpenMatrix4f joint, int collisionSlot, PoseStack postStack, MultiBufferSource buffer,
            java.util.function.Consumer<MultiBufferSource> draw) {
        org.joml.Matrix4f jointPose = OpenMatrix4f.exportToMojangMatrix(joint);
        org.joml.Matrix4f mirror = new org.joml.Matrix4f(jointPose).scale(-1.0f, 1.0f, 1.0f)
                .mul(new org.joml.Matrix4f(jointPose).invert());
        int slot = SheathCollisionSystem.instanceSlot;
        SheathCollisionSystem.instanceSlot = collisionSlot;
        postStack.pushPose();
        try {
            postStack.mulPoseMatrix(mirror);
            postStack.last().normal().mul(new org.joml.Matrix3f(mirror));
            draw.accept(new com.yoshio.epic_fight_sheathing_master.MirroredBufferSource(buffer));
        } finally {
            postStack.popPose();
            SheathCollisionSystem.instanceSlot = slot;
        }
    }

    // Greatsword-category weapons that have a place of their own (Nova, Moonless) are left to their own drawing.
    private static boolean isMirrorableGreatsword(ItemStack stack) {
        return !isBackOnlyItem(stack) && !isMoonless(stack);
    }

    /**
     * A greatsword in the off hand (or a second one on the hotbar that can be dual-wielded): the main-hand display
     * mirrored left to right, as the longsword has its off-hand position. "greatsword" / "greatsword_waist" and the item's
     * own keys apply to it mirrored; "<item>_back_off" / "_waist_off", when registered, on top.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderOffhandGreatsword(
            LivingEntityPatch entitypatch, Player player, ItemStack stack, PoseStack postStack, MultiBufferSource buffer,
            int packedLight, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        boolean waist = Config.sheatheGreatswordAtWaist;
        OpenMatrix4f joint = new OpenMatrix4f(poses[waist ? humanoidArmature.torso.getId() : humanoidArmature.chest.getId()]);
        OpenMatrix4f back = null;
        if (!waist) {
            RenderItemBase renderer = rendererFor(stack);
            if (renderer == null || ((RenderItemBaseAccessor) renderer).getAlwaysInHand()) return;
            back = withCommonBoneNudge(resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses),
                    joint, stack);
        }

        // The main-hand placement, built as the idle display builds it.
        PoseStack main = new PoseStack();
        if (waist) {
            TuneableOffset off = TuneableOffset.REGISTRY.get("greatsword_waist");
            OpenMatrix4f matrix = new OpenMatrix4f(joint);
            if (off != null) matrix.translate(off.tx, off.ty, off.tz);
            MathUtils.mulStack(main, matrix);
            if (off != null) {
                main.mulPose(Axis.XP.rotationDegrees(off.rotX));
                main.mulPose(Axis.YP.rotationDegrees(off.rotY));
                main.mulPose(Axis.ZP.rotationDegrees(off.rotZ));
            }
            applyItemModeNudge(main, stack, "greatsword_waist");
            if (isResurrectionGreatsword(stack)) applyResurrectionGreatswordModelFix(main);
            FantasyWeapons.alignModel(main, stack);
        } else {
            MathUtils.mulStack(main, back);
            applyOffset(main, TuneableOffset.REGISTRY.get("greatsword"), false);
            applyItemBackNudge(main, stack);
            if (isResurrectionGreatsword(stack)) applyResurrectionGreatswordModelFix(main);
            applyBodyModelNudge(main, stack);
        }

        // Mirrored in the joint's frame (joint * S * joint^-1). The second S, in the item's own frame, keeps the model
        // the right way round (no inside-out faces); a flat weapon looks the same either way through its thickness.
        org.joml.Matrix4f jointPose = OpenMatrix4f.exportToMojangMatrix(joint);
        org.joml.Matrix4f mirrored = new org.joml.Matrix4f(jointPose).scale(-1.0f, 1.0f, 1.0f)
                .mul(new org.joml.Matrix4f(jointPose).invert()).mul(main.last().pose()).scale(-1.0f, 1.0f, 1.0f);

        postStack.pushPose();
        postStack.mulPoseMatrix(mirrored);
        postStack.last().normal().mul(new org.joml.Matrix3f(mirrored));
        String key = itemNudgeKey(stack);
        if (key != null) {
            applyOffset(postStack, TuneableOffset.REGISTRY.get(key + (waist ? "_waist_off" : "_back_off")), false);
        }
        String tag = itemHitboxTag(stack, "greatsword");
        SheathCollisionSystem.checkAndPlaySound(player,
                SheathHitboxProfile.REGISTRY.containsKey(tag + "_off") ? tag + "_off" : tag, postStack);
        itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    // drawStack != stack: the item's own sheath, drawn exactly where the blade (stack) is drawn (same position,
    // same per-item nudge), see renderLongswordSheaths.
    private static void renderSwordBody(
            String offsetKey, ItemStack stack, ItemStack drawStack, OpenMatrix4f baseMatrix,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer,
            Entity collisionEntity, String collisionTag) {
        TuneableOffset off = TuneableOffset.REGISTRY.get(offsetKey);
        float tx   = off != null ? off.tx   : 0.0f;
        float ty   = off != null ? off.ty   : 0.0f;
        float tz   = off != null ? off.tz   : 0.0f;
        float rotX = off != null ? off.rotX : 0.0f;
        float rotY = off != null ? off.rotY : 0.0f;
        float rotZ = off != null ? off.rotZ : 0.0f;

        OpenMatrix4f matrix = new OpenMatrix4f(baseMatrix);
        matrix.translate(tx, ty, tz);

        postStack.pushPose();
        MathUtils.mulStack(postStack, matrix);
        postStack.mulPose(Axis.XP.rotationDegrees(rotX));
        postStack.mulPose(Axis.YP.rotationDegrees(rotY));
        postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
        applyItemModeNudge(postStack, stack, offsetKey);
        if (collisionTag != null) {
            SheathCollisionSystem.checkAndPlaySound(collisionEntity, collisionTag, postStack);
        }
        if (drawStack == stack && isResurrectionGreatsword(stack)) applyResurrectionGreatswordModelFix(postStack);
        FantasyWeapons.alignModel(postStack, stack); // long ones on the back: up, their own sheath with them
        itemRenderer.renderStatic(drawStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    /**
     * Per-item nudge for the sword / longsword / greatsword-waist bodies (renderSwordBody), on top of the category's
     * own offset: "<namespace>.<item id>_back" in BACK mode (the category key ends in "_back"), "_waist" otherwise;
     * the off-hand copies (category key contains "offhand") first try the same key + "_off".
     */
    private static void applyItemModeNudge(PoseStack postStack, ItemStack stack, String categoryKey) {
        String itemKey = itemNudgeKey(stack);
        if (itemKey == null) return;
        String base = itemKey + (categoryKey.endsWith("_back") ? "_back" : "_waist");
        TuneableOffset off = null;
        if (categoryKey.contains("offhand")) off = TuneableOffset.REGISTRY.get(base + "_off");
        if (off == null) off = TuneableOffset.REGISTRY.get(base);
        applyOffset(postStack, off, false);
    }

    // inverse(sword_offhand) × sword_sheath — the sheath's fixed local offset
    // from the offhand blade, tuned once in WAIST mode. This is reused as-is
    // for BOTH modes and both sides: the physical sheath-to-blade
    // relationship doesn't change depending on which body-fixed bone the
    // blade happens to be mounted on (Torso for WAIST, Chest for BACK) — see
    // resolveSwordBaseMatrix — so BACK mode does not need (and no longer
    // has) its own separate "sword_sheath_back" tuning; it just reapplies
    // this same delta onto "sword_offhand_back"/"sword_back". Recomputed
    // every call rather than cached: this is cheap TuneableOffset-only math
    // with no bone pose dependency, so there's no reason to pay a staleness
    // cost (a static cache would go stale the moment /efsm tune changes
    // "sword_offhand"/"sword_sheath" afterward) for the saved computation.
    private static OpenMatrix4f computeSwordSheathRelativeOffset() {
        OpenMatrix4f relative = buildOffsetMatrix("sword_offhand");
        relative.invert();
        relative.mulBack(buildOffsetMatrix("sword_sheath"));
        return relative;
    }

    // bodyOffsetKey selects which body position the sheath follows:
    // "sword_offhand"/"sword_offhand_back" for the left sheath, "sword"/
    // "sword_back" for the right sheath (see computeSwordSheathRelativeOffset
    // for why the same relative delta applies to all four).
    private static void renderSwordSheathFollowing(
            Entity entity, OpenMatrix4f baseMatrix, String bodyOffsetKey,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        OpenMatrix4f local = buildOffsetMatrix(bodyOffsetKey);
        local.mulBack(computeSwordSheathRelativeOffset());

        OpenMatrix4f matrix = new OpenMatrix4f(baseMatrix);
        matrix.mulBack(local);

        postStack.pushPose();
        MathUtils.mulStack(postStack, matrix);
        SheathCollisionSystem.checkAndPlaySound(entity, "sword", postStack);
        ItemStack sheathStack = new ItemStack(Epic_fight_sheathing_master.SWORD_SHEATH.get());
        itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    /**
     * Renders the sword's waist/back sheath(es), completely independently of
     * whether a sword is physically held — mirroring renderDaggerSheaths.
     * Right-side sheath shown for slot0-is-sword or a held (non-slot0)
     * main-hand sword that isn't being evacuated; left-side sheath shown for
     * a genuine off-hand sword (dual-wield) or an evacuating held sword.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderSwordSheaths(
            Player player, LivingEntityPatch entitypatch, HumanoidArmature humanoidArmature,
            OpenMatrix4f[] poses, PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        ItemStack slot0 = findIdleStack(player, CapabilityItem.WeaponCategories.SWORD);
        boolean slot0IsSword = !slot0.isEmpty()
                && !sheathSpotTakenByUnsheathed(player, CapabilityItem.WeaponCategories.SWORD, slot0);
        // Held / off-hand swords only get a sheath when sheath-allowlisted.
        boolean offhandIsSword = SheathAllowlist.isSheathAllowed(player.getOffhandItem())
                && weaponCategoryOf(player.getOffhandItem())
                == CapabilityItem.WeaponCategories.SWORD;
        boolean mainHandIsSword = SheathAllowlist.isSheathAllowed(player.getMainHandItem())
                && weaponCategoryOf(player.getMainHandItem())
                == CapabilityItem.WeaponCategories.SWORD;
        boolean evacuatingHeldSword = !offhandIsSword
                && mainHandIsSword
                && hasCompetingIdleWeapon(player, CapabilityItem.WeaponCategories.SWORD);

        // A second idle sword (dual-wieldable category) also uses the left side.
        ItemStack secondIdleSword = findSecondIdleStack(player, CapabilityItem.WeaponCategories.SWORD);

        boolean showRight = slot0IsSword || (mainHandIsSword && !evacuatingHeldSword);
        boolean showLeft = offhandIsSword || evacuatingHeldSword || !secondIdleSword.isEmpty();
        if (!showRight && !showLeft) return;

        // (waist / back is per weapon: see swordAtWaist, decided per side below)

        // BACK mode needs a different base matrix per side (Epic Fight's own
        // native mainhand/offhand Chest correction already differ — see
        // resolveSwordBaseMatrix) — WAIST mode shares the same Torso pose for
        // both, so resolving a renderer per side there would be needless work.
        if (showRight) {
            ItemStack rightSword = slot0IsSword ? slot0 : player.getMainHandItem();
            boolean useWaist = swordAtWaist(rightSword);
            OpenMatrix4f rightBase;
            if (useWaist) {
                rightBase = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            } else {
                RenderItemBase renderer = rendererFor(rightSword);
                rightBase = renderer != null
                        ? resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses)
                        : null;
            }
            if (rightBase != null) {
                renderSwordSheathOf(player, rightSword, rightBase, useWaist ? "sword" : "sword_back", useWaist,
                        postStack, buffer, packedLight, itemRenderer);
            }
        }
        if (showLeft) {
            ItemStack leftSword = offhandIsSword ? player.getOffhandItem()
                    : !secondIdleSword.isEmpty() ? secondIdleSword : player.getMainHandItem();
            boolean useWaist = swordAtWaist(leftSword);
            OpenMatrix4f leftBase;
            if (useWaist) {
                leftBase = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            } else {
                RenderItemBase renderer = rendererFor(leftSword);
                leftBase = renderer != null
                        ? resolveChestCorrectionViaOffHand(renderer, entitypatch, humanoidArmature, poses)
                        : null;
            }
            if (leftBase != null) {
                renderSwordSheathOf(player, leftSword, leftBase, useWaist ? "sword_offhand" : "sword_offhand_back", useWaist,
                        postStack, buffer, packedLight, itemRenderer);
            }
        }
    }

    // The sheath of one sword at the position of its body (bodyOffsetKey): as renderLongswordSheathOf, the item's own
    // sheath drawn exactly where the blade is drawn when it has one, else the generic sword sheath following the body.
    private static void renderSwordSheathOf(
            Player player, ItemStack sword, OpenMatrix4f baseMatrix, String bodyOffsetKey, boolean useWaist,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        Item own = ownSheathItem(sword, useWaist);
        if (own == null) {
            renderSwordSheathFollowing(player, baseMatrix, bodyOffsetKey, postStack, buffer, packedLight, itemRenderer);
            return;
        }
        renderSwordBody(bodyOffsetKey, sword, new ItemStack(own), baseMatrix, postStack, buffer, packedLight,
                itemRenderer, player, null);
    }

    // inverse(longsword_offhand) × longsword_sheath — exact same technique as
    // computeSwordSheathRelativeOffset, see that method's comment.
    private static OpenMatrix4f computeLongswordSheathRelativeOffset() {
        OpenMatrix4f relative = buildOffsetMatrix("longsword_offhand");
        relative.invert();
        relative.mulBack(buildOffsetMatrix("longsword_sheath"));
        return relative;
    }

    // Exact same technique as renderSwordSheathFollowing, see that method's
    // comment.
    private static void renderLongswordSheathFollowing(
            Entity entity, ItemStack longsword, OpenMatrix4f baseMatrix, String bodyOffsetKey,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        OpenMatrix4f local = buildOffsetMatrix(bodyOffsetKey);
        local.mulBack(computeLongswordSheathRelativeOffset());

        OpenMatrix4f matrix = new OpenMatrix4f(baseMatrix);
        matrix.mulBack(local);

        postStack.pushPose();
        MathUtils.mulStack(postStack, matrix);
        SheathCollisionSystem.checkAndPlaySound(entity, "longsword", postStack);
        // EpicFight-Resurrection's longswords (cdmoveset:s_<tier>_longsword) have a sheath of their own, at the same place.
        ResourceLocation longswordId = ForgeRegistries.ITEMS.getKey(longsword.getItem());
        boolean resurrectionLongsword = longswordId != null && "cdmoveset".equals(longswordId.getNamespace())
                && longswordId.getPath().startsWith("s_") && longswordId.getPath().endsWith("_longsword");
        ItemStack sheathStack = new ItemStack(resurrectionLongsword
                ? Epic_fight_sheathing_master.S_LONGSWORD_SHEATH.get() : Epic_fight_sheathing_master.LONGSWORD_SHEATH.get());
        itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    /**
     * Renders the longsword's waist/back sheath(es) — exact duplicate of
     * renderSwordSheaths for CapabilityItem.WeaponCategories.LONGSWORD. The
     * "genuine off-hand dual-wield" side is currently unreachable in
     * gameplay (LONGSWORD has canBePlacedOffhand(false) in Epic Fight's own
     * preset), but the check is kept for consistency and in case that
     * restriction changes later.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderLongswordSheaths(
            Player player, LivingEntityPatch entitypatch, HumanoidArmature humanoidArmature,
            OpenMatrix4f[] poses, PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        ItemStack slot0 = findIdleStack(player, CapabilityItem.WeaponCategories.LONGSWORD);
        boolean slot0IsLongsword = !slot0.isEmpty()
                && !sheathSpotTakenByUnsheathed(player, CapabilityItem.WeaponCategories.LONGSWORD, slot0);
        // Held / off-hand longswords only get a sheath when sheath-allowlisted.
        boolean offhandIsLongsword = SheathAllowlist.isSheathAllowed(player.getOffhandItem())
                && weaponCategoryOf(player.getOffhandItem())
                == CapabilityItem.WeaponCategories.LONGSWORD;
        boolean mainHandIsLongsword = SheathAllowlist.isSheathAllowed(player.getMainHandItem())
                && weaponCategoryOf(player.getMainHandItem())
                == CapabilityItem.WeaponCategories.LONGSWORD;
        boolean evacuatingHeldLongsword = !offhandIsLongsword
                && mainHandIsLongsword
                && hasCompetingIdleWeapon(player, CapabilityItem.WeaponCategories.LONGSWORD);

        // Currently always EMPTY (Epic Fight's longsword preset has
        // canBePlacedOffhand(false)); kept so this mirrors the sword branch
        // if that restriction ever changes.
        ItemStack secondIdleLongsword = findSecondIdleStack(player, CapabilityItem.WeaponCategories.LONGSWORD);

        boolean showRight = slot0IsLongsword || (mainHandIsLongsword && !evacuatingHeldLongsword);
        boolean showLeft = offhandIsLongsword || evacuatingHeldLongsword || !secondIdleLongsword.isEmpty();
        if (!showRight && !showLeft) return;

        // (waist / back is per weapon: see longswordAtWaist, decided per side below)

        if (showRight) {
            ItemStack rightLongsword = slot0IsLongsword ? slot0 : player.getMainHandItem();
            boolean useWaist = longswordAtWaist(rightLongsword);
            OpenMatrix4f rightBase;
            if (useWaist) {
                rightBase = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            } else {
                RenderItemBase renderer = rendererFor(rightLongsword);
                rightBase = renderer != null
                        ? resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses)
                        : null;
            }
            if (rightBase != null) {
                renderLongswordSheathOf(player, rightLongsword, rightBase, useWaist ? "longsword" : "longsword_back",
                        useWaist, postStack, buffer, packedLight, itemRenderer);
            }
        }
        if (showLeft) {
            ItemStack leftLongsword = offhandIsLongsword ? player.getOffhandItem()
                    : !secondIdleLongsword.isEmpty() ? secondIdleLongsword : player.getMainHandItem();
            boolean useWaist = longswordAtWaist(leftLongsword);
            OpenMatrix4f leftBase;
            if (useWaist) {
                leftBase = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            } else {
                RenderItemBase renderer = rendererFor(leftLongsword);
                leftBase = renderer != null
                        ? resolveChestCorrectionViaOffHand(renderer, entitypatch, humanoidArmature, poses)
                        : null;
            }
            if (leftBase != null) {
                renderLongswordSheathOf(player, leftLongsword, leftBase,
                        useWaist ? "longsword_offhand" : "longsword_offhand_back",
                        useWaist, postStack, buffer, packedLight, itemRenderer);
            }
        }
    }

    // The sheath of one longsword at the position of its body (bodyOffsetKey): the item's own 3D sheath when it has one
    // (ownSheathItem: drawn exactly where the blade is drawn, same per-item nudge, its own collision tag
    // "<namespace>.<item id>_sheath"), else the generic longsword sheath following the body.
    private static void renderLongswordSheathOf(
            Player player, ItemStack longsword, OpenMatrix4f baseMatrix, String bodyOffsetKey, boolean useWaist,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        Item own = ownSheathItem(longsword, useWaist);
        if (own == null) {
            renderLongswordSheathFollowing(player, longsword, baseMatrix, bodyOffsetKey, postStack, buffer, packedLight, itemRenderer);
            return;
        }
        String tag = null;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(longsword.getItem());
        if (id != null && SheathHitboxProfile.REGISTRY.containsKey(id.getNamespace() + "." + id.getPath() + "_sheath")) {
            tag = id.getNamespace() + "." + id.getPath() + "_sheath";
        }
        renderSwordBody(bodyOffsetKey, longsword, new ItemStack(own), baseMatrix, postStack, buffer, packedLight,
                itemRenderer, player, tag);
    }

    /**
     * Renders the sheath for any category registered in DETACHED_SHEATH_SPECS
     * (currently: Tachi) completely independently of whether the blade itself
     * is physically held. Always computed at the same position the sheath
     * would occupy if the blade were unheld, so drawing/sheathing the weapon
     * never moves or hides it.
     *
     * Resolves slot0's category itself (rather than receiving it as a
     * parameter), since it must run unconditionally from the top of
     * renderSlot0Weapon — before that method's own category resolution and
     * held-state early-return chain — so this lookup can't be shared with the
     * caller. Renders at the category's own configured mode (see
     * useWaistConfig) — this represents the
     * slot0 item's own "let go" display (case 1). See renderHeldDetachedSheath
     * for the actually-held item's independent sheath (cases 2/3), which may
     * render at the opposite mode to avoid overlapping this one.
     *
     * redirectMainHandRenderItemInHand skips its own sheath render for these
     * categories to avoid double-rendering, since this method already covers
     * the held+climbing case every frame.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderDetachedSheath(
            LivingEntityPatch entitypatch,
            Player player,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        // A sheath for every idle slot holding a weapon of a detached-sheath category (several of one
        // category are all shown). The first one (see findIdleStack) is drawn also while it is the held
        // item; a later one only while it is not held (the held one is drawn by renderHeldDetachedSheath,
        // which may switch it to the opposite mode). Weapons that would get the identical sheath at the
        // identical place (same sheath item and mode) share one drawing.
        int selectedSlot = player.getInventory().selected;
        try {
            for (Map.Entry<CapabilityItem.WeaponCategories, DetachedSheathSpec> entry : DETACHED_SHEATH_SPECS.entrySet()) {
                CapabilityItem.WeaponCategories category = entry.getKey();
                DetachedSheathSpec spec = entry.getValue();

                Set<String> drawn = new java.util.HashSet<>();
                boolean first = true;
                for (int idleSlot : Config.getIdleSlots()) {
                    ItemStack idleStack = player.getInventory().getItem(idleSlot);
                    if (!SheathAllowlist.isSheathAllowed(idleStack)) continue;
                    if (isBackOnlyItem(idleStack)) continue;
                    if (weaponCategoryOf(idleStack) != category) continue;
                    boolean isFirst = first;
                    first = false;
                    if (!isFirst && idleSlot == selectedSlot) continue;
                    // The held weapon's empty sheath doesn't go where another (unsheathed) idle weapon is drawn;
                    // renderHeldDetachedSheath then draws it on its own (opposite) mode.
                    if (isFirst && sheathSpotTakenByUnsheathed(player, category, idleStack)) continue;

                    RenderItemBase renderer = rendererFor(idleStack);
                    if (renderer == null) continue;

                    boolean waist = useWaistConfig(idleStack, category);
                    Item own = ownSheathItem(idleStack, waist);
                    // A second Fantasy Weapons 刀 is on the other side (the held one: renderHeldDetachedSheath).
                    boolean mirror = isMirroredFantasyKatana(player, idleStack);
                    if (mirror && idleSlot == selectedSlot) continue;
                    if (!drawn.add(mirror + ":" + waist + ":" + (own == null ? "" : ForgeRegistries.ITEMS.getKey(own)))) {
                        continue;
                    }

                    SheathCollisionSystem.instanceSlot = idleSlot;
                    if (mirror) {
                        drawMirrored(new OpenMatrix4f(poses[humanoidArmature.torso.getId()]), idleSlot, postStack, buffer,
                                mirrored -> renderDetachedSheathAtMode(idleStack, category, spec, renderer, entitypatch,
                                        postStack, mirrored, packedLight, poses, humanoidArmature, itemRenderer, waist));
                    } else {
                        renderDetachedSheathAtMode(idleStack, category, spec, renderer, entitypatch, postStack, buffer,
                                packedLight, poses, humanoidArmature, itemRenderer, waist);
                    }
                }
            }
        } finally {
            SheathCollisionSystem.instanceSlot = 0;
        }
    }

    /**
     * Renders a detached-sheath category's sheath (WAIST or BACK "wearable"
     * position) using an explicit mode instead of always reading the
     * category's own configured mode (useWaistConfig), so the same geometry can be reused for both the
     * slot0 "let go" display (renderDetachedSheath) and the actually-held
     * item's independent display (renderHeldDetachedSheath), which may need
     * the opposite mode to avoid visually overlapping the former.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderDetachedSheathAtMode(
            ItemStack bladeStack, CapabilityItem.WeaponCategories category, DetachedSheathSpec spec,
            RenderItemBase renderer, LivingEntityPatch entitypatch,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer,
            boolean useWaistMode) {

        Item ownSheath = ownSheathItem(bladeStack, useWaistMode);
        if (ownSheath != null) {
            renderOwnSheath(ownSheath, bladeStack, category, spec, renderer, entitypatch, postStack, buffer,
                    packedLight, poses, humanoidArmature, itemRenderer, useWaistMode);
            return;
        }

        // WAIST mode uses the carry-string sheath texture; BACK mode keeps the
        // plain one. Only the item differs — the position math below is unchanged.
        ItemStack sheathStack = new ItemStack(detachedSheathItem(bladeStack, spec, useWaistMode));

        if (useWaistMode) {
            OpenMatrix4f relativeOffset = ensureDetachedSheathOffsetCached(
                    category, spec, renderer, entitypatch, humanoidArmature, poses);

            TuneableOffset off = TuneableOffset.REGISTRY.get(
                    resolveWaistOffsetKey(bladeStack, category, spec, entitypatch, humanoidArmature));
            float tx   = off != null ? off.tx   : 0.0f;
            float ty   = off != null ? off.ty   : 0.0f;
            float tz   = off != null ? off.tz   : 0.0f;
            float rotX = off != null ? off.rotX : 0.0f;
            float rotY = off != null ? off.rotY : 0.0f;
            float rotZ = off != null ? off.rotZ : 0.0f;

            int torsoId = humanoidArmature.torso.getId();
            OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[torsoId]);
            torsoMatrix.translate(tx, ty, tz);

            postStack.pushPose();
            MathUtils.mulStack(postStack, torsoMatrix);
            postStack.mulPose(Axis.XP.rotationDegrees(rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
            applyCommonNudge(postStack, bladeStack);

            postStack.pushPose();
            MathUtils.mulStack(postStack, relativeOffset);
            SheathCollisionSystem.checkAndPlaySound((Entity) entitypatch.getOriginal(), "tachi", postStack);
            itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            postStack.popPose();

            postStack.popPose();
        } else {
            // Absolute Chest-bone (off-hand correction) position + sheathOffsetKey
            // tuning, independent of the blade's own transform.
            //
            // Always the normal, unshifted Chest-bone position: any collision
            // with a competing slot0 item is resolved by the caller choosing
            // the opposite mode instead (see hasCompetingHeldDetachedSheathWeapon
            // usages), not by shifting within this mode.
            Joint savedOffJoint = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
            OpenMatrix4f matrixOff = new OpenMatrix4f(
                    renderer.getCorrectionMatrix(entitypatch, InteractionHand.OFF_HAND, poses));
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOffJoint);
            matrixOff = withCommonBoneNudge(matrixOff, poses[humanoidArmature.chest.getId()], bladeStack);

            TuneableOffset sheathOff = TuneableOffset.REGISTRY.get(spec.sheathOffsetKey());
            float sTx   = sheathOff != null ? sheathOff.tx   : 0.0f;
            float sTy   = sheathOff != null ? sheathOff.ty   : 0.0f;
            float sTz   = sheathOff != null ? sheathOff.tz   : 0.0f;
            float sRotX = sheathOff != null ? sheathOff.rotX : 0.0f;
            float sRotY = sheathOff != null ? sheathOff.rotY : 0.0f;
            float sRotZ = sheathOff != null ? sheathOff.rotZ : 0.0f;

            postStack.pushPose();
            MathUtils.mulStack(postStack, matrixOff);
            postStack.translate(sTx, sTy, sTz);
            postStack.mulPose(Axis.XP.rotationDegrees(sRotX));
            postStack.mulPose(Axis.YP.rotationDegrees(sRotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(sRotZ));

            SheathCollisionSystem.checkAndPlaySound((Entity) entitypatch.getOriginal(), "tachi", postStack);
            itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            postStack.popPose();
        }
    }

    /**
     * Renders an independent sheath for the item actually held in the main
     * hand, when it's a detached-sheath category (currently: Tachi) and it's
     * NOT the same instance already handled by renderDetachedSheath (i.e. the
     * held slot isn't slot 0). The blade itself is left untouched — it's
     * always rendered by Epic Fight's own pipeline (normal holding) or by
     * redirectMainHandRenderItemInHand (ladder-climbing, using the same
     * mode-switching rule as here); only the "on the body" sheath display
     * needs adding here.
     *
     * Applies uniformly whether or not the player is climbing: competing
     * slot0 item (see hasCompetingHeldDetachedSheathWeapon) → render this
     * sheath at the OPPOSITE mode from the category's own configured mode
     * (useWaistConfig), so it doesn't
     * overlap slot0's own sheath/blade (which always use the configured
     * mode). No competing item → the configured mode is fine as-is.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderHeldDetachedSheath(
            LivingEntityPatch entitypatch,
            Player player,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        ItemStack heldStack = player.getMainHandItem();
        if (isBackOnlyItem(heldStack)) return;
        if (!SheathAllowlist.isSheathAllowed(heldStack)) return;
        CapabilityItem heldCapability = EpicFightCapabilities.getItemStackCapability(heldStack);
        WeaponCategory rawHeldCategory = weaponCategoryOf(heldStack);
        if (!(rawHeldCategory instanceof CapabilityItem.WeaponCategories heldCategory)) return;
        DetachedSheathSpec spec = DETACHED_SHEATH_SPECS.get(heldCategory);
        if (spec == null) return;

        if (isMirroredFantasyKatana(player, heldStack)) {
            RenderItemBase mirroredRenderer = rendererFor(heldStack);
            if (mirroredRenderer == null) return;
            drawMirrored(new OpenMatrix4f(poses[humanoidArmature.torso.getId()]), 42, postStack, buffer,
                    mirrored -> renderDetachedSheathAtMode(heldStack, heldCategory, spec, mirroredRenderer, entitypatch,
                            postStack, mirrored, packedLight, poses, humanoidArmature, itemRenderer, true));
            return;
        }

        // The held item's own sheath is already drawn by renderDetachedSheath
        // when it is the idle-slot stack that method picked for this category
        // (with the default idleSlots=[0]: "the held slot is slot 0").
        if (findIdleStack(player, heldCategory) == heldStack
                && !sheathSpotTakenByUnsheathed(player, heldCategory, heldStack)) return;

        RenderItemBase renderer = rendererFor(heldStack);
        if (renderer == null) return;

        boolean hasCompetingSlot0Item = hasCompetingHeldDetachedSheathWeapon(player);
        boolean configuredWaist = useWaistConfig(heldStack, heldCategory);
        boolean useWaistMode = hasCompetingSlot0Item && !FantasyWeapons.contains(heldStack)
                ? !configuredWaist : configuredWaist; // (Fantasy Weapons never change between waist and back)

        renderDetachedSheathAtMode(heldStack, heldCategory, spec, renderer, entitypatch, postStack, buffer,
                packedLight, poses, humanoidArmature, itemRenderer, useWaistMode);
    }

    /**
     * Renders an independent sheath for a genuinely-held katana when the
     * off-hand ALSO holds a katana — not currently reachable in gameplay
     * (Epic Fight doesn't support katana dual-wielding yet), added
     * preemptively in case it is added later.
     *
     * While holding a katana normally (off-hand empty), Epic Fight's own
     * native RenderKatana renders a sheath in the off-hand as part of
     * holding it — that's why our own idle-style sheath rendering is
     * otherwise suppressed while the blade is genuinely held (see
     * NATIVE_SHEATH_CATEGORIES). If the off-hand is instead occupied by a
     * second katana blade, that native off-hand sheath has nowhere to
     * render and would vanish entirely. This substitutes our own
     * idle-style sheath (same WAIST/BACK positioning as the not-held
     * display) in its place. Skipped during ladder-climbing, which already
     * has its own dedicated sheath handling
     * (renderKatanaLeftBeltEvacuation / redirectMainHandRenderItemInHand's
     * WAIST branch).
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderHeldKatanaDualWieldSheath(
            LivingEntityPatch entitypatch,
            Player player,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        if (!(player.getMainHandItem().getItem() instanceof UchigatanaItem)) return;
        if (!(player.getOffhandItem().getItem() instanceof UchigatanaItem)) return;
        if (!SheathAllowlist.isSheathAllowed(player.getMainHandItem())
                || !SheathAllowlist.isSheathAllowed(player.getOffhandItem())) return;
        if (isChestAlreadyOccupied(entitypatch, humanoidArmature)) return;

        RenderItemBase renderer = rendererFor(player.getMainHandItem());
        if (renderer == null) return;

        ItemStack sheathStack = new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get());

        if (Config.sheatheUchigatanaAtWaist) {
            ensureKatanaSheathOffsetCached(renderer, entitypatch, humanoidArmature, poses);
            if (katanaSheathRelativeOffset == null) return;

            TuneableOffset off = TuneableOffset.REGISTRY.get("uchigatana");
            float tx   = off != null ? off.tx   : 0.0f;
            float ty   = off != null ? off.ty   : 0.0f;
            float tz   = off != null ? off.tz   : 0.0f;
            float rotX = off != null ? off.rotX : 0.0f;
            float rotY = off != null ? off.rotY : 0.0f;
            float rotZ = off != null ? off.rotZ : 0.0f;

            int torsoId = humanoidArmature.torso.getId();
            OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[torsoId]);
            torsoMatrix.translate(tx, ty, tz);

            postStack.pushPose();
            MathUtils.mulStack(postStack, torsoMatrix);
            postStack.mulPose(Axis.XP.rotationDegrees(rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));

            postStack.pushPose();
            MathUtils.mulStack(postStack, katanaSheathRelativeOffset);
            if (!ReforgeUchigatana.sheathedModel(player.getMainHandItem()).isEmpty()) {
                ReforgeUchigatana.drawEmptySheath(player, sheathStack, katanaSheathRelativeOffset, false,
                        postStack, buffer, packedLight);
            } else {
                SheathCollisionSystem.checkAndPlaySound(player, "uchigatana", postStack);
                itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            }
            postStack.popPose();

            postStack.popPose();
        } else {
            ensureKatanaSheathOffsetCached(renderer, entitypatch, humanoidArmature, poses);
            Joint savedOffJoint = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
            OpenMatrix4f matrixOff = new OpenMatrix4f(
                    renderer.getCorrectionMatrix(entitypatch, InteractionHand.OFF_HAND, poses));
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOffJoint);

            postStack.pushPose();
            MathUtils.mulStack(postStack, matrixOff);
            if (katanaSheathRelativeOffset != null
                    && !ReforgeUchigatana.sheathedModel(player.getMainHandItem()).isEmpty()) {
                ReforgeUchigatana.drawEmptySheath(player, sheathStack, katanaSheathRelativeOffset, true,
                        postStack, buffer, packedLight);
            } else {
                SheathCollisionSystem.checkAndPlaySound(player, "uchigatana", postStack);
                itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            }
            postStack.popPose();
        }
    }

    /**
     * Renders the weapon from hotbar slot 0 at the Chest bone position.
     * Uses its own early-return logic; returning here does not affect the
     * caller's control flow (fishing rod rendering still runs afterwards).
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderSlot0Weapon(
            LivingEntityPatch entitypatch,
            Player player,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature,
            int chestId,
            OpenMatrix4f originalChestPose,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        // Detached-sheath categories (currently: Tachi) always show their
        // sheath, independent of whether the blade itself is currently held.
        // Must run before the held-state early-return chain below.
        renderDetachedSheath(entitypatch, player, postStack, buffer, packedLight,
                poses, humanoidArmature, itemRenderer);

        // Dagger thigh sheaths, same "always shown" behavior as above.
        renderDaggerSheaths(player, postStack, buffer, packedLight,
                poses, humanoidArmature, itemRenderer);

        // Sword waist/back sheaths, same "always shown" behavior as above.
        renderSwordSheaths(player, entitypatch, humanoidArmature, poses,
                postStack, buffer, packedLight, itemRenderer);

        // Longsword waist/back sheaths, same "always shown" behavior as above.
        renderLongswordSheaths(player, entitypatch, humanoidArmature, poses,
                postStack, buffer, packedLight, itemRenderer);

        // The wakizashi in the right hand: its empty sheath at the right hip. (Stowed while climbing, or idle, the blade is
        // drawn with it.)
        ItemStack mainWakizashi = player.getMainHandItem();
        if (isWakizashi(mainWakizashi) && SheathAllowlist.isAllowed(mainWakizashi)
                && !isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
            renderRightHandWakizashi(mainWakizashi, false, postStack, buffer, packedLight, poses, humanoidArmature,
                    itemRenderer);
        }
        // In the left hand: at the left hip.
        ItemStack offWakizashi = player.getOffhandItem();
        if (isWakizashi(offWakizashi) && SheathAllowlist.isAllowed(offWakizashi) && entitypatch.isOffhandItemValid()
                && !isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
            renderWakizashi(offWakizashi, false, postStack, buffer, packedLight, poses, humanoidArmature, itemRenderer);
        }

        // A 刀 in the left hand: its empty sheath (see renderOffhandKatana).
        ItemStack offKatana = player.getOffhandItem();
        if (isOffhandKatana(offKatana) && entitypatch.isOffhandItemValid()
                && !isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
            renderOffhandKatana(entitypatch, player, offKatana, false, postStack, buffer, packedLight, poses,
                    humanoidArmature, itemRenderer);
        }

        // Idle weapon bodies: one per idle slot (Config.idleSlots), skipping
        // the slot that is physically in the main hand. Every idle weapon is
        // drawn, also several of the same category (they may overlap at the
        // same position). For a dual-wieldable category (canShowSecondIdle:
        // dagger/sword) the first (lowest slot) uses the main-hand position,
        // the second the off-hand position, the third the main-hand position
        // again and so on (the rank counts the held slot too, so it matches
        // the sheaths — see findSecondIdleStack).
        // Each call is self-contained — its early returns only end that one
        // slot's rendering.
        int selectedSlot = player.getInventory().selected;
        Map<CapabilityItem.WeaponCategories, Integer> idleRank = new HashMap<>();
        // EpicFight Awaken's two places on the back and two at the hips ([0] = main-hand side, [1] = off-hand side): taken by
        // a held sword of the pair (its sheath is there even while it is in the hand), by a held one that is carried
        // while climbing, or by an off-hand one that Epic Fight does not draw.
        boolean climbing = isChestAlreadyOccupied(entitypatch, humanoidArmature);
        ItemStack mainHeld = player.getMainHandItem();
        ItemStack offHeld = player.getOffhandItem();
        boolean offCarried = climbing || !entitypatch.isOffhandItemValid();
        boolean[] awakenBackFree = {
                !(isAwakenBlade(mainHeld) && (isAwakenDual(mainHeld) || climbing && !isAwakenAtWaist(mainHeld))),
                !(isAwakenBlade(offHeld) && (isAwakenDual(offHeld) || offCarried && !isAwakenAtWaist(offHeld)))};
        boolean[] awakenWaistFree = {
                !(isAwakenAtWaist(mainHeld) && climbing),
                !(isAwakenAtWaist(offHeld) && offCarried)};
        try {
            for (int idleSlot : Config.getIdleSlots()) {
                ItemStack idleStack = player.getInventory().getItem(idleSlot);

                // Allowlist: non-listed items get no idle display and don't take
                // part in the rank bookkeeping below.
                if (!SheathAllowlist.isAllowed(idleStack)) continue;

                // Collision state is kept per slot, so several weapons of one kind don't share it.
                SheathCollisionSystem.instanceSlot = idleSlot;

                if (isAwakenBlade(idleStack)) {
                    boolean[] free = isAwakenAtWaist(idleStack) ? awakenWaistFree : awakenBackFree;
                    if (idleSlot != selectedSlot && (free[0] || free[1])) {
                        boolean left = !free[0];
                        free[left ? 1 : 0] = false;
                        renderAwaken(entitypatch, player, idleStack, left, postStack, buffer, packedLight, poses,
                                humanoidArmature, originalChestPose, itemRenderer);
                    }
                    continue;
                }

                // Resolve weapon category via Epic Fight's capability system.
                // getItemStackCapability never returns null (falls back to CapabilityItem.EMPTY).
                WeaponCategory rawCategory = weaponCategoryOf(idleStack);

                // A custom WeaponCategory from another mod (e.g. EFN's Yamato): only the 3D mesh weapons this mod knows
                // are drawn (MeshWeaponIdleRenderer returns false for anything else).
                if (!(rawCategory instanceof CapabilityItem.WeaponCategories category)) {
                    if (idleSlot != selectedSlot) {
                        if (!MeshWeaponIdleRenderer.tryRender(idleStack, player, postStack, buffer,
                                packedLight, poses, humanoidArmature, originalChestPose,
                                () -> computeEfCarryCorrection(humanoidArmature), false, false)) {
                            // Not a 3D mesh weapon: weapons of mods listed in CUSTOM_BACK_NAMESPACES
                            // (Weapons of Miracles) are drawn from their normal item model at the back.
                            renderCustomCategoryBody(entitypatch, idleStack, postStack, buffer, packedLight,
                                    poses, humanoidArmature, chestId, originalChestPose, itemRenderer);
                        }
                    }
                    continue;
                }

                int rank = idleRank.merge(category, 1, Integer::sum) - 1;
                if (idleSlot == selectedSlot) continue;

                boolean leftSide = canShowSecondIdle(category, idleStack) && rank % 2 == 1;

                if (isMirroredFantasyKatana(player, idleStack)) {
                    drawMirrored(new OpenMatrix4f(poses[humanoidArmature.torso.getId()]), idleSlot, postStack, buffer,
                            mirrored -> renderIdleWeaponBody(entitypatch, player, idleStack, category, false, postStack,
                                    mirrored, packedLight, poses, humanoidArmature, chestId, originalChestPose,
                                    itemRenderer));
                    continue;
                }

                renderIdleWeaponBody(entitypatch, player, idleStack, category, leftSide, postStack, buffer,
                        packedLight, poses, humanoidArmature, chestId, originalChestPose, itemRenderer);
            }
        } finally {
            SheathCollisionSystem.instanceSlot = 0;
        }
    }

    /**
     * Per-item nudge for the BACK display, on top of the category's own position: looks up the TuneableOffset
     * "<namespace>.<item id>_back" (e.g. "wom.agony_back", tunable with /efsm tune) and applies it if registered.
     */
    private static void applyItemBackNudge(PoseStack postStack, ItemStack stack) {
        String base = itemNudgeKey(stack);
        if (base == null) return;
        applyOffset(postStack, TuneableOffset.REGISTRY.get(base + "_back"), false);
    }

    // The key prefix of the per-item nudges ("<prefix>_back", "_waist", "_back_off", "_waist_off"): "<namespace>.<item id>", except that
    // the six tiers of EpicFight-Resurrection's vanilla-textured weapons share one key per type, e.g. every cdmoveset:s_<tier>_greatsword
    // is "cdmoveset.s_greatsword" (they have one model, only the texture differs).
    private static String itemNudgeKey(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) return null;
        if ("cdmoveset".equals(id.getNamespace()) && id.getPath().startsWith("s_")) {
            String path = id.getPath();
            int tierEnd = path.indexOf('_', 2);
            if (tierEnd > 0 && tierEnd + 1 < path.length()) return "cdmoveset.s_" + path.substring(tierEnd + 1);
        }
        return id.getNamespace() + "." + id.getPath();
    }

    /** Applies a TuneableOffset; {@code mirror} = the left-hand copy of a right-hand value (x flipped, rotations about Y and Z flipped). */
    private static void applyOffset(PoseStack postStack, TuneableOffset off, boolean mirror) {
        if (off == null) return;
        float sign = mirror ? -1.0f : 1.0f;
        postStack.translate(sign * off.tx, off.ty, off.tz);
        postStack.mulPose(Axis.XP.rotationDegrees(off.rotX));
        postStack.mulPose(Axis.YP.rotationDegrees(sign * off.rotY));
        postStack.mulPose(Axis.ZP.rotationDegrees(sign * off.rotZ));
        if (off.scale != 1.0f) postStack.scale(off.scale, off.scale, off.scale);
    }

    /** The item's own collision profile tag ("<namespace>.<item id>", e.g. "wom.agony") if one is registered, else {@code fallback}. */
    private static String itemHitboxTag(ItemStack stack, String fallback) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) return fallback;
        String tag = id.getNamespace() + "." + id.getPath();
        if (SheathHitboxProfile.REGISTRY.containsKey(tag)) return tag;
        // Weapons of Miracles' staffs (every tier) share one model, so one profile: "wom.staff".
        if ("wom".equals(id.getNamespace()) && id.getPath().endsWith("_staff")
                && SheathHitboxProfile.REGISTRY.containsKey("wom.staff")) return "wom.staff";
        return fallback;
    }

    // Mods whose weapons use their own WeaponCategory (not one of Epic Fight's) and are ordinary item models:
    // when idle they are drawn at the Chest bone with Epic Fight's normal "back" correction (same as a greatsword).
    private static final Set<String> CUSTOM_BACK_NAMESPACES = Set.of("wom");

    // Custom-category items drawn at the right thigh bone (thighR) instead of the back (see renderCustomCategoryBody).
    private static final Set<String> THIGH_ITEMS = Set.of("wom:ender_blaster");

    private static boolean isThighItem(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && THIGH_ITEMS.contains(id.toString());
    }

    /**
     * Idle display of a weapon with a custom (non-Epic-Fight) category from a mod in CUSTOM_BACK_NAMESPACES:
     * the item's own model at the back. Only the base item model is drawn (extras that the mod's own renderer
     * adds while held, such as auras or separate handles, are not).
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderCustomCategoryBody(
            LivingEntityPatch entitypatch,
            ItemStack stack,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature,
            int chestId,
            OpenMatrix4f originalChestPose,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null || !CUSTOM_BACK_NAMESPACES.contains(id.getNamespace())) return;

        // Ender Blaster (a gun): carried at the right thigh, like the dagger, instead of at the back.
        // Key "wom.ender_blaster_thigh" (/efsm tune wom.ender_blaster_thigh ...).
        if (THIGH_ITEMS.contains(id.toString()) && entitypatch.getOriginal() instanceof Player thighOwner) {
            renderDaggerAtWaist("wom.ender_blaster_thigh", stack, thighOwner, postStack, buffer, packedLight,
                    poses, humanoidArmature.thighR);
            return;
        }

        RenderItemBase renderer = rendererFor(stack);
        if (renderer == null || ((RenderItemBaseAccessor) renderer).getAlwaysInHand()) return;

        Joint savedMainJoint = entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND);
        OpenMatrix4f matrixMain;
        try {
            // Same ladder handling as the generic path: shift the whole thing when Epic Fight already
            // routed the held weapon to the Chest bone.
            if (isChestAlreadyOccupied(entitypatch, humanoidArmature)) {
                OpenMatrix4f shifted = new OpenMatrix4f(originalChestPose);
                shifted.translate(OVERLAP_TX, OVERLAP_TY, OVERLAP_TZ);
                poses[chestId] = shifted;
            }
            entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, humanoidArmature.chest);
            matrixMain = new OpenMatrix4f(renderer.getCorrectionMatrix(entitypatch, InteractionHand.MAIN_HAND, poses));
        } finally {
            entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, savedMainJoint);
            poses[chestId] = originalChestPose;
        }

        postStack.pushPose();
        MathUtils.mulStack(postStack, matrixMain);
        applyItemBackNudge(postStack, stack);
        String hitboxTag = itemHitboxTag(stack, null);
        if (hitboxTag != null) {
            SheathCollisionSystem.checkAndPlaySound((Entity) entitypatch.getOriginal(), hitboxTag, postStack);
        }
        itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    private static boolean isMoonless(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "wom:moonless".equals(id.toString());
    }

    // Moonless: the item is only the blade (Weapons of Miracles' RenderMoonless draws the handle separately, in the hand,
    // and lets the blade float on its own tool bone). Idle: the blade stays at the back, floats up and down and glides
    // to its place (also from the hand when it is put away, see moonlessGlide); the handle goes to the right hip. Called by
    // the generic Chest path (Moonless is a TACHI item). matrixMain = the Chest correction of the back position.
    private static void renderMoonless(
            Player player, ItemStack blade, OpenMatrix4f matrixMain, PoseStack postStack, MultiBufferSource buffer,
            int packedLight, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        renderMoonlessHandle(postStack, buffer, packedLight, poses, humanoidArmature, itemRenderer);

        // The full back transform of the blade: Chest correction lifted by the float, tachi_back, the item's own nudge.
        OpenMatrix4f lift = new OpenMatrix4f();
        lift.translate(0.0f, moonlessFloat(), 0.0f);
        OpenMatrix4f target = new OpenMatrix4f(matrixMain);
        target.mulFront(lift);
        target.mulBack(buildOffsetMatrix("tachi_back"));
        target.mulBack(buildOffsetMatrix("wom.moonless_back"));
        OpenMatrix4f pose = moonlessGlide(player.getUUID(), target);

        postStack.pushPose();
        MathUtils.mulStack(postStack, pose);
        TuneableOffset own = TuneableOffset.REGISTRY.get("wom.moonless_back");
        if (own != null && own.scale != 1.0f) postStack.scale(own.scale, own.scale, own.scale);
        // The boxes follow the blade, floating and gliding with it ("wom.moonless" in SheathHitboxProfile).
        String hitboxTag = itemHitboxTag(blade, null);
        if (hitboxTag != null) SheathCollisionSystem.checkAndPlaySound(player, hitboxTag, postStack);
        itemRenderer.renderStatic(blade, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    // ── Moonless' glide ─────────────────────────────────────────────────────────────────────────────────────
    // The blade is not drawn straight at its place but eases toward it (exponential smoothing of position, rotation and
    // scale in body space, time based so the frame rate does not matter), in both directions:
    //  - idle: the blade glides to its place at the back (moonlessGlide); from the hand when it was just put away, because
    //    while it is HELD the glide pose is kept at the blade's real place in the hand;
    //  - held, right after it was drawn: Weapons of Miracles' own drawing (blade + handle) is replaced for a moment by ours
    //    (moonlessHeld, from redirectMainHandRenderItemInHand): the blade glides from the back to the hand, the handle is
    //    in the hand at once; once it has arrived, Weapons of Miracles draws the blade again.
    // Note: a mixin class must not have inner classes, so the state lives in plain maps.
    private static final java.util.Map<java.util.UUID, OpenMatrix4f> MOONLESS_POSE = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> MOONLESS_NANOS = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Integer> MOONLESS_STATE = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, Long> MOONLESS_DRAW_START = new java.util.HashMap<>();
    private static final int MOONLESS_IDLE = 0;
    private static final int MOONLESS_DRAWING = 1;
    private static final int MOONLESS_HELD = 2;
    // The state is stale (the weapon was away for a while): start at the target right away.
    private static final long MOONLESS_STALE_NANOS = 1_500_000_000L;
    // A draw glide that has not arrived by now is cut short.
    private static final long MOONLESS_DRAW_TIMEOUT_NANOS = 1_500_000_000L;

    private static void setMoonlessPose(java.util.UUID id, OpenMatrix4f pose, int state) {
        MOONLESS_POSE.put(id, new OpenMatrix4f(pose));
        MOONLESS_NANOS.put(id, System.nanoTime());
        MOONLESS_STATE.put(id, state);
    }

    private static float moonlessGlideSeconds() {
        TuneableOffset cfg = TuneableOffset.REGISTRY.get("wom.moonless_bob");
        return cfg != null ? cfg.tx : 0.0f;
    }

    // One smoothing step of the pose toward the target; null when they are far apart (teleport, dimension change: no
    // gliding across the world).
    private static OpenMatrix4f moonlessGlideStep(OpenMatrix4f current, OpenMatrix4f target, float dt, float tau) {
        yesman.epicfight.api.utils.math.Vec3f p0 = current.toTranslationVector();
        yesman.epicfight.api.utils.math.Vec3f p1 = target.toTranslationVector();
        float dx = p1.x - p0.x, dy = p1.y - p0.y, dz = p1.z - p0.z;
        if (dx * dx + dy * dy + dz * dz > 16.0f) return null;
        float a = 1.0f - (float) Math.exp(-Math.max(0.0f, dt) / tau);

        org.joml.Quaternionf q0 = OpenMatrix4f.toQuaternion(new OpenMatrix4f(current).removeScale());
        org.joml.Quaternionf q1 = OpenMatrix4f.toQuaternion(new OpenMatrix4f(target).removeScale());
        org.joml.Quaternionf q = q0.slerp(q1, a, new org.joml.Quaternionf());
        yesman.epicfight.api.utils.math.Vec3f s0 = current.toScaleVector();
        yesman.epicfight.api.utils.math.Vec3f s1 = target.toScaleVector();

        OpenMatrix4f rs = OpenMatrix4f.fromQuaternion(q);
        rs.scale(s0.x + (s1.x - s0.x) * a, s0.y + (s1.y - s0.y) * a, s0.z + (s1.z - s0.z) * a);
        OpenMatrix4f result = OpenMatrix4f.createTranslation(p0.x + dx * a, p0.y + dy * a, p0.z + dz * a);
        result.mulBack(rs);
        return result;
    }

    // Idle: the pose to draw the blade at (eases toward the back transform). Marks the weapon as idle, so drawing it later
    // glides from wherever it is now.
    private static OpenMatrix4f moonlessGlide(java.util.UUID id, OpenMatrix4f target) {
        float tau = moonlessGlideSeconds();
        long now = System.nanoTime();
        OpenMatrix4f current = MOONLESS_POSE.get(id);
        Long last = MOONLESS_NANOS.get(id);
        if (current == null || last == null || tau <= 0.0f || now - last > MOONLESS_STALE_NANOS) {
            setMoonlessPose(id, target, MOONLESS_IDLE);
            return target;
        }
        OpenMatrix4f next = moonlessGlideStep(current, target, (now - last) / 1.0e9f, tau);
        if (next == null) next = target;
        setMoonlessPose(id, next, MOONLESS_IDLE);
        return next;
    }

    // The held blade's place in body space (Tool bone pose x the item's Tool_R correction, as RenderMoonless does), or null.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static OpenMatrix4f moonlessHandBlade(LivingEntityPatch entitypatch, ItemStack blade, OpenMatrix4f[] poses) {
        if (!(entitypatch.getArmature() instanceof yesman.epicfight.model.armature.types.ToolHolderArmature holder)) return null;
        RenderItemBase renderer = rendererFor(blade);
        if (renderer == null) return null;
        OpenMatrix4f correction = ((RenderItemBaseAccessor) renderer).getMainhandCorrectionTransforms().get("Tool_R");
        Joint tool = holder.rightToolJoint();
        if (correction == null || tool == null) return null;
        OpenMatrix4f held = new OpenMatrix4f(correction);
        held.mulFront(poses[tool.getId()]);
        return held;
    }

    // Held (called for every frame the Moonless is drawn in the main hand). Keeps the glide pose at the blade's place in
    // the hand; right after it was drawn from the back, draws blade and handle itself until the blade has arrived. Returns
    // true when it drew them (Weapons of Miracles' own drawing must then be skipped).
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean moonlessHeld(
            ItemStack stack, LivingEntityPatch entitypatch, Player player, OpenMatrix4f[] poses,
            MultiBufferSource buffer, PoseStack postStack, int packedLight) {
        OpenMatrix4f held = moonlessHandBlade(entitypatch, stack, poses);
        if (held == null) return false;

        java.util.UUID id = player.getUUID();
        float tau = moonlessGlideSeconds();
        long now = System.nanoTime();
        Integer state = MOONLESS_STATE.get(id);
        OpenMatrix4f current = MOONLESS_POSE.get(id);
        Long last = MOONLESS_NANOS.get(id);
        if (tau <= 0.0f || state == null || state == MOONLESS_HELD || current == null || last == null
                || now - last > MOONLESS_STALE_NANOS) {
            setMoonlessPose(id, held, MOONLESS_HELD);
            return false;
        }
        if (state == MOONLESS_IDLE) MOONLESS_DRAW_START.put(id, now);

        OpenMatrix4f next = moonlessGlideStep(current, held, (now - last) / 1.0e9f, tau);
        Long start = MOONLESS_DRAW_START.get(id);
        boolean arrived = next == null || (start != null && now - start > MOONLESS_DRAW_TIMEOUT_NANOS);
        if (!arrived) {
            yesman.epicfight.api.utils.math.Vec3f p0 = next.toTranslationVector();
            yesman.epicfight.api.utils.math.Vec3f p1 = held.toTranslationVector();
            float dx = p1.x - p0.x, dy = p1.y - p0.y, dz = p1.z - p0.z;
            org.joml.Quaternionf q0 = OpenMatrix4f.toQuaternion(new OpenMatrix4f(next).removeScale());
            org.joml.Quaternionf q1 = OpenMatrix4f.toQuaternion(new OpenMatrix4f(held).removeScale());
            arrived = dx * dx + dy * dy + dz * dz < 0.0004f && Math.abs(q0.dot(q1)) > 0.9998f;
        }
        if (arrived) {
            setMoonlessPose(id, held, MOONLESS_HELD);
            return false;
        }
        setMoonlessPose(id, next, MOONLESS_DRAWING);

        net.minecraft.client.renderer.entity.ItemRenderer itemRenderer = Minecraft.getInstance().getItemRenderer();
        // The blade on its way to the hand.
        postStack.pushPose();
        MathUtils.mulStack(postStack, next);
        itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
        // The handle in the hand at once, where Weapons of Miracles puts it (hand bone x the Tool_R correction, nudged).
        Item handleItem = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse("wom:moonless_handle"));
        RenderItemBase renderer = rendererFor(stack);
        if (handleItem != null && handleItem != net.minecraft.world.item.Items.AIR && renderer != null
                && entitypatch.getArmature() instanceof HumanoidArmature humanoid) {
            OpenMatrix4f correction = ((RenderItemBaseAccessor) renderer).getMainhandCorrectionTransforms().get("Tool_R");
            if (correction != null) {
                OpenMatrix4f handle = new OpenMatrix4f(correction);
                handle.mulFront(poses[humanoid.handR.getId()]);
                handle.translate(-0.001f, -0.02f, -0.08f);
                postStack.pushPose();
                MathUtils.mulStack(postStack, handle);
                itemRenderer.renderStatic(new ItemStack(handleItem), ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
                postStack.popPose();
            }
        }
        return true;
    }

    // The float of Moonless' blade, taken from Weapons of Miracles' own idle animation (moonless_idle: the Tool_R bone goes
    // y 0.270 -> 0.193 -> 0.270 over 2.5 s, smoothly: mean 0.232, amplitude 0.0385). The amplitude is "wom.moonless_bob" ty
    // (tunable, /efsm tune wom.moonless_bob ty <value>; 0 = no float). Time: game ticks + partial tick, so it runs at the
    // same pace for everybody and stands still while the game is paused.
    private static final float MOONLESS_FLOAT_PERIOD_SECONDS = 2.5f;

    private static float moonlessFloat() {
        TuneableOffset bob = TuneableOffset.REGISTRY.get("wom.moonless_bob");
        float amplitude = bob != null ? bob.ty : 0.0f;
        net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
        if (amplitude == 0.0f || level == null) return 0.0f;
        double seconds = (level.getGameTime() + Minecraft.getInstance().getFrameTime()) / 20.0;
        return (float) (amplitude * Math.cos(2.0 * Math.PI * seconds / MOONLESS_FLOAT_PERIOD_SECONDS));
    }

    // Gesetz (a shield) has a separate handle item "wom:gesetz_handle" which Weapons of Miracles draws at the hand while the
    // shield is held (RenderGesetz: Tool_R correction x hand bone, nudged by (-0.001, -0.02, -0.08); the off-hand one uses the
    // left hand bone and display). Idle, the big plate is on the back (the shield loop) and the handle stays at the left
    // wrist, always shown. "wom.gesetz_handle" is a tuneable nudge on top of that. Generic: "<id>_handle" of the shield.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderShieldHandleAtWrist(
            ItemStack shieldStack, RenderItemBase shieldRenderer, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(shieldStack.getItem());
        if (id == null || !"wom".equals(id.getNamespace())) return;
        Item handleItem = ForgeRegistries.ITEMS.getValue(new ResourceLocation(id.getNamespace(), id.getPath() + "_handle"));
        if (handleItem == null || handleItem == net.minecraft.world.item.Items.AIR) return;

        OpenMatrix4f correction = ((RenderItemBaseAccessor) shieldRenderer).getMainhandCorrectionTransforms().get("Tool_R");
        if (correction == null) return;
        OpenMatrix4f handle = new OpenMatrix4f(correction);
        handle.mulFront(poses[humanoidArmature.handL.getId()]);
        handle.translate(-0.001f, -0.02f, -0.08f);

        postStack.pushPose();
        MathUtils.mulStack(postStack, handle);
        applyOffset(postStack, TuneableOffset.REGISTRY.get(id.getNamespace() + "." + id.getPath() + "_handle"), false);
        itemRenderer.renderStatic(new ItemStack(handleItem), ItemDisplayContext.THIRD_PERSON_LEFT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    // Moonless' handle (the item "wom:moonless_handle", which Weapons of Miracles draws at the hand while the weapon is held)
    // at the right hip: Torso bone + the tuneable "wom.moonless_handle", the same technique as a waist-carried blade.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderMoonlessHandle(
            PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        Item handleItem = ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse("wom:moonless_handle"));
        if (handleItem == null || handleItem == net.minecraft.world.item.Items.AIR) return;

        TuneableOffset off = TuneableOffset.REGISTRY.get("wom.moonless_handle");
        float tx   = off != null ? off.tx   : 0.0f;
        float ty   = off != null ? off.ty   : 0.0f;
        float tz   = off != null ? off.tz   : 0.0f;
        float rotX = off != null ? off.rotX : 0.0f;
        float rotY = off != null ? off.rotY : 0.0f;
        float rotZ = off != null ? off.rotZ : 0.0f;

        OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
        torsoMatrix.translate(tx, ty, tz);

        postStack.pushPose();
        MathUtils.mulStack(postStack, torsoMatrix);
        postStack.mulPose(Axis.XP.rotationDegrees(rotX));
        postStack.mulPose(Axis.YP.rotationDegrees(rotY));
        postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));
        itemRenderer.renderStatic(new ItemStack(handleItem), ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    private static boolean isResurrectionBlade(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "cdmoveset".equals(id.getNamespace())
                && (id.getPath().equals("katana") || id.getPath().equals("phantom_katana") || id.getPath().equals("yamato"));
    }

    // EpicFight-Resurrection's 3D katana (cdmoveset:katana), phantom katana and yamato. Idle (and, since Epic Fight then moves
    // the tool bone, held while climbing): waist (Torso bone, Epic Fight's "uchigatana" position + "cdmoveset.<id>_waist") or back
    // (Epic Fight's Chest correction + "cdmoveset.<id>_back"), per the katana setting (Config.sheatheUchigatanaAtWaist); the
    // yamato always at the waist.
    //  - katana / phantom katana: the blade and the sheath of the mod ("cdmoveset:<id>_sheath"). That sheath model hangs
    //    downward from its mouth (the blade it is held with in the other hand points the other way), so, as with Satsujin's, it
    //    is turned half a turn about z and lifted so that the mouth sits at the guard; "cdmoveset.<id>_sheath" nudges it. The
    //    collision boxes ("cdmoveset.<id>_sheath") follow the sheath.
    //  - yamato: one model (the item's own "yamato_in_sheath" model, the item stack taken afresh so that the "unsheathed" tag of
    //    a drawn one does not turn it into the empty sheath), with the collision boxes "cdmoveset.yamato".
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderResurrectionBlade(
            LivingEntityPatch entitypatch, Player player, ItemStack blade, PoseStack postStack, MultiBufferSource buffer,
            int packedLight, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(blade.getItem());
        if (id == null) return;
        String path = id.getPath();
        String key = "cdmoveset." + path;
        // The yamato is carried at the waist whatever the setting: it is held sheathed (not drawn), a sword on the back would
        // look odd.
        boolean waist = path.equals("yamato") || katanaSetting(Config.sheatheUchigatanaAtWaist);
        // The yamato model, in the position every katana gets, has its tip toward the front: turned half a turn about the
        // vertical (the armature space has y up) through its own place, it is toward the back, in both modes.
        boolean turn = path.equals("yamato");

        postStack.pushPose();
        if (waist) {
            TuneableOffset base = TuneableOffset.REGISTRY.get("uchigatana");
            OpenMatrix4f torso = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            if (base != null) torso.translate(base.tx, base.ty, base.tz);
            if (turn) torso = turnAboutVertical(torso);
            MathUtils.mulStack(postStack, torso);
            if (base != null) {
                postStack.mulPose(Axis.XP.rotationDegrees(base.rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(base.rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(base.rotZ));
            }
            applyOffset(postStack, TuneableOffset.REGISTRY.get(key + "_waist"), false);
        } else {
            RenderItemBase renderer = rendererFor(blade);
            if (renderer == null) {
                postStack.popPose();
                return;
            }
            OpenMatrix4f chest = resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses);
            if (turn) chest = turnAboutVertical(chest);
            MathUtils.mulStack(postStack, chest);
            applyOffset(postStack, TuneableOffset.REGISTRY.get(key + "_back"), false);
        }

        if (path.equals("yamato")) {
            SheathCollisionSystem.checkAndPlaySound(player, key, postStack);
            itemRenderer.renderStatic(new ItemStack(blade.getItem()), ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        } else {
            itemRenderer.renderStatic(blade, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);

            Item sheathItem = SheathAllowlist.isSheathAllowed(blade)
                    ? ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse("cdmoveset:" + path + "_sheath")) : null;
            if (sheathItem != null && sheathItem != net.minecraft.world.item.Items.AIR) {
                // The mouth of the sheath model is at y 0.378 (katana) / 0.400 (phantom katana); the guard of the blade is
                // at about y 0.05 (katana) / 0.09 (phantom katana): after the half turn, lift by the difference.
                float lift = path.equals("phantom_katana") ? 0.5f : 0.43f;
                postStack.pushPose();
                applyOffset(postStack, TuneableOffset.REGISTRY.get(key + "_sheath"), false);
                postStack.translate(0.0f, lift, 0.0f);
                postStack.mulPose(Axis.ZP.rotationDegrees(180.0f));
                SheathCollisionSystem.checkAndPlaySound(player, key + "_sheath", postStack);
                itemRenderer.renderStatic(new ItemStack(sheathItem), ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
                postStack.popPose();
            }
        }
        postStack.popPose();
    }

    // matrix, turned half a turn about the vertical axis (y) through its own translation, in the space it is defined in.
    private static OpenMatrix4f turnAboutVertical(OpenMatrix4f matrix) {
        yesman.epicfight.api.utils.math.Vec3f p = matrix.toTranslationVector();
        OpenMatrix4f turn = new OpenMatrix4f();
        turn.translate(p.x, p.y, p.z);
        turn.rotateDeg(180.0f, yesman.epicfight.api.utils.math.Vec3f.Y_AXIS);
        turn.translate(-p.x, -p.y, -p.z);
        return new OpenMatrix4f(matrix).mulFront(turn);
    }

    // The generic sheath of a detached-sheath category (waist: the one with the string), except for EpicFight-Resurrection's great
    // tachi, which has its own two (same pattern, bigger).
    private static Item detachedSheathItem(ItemStack blade, DetachedSheathSpec spec, boolean waist) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(blade.getItem());
        if (id != null && "cdmoveset:great_tachi".equals(id.toString())) {
            return waist ? Epic_fight_sheathing_master.GREAT_TACHI_SHEATH_WITH_STRING.get()
                         : Epic_fight_sheathing_master.GREAT_TACHI_SHEATH.get();
        }
        return waist ? spec.waistSheathItem().get() : spec.backSheathItem().get();
    }

    // A nudge of BODY AND SHEATH TOGETHER, "<item key>_all" (see itemNudgeKey; none when not registered), for an item whose sheath
    // is a separate item: both are moved the same way, in every position.
    //  - WAIST: both are drawn in the frame of the position of the body (Torso + the waist key + its rotations), so the nudge is
    //    applied there (applyCommonNudge), before the body and before the sheath's own offset from the body.
    //  - BACK: body and sheath are placed separately from the Chest bone (own corrections, own keys), so the nudge is made
    //    in the space of the Chest bone, for both, by conjugating it with the bone pose: pose * nudge * pose^-1 in front of
    //    the matrix of each (withCommonBoneNudge).
    private static boolean hasCommonNudge(ItemStack stack) {
        String base = itemNudgeKey(stack);
        return base != null && TuneableOffset.REGISTRY.get(base + "_all") != null;
    }

    private static void applyCommonNudge(PoseStack postStack, ItemStack stack) {
        String base = itemNudgeKey(stack);
        if (base == null) return;
        applyOffset(postStack, TuneableOffset.REGISTRY.get(base + "_all"), false);
    }

    private static OpenMatrix4f withCommonBoneNudge(OpenMatrix4f matrix, OpenMatrix4f bonePose, ItemStack stack) {
        if (matrix == null || !hasCommonNudge(stack)) return matrix;
        OpenMatrix4f nudge = buildOffsetMatrix(itemNudgeKey(stack) + "_all");
        OpenMatrix4f inverse = new OpenMatrix4f(bonePose);
        inverse.invert();
        OpenMatrix4f world = new OpenMatrix4f(bonePose);
        world.mulBack(nudge);
        world.mulBack(inverse);
        return new OpenMatrix4f(matrix).mulFront(world);
    }

    // A nudge of the BODY MODEL alone, in every position (waist, back, held while climbing), on top of the per-mode ones:
    // "<item key>_model" (see itemNudgeKey), zero when not registered. For a model that sits a little off where the category's
    // sheath expects it (EpicFight-Resurrection's great tachi, whose picture is bigger than the tachi's). Not "_waist": a tachi
    // with a "_waist" key of its own uses that key instead of the tachi waist position.
    private static void applyBodyModelNudge(PoseStack postStack, ItemStack stack) {
        String base = itemNudgeKey(stack);
        if (base == null) return;
        applyOffset(postStack, TuneableOffset.REGISTRY.get(base + "_model"), false);
        FantasyWeapons.alignModel(postStack, stack);
    }

    // EpicFight-Resurrection's great tachi in the OFF hand: carried like a second tachi, in the OPPOSITE mode of the setting (the
    // setting says waist: the off-hand one goes on the back; the setting says back: it goes to the waist), so that it does not
    // sit where the main-hand one does. The positions and the keys are the ones of the main-hand tachi in that mode, nothing
    // of its own and nothing mirrored.
    // Also the tachis of its vanilla-textured set (cdmoveset:s_<tier>_tachi), which are dual-wielded too.
    private static boolean isOffhandMirrorTachi(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null || !"cdmoveset".equals(id.getNamespace())) return false;
        String path = id.getPath();
        return path.equals("great_tachi") || (path.startsWith("s_") && path.endsWith("_tachi"));
    }

    // Its sheath, in that mode: drawn whether Epic Fight draws the blade in the hand or the blade is stowed.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderOffhandDetachedSheath(
            LivingEntityPatch entitypatch, Player player, PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        ItemStack off = player.getOffhandItem();
        if (off.isEmpty() || !isOffhandMirrorTachi(off) || !SheathAllowlist.isSheathAllowed(off)) return;
        if (weaponCategoryOf(off) != CapabilityItem.WeaponCategories.TACHI) return;
        DetachedSheathSpec spec = DETACHED_SHEATH_SPECS.get(CapabilityItem.WeaponCategories.TACHI);
        RenderItemBase renderer = rendererFor(off);
        if (spec == null || renderer == null) return;
        boolean waist = !useWaistConfig(off, CapabilityItem.WeaponCategories.TACHI);
        try {
            SheathCollisionSystem.instanceSlot = 41; // the off-hand one: its own collision state
            renderDetachedSheathAtMode(off, CapabilityItem.WeaponCategories.TACHI, spec, renderer, entitypatch, postStack, buffer,
                    packedLight, poses, humanoidArmature, itemRenderer, waist);
        } finally {
            SheathCollisionSystem.instanceSlot = 0;
        }
    }

    // Its blade, stowed (Epic Fight does not draw it in the hand), in that mode: the same as the held main-hand tachi stowed
    // for a ladder (waist: Torso + the waist key; back: the Chest correction, tachi_back and the nudges).
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderOffhandTachiBody(
            LivingEntityPatch entitypatch, ItemStack stack, PoseStack postStack, MultiBufferSource buffer, int packedLight,
            OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        DetachedSheathSpec spec = DETACHED_SHEATH_SPECS.get(CapabilityItem.WeaponCategories.TACHI);
        RenderItemBase renderer = rendererFor(stack);
        if (spec == null || renderer == null) return;
        boolean waist = !useWaistConfig(stack, CapabilityItem.WeaponCategories.TACHI);

        postStack.pushPose();
        if (waist) {
            TuneableOffset off = TuneableOffset.REGISTRY.get(
                    resolveWaistOffsetKey(stack, CapabilityItem.WeaponCategories.TACHI, spec, entitypatch, humanoidArmature));
            OpenMatrix4f torso = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            if (off != null) torso.translate(off.tx, off.ty, off.tz);
            MathUtils.mulStack(postStack, torso);
            if (off != null) {
                postStack.mulPose(Axis.XP.rotationDegrees(off.rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(off.rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(off.rotZ));
            }
            applyCommonNudge(postStack, stack);
        } else {
            OpenMatrix4f matrixMain = resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses);
            matrixMain = withCommonBoneNudge(matrixMain, poses[humanoidArmature.chest.getId()], stack);
            MathUtils.mulStack(postStack, matrixMain);
            applyOffset(postStack, TuneableOffset.REGISTRY.get("tachi_back"), false);
            applyItemBackNudge(postStack, stack);
        }
        applyBodyModelNudge(postStack, stack);
        itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    private static boolean isEpicFightItem(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "epicfight".equals(id.getNamespace());
    }

    private static boolean isHandOfMalenia(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "fantasy_weapons:weapon_hand_of_malenia".equals(id.toString());
    }

    // The Hand of Malenia (Fantasy Weapons) is carried at the waist where Epic Fight's uchigatana is, with no sheath (and
    // whatever the uchigatana setting says). Its picture has the same display rotation as the uchigatana's and runs along
    // the same diagonal, so a shift alone puts the end it is held by on the end of the uchigatana's handle and the blade
    // along the same line: (T_u + R S_u p_u) - (T_m + R S_m p_m), p = that end in each texture (uchigatana 32 px, scale
    // 1.7, translation 0,13,-1.5; Malenia 48 px, scale 2.55, translation 0,4,0.5).
    private static void renderHandOfMalenia(
            ItemStack stack, PoseStack postStack, MultiBufferSource buffer, int packedLight, OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature, net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        TuneableOffset base = TuneableOffset.REGISTRY.get("uchigatana");
        postStack.pushPose();
        OpenMatrix4f torso = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
        if (base != null) torso.translate(base.tx, base.ty, base.tz);
        MathUtils.mulStack(postStack, torso);
        if (base != null) {
            postStack.mulPose(Axis.XP.rotationDegrees(base.rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(base.rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(base.rotZ));
        }
        // Its long blade would dig into the ground at the uchigatana's angle: tipped up about the uchigatana's guard
        // ("fantasy_weapons.weapon_hand_of_malenia_waist", rotX 18: 18 degrees below level instead of 36).
        postStack.translate(0.0f, 0.0726f, 0.0367f);
        applyOffset(postStack, TuneableOffset.REGISTRY.get("fantasy_weapons.weapon_hand_of_malenia_waist"), false);
        postStack.translate(0.0f, -0.0726f, -0.0367f);
        postStack.translate(0.0f, 0.1186f, -0.0467f);
        itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }

    private static boolean isWakizashi(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "fantasy_weapons:weapon_wakizashi".equals(id.toString());
    }

    // The wakizashi (Fantasy Weapons) is the short sword of a pair: at the uchigatana's place, its guard on the guard of the
    // uchigatana and tipped up about it, so that the two blades cross at the belt. "fantasy_weapons.weapon_wakizashi_waist"
    // (values tuned in game) is applied about that guard: rotX = the angle between the two, tx = out from the body, ty, tz =
    // where the crossing is, rotZ = the lean of the blade sideways. The guards, as display transform x
    // picture: uchigatana (6, 26) of 32 px, wakizashi (6, 10) of 16 px (vanilla handheld display).
    private static void renderWakizashi(
            ItemStack stack, boolean blade, PoseStack postStack, MultiBufferSource buffer, int packedLight, OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature, net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        TuneableOffset base = TuneableOffset.REGISTRY.get("uchigatana");
        postStack.pushPose();
        OpenMatrix4f torso = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
        if (base != null) torso.translate(base.tx, base.ty, base.tz);
        MathUtils.mulStack(postStack, torso);
        if (base != null) {
            postStack.mulPose(Axis.XP.rotationDegrees(base.rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(base.rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(base.rotZ));
        }
        postStack.translate(0.0f, 0.0726f, 0.0367f); // the uchigatana's guard
        applyOffset(postStack, TuneableOffset.REGISTRY.get("fantasy_weapons.weapon_wakizashi_waist"), false);
        postStack.translate(0.0f, -0.1020f, -0.0573f); // the wakizashi's guard
        if (blade) {
            itemRenderer.renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        }
        // Its sheath, in the very same place ("sheath_remove" turns it off).
        if (SheathAllowlist.isOwnSheathAllowed(stack)) {
            itemRenderer.renderStatic(new ItemStack(Epic_fight_sheathing_master.WAKIZASHI_SHEATH.get()),
                    ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer,
                    null, 0);
        }
        postStack.popPose();
    }

    private static boolean isSatsujin(ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && "wom:satsujin".equals(id.toString());
    }

    // Satsujin is a katana with a scabbard of its own ("wom:satsujin_sheath", which Weapons of Miracles draws in the LEFT hand
    // while the blade is held). Idle (not held; held, Weapons of Miracles draws both), the blade is drawn at the waist
    // (Torso bone, Epic Fight's "uchigatana" position + "wom.satsujin_waist") or on the back (Epic Fight's Chest correction
    // + "wom.satsujin_back"), per Config.womSatsujinAtWaist, and the scabbard goes on it: the scabbard model hangs
    // downward from its mouth at y 0.08 (to -1.70), the blade points up (-0.62 .. 1.78), so the scabbard is turned half
    // a turn about z (x also flips) and lifted so that its mouth sits at the guard: its tip then meets the blade's tip.
    // "wom.satsujin_sheath" nudges it relative to the blade; the collision boxes of "wom.satsujin_sheath" follow it.
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderSatsujin(
            LivingEntityPatch entitypatch, Player player, ItemStack blade, PoseStack postStack, MultiBufferSource buffer,
            int packedLight, OpenMatrix4f[] poses, HumanoidArmature humanoidArmature,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {
        boolean waist = katanaSetting(Config.womSatsujinAtWaist);

        postStack.pushPose();
        if (waist) {
            TuneableOffset base = TuneableOffset.REGISTRY.get("uchigatana");
            OpenMatrix4f torso = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            if (base != null) torso.translate(base.tx, base.ty, base.tz);
            MathUtils.mulStack(postStack, torso);
            if (base != null) {
                postStack.mulPose(Axis.XP.rotationDegrees(base.rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(base.rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(base.rotZ));
            }
            applyOffset(postStack, TuneableOffset.REGISTRY.get("wom.satsujin_waist"), false);
        } else {
            RenderItemBase renderer = rendererFor(blade);
            if (renderer == null) {
                postStack.popPose();
                return;
            }
            MathUtils.mulStack(postStack, resolveChestCorrectionViaMainHand(renderer, entitypatch, humanoidArmature, poses));
            applyItemBackNudge(postStack, blade);
        }

        itemRenderer.renderStatic(blade, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);

        Item sheathItem = SheathAllowlist.isSheathAllowed(blade)
                ? ForgeRegistries.ITEMS.getValue(ResourceLocation.tryParse("wom:satsujin_sheath")) : null;
        if (sheathItem != null && sheathItem != net.minecraft.world.item.Items.AIR) {
            postStack.pushPose();
            applyOffset(postStack, TuneableOffset.REGISTRY.get("wom.satsujin_sheath"), false);
            postStack.translate(-0.015f, 0.1f, 0.0f);
            postStack.mulPose(Axis.ZP.rotationDegrees(180.0f));
            SheathCollisionSystem.checkAndPlaySound(player, "wom.satsujin_sheath", postStack);
            itemRenderer.renderStatic(new ItemStack(sheathItem), ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            postStack.popPose();
        }
        postStack.popPose();
    }

    /**
     * Renders one idle-slot weapon's body (the per-slot part of what used to
     * be renderSlot0Weapon's tail). Uses its own early-return logic; returning
     * here only ends this one slot's rendering.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void renderIdleWeaponBody(
            LivingEntityPatch entitypatch,
            Player player,
            ItemStack slot0,
            CapabilityItem.WeaponCategories category,
            boolean leftSide,
            PoseStack postStack,
            MultiBufferSource buffer,
            int packedLight,
            OpenMatrix4f[] poses,
            HumanoidArmature humanoidArmature,
            int chestId,
            OpenMatrix4f originalChestPose,
            net.minecraft.client.renderer.entity.ItemRenderer itemRenderer) {

        if (SKIP_CATEGORIES.contains(category)) {
            // Fist weapons (FIST) get no body position, but EFN's claws are WORN: drawn on both hands by
            // MeshWeaponIdleRenderer (false for every other fist item, which stays undrawn as before).
            if (category == CapabilityItem.WeaponCategories.FIST) {
                MeshWeaponIdleRenderer.tryRender(slot0, player, postStack, buffer,
                        packedLight, poses, humanoidArmature, originalChestPose,
                        () -> computeEfCarryCorrection(humanoidArmature), false, false);
            }
            return;
        }

        // Avalon mesh_item weapons (EFN): the vanilla item model is only a flat
        // icon, so draw the real 3D mesh instead. true = handled (also when
        // drawing failed — never fall back to the flat icon for these).
        if (MeshWeaponIdleRenderer.tryRender(slot0, player, postStack, buffer,
                packedLight, poses, humanoidArmature, originalChestPose,
                () -> computeEfCarryCorrection(humanoidArmature), leftSide, false)) {
            return;
        }

        // DAGGER uses the thigh bone directly, same as its sheath. leftSide
        // (second idle dagger) uses the off-hand key/thighL, exactly like a
        // genuine off-hand dagger (see redirectMainHandRenderItemInHand).
        if (category == CapabilityItem.WeaponCategories.DAGGER) {
            if (leftSide) {
                renderDaggerAtWaist("dagger_offhand", slot0, player, postStack, buffer, packedLight, poses, humanoidArmature.thighL);
            } else {
                renderDaggerAtWaist("dagger", slot0, player, postStack, buffer, packedLight, poses, humanoidArmature.thighR);
            }
            return;
        }

        // EpicFight-Resurrection's 3D katana / phantom katana / yamato: blade + its own sheath (yamato: one model), waist or back.
        if (isResurrectionBlade(slot0)) {
            renderResurrectionBlade(entitypatch, player, slot0, postStack, buffer, packedLight, poses, humanoidArmature,
                    itemRenderer);
            return;
        }

        if (isWakizashi(slot0)) {
            renderWakizashi(slot0, true, postStack, buffer, packedLight, poses, humanoidArmature, itemRenderer);
            return;
        }
        if (isHandOfMalenia(slot0)) {
            renderHandOfMalenia(slot0, postStack, buffer, packedLight, poses, humanoidArmature, itemRenderer);
            return;
        }

        // Satsujin (WoM, UCHIGATANA category but not Epic Fight's UchigatanaItem): blade + its own scabbard, waist or back.
        if (isSatsujin(slot0)) {
            renderSatsujin(entitypatch, player, slot0, postStack, buffer, packedLight, poses, humanoidArmature,
                    itemRenderer);
            return;
        }

        // SWORD: idle slot0 sword (not currently held) always shows at the
        // right position — evacuation only applies to the actually-HELD
        // competing sword (see redirectMainHandRenderItemInHand), never to
        // slot0's own idle display.
        if (category == CapabilityItem.WeaponCategories.SWORD) {
            boolean useWaist = swordAtWaist(slot0);
            OpenMatrix4f baseMatrix;
            if (useWaist) {
                baseMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            } else {
                RenderItemBase swordRenderer = rendererFor(slot0);
                if (swordRenderer == null) return;
                baseMatrix = leftSide
                        ? resolveChestCorrectionViaOffHand(swordRenderer, entitypatch, humanoidArmature, poses)
                        : resolveChestCorrectionViaMainHand(swordRenderer, entitypatch, humanoidArmature, poses);
            }
            String swordKey = leftSide
                    ? (useWaist ? "sword_offhand" : "sword_offhand_back")
                    : (useWaist ? "sword" : "sword_back");
            renderSwordBody(swordKey, slot0, baseMatrix,
                    postStack, buffer, packedLight, itemRenderer, player, itemHitboxTag(slot0, null));
            return;
        }

        // LONGSWORD: exact duplicate of the SWORD idle branch above.
        if (category == CapabilityItem.WeaponCategories.LONGSWORD) {
            boolean useWaist = longswordAtWaist(slot0);
            OpenMatrix4f baseMatrix;
            if (useWaist) {
                baseMatrix = new OpenMatrix4f(poses[humanoidArmature.torso.getId()]);
            } else {
                RenderItemBase longswordRenderer = rendererFor(slot0);
                if (longswordRenderer == null) return;
                baseMatrix = leftSide
                        ? resolveChestCorrectionViaOffHand(longswordRenderer, entitypatch, humanoidArmature, poses)
                        : resolveChestCorrectionViaMainHand(longswordRenderer, entitypatch, humanoidArmature, poses);
            }
            String longswordKey = leftSide
                    ? (useWaist ? "longsword_offhand" : "longsword_offhand_back")
                    : (useWaist ? "longsword" : "longsword_back");
            renderSwordBody(longswordKey, slot0, baseMatrix,
                    postStack, buffer, packedLight, itemRenderer, player, itemHitboxTag(slot0, null));
            return;
        }

        if (category == CapabilityItem.WeaponCategories.GREATSWORD && leftSide && isMirrorableGreatsword(slot0)) {
            renderOffhandGreatsword(entitypatch, player, slot0, postStack, buffer, packedLight, poses, humanoidArmature,
                    itemRenderer);
            return;
        }

        // GREATSWORD WAIST mode: Torso bone + "greatsword_waist", same body
        // rendering as sword/longsword. BACK mode (default) falls through to
        // the generic Chest path below (with the "greatsword" nudge).
        if (category == CapabilityItem.WeaponCategories.GREATSWORD && Config.sheatheGreatswordAtWaist) {
            renderSwordBody("greatsword_waist", slot0,
                    new OpenMatrix4f(poses[humanoidArmature.torso.getId()]),
                    postStack, buffer, packedLight, itemRenderer, player, "greatsword");
            return;
        }

        RenderItemBase renderer = rendererFor(slot0);
        if (renderer == null) return;

        // Items without a dedicated item_skin JSON fall back to the "air" renderer
        // which has alwaysInHand=true. Skip them unless the category is whitelisted.
        boolean forceOverride = FORCE_SHEATH_CATEGORIES.contains(category);
        if (((RenderItemBaseAccessor) renderer).getAlwaysInHand() && !forceOverride) return;

        // UchigatanaItem (打刀) and TACHI (太刀) both use Torso bone (waist) with manual
        // offsets when their own per-category Config flag is true. When false
        // (BACK mode), skip this block and fall through to the chest-based path.
        boolean isKatana = slot0.getItem() instanceof UchigatanaItem;
        boolean isTachi = category == CapabilityItem.WeaponCategories.TACHI;
        // Back-only items (Nova) never take the tachi WAIST branch below, whatever Config.sheatheTachiAtWaist says.
        boolean isSheathedSword = isKatana || (isTachi && !isBackOnlyItem(slot0));
        // Native categories keep the sheath tied to this early-return chain
        // (only drawn while unheld). Non-native (Tachi) sheath rendering is
        // skipped here entirely — renderDetachedSheath already handled
        // it unconditionally at the top of this method.
        // Also requires the sheath allowlist: a body-only item (on the body
        // list but not the sheath list) draws just the blade, no sheath.
        boolean isNativeSheath = NATIVE_SHEATH_CATEGORIES.contains(category)
                && SheathAllowlist.isSheathAllowed(slot0);

        if (isSheathedSword && (isKatana ? katanaSetting(Config.sheatheUchigatanaAtWaist)
                : useWaistConfig(slot0, category))) {
            // No special-casing needed here for a competing held detached-sheath
            // weapon (tachi) during ladder-climbing: redirectMainHandRenderItemInHand
            // already moves that held item to the opposite mode in that case,
            // so it's never at this same Torso position — this idle render is
            // always safe to draw normally.
            if (isNativeSheath) {
                ensureKatanaSheathOffsetCached(renderer, entitypatch, humanoidArmature, poses);
            }

            String waistKey = isKatana
                    ? "uchigatana"
                    : resolveWaistOffsetKey(slot0, category, DETACHED_SHEATH_SPECS.get(category), entitypatch, humanoidArmature);
            TuneableOffset off = TuneableOffset.REGISTRY.get(waistKey);
            float tx   = off != null ? off.tx   : 0.0f;
            float ty   = off != null ? off.ty   : 0.0f;
            float tz   = off != null ? off.tz   : 0.0f;
            float rotX = off != null ? off.rotX : 0.0f;
            float rotY = off != null ? off.rotY : 0.0f;
            float rotZ = off != null ? off.rotZ : 0.0f;

            int torsoId = humanoidArmature.torso.getId();
            OpenMatrix4f torsoMatrix = new OpenMatrix4f(poses[torsoId]);
            torsoMatrix.translate(tx, ty, tz);

            // Apply blade transform to postStack once; sheath reuses it via inner push.
            postStack.pushPose();
            MathUtils.mulStack(postStack, torsoMatrix);
            postStack.mulPose(Axis.XP.rotationDegrees(rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(rotZ));

            // Blade body at blade transform
            applyCommonNudge(postStack, slot0);
            applyBodyModelNudge(postStack, slot0);
            ItemStack sheathed = isNativeSheath ? ReforgeUchigatana.sheathedModel(slot0) : ItemStack.EMPTY;
            if (!sheathed.isEmpty()) {
                ReforgeUchigatana.drawSheathed(player, sheathed, false, postStack, buffer, packedLight);
                postStack.popPose();
                return;
            }
            itemRenderer.renderStatic(slot0, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);

            // Sheath at bladeTransform × relativeSheathOffset (auto-derived from Chest
            // matrices) — native categories only; Tachi's sheath was already drawn
            // independently by renderDetachedSheath above.
            if (isNativeSheath) {
                ItemStack sheathStack = new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get());
                postStack.pushPose();
                MathUtils.mulStack(postStack, katanaSheathRelativeOffset);
                SheathCollisionSystem.checkAndPlaySound(player, "uchigatana", postStack);
                itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                        packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
                postStack.popPose();
            }

            postStack.popPose();
            return;
        }

        // When the Chest bone is already occupied, temporarily replace poses[chestId]
        // with a translated copy before computing correction matrices. Both items share
        // the same bone pose origin, so the whole group shifts as a unit.
        //
        // Detached-sheath categories (currently: Tachi) and Katana are
        // excluded: for those, the HELD item mode-switches instead (see
        // redirectMainHandRenderItemInHand), so this idle rendering always
        // stays at its normal, unshifted position.
        if (isChestAlreadyOccupied(entitypatch, humanoidArmature)
                && !DETACHED_SHEATH_SPECS.containsKey(category)
                && !isKatana) {
            OpenMatrix4f shifted = new OpenMatrix4f(originalChestPose);
            shifted.translate(OVERLAP_TX, OVERLAP_TY, OVERLAP_TZ);
            poses[chestId] = shifted;
        }

        // Compute the correction matrices for the chest bone. forceOverride
        // categories (FORCE_SHEATH_CATEGORIES: pickaxe/hoe/shovel) use the "air"
        // renderer with alwaysInHand=true, whose own getCorrectionMatrix()
        // ignores our chest-joint reroute below (alwaysInHand routes to the
        // tool/root joint instead — see RenderItemBase#getCorrectionMatrix) — so
        // for those, look up the Chest correction directly from the renderer's
        // mainhand maps and mulFront with poses[chestId] ourselves, replicating
        // what getCorrectionMatrix() would have done for a normal chest-routed
        // item. Non-forceOverride categories take the normal path: temporarily
        // route the hand joint to the Chest bone so getCorrectionMatrix picks up
        // the Chest correction transform from the renderer's maps.
        // getCorrectionMatrix() returns its internal transformHolder reference —
        // copy with new OpenMatrix4f(...) before the second call, or both
        // variables alias the same (last-written) matrix.
        OpenMatrix4f matrixMain;
        OpenMatrix4f matrixOff = null;

        if (forceOverride) {
            RenderItemBaseAccessor rendererAcc = (RenderItemBaseAccessor) renderer;
            String chestName = humanoidArmature.chest.getName();
            Map<String, OpenMatrix4f> perItemMap = rendererAcc.getMainhandCorrectionTransforms();
            Map<String, OpenMatrix4f> globalMap = RenderItemBaseAccessor.getGlobalMainhandItemTransforms();
            OpenMatrix4f correction = perItemMap.getOrDefault(chestName, globalMap.get(chestName));
            matrixMain = new OpenMatrix4f(correction);
            matrixMain.mulFront(poses[chestId]);
        } else {
            Joint savedMainJoint = entitypatch.getParentJointOfHand(InteractionHand.MAIN_HAND);
            entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, humanoidArmature.chest);
            matrixMain = new OpenMatrix4f(renderer.getCorrectionMatrix(
                    entitypatch, InteractionHand.MAIN_HAND, poses));
            entitypatch.setParentJointOfHand(InteractionHand.MAIN_HAND, savedMainJoint);
        }

        // Only native-sheath categories need matrixOff here — Tachi's sheath is
        // rendered independently by renderDetachedSheath.
        if (isNativeSheath) {
            Joint savedOffJoint = entitypatch.getParentJointOfHand(InteractionHand.OFF_HAND);
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, humanoidArmature.chest);
            matrixOff = new OpenMatrix4f(renderer.getCorrectionMatrix(
                    entitypatch, InteractionHand.OFF_HAND, poses));
            entitypatch.setParentJointOfHand(InteractionHand.OFF_HAND, savedOffJoint);
        }

        poses[chestId] = originalChestPose;
        matrixMain = withCommonBoneNudge(matrixMain, originalChestPose, slot0);

        if (isMoonless(slot0)) {
            renderMoonless(player, slot0, matrixMain, postStack, buffer, packedLight, poses, humanoidArmature, itemRenderer);
            return;
        }

        // ── Weapon body ────────────────────────────────────────────────────────
        postStack.pushPose();
        MathUtils.mulStack(postStack, matrixMain);
        if (isTachi) {
            // Confirmed BACK-mode correction, blade-only — the sheath (drawn
            // separately by renderDetachedSheath above) does not follow this.
            TuneableOffset backOff = TuneableOffset.REGISTRY.get("tachi_back");
            if (backOff != null) {
                postStack.translate(backOff.tx, backOff.ty, backOff.tz);
                postStack.mulPose(Axis.XP.rotationDegrees(backOff.rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(backOff.rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(backOff.rotZ));
            }
        }
        if (category == CapabilityItem.WeaponCategories.GREATSWORD) {
            // Small manual nudge on top of Epic Fight's native idle position.
            TuneableOffset gsOff = TuneableOffset.REGISTRY.get("greatsword");
            if (gsOff != null) {
                postStack.translate(gsOff.tx, gsOff.ty, gsOff.tz);
                postStack.mulPose(Axis.XP.rotationDegrees(gsOff.rotX));
                postStack.mulPose(Axis.YP.rotationDegrees(gsOff.rotY));
                postStack.mulPose(Axis.ZP.rotationDegrees(gsOff.rotZ));
            }
        }
        // Per-item nudge first, so the collision boxes below follow the weapon where it is actually drawn.
        applyItemBackNudge(postStack, slot0);
        // Block-collision/sound for the weapon body itself (greatsword BACK
        // mode and spear; greatsword WAIST is handled in its own branch above).
        // An item with its own hitbox profile ("<namespace>.<item id>") uses that instead of the category's.
        if (category == CapabilityItem.WeaponCategories.GREATSWORD) {
            SheathCollisionSystem.checkAndPlaySound(player, itemHitboxTag(slot0, "greatsword"), postStack);
        } else if (category == CapabilityItem.WeaponCategories.SPEAR) {
            SheathCollisionSystem.checkAndPlaySound(player, itemHitboxTag(slot0, "spear"), postStack);
        } else {
            // Any other category: only an item with its own profile (e.g. Nova) has a collision check.
            String ownTag = itemHitboxTag(slot0, null);
            if (ownTag != null) SheathCollisionSystem.checkAndPlaySound(player, ownTag, postStack);
        }
        if (isResurrectionGreatsword(slot0)) applyResurrectionGreatswordModelFix(postStack);
        applyBodyModelNudge(postStack, slot0);
        ItemStack sheathed = isNativeSheath ? ReforgeUchigatana.sheathedModel(slot0) : ItemStack.EMPTY;
        if (!sheathed.isEmpty()) {
            ReforgeUchigatana.drawSheathed(player, sheathed, true, postStack, buffer, packedLight);
            postStack.popPose();
            return;
        }
        itemRenderer.renderStatic(slot0, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();

        // ── Sheath icon (Uchigatana only) ───────────────────────────────────────
        // Tachi's sheath was already drawn independently by
        // renderDetachedSheath at the top of this method.
        if (isNativeSheath) {
            ItemStack sheathStack = new ItemStack(EpicFightItems.UCHIGATANA_SHEATH.get());
            postStack.pushPose();
            MathUtils.mulStack(postStack, matrixOff);
            SheathCollisionSystem.checkAndPlaySound(player, "uchigatana", postStack);
            itemRenderer.renderStatic(sheathStack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
            postStack.popPose();
        }
    }
}
