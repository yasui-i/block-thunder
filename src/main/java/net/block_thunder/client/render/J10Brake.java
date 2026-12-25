package net.block_thunder.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;
import net.minecraft.util.FastColor;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Four flush doors cut directly from the supplied J-10C skin. Model space is in blocks. */
final class J10Brake {
    private static final float FRONT=91f/16,BACK=101f/16;
    private static final int RED=0xffbc3b32, RIB=0xfff66c51, WELL=0xff872721;
    private final Door[] doors={new Door(),new Door(),new Door(),new Door()};
    private final List<Paint> fixed=new ArrayList<>();

    private record Paint(Face face,int tint) {
        void draw(PoseStack s,VertexConsumer out,int light,int color) {
            var p=s.last();
            int ink=tint==-1?color:FastColor.ARGB32.multiply(color,tint);
            face.a().put(p,out,light,ink);face.b().put(p,out,light,ink);
            face.c().put(p,out,light,ink);face.d().put(p,out,light,ink);
        }
    }

    private static Vertex marking(int side,float u,float v) {
        var p=new Vector3f(side*9.554f,33.20f-6.1f*v,101.51f+side*(.5f-u)*14.36f).div(16);
        return new Vertex(p,new Vector3f(side,0,0),(756+233*u)/1024,(580+99*v)/1024);
    }

    void cut(String bone,int i,List<Face> faces) {
        int slot;
        if(bone.equals("all4")) {
            if(i==3 || i==7) {
                int sign=i==3?1:-1;
                faces.clear();
                faces.add(new Face(marking(sign,0,0),marking(sign,1,0),marking(sign,1,1),marking(sign,0,1)));
                return;
            }
            if(i!=1 && i!=2)return;
            slot=i-1;
        } else if(bone.equals("all6") && (i==8 || i==9))slot=2;
        else if(bone.equals("all13") && (i==11 || i==8))slot=3;
        else return;

        // UV order differs on the ventral faces. Treat both as two
        // longitudinal edges, retaining the source normals and signed UVs.
        boolean top=slot<2;
        Face skin=faces.remove(top?4:5);
        Vertex a=top?skin.d():skin.a(), b=top?skin.c():skin.b();
        Vertex c=top?skin.b():skin.c(), d=top?skin.a():skin.d();
        Vertex l0=at(a,d,FRONT),l1=at(a,d,BACK),r0=at(b,c,FRONT),r1=at(b,c,BACK);
        faces.add(face(a,b,r0,l0,top));
        faces.add(face(l1,r1,c,d,top));
        var door=doors[slot];
        door.skin.add(new Paint(face(l0,r0,r1,l1,top),-1));
        Vector3f l=l0.point(),r=r0.point(),end=l1.point(),far=r1.point(),n=l0.normal();
        door.hinge(l,r,end,far,n);
        // Recess floor, return edges and underside are present at every angle.
        Vector3f[] corners={l,r,far,end},base=new Vector3f[4],inside=new Vector3f[4];
        for(int k=0;k<4;k++){
            base[k]=new Vector3f(corners[k]).fma(-.061f,n);
            inside[k]=new Vector3f(corners[k]).fma(-.013f,n);
        }
        quad(fixed,base[0],base[1],base[2],base[3],n,WELL);
        quad(door.skin,inside[0],inside[1],inside[2],inside[3],new Vector3f(n).negate(),RED);
        for(int k=0;k<4;k++) {
            int j=(k+1)%4;
            quad(fixed,corners[k],corners[j],base[j],base[k],n,RED);
            quad(door.skin,corners[k],corners[j],inside[j],inside[k],n,0xff999999);
        }
        for(int k=1;k<=3;k++){
            float t=k/4f;
            var p=new Vector3f(l).lerp(r,t).fma(-.018f,n);
            var q=new Vector3f(end).lerp(far,t).fma(-.018f,n);
            var w=new Vector3f(r).sub(l).normalize().mul(.0045f);
            strip(door.skin,p,q,w,n,RIB);
        }
    }

