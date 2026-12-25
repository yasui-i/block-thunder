package net.block_thunder.client.hud;

import net.block_thunder.BlockThunder;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/** Sub-pixel HUD primitives, in the current pose's local coordinates. */
public class DisplayInk {
    final GuiGraphics g;
    DisplayInk(GuiGraphics gui) { g = gui; }

    public static ResourceLocation texture(String name) {
        return BlockThunder.id("textures/gui/" + name + ".png");
    }

    void push(double x, double y, float scale) {
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().scale(scale,scale,1);
    }

    void pop() { g.pose().popPose(); }

    void rect(double x, double y, double right, double bottom, int color) {
        quad(x,y,right,y,right,bottom,x,bottom,color);
    }

    // In the mixed instrument batch negative U selects an untextured line.
    static void solid(VertexConsumer out,Matrix4f pose,double x,double y,int tint) {
        out.addVertex(pose,(float)x,(float)y,0).setColor(tint).setUv(-1,0).setLight(0xf000f0);
    }

    void quad(double x1,double y1,double x2,double y2,double x3,double y3,double x4,double y4,int color) {
        quad(g.bufferSource().getBuffer(RenderType.gui()),g.pose().last().pose(),x1,y1,x2,y2,x3,y3,x4,y4,color);
    }

    static void quad(VertexConsumer out,Matrix4f p,double x1,double y1,double x2,double y2,
                     double x3,double y3,double x4,double y4,int color) {
        out.addVertex(p,(float)x1,(float)y1,0).setColor(color);
        out.addVertex(p,(float)x4,(float)y4,0).setColor(color);
        out.addVertex(p,(float)x3,(float)y3,0).setColor(color);
        out.addVertex(p,(float)x2,(float)y2,0).setColor(color);
    }

    void line(double x,double y,double endX,double endY,double thickness,int color) {
        double dx=endX-x, dy=endY-y, length=Math.sqrt(dx*dx+dy*dy);
        if (length < .001) return;
        double a=dy*thickness/(2*length), b=-dx*thickness/(2*length);
        quad(x+a,y+b,endX+a,endY+b,endX-a,endY-b,x-a,y-b,color);
    }

    void circle(double x,double y,double radius,double thickness,int color) {
        int n = Math.max(12,(int)Math.ceil(radius*3));
        double inner=Math.max(0,radius-thickness);
        double step=2*Math.PI/n, cos=Math.cos(step), sin=Math.sin(step);
        double u=1, v=0;
        for(int i=1;i<=n;i++) {
            double a=u*cos-v*sin, b=v*cos+u*sin;
            quad(x+u*radius,y+v*radius,x+a*radius,y+b*radius,x+a*inner,y+b*inner,x+u*inner,y+v*inner,color);
            u=a;
            v=b;
        }
    }

    void atlas(ResourceLocation texture, String alphabet, String text, double left, double top,
               int cellWidth,int cellHeight,int row,int color) {
        var v=g.bufferSource().getBuffer(RenderType.text(texture));
        var p=g.pose().last().pose();
        for(int i=0;i<text.length();i++) {
            int k=alphabet.indexOf(text.charAt(i));
            if(k<0) continue;
            float u=k/(float)alphabet.length(), u2=(k+1)/(float)alphabet.length(), t=row*.5f;
            float x=(float)left+15*i, y=(float)top;
            v.addVertex(p,x,y,0).setColor(color).setUv(u,t).setLight(0xf000f0);
            v.addVertex(p,x,y+cellHeight,0).setColor(color).setUv(u,t+.5f).setLight(0xf000f0);
            v.addVertex(p,x+cellWidth,y+cellHeight,0).setColor(color).setUv(u2,t+.5f).setLight(0xf000f0);
            v.addVertex(p,x+cellWidth,y,0).setColor(color).setUv(u2,t).setLight(0xf000f0);
        }
    }

    static int alpha(boolean memory,double time) {
        return memory ? (int)Math.round(255*(.6-.4*Math.cos(time%10*Math.PI/10))) : 255;
    }

    // HUD distances are non-negative and capped by VISUAL_RANGE. Cache only
    // displayed hundredths, never the moving contact or its actual distance.
    private static final String[] DISTANCES=new String[net.block_thunder.network.FlightNetwork.VISUAL_RANGE/10+1];
    static String visualDistance(double meters) {
        int n=(int)Math.round(meters*.1);
        String label=DISTANCES[n];
        if(label==null)DISTANCES[n]=label=hundredths(n)+" km";
        return label;
    }

    static String hundredths(long n) {
        return n/100+(n%100<10?".0":".")+n%100;
    }

    static String tenths(long n) {
        return n/10+"."+n%10;
    }
}
