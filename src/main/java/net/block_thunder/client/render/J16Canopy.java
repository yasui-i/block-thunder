package net.block_thunder.client.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.joml.Vector3f;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;

/** Divide the ten original panels on each side along their own curved section
 * edges. Adjacent panes share endpoints. There is no transparent layer over
 * the bows, sill or the fairing aft of the second headrest. */
final class J16Canopy {
    private J16Canopy() {}
    // The tandem layouts share these UVs. Sample the dorsal paint on
    // each aircraft's own skin, leaving the pale belly swatch off the bows.
    static final float DORSAL=40.5f/2048, PAINT_V=50.5f/2048, SEAL_END=.035f;
    private static final float SEAL=290.5f/2048;

    static void bake(int panel,List<Vertex> input,List<Face> body,List<Face> glass,J16Spine spine) {
        var v=new ArrayList<>(input);
        v.sort(Comparator.comparingDouble(a->a.point().z));
        if(panel==0)v.addFirst(v.getFirst()); // triangular windscreen crown
        if(v.get(0).point().y<v.get(1).point().y)java.util.Collections.swap(v,0,1);
        if(v.get(2).point().y<v.get(3).point().y)java.util.Collections.swap(v,2,3);
        Vertex a=v.get(0), b=v.get(2), c=v.get(3), d=v.get(1);
        if(panel==1 || panel==2) {
            spine.edge(panel,a,b,c,d);
            strip(a,b,c,d,0,SEAL_END,0,1,SEAL,body);
            return;
        }
        // Front coaming, windshield bow, divider between the seats, rear seal.
        float front=switch(panel) {
            case 0,5 -> .14f;
            case 6,7 -> .052f;
            case 8,9 -> .065f;
            default -> 0;
        };
        float rear=switch(panel) {
            case 0,5 -> .942f;
            case 6,7 -> .964f;
            case 3,4 -> .924f;
            default -> 1;
        };
        boolean side=panel==4 || panel==5 || panel==6 || panel==8;
        float sill=side?.88f:1;
        strip(a,b,c,d,0,front,0,1,DORSAL,body);
        strip(a,b,c,d,rear,1,0,1,DORSAL,body);
        strip(a,b,c,d,front,rear,sill,1,DORSAL,body);
        strip(a,b,c,d,front,rear,0,sill,0,glass);
    }

    private static Vertex lerp(Vertex a,Vertex b,float t,float uv) {
        return new Vertex(new Vector3f(a.point()).lerp(b.point(),t),
            new Vector3f(a.normal()).lerp(b.normal(),t).normalize(),uv,PAINT_V);
    }
    static void strip(Vertex a,Vertex b,Vertex c,Vertex d,float start,float end,
                              float top,float bottom,float uv,List<Face> out) {
        if(start>=end || top>=bottom)return;
        var p=lerp(a,b,start,uv); var q=lerp(a,b,end,uv);
        var r=lerp(d,c,end,uv); var s=lerp(d,c,start,uv);
        var face=new Face(lerp(p,s,top,uv),lerp(q,r,top,uv),lerp(q,r,bottom,uv),lerp(p,s,bottom,uv));
        var normal=new Vector3f(face.b().point()).sub(face.a().point())
            .cross(new Vector3f(face.c().point()).sub(face.a().point()));
        // The parent body reverses winding after baking its mirrored geometry.
        out.add((normal.dot(q.normal())<0)==(uv==0)?face.reversed():face);
    }
}
