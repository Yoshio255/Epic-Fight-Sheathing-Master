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
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import yesman.epicfight.api.utils.math.MathUtils;
import yesman.epicfight.api.utils.math.OpenMatrix4f;

/**
 * The stowed katana (epicfight:uchigatana) while "Reforge the Sword Edge" is installed. That mod replaces the models of the
 * blade and its sheath, and the two no longer lie along each other when placed the way Epic Fight's own pair is (the blade comes
 * out of the side of the sheath). It also has a model of the SHEATHED katana (handle and sheath in one,
 * epicfightx:uchigatana_sheath_alter); that one is drawn instead of the pair, laid where the blade would be.
 *
 * <p>Keys: "reforge.uchigatana" (waist) and "reforge.uchigatana_back" (back), on top of the usual katana position, in the blade's
 * own frame (y = along the blade, + toward the tip; rotations around the guard).
 */
public final class ReforgeUchigatana {

    private static final ResourceLocation KATANA = ResourceLocation.fromNamespaceAndPath("epicfight", "uchigatana");
    private static final ResourceLocation SHEATHED_ITEM = ResourceLocation.fromNamespaceAndPath("epicfightx", "uchigatana_sheath_alter");

    // Row-major transforms from a model's item space (vertex - 0.5) to the blade's, measured from the meshes themselves:
    // the sheathed model's handle and guard onto the blade's (within 2 mm) ...
    private static final float[] SHEATHED = {-0.99898f, 0.00059f, -0.04517f, -0.14338f, 0.00455f, -0.99350f, -0.11373f, 0.24821f,
            -0.04494f, -0.11382f, 0.99248f, 0.13659f, 0f, 0f, 0f, 1f};
    // ... and the empty sheath onto the same place as the sheath of that model.
    private static final float[] EMPTY_SHEATH = {-0.99878f, 0.00954f, -0.04847f, -0.08863f, 0.00356f, -0.96471f, -0.26330f, 0.23262f,
            -0.04927f, -0.26315f, 0.96350f, 0.00219f, 0f, 0f, 0f, 1f};

    private ReforgeUchigatana() {}

    /** The sheathed model to draw for this blade, or an empty stack when the normal blade and sheath apply. */
    public static ItemStack sheathedModel(ItemStack blade) {
        if (!MeshWeaponIdleRenderer.reforgeInstalled() || !KATANA.equals(ForgeRegistries.ITEMS.getKey(blade.getItem()))) {
            return ItemStack.EMPTY;
        }
        Item item = ForgeRegistries.ITEMS.getValue(SHEATHED_ITEM);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    /** Draws the sheathed katana; {@code postStack} is where the blade would be drawn. */
    public static void drawSheathed(Entity entity, ItemStack sheathed, boolean back, PoseStack postStack,
                                    MultiBufferSource buffer, int packedLight) {
        draw(entity, sheathed, SHEATHED, back, postStack, buffer, packedLight);
    }

    /**
     * Draws the empty sheath (the katana is in the hand) where the sheathed model has it; {@code postStack} is where the sheath
     * would normally be drawn, {@code sheathRelative} the blade-to-sheath offset that leads there.
     */
    public static void drawEmptySheath(Entity entity, ItemStack sheath, OpenMatrix4f sheathRelative, boolean back,
                                       PoseStack postStack, MultiBufferSource buffer, int packedLight) {
        OpenMatrix4f toBlade = new OpenMatrix4f(sheathRelative);
        toBlade.invert();
        postStack.pushPose();
        MathUtils.mulStack(postStack, toBlade);
        draw(entity, sheath, EMPTY_SHEATH, back, postStack, buffer, packedLight);
        postStack.popPose();
    }

    private static void draw(Entity entity, ItemStack stack, float[] fit, boolean back, PoseStack postStack,
                             MultiBufferSource buffer, int packedLight) {
        postStack.pushPose();
        TuneableOffset off = TuneableOffset.REGISTRY.get(back ? "reforge.uchigatana_back" : "reforge.uchigatana");
        if (off != null) {
            postStack.translate(off.tx, off.ty, off.tz);
            postStack.mulPose(Axis.XP.rotationDegrees(off.rotX));
            postStack.mulPose(Axis.YP.rotationDegrees(off.rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(off.rotZ));
        }
        SheathCollisionSystem.checkAndPlaySound(entity, "reforge.uchigatana", postStack);
        MathUtils.mulStack(postStack, MeshWeaponIdleRenderer.fromRowMajor(fit));
        Minecraft.getInstance().getItemRenderer().renderStatic(stack, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        postStack.popPose();
    }
}
