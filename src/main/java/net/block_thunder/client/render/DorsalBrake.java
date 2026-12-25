package net.block_thunder.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.FastColor;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.List;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;
import org.joml.Matrix4f;

/** Hinged dorsal panels cut directly from the supplied fuselage skins. */
final class DorsalBrake {
    private static final int EDGE=0xff848991, WELL=0xff686d75;
    private static final Mesh lid=new Mesh(), tray=new Mesh(), cylinder=new Mesh(), ram=new Mesh();
    private record Quad(Vector3f a,Vector3f b,Vector3f c,Vector3f d,Vector3f normal,int color) {}
    private static final class Mesh extends ArrayList<Quad> {
        void face(Vector3f a,Vector3f b,Vector3f c,Vector3f d,int color) {
            var n=new Vector3f(b).sub(a).cross(new Vector3f(d).sub(a)).normalize();
            add(new Quad(a,b,c,d,n,color));
        }
        void box(float x,float y,float z,float w,float h,float l,int color) {
            Vector3f[] p=new Vector3f[8];
            for(int i=0;i<8;i++) p[i]=new Vector3f(x+((i&1)==0?-w:w),y+((i&2)==0?-h:h),z+((i&4)==0?0:l));
            face(p[0],p[2],p[3],p[1],color); face(p[4],p[5],p[7],p[6],color);
            face(p[2],p[6],p[7],p[3],color); face(p[0],p[1],p[5],p[4],color);
            face(p[1],p[3],p[7],p[5],color); face(p[0],p[4],p[6],p[2],color);
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int tint) {
            var pose=stack.last();
            for(Quad q:this) {
                int color=FastColor.ARGB32.multiply(tint,q.color);
                for(int i=0;i<4;i++) {
                    Vector3f p=switch(i){case 0->q.a;case 1->q.b;case 2->q.c;default->q.d;};
                    // Painted spine and bare metal texels on both J-16 skins.
                    float u=(i<2?103:105)/1024f, v=((color&255)>245?432:390)+(i%2);
                    out.addVertex(pose,p).setColor(color).setUv(u,v/1024f).setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(light).setNormal(pose,q.normal.x,q.normal.y,q.normal.z);
                }
            }
        }
    }
    // Same axes as the three upper longitudinal skin strips. Cut those
    // faces once during mesh baking, preserving both UVs and face normals.
    private static final Matrix4f TO_BODY=new Matrix4f().scale(1/16f)
        .translate(0,59.97f,-36).rotateX((float)Math.toRadians(11)).translate(0,-.0707f,0);
    private static final Matrix4f TO_PANEL=new Matrix4f(TO_BODY).invert();
    private static final float LENGTH=41, SHOULDER=1.9f, RIM=5.4233f;
    private final List<Face> skin=new ArrayList<>();
    private final boolean carrier,eagle;
    private final Mesh eagleLid,eagleTray;
    DorsalBrake(boolean carrier,boolean eagle) {
        this.carrier=carrier;this.eagle=eagle;
        eagleLid=eagle?new Mesh():null;
        eagleTray=eagle?new Mesh():null;
        if(eagle)buildEagle();
    }

    // Use the same panel coordinates for the baked opening and the hinged lid.
    private static final float HINGE=-6.5f, SLOPE=6.4f, HEIGHT=47.23f, EAGLE_SCALE=.9f;
    private static final float PIN=21, BASE=46;
    private static final float[] Z={0,2,7,15,23,32,42,48,50};
    private static final float[] WIDTH={7.1f,8.2f,9.8f,10.8f,11.1f,11.2f,11.1f,10.6f,9.35f};
    private static final float[] DROP={4.55f,4.45f,4.18f,3.54f,2.74f,2.05f,1.33f,1.03f,.86f};

