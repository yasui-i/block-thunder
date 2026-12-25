package net.block_thunder.client.render;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3f;
import net.block_thunder.client.render.BedrockMesh.Face;
import net.block_thunder.client.render.BedrockMesh.Vertex;

/** Front wheel bay in J-15T model pixels. The original red recess was
 * painted onto an unbroken skin. Clear the swept volume of both tyres once
 * at mesh load, keeping the UVs of the skin around the opening. */
final class CarrierBay {
    static final float Z=-54, Y=26.64f, HALF_WIDTH=4.93f, LENGTH=36.4f;
    private static final float EDGE=4.20f, FRONT=Z-18, BACK=Z+18, ROOF=34.35f;

    static void cut(int cube,List<Face> faces) {
        switch(cube) {
            case 12,13,19,20,21,25,26,28,81,90,93 -> {}
            default -> {return;}
        }
        cut(faces,FRONT,BACK,-EDGE,EDGE,ROOF);
    }

    static void cutSukhoi(int cube,List<Face> faces) {
        switch(cube) {
            case 30,31,43,44,67,74,99,100,102,106,107,109,143 -> cut(faces,-90.14f,-49.4f,-5.42f,5.42f,40.61f);
        }
    }

    static void cut(List<Face> faces,float front,float back,float left,float right,float roof) {
        var outside=new ArrayList<Face>();
        for(var face:faces) {
            // Most of a fuselage is outside the five planes. Do not
            // subdivide its unrelated panels at the edges of every door.
            if (outside(face,2,front,1) || outside(face,2,back,-1) ||
                outside(face,0,left,1) || outside(face,0,right,-1) || outside(face,1,roof,-1)) {
                outside.add(face);
                continue;
            }
            var p=face.c()==face.d()?List.of(face.a(),face.b(),face.c()):List.of(face.a(),face.b(),face.c(),face.d());
            p=trim(p,outside,2,front,1);
            p=trim(p,outside,2,back,-1);
            p=trim(p,outside,0,left,1);
            p=trim(p,outside,0,right,-1);
            trim(p,outside,1,roof,-1);
        }
        faces.clear();
        faces.addAll(outside);
    }

    private static boolean outside(Face f,int axis,float edge,int sign) {
        return sign*(f.a().point().get(axis)*16-edge)<=0 && sign*(f.b().point().get(axis)*16-edge)<=0
            && sign*(f.c().point().get(axis)*16-edge)<=0 && sign*(f.d().point().get(axis)*16-edge)<=0;
    }

    // Clip the remaining polygon against one half-space. Keep the portion
    // outside the recess and pass only the inside to the next plane.
    private static List<Vertex> trim(List<Vertex> polygon,List<Face> kept,int axis,float edge,int sign) {
        if(polygon.isEmpty())return polygon;
        var in=new ArrayList<Vertex>();
        var out=new ArrayList<Vertex>();
        var a=polygon.getLast();
        float da=sign*(a.point().get(axis)*16-edge);
        for(var b:polygon) {
            float db=sign*(b.point().get(axis)*16-edge);
            if(da*db<0) {
                float t=da/(da-db);
                var point=new Vertex(new Vector3f(a.point()).lerp(b.point(),t),
                    new Vector3f(a.normal()).lerp(b.normal(),t).normalize(),
                    a.u()+t*(b.u()-a.u()),a.v()+t*(b.v()-a.v()));
                in.add(point);
                out.add(point);
            }
            if(db>=0)in.add(b);
            if(db<=0)out.add(b);
            a=b;
            da=db;
        }
        if(out.size()==4)kept.add(new Face(out.get(0),out.get(1),out.get(2),out.get(3)));
        else for(int i=2;i<out.size();i++)
            kept.add(new Face(out.getFirst(),out.get(i-1),out.get(i),out.get(i)));
        return in;
    }

    static void lining(List<Face> faces) {
        // Dark steel behind the existing red interior door skins.
        float sill=27.92f;
        BedrockMesh.carrierBox(faces,0,ROOF+.1f,Z,8.6f,.2f,BACK-FRONT,0,325,2);
        for(int side:new int[]{-1,1}) {
            BedrockMesh.carrierBox(faces,side*(EDGE+.09f),(ROOF+sill)/2,Z,.2f,ROOF-sill,BACK-FRONT,0,325,2);
            float end=side<0?FRONT-.09f:BACK+.09f;
            float bottom=side<0?25.1f:sill;
            BedrockMesh.carrierBox(faces,0,(ROOF+bottom)/2,end,8.6f,ROOF-bottom,.2f,0,325,2);
        }
    }
    // J-16-style rear stay. Both halves are baked along local +Z, from
    // opposite ends. Their 34 px combined reach covers the full 31.3 px travel.
    static List<Face> brace(boolean sleeve) {
        var faces=new ArrayList<Face>();
        if(sleeve) {
            BedrockMesh.carrierBox(faces,0,0,-9,1.55f,1.55f,18,0,103,390);
            BedrockMesh.carrierBox(faces,0,0,-17.6f,1.81f,1.81f,.8f,0,52,567);
            BedrockMesh.carrierBox(faces,0,0,-16.82f,1.63f,1.63f,.32f,0,589,54);
            BedrockMesh.carrierBox(faces,0,0,0,3.2f,1.95f,1.95f,0,52,567);
        } else {
            BedrockMesh.carrierBox(faces,0,0,8,1.13f,1.13f,16,0,589,54);
            BedrockMesh.carrierBox(faces,0,0,1.42f,1.55f,1.55f,2.84f,0,103,390);
            BedrockMesh.carrierBox(faces,0,0,0,3.72f,1.2f,1.2f,0,52,567);
            BedrockMesh.carrierBox(faces,0,0,0,3.92f,.74f,.74f,0,589,54);
        }
        return List.copyOf(faces);
    }

    private CarrierBay() {}
}
