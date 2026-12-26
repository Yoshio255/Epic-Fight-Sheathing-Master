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

import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

// The "sheathed weapons in first person" setting. While Epic Fight draws the first-person body (FirstPersonRendererMixin)
// and the setting is off, this mod's body display is still run (positions, collision sounds) but its drawing is thrown
// away: vertex buffers go to DiscardingBufferSource, and the mesh weapons (compute shaders ignore the buffer) are skipped.
@OnlyIn(Dist.CLIENT)
public final class FirstPersonDisplay {
    private static boolean rendering = false;

    private FirstPersonDisplay() { }

    public static void setRendering(boolean value) {
        rendering = value;
    }

    public static boolean hidden() {
        // (the camera check: should a first-person render ever end in an exception, third person is still not affected)
        return rendering && !Config.firstPersonSheathDisplay
                && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }
}
