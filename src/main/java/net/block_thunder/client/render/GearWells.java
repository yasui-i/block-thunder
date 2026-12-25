package net.block_thunder.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;
import org.joml.Vector3f;

/** Wheel wells in baked aircraft coordinates, in model pixels. Each sill
 * follows the belly or the inclined outboard surface of the intake.
 * Only the static skin is trimmed. Wheels, doors and stores keep their clips. */
final class GearWells {
    private record Bay(float left,float right,float front,float rear,float inner,float outer,
                       float rise,float roof,boolean existing) {
        float sill(float x,float z) {
            return inner+(outer-inner)*(x-left)/(right-left)+rise*(z-front)/(rear-front);
        }
        Bay mirror() {return new Bay(-right,-left,front,rear,outer,inner,rise,roof,existing);}
    }
    private final Set<String> skin;
    private final List<Bay> wells=new ArrayList<>();
    // Coordinates of five opaque material samples in each aircraft atlas
    // (shadow, lining, ribs, pipes, exterior). No extra render pass.
    private final int[] palette;
    final List<Face> lining=new ArrayList<>(),interior=new ArrayList<>();

    GearWells(String asset) {
        switch(asset) {
            case "j16" -> {
                skin=Set.of("body");
                palette=paintKit();
                // The intake sides retain their original skin and animated doors.
                nose(5.08f,-88.2f,-49.8f,30.3f,1.6f,39.5f);
            }
            case "su30sm2" -> {
                skin=Set.of("body","inletL","inletL2","wingL","wingL2");
                palette=paintKit();
                wells.add(new Bay(-5.38f,5.38f,-90,-49.6f,30,30,2,40.6f,true));
                // The two outer leaves meet at the kink of the nacelle.
                pair(27.5f,32.1f,22.35f,53.65f,26.9f,31.1f,-.82f,36.7f);
                pair(27.65f,30.05f,11.7f,22.35f,30.25f,32.4f,.28f,36.7f);
            }
            case "j15t" -> {
                skin=Set.of("mainbody","LeftWing","RightWing","leftinlet","rightinlet");
                palette=paintKit();
                wells.add(new Bay(-4.2f,4.2f,-72,-36,25.1f,25.1f,3.15f,34.35f,true));
                pair(23.18f,29.65f,31.15f,57.6f,22.4f,28.85f,.34f,30.84f);
            }
            case "j10c" -> {
                skin=Set.of("all2","all3","all4","all5","all6","all13","bone3","bone6");
                palette=paintKit();
                nose(3.91f,-17.7f,4.04f,16.36f,0,25.9f);
                pair(3.2f,9.67f,19.8f,47.72f,16.29f,18.6f,.91f,25.4f);
            }
            case "f15ex" -> {
                skin=Set.of("body","eagleCoaming","inletL","inletR","inletSkin","baoxingfuel");
                palette=new int[]{861,54,857,54,747,205,103,390,747,205};
                nose(3.13f,-81.2f,-47.7f,23.5f,0,32.2f);
                pair(7.74f,19.9f,11.24f,28.12f,19.07f,19.14f,0,30.2f);
                pair(12.8f,19.9f,28.12f,41.52f,19.07f,19.14f,0,30.2f);
            }
            case "rafale" -> {
                skin=Set.of("bone3","front","bone8","inletL","inletR");
                palette=delta();
                nose(3.83f,-42.04f,-19.58f,17.44f,0,24.05f);
                pair(9.98f,16.12f,35.24f,53.88f,15.35f,16.55f,0,24.85f);
            }
            case "typhoon" -> {
                skin=Set.of("Fuselage","Fuselage2","skinL","skinR");
                palette=delta();
                nose(4.24f,-53.35f,-27.05f,17,0,25.85f);
                pair(4.88f,21.26f,18.53f,31.8f,15.2f,20.96f,0,27.15f);
            }
            case "f16c" -> {
                skin=Set.of("body","inlet","head");
                palette=new int[]{820,617,528,27,297,18,428,148,297,18};
                nose(3.45f,-49.15f,-23,19.2f,-.44f,28.5f);
                pair(5.14f,10.85f,.42f,32.1f,21.2f,25.72f,.6f,31.6f);
            }
            default -> {skin=Set.of();palette=new int[0];}
        }
        for(var bay:wells) line(bay);
    }

