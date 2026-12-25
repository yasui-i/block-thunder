package net.block_thunder.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/** Limit the local pilot's rendering to the seated body. Only intercept
 * entity quads for this single dispatcher call. The aircraft and rear
 * passenger use the original buffers, as do all exterior views. */
final class CockpitBody implements MultiBufferSource {
    private final MultiBufferSource source;
    private final Matrix4f seat;
    CockpitBody(MultiBufferSource source, Matrix4f model) {
        this.source=source;
        seat=new Matrix4f(model).invert();
    }
    @Override public VertexConsumer getBuffer(RenderType type) {
        VertexConsumer out=source.getBuffer(type);
        return !PilotRenderer.headHandled && type.mode()==VertexFormat.Mode.QUADS && type.format()==DefaultVertexFormat.NEW_ENTITY
            ? new BodyQuads(out,seat) : out;
    }

    private static final class BodyQuads implements VertexConsumer {
        final VertexConsumer target;
        final Matrix4f seat;
        final float[] vertices=new float[4*8];
        final int[] data=new int[4*3];
        int n;
        boolean head;
        BodyQuads(VertexConsumer target,Matrix4f seat) {this.target=target;this.seat=seat;}
        @Override public VertexConsumer addVertex(float x,float y,float z) {
            // Test in seat space so zoom, free look and inverted flight share a cut.
            float height=seat.m01()*x+seat.m11()*y+seat.m21()*z+seat.m31();
            head |= height>1.35f;
            vertices[n*8]=x; vertices[n*8+1]=y; vertices[n*8+2]=z;
            return this;
        }
        @Override public VertexConsumer setColor(int r,int g,int b,int a) {
            data[n*3]=a<<24|r<<16|g<<8|b;
            return this;
        }
        @Override public VertexConsumer setUv(float u,float v) {
            vertices[n*8+3]=u; vertices[n*8+4]=v;
            return this;
        }
        @Override public VertexConsumer setUv1(int u,int v) {data[n*3+1]=u|v<<16; return this;}
        @Override public VertexConsumer setUv2(int u,int v) {data[n*3+2]=u|v<<16; return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z) {
            vertices[n*8+5]=x; vertices[n*8+6]=y; vertices[n*8+7]=z;
            if(++n==4) {
                if(!head) for(int i=0;i<4;i++) {
                    int f=i*8,k=i*3;
                    target.addVertex(vertices[f],vertices[f+1],vertices[f+2],data[k],
                        vertices[f+3],vertices[f+4],data[k+1],data[k+2],
                        vertices[f+5],vertices[f+6],vertices[f+7]);
                }
                head=false;
                n=0;
            }
            return this;
        }
    }
}
