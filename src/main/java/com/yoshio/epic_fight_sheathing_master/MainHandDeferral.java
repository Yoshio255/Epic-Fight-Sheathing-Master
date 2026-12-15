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
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch;

// Shared by the two @ModifyArg handlers of MainHandModifyArgMixin (the buffer and the pose stack of the same
// renderItemInHand call): the held item is drawn exactly once, by whichever handler runs first; the other only reads the result.
// Both run for every execution of the call, so the "pending" count always groups them.
public final class MainHandDeferral {
    private static int pending;   // handlers still to come after the one that drew
    private static boolean passedThrough = true;

    private MainHandDeferral() {
    }

    /** True when the original call must draw the item itself (untouched); false when this mod has drawn it already. */
    @SuppressWarnings("rawtypes")
    public static boolean passedThrough(MainHandHooks hooks, ItemStack stack, LivingEntityPatch entitypatch, InteractionHand hand,
                                        OpenMatrix4f[] poses, MultiBufferSource buffer, PoseStack postStack, int packedLight,
                                        float partialTicks) {
        if (pending > 0) {
            pending--;
            return passedThrough;
        }
        boolean result = true;
        try {
            result = hooks.efsm$mainHandDeferred(stack, entitypatch, hand, poses, buffer, postStack, packedLight, partialTicks);
        } finally {
            passedThrough = result;
            pending = 1;
        }
        return result;
    }

    /**
     * A pose stack that squeezes whatever the original call draws into a point. A mesh drawn by Epic Fight's compute shader goes
     * to the GPU directly and ignores the discarding buffer, so the original call must be made to draw nothing visible.
     */
    public static PoseStack vanishing() {
        PoseStack stack = new PoseStack();
        stack.scale(1.0e-5f, 1.0e-5f, 1.0e-5f);
        return stack;
    }
}