    private static final Matrix4f TO_EAGLE=new Matrix4f().scale(1/EAGLE_SCALE).rotateX((float)Math.toRadians(-SLOPE))
        .translate(0,-HEIGHT,-HINGE).scale(16);
    private record Plane(float x,float y,float z,float w) {
        float distance(Vertex v) {
            var p=TO_EAGLE.transformPosition(new Vector3f(v.point()));
            return p.x*x+p.y*y+p.z*z+w;
        }
    }
    // WIDTH forms a convex outline. Intersect its side planes with the
    // front, rear and floor to remove the old skin, including slanted faces
    // from the inlets. Only the mesh bake does this work.
    private static final List<Plane> OPENING=new ArrayList<>();
    static {
        OPENING.add(new Plane(0,1,0,6));
        OPENING.add(new Plane(0,0,1,0));
        OPENING.add(new Plane(0,0,-1,Z[Z.length-1]));
        for(int i=1;i<Z.length;i++) {
            float slope=(WIDTH[i]-WIDTH[i-1])/(Z[i]-Z[i-1]);
            for(int side:new int[]{-1,1})OPENING.add(new Plane(side,0,slope,WIDTH[i]-slope*Z[i]));
        }
    }
    void cutEagle(List<Face> faces) {
        nextFace:
        for(int i=faces.size()-1;i>=0;i--) {
            Face f=faces.get(i);
            var polygon=List.of(f.a(),f.b(),f.c(),f.d());
            int before=faces.size();
            for(var plane:OPENING) {
                Vertex a=polygon.getLast();
                float da=plane.distance(a);
                List<Vertex> outside=new ArrayList<>(),inside=new ArrayList<>();
                for(var b:polygon) {
                    float db=plane.distance(b);
                    if(da*db<0) {
                        var edge=between(a,b,da/(da-db));
                        outside.add(edge);
                        inside.add(edge);
                    }
                    if(db<=0)outside.add(b);
                    if(db>=0)inside.add(b);
                    a=b;
                    da=db;
                }
                if(inside.size()<3 || inside.size()==outside.size() && inside.equals(outside)) {
                    faces.subList(before,faces.size()).clear();
                    continue nextFace;
                }
                if(outside.size()>=3) {
                    var a0=outside.getFirst();
                    if(outside.size()==4)faces.add(new Face(a0,outside.get(1),outside.get(2),outside.get(3)));
                    else for(int j=2;j<outside.size();j++)
                        faces.add(new Face(a0,outside.get(j-1),outside.get(j),outside.get(j)));
                }
                polygon=inside;
            }
            faces.remove(i);
        }
    }

    private static Vector3f crown(int i,float x) {
        // A shallow arch at the trailing edge blends into the engine covers.
        float u=Math.max(0,(Math.abs(x)-.34f)/.66f);
        return new Vector3f(x*WIDTH[i],-DROP[i]*u*u,Z[i]);
    }
    // Continuous texels from the Eagle atlas. Keep the same paint on the
    // moving lid at every angle, including the leading and trailing corners.
    private static Vertex painted(Vector3f p,Vector3f normal) {
        return new Vertex(p,normal,(1520+9*p.x)/2048f,(32+9*p.z)/2048f);
    }
    private void buildEagle() {
        float[] across={-1,-.82f,-.6f,-.34f,0,.34f,.6f,.82f,1};
        for(int i=1;i<Z.length;i++)for(int k=1;k<across.length;k++) {
            var a=crown(i,across[k-1]);var b=crown(i,across[k]);
            var c=crown(i-1,across[k]);var d=crown(i-1,across[k-1]);
            var normal=new Vector3f(b).sub(a).cross(new Vector3f(d).sub(a)).normalize();
            skin.add(new Face(painted(a,normal),painted(b,normal),painted(c,normal),painted(d,normal)));
            eagleLid.face(lower(a,.48f),lower(d,.48f),lower(c,.48f),lower(b,.48f),0xffb1b6be);
            eagleTray.face(lower(a,.98f),lower(b,.98f),lower(c,.98f),lower(d,.98f),0xff858b93);
            if(i==1)eagleEdge(c,d);
            if(i==Z.length-1)eagleEdge(a,b);
            if(k==1)eagleEdge(d,a);
            if(k==across.length-1)eagleEdge(b,c);
        }
        for(int side:new int[]{-1,1}) {
            eagleLid.box(side*3.1f,-.65f,2,.26f,.21f,46,0xffd0d5da);
            eagleLid.box(side*1.0f,-.79f,PIN-2,.28f,.37f,4,EDGE);
            eagleTray.box(side*3.2f,-.79f,0,.68f,.26f,2.1f,EDGE);
        }
        for(int z=4;z<49;z+=6)eagleLid.box(0,-.64f,z,4.8f,.17f,.42f,0xff91979f);
        eagleLid.box(0,-.84f,PIN-.5f,1.2f,.32f,1,0xffdbe1e6);
        eagleTray.box(0,-.98f,BASE-2,.98f,.35f,3,EDGE);
    }
    private void eagleEdge(Vector3f a,Vector3f b) {
        eagleLid.face(a,lower(a,.48f),lower(b,.48f),b,EDGE);
        eagleTray.face(a,b,lower(b,6.1f),lower(a,6.1f),0xff838995);
    }

