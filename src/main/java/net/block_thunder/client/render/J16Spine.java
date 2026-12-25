package net.block_thunder.client.render;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3f;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;

/** Fit the fixed forward spine of the tandem Flankers at mesh load. The
 * canopy supplies the leading edge, the original brake cut supplies the aft
 * edge. Neither the canopy nor the moving brake becomes part of this mesh. */
final class J16Spine {
    private static final int STEPS=20;
    private final List<Face> blocks=new ArrayList<>(), fairing=new ArrayList<>();
    private final Rail[] crown=new Rail[2], shoulder=new Rail[2], sill=new Rail[2];

    // Save the short stepped crown, rear stops and shoulder wedges until
    // both edges are available. Keep the original on a different model.
    boolean collect(int index,List<Face> faces) {
        switch(index) {
            case 2,28,29,120,142,153,156 -> faces.forEach(f->blocks.add(f.reversed()));
            default -> {return false;}
        }
        return true;
    }
    void restore(List<Face> body) {
        body.addAll(blocks);
        fairing.forEach(f->body.add(f.reversed()));
    }

    private record Rail(Vertex lead,Vertex seam) {}
    void edge(int panel,Vertex a,Vertex b,Vertex c,Vertex d) {
        int side=c.point().x>0?1:0;
        J16Canopy.strip(a,b,c,d,J16Canopy.SEAL_END,1,0,1,J16Canopy.DORSAL,fairing);
        if(panel==1) {
            crown[side]=new Rail(mix(a,b,J16Canopy.SEAL_END),b);
            shoulder[side]=new Rail(mix(d,c,J16Canopy.SEAL_END),c);
        } else sill[side]=new Rail(mix(d,c,J16Canopy.SEAL_END),c);
    }
    private static Vertex mix(Vertex a,Vertex b,float t) {
        return new Vertex(new Vector3f(a.point()).lerp(b.point(),t),
            new Vector3f(a.normal()).lerp(b.normal(),t).normalize(),
            a.u()+(b.u()-a.u())*t,a.v()+(b.v()-a.v())*t);
    }

    // The forward edge follows the existing outline. The centre strip
    // is split in half because the canopy has a ridge on the centreline.
    private Rail at(int side,float fraction) {
        var a=crown[side]; var b=shoulder[side];
        return new Rail(mix(a.lead,b.lead,fraction),mix(a.seam,b.seam,fraction));
    }

    // One profile from the rear window seal to the brake hinge. The old
    // fairing end forced the crown to drop almost twice as fast mid-span.
    // Ease out of the level glass and arrive tangent to the original spine.
    private Vertex sample(Rail rail,Vertex front,Vertex hinge,float t) {
        if(t==1)return hinge;
        var a=rail.lead.point(); var b=hinge.point();
        float pitch=(b.y-front.point().y)/(b.z-front.point().z);
        float chord=(b.y-a.y)/(b.z-a.z);
        float r=1-t;
        var p=new Vector3f(a).lerp(b,t);
        p.y+=(b.z-a.z)*t*r*(-chord*r*r+(chord-pitch)*t);
        if(rail==sill[0] || rail==sill[1]) {
            // The lower rail rises along the side window to meet the cheek.
            // Retain its fitted height at the end of the window.
            var s=rail.seam.point();
            float k=(s.z-a.z)/(b.z-a.z);
            if(t<=k)p.set(a).lerp(s,t/k);
            else {
                float u=(t-k)/(1-k);
                p.set(s).lerp(b,u);
                p.y+=u*(1-u)*((s.y-b.y)*(1-2*u)-(b.z-s.z)*pitch*u);
            }
        }
        var n=new Vector3f(rail.lead.normal()).lerp(hinge.normal(),t*t*(3-2*t)).normalize();
        float u=Math.max(0,2*t-1);
        return new Vertex(p,n,front.u()+(hinge.u()-front.u())*u,front.v()+(hinge.v()-front.v())*u);
    }
    private static Vertex dorsal(Vertex v) {
        return new Vertex(v.point(),v.normal(),J16Canopy.DORSAL,J16Canopy.PAINT_V);
    }

    // Return the outer edge into the fixed cheek, below the window rail.
    // The old stop blocks extended above the curved skin on both sides.
    private static Vertex lip(Vertex v,int sign,float t) {
        float depth=3.6f*(1-t);
        return new Vertex(new Vector3f(v.point()).add(-sign*depth*.01f,-depth/16f,0),
            new Vector3f(sign,0,0),J16Canopy.DORSAL,J16Canopy.PAINT_V);
    }

    private void strip(List<Face> body,int sign,Rail inner,Rail outer,
                              Vertex fi,Vertex fo,Vertex hi,Vertex ho) {
        var a=sample(inner,fi,hi,0);var b=sample(outer,fo,ho,0);
        for(int i=1;i<=STEPS;i++) {
            float t=i/(float)STEPS;
            var c=sample(inner,fi,hi,t);var d=sample(outer,fo,ho,t);
            Face f=i<=STEPS/2 || outer==sill[sign>0?1:0]?new Face(dorsal(d),dorsal(b),dorsal(a),dorsal(c)):new Face(d,b,a,c);
            body.add(sign>0?f:f.reversed());
            if(outer==sill[sign>0?1:0] && i>STEPS/4) {
                Face edge=new Face(dorsal(b),dorsal(d),lip(d,sign,t),lip(b,sign,(i-1)/(float)STEPS));
                body.add(sign>0?edge:edge.reversed());
            }
            a=c;b=d;
        }
    }

    void fit(List<Face> body,List<Face> nose) {
        for(int side=0;side<2;side++) {
            if(crown[side]==null || shoulder[side]==null || sill[side]==null || blocks.isEmpty()) {
                restore(body);
                body.addAll(nose);
                return;
            }
        }
        for(Face f:nose) {
            if(f.a().point().x*f.d().point().x<0) {
                var front=mix(f.b(),f.c(),.5f);
                var hinge=mix(f.a(),f.d(),.5f);
                strip(body,1,crown[1],at(1,.4f),front,f.b(),hinge,f.a());
                strip(body,-1,crown[0],at(0,.4f),front,f.c(),hinge,f.d());
                continue;
            }
            int side=f.a().point().x>0?1:0, sign=side*2-1;
            var fi=side==1?f.c():f.b();var fo=side==1?f.b():f.c();
            var hi=side==1?f.d():f.a();var ho=side==1?f.a():f.d();
            strip(body,sign,at(side,.4f),shoulder[side],fi,fo,hi,ho);
            // Roll down to the original sloping side skin outside the brake.
            var offset=new Vector3f(sign*1.53f,-1.554f,-.302f).mul(1/16f);
            var normal=new Vector3f(sign*.72f,.68f,.13f).normalize();
            var end=new Vertex(new Vector3f(ho.point()).add(offset),normal,ho.u()+sign*1.8f/1024f,ho.v());
            var start=new Vertex(new Vector3f(fo.point()).add(offset),normal,fo.u()+sign*1.8f/1024f,fo.v());
            strip(body,sign,shoulder[side],sill[side],fo,start,ho,end);
        }
    }
}