    private static int[] delta() {return new int[]{810,29,863,14,839,14,855,14,839,14};}
    private static int[] paintKit() {return new int[]{962,996,967,996,972,996,977,996,982,996};}
    private void nose(float edge,float a,float b,float y,float rise,float roof) {
        wells.add(new Bay(-edge,edge,a,b,y,y,rise,roof,false));
    }
    private void pair(float l,float r,float a,float b,float y,float h,float rise,float roof) {
        var bay=new Bay(l,r,a,b,y,h,rise,roof,false);
        wells.add(bay);
        wells.add(bay.mirror());
    }

    void trim(String bone,List<Face> faces) {
        if(!skin.contains(bone))return;
        for(var w:wells)if(!w.existing)
            CarrierBay.cut(faces,w.front,w.rear,w.left,w.right,w.roof);
    }

    private Vertex point(Vector3f p,Vector3f n,int material) {
        return new Vertex(new Vector3f(p).mul(1/16f),n,
            (palette[2*material]+.5f)/1024,(palette[2*material+1]+.5f)/1024);
    }
    private void quad(List<Face> out,int material,Vector3f a,Vector3f b,Vector3f c,Vector3f d) {
        var n=new Vector3f(b).sub(a).cross(new Vector3f(d).sub(a)).normalize();
        out.add(new Face(point(a,n,material),point(b,n,material),point(c,n,material),point(d,n,material)));
    }

    private void line(Bay w) {
        float x=w.left,r=w.right,z=w.front,b=w.rear,h=w.roof;
        float width=r-x,length=b-z;
        var a=new Vector3f(x,h,z);var d=new Vector3f(x,h,b);
        var c=new Vector3f(r,h,b);var e=new Vector3f(r,h,z);
        if(!w.existing) {
            quad(lining,1,a,e,c,d);
            Vector3f[] corners={a,e,c,d};
            for(int i=0;i<4;i++) {
                var p=corners[i];var q=corners[(i+1)%4];
                var u=new Vector3f(p).setComponent(1,w.sill(p.x,p.z));
                var v=new Vector3f(q).setComponent(1,w.sill(q.x,q.z));
                quad(lining,2,u,v,q,p);
            }
        }
        // Raised bulkhead flanges and paired hydraulic lines. Leave enough
        // space below the ceiling for the rotating fork and its rear stay.
        int count=Math.max(2,Math.round(length/7));
        for(int i=0;i<count;i++) {
            float at=z+length*(i+.5f)/count;
            bar((x+r)*.5f,h-.28f,at,width,.58f,.42f,2);
            for(float sx:new float[]{x+.15f,r-.15f}) {
                float foot=w.sill(sx,at)+.54f;
                bar(sx,(h+foot)*.5f,at,.32f,h-foot,.42f,1);
            }
        }
        float side=x+r<0?-1:1;
        float rail=side>0?x:r;
        for(int i=0;i<2;i++)bar(rail+side*width*(.19f+.1f*i),h-.72f,(z+b)*.5f,
            .22f,.24f,length-.32f,i==0?3:0);
        bar(rail+side*width*.73f,h-.52f,z+.34f*length,width*.29f,.86f,length*.21f,0);
        bar(rail+side*width*.73f,h-1,z+.34f*length,width*.18f,.17f,length*.14f,2);
    }

    private void bar(float x,float y,float z,float width,float height,float depth,int material) {
        BedrockMesh.carrierBox(interior,x,y,z,width,height,depth,0,palette[material*2],palette[material*2+1]);
    }

    // The J-10C outer door is only the vertical part of the folded hatch.
    // Extend the lower leaf from the elbow inboard to the centre rack.
    List<Face> lowerDoor(int side) {
        var w=wells.get(side>0?1:2);
        var faces=new ArrayList<Face>();
        float l=side*3.08f,r=side*9.3f;
        float z=w.front-.14f,b=w.rear+.12f;
        var a=new Vector3f(l,16.19f,z);
        var e=new Vector3f(r,18.13f,z);
        var c=new Vector3f(r,19.04f,b);
        var d=new Vector3f(l,a.y+.91f,b);
        var bottom=side>0?List.of(a,e,c,d):List.of(a,d,c,e);
        quad(faces,4,bottom.get(0),bottom.get(1),bottom.get(2),bottom.get(3));
        for(int i=0;i<4;i++) {
            var p=bottom.get(i);var q=bottom.get((i+1)%4);
            quad(faces,2,q,p,new Vector3f(p).add(0,.27f,0),new Vector3f(q).add(0,.27f,0));
        }
        for(var p:bottom)p.add(0,.27f,0);
        quad(faces,2,bottom.get(3),bottom.get(2),bottom.get(1),bottom.get(0));
        return faces;
    }
}
