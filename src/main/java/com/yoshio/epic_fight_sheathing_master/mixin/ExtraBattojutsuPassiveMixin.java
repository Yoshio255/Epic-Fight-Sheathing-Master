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

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.world.capabilities.entitypatch.player.ServerPlayerPatch;
import yesman.epicfight.world.item.UchigatanaItem;

/**
 * BattojutsuPassiveMixin for EpicFight-Extra's copy of the passive (@Pseudo: skipped when that mod is not installed):
 * the passive now stays attached while something else is held, so its sheathing animation must not play then.
 */
@Pseudo
@Mixin(targets = "com.asanginxst.epicfightx.skills.weapon_passive.BattojutsuPassiveX", remap = false)
public abstract class ExtraBattojutsuPassiveMixin {

    @Redirect(
        method = "setConsumption",
        at = @At(
            value = "INVOKE",
            target = "Lyesman/epicfight/world/capabilities/entitypatch/player/ServerPlayerPatch;" +
                     "playAnimationSynchronized(Lyesman/epicfight/api/asset/AssetAccessor;F)V"
        ),
        remap = false,
        require = 0
    )
    private void efsm$sheathOnlyWhenHeld(ServerPlayerPatch executor, AssetAccessor<? extends StaticAnimation> animation, float transitionTimeModifier) {
        if (executor.getOriginal().getMainHandItem().getItem() instanceof UchigatanaItem) {
            executor.playAnimationSynchronized(animation, transitionTimeModifier);
        }
    }
}
