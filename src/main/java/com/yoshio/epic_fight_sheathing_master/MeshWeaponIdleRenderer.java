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
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;
import yesman.epicfight.api.animation.AnimationClip;
import yesman.epicfight.api.animation.AnimationManager;
import yesman.epicfight.api.animation.Joint;
import yesman.epicfight.api.animation.Pose;
import yesman.epicfight.api.animation.types.StaticAnimation;
import yesman.epicfight.api.asset.AssetAccessor;
import yesman.epicfight.api.client.model.SkinnedMesh;
import yesman.epicfight.api.model.Armature;
import yesman.epicfight.api.utils.math.MathUtils;
import yesman.epicfight.api.utils.math.OpenMatrix4f;
import yesman.epicfight.api.utils.math.Vec3f;
import yesman.epicfight.client.ClientEngine;
import yesman.epicfight.client.renderer.patched.item.RenderItemBase;
import yesman.epicfight.model.armature.HumanoidArmature;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draws the 3D body of an idle (not held) weapon whose Epic Fight item
 * renderer is Epic Fight Avalon's {@code epic_fight_avalon:mesh_item}
 * (EpicFight Nightfall's weapons), at the waist or back.
 *
 * <h3>How it works</h3>
 * Such a weapon is a {@link SkinnedMesh} rigidly bound to the single joint
 * {@code Tool_R}. {@code SkinnedMesh.draw} computes each vertex as
 * {@code poses[joint] × joint.getToOrigin() × v} (the inverse bind matrix is
 * applied <em>inside</em> draw, the {@code poses} we pass are plain joint
 * world transforms), so replacing {@code poses[Tool_R]} for one draw call moves
 * the whole weapon. The replacement is built as
 * <pre>
 *   S_base · T(tx,ty,tz) · bindWorld(Tool_R) · R(rotX,rotY,rotZ) · scale
 * </pre>
 * where {@code S_base = poses[base] · toOrigin(base)} is the skinning matrix
 * of the waist (Torso) or back (Chest) joint and {@code bindWorld(Tool_R)} is
 * the inverse of Tool_R's {@code toOrigin}. A fixed default placement (left
 * hip / behind the back, see the WAIST_/BACK_ constants) is inserted between
 * the tuning translation and {@code bindWorld(Tool_R)}; without it the weapon
 * would sit at its bind-pose hand position, i.e. in the right hand.
 * Tuning translation is in the bone's frame, rotation pivots at the grip.
 *
 * <h3>No compile-time dependency on Avalon</h3>
 * The renderer is recognised by class name and its {@code mesh_main},
 * {@code texture} and {@code texture_l} fields are read by reflection (cached
 * per renderer instance). Any failure → nothing is drawn for that item and
 * one log line is written (once per item), the failure is remembered per
 * renderer and later frames skip the item without touching the mesh again.
 *
 * <p>Only item ids listed in {@link #TUNING_KEYS} are handled; every other
 * item falls through to the caller's normal behavior.
 */
public final class MeshWeaponIdleRenderer {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final String AVALON_MESH_RENDERER =
            "com.merlin204.avalon.entity.client.renderer.patch.item.RenderMeshItem";
    // EFN's own mesh renderer for its falchion-type weapons (crescent_moon): same idea as Avalon's
    // (a SkinnedMesh on Tool_R + a texture + a glow texture), only the field names differ.
    private static final String EFN_FALCHION_RENDERER = "com.hm.efn.client.renderer.RenderFalchion";
    // EFN's Yamato (Yamato DMC) renderer: same fields as the falchion's (mesh1_main = the Yamato IN ITS SHEATH, skinned to
    // Tool_L: the left hand holds the sheath), and Murasama's: mesh1 = the drawn blade (Tool_R) + a sheath
    // (Tool_L), mesh2 = the sheathed sword (Tool_L only). The idle display uses the sheathed mesh of each.
    private static final String EFN_YAMATO_RENDERER = "com.hm.efn.client.renderer.RenderYamato_DMC";
    private static final String EFN_MURASAMA_RENDERER = "com.hm.efn.client.renderer.RenderMurasama";
    // EFN's renderer of the Kusabimaru (楔丸): an Avalon animation item (own armature with the extra bones Sheath1 [child
    // of the Torso, at the left hip], Sheath2 + Mortal_Blade [Chest]); mesh1_sheath / mesh2_sheath = the sword IN its
    // sheath (every vertex on Sheath1), form 1 = Kusabimaru, form 2 = with the Mortal Blade (不死斬り, used when the
    // player has the MORTAL_BLADE skill: renderer.shouldUseMesh2).
    private static final String EFN_MORTALBLADE_RENDERER = "com.hm.efn.client.renderer.RenderMortalBlade";
    // Avalon's animation_item renderer (EFN thornwheel): the mesh is bound to the ITEM'S OWN armature
    // (Tool_R + a "wheel" joint...), Avalon only draws it while the item is held, from the animator.
    // For the idle display it is drawn here rigidly with that armature.
    private static final String AVALON_ANIMATION_RENDERER =
            "com.merlin204.avalon.entity.client.renderer.patch.item.RenderAnimationItem";
    // "Reforge the Sword Edge" (sword_edge_reforge) turns the Epic Fight / vanilla swords into 3D meshes (a SkinnedMesh with the
    // blade on Tool_R, and on Torso the scabbard (tachi, sword) or a back plate (dagger, longsword, greatsword)): its renderer
    // has the very fields of EFN's falchion (mesh1_main, mesh1Texture, mesh1TextureL). Everything about it is only done while
    // that mod is loaded (see reforgePrefix).
    private static final String REFORGE_MOD_ID = "sword_edge_reforge";
    private static final String REFORGE_MESH_RENDERER = "com.super_awesome_baby.sword_edge_reforge.client.renderer.RenderMeshItem";
    private static final Set<String> REFORGE_TIERS = Set.of("wooden", "stone", "iron", "golden", "diamond", "netherite");
    private static final Set<String> REFORGE_TYPES = Set.of("dagger", "greatsword", "longsword", "spear", "tachi");
    private static Boolean reforgeLoaded;

    /**
     * Supported item id → TuneableOffset key prefix. The WAIST (Torso) position
     * is {@code <prefix>}, the BACK (Chest) position is {@code <prefix>_back}
     * (both must exist in {@link TuneableOffset#REGISTRY}). First target:
     * air_tachi only; add further weapons here after checking them in game.
     */
    private static final Map<String, String> TUNING_KEYS = Map.ofEntries(
            Map.entry("efn:air_tachi", "efn.air_tachi"),
            Map.entry("efn:co_tachi", "efn.co_tachi"),
            Map.entry("efn:sword_of_pioneer", "efn.sword_of_pioneer"),
            Map.entry("efn:ruinsgreatsword", "efn.ruinsgreatsword"),
            Map.entry("efn:nf_shortsword", "efn.nf_shortsword"),
            Map.entry("efn:nf_shortsword_2", "efn.nf_shortsword_2"),
            Map.entry("efn:meen_spear", "efn.meen_spear"),
            Map.entry("efn:crescent_moon", "efn.crescent_moon"),
            Map.entry("efn:thornwheel", "efn.thornwheel"),
            Map.entry("efn:crimson_moon", "efn.crimson_moon"),
            // Exile Blade pair (R = exsiliumgladius, L = fire_exsiliumgladius): category SWORD in Epic Fight, so
            // like a vanilla sword the SIDE depends on the role (first idle weapon = right, off-hand / second
            // idle = left), not on the item. Both share one prefix (see SIDE_BY_ROLE).
            Map.entry("efn:exsiliumgladius", "efn.exsiliumgladius"),
            Map.entry("efn:fire_exsiliumgladius", "efn.exsiliumgladius"),
            // Ancient Sculk Twinblades: ONE item whose mesh holds two blades (right on Tool_R, left on Tool_L)
            Map.entry("efn:nf_dual_sword", "efn.nf_dual_sword"),
            // Warriors-BroadBlade: a 2.7-long blade drawn by Avalon's animation_item renderer with the item's own
            // armature (the swaying cord on the grip is bones a..h); drawn rigid, like the thornwheel
            Map.entry("efn:broadblade", "efn.broadblade"),
            // Unique weapons whose sheathed mesh is held in the LEFT hand (see LEFT_SHEATHED)
            Map.entry("efn:hf_murasama", "efn.hf_murasama"),
            Map.entry("efn:hf_blade", "efn.hf_blade"),
            Map.entry("efn:kusabimaru", "efn.kusabimaru"),
            Map.entry("efn:nf_claw", "efn.nf_claw"),
            Map.entry("efn:yamato_dmc_in_sheath", "efn.yamato_dmc_in_sheath"),
            Map.entry("efn:yamato_dmc4_in_sheath", "efn.yamato_dmc4_in_sheath")
    );

    /**
     * Weapons whose mesh has its own scabbard bound to the Torso joint (blade
     * and handle on Tool_R, scabbard on Torso, both in one mesh). Waist display =
     * the blade inserted into that scabbard (the scabbard stays where it is).
     * Back display ({@link Config#isMeshWeaponAtWaist} false) = the blade placed
     * like any Tool_R weapon, with the scabbard moved rigidly along so that the
     * tuned waist blade-in-scabbard relation is kept. Fit values are bind-pose
     * model space of the biped (+x right, +y up, -z forward), derived from the mesh.
     *
     * @param jx,jy,jz   point on the blade just in front of the guard that must
     *                   end up at the scabbard mouth
     * @param tx,ty,tz   the scabbard mouth
     * @param pitchDeg   tip-down pitch after turning the blade around to point backwards
     */
    private record ScabbardFit(float jx, float jy, float jz, float tx, float ty, float tz, float pitchDeg, float[] w, float[] tip,
                               float[] axes) {
        ScabbardFit(float jx, float jy, float jz, float tx, float ty, float tz, float pitchDeg) {
            this(jx, jy, jz, tx, ty, tz, pitchDeg, null, null, null);
        }

        /**
         * The whole blade-to-scabbard transform as a row-major 4x4 (bind-pose model space), the blade tip in that space and the
         * scabbard's axes (9 numbers: along it mouth -> tip, across its width, across its thickness), see REFORGE_FIT.
         */
        ScabbardFit(float[] w, float[] tip, float[] axes) {
            this(0f, 0f, 0f, 0f, 0f, 0f, 0f, w, tip, axes);
        }
    }

    private static final Map<String, ScabbardFit> SCABBARD_FIT = Map.of(
            // co_tachi: scabbard at x=-0.25 (left hip), mouth y=0.56 (raw, forward)
            // z=1.0, tip y=-1.19 z=0.5; blade axis x=0.39, rising 11.5 degrees,
            // scabbard falling 17 degrees → pitch 28.7. Raw (x,y,z) → model (x,z,-y).
            "efn.co_tachi", new ScabbardFit(0.39f, 0.92f, -0.60f, -0.25f, 0.97f, -0.58f, 28.7f),
            // sword_of_pioneer (a curved saber): same layout. Scabbard x=-0.29, mouth raw
            // y=0.45 z≈1.02, falling 25 degrees to the tip (y=-0.97, z=0.40); blade axis
            // x=0.38 rising ~7.5 degrees; the blade point at the guard (raw y=0.2, z=0.88)
            // goes to the mouth → pitch 32.5. Computed from the mesh, not yet tuned in game.
            "efn.sword_of_pioneer", new ScabbardFit(0.38f, 0.88f, -0.20f, -0.29f, 1.02f, -0.45f, 32.5f),
            // "Reforge the Sword Edge" tachi (iron mesh): scabbard at raw x=-0.275, mouth y=0.46 z=0.93, falling 16.8 degrees to
            // the tip (y=-1.06, z=0.50); the blade axis x=0.35 rises 11.5 degrees and its guard sits at raw y=0.20..0.25, so the
            // blade point in front of it is y=0.30 (z=0.844) -> pitch 28.3. Computed from the mesh, not yet tuned in game.
            "reforge.tachi", new ScabbardFit(0.35f, 0.844f, -0.30f, -0.275f, 0.93f, -0.46f, 28.3f),
            // sword: scabbard at x=-0.275, mouth y=0.29 z=0.94, falling 25.6 degrees to the tip (y=-0.71, z=0.43); blade rising
            // 5.8 degrees, guard at raw y=0.15..0.20, blade point y=0.25 (z=0.851) -> pitch 31.4.
            "reforge.sword", new ScabbardFit(0.355f, 0.851f, -0.25f, -0.275f, 0.94f, -0.29f, 31.4f)
    );

    // "Reforge the Sword Edge": one fit per weapon ("reforge.<type>.<tier>"), as the whole rigid transform that carries the blade
    // (Tool_R) into its own scabbard (Torso), both read from that weapon's mesh (every tier has its own shapes). The tachi and the
    // sword hang the scabbard at the hip; the longsword, greatsword and dagger have a flat scabbard slung across the back (mouth at
    // the upper end) which stays where the mesh puts it (the greatsword of wood and stone has none: carried the generic way):
    //  - the blade axis (from the guard's front face to the tip) is laid on the scabbard axis, the blade's curve on the scabbard's
    //    (a least-squares fit of the two centre lines, both rolls tried);
    //  - the guard's front face sits exactly on the scabbard's mouth plane (the blade is in to the root);
    //  - the tip ends inside the scabbard (the blade is 3-22 cm shorter than it, the netherite tachi most).
    // Only "reforge.<type>" (shared by the six tiers) is tuned in game, on top of this.
    private static final Map<String, ScabbardFit> REFORGE_FIT = Map.ofEntries(
            Map.entry("reforge.tachi.wooden", new ScabbardFit(new float[]{-1.0f, 0.00145f, 0.00091f, 0.07168f, 0.00171f, 0.89572f, 0.44461f, 0.31057f, -0.00017f, 0.44461f, -0.89573f, -1.10261f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34875f, 1.19956f, -1.73799f}, new float[]{-0.00024f, -0.21431f, 0.97677f, 0.00029f, 0.97677f, 0.21431f, -1.0f, 0.00033f, -0.00018f})),
            Map.entry("reforge.tachi.stone", new ScabbardFit(new float[]{-1.0f, 0.00108f, 0.00087f, 0.07181f, 0.00135f, 0.89534f, 0.44538f, 0.31881f, -0.0003f, 0.44538f, -0.89534f, -1.11562f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36211f, 1.19834f, -1.75613f}, new float[]{-0.00025f, -0.22088f, 0.9753f, 0.00034f, 0.9753f, 0.22088f, -1.0f, 0.00038f, -0.00017f})),
            Map.entry("reforge.tachi.iron", new ScabbardFit(new float[]{-1.0f, 0.00099f, 0.00043f, 0.0738f, 0.00108f, 0.90032f, 0.43522f, 0.27397f, 0.00004f, 0.43522f, -0.90032f, -1.04033f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36346f, 1.18371f, -1.73242f}, new float[]{-0.0002f, -0.23159f, 0.97281f, -0.00003f, 0.97281f, 0.23159f, -1.0f, 0.00002f, -0.0002f})),
            Map.entry("reforge.tachi.golden", new ScabbardFit(new float[]{-0.99999f, 0.00507f, 0.00083f, 0.06579f, 0.005f, 0.92326f, 0.38413f, 0.24446f, 0.00118f, 0.38413f, -0.92328f, -1.03187f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36278f, 1.08641f, -1.7651f}, new float[]{-0.00016f, -0.25551f, 0.96681f, -0.00013f, 0.96681f, 0.25551f, -1.0f, -0.00009f, -0.00019f})),
            Map.entry("reforge.tachi.diamond", new ScabbardFit(new float[]{-1.0f, 0.00153f, 0.00061f, 0.07015f, 0.00164f, 0.90164f, 0.43248f, 0.26987f, 0.00011f, 0.43248f, -0.90165f, -1.03888f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34504f, 1.19173f, -1.7185f}, new float[]{-0.00016f, -0.21607f, 0.97638f, 0.0f, 0.97638f, 0.21607f, -1.0f, 0.00004f, -0.00016f})),
            Map.entry("reforge.tachi.netherite", new ScabbardFit(new float[]{-1.0f, -0.0001f, -0.00179f, 0.06771f, -0.00089f, 0.89496f, 0.44615f, 0.29573f, 0.00155f, 0.44615f, -0.89496f, -1.07785f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36215f, 1.19384f, -1.73638f}, new float[]{-0.00006f, -0.24585f, 0.96931f, 0.0007f, 0.96931f, 0.24585f, -1.0f, 0.00069f, 0.00011f})),
            Map.entry("reforge.sword.wooden", new ScabbardFit(new float[]{-1.0f, -0.00067f, -0.00054f, 0.07397f, -0.00084f, 0.88738f, 0.46104f, 0.25505f, 0.00017f, 0.46104f, -0.88738f, -0.82174f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36228f, 0.93846f, -1.11098f}, new float[]{0.0f, -0.37842f, 0.92563f, 0.0f, 0.92563f, 0.37842f, -1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.sword.stone", new ScabbardFit(new float[]{-1.0f, 0.00048f, 0.00003f, 0.07399f, 0.00044f, 0.88245f, 0.4704f, 0.25525f, 0.0002f, 0.4704f, -0.88245f, -0.80553f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36207f, 0.9712f, -1.11058f}, new float[]{0.0f, -0.3784f, 0.92564f, 0.0f, 0.92564f, 0.3784f, -1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.sword.iron", new ScabbardFit(new float[]{-1.0f, 0.00001f, -0.00004f, 0.0756f, -0.00001f, 0.85007f, 0.52667f, 0.30539f, 0.00003f, 0.52667f, -0.85007f, -0.88599f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36277f, 0.94277f, -1.21247f}, new float[]{0.0f, -0.44194f, 0.89705f, 0.0f, 0.89705f, 0.44194f, -1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.sword.golden", new ScabbardFit(new float[]{-0.99996f, -0.00848f, -0.004f, 0.0761f, -0.00933f, 0.86083f, 0.50881f, 0.29137f, -0.00087f, 0.50883f, -0.86087f, -0.8723f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.33853f, 0.94347f, -1.18885f}, new float[]{-0.00069f, -0.42781f, 0.90387f, -0.00018f, 0.90387f, 0.42781f, -1.0f, 0.00013f, -0.0007f})),
            Map.entry("reforge.sword.diamond", new ScabbardFit(new float[]{1.0f, 0.00006f, -0.00036f, -0.63341f, 0.00015f, -0.96633f, 0.2573f, 1.78031f, -0.00033f, -0.2573f, -0.96633f, -0.23027f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36279f, 1.05627f, -1.20219f}, new float[]{0.00025f, -0.43829f, 0.89884f, -0.00005f, 0.89884f, 0.43829f, -1.0f, -0.00015f, 0.00021f})),
            Map.entry("reforge.sword.netherite", new ScabbardFit(new float[]{-0.99999f, 0.00396f, 0.00366f, 0.07299f, 0.00527f, 0.86201f, 0.50686f, 0.28679f, -0.00115f, 0.50687f, -0.86202f, -0.89555f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36283f, 1.03089f, -1.2256f}, new float[]{0.0f, -0.45659f, 0.88968f, 0.0f, 0.88968f, 0.45659f, -1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.longsword.wooden", new ScabbardFit(new float[]{-0.00006f, -0.72554f, 0.68818f, 1.34093f, -0.00031f, 0.68818f, 0.72554f, 1.17678f, -1.0f, -0.00017f, -0.00026f, 0.5318f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36015f, 0.9864f, -1.73934f}, new float[]{-0.74776f, -0.66397f, 0.0f, 0.66397f, -0.74776f, 0.0f, 0.0f, 0.0f, 1.0f})),
            Map.entry("reforge.longsword.stone", new ScabbardFit(new float[]{-0.00006f, -0.72992f, 0.68353f, 1.33945f, -0.00032f, 0.68353f, 0.72992f, 1.1792f, -1.0f, -0.00018f, -0.00027f, 0.53618f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36054f, 1.0211f, -1.73091f}, new float[]{-0.7463f, -0.66561f, 0.0f, -0.66561f, 0.7463f, 0.0f, 0.0f, 0.0f, -1.0f})),
            Map.entry("reforge.longsword.iron", new ScabbardFit(new float[]{0.0f, -0.72514f, 0.6886f, 1.35644f, 0.0f, 0.6886f, 0.72514f, 1.19103f, -1.0f, 0.0f, 0.0f, 0.52886f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34141f, 0.97893f, -1.75544f}, new float[]{-0.74958f, -0.66192f, 0.0f, -0.66192f, 0.74958f, 0.0f, 0.0f, 0.0f, -1.0f})),
            Map.entry("reforge.longsword.golden", new ScabbardFit(new float[]{0.00077f, -0.72291f, 0.69094f, 1.37867f, 0.00087f, 0.69094f, 0.72291f, 1.208f, -1.0f, 0.00004f, 0.00116f, 0.53262f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34425f, 0.9848f, -1.74454f}, new float[]{-0.74894f, -0.66263f, 0.0f, -0.66263f, 0.74894f, 0.0f, 0.0f, 0.0f, -1.0f})),
            Map.entry("reforge.longsword.diamond", new ScabbardFit(new float[]{1.0f, -0.00281f, -0.00112f, -0.60162f, -0.00231f, -0.94878f, 0.31593f, 1.84986f, -0.00195f, -0.31593f, -0.94878f, -0.41184f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34194f, 1.10506f, -1.7526f}, new float[]{0.00039f, -0.46696f, 0.88428f, 0.00151f, 0.88428f, 0.46696f, -1.0f, 0.00115f, 0.00106f})),
            Map.entry("reforge.longsword.netherite", new ScabbardFit(new float[]{-0.00001f, 0.60645f, 0.79512f, 0.3437f, -0.00036f, -0.79512f, 0.60645f, 2.49462f, 1.0f, -0.00028f, 0.00023f, -0.17935f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34262f, 0.99331f, -1.8157f}, new float[]{-0.74624f, -0.66568f, -0.00007f, 0.66568f, -0.74624f, -0.00005f, -0.00002f, -0.00008f, 1.0f})),
            Map.entry("reforge.greatsword.iron", new ScabbardFit(new float[]{0.00015f, -0.75221f, 0.65893f, 1.56543f, 0.00045f, 0.65893f, 0.75221f, 1.39714f, -1.0f, 0.00018f, 0.00044f, 0.51822f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.33975f, 1.03157f, -2.05574f}, new float[]{-0.72897f, -0.68455f, -0.00023f, 0.68455f, -0.72897f, -0.00002f, -0.00015f, -0.00017f, 1.0f})),
            Map.entry("reforge.greatsword.golden", new ScabbardFit(new float[]{-0.0032f, -0.75437f, 0.65644f, 1.4785f, 0.00336f, 0.65644f, 0.75437f, 1.31569f, -0.99999f, 0.00462f, 0.00044f, 0.51184f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.3409f, 1.03744f, -2.0525f}, new float[]{-0.72614f, -0.68755f, -0.00015f, -0.68755f, 0.72614f, -0.00001f, 0.00012f, 0.0001f, -1.0f})),
            Map.entry("reforge.greatsword.diamond", new ScabbardFit(new float[]{-0.00019f, 0.48901f, 0.87228f, 0.48102f, -0.00209f, -0.87228f, 0.48901f, 2.57405f, 1.0f, -0.00173f, 0.00119f, -0.17616f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34207f, 1.38073f, -1.96838f}, new float[]{-0.68299f, -0.73043f, -0.00074f, -0.73042f, 0.68299f, -0.00217f, 0.00209f, -0.00094f, -1.0f})),
            Map.entry("reforge.greatsword.netherite", new ScabbardFit(new float[]{0.00044f, -0.73857f, 0.67418f, 1.4858f, 0.00006f, 0.67418f, 0.73857f, 1.30747f, -1.0f, -0.00028f, 0.00034f, 0.52225f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.3425f, 1.01848f, -2.04685f}, new float[]{-0.73567f, -0.67734f, -0.00018f, -0.67734f, 0.73567f, -0.00025f, 0.0003f, -0.00006f, -1.0f})),
            Map.entry("reforge.dagger.wooden", new ScabbardFit(new float[]{-0.00025f, -0.46487f, 0.88538f, 0.89831f, -0.00143f, 0.88538f, 0.46487f, 0.42806f, -1.0f, -0.00115f, -0.00088f, 0.51892f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36562f, 0.90009f, -0.7731f}, new float[]{-0.92005f, -0.3918f, 0.0f, -0.3918f, 0.92005f, 0.0f, 0.0f, 0.0f, -1.0f})),
            Map.entry("reforge.dagger.stone", new ScabbardFit(new float[]{-0.00029f, -0.47191f, 0.88165f, 0.88298f, -0.00131f, 0.88165f, 0.47191f, 0.42176f, -1.0f, -0.00101f, -0.00087f, 0.51313f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.3642f, 0.93937f, -0.74764f}, new float[]{-0.91957f, -0.39293f, 0.0f, 0.39293f, -0.91957f, 0.0f, 0.0f, 0.0f, 1.0f})),
            Map.entry("reforge.dagger.iron", new ScabbardFit(new float[]{-0.00028f, -0.31127f, 0.95032f, 0.79699f, -0.001f, 0.95032f, 0.31127f, 0.25077f, -1.0f, -0.00086f, -0.00058f, 0.51668f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36628f, 0.93726f, -0.83038f}, new float[]{-0.93299f, -0.3599f, 0.00005f, -0.3599f, 0.93299f, 0.00029f, -0.00015f, 0.00025f, -1.0f})),
            Map.entry("reforge.dagger.golden", new ScabbardFit(new float[]{0.00027f, -0.46384f, 0.88592f, 0.8765f, 0.00094f, 0.88592f, 0.46384f, 0.41337f, -1.0f, 0.00071f, 0.00068f, 0.51695f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34749f, 0.91165f, -0.85086f}, new float[]{-0.92091f, -0.38977f, 0.00013f, 0.38977f, -0.92091f, 0.0f, 0.00012f, 0.00005f, 1.0f})),
            Map.entry("reforge.dagger.diamond", new ScabbardFit(new float[]{0.00051f, -0.50292f, 0.86433f, 0.93552f, 0.00325f, 0.86433f, 0.50292f, 0.43185f, -0.99999f, 0.00256f, 0.00207f, 0.51943f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.34803f, 0.99576f, -0.84562f}, new float[]{-0.92819f, -0.37211f, -0.00056f, 0.37211f, -0.92819f, -0.00005f, -0.0005f, -0.00026f, 1.0f})),
            Map.entry("reforge.dagger.netherite", new ScabbardFit(new float[]{0.00064f, -0.41652f, 0.90912f, 0.88935f, 0.00156f, 0.90912f, 0.41652f, 0.39588f, -1.0f, 0.00116f, 0.00123f, 0.51448f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{0.36491f, 0.91821f, -0.80051f}, new float[]{-0.91939f, -0.39335f, -0.00068f, -0.39335f, 0.91939f, -0.00004f, 0.00064f, 0.00023f, -1.0f})),
            Map.entry("reforge.sword.wooden_l", new ScabbardFit(new float[]{-1.0f, -0.00121f, -0.00065f, -0.09917f, -0.00136f, 0.9334f, 0.35885f, 0.15887f, 0.00017f, 0.35885f, -0.9334f, -0.80608f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.33792f, 0.96034f, -1.13476f}, new float[]{0.0f, -0.2593f, 0.9658f, 0.0f, 0.9658f, 0.2593f, 1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.sword.stone_l", new ScabbardFit(new float[]{-1.0f, 0.00076f, 0.00008f, -0.10067f, 0.00073f, 0.92595f, 0.37765f, 0.16368f, 0.00021f, 0.37765f, -0.92595f, -0.77611f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.33797f, 0.99719f, -1.11534f}, new float[]{0.0f, -0.26573f, 0.96405f, 0.0f, 0.96405f, 0.26573f, 1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.sword.iron_l", new ScabbardFit(new float[]{-1.0f, 0.00026f, 0.00006f, -0.08997f, 0.00027f, 0.93513f, 0.35431f, 0.15505f, 0.00004f, 0.35431f, -0.93513f, -0.77778f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.33837f, 0.94244f, -1.2125f}, new float[]{0.0f, -0.26242f, 0.96495f, 0.0f, 0.96495f, 0.26242f, 1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.sword.golden_l", new ScabbardFit(new float[]{-0.99988f, -0.01509f, -0.00465f, -0.07664f, -0.01577f, 0.93744f, 0.34779f, 0.16052f, -0.00089f, 0.34782f, -0.93756f, -0.80483f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.35443f, 0.93825f, -1.18903f}, new float[]{-0.00069f, -0.25995f, 0.96562f, -0.00018f, 0.96562f, 0.25995f, 1.0f, 0.0f, 0.00071f})),
            Map.entry("reforge.sword.diamond_l", new ScabbardFit(new float[]{1.0f, 0.00006f, -0.00032f, 0.60403f, 0.0001f, -0.99038f, 0.13838f, 1.74424f, -0.00031f, -0.13838f, -0.99038f, -0.37653f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.33763f, 1.04269f, -1.204f}, new float[]{0.00025f, -0.30959f, 0.95087f, -0.00005f, 0.95087f, 0.30959f, 1.0f, 0.00012f, -0.00023f})),
            Map.entry("reforge.sword.netherite_l", new ScabbardFit(new float[]{-0.99995f, 0.00966f, 0.00395f, -0.10265f, 0.01044f, 0.92646f, 0.37624f, 0.15829f, -0.00003f, 0.37626f, -0.92651f, -0.85565f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.34627f, 1.02991f, -1.22277f}, new float[]{0.0f, -0.3301f, 0.94395f, 0.0f, 0.94395f, 0.3301f, 1.0f, 0.0f, 0.0f})),
            Map.entry("reforge.dagger.wooden_l", new ScabbardFit(new float[]{0.10149f, 0.17937f, -0.97853f, -0.64337f, 0.0875f, 0.97819f, 0.18838f, 0.19901f, 0.99098f, -0.10474f, 0.08358f, 0.69272f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.35641f, 0.90852f, -0.76504f}, new float[]{0.99135f, -0.09388f, -0.09177f, 0.09359f, 0.99558f, -0.0074f, -0.09206f, 0.00125f, -0.99575f})),
            Map.entry("reforge.dagger.stone_l", new ScabbardFit(new float[]{0.10377f, 0.18186f, -0.97783f, -0.61012f, 0.03056f, 0.98209f, 0.18589f, 0.17261f, 0.99413f, -0.04917f, 0.09635f, 0.64198f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.35232f, 0.93939f, -0.73129f}, new float[]{0.99027f, -0.09725f, -0.09954f, 0.0969f, 0.99526f, -0.00833f, -0.09988f, 0.0014f, -0.995f})),
            Map.entry("reforge.dagger.iron_l", new ScabbardFit(new float[]{0.0597f, 0.0347f, -0.99761f, -0.52042f, -0.2297f, 0.97305f, 0.0201f, -0.03403f, 0.97143f, 0.22795f, 0.06606f, 0.37021f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.35376f, 0.93705f, -0.81986f}, new float[]{0.99388f, -0.06964f, -0.08574f, 0.06859f, 0.99753f, -0.01507f, -0.08657f, -0.00909f, -0.9962f})),
            Map.entry("reforge.dagger.golden_l", new ScabbardFit(new float[]{0.07935f, 0.1952f, -0.97755f, -0.64468f, 0.00072f, 0.98063f, 0.19587f, 0.16753f, 0.99685f, -0.01624f, 0.07768f, 0.61387f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.37186f, 0.91995f, -0.84773f}, new float[]{0.99079f, -0.1096f, -0.07951f, 0.10941f, 0.99397f, -0.00675f, -0.07978f, 0.00202f, -0.99681f})),
            Map.entry("reforge.dagger.diamond_l", new ScabbardFit(new float[]{0.08366f, 0.21805f, -0.97235f, -0.71287f, -0.04862f, 0.9755f, 0.21458f, 0.15651f, 0.99531f, 0.02932f, 0.09221f, 0.57755f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.3729f, 0.979f, -0.85489f}, new float[]{0.99189f, -0.09004f, -0.08967f, 0.08966f, 0.99594f, -0.00821f, -0.09004f, -0.00011f, -0.99594f})),
            Map.entry("reforge.dagger.netherite_l", new ScabbardFit(new float[]{0.08665f, 0.16232f, -0.98293f, -0.67365f, -0.1086f, 0.9823f, 0.15264f, 0.1076f, 0.9903f, 0.09352f, 0.10274f, 0.52109f, 0.0f, 0.0f, 0.0f, 1.0f}, new float[]{-0.354f, 0.93337f, -0.80991f}, new float[]{0.98985f, -0.10308f, -0.09786f, -0.10395f, -0.99457f, -0.00387f, 0.09693f, -0.014f, 0.99519f}))
    );

    // Default placement targets (bind-pose model space of Epic Fight's biped:
    // +x = character's right, +y = up, -z = forward; Torso joint at y=0.814,
    // Chest joint at y=1.114, body half-width 0.25, back surface at z=+0.125).
    // Shared by every Tool_R-bound mesh weapon; per-weapon tuning
    // (TuneableOffset) is applied on top. Derived from biped.json, not yet
    // verified in game — adjust here if all weapons are off the same way.
    private static final float WAIST_TARGET_X = -0.34f;
    private static final float WAIST_TARGET_Y = 0.86f;
    private static final float WAIST_TARGET_Z = -0.04f;
    private static final float WAIST_PITCH_DEG = 25.0f;   // blade tip lowered
    private static final float BACK_TARGET_X = 0.15f;
    private static final float BACK_TARGET_Y = 1.65f;
    private static final float BACK_TARGET_Z = 0.22f;
    private static final float BACK_TILT_DEG = 70.0f;     // blade angle from horizontal

    // Weapons carried at the RIGHT hip instead of the left one (short blades, dagger-like).
    private static final Set<String> RIGHT_HIP = Set.of("efn.nf_shortsword", "efn.nf_shortsword_2");
    // Weapons that go to the right (first) or the LEFT side like a vanilla sword, by role: the tryRender caller says
    // which. Left uses the "<key>_off" tuning keys (waist) / "<key>_back_off" (back) and the "<key>_off" hitbox tag.
    private static final Set<String> SIDE_BY_ROLE = Set.of("efn.exsiliumgladius");
    // Weapons carried exactly like Epic Fight carries a plain item on the Chest (its spear):
    // see tryRender. Back only, no config toggle.
    private static final Set<String> EF_STYLE = Set.of("efn.meen_spear", "efn.crescent_moon", "efn.thornwheel", "efn.crimson_moon");
    private static final Set<String> BACK_SCABBARD = Set.of("reforge.longsword", "reforge.greatsword", "reforge.dagger");
    private static final Set<String> BACK_ONLY = Set.of("efn.meen_spear", "efn.crescent_moon", "efn.thornwheel", "efn.crimson_moon");
    // Weapons whose own animations carry them at a fixed spot on the Chest (EFN's scythe: its
    // idle/sheathed animations keep Tool_R rigidly at this offset). Row-major 4x4 K = Chest⁻¹·Tool_R
    // of the animation (rotation + translation in the Chest frame), read from the animation files;
    // used instead of Epic Fight's plain-item carry, same tuning on top. See tryRender.
    private static final Map<String, float[]> ANIM_CARRY = Map.of(
            // scythe_idle_normal / scythe_sheathed (last frame): the same K at every frame
            "efn.crimson_moon", new float[]{
                    0.00843f, 0.92119f, -0.38904f, 0.14448f,
                    0.06831f, 0.38761f, 0.91929f, -0.09397f,
                    0.99763f, -0.03432f, -0.05965f, 0.38729f,
                    0f, 0f, 0f, 1f});

    static OpenMatrix4f fromRowMajor(float[] k) {
        OpenMatrix4f r = new OpenMatrix4f().setIdentity();
        // OpenMatrix4f fields are named m<column><row> (translation = m30, m31, m32)
        r.m00 = k[0];  r.m10 = k[1];  r.m20 = k[2];  r.m30 = k[3];
        r.m01 = k[4];  r.m11 = k[5];  r.m21 = k[6];  r.m31 = k[7];
        r.m02 = k[8];  r.m12 = k[9];  r.m22 = k[10]; r.m32 = k[11];
        r.m03 = k[12]; r.m13 = k[13]; r.m23 = k[14]; r.m33 = k[15];
        return r;
    }

    // Weapons whose collision shape is two straight chains of boxes (a bent shape such as a scythe):
    // the second chain is the profile registered under this extra tag, same frame as the first.
    private static final Map<String, String> EXTRA_HITBOX = Map.of("efn.crimson_moon", "efn.crimson_moon_blade");
    // Weapons with no back variant at all (always waist, no config toggle).
    private static final Set<String> WAIST_ONLY = Set.of("efn.nf_shortsword", "efn.nf_shortsword_2",
            "efn.hf_murasama", "efn.hf_blade", "efn.yamato_dmc_in_sheath", "efn.yamato_dmc4_in_sheath",
            "efn.kusabimaru", "efn.nf_claw");
    // Fist weapons that are WORN: drawn on both hands all the time (while in an idle slot and not held), not carried
    // anywhere. Their mesh is skinned to Hand_R / Hand_L and finger-claw bones under them; every joint of a side is
    // moved with the live skinning matrix of that hand, the finger bones posed by the given idle animation relative
    // to the hand. Value = that animation's key (null-safe: rigid when it can't be read). Tuning keys: "<key>" =
    // right hand, "<key>_l" = left hand (translation / rotation in the hand's frame).
    private static final Map<String, String> WORN_ITEMS = Map.of("efn.nf_claw", "efn:biped/nf_claw/nf_claw_idle");
    // Items drawn with their own armature whose idle animation fixes where the sheathed sword hangs (the Kusabimaru's
    // Sheath1 bone, a child of the Torso): the whole item is carried as the animation does, relative to the Torso:
    // final = S_torso(live) * T(tune) * R(tune) * A_ref^-1 * A_j (the sampled clip). Value = the clip's key. Waist only.
    private static final Map<String, String> ARMATURE_CARRY =
            Map.of("efn.kusabimaru", "efn:biped/sekiro/kusabimaru/kusabimaru_idle");
    // Sheathed swords whose mesh is skinned to Tool_L (the left hand holds the sheath) and whose own idle animation
    // carries them at the left hip. Row-major K = Torso^-1 * Tool_L of that animation (read from the animation files:
    // hf_murasama_idle_sheath, dmcyamato_idle; the same at every frame). Placement: poses[Torso] * T(tune) * K * R(tune),
    // drawn by replacing poses[Tool_L]; waist only. The tuning key is the item's own prefix.
    private static final float[] K_MURASAMA = {
            0.95895f, 0.14941f, 0.24104f, -0.32322f,
            -0.12884f, 0.98670f, -0.09907f, -0.03517f,
            -0.25264f, 0.06395f, 0.96544f, -0.02198f,
            0f, 0f, 0f, 1f};
    private static final float[] K_YAMATO = {
            0.89805f, -0.03411f, -0.43856f, -0.42880f,
            -0.19900f, -0.92063f, -0.33591f, -0.01076f,
            -0.39230f, 0.38894f, -0.83356f, 0.12053f,
            0f, 0f, 0f, 1f};
    private static final Map<String, float[]> LEFT_SHEATHED = Map.of(
            "efn.hf_murasama", K_MURASAMA,
            "efn.hf_blade", K_MURASAMA,   // hf_blade_idle_sheath: the identical matrix
            "efn.yamato_dmc_in_sheath", K_YAMATO,
            "efn.yamato_dmc4_in_sheath", K_YAMATO);
    // One item = two bare blades, the left one skinned to Tool_L, each placed on its own. Waist (config):
    // the hip placement with each blade's own tuning (both end up at the left hip). Back: the two cross
    // on the back (rearCrossPlacement). Tuning keys: "<key>" / "<key>_back" = right blade, "<key>_l" /
    // "<key>_back_l" = left blade; hitbox tags "<key>" (right) and "<key>_l" (left).
    private static final Set<String> DUAL_BLADE = Set.of("efn.nf_dual_sword");
    // Items drawn with their own armature whose extra bones (the broadblade's cord, bones a..h) only move because
    // the player's held-weapon animations carry keyframes for them. Stowed, no such animation plays, so the cord
    // would hang rigid; here one of those animations (an idle) is sampled on a loop and only the motion of the
    // extra bones relative to Tool_R is applied. Value = the animation's key.
    private static final Set<String> SWAY_FAILED = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> SWAY_CLIP = Map.of("efn.broadblade", "efn:biped/broadblade/broadblade_idle");
    // Back cross: the grip of each blade at the upper back on one side (model space), the blade running
    // down and across to the other side. The "left" slot is the mirror image, 0.06 further back; the
    // right-hand blade takes the left slot and vice versa (cross-draw).
    private static final float REAR_X = 0.14f;
    private static final float REAR_Y = 1.5f;
    private static final float REAR_Z = 0.2f;
    private static final float REAR_TILT_DEG = 60.0f;   // blade angle below horizontal

    /**
     * Tapered sheath drawn around a bare blade: an OBJ model of a display-only item
     * (generated by tools/make_nf_sheath_obj.js, one per blade length). Everything is
     * in the weapon's own Tool_R joint space (the frame of the collision boxes): the
     * sheath centre and the tilt about X (the blade rises towards its tip). Measured
     * from the meshes.
     *
     * @param cx,cy,cz  centre of the sheath
     * @param tiltDeg   rotation about X, positive = the tip end rises
     * @param item      the sheath's display item
     */
    private record SheathFit(float cx, float cy, float cz, float tiltDeg,
                             java.util.function.Supplier<Item> item) {}

    private static final Map<String, SheathFit> SHEATH_FIT = Map.of(
            // mouth at the guard (z -0.34), 0.08 past the tip (z -1.36)
            "efn.nf_shortsword", new SheathFit(0.0065f, 0.164f, -0.85f, 10.8f,
                    Epic_fight_sheathing_master.NF_SHORTSWORD_SHEATH::get),
            // same mouth/tip span as above; the long collar covers the thick ricasso (z -0.34..-0.46)
            "efn.nf_shortsword_2", new SheathFit(0.0045f, 0.170f, -0.85f, 10.3f,
                    Epic_fight_sheathing_master.NF_SHORTSWORD_2_SHEATH::get)
    );

    // mesh2 / texture2 / glow2: an optional second form of the same item (the Kusabimaru's 不死斬り), else null.
    // meshOff: the mesh of the OFF hand ("Reforge the Sword Edge": blade on Tool_L, scabbard at the other hip), else null.
    private record MeshData(AssetAccessor<?> mesh, ResourceLocation texture, ResourceLocation glow,
                            AssetAccessor<?> mesh2, ResourceLocation texture2, ResourceLocation glow2, AssetAccessor<?> meshOff) {}

    private static final Object FAILED = new Object();

    // Per renderer instance (item_skin reloads create new renderers → weak keys).
    // Value: MeshData or FAILED.
    private static final Map<RenderItemBase, Object> DATA =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Item, String> ID_PREFIX = new ConcurrentHashMap<>();
    private static final Set<String> LOGGED = Collections.synchronizedSet(new HashSet<>());

    private MeshWeaponIdleRenderer() {}

    /**
     * True when {@code renderer} draws the weapon as a real 3D mesh this class can reuse: Avalon's
     * {@code mesh_item} renderer or EFN's falchion renderer (matched by class name).
     */
    public static boolean isAvalonMeshRenderer(RenderItemBase renderer) {
        if (renderer == null) return false;
        String name = renderer.getClass().getName();
        return name.equals(AVALON_MESH_RENDERER) || name.equals(EFN_FALCHION_RENDERER) || name.equals(REFORGE_MESH_RENDERER)
                || name.equals(AVALON_ANIMATION_RENDERER)
                || name.equals(EFN_YAMATO_RENDERER) || name.equals(EFN_MURASAMA_RENDERER)
                || name.equals(EFN_MORTALBLADE_RENDERER);
    }

    /**
     * True while the MAIN-hand weapon of {@code entitypatch} is a supported mesh weapon that this class draws
     * stowed for a ladder climb (the same condition renderBypassed uses): Epic Fight has routed the tool bone
     * to the Chest and the item is allowlisted. Used to hide Avalon's own draw of a held animation_item weapon.
     */
    public static boolean drawsStowedForClimb(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> entitypatch) {
        try {
            net.minecraft.world.entity.LivingEntity living = entitypatch.getOriginal();
            if (living == null) return false;
            ItemStack stack = living.getMainHandItem();
            if (stack.isEmpty() || tuningPrefix(stack.getItem()) == null) return false;
            if (WORN_ITEMS.containsKey(tuningPrefix(stack.getItem()))) return false;
            if (!SheathAllowlist.isAllowed(stack)) return false;
            boolean toolsOnBack = entitypatch.getArmature() instanceof HumanoidArmature humanoid
                    && entitypatch.getParentJointOfHand(net.minecraft.world.InteractionHand.MAIN_HAND) == humanoid.chest;
            boolean result = climbingStowed(entitypatch, stack, toolsOnBack);
            logLadderState("avalon-draw", entitypatch, stack, result);
            return result;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Whether a held supported weapon must be shown stowed for a ladder climb: Epic Fight has attached the hands'
     * tool bones to the Chest (toolsOnBack), OR the weapon is one Avalon draws itself from the animation
     * (animation_item, e.g. the broadblade) and the player's current living motion is Epic Fight's CLIMB (the
     * ladder-climbing motion, not merely touching a ladder). For those Epic Fight's tool-bone switch does not
     * happen (measured in the log: the hands stay on Tool_R / Tool_L while climbing).
     */
    public static boolean climbingStowed(yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch,
                                         ItemStack stack, boolean toolsOnBack) {
        String wp = tuningPrefix(stack.getItem());
        if (wp != null && WORN_ITEMS.containsKey(wp)) return false;   // worn items stay on the hands
        if (toolsOnBack) return true;
        try {
            if (patch.getCurrentLivingMotion() != yesman.epicfight.api.animation.LivingMotions.CLIMB) return false;
            RenderItemBase r = ClientEngine.getInstance().renderEngine.getItemRenderer(stack);
            return r != null && usesItemArmature(r);
        } catch (Throwable t) {
            return false;
        }
    }

    private static final Map<String, String> LAST_LADDER_STATE = new ConcurrentHashMap<>();

    /**
     * Pose matrices for a WORN item (see WORN_ITEMS): for every joint of the item's armature, by NAME so that the
     * live armature (which Avalon swaps for another item's while that is held) never matters: a joint ending in _R
     * (or _R.nnn) follows the live Hand_R, one ending in _L the live Hand_L, with final = S_hand * T * R * rel_j,
     * S_hand = poses[hand] * toOrigin(hand) and rel_j the joint's motion in the sampled clip relative to the hand
     * (identity when there is no clip). Joints with no side get an identity skin. Null when the hands are missing.
     */
    private static OpenMatrix4f[] wornPoses(Armature item, Armature live, OpenMatrix4f[] poses, String prefix, String clipKey) {
        Joint handR = live.searchJointByName("Hand_R");
        Joint handL = live.searchJointByName("Hand_L");
        if (handR == null || handL == null || handR.getId() >= poses.length || handL.getId() >= poses.length) return null;
        OpenMatrix4f sR = handSkin(poses, handR, TuneableOffset.REGISTRY.get(prefix));
        OpenMatrix4f sL = handSkin(poses, handL, TuneableOffset.REGISTRY.get(prefix + "_l"));
        OpenMatrix4f[] relR = clipKey == null ? null : swayRelative(item, clipKey, "Hand_R");
        OpenMatrix4f[] relL = clipKey == null ? null : swayRelative(item, clipKey, "Hand_L");
        int n = item.getJointNumber();
        OpenMatrix4f[] out = new OpenMatrix4f[n];
        for (int j = 0; j < n; j++) {
            Joint jt = item.searchJointById(j);
            if (jt == null) {
                out[j] = new OpenMatrix4f().setIdentity();
                continue;
            }
            String name = jt.getName();
            OpenMatrix4f bw = new OpenMatrix4f(jt.getToOrigin());
            bw.invert();
            boolean right = name.matches(".*_R(\\..*)?");
            boolean left = name.matches(".*_L(\\..*)?");
            if (!right && !left) {
                out[j] = bw;   // identity skin
                continue;
            }
            OpenMatrix4f pj = new OpenMatrix4f(right ? sR : sL);
            OpenMatrix4f[] rel = right ? relR : relL;
            if (rel != null && j < rel.length && rel[j] != null) pj.mulBack(rel[j]);
            pj.mulBack(bw);
            out[j] = pj;
        }
        return out;
    }

    // S_hand = poses[hand] * toOrigin(hand), then the tuning (translation, rotation, scale) in the hand's frame.
    private static OpenMatrix4f handSkin(OpenMatrix4f[] poses, Joint hand, TuneableOffset off) {
        OpenMatrix4f s = new OpenMatrix4f(poses[hand.getId()]);
        s.mulBack(hand.getToOrigin());
        if (off != null) {
            s.translate(off.tx, off.ty, off.tz);
            s.rotateDeg(off.rotX, Vec3f.X_AXIS);
            s.rotateDeg(off.rotY, Vec3f.Y_AXIS);
            s.rotateDeg(off.rotZ, Vec3f.Z_AXIS);
            if (off.scale != 1.0f) s.scale(off.scale, off.scale, off.scale);
        }
        return s;
    }

    /** Renderers whose item draws with its own armature and is drawn by Avalon itself while held. */
    private static boolean usesItemArmature(RenderItemBase renderer) {
        String name = renderer.getClass().getName();
        return name.equals(AVALON_ANIMATION_RENDERER) || name.equals(EFN_MORTALBLADE_RENDERER);
    }

    /** The Kusabimaru's second form (Mortal Blade) when the player has that skill: EFN's own renderer decides. */
    private static boolean usesSecondForm(RenderItemBase renderer, Entity entity) {
        try {
            if (!renderer.getClass().getName().equals(EFN_MORTALBLADE_RENDERER)) return false;
            yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch =
                    yesman.epicfight.world.capabilities.EpicFightCapabilities.getEntityPatch(entity,
                            yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch.class);
            if (patch == null) return false;
            Object r = renderer.getClass().getMethod("shouldUseMesh2",
                    yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch.class).invoke(renderer, patch);
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Diagnostic for the ladder-climb handling: logs (INFO, only when the state changes) the joints Epic Fight
     * has the two hands attached to while a supported mesh weapon is in the main hand. Cheap; remove once the
     * ladder display of every weapon is confirmed.
     */
    public static void logLadderState(String where, yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch<?> patch,
                                      ItemStack stack, boolean result) {
        try {
            if (!(patch.getOriginal() instanceof net.minecraft.client.player.LocalPlayer)) return;
            Joint main = patch.getParentJointOfHand(net.minecraft.world.InteractionHand.MAIN_HAND);
            Joint off = patch.getParentJointOfHand(net.minecraft.world.InteractionHand.OFF_HAND);
            String state = where + " item=" + ForgeRegistries.ITEMS.getKey(stack.getItem())
                    + " mainJoint=" + (main == null ? "null" : main.getName())
                    + " offJoint=" + (off == null ? "null" : off.getName())
                    + " climbable=" + patch.getOriginal().onClimbable() + " motion=" + patch.getCurrentLivingMotion()
                    + " result=" + result;
            if (!state.equals(LAST_LADDER_STATE.put(where, state))) {
                LOGGER.debug("[efsm][ladder] {}", state);
            }
        } catch (Throwable ignored) {
            // diagnostics only
        }
    }

    /** TuneableOffset key prefix for this item, or null when it isn't a supported mesh weapon. */
    private static String tuningPrefix(Item item) {
        String cached = ID_PREFIX.get(item);
        if (cached == null) {
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
            String prefix = id == null ? null : TUNING_KEYS.get(id.toString());
            if (prefix == null && id != null) prefix = reforgePrefix(id);
            cached = prefix == null ? "" : prefix;
            ID_PREFIX.put(item, cached);
        }
        return cached.isEmpty() ? null : cached;
    }

    /** True when "Reforge the Sword Edge" is loaded (cached; false while the mod list is not available yet). */
    public static boolean reforgeInstalled() {
        if (reforgeLoaded == null) {
            net.minecraftforge.fml.ModList mods = net.minecraftforge.fml.ModList.get();
            if (mods == null) return false;
            reforgeLoaded = mods.isLoaded(REFORGE_MOD_ID);
        }
        return reforgeLoaded;
    }

    // The tuning prefix of a weapon whose mesh "Reforge the Sword Edge" provides (one prefix per type, the six tiers share it):
    // minecraft:<tier>_sword and epicfight:<tier>_<dagger|greatsword|longsword|spear|tachi> -> "reforge.<type>". Null (the item is
    // not ours) unless that mod is loaded: nothing of this happens without it.
    private static String reforgePrefix(ResourceLocation id) {
        if (!reforgeInstalled()) return null;
        String path = id.getPath();
        int u = path.indexOf('_');
        if (u <= 0) return null;
        String tier = path.substring(0, u), type = path.substring(u + 1);
        if (!REFORGE_TIERS.contains(tier)) return null;
        if (id.getNamespace().equals("minecraft") && type.equals("sword")) return "reforge.sword";
        if (id.getNamespace().equals("epicfight") && REFORGE_TYPES.contains(type)) return "reforge." + type;
        return null;
    }

    /** True for a weapon drawn as a "Reforge the Sword Edge" mesh: it has its own scabbard / back plate, no generic sheath. */
    public static boolean drawsOwnScabbard(Item item) {
        String prefix = tuningPrefix(item);
        return prefix != null && prefix.startsWith("reforge.");
    }

    // "reforge.<type>.<tier>" of a "Reforge the Sword Edge" weapon (its own fit and collision boxes), else null.
    private static String reforgeWeaponKey(Item item, String prefix) {
        if (prefix == null || !prefix.startsWith("reforge.")) return null;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
        if (id == null) return null;
        int u = id.getPath().indexOf('_');
        return u <= 0 ? null : prefix + "." + id.getPath().substring(0, u);
    }

    // The mesh of the diamond longsword hangs its scabbard at the hip (not as a flat plate on the back like the other longswords):
    // set to the BACK it is carried the tachi's way (blade placed on the back, the scabbard following it), its position from the key
    // "reforge.longsword.diamond_back" with "reforge.longsword_back" on top. At the waist it is handled like the other longswords.
    private static boolean hipScabbardSetToBack(Item item, String prefix) {
        return "reforge.longsword.diamond".equals(reforgeWeaponKey(item, prefix)) && !Config.isMeshWeaponAtWaist(prefix);
    }

    private static ScabbardFit scabbardFitOf(Item item, String prefix) {
        return scabbardFitOf(item, prefix, "");
    }

    // role "_l" = the off-hand mesh of a weapon that has one (see REFORGE_OFF_HAND), whose scabbard hangs at the other hip
    private static ScabbardFit scabbardFitOf(Item item, String prefix, String role) {
        String key = reforgeWeaponKey(item, prefix);
        ScabbardFit own = key == null ? null : REFORGE_FIT.get(key + role);
        return own != null ? own : role.isEmpty() ? SCABBARD_FIT.get(prefix) : null;
    }

    // The collision tag: that weapon's own boxes when it has some, else the shared one of its type.
    private static String hitboxTagOf(Item item, String prefix, String role) {
        String key = reforgeWeaponKey(item, prefix);
        if (key != null && "_l".equals(role)) key = key + role;
        return key != null && SheathHitboxProfile.REGISTRY.containsKey(key) ? key : prefix + role;
    }

    // The types of "Reforge the Sword Edge" with a second mesh for the OFF hand (mesh1_off, blade on Tool_L, scabbard at the right
    // hip): drawn for the second idle weapon / the off-hand weapon (dual wield). Keys of that one carry the suffix "_l".
    private static final Set<String> REFORGE_OFF_HAND = Set.of("reforge.sword", "reforge.dagger");

    private static void logOnce(String key, String message, Throwable t) {
        if (LOGGED.add(key)) {
            if (t != null) {
                LOGGER.warn("[efsm] mesh weapon idle display: {} ({})", message, t.toString());
            } else {
                LOGGER.warn("[efsm] mesh weapon idle display: {}", message);
            }
        }
    }

    // Where a flat back scabbard (longsword, greatsword, dagger) goes when it is set to the WAIST: the left hip, hung the way the
    // tachi's scabbard hangs (mouth at the front, tip to the back, flat side against the body). Axes: along it (mouth -> tip),
    // across its width, across its thickness, and the mouth (read from the iron tachi). The mouth, like the collision boxes the source
    // mouth is measured from, is in the TORSO JOINT's coordinates; the meshes (and so the transform) are in model space.
    private static final float[] HIP_AXES = {-0.0002f, -0.23159f, 0.97281f, -0.00003f, 0.97281f, 0.23159f, -1.0f, 0.00002f, -0.0002f};
    private static final float[] HIP_MOUTH = {-0.2794f, 0.0912f, -0.4473f};
    private static final float MOUTH_TO_FIRST_BOX = 0.12f;
    private static final float[] TORSO_ORIGIN = {0.0f, 0.814f, -0.001f};   // the biped's Torso joint in model space

    // True when this weapon's flat back scabbard is carried at the hip: the setting says waist (never the greatsword or the dagger).
    private static boolean hipCarried(String prefix, ScabbardFit scabbard) {
        return scabbard != null && scabbard.w() != null && scabbard.axes() != null && BACK_SCABBARD.contains(prefix)
                && Config.isMeshWeaponAtWaist(prefix);
    }

    // Rotation + translation taking the flat scabbard from where the mesh puts it (the back) to the hip (the left one; the right one for
    // the off-hand mesh, role "_l"), as a Torso-frame matrix (null when the weapon has no such scabbard or the boxes it is measured from
    // are missing). Both frames are (along, across the width, along x width), so the result is always a proper rotation.
    private static OpenMatrix4f hipTransform(Item item, String prefix, ScabbardFit sc, String role) {
        SheathHitboxProfile box = SheathHitboxProfile.REGISTRY.get(hitboxTagOf(item, prefix, role));
        if (box == null || sc.axes() == null) return null;
        float s = role.isEmpty() ? 1.0f : -1.0f;   // the right hip is the mirror image (x negated)
        float[] a = sc.axes();
        float[] mouth = {TORSO_ORIGIN[0] + box.offsetX - a[0] * MOUTH_TO_FIRST_BOX, TORSO_ORIGIN[1] + box.offsetY - a[1] * MOUTH_TO_FIRST_BOX,
                TORSO_ORIGIN[2] + box.offsetZ - a[2] * MOUTH_TO_FIRST_BOX};
        float[] src = frame(a[0], a[1], a[2], a[3], a[4], a[5]);
        // a flat plate's width axis was measured with either sign: take the same one for every weapon (thickness toward -z)
        if (src[8] > 0.5f) src = frame(a[0], a[1], a[2], -a[3], -a[4], -a[5]);
        float[] dst = frame(s * HIP_AXES[0], HIP_AXES[1], HIP_AXES[2], s * HIP_AXES[3], HIP_AXES[4], HIP_AXES[5]);
        // R = sum over the three axes of (target axis) x (own axis)^T: turns each own axis onto the hip one
        float[] r = new float[9];
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < 3; i++) {
                for (int j = 0; j < 3; j++) r[i * 3 + j] += dst[k * 3 + i] * src[k * 3 + j];
            }
        }
        float[] hipMouth = {TORSO_ORIGIN[0] + s * HIP_MOUTH[0], TORSO_ORIGIN[1] + HIP_MOUTH[1], TORSO_ORIGIN[2] + HIP_MOUTH[2]};
        float[] t = new float[3];
        for (int i = 0; i < 3; i++) {
            t[i] = hipMouth[i] - (r[i * 3] * mouth[0] + r[i * 3 + 1] * mouth[1] + r[i * 3 + 2] * mouth[2]);
        }
        return fromRowMajor(new float[]{r[0], r[1], r[2], t[0], r[3], r[4], r[5], t[1], r[6], r[7], r[8], t[2], 0f, 0f, 0f, 1f});
    }

    // An orthonormal frame (9 numbers: a, w and a x w) from the two vectors a and w (w made perpendicular to a).
    private static float[] frame(float ax, float ay, float az, float wx, float wy, float wz) {
        float la = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        ax /= la; ay /= la; az /= la;
        float d = wx * ax + wy * ay + wz * az;
        wx -= d * ax; wy -= d * ay; wz -= d * az;
        float lw = (float) Math.sqrt(wx * wx + wy * wy + wz * wz);
        wx /= lw; wy /= lw; wz /= lw;
        return new float[]{ax, ay, az, wx, wy, wz, ay * wz - az * wy, az * wx - ax * wz, ax * wy - ay * wx};
    }

    // Everything that moves blade AND scabbard together, in the Torso frame: the hip carry of a flat back scabbard (when it is set
    // to the waist), then the tunings "<type>_all" and (Reforge) that one weapon's own "<type>.<tier>_all". Null when nothing applies.
    // A flat back scabbard carried at the hip takes "<type>_waist_all" / "<type>.<tier>_waist_all" instead (its back state has the "_all" ones).
    // role "_l": the off-hand mesh of a weapon that has one, with its own keys ("..._all_l", "..._waist_all_l") and the right hip.
    private static OpenMatrix4f scabbardAll(Item item, String prefix, ScabbardFit sc, boolean hip, String role) {
        OpenMatrix4f all = null;
        String ownKey = reforgeWeaponKey(item, prefix);
        boolean hipNow = hip && hipCarried(prefix, sc);
        String suffix = (hipNow ? "_waist_all" : "_all") + role;
        // A flat back scabbard: its position keys ("<type>_back" on the back, "<type>" at the hip) move blade AND scabbard together too,
        // like the back keys of the tachi and the sword (the blade-in-scabbard fit is only touched by "<type>.<tier>").
        String positionKey = BACK_SCABBARD.contains(prefix) ? (hipNow ? prefix + role : prefix + "_back" + role) : null;
        for (String key : new String[]{positionKey, prefix + suffix, ownKey == null ? null : ownKey + suffix}) {
            TuneableOffset o = key == null ? null : TuneableOffset.REGISTRY.get(key);
            if (o == null) continue;
            if (all == null) all = new OpenMatrix4f().setIdentity();
            all.translate(o.tx, o.ty, o.tz);
            all.rotateDeg(o.rotX, Vec3f.X_AXIS);
            all.rotateDeg(o.rotY, Vec3f.Y_AXIS);
            all.rotateDeg(o.rotZ, Vec3f.Z_AXIS);
        }
        if (hip && hipCarried(prefix, sc)) {
            OpenMatrix4f h = hipTransform(item, prefix, sc, role);
            if (h != null) {
                if (all == null) all = new OpenMatrix4f().setIdentity();
                all.mulBack(h);
            }
        }
        return all;
    }

    /**
     * The poses to hand to the weapon's own renderer while it is HELD: the Torso pose (which that renderer draws the scabbard with)
     * is moved the way the stowed display moves blade AND scabbard together, i.e. by the tunings "_all" (or "_waist_all") and, for a
     * flat back scabbard set to the waist, to the hip. Not for a scabbard that follows the blade to the back (a hip scabbard
     * with the setting "back"); then, and when nothing applies, the very same array comes back.
     */
    public static OpenMatrix4f[] heldScabbardPoses(ItemStack stack, OpenMatrix4f[] poses, HumanoidArmature armature, boolean offHand) {
        try {
            String prefix = tuningPrefix(stack.getItem());
            if (prefix == null || !prefix.startsWith("reforge.")) return poses;
            // the off hand is drawn with the weapon's off-hand mesh when it has one (scabbard at the other hip), else not touched
            String role = offHand ? "_l" : "";
            if (offHand && !REFORGE_OFF_HAND.contains(prefix)) return poses;
            ScabbardFit sc = scabbardFitOf(stack.getItem(), prefix, role);
            if (sc == null || sc.w() == null) return poses;
            // the same states as in the stowed display: a flat back scabbard always counts as "waist" (it stays where the mesh puts it,
            // or goes to the hip), the others only when set to the waist
            boolean likeTachi = hipScabbardSetToBack(stack.getItem(), prefix);
            if (likeTachi || !BACK_SCABBARD.contains(prefix) && !Config.isMeshWeaponAtWaist(prefix)) {
                // set to the BACK: the scabbard is where it would be in the stowed display, travelling with the place of the blade
                // (back placement of the blade, then back to the tuned waist blade-in-scabbard relation)
                Joint blade = offHand ? armature.toolL : armature.toolR;
                OpenMatrix4f bind = new OpenMatrix4f(blade.getToOrigin());
                bind.invert();
                Vec3f grip = bind.toTranslationVector();
                String ownKey = reforgeWeaponKey(stack.getItem(), prefix);
                if (ownKey != null && offHand) ownKey += "_l";
                TuneableOffset ownTuning = ownKey != null ? TuneableOffset.REGISTRY.get(ownKey) : null;
                OpenMatrix4f m = new OpenMatrix4f(poses[armature.chest.getId()]);
                m.mulBack(armature.chest.getToOrigin());
                m.mulBack(placement(null, false, RIGHT_HIP.contains(prefix) || offHand, offHand,
                        TuneableOffset.REGISTRY.get((likeTachi ? ownKey : prefix) + "_back" + role),
                        likeTachi ? TuneableOffset.REGISTRY.get(prefix + "_back") : null, bind, grip));
                OpenMatrix4f pwInv = placement(sc, true, false, false, likeTachi ? null : TuneableOffset.REGISTRY.get(prefix + role),
                        ownTuning, bind, grip);
                pwInv.invert();
                OpenMatrix4f torsoBind = new OpenMatrix4f(armature.torso.getToOrigin());
                torsoBind.invert();
                m.mulBack(pwInv);
                m.mulBack(torsoBind);
                OpenMatrix4f[] out = poses.clone();
                out[armature.torso.getId()] = m;
                return out;
            }
            OpenMatrix4f all = scabbardAll(stack.getItem(), prefix, sc, true, role);
            if (all == null) return poses;
            OpenMatrix4f torsoBind = new OpenMatrix4f(armature.torso.getToOrigin());
            torsoBind.invert();
            OpenMatrix4f moved = new OpenMatrix4f(poses[armature.torso.getId()]);
            moved.mulBack(armature.torso.getToOrigin());
            moved.mulBack(all);
            moved.mulBack(torsoBind);
            OpenMatrix4f[] out = poses.clone();
            out[armature.torso.getId()] = moved;
            return out;
        } catch (Throwable t) {
            logOnce("held-scabbard", "held scabbard move failed; left where the mesh puts it", t);
            return poses;
        }
    }

    private static java.lang.reflect.Method reforgeUseMesh2;
    private static boolean reforgeUseMesh2Failed;

    /**
     * Draws a HELD "Reforge the Sword Edge" weapon the way its own renderer does, but with the Torso pose (the one its scabbard is
     * skinned to) moved by {@link #heldScabbardPoses}. That renderer ignores the poses it is handed (it takes them from the armature
     * itself), so they cannot be changed from outside; this draws the same mesh with the same textures from here.
     *
     * @return true when drawn; false when nothing is to be moved or anything is unusual (the second form of the mesh, a failure),
     *         then the caller draws the weapon the normal way.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static boolean drawHeldReforge(RenderItemBase renderer, ItemStack stack, yesman.epicfight.world.capabilities.entitypatch.LivingEntityPatch entitypatch,
                                          net.minecraft.world.InteractionHand hand, MultiBufferSource buffer, PoseStack postStack,
                                          int packedLight, float partialTicks) {
        try {
            if (!reforgeInstalled() || renderer == null || !renderer.getClass().getName().equals(REFORGE_MESH_RENDERER)) return false;
            if (!(entitypatch.getArmature() instanceof HumanoidArmature armature)) return false;
            boolean offHand = hand == net.minecraft.world.InteractionHand.OFF_HAND;
            Object data = DATA.get(renderer);
            if (data == null) {
                data = readRenderer(renderer, String.valueOf(ForgeRegistries.ITEMS.getKey(stack.getItem())));
                DATA.put(renderer, data);
            }
            if (!(data instanceof MeshData md)) return false;
            // the second form of the mesh (some animations): left to the renderer
            if (!reforgeUseMesh2Failed) {
                try {
                    if (reforgeUseMesh2 == null) {
                        reforgeUseMesh2 = renderer.getClass().getDeclaredMethod("isUseMesh2", yesman.epicfight.api.animation.types.DynamicAnimation.class);
                        reforgeUseMesh2.setAccessible(true);
                    }
                    Object player = entitypatch.getAnimator().getPlayerFor(null);
                    if (player instanceof yesman.epicfight.api.animation.AnimationPlayer p
                            && (boolean) reforgeUseMesh2.invoke(null, p.getAnimation().get())) return false;
                } catch (Throwable t) {
                    reforgeUseMesh2Failed = true;
                    logOnce("held-mesh2", "cannot ask for the second mesh form; held scabbard not moved", t);
                    return false;
                }
            } else {
                return false;
            }
            armature.setPose(entitypatch.getAnimator().getPose(partialTicks));
            OpenMatrix4f[] poses = armature.getPoseMatrices();
            OpenMatrix4f[] moved = heldScabbardPoses(stack, poses, armature, offHand);
            if (moved == poses) return false;
            AssetAccessor<?> accessor = offHand ? md.meshOff() : md.mesh();
            if (accessor == null || !(accessor.get() instanceof SkinnedMesh mesh)) return false;
            postStack.pushPose();
            try {
                if (!FirstPersonDisplay.hidden()) {
                    mesh.draw(postStack, buffer, RenderType.entityCutoutNoCull(md.texture()), packedLight,
                            1.0f, 1.0f, 1.0f, 1.0f, OverlayTexture.NO_OVERLAY, armature, moved);
                    if (md.glow() != null) {
                        mesh.draw(postStack, buffer, RenderType.entityTranslucentEmissive(md.glow()), packedLight,
                                1.0f, 1.0f, 1.0f, 0.9f, OverlayTexture.NO_OVERLAY, armature, moved);
                    }
                }
            } finally {
                postStack.popPose();
            }
            return true;
        } catch (Throwable t) {
            logOnce("held-reforge", "held Reforge draw failed; drawn the normal way", t);
            return false;
        }
    }

    /**
     * Draws the idle body of {@code stack} if it is a supported Avalon mesh
     * weapon.
     *
     * @return true when the item is handled by this class (whether or not
     *         anything could actually be drawn — on failure nothing is drawn
     *         and the caller must NOT fall back to the flat item icon); false
     *         when the item is not ours and the caller should proceed normally.
     */
    public static boolean tryRender(
            ItemStack stack, Entity entity, PoseStack postStack, MultiBufferSource buffer,
            int packedLight, OpenMatrix4f[] poses, HumanoidArmature armature,
            OpenMatrix4f chestPose, java.util.function.Supplier<OpenMatrix4f> efCarry, boolean leftSide,
            boolean climbing) {

        String prefix = tuningPrefix(stack.getItem());
        if (prefix == null) return false;
        // Role-based side (see SIDE_BY_ROLE): left = off-hand / second idle weapon.
        boolean byRole = SIDE_BY_ROLE.contains(prefix);
        boolean left = byRole && leftSide;
        // A "Reforge the Sword Edge" weapon that has an off-hand mesh (REFORGE_OFF_HAND): the second idle weapon / the off-hand weapon
        // is drawn with that mesh, on Tool_L, its scabbard at the other hip, all keys with the suffix "_l".
        boolean offMesh = leftSide && REFORGE_OFF_HAND.contains(prefix);
        String role = left ? "_off" : offMesh ? "_l" : "";
        // Waist (Torso) or back (Chest): per-weapon setting, see Config.isMeshWeaponAtWaist.
        ScabbardFit scabbard = scabbardFitOf(stack.getItem(), prefix, offMesh ? "_l" : "");
        boolean waist = !BACK_ONLY.contains(prefix) && (WAIST_ONLY.contains(prefix) || Config.isMeshWeaponAtWaist(prefix));
        // A back scabbard (longsword, greatsword, dagger of "Reforge the Sword Edge") stays where its mesh puts it: the blade is
        // inserted there whatever the waist/back setting says (that setting only moves a scabbard that hangs at the hip).
        boolean plateForced = false;
        boolean likeTachi = hipScabbardSetToBack(stack.getItem(), prefix);
        if (!waist && !likeTachi && scabbard != null && scabbard.w() != null && BACK_SCABBARD.contains(prefix)) {
            waist = true;
            plateForced = true;   // the "<type>_back" tuning key is the one that applies then
        }

        // Cheap, exception-free checks first.
        RenderItemBase renderer;
        try {
            renderer = ClientEngine.getInstance().renderEngine.getItemRenderer(stack);
        } catch (Throwable t) {
            logOnce("renderer-lookup", "renderer lookup failed; nothing drawn", t);
            return true;
        }
        if (!isAvalonMeshRenderer(renderer)) {
            logOnce(String.valueOf(ForgeRegistries.ITEMS.getKey(stack.getItem())),
                    "item is not rendered by Avalon's mesh_item (renderer="
                            + (renderer == null ? "null" : renderer.getClass().getName()) + "); nothing drawn", null);
            return true;
        }

        // A failure is remembered per renderer instance (FAILED): from then on
        // this returns immediately — no reflection, no mesh access, no exception —
        // until a resource reload creates a fresh renderer and thereby a retry.
        Object data = DATA.get(renderer);
        if (data == FAILED) return true;

        String itemKey = String.valueOf(ForgeRegistries.ITEMS.getKey(stack.getItem()));
        try {
            if (data == null) {
                data = readRenderer(renderer, itemKey);
                DATA.put(renderer, data);
                if (data == FAILED) return true;
            }
            MeshData md = (MeshData) data;

            boolean altForm = md.mesh2() != null && md.texture2() != null && usesSecondForm(renderer, entity);
            if (offMesh && md.meshOff() == null) return true;   // no off-hand mesh after all: nothing drawn rather than the main one twice
            Object meshObj = (offMesh ? md.meshOff() : altForm ? md.mesh2() : md.mesh()).get();
            ResourceLocation drawTexture = altForm ? md.texture2() : md.texture();
            ResourceLocation drawGlow = altForm ? md.glow2() : md.glow();
            if (!(meshObj instanceof SkinnedMesh mesh)) {
                logOnce(itemKey, itemKey + ": mesh_main did not resolve to a SkinnedMesh; nothing drawn", null);
                DATA.put(renderer, FAILED);
                return true;
            }

            // Waist mode while the weapon is stowed for a ladder climb: a weapon may have its own "<key>_ladder"
            // position for that (like Epic Fight's tachi, see the "tachi_ladder" key); else the usual waist one.
            String offKey = plateForced ? prefix + "_back" + role : waist ? prefix + role : prefix + "_back" + role;
            if (waist && climbing && TuneableOffset.REGISTRY.containsKey(prefix + "_ladder")) offKey = prefix + "_ladder";
            if (likeTachi) offKey = reforgeWeaponKey(stack.getItem(), prefix) + "_back";
            TuneableOffset off = TuneableOffset.REGISTRY.get(offKey);
            // a flat back scabbard: that key moves blade and scabbard together (see scabbardAll), not the blade inside the scabbard
            if (!likeTachi && scabbard != null && scabbard.w() != null && BACK_SCABBARD.contains(prefix)) off = null;
            // that one weapon's own extra tuning ("reforge.<type>.<tier>", on top of the shared one): for a weapon with a scabbard only
            // while it is carried by the scabbard, for one without (the wooden / stone greatsword) at the waist and on the back
            String ownKey = reforgeWeaponKey(stack.getItem(), prefix);
            if (ownKey != null && offMesh) ownKey += "_l";
            TuneableOffset ownTuning = ownKey != null ? TuneableOffset.REGISTRY.get(ownKey) : null;
            TuneableOffset own = waist || scabbard == null ? ownTuning : likeTachi ? TuneableOffset.REGISTRY.get(prefix + "_back") : null;
            Joint base = waist ? armature.torso : armature.chest;
            OpenMatrix4f basePose = waist ? poses[base.getId()] : chestPose;

            // bindWorld(Tool_R) = inverse(toOrigin(Tool_R))
            Joint blade = offMesh ? armature.toolL : armature.toolR;   // the bone the blade is skinned to
            OpenMatrix4f bind = new OpenMatrix4f(blade.getToOrigin());
            bind.invert();
            Vec3f grip = bind.toTranslationVector();

            // m = S_base · P, S_base = poses[base] · toOrigin(base)
            OpenMatrix4f m = new OpenMatrix4f(basePose);
            m.mulBack(base.getToOrigin());
            // Waist + own scabbard: an extra offset "<prefix>_all" moves blade AND
            // scabbard together (Torso frame), applied before the blade placement.
            OpenMatrix4f all = null;
            if (scabbard != null && waist) {
                all = scabbardAll(stack.getItem(), prefix, scabbard, !plateForced, offMesh ? "_l" : "");
                if (all != null) m.mulBack(all);
            }
            OpenMatrix4f mLeft = null;   // dual blades: pose of the second (Tool_L) blade
            float[] kLeft = LEFT_SHEATHED.get(prefix);   // sheathed sword on Tool_L (Yamato, Murasama)
            String wornClip = WORN_ITEMS.get(prefix);
            boolean worn = wornClip != null;
            if (worn && !Config.isMeshWeaponAtWaist(prefix)) return false;   // worn display switched off in the config
            String carryClip = ARMATURE_CARRY.get(prefix);
            boolean carryDirect = carryClip != null;   // F = m itself (no Tool_R substitution)
            OpenMatrix4f efStyle = null;
            if (EF_STYLE.contains(prefix)) {
                float[] animCarry = ANIM_CARRY.get(prefix);
                efStyle = animCarry != null ? fromRowMajor(animCarry) : efCarry != null ? efCarry.get() : null;
            }
            if (carryDirect) {
                // Whole item carried relative to the Torso (see ARMATURE_CARRY): m = S_torso * T(tune) * R(tune), the
                // tuning key is the item's own prefix (tx/ty/tz in the Torso frame, rotations around the Torso origin).
                m = new OpenMatrix4f(poses[armature.torso.getId()]);
                m.mulBack(armature.torso.getToOrigin());
                if (off != null) {
                    m.translate(off.tx, off.ty, off.tz);
                    m.rotateDeg(off.rotX, Vec3f.X_AXIS);
                    m.rotateDeg(off.rotY, Vec3f.Y_AXIS);
                    m.rotateDeg(off.rotZ, Vec3f.Z_AXIS);
                    if (off.scale != 1.0f) m.scale(off.scale, off.scale, off.scale);
                }
            } else if (efStyle != null) {
                // Carried the way Epic Fight carries a plain item on the Chest (its spear):
                // J = poses[Chest] · C_chest · C_tool⁻¹. Tuning: tx/ty/tz in the Chest
                // frame, rotX/Y/Z and scale around the grip.
                m = new OpenMatrix4f(chestPose);
                if (off != null) m.translate(off.tx, off.ty, off.tz);
                m.mulBack(efStyle);
                if (off != null) {
                    m.rotateDeg(off.rotX, Vec3f.X_AXIS);
                    m.rotateDeg(off.rotY, Vec3f.Y_AXIS);
                    m.rotateDeg(off.rotZ, Vec3f.Z_AXIS);
                    if (off.scale != 1.0f) m.scale(off.scale, off.scale, off.scale);
                }
            } else if (kLeft != null) {
                // The pose of the idle animation: the sheathed sword where the left hand holds it, relative to
                // the Torso. m replaces poses[Tool_L] (not Tool_R). Tuning: tx/ty/tz in the Torso frame,
                // rotX/Y/Z and scale around the grip.
                m = new OpenMatrix4f(poses[armature.torso.getId()]);
                if (off != null) m.translate(off.tx, off.ty, off.tz);
                m.mulBack(fromRowMajor(kLeft));
                if (off != null) {
                    m.rotateDeg(off.rotX, Vec3f.X_AXIS);
                    m.rotateDeg(off.rotY, Vec3f.Y_AXIS);
                    m.rotateDeg(off.rotZ, Vec3f.Z_AXIS);
                    if (off.scale != 1.0f) m.scale(off.scale, off.scale, off.scale);
                }
            } else if (DUAL_BLADE.contains(prefix)) {
                mLeft = new OpenMatrix4f(m);
                OpenMatrix4f bindL = new OpenMatrix4f(armature.toolL.getToOrigin());
                bindL.invert();
                Vec3f gripL = bindL.toTranslationVector();
                if (waist) {
                    // usual hip placement, one blade per hip (off = "<key>", the left one "<key>_l")
                    m.mulBack(placement(null, true, true, false, off, bind, grip));
                    mLeft.mulBack(placement(null, true, false, false, TuneableOffset.REGISTRY.get(prefix + "_l"), bindL, gripL));
                } else {
                    // crossed on the back, cross-draw style: each blade sits on the OPPOSITE side from its own
                    // hand, i.e. the right-hand blade (Tool_R, off = "<key>_back") takes the left slot and the
                    // left-hand blade (Tool_L, "<key>_back_l") the right slot.
                    m.mulBack(rearCrossPlacement(true, off, bind, grip));
                    mLeft.mulBack(rearCrossPlacement(false, TuneableOffset.REGISTRY.get(prefix + "_back_l"), bindL, gripL));
                }
            } else {
                m.mulBack(placement(waist ? scabbard : null, waist, byRole ? !left : RIGHT_HIP.contains(prefix) || offMesh, left || offMesh,
                        off, own, bind, grip));
            }

            // Items bound to their own armature (thornwheel): draw with that armature, every joint
            // moved by the same rigid transform F = m · bindWorld(Tool_R)⁻¹ (final = F for all joints).
            Armature drawArmature = armature;
            if (usesItemArmature(renderer)) {
                drawArmature = itemArmature(stack.getItem());
                if (drawArmature == null) {
                    logOnce(itemKey, itemKey + ": the item's own armature could not be read; nothing drawn", null);
                    DATA.put(renderer, FAILED);
                    return true;
                }
            }

            // Never write into the shared array — the layer's `poses` IS the
            // armature's own pose array, also used by the body draw.
            OpenMatrix4f[] drawPoses = poses.clone();
            drawPoses[(kLeft != null ? armature.toolL : blade).getId()] = m;
            if (mLeft != null) drawPoses[armature.toolL.getId()] = mLeft;
            OpenMatrix4f[] meshPoses = drawPoses;
            if (drawArmature != armature && !worn) {
                OpenMatrix4f f = new OpenMatrix4f(m);
                OpenMatrix4f bindInv = new OpenMatrix4f(bind);
                bindInv.invert();
                if (!carryDirect) f.mulBack(bindInv);
                int n = drawArmature.getJointNumber();
                meshPoses = new OpenMatrix4f[n];
                String swayKey = carryDirect ? carryClip : SWAY_CLIP.get(prefix);
                OpenMatrix4f[] sway = swayKey == null ? null
                        : swayRelative(drawArmature, swayKey, carryDirect ? "Torso" : "Tool_R");
                for (int j = 0; j < n; j++) {
                    Joint jt = drawArmature.searchJointById(j);
                    if (jt == null) {
                        meshPoses[j] = new OpenMatrix4f(f);
                        continue;
                    }
                    OpenMatrix4f bw = new OpenMatrix4f(jt.getToOrigin());
                    bw.invert();
                    OpenMatrix4f pj = new OpenMatrix4f(f);
                    // final = F · S_j · v (S_j = the joint's animated motion relative to Tool_R; identity when rigid)
                    if (sway != null && sway[j] != null) pj.mulBack(sway[j]);
                    pj.mulBack(bw);
                    meshPoses[j] = pj;
                }
            }
            if (worn && drawArmature != armature) {
                OpenMatrix4f[] wp = wornPoses(drawArmature, armature, poses, prefix, wornClip);
                if (wp == null) return true;   // nothing sensible to draw this frame
                meshPoses = wp;
            }

            if (all != null) {
                // Scabbard (Torso-bound) follows: S_t·All·bindWorld(Torso).
                OpenMatrix4f torsoBind = new OpenMatrix4f(armature.torso.getToOrigin());
                torsoBind.invert();
                OpenMatrix4f scabbardPose = new OpenMatrix4f(basePose);
                scabbardPose.mulBack(base.getToOrigin());
                scabbardPose.mulBack(all);
                scabbardPose.mulBack(torsoBind);
                drawPoses[armature.torso.getId()] = scabbardPose;
            }

            if (scabbard != null && !waist) {
                // Back carry of a blade + own scabbard: the scabbard (Torso-bound)
                // must travel with the blade. Waist state: blade = S_t·Pw·bind⁻¹,
                // scabbard = S_t. Back state: blade = S_c·Pb·bind⁻¹ (= m·bind⁻¹), so
                // the scabbard that keeps the tuned waist blade-in-scabbard relation
                // is S_c·Pb·Pw⁻¹ = m·Pw⁻¹ (model space); as a Torso pose matrix that
                // is m·Pw⁻¹·bindWorld(Torso).
                // (the scabbard relation is the tuned WAIST one, that weapon's own tuning included, whatever the back placement is)
                OpenMatrix4f pwInv = placement(scabbard, true, false, false,
                        likeTachi ? null : TuneableOffset.REGISTRY.get(prefix + (offMesh ? "_l" : "")), ownTuning, bind, grip);
                pwInv.invert();
                OpenMatrix4f torsoBind = new OpenMatrix4f(armature.torso.getToOrigin());
                torsoBind.invert();
                OpenMatrix4f scabbardPose = new OpenMatrix4f(m);
                scabbardPose.mulBack(pwInv);
                scabbardPose.mulBack(torsoBind);
                drawPoses[armature.torso.getId()] = scabbardPose;
            }

            postStack.pushPose();
            try {
                // NoCull: thin one-sided parts (the broadblade's cord) must show from both sides, like in the
                // held state (Avalon draws with entityTranslucent, which does not cull either).
                if (!FirstPersonDisplay.hidden()) {
                    mesh.draw(postStack, buffer, RenderType.entityCutoutNoCull(drawTexture), packedLight,
                            1.0f, 1.0f, 1.0f, 1.0f, OverlayTexture.NO_OVERLAY, drawArmature, meshPoses);
                    if (drawGlow != null) {
                        mesh.draw(postStack, buffer, RenderType.entityTranslucentEmissive(drawGlow), packedLight,
                                1.0f, 1.0f, 1.0f, 0.9f, OverlayTexture.NO_OVERLAY, drawArmature, meshPoses);
                    }
                }
            } finally {
                postStack.popPose();
            }

            // Collision clank: boxes chained along the blade in the weapon's own
            // frame (Tool_R joint space after the substitution above: the blade
            // runs along -z from the grip). Tune with /efsm hitbox <prefix> ...
            // Never allowed to mark the mesh as failed.
            if (entity != null && !worn) {
                try {
                    postStack.pushPose();
                    try {
                        // Blade weapons: Tool_R frame. Weapons with their own scabbard:
                        // the scabbard's (Torso) frame, so the boxes sit on the scabbard.
                        // Blades with a separate box sheath: the sheath's own frame.
                        SheathFit boxSheath = SHEATH_FIT.get(prefix);
                        if (boxSheath != null) applySheathFrame(postStack, boxSheath, prefix, m);
                        else if (carryDirect) {
                            // the hitbox frame of the sheathed sword = its Sheath1 bone
                            Joint sheathJoint = drawArmature.searchJointByName("Sheath1");
                            MathUtils.mulStack(postStack, sheathJoint != null && meshPoses[sheathJoint.getId()] != null
                                    ? meshPoses[sheathJoint.getId()] : m);
                        } else MathUtils.mulStack(postStack, scabbard != null ? drawPoses[armature.torso.getId()] : m);
                        SheathCollisionSystem.checkAndPlaySound(entity, hitboxTagOf(stack.getItem(), prefix, role), postStack);
                        String extra = EXTRA_HITBOX.get(prefix);
                        if (extra != null) SheathCollisionSystem.checkAndPlaySound(entity, extra, postStack);
                        if (mLeft != null) {
                            // second blade: its own frame and its own collision tag
                            postStack.popPose();
                            postStack.pushPose();
                            MathUtils.mulStack(postStack, mLeft);
                            SheathCollisionSystem.checkAndPlaySound(entity, prefix + "_l", postStack);
                        }
                    } finally {
                        postStack.popPose();
                    }
                } catch (Throwable t) {
                    logOnce(itemKey + "#collision", itemKey + ": collision check failed", t);
                }
            }

            // Optional box sheath around the blade. Never allowed to mark the mesh as failed.
            SheathFit sheathFit = SHEATH_FIT.get(prefix);
            if (sheathFit != null && SheathAllowlist.isOwnSheathAllowed(stack)) {
                try {
                    drawBoxSheath(sheathFit, prefix, m, postStack, buffer, packedLight);
                } catch (Throwable t) {
                    logOnce(itemKey + "#sheath", itemKey + ": drawing the sheath failed", t);
                }
            }
        } catch (Throwable t) {
            // Remember the failure so the next frames skip this item entirely.
            DATA.put(renderer, FAILED);
            logOnce(itemKey, itemKey + ": drawing failed; nothing drawn from now on", t);
        }
        return true;
    }

    /**
     * Moves {@code postStack} into the sheath's own frame (centre of the sheath, z along
     * its axis, +z = mouth): the weapon's joint space {@code m}, then the measured fit
     * plus the {@code <prefix>_sheath} tuning. Also the frame of the collision boxes.
     */
    private static void applySheathFrame(PoseStack postStack, SheathFit fit, String prefix, OpenMatrix4f m) {
        TuneableOffset t = TuneableOffset.REGISTRY.get(prefix + "_sheath");
        MathUtils.mulStack(postStack, m); // Tool_R joint space
        postStack.translate(fit.cx() + (t != null ? t.tx : 0f), fit.cy() + (t != null ? t.ty : 0f),
                fit.cz() + (t != null ? t.tz : 0f));
        postStack.mulPose(Axis.XP.rotationDegrees(fit.tiltDeg() + (t != null ? t.rotX : 0f)));
        if (t != null) {
            postStack.mulPose(Axis.YP.rotationDegrees(t.rotY));
            postStack.mulPose(Axis.ZP.rotationDegrees(t.rotZ));
            if (t.scale != 1.0f) postStack.scale(1.0f, 1.0f, t.scale);
        }
    }

    /**
     * The weapon is HELD (Avalon draws the blade in the hand): keep the EMPTY sheath at the
     * place where the weapon would be carried (waist/back as configured) and let it clank
     * against blocks. For weapons with a box sheath ({@link #SHEATH_FIT}) only.
     */
    public static void drawHeldSheath(ItemStack stack, Entity entity, PoseStack postStack,
                                      MultiBufferSource buffer, int packedLight, OpenMatrix4f[] poses,
                                      HumanoidArmature armature) {
        String prefix = tuningPrefix(stack.getItem());
        SheathFit fit = prefix == null ? null : SHEATH_FIT.get(prefix);
        if (fit == null || !SheathAllowlist.isOwnSheathAllowed(stack)) return;
        try {
            boolean waist = WAIST_ONLY.contains(prefix) || Config.isMeshWeaponAtWaist(prefix);
            TuneableOffset off = TuneableOffset.REGISTRY.get(waist ? prefix : prefix + "_back");
            Joint base = waist ? armature.torso : armature.chest;
            OpenMatrix4f bind = new OpenMatrix4f(armature.toolR.getToOrigin());
            bind.invert();
            Vec3f grip = bind.toTranslationVector();
            OpenMatrix4f m = new OpenMatrix4f(poses[base.getId()]);
            m.mulBack(base.getToOrigin());
            m.mulBack(placement(null, waist, RIGHT_HIP.contains(prefix), false, off, bind, grip));
            drawBoxSheath(fit, prefix, m, postStack, buffer, packedLight);
            if (entity != null) {
                postStack.pushPose();
                try {
                    applySheathFrame(postStack, fit, prefix, m);
                    SheathCollisionSystem.checkAndPlaySound(entity, prefix, postStack);
                } finally {
                    postStack.popPose();
                }
            }
        } catch (Throwable t) {
            logOnce(prefix + "#held-sheath", prefix + ": drawing the held-weapon sheath failed", t);
        }
    }

    /**
     * Draws the sheath in the weapon's joint space. {@code <prefix>_sheath} in
     * {@link TuneableOffset} adjusts it on top of the measured fit: tx/ty/tz move it
     * (joint space), rotX/Y/Z turn it around its centre (rotX = tilt change), scale
     * stretches it along the blade (1 = as modelled).
     */
    private static void drawBoxSheath(SheathFit fit, String prefix, OpenMatrix4f m, PoseStack postStack,
                                     MultiBufferSource buffer, int packedLight) {
        ItemStack sheath = new ItemStack(fit.item().get());
        postStack.pushPose();
        try {
            applySheathFrame(postStack, fit, prefix, m);
            Minecraft.getInstance().getItemRenderer().renderStatic(sheath, ItemDisplayContext.NONE,
                    packedLight, OverlayTexture.NO_OVERLAY, postStack, buffer, null, 0);
        } finally {
            postStack.popPose();
        }
    }

    /**
     * Collision check for the scabbard of a weapon with its own scabbard
     * ({@link #SCABBARD_FIT}) while the weapon is HELD: Avalon's renderer draws
     * the whole mesh itself and its Torso-bound scabbard sits at {@code poses[Torso]},
     * the same frame the idle display's boxes are defined in (the scabbard's own
     * pose), so the same profile applies. Nothing is drawn here.
     */
    public static void checkHeldScabbardCollision(
            ItemStack stack, Entity entity, PoseStack postStack,
            OpenMatrix4f[] poses, HumanoidArmature armature) {
        if (entity == null) return;
        String prefix = tuningPrefix(stack.getItem());
        if (prefix == null || scabbardFitOf(stack.getItem(), prefix) == null) return;
        try {
            postStack.pushPose();
            try {
                MathUtils.mulStack(postStack, poses[armature.torso.getId()]);
                SheathCollisionSystem.checkAndPlaySound(entity, hitboxTagOf(stack.getItem(), prefix, ""), postStack);
            } finally {
                postStack.popPose();
            }
        } catch (Throwable t) {
            logOnce(prefix + "#held-collision", prefix + ": held scabbard collision check failed", t);
        }
    }

    /**
     * P = T(tune) · D · bindWorld(Tool_R) · R(tune) · scale — everything between
     * the base joint's skinning matrix and the weapon. D = T(target) · Rot ·
     * T(-grip) in bind-pose model space (x: +right, y: up, -z: forward);
     * without it the mesh would sit exactly where the right hand is in the bind
     * pose (side of the body, blade pointing forward), i.e. "in the right hand".
     *
     * @param scabbard non-null → the waist fit of a blade inserted into the
     *                 mesh's own scabbard (waist only, {@code waist} must be true)
     */
    private static OpenMatrix4f placement(ScabbardFit scabbard, boolean waist, boolean rightHip, boolean leftBack,
                                          TuneableOffset off, OpenMatrix4f bind, Vec3f grip) {
        return placement(scabbard, waist, rightHip, leftBack, off, null, bind, grip);
    }

    // A tuning translation: plain model axes, except for a weapon with its own scabbard fit (REFORGE_FIT), where it is in the
    // scabbard's frame: tx across its width, ty across its thickness, tz ALONG it toward the tip (+ = pushed in deeper).
    private static void shift(OpenMatrix4f p, ScabbardFit sc, TuneableOffset o) {
        if (o == null) return;
        float[] a = sc != null && sc.w() != null ? sc.axes() : null;
        if (a == null) {
            p.translate(o.tx, o.ty, o.tz);
            return;
        }
        p.translate(o.tx * a[3] + o.ty * a[6] + o.tz * a[0],
                    o.tx * a[4] + o.ty * a[7] + o.tz * a[1],
                    o.tx * a[5] + o.ty * a[8] + o.tz * a[2]);
    }

    // extra: a second tuning on top of off (translation before the placement, rotation around the grip after), or null
    private static OpenMatrix4f placement(ScabbardFit scabbard, boolean waist, boolean rightHip, boolean leftBack,
                                          TuneableOffset off, TuneableOffset extra, OpenMatrix4f bind, Vec3f grip) {
        OpenMatrix4f p = new OpenMatrix4f().setIdentity();
        shift(p, scabbard, off);
        shift(p, scabbard, extra);
        if (scabbard != null) {
            if (scabbard.w() != null) {
                // the whole transform of that weapon's own mesh (REFORGE_FIT); the weapon's own extra rotation turns the blade
                // around its TIP (the tip stays in the scabbard, the hilt swings)
                p.mulBack(fromRowMajor(scabbard.w()));
                if (extra != null && scabbard.tip() != null) {
                    float[] t = scabbard.tip();
                    p.translate(t[0], t[1], t[2]);
                    p.rotateDeg(extra.rotX, Vec3f.X_AXIS);
                    p.rotateDeg(extra.rotY, Vec3f.Y_AXIS);
                    p.rotateDeg(extra.rotZ, Vec3f.Z_AXIS);
                    p.translate(-t[0], -t[1], -t[2]);
                }
            } else {
                // Blade turned around and inserted into the mesh's own Torso scabbard.
                p.translate(scabbard.tx(), scabbard.ty(), scabbard.tz());
                p.rotateDeg(scabbard.pitchDeg(), Vec3f.X_AXIS);
                p.rotateDeg(180.0f, Vec3f.Y_AXIS);
                p.translate(-scabbard.jx(), -scabbard.jy(), -scabbard.jz());
            }
        } else {
            if (waist) {
                // Left hip (right hip for RIGHT_HIP weapons), grip forward, blade pointing back and slightly down.
                p.translate(rightHip ? -WAIST_TARGET_X : WAIST_TARGET_X, WAIST_TARGET_Y, WAIST_TARGET_Z);
                p.rotateDeg(WAIST_PITCH_DEG, Vec3f.X_AXIS);
                p.rotateDeg(180.0f, Vec3f.Y_AXIS);
            } else {
                // Behind the back, grip at the upper right, blade running down to the left.
                // leftBack = the mirror image (grip at the upper left, blade down to the right):
                // x negated, rotations about Y and Z negated.
                p.translate(leftBack ? -BACK_TARGET_X : BACK_TARGET_X, BACK_TARGET_Y, BACK_TARGET_Z);
                p.rotateDeg(leftBack ? -BACK_TILT_DEG : BACK_TILT_DEG, Vec3f.Z_AXIS);
                p.rotateDeg(leftBack ? -90.0f : 90.0f, Vec3f.Y_AXIS);
            }
            p.translate(-grip.x, -grip.y, -grip.z);
        }
        p.mulBack(bind);
        if (off != null) {
            p.rotateDeg(off.rotX, Vec3f.X_AXIS);
            p.rotateDeg(off.rotY, Vec3f.Y_AXIS);
            p.rotateDeg(off.rotZ, Vec3f.Z_AXIS);
            if (off.scale != 1.0f) p.scale(off.scale, off.scale, off.scale);
        }
        if (extra != null && !(scabbard != null && scabbard.w() != null && scabbard.tip() != null)) {
            p.rotateDeg(extra.rotX, Vec3f.X_AXIS);
            p.rotateDeg(extra.rotY, Vec3f.Y_AXIS);
            p.rotateDeg(extra.rotZ, Vec3f.Z_AXIS);
        }
        return p;
    }

    /**
     * BACK placement of one blade of a dual-blade item (see DUAL_BLADE): grip at the upper back on its own
     * side, the blade running down and across to the other side (the left blade is the mirror image: x, and
     * the rotations about Y and Z, negated). Same structure as {@link #placement}: tune translation in the
     * Chest frame first, rotations around the grip last.
     *
     * @param bind  bindWorld of the blade's own tool joint (Tool_R for the right, Tool_L for the left)
     * @param grip  that joint's bind-pose position
     */
    private static OpenMatrix4f rearCrossPlacement(boolean leftBlade, TuneableOffset off,
                                                   OpenMatrix4f bind, Vec3f grip) {
        float s = leftBlade ? -1.0f : 1.0f;
        OpenMatrix4f p = new OpenMatrix4f().setIdentity();
        if (off != null) p.translate(off.tx, off.ty, off.tz);
        p.translate(s * REAR_X, REAR_Y, REAR_Z + (leftBlade ? 0.06f : 0.0f));
        p.rotateDeg(s * REAR_TILT_DEG, Vec3f.Z_AXIS);
        p.rotateDeg(s * 90.0f, Vec3f.Y_AXIS);
        p.translate(-grip.x, -grip.y, -grip.z);
        p.mulBack(bind);
        if (off != null) {
            p.rotateDeg(off.rotX, Vec3f.X_AXIS);
            p.rotateDeg(off.rotY, Vec3f.Y_AXIS);
            p.rotateDeg(off.rotZ, Vec3f.Z_AXIS);
            if (off.scale != 1.0f) p.scale(off.scale, off.scale, off.scale);
        }
        return p;
    }

    // Reads mesh_main / texture / texture_l from Avalon's RenderMeshItem by reflection.
    private static Object readRenderer(RenderItemBase renderer, String itemKey) {
        try {
            String cn = renderer.getClass().getName();
            if (cn.equals(EFN_MORTALBLADE_RENDERER)) {
                // the sword in its sheath, both forms (the sheath textures fall back to the main ones in EFN's constructor)
                Object m1 = readField(renderer, "mesh1_sheath");
                Object t1 = readField(renderer, "mesh1SheathTexture");
                Object g1 = readField(renderer, "mesh1SheathTextureL");
                Object m2 = readField(renderer, "mesh2_sheath");
                Object t2 = readField(renderer, "mesh2SheathTexture");
                Object g2 = readField(renderer, "mesh2SheathTextureL");
                if (!(m1 instanceof AssetAccessor<?> acc1) || !(t1 instanceof ResourceLocation tex1)) {
                    logOnce(itemKey, itemKey + ": the sheathed mesh or its texture is missing; nothing drawn", null);
                    return FAILED;
                }
                return new MeshData(acc1, tex1, g1 instanceof ResourceLocation r1 ? r1 : null,
                        m2 instanceof AssetAccessor<?> acc2 ? acc2 : null,
                        t2 instanceof ResourceLocation r2 ? r2 : null,
                        g2 instanceof ResourceLocation r3 ? r3 : null, null);
            }
            // falchion / Yamato: mesh1_*; Murasama: mesh2_* (its sheathed mesh); Avalon: mesh_main / mesh
            boolean numbered = cn.equals(EFN_FALCHION_RENDERER) || cn.equals(EFN_YAMATO_RENDERER)
                    || cn.equals(EFN_MURASAMA_RENDERER) || cn.equals(REFORGE_MESH_RENDERER);
            String n = cn.equals(EFN_MURASAMA_RENDERER) ? "2" : "1";
            boolean anim = cn.equals(AVALON_ANIMATION_RENDERER);
            Object mesh = readField(renderer, numbered ? "mesh" + n + "_main" : anim ? "mesh" : "mesh_main");
            Object texture = readField(renderer, numbered ? "mesh" + n + "Texture" : "texture");
            Object glow = readField(renderer, numbered ? "mesh" + n + "TextureL" : "texture_l");
            if (!(mesh instanceof AssetAccessor<?> accessor)) {
                logOnce(itemKey, itemKey + ": Avalon's mesh_main is missing or has an unexpected type; nothing drawn", null);
                return FAILED;
            }
            if (!(texture instanceof ResourceLocation tex)) {
                logOnce(itemKey, itemKey + ": Avalon's texture is missing; nothing drawn", null);
                return FAILED;
            }
            Object off = cn.equals(REFORGE_MESH_RENDERER) ? readField(renderer, "mesh1_off") : null;
            return new MeshData(accessor, tex, glow instanceof ResourceLocation g ? g : null, null, null, null,
                    off instanceof AssetAccessor<?> o ? o : null);
        } catch (Throwable t) {
            logOnce(itemKey, itemKey + ": could not read Avalon's renderer fields by reflection; nothing drawn", t);
            return FAILED;
        }
    }

    /**
     * Per joint of the item's own armature: S_j = A_R⁻¹ · A_j, where A_j = pose_j · toOrigin_j is the skinning
     * matrix of an animation sampled on a loop (SWAY_CLIP) and R = Tool_R. It is the motion of a joint (the cord)
     * seen from the tool, independent of where the player's body is in the clip. Null when the clip is not
     * available (the caller then draws rigid).
     */
    private static OpenMatrix4f[] swayRelative(Armature arm, String clipKey, String refJoint) {
        if (SWAY_FAILED.contains(clipKey)) return null;
        try {
            AssetAccessor<? extends StaticAnimation> accessor = AnimationManager.byKey(new ResourceLocation(clipKey));
            StaticAnimation anim = accessor == null ? null : accessor.get();
            if (anim == null) return null;
            AnimationClip clip = anim.getAnimationClip();
            if (clip == null || clip.getClipTime() <= 0.0f) return null;
            float t = (float) ((System.nanoTime() / 1.0e9) % clip.getClipTime());
            Pose pose = clip.getPoseInTime(t);
            arm.setPose(pose);
            OpenMatrix4f[] pm = arm.getPoseMatrices();
            Joint tool = arm.searchJointByName(refJoint);
            if (pm == null || tool == null) return null;
            OpenMatrix4f aRInv = new OpenMatrix4f(pm[tool.getId()]);
            aRInv.mulBack(tool.getToOrigin());
            aRInv.invert();
            int n = arm.getJointNumber();
            OpenMatrix4f[] out = new OpenMatrix4f[n];
            for (int j = 0; j < n; j++) {
                Joint jt = arm.searchJointById(j);
                if (jt == null || j >= pm.length || pm[j] == null) continue;
                OpenMatrix4f aj = new OpenMatrix4f(pm[j]);
                aj.mulBack(jt.getToOrigin());
                OpenMatrix4f s = new OpenMatrix4f(aRInv);
                s.mulBack(aj);
                out[j] = s;
            }
            return out;
        } catch (Throwable t) {
            SWAY_FAILED.add(clipKey);   // never retried: no exception per frame
            logOnce("sway-" + clipKey, "sampling the sway animation " + clipKey + " failed; drawn rigid", t);
            return null;
        }
    }

    // The armature an item draws its mesh with (IAvalonAnimationItem#getArmature, by reflection), or null.
    private static Armature itemArmature(Item item) {
        try {
            Object accessor = item.getClass().getMethod("getArmature").invoke(item);
            if (accessor instanceof AssetAccessor<?> a && a.get() instanceof Armature arm) return arm;
        } catch (Throwable t) {
            logOnce("item-armature", "reading the item's own armature failed", t);
        }
        return null;
    }

    private static Object readField(Object target, String name) throws ReflectiveOperationException {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }
}
