package net.block_thunder.client.hud;

import net.block_thunder.config.RadarStyle;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;

/** Cache the static dial independently of the moving contact layer.
 * The two layouts share the 152-unit contact scale. */
public final class ReceiverDial extends DisplayInk {
    private static VertexBuffer mesh;
    private static final Matrix4f transform=new Matrix4f();
    private static RadarStyle palette;
    private static boolean singleRing;
    private static double pixelWidth;
    private final VertexConsumer vertices;

    private ReceiverDial(GuiGraphics gui,VertexConsumer out) {
        super(gui);
        vertices=out;
    }

    @Override void quad(double ax,double ay,double bx,double by,double cx,double cy,double dx,double dy,int ink) {
        quad(vertices,transform,ax,ay,bx,by,cx,cy,dx,dy,ink);
    }

    public static void release() {
        if(mesh!=null) {
            mesh.close();
            mesh=null;
        }
    }

    // The preceding HUD pass has flushed its buffers. Bind only during this
    // draw and let Minecraft handle the shader, depth and blend state.
    static void draw(GuiGraphics gui,RadarStyle style,double pixel,boolean single) {
        var pose=gui.pose().last().pose();
        var type=RenderType.gui();
        boolean rebuild=mesh==null || singleRing!=single || palette!=style || pixelWidth!=pixel || !transform.equals(pose);
        if(mesh==null)mesh=new VertexBuffer(VertexBuffer.Usage.STATIC);
        mesh.bind();
        try {
            if(rebuild) {
                transform.set(pose);
                try(var data=new ByteBufferBuilder(128*1024)) {
                    var out=new BufferBuilder(data,type.mode(),type.format());
                    new ReceiverDial(gui,out).build(style,pixel,single);
                    mesh.upload(out.buildOrThrow());
                    singleRing=single;
                }
                palette=style;
                pixelWidth=pixel;
            }
            type.setupRenderState();
            try {
                mesh.drawWithShader(RenderSystem.getModelViewMatrix(),RenderSystem.getProjectionMatrix(),RenderSystem.getShader());
            } finally { type.clearRenderState(); }
        } finally {
            VertexBuffer.unbind();
            RenderSystem.enableDepthTest();
        }
    }

    private void build(RadarStyle style,double pixel,boolean single) {
        int ring=style.ring, tick=style==RadarStyle.GREEN?0x9c62ff64:0x61000000;
        double radius=single?152:202;
        circle(0,0,radius,radius,0x32000000);
        if(!single) {
            circle(0,0,202,Math.max(1.7,pixel),ring);
        } else if(style==RadarStyle.GREEN) {
            ring=0xff5fff63;
            tick=0xbc60ff67;
        }
        circle(0,0,152,Math.max(single?2:1.7,pixel),ring);
        double thin=Math.max(single?1:1.8,pixel);
        circle(0,0,23,thin,ring);
        line(-14,0,14,0,thin,single?tick:ring);
        line(0,-14,0,14,thin,single?tick:ring);
        for(int i=0;i<12;i++) {
            double x=Math.sin(i*Math.PI/6), y=Math.cos(i*Math.PI/6);
            if(!single)line(x*185,y*185,x*201,y*201,pixel,tick);
            line(x*139,y*139,x*151,y*151,pixel,tick);
        }
    }
}
