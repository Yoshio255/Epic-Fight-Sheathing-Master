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

import com.yoshio.epic_fight_sheathing_master.FirstPersonDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import yesman.epicfight.client.renderer.FirstPersonRenderer;

// Marks the time Epic Fight draws the first-person body: it runs the same held-item layer as in third person.
@Mixin(value = FirstPersonRenderer.class, remap = false)
public class FirstPersonRendererMixin {

    private static final String RENDER = "render(Lnet/minecraft/client/player/LocalPlayer;"
            + "Lyesman/epicfight/client/world/capabilites/entitypatch/player/LocalPlayerPatch;"
            + "Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;Lcom/mojang/blaze3d/vertex/PoseStack;IF)V";

    @Inject(method = RENDER, at = @At("HEAD"), remap = false)
    private void efsm$firstPersonStart(CallbackInfo ci) {
        FirstPersonDisplay.setRendering(true);
    }

    @Inject(method = RENDER, at = @At("RETURN"), remap = false)
    private void efsm$firstPersonEnd(CallbackInfo ci) {
        FirstPersonDisplay.setRendering(false);
    }
}