    private static Face face(Vertex a,Vertex b,Vertex c,Vertex d,boolean top) {
        return top?new Face(d,c,b,a):new Face(a,b,c,d);
    }
    private static Vertex at(Vertex a,Vertex b,float z) {
        float t=(z-a.point().z)/(b.point().z-a.point().z);
        return new Vertex(new Vector3f(a.point()).lerp(b.point(),t),a.normal(),
            a.u()+(b.u()-a.u())*t,a.v()+(b.v()-a.v())*t);
    }
    private static Vertex grey(Vector3f p,Vector3f n) {return new Vertex(p,n,472.5f/1024,82.5f/1024);}
    private static void quad(List<Paint> list,Vector3f a,Vector3f b,Vector3f c,Vector3f d,Vector3f n,int tint) {
        list.add(new Paint(new Face(grey(a,n),grey(b,n),grey(c,n),grey(d,n)),tint));
    }
    private static void strip(List<Paint> list,Vector3f a,Vector3f b,Vector3f w,Vector3f n,int tint) {
        quad(list,new Vector3f(a).sub(w),new Vector3f(a).add(w),new Vector3f(b).add(w),new Vector3f(b).sub(w),n,tint);
    }

    private static final class Door {
        final List<Paint> skin=new ArrayList<>();
        final Vector3f pivot=new Vector3f(),normal=new Vector3f(),mid=new Vector3f();
        Vector3f axis;
        int sections;
        void hinge(Vector3f l,Vector3f r,Vector3f end,Vector3f far,Vector3f n) {
            // Both facets of a lower door rotate as one rigid assembly.
            sections++;
            float weight=1f/sections;
            pivot.lerp(new Vector3f(l).lerp(r,.5f),weight);
            mid.lerp(new Vector3f(end).lerp(far,.5f),weight);
            normal.lerp(n,weight);
            axis=new Vector3f(-normal.y,normal.x,0).normalize();
        }
        void draw(PoseStack s,VertexConsumer out,int light,int color,float f) {
            if(sections==0)return;
            Quaternionf rotation=new Quaternionf().rotationAxis(f*1.20f,axis);
            s.pushPose();
            s.translate(pivot.x,pivot.y,pivot.z);
            s.mulPose(rotation);
            s.translate(-pivot.x,-pivot.y,-pivot.z);
            for(var p:skin)p.draw(s,out,light,color);
            s.popPose();
            if(f<.015f)return;
            Vector3f foot=new Vector3f(pivot).lerp(mid,.86f).fma(-.053f,normal);
            Vector3f tip=new Vector3f(mid).sub(pivot).mul(.60f).fma(-.018f,normal).rotate(rotation).add(pivot);
            Vector3f rod=new Vector3f(tip).sub(foot);
            Vector3f side=rod.cross(axis,new Vector3f()).normalize();
            var joint=new Vector3f(foot).lerp(tip,.58f);
            rod(s,out,light,color,foot,joint,side,.015f,0xff787878);
            rod(s,out,light,color,joint,tip,side,.009f,-1);
        }
        private void rod(PoseStack s,VertexConsumer out,int light,int color,Vector3f a,Vector3f b,
                         Vector3f side,float w,int tint) {
            var p=s.last();
            int ink=FastColor.ARGB32.multiply(color,tint);
            for(int i=0;i<2;i++) {
                var v=i==0?side:axis;
                var n=i==0?axis:side;
                for(int k=0;k<4;k++){
                    var start=k<2?a:b;
                    float d=k==0 || k==3?-w:w;
                    out.addVertex(p,start.x+d*v.x,start.y+d*v.y,start.z+d*v.z).setColor(ink)
                        .setUv(472.5f/1024,82.5f/1024).setOverlay(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY)
                        .setLight(light).setNormal(p,n.x,n.y,n.z);
                }
            }
        }
    }

    void draw(PoseStack s,VertexConsumer out,int light,int color,float progress) {
        for(var p:fixed)p.draw(s,out,light,color);
        float f=progress*progress*(3-2*progress);
        for(var door:doors)door.draw(s,out,light,color,f);
    }
}