    // J-15T cube 47 is one flat longitudinal strip between the canopy
    // and the sloped rear spine. Preserve its original UVs and closed height.
    private static final float FRONT=-43, DEPTH=36, HALF=5.34146f;
    private static final float LID_FRONT=.12f, LID_REAR=LENGTH-.16f;
    private static final Mesh flatLid=new Mesh(),flatTray=new Mesh();
    static {
        flatTray.box(0,-1.62f,0,HALF,.1f,LENGTH,WELL);
        // The painted face is the only top. A second metal top just .01
        // model pixels below it wins the depth test at long range.
        var a=new Vector3f(-HALF,0,LID_FRONT);
        var b=new Vector3f(-HALF,0,LID_REAR);
        var c=new Vector3f(HALF,0,LID_REAR);
        var d=new Vector3f(HALF,0,LID_FRONT);
        var e=lower(a,.61f);var f=lower(b,.61f);var g=lower(c,.61f);var h=lower(d,.61f);
        flatLid.face(e,h,g,f,EDGE);
        flatLid.face(a,e,f,b,EDGE);
        flatLid.face(d,c,g,h,EDGE);
        flatLid.face(a,d,h,e,EDGE);
        flatLid.face(b,f,g,c,EDGE);
        for(int side:new int[]{-1,1}) {
            flatLid.box(side*2.5f,-.73f,4,.2f,.14f,LENGTH-9,0xfffeffff);
            flatTray.box(side*(HALF-.1f),-.76f,0,.10f,.76f,LENGTH,EDGE);
        }
    }
    private float carrierHeight;
    private Face closedCarrier;
    void cutCarrier(List<Face> faces) {
        for(int i=0;i<faces.size();i++) {
            var f=faces.get(i);
            if(f.a().normal().y<.99f || f.a().point().z<(FRONT+DEPTH)/16 || f.b().point().z>FRONT/16) continue;
            float z0=FRONT/16, z1=(FRONT+DEPTH)/16;
            faces.set(i,strip(f,f.b().point().z,z0));
            faces.add(strip(f,z1,f.a().point().z));
            closedCarrier=strip(f,z0,z1);
            carrierHeight=closedCarrier.b().point().y*16;
            var p=strip(f,z0+(z1-z0)*LID_FRONT/LENGTH,z0+(z1-z0)*LID_REAR/LENGTH);
            skin.add(new Face(flat(p.a(),LID_REAR),flat(p.b(),LID_FRONT),flat(p.c(),LID_FRONT),flat(p.d(),LID_REAR)));
            return;
        }
        com.mojang.logging.LogUtils.getLogger().warn("Unsupported J-15T dorsal skin");
    }
    private static Vertex flat(Vertex v,float z){
        return new Vertex(new Vector3f(v.point().x*16,0,z),new Vector3f(0,1,0),v.u(),v.v());
    }

