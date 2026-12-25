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

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/**
 * For drawing under a mirrored pose: a mirrored quad is wound the wrong way round (it would be culled, the model shown
 * inside out), so every quad's vertices are passed on in the reverse order. Quads only, which is what item models are.
 */
public final class MirroredBufferSource implements MultiBufferSource {

    private final MultiBufferSource target;

    public MirroredBufferSource(MultiBufferSource target) {
        this.target = target;
    }

    @Override
    public VertexConsumer getBuffer(RenderType type) {
        return new Reversed(target.getBuffer(type));
    }

    private static final class Vertex {
        double x, y, z;
        int r, g, b, a, overlayU, overlayV, lightU, lightV;
        float u, v, nx, ny, nz;
        boolean color, uv, overlay, light, normal;
    }

    private static final class Reversed implements VertexConsumer {
        private final VertexConsumer out;
        private final Vertex[] quad = {new Vertex(), new Vertex(), new Vertex(), new Vertex()};
        private int count = 0;

        private Reversed(VertexConsumer out) {
            this.out = out;
        }

        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            Vertex vertex = quad[count];
            vertex.x = x;
            vertex.y = y;
            vertex.z = z;
            return this;
        }

        @Override
        public VertexConsumer color(int r, int g, int b, int a) {
            Vertex vertex = quad[count];
            vertex.r = r;
            vertex.g = g;
            vertex.b = b;
            vertex.a = a;
            vertex.color = true;
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            Vertex vertex = quad[count];
            vertex.u = u;
            vertex.v = v;
            vertex.uv = true;
            return this;
        }

        @Override
        public VertexConsumer overlayCoords(int u, int v) {
            Vertex vertex = quad[count];
            vertex.overlayU = u;
            vertex.overlayV = v;
            vertex.overlay = true;
            return this;
        }

        @Override
        public VertexConsumer uv2(int u, int v) {
            Vertex vertex = quad[count];
            vertex.lightU = u;
            vertex.lightV = v;
            vertex.light = true;
            return this;
        }

        @Override
        public VertexConsumer normal(float x, float y, float z) {
            Vertex vertex = quad[count];
            vertex.nx = x;
            vertex.ny = y;
            vertex.nz = z;
            vertex.normal = true;
            return this;
        }

        @Override
        public void endVertex() {
            if (++count < 4) return;
            count = 0;
            for (int i : new int[]{0, 3, 2, 1}) {
                Vertex vertex = quad[i];
                out.vertex(vertex.x, vertex.y, vertex.z);
                if (vertex.color) out.color(vertex.r, vertex.g, vertex.b, vertex.a);
                if (vertex.uv) out.uv(vertex.u, vertex.v);
                if (vertex.overlay) out.overlayCoords(vertex.overlayU, vertex.overlayV);
                if (vertex.light) out.uv2(vertex.lightU, vertex.lightV);
                if (vertex.normal) out.normal(vertex.nx, vertex.ny, vertex.nz);
                out.endVertex();
            }
        }

        @Override
        public void defaultColor(int r, int g, int b, int a) {
            out.defaultColor(r, g, b, a);
        }

        @Override
        public void unsetDefaultColor() {
            out.unsetDefaultColor();
        }
    }
}