    private static Vertex local(Vertex v) {
        return new Vertex(TO_PANEL.transformPosition(new Vector3f(v.point())),
            TO_PANEL.transformDirection(new Vector3f(v.normal())).normalize(),v.u(),v.v());
    }
    private static Vertex along(Vertex a,Vertex b,float z) {
        return between(a,b,(z-a.point().z)/(b.point().z-a.point().z));
    }
    private static Vertex between(Vertex a,Vertex b,float k) {
        return new Vertex(new Vector3f(a.point()).lerp(b.point(),k),a.normal(),
            a.u()+(b.u()-a.u())*k,a.v()+(b.v()-a.v())*k);
    }
    private static Face strip(Face f,float start,float end) {
        return new Face(along(f.a(),f.b(),end),along(f.a(),f.b(),start),
            along(f.d(),f.c(),start),along(f.d(),f.c(),end));
    }
    void splitSkin(List<Face> body,J16Spine spine) {
        var cut=new ArrayList<Face>();
        for(Face f:body) {
            // Reflected Bedrock UP face order: rear, front, front, rear.
            Vertex a=local(f.a()), b=local(f.b());
            if(a.normal().y<.9f || Math.abs(a.normal().z)>.001f || a.point().z<LENGTH || b.point().z>0
                || Math.abs(a.point().y-surface(a.point().x))>.001f || Math.abs(a.point().x)>RIM+.001f) continue;
            Vertex c=local(f.c()), d=local(f.d());
            if(Math.abs(c.point().x)>RIM+.001f || Math.abs(c.point().y-surface(c.point().x))>.001f)continue;
            cut.add(f);
        }
        // A replacement resource pack may have a different fuselage.
        if(cut.size()!=3) {
            spine.restore(body);
            com.mojang.logging.LogUtils.getLogger().warn("Unsupported J-16 spine, found {} skin strips",cut.size());
            return;
        }
        body.removeAll(cut);
        var nose=new ArrayList<Face>();
        for(Face f:cut) {
            var panel=new Face(local(f.a()),local(f.b()),local(f.c()),local(f.d()));
            float front=panel.b().point().z, rear=panel.a().point().z;
            nose.add(strip(f,front,rear,front,0));
            body.add(strip(f,front,rear,LENGTH,rear));
            skin.add(strip(panel,.12f,LENGTH-.16f));
        }
        spine.fit(body,nose);
    }
    private static Face strip(Face f,float front,float rear,float lo,float hi) {
        float a=f.b().point().z, b=f.a().point().z, scale=(b-a)/(rear-front);
        return strip(f,a+scale*(lo-front),a+scale*(hi-front));
    }
    private static float surface(float x) {
        return -.40402f*Math.max(0,Math.abs(x)-SHOULDER);
    }
    private static Vector3f point(float x,float z) { return new Vector3f(x,surface(x),z); }
    private static Vector3f lower(Vector3f p,float gap) {return new Vector3f(p).sub(0,gap,0);}

    static {
        float[] xs={-RIM,-SHOULDER,SHOULDER,RIM};
        for(int i=1;i<xs.length;i++) {
            var a=point(xs[i-1],.12f); var b=point(xs[i-1],LENGTH-.16f);
            var c=point(xs[i],LENGTH-.16f); var d=point(xs[i],.12f);
            var e=lower(a,.48f);var f=lower(b,.48f);var g=lower(c,.48f);var h=lower(d,.48f);
            lid.face(e,h,g,f,0xffd1d6db);
            tray.face(lower(a,1.55f),lower(b,1.55f),lower(c,1.55f),lower(d,1.55f),WELL);
            if(i==1)lid.face(a,e,f,b,EDGE);
            if(i==xs.length-1)lid.face(d,c,g,h,EDGE);
            lid.face(a,d,h,e,EDGE);
            lid.face(b,f,g,c,EDGE);
            tray.face(point(xs[i-1],0),lower(a,1.55f),lower(d,1.55f),point(xs[i],0),EDGE);
            tray.face(point(xs[i],LENGTH),lower(c,1.55f),lower(b,1.55f),point(xs[i-1],LENGTH),EDGE);
        }
        for(int side:new int[]{-1,1}) {
            float x=side*RIM;
            var a=point(x,0); var b=point(x,LENGTH);
            tray.face(a,b,lower(b,1.56f),lower(a,1.56f),EDGE);
            tray.box(side*2.6f,-1.14f,0,.55f,.22f,2.4f,EDGE);
            lid.box(side*2.5f,-.91f,4,.20f,.15f,LENGTH-9,0xfffeffff);
        }
        lid.box(0,-.73f,16,.88f,.22f,2.6f,EDGE);
        cylinder.box(0,0,0,.43f,.43f,12,0xffe3e8eb);
        cylinder.box(0,0,10,.48f,.48f,1.6f,EDGE);
        ram.box(0,0,0,.27f,.27f,1,0xffffffff);
    }

    void draw(PoseStack stack,VertexConsumer out,int light,int tint,float travel) {
        if(eagle?eagleLid.isEmpty():skin.isEmpty())return;
        // At the closed stop use the unmodified fuselage UVs, slope and
        // normals. No recessed parts should show through the sealed lid.
        if(carrier && travel<=0) {
            closedCarrier.put(stack.last(),out,light,tint);
            return;
        }
        stack.pushPose();
        stack.scale(1/16f,1/16f,1/16f);
        if(eagle) {
            stack.translate(0,HEIGHT,HINGE);
            stack.mulPose(Axis.XP.rotationDegrees(SLOPE));
            stack.scale(EAGLE_SCALE,EAGLE_SCALE,EAGLE_SCALE);
        } else if(carrier) {
            stack.translate(0,carrierHeight,FRONT);
            stack.mulPose(Axis.XP.rotationDegrees(2.5f));
            stack.scale(1,1,DEPTH/LENGTH/(float)Math.cos(Math.toRadians(2.5)));
        } else {
            stack.translate(0,59.97,-36);
            stack.mulPose(Axis.XP.rotationDegrees(11));
            stack.translate(0,-.0707,0);
        }
        float angle=(float)Math.toRadians((eagle?58:49)*travel);
        (eagle?eagleTray:carrier?flatTray:tray).draw(stack,out,light,tint);
        stack.pushPose();
        stack.mulPose(Axis.XP.rotation(-angle));
        for(Face f:skin) {
            f.a().put(stack.last(),out,light,tint);
            f.b().put(stack.last(),out,light,tint);
            f.c().put(stack.last(),out,light,tint);
            f.d().put(stack.last(),out,light,tint);
        }
        (eagle?eagleLid:carrier?flatLid:lid).draw(stack,out,light,tint);
        stack.popPose();
        // Rotate the moving pin with the panel. The cylinder stays in the
        // recess at zero travel, with no visibility threshold in either direction.
        double pin=eagle?PIN:17, base=eagle?BASE:38, inset=eagle?.89:.73;
        double dy=pin*Math.sin(angle)-inset*Math.cos(angle)+1.04;
        double dz=pin*Math.cos(angle)+inset*Math.sin(angle)-base;
        stack.translate(0,-1.04,base);
        stack.mulPose(Axis.XP.rotation((float)Math.atan2(-dy,dz)));
        cylinder.draw(stack,out,light,tint);
        stack.translate(0,0,11);
        stack.scale(1,1,(float)Math.hypot(dy,dz)-11);
        ram.draw(stack,out,light,tint);
        stack.popPose();
    }
}
