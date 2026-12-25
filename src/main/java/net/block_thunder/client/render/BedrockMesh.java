package net.block_thunder.client.render;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Cube and indexed polygon geometry used by the imported Bedrock models. */
final class BedrockMesh {
    private static final float UNIT = 1f / 16;
    private final J10Brake panels;
    private final List<Part> parts;
    private boolean vectoring;
    private List<Face> glazing=List.of(), canopyFrame=List.of();
    private final DorsalBrake brake;

    private BedrockMesh(List<Part> parts) { this(parts,null,null); }

    private BedrockMesh(List<Part> parts,DorsalBrake brake,J10Brake panels) {
        this.panels=panels;
        this.parts = List.copyOf(parts);
        this.brake=brake;
    }

    static BedrockMesh load(ResourceManager resources, String asset) throws IOException {
        try (var reader = resources.openAsReader(BlockThunder.id("models/jet/" + AircraftRenderer.paint(asset) + ".json"))) {
            JsonObject model = JsonParser.parseReader(reader).getAsJsonObject()
                .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
            JsonObject desc = model.getAsJsonObject("description");
            float width = desc.get("texture_width").getAsFloat();
            float height = desc.get("texture_height").getAsFloat();
            Map<String, JsonObject> bones = new LinkedHashMap<>();
            for (var node : model.getAsJsonArray("bones")) {
                JsonObject bone = node.getAsJsonObject();
                bones.put(bone.get("name").getAsString(), bone);
            }
            // The supplied J-16 uses +X to port. Convert its complete mesh once
            // into the same starboard-positive space as stations and hit zones.
            // Both tandem models share wheel groups, brake cut and gear clip.
            String name=asset.equals("su30sm2")?"j16":asset;
            boolean reflectX=name.equals("j16");
            J10Brake panels=name.equals("j10c")?new J10Brake():null;
            boolean carrier=name.equals("j15t");
            boolean eagle=name.equals("f15ex");
            DorsalBrake brake=reflectX || carrier || eagle?new DorsalBrake(carrier,eagle):null;
            var animation = new GearAnimation(resources,asset,bones,reflectX);
            var wells=new GearWells(asset);
            List<Part> parts = new ArrayList<>();
            List<Face> glass=new ArrayList<>(), bows=new ArrayList<>();
            for (var bone : bones.values()) {
                if (!bone.has("cubes") && !bone.has("poly_mesh")) continue;
                List<String> lineage = new ArrayList<>();
                for (JsonObject cursor = bone; cursor != null; cursor = cursor.has("parent") ? bones.get(cursor.get("parent").getAsString()) : null) {
                    String key = cursor.get("name").getAsString();
                    if (lineage.contains(key)) throw new IOException("Cycle at bone " + key);
                    lineage.add(key);
                }
                Matrix4f transform = new Matrix4f();
                // Both pieces of the carrier gun are left-handed in the imported mesh.
                boolean mirrorGun=carrier && (lineage.getFirst().equals("gun") || lineage.getFirst().equals("bone4"));
                if (reflectX || mirrorGun) transform.scale(-1,1,1);
                boolean mirror = bone.has("mirror") && bone.get("mirror").getAsBoolean();
                var gear = asset.equals("su30sm2") && lineage.contains("qjljcg")
                    ? animation.sukhoiDoor() : animation.chain(lineage);
                if (gear==null) for (String key : lineage.reversed()) {
                    JsonObject entry = bones.get(key);
                    transform.mul(rotation(entry));
                }
                String key=lineage.getFirst();
                var spine=reflectX && key.equals("body")?new J16Spine():null;
                // Replace only the moulded stores. Keep the aircraft's own pylons.
                if(name.equals("j10c") && (key.startsWith("pl-12-") || key.equals("missile1") || key.equals("missile2"))
                    || carrier && (lineage.contains("PL-8") || lineage.contains("PL-12")))continue;
                Set<String> labels = new HashSet<>(lineage);
                // Split the J-16 atlas at the centre seam. The two engine states
                // share a plane just aft of the duct caps, even on one engine.
                if(reflectX && (key.equals("group6") || key.equals("group7"))
                        || name.equals("f15ex") && (key.equals("group14") || key.equals("group15"))) {
                    turbineDiscs(parts,bones.get(reflectX?"group6":"group14"),bone,transform,width,height,reflectX);
                    continue;
                }
                List<Face> faces = new ArrayList<>();
                // Several bones contain geometry for both wings. Split by baked cube
                // centre, never by individual triangles or by the "L"/"R" suffix.
                Map<Integer,List<Face>> pieces=new LinkedHashMap<>();
                int index=-1;
                if (bone.has("cubes")) for (var cube : bone.getAsJsonArray("cubes")) {
                    index++;
                    faces.clear();
                    if (carrier && key.equals("ForwardHatch") && animation.hasCarrierDoors()) {
                        carrierDoors(parts,animation,cube.getAsJsonObject(),labels,mirror,width,height);
                        continue;
                    }
                    if (carrier && key.equals("Tyre") && index<5 && index!=2) {
                        carrierNose(parts,gear,cube.getAsJsonObject(),index,labels,mirror,width,height);
                        continue;
                    }
                    bakeCube(cube.getAsJsonObject(), transform, mirror, width, height, faces);
                    if(spine!=null && spine.collect(index,faces))continue;
                    if(name.equals("f16c") && key.equals("bone") && index>=14 && index<24)
                        glass.addAll(faces);
                    // These are the bow and sill meshes, independent of the HUD and seats.
                    if (switch(asset) {
                        // Two more arcs are built from small, rotated cubes
                        // in the airframe, separate from the painted glazing.
                        case "j16","su30sm2" -> key.equals("body")
                            && (index>=4 && index<=13 || index>=157 && index<=164);
                        case "f15ex" -> key.equals("inside")
                            && (index>=1 && index<=3 || index>=14 && index<=34);
                        case "j15t" -> key.equals("bone3");
                        case "j10c" -> key.equals("all9") || key.equals("all10") || key.equals("all11") || key.equals("all12");
                        case "f16c" -> key.equals("bone");
                        case "typhoon" -> labels.contains("CockpitHatch") || labels.contains("CockpitHatch2");
                        case "rafale" -> labels.contains("bone7");
                        default -> false;
                    }) {
                        bows.addAll(faces);
                        continue;
                    }
                    if(asset.equals("su30sm2") && key.equals("body"))CarrierBay.cutSukhoi(index,faces);
                    if(faces.isEmpty()) continue;
                    int side=panel(name,labels,faces);
                    var wheel=Wheel.lookup(name,lineage.getFirst(),index);
                    if(wheel!=null) {
                        if(reflectX)faces.replaceAll(Face::reversed);
                        parts.add(new Part(labels,List.copyOf(faces),null,gear,side,loss(labels,side),wheel,null));
                        continue;
                    }
                    if (carrier && key.equals("hanger") && index>=42) continue; // fixed anti-ship store
                    if (carrier && key.equals("mainbody")) {
                        if(index==47)brake.cutCarrier(faces);
                        if(animation.hasCarrierDoors())CarrierBay.cut(index,faces);
                    }
                    if((key.equals("petalR") || key.equals("petalL")) && faces.size()==6
                            || carrier && (key.equals("LeftEngine") || key.equals("RightEngine")) && index>=7 && index<=16
                            || name.equals("j10c") && key.equals("all8")
                            || (reflectX || name.equals("f15ex")) && (key.equals("engineL2") || key.equals("engineL3"))
                            || name.equals("f16c") && key.equals("engine") && index>=4 && index<=13) {
                        // Derive the pivot before correcting the reflected winding.
                        var petal=Nozzle.petal(key,faces);
                        if(reflectX)faces.replaceAll(Face::reversed);
                        parts.add(new Part(labels,List.copyOf(faces),null,gear,0,0,null,petal));
                        continue;
                    }
                    if(eagle && (key.equals("body") || key.equals("inletL") || key.equals("inletR")))
                        brake.cutEagle(faces);
                    if(panels!=null)panels.cut(key,index,faces);
                    pieces.computeIfAbsent(side,k->new ArrayList<>()).addAll(faces);
                }
                if (key.equals("glazing")) {
                    bakeMesh(bone.getAsJsonObject("poly_mesh"),transform,width,height,glass);
                    continue;
                }
                if (bone.has("poly_mesh")) {
                    int side=labels.contains("portPanel") || key.equals("tankL")?-1:
                        labels.contains("starboardPanel") || key.equals("tankR")?1:0;
                    var poly=bone.getAsJsonObject("poly_mesh");
                    var batch=pieces.computeIfAbsent(side,k->new ArrayList<>());
                    int panes=reflectX && key.equals("body")?20:eagle && key.equals("windows")?24:0;
                    bakeMesh(poly,transform,width,height,batch,glass,bows,panes,spine);
                }
                // The supplied J-10C has only wing tanks. The filmed centre
                // tank is about 4/5 as long, seated below the belly fairing.
                // Bake one copy with the source UVs, between the main wheels.
                if(name.equals("j10c") && lineage.getFirst().equals("Fuel")) {
                    var centre=new Matrix4f().translation(0,10.35f,45.5f).scale(.78f)
                        .translate(-26.19f,-16.75f,-48.36f).mul(transform);
                    var tank=new ArrayList<Face>();
                    for(var cube:bone.getAsJsonArray("cubes"))
                        bakeCube(cube.getAsJsonObject(),centre,mirror,width,height,tank);
                    parts.add(new Part(Set.of("FuelCentre"),List.copyOf(tank),null,null,0,0,null,null,true));
                }
                pieces.forEach((side,batch)-> {
                    // Reflect normals with the points and restore winding without changing UVs.
                    if (reflectX || mirrorGun) batch.replaceAll(Face::reversed);
                    if(spine!=null && side==0) brake.splitSkin(batch,spine);
                    wells.trim(key,batch);
                    if(batch.isEmpty())return;
                    parts.add(new Part(labels,List.copyOf(batch),ControlSurfaces.hinge(name,labels),gear,side,loss(labels,side),
                        name.equals("typhoon")?Wheel.lookup(name,key,-1):null,null,AirframeLighting.painted(asset,key)));
                });
            }
            if(!wells.lining.isEmpty())
                parts.add(new Part(Set.of("wheelWellLining"),List.copyOf(wells.lining),null,null,0,0));
            if(!wells.interior.isEmpty())
                parts.add(new Part(Set.of("wheelWellInterior"),List.copyOf(wells.interior),null,null,0,0));
            if(name.equals("j10c")) for(int sign:new int[]{-1,1}) {
                var leaf=animation.lowerDoor(sign);
                if(leaf!=null) parts.add(new Part(Set.of("lowerHatch"),wells.lowerDoor(sign),null,leaf,0,0,null,null,true));
            }
            if(carrier)carrierRacks(parts);
            switch(asset) {
                case "j10c" -> shoes(parts,Airframe.J10C);
                case "j15t" -> shoes(parts,Airframe.J15T);
                case "su30sm2" -> shoes(parts,Airframe.SU30SM2);
                case "j16" -> shoes(parts,Airframe.J16);
            }
            if(carrier && animation.hasCarrierDoors()){
                var well=new ArrayList<Face>();
                CarrierBay.lining(well);
                parts.add(new Part(Set.of("noseBay"),List.copyOf(well),null,null,0,0));
                for (boolean sleeve:new boolean[]{false,true}) {
                    parts.add(new Part(Set.of(sleeve?"braceSleeve":"braceRod"),
                        CarrierBay.brace(sleeve),null,animation.carrierBrace(sleeve),0,0));
                }
            }
            var result=new BedrockMesh(parts,brake,panels);
            result.vectoring=asset.equals("su30sm2");
            // On the cuboid canopies the painted faces include overlapping
            // panels and cut-outs. Keep those for the opaque frame alone.
            if(carrier)CanopyShell.carrier(glass);
            if(name.equals("j10c"))CanopyShell.j10(glass);
            if(reflectX)bows.replaceAll(Face::reversed);
            result.canopyFrame=List.copyOf(bows);
            result.glazing=glazingChart(glass);
            return result;
        }
    }

    private static void turbineDiscs(List<Part> parts,JsonObject housing,JsonObject layer,Matrix4f transform,float w,float h,boolean reflect) {
        var plane=housing.getAsJsonArray("cubes").get(0).getAsJsonObject();
        var skin=layer.getAsJsonArray("cubes").get(0).getAsJsonObject().getAsJsonObject("uv");
        boolean hot=layer!=housing;
        for(int i=0;i<2;i++){
            var disc=plane.deepCopy();
            disc.add("uv",skin.deepCopy());
            var uv=disc.getAsJsonObject("uv").getAsJsonObject("south");
            float half=vector(plane,"size").x*.5f;
            float span=uv.getAsJsonArray("uv_size").get(0).getAsFloat()*.5f;
            // South faces run from +X to -X. X itself is reflected at bake time.
            disc.getAsJsonArray("origin").set(0,new com.google.gson.JsonPrimitive(vector(plane,"origin").x+i*half));
            disc.getAsJsonArray("size").set(0,new com.google.gson.JsonPrimitive(half));
            var u=uv.getAsJsonArray("uv");
            u.set(0,new com.google.gson.JsonPrimitive(u.get(0).getAsFloat()+(1-i)*span));
            uv.getAsJsonArray("uv_size").set(0,new com.google.gson.JsonPrimitive(span));
            var faces=new ArrayList<Face>();
            bakeCube(disc,transform,false,w,h,faces);
            if(reflect)faces.replaceAll(Face::reversed);
            parts.add(new Part(Set.of((i==0)==reflect?"turbineR":"turbineL",hot?"lit":"idle"),List.copyOf(faces),null,null,0,0));
        }
    }

    // Split the original door across its width and split its skin at the
    // same seam. The mesh is centred here, before the two outboard hinges.
    private static void carrierDoors(List<Part> parts,GearAnimation animation,JsonObject source,
                                     Set<String> labels,boolean mirror,float w,float h) {
        var centre=rotation(source).transformPosition(vector(source,"origin").add(vector(source,"size").mul(.5f)));
        var local=new Matrix4f().scaling(1,1,CarrierBay.LENGTH/vector(source,"size").y)
            .translate(-centre.x,-centre.y,-centre.z);
        for(int side:new int[]{-1,1}) {
            var leaf=source.deepCopy();
            var origin=leaf.getAsJsonArray("origin");
            float half=CarrierBay.HALF_WIDTH;
            origin.set(0,new com.google.gson.JsonPrimitive(centre.x+(side<0?-half:.04f)));
            leaf.getAsJsonArray("size").set(0,new com.google.gson.JsonPrimitive(half-.04f));
            for(String face:List.of("north","south","up","down")) {
                var uv=leaf.getAsJsonObject("uv").getAsJsonObject(face);
                var base=uv.getAsJsonArray("uv");
                var size=uv.getAsJsonArray("uv_size");
                float span=size.get(0).getAsFloat()*.5f;
                if((side>0)!=face.equals("south"))
                    base.set(0,new com.google.gson.JsonPrimitive(base.get(0).getAsFloat()+span));
                size.set(0,new com.google.gson.JsonPrimitive(span));
            }
            var faces=new ArrayList<Face>();
            bakeCube(leaf,local,mirror,w,h,faces);
            parts.add(new Part(labels,List.copyOf(faces),null,animation.carrierDoor(side),0,0,null,null,true));
        }
    }

    private static void carrierNose(List<Part> parts,GearAnimation.Motion gear,JsonObject source,int index,
                                    Set<String> labels,boolean mirror,float w,float h) {
        var faces=new ArrayList<Face>();
        var wheel=Wheel.lookup("j15t","Tyre",index);
        if(wheel!=null) {
            // The two intersecting tread cubes have the same slight X offset.
            float centre=vector(source,"origin").x+vector(source,"size").x*.5f;
            for(int side:new int[]{-1,1})
                bakeCube(source,new Matrix4f().translation(side*2.58f-centre,0,0),mirror,w,h,faces);
        } else {
            // Bring the original forks inside the wheels. The axle steers
            // with the hubs but does not rotate with the tread.
            var move=new Matrix4f().translation(index==0?1.61f:-1.61f,-.25f,0);
            bakeCube(source,move,mirror,w,h,faces);
            if(index==0) carrierBox(faces,0,3.79f,-41.03f,5.3f,1.36f,1.36f,0);
            wheel=new Wheel(3.79f,-41.03f,0,true);
        }
        parts.add(new Part(labels,List.copyOf(faces),null,gear,0,0,wheel,null));
    }

    // Short contact pads stay on the rails after release.
    private static void shoes(List<Part> parts,Airframe frame) {
        for(int i=0;i<frame.stores.length;i++) {
            boolean tip=frame.tandem()?i==10 || i==11:frame==Airframe.J15T && i>=12;
            if(frame==Airframe.SU30SM2 && !tip)continue; // integrated belly and wing adapters
            var p=Aircraft.mount(frame,i).scale(16);
            int loss=AirframeDamage.station(frame,i), side=loss==0?0:p.x<0?-1:1;
            var pads=new ArrayList<Face>();
            if(tip) {
                float x=(float)p.x, y=(float)p.y, z=(float)p.z;
                carrierBox(pads,x,y+2.54f,z,1.34f,.97f,29,0,602,644);
            }
            for(int z:new int[]{-6,7}) {
                float x=(float)p.x, y=(float)p.y;
                if(tip)carrierBox(pads,x,y+2.17f,(float)p.z+z,1.32f,2.54f,3.2f,0,602,644);
                else carrierBox(pads,x,y+1.78f,(float)p.z+z,1.18f,1.64f,3.2f,0,602,644);
            }
            parts.add(new Part(Set.of("railPads"),List.copyOf(pads),null,null,side,loss));
        }
    }

    private static void carrierRacks(List<Part> parts) {
        // Fixed twin adapters stay on the pylon after a missile leaves.
        for(int side:new int[]{-1,1}){
            var adapter=new ArrayList<Face>();
            float x=side*62.89f;
            carrierBox(adapter,x,20.78f,47.34f,3.2f,1.38f,19,0);
            for(int rail:new int[]{-1,1}) {
                float railX=x+rail*5.2f;
                carrierBox(adapter,railX,19.83f,47.34f,1.78f,1.12f,31.6f,0);
                carrierBox(adapter,railX,20.63f,47.34f,1.05f,.65f,24,0);
                for(float z:new float[]{40.1f,54.58f}) {
                    carrierBox(adapter,x+rail*2.85f,20.82f,z,5.15f,1.03f,2.45f,-rail*20);
                    carrierBox(adapter,railX,20.28f,z,2.12f,1.44f,2.86f,0);
                }
            }
            parts.add(new Part(Set.of("twinRail"),List.copyOf(adapter),null,null,side,AirframeDamage.wing(side)));
        }
    }

    private static void carrierBox(List<Face> faces,float x,float y,float z,float w,float h,float length,float tilt) {
        // Small patch of painted aluminium on both copies of the carrier skin.
        carrierBox(faces,x,y,z,w,h,length,tilt,103,390);
    }

    static void carrierBox(List<Face> faces,float x,float y,float z,float w,float h,float length,float tilt,int u,int v) {
        var box=new JsonObject();
        var origin=new JsonArray();origin.add(x-w/2);origin.add(y-h/2);origin.add(z-length/2);
        var size=new JsonArray();size.add(w);size.add(h);size.add(length);
        var uv=new JsonObject();
        for(var d:Direction.values()){
            var face=new JsonObject();
            var base=new JsonArray();base.add(u);base.add(v);
            var span=new JsonArray();span.add(2);span.add(1);
            face.add("uv",base);face.add("uv_size",span);uv.add(d.name,face);
        }
        box.add("origin",origin);box.add("size",size);box.add("uv",uv);
        var matrix=new Matrix4f().translate(x,y,z).rotateZ((float)Math.toRadians(tilt)).translate(-x,-y,-z);
        bakeCube(box,matrix,false,1024,1024,faces);
    }

    // Bake the seated humanoid only. The companion file also contains alternate
    // faces, a quadruped and GUI geometry, all at the same origin.
    static BedrockMesh seatedFox(JsonObject geometry, JsonObject animations) throws IOException {
        var model=geometry.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        var desc=model.getAsJsonObject("description");
        float w=desc.get("texture_width").getAsFloat(), h=desc.get("texture_height").getAsFloat();
        var sitting=animations.getAsJsonObject("animations").getAsJsonObject("sit").getAsJsonObject("bones");
        var skip=Set.of("MTail","Expression","Mask","Mouth_surprise","Mouth_smile","Mouth_smile2");
        Map<String,Matrix4f> transforms=new LinkedHashMap<>();
        List<Face> faces=new ArrayList<>();
        // The built-in model is stored in parent-first order.
        for(var node:model.getAsJsonArray("bones")) {
            var bone=node.getAsJsonObject();
            String name=bone.get("name").getAsString();
            if(skip.contains(name))continue;
            Matrix4f parent=bone.has("parent")?transforms.get(bone.get("parent").getAsString()):null;
            if(parent==null && !name.equals("AllBody"))continue;
            var matrix=parent==null?new Matrix4f():new Matrix4f(parent);
            var sit=sitting.getAsJsonObject(name);
            if(sit!=null) {
                Vector3f pivot=vector(bone,"pivot");
                Vector3f movement=vector(sit,"position");
                Vector3f angle=vector(sit,"rotation");
                // Straighten the upper body against the ejection seat.
                if(name.equals("UpBody") || name.equals("UpperBody"))angle.x*=.4f;
                angle.add(vector(bone,"rotation")).mul((float)Math.PI/180);
                matrix.translate(movement.x,movement.y,-movement.z).translate(pivot)
                    .rotateZYX(-angle.z,angle.y,-angle.x);
                if(sit.has("scale") && sit.get("scale").isJsonArray())matrix.scale(vector(sit,"scale"));
                matrix.translate(-pivot.x,-pivot.y,-pivot.z);
            } else matrix.mul(rotation(bone));
            transforms.put(name,matrix);
            if(!bone.has("cubes"))continue;
            boolean mirror=bone.has("mirror") && bone.get("mirror").getAsBoolean();
            for(var cube:bone.getAsJsonArray("cubes"))bakeCube(cube.getAsJsonObject(),matrix,mirror,w,h,faces);
        }
        if(faces.isEmpty() || !transforms.containsKey("Eyes"))throw new IOException("Unsupported YSM companion rig");
        return new BedrockMesh(List.of(new Part(Set.of(),List.copyOf(faces),null,null,0,0)));
    }

    private static int loss(Set<String> names,int side) {
        if(side!=0)return AirframeDamage.wing(side);
        if(names.contains("F15E")) {
            if(names.contains("flapR"))return AirframeDamage.STAB_L;
            if(names.contains("flapL"))return AirframeDamage.STAB_R;
        }
        if(names.contains("J-11b")) {
            if(names.contains("wingRB"))return AirframeDamage.STAB_L;
            if(names.contains("wingLB"))return AirframeDamage.STAB_R;
        }
        if(names.contains("flapL2") || names.contains("wingRR") || names.contains("tailwingR"))return AirframeDamage.STAB_L;
        if(names.contains("flapL3") || names.contains("wingLR") || names.contains("tailwingL"))return AirframeDamage.STAB_R;
        return 0;
    }

    private static int panel(String name, Set<String> labels,List<Face> faces) {
        if(labels.contains("portPanel") || labels.contains("tankL"))return -1;
        if(labels.contains("starboardPanel") || labels.contains("tankR"))return 1;
        if(name.equals("rafale") && (labels.contains("canard") || labels.contains("verticalTail")))return 0;
        if(name.equals("f15ex")) {
            if(labels.contains("flapL") || labels.contains("flapR"))return 0;
            if(labels.contains("rackL") || labels.contains("tankL") || labels.contains("lowerL"))return -1;
            if(labels.contains("rackR") || labels.contains("tankR") || labels.contains("lowerR"))return 1;
        }
        if(name.equals("j15t")) {
            if(labels.contains("LeftWing"))return 1;
            if(labels.contains("RightWing"))return -1;
            if(labels.contains("hanger")){
                float x=faces.getFirst().a.point.x;
                return Math.abs(x)<2.2?0:x<0?-1:1;
            }
            if(labels.contains("1") || labels.contains("2"))return -1;
            if(labels.contains("3") || labels.contains("4"))return 1;
            return 0;
        }
        if(name.equals("j10c") && (labels.contains("Fuel") || labels.contains("Fuel2")))return labels.contains("Fuel")?1:-1;
        if (labels.contains("wing") || labels.contains("wingLB") || labels.contains("wingRB") ||
            labels.contains("hanger") || labels.contains("WP") || labels.contains("cat") ||
            name.equals("j10c") && labels.contains("bone13") || labels.contains("flapR") || labels.contains("flapL")) {
            float lo=Float.MAX_VALUE,hi=-Float.MAX_VALUE;
            for(var f:faces) for(var v:new Vertex[]{f.a,f.b,f.c,f.d}) {
                lo=Math.min(lo,v.point.x); hi=Math.max(hi,v.point.x);
            }
            float center=(lo+hi)*.5f;
            if(labels.contains("wing") || Math.abs(center)>(name.equals("j16")?2.9:1.45))
                return center<0?-1:1;
        }
        for(Airframe frame:Airframe.values()) if(frame.id.equals(name) && frame!=Airframe.J16) {
            for(int i=0;i<frame.stores.length;i++) if(labels.contains(frame.stores[i])) {
                double x=Aircraft.mount(frame,i).x;
                return Math.abs(x)<1 ? 0 : x<0?-1:1;
            }
        }
        return 0;
    }

    private static void bakeCube(JsonObject cube, Matrix4f transform, boolean boneMirror,
                                 float width, float height, List<Face> out) {
        if (!cube.has("origin") || !cube.has("size") || !cube.has("uv")) return;
        Vector3f origin = vector(cube, "origin");
        Vector3f size = vector(cube, "size");
        float inflate = cube.has("inflate") ? cube.get("inflate").getAsFloat() : 0;
        float x0 = origin.x - inflate, y0 = origin.y - inflate, z0 = origin.z - inflate;
        float x1 = origin.x + size.x + inflate, y1 = origin.y + size.y + inflate, z1 = origin.z + size.z + inflate;
        Vector3f[] points = {
            new Vector3f(x0, y0, z0), new Vector3f(x1, y0, z0), new Vector3f(x1, y1, z0), new Vector3f(x0, y1, z0),
            new Vector3f(x0, y0, z1), new Vector3f(x1, y0, z1), new Vector3f(x1, y1, z1), new Vector3f(x0, y1, z1)
        };
        Matrix4f matrix = new Matrix4f(transform).mul(rotation(cube));
        for (Vector3f point : points) matrix.transformPosition(point).mul(UNIT);
        boolean mirror = cube.has("mirror") ? cube.get("mirror").getAsBoolean() : boneMirror;
        var uv = cube.get("uv");
        for (Direction side : Direction.values()) {
            float u, v, du, dv;
            int turns = 0;
            if (uv.isJsonObject()) {
                JsonObject face = uv.getAsJsonObject().getAsJsonObject(side.name);
                if (face == null || !face.has("uv") || !face.has("uv_size")) continue;
                if (face.has("uv_rotation")) turns = Math.floorMod(face.get("uv_rotation").getAsInt() / 90, 4);
                JsonArray base = face.getAsJsonArray("uv");
                JsonArray extent = face.getAsJsonArray("uv_size");
                u = base.get(0).getAsFloat();
                v = base.get(1).getAsFloat();
                du = extent.get(0).getAsFloat();
                dv = extent.get(1).getAsFloat();
            } else {
                JsonArray base = uv.getAsJsonArray();
                u = base.get(0).getAsFloat();
                v = base.get(1).getAsFloat();
                float x = (float)Math.floor(size.x), y = (float)Math.floor(size.y), z = (float)Math.floor(size.z);
                switch (side) {
                    case NORTH -> { u += z; v += z; du = x; dv = y; }
                    case SOUTH -> { u += 2*z+x; v += z; du = x; dv = y; }
                    case WEST -> { if (!mirror) u += z+x; v += z; du = z; dv = y; }
                    case EAST -> { if (mirror) u += z+x; v += z; du = z; dv = y; }
                    case UP -> { u += z; du = x; dv = z; }
                    case DOWN -> { u += z+x; v += z; du = x; dv = -z; }
                    default -> throw new IllegalStateException();
                }
            }
            if (du == 0 || dv == 0) continue;
            float u0 = u / width, u1 = (u + du) / width;
            float v0 = v / height, v1 = (v + dv) / height;
            if (mirror && uv.isJsonArray()) {
                float swap = u0;
                u0 = u1;
                u1 = swap;
            }
            Vector3f normal = matrix.transformDirection(new Vector3f(side.nx, side.ny, side.nz)).normalize();
            // Indices run clockwise in the source image, starting at its upper left.
            // Keep signed UV extents. The transparent areas cut the outline of the wings.
            int[] order = side.indices;
            out.add(new Face(
                new Vertex(points[order[turns]], normal, u0,v0),
                new Vertex(points[order[(turns+1)&3]], normal, u1,v0),
                new Vertex(points[order[(turns+2)&3]], normal, u1,v1),
                new Vertex(points[order[(turns+3)&3]], normal, u0,v1)));
        }
    }

    // Reuse the model's own panes, preserving the cut-out bow and frame pixels.
    // All eight types share a continuous, seam-free reflection map in local space.
    private static List<Face> glazingChart(List<Face> faces) {
        if(faces.isEmpty())return List.of();
        var min=new Vector3f(Float.MAX_VALUE);
        var max=new Vector3f(-Float.MAX_VALUE);
        for(var f:faces)for(var v:List.of(f.a,f.b,f.c,f.d)) {
            min.min(v.point);
            max.max(v.point);
        }
        float depth=Math.max(.001f,max.z-min.z), height=Math.max(.001f,max.y-min.y);
        java.util.function.Function<Vertex,Vertex> map=v->new Vertex(v.point,v.normal,
            .01f+.98f*(v.point.z-min.z)/depth,.01f+.98f*(max.y-v.point.y)/height);
        return faces.stream().map(f->new Face(map.apply(f.a),map.apply(f.b),map.apply(f.c),map.apply(f.d))).toList();
    }

    private static void bakeMesh(JsonObject mesh, Matrix4f transform, float w, float h, List<Face> out) {
        bakeMesh(mesh,transform,w,h,out,null,null,0,null);
    }
    private static void bakeMesh(JsonObject mesh, Matrix4f transform, float w, float h, List<Face> out,List<Face> glass,List<Face> bows,int panes,J16Spine spine) {
        JsonArray positions = mesh.getAsJsonArray("positions");
        JsonArray normals = mesh.getAsJsonArray("normals");
        JsonArray tex = mesh.getAsJsonArray("uvs");
        boolean normalized = mesh.has("normalized_uvs") && mesh.get("normalized_uvs").getAsBoolean();
        for (var polygon : mesh.getAsJsonArray("polys")) {
            JsonArray indices = polygon.getAsJsonArray();
            List<Vertex> vertices = new ArrayList<>(4);
            for (var index : indices) {
                JsonArray tuple = index.getAsJsonArray();
                Vector3f point = transform.transformPosition(vector(positions.get(tuple.get(0).getAsInt()).getAsJsonArray())).mul(UNIT);
                if (!vertices.isEmpty() && point.equals(vertices.getFirst().point)) continue;
                Vector3f normal = transform.transformDirection(vector(normals.get(tuple.get(1).getAsInt()).getAsJsonArray())).normalize();
                JsonArray uv = tex.get(tuple.get(2).getAsInt()).getAsJsonArray();
                vertices.add(new Vertex(point,normal,uv.get(0).getAsFloat()/(normalized?1:w),1-uv.get(1).getAsFloat()/(normalized?1:h)));
            }
            if(spine!=null && panes>0) {
                // The original opaque atlas includes pale cyan window pixels.
                // Replace those faces, including the metal fairing, exactly once.
                int panel=(20-panes)%10;
                // Panels 1 and 2 are the fixed dorsal fairing behind the rear seat.
                J16Canopy.bake(panel,vertices,panel==1 || panel==2?out:bows,glass,spine);
                panes--;
                continue;
            }
            for (int i=2; i<vertices.size(); i++) {
                var triangle=new Face(vertices.getFirst(), vertices.get(i), vertices.get(i-1), vertices.get(i-1));
                if(panes>0) {
                    bows.add(triangle);
                    glass.add(triangle);
                } else out.add(triangle);
            }
            panes--;
        }
    }

    private static Matrix4f rotation(JsonObject node) {
        if (!node.has("rotation")) return new Matrix4f();
        Vector3f pivot = vector(node, "pivot");
        Vector3f angle = vector(node, "rotation").mul((float)Math.PI / 180);
        // Bedrock's X and Z angle signs are reversed in this Y-up model space.
        return new Matrix4f().translate(pivot).rotateZYX(-angle.z, angle.y, -angle.x).translate(-pivot.x, -pivot.y, -pivot.z);
    }

    private static Vector3f vector(JsonObject json, String field) {
        return vector(json.getAsJsonArray(field));
    }

    private static Vector3f vector(JsonArray values) {
        return values == null ? new Vector3f() : new Vector3f(values.get(0).getAsFloat(), values.get(1).getAsFloat(), values.get(2).getAsFloat());
    }

    void draw(PoseStack stack, VertexConsumer buffer, int light, ControlSurfaces.Controls controls, float phase, Predicate<Set<String>> hidden) {
        draw(stack,buffer,light,controls,phase,hidden,2,-1,0,false);
    }

    void draw(PoseStack stack, VertexConsumer buffer, int light, ControlSurfaces.Controls controls, float phase,
              Predicate<Set<String>> hidden,int piece,int color,int damage,boolean soften) {
        int paint=soften?AirframeLighting.PAINT:color;
        if(brake!=null && (piece==2 || piece==0)) brake.draw(stack,buffer,light,paint,controls.brake());
        if(panels!=null && (piece==2 || piece==0)) panels.draw(stack,buffer,light,paint,controls.brake());
        for (Part part : parts) {
            if ((part.loss&damage)!=0 || piece!=2 && piece!=part.side || hidden.test(part.labels)) continue;
            if(Math.abs(phase)>=1 && part.labels.contains("wheelWellInterior"))continue;
            boolean disc=vectoring && (part.labels.contains("turbineR") || part.labels.contains("turbineL"));
            boolean moving=disc || part.hinge!=null || part.gear!=null || part.wheel!=null || part.petal!=null;
            if (moving) stack.pushPose();
            if(vectoring && (part.petal!=null || disc)) {
                boolean right=disc?part.labels.contains("turbineR"):part.petal.motor()==AirframeDamage.MOTOR_R;
                Nozzle.of(Airframe.SU30SM2,right?0:1).steer(stack,controls,damage);
            }
            if (part.hinge!=null) part.hinge.apply(stack,controls);
            if (part.gear!=null) part.gear.apply(stack,phase);
            if(part.wheel!=null)part.wheel.apply(stack,controls,phase);
            if(part.petal!=null)part.petal.apply(stack,controls.burner(),damage);
            var pose = stack.last();
            int tint=part.painted?paint:color;
            for (Face face : part.faces)face.put(pose,buffer,light,tint);
            if (moving) stack.popPose();
        }
    }

    void drawCanopyFrame(PoseStack.Pose pose,VertexConsumer buffer,int light,int color) {
        for(var f:canopyFrame)f.put(pose,buffer,light,color);
    }

    void drawWindscreen(PoseStack.Pose pose,VertexConsumer buffer) {
        for(var f:glazing)f.glass(pose,buffer);
    }

    void drawGlazing(PoseStack.Pose pose,VertexConsumer buffer,int light,int color) {
        for(var f:glazing)f.put(pose,buffer,light,color);
    }

    private record Part(Set<String> labels,List<Face> faces,ControlSurfaces.Hinge hinge,GearAnimation.Motion gear,
                        int side,int loss,Wheel wheel,Nozzle.Petal petal,boolean painted) {
        Part(Set<String> labels,List<Face> faces,ControlSurfaces.Hinge hinge,GearAnimation.Motion gear,int side,int loss,Wheel wheel,Nozzle.Petal petal) {
            this(labels,faces,hinge,gear,side,loss,wheel,petal,false);
        }
        Part(Set<String> labels,List<Face> faces,ControlSurfaces.Hinge hinge,GearAnimation.Motion gear,int side,int loss) {
            this(labels,faces,hinge,gear,side,loss,null,null);
        }
    }

    private record Wheel(float y,float z,float radius,boolean nose) {
        static Wheel lookup(String model,String bone,int i) {
            return switch(model+"/"+bone){
                case "rafale/w1" -> i==1 || i==5?null:new Wheel(2.61f,-25.62f,2.8f,true);
                case "rafale/bone17","rafale/bone18" -> new Wheel(3.6f,53.9f,3.8f,false);
                case "typhoon/noseTyre" -> new Wheel(3.6f,-50.23f,3.6f,true);
                case "typhoon/mainTyreL","typhoon/mainTyreR" -> new Wheel(5.15f,24.3f,5.15f,false);
                case "j15t/Tyre" -> i==3 || i==4?new Wheel(3.79f,-41.03f,3.65f,true):null;
                case "j15t/hqljkltl","j15t/hqljkltl2" -> i==1 || i==2?new Wheel(4.52f,52.7f,4.77f,false):null;
                case "j16/qqlj" -> i>=4 && i<=7?new Wheel(4.58731f,-51.80185f,4.62f,true):null;
                case "j16/group11","j16/group12" -> i==2 || i==3?new Wheel(6.47952f,40.56105f,6.36f,false):null;
                case "j10c/Tyre" -> i<=3?new Wheel(3.98288f,-14.36535f,2.92f,true):null;
                case "j10c/LeftTyre","j10c/RightTyre" -> i==1 || i==2?new Wheel(5.50964f,44.60602f,4.43f,false):null;
                case "f15ex/group11" -> i==1 || i==6?new Wheel(4.33f,-52.69f,4.3f,true):null;
                case "f15ex/group12","f15ex/group13" -> i==3 || i==4?new Wheel(4.82f,29.86f,5,false):null;
                case "f16c/bone17" -> i==2 || i==5?new Wheel(3.268f,-49.16f,3.98f,true):null;
                case "f16c/bone7","f16c/bone11" -> i==3 || i==4?new Wheel(4.856f,25.18f,4.82f,false):null;
                default -> null;
            };
        }
        void apply(PoseStack stack,ControlSurfaces.Controls controls,float phase) {
            stack.translate(0,y*UNIT,z*UNIT);
            if(nose && phase==0 && controls.grounded())
                stack.mulPose(com.mojang.math.Axis.YP.rotationDegrees(-32*controls.yaw()));
            if(radius>0) {
                double angle=-controls.travel()/(radius*UNIT*Aircraft.SCALE);
                stack.mulPose(com.mojang.math.Axis.XP.rotation((float)(angle%(Math.PI*2))));
            }
            stack.translate(0,-y*UNIT,-z*UNIT);
        }
    }

    record Face(Vertex a, Vertex b, Vertex c, Vertex d) {
        void glass(PoseStack.Pose pose,VertexConsumer buffer) {
            a.glass(pose,buffer);
            b.glass(pose,buffer);
            c.glass(pose,buffer);
            d.glass(pose,buffer);
        }
        void put(PoseStack.Pose pose,VertexConsumer buffer,int light,int color) {
            a.put(pose,buffer,light,color);
            b.put(pose,buffer,light,color);
            c.put(pose,buffer,light,color);
            d.put(pose,buffer,light,color);
        }
        Face reversed() { return c==d ? new Face(a,c,b,b) : new Face(a,d,c,b); }
    }

    record Vertex(Vector3f point, Vector3f normal, float u, float v) {
        void glass(PoseStack.Pose pose,VertexConsumer buffer) {
            buffer.addVertex(pose,point).setUv(u,v).setColor(0xe8ffffff);
        }
        void put(PoseStack.Pose pose, VertexConsumer buffer, int light,int color) {
            buffer.addVertex(pose, point).setColor(color).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(pose, normal.x, normal.y, normal.z);
        }
    }

    private enum Direction {
        // Source-space face order, before any per-model coordinate conversion.
        NORTH("north", 0, 0, -1, 3, 2, 1, 0),
        SOUTH("south", 0, 0, 1, 6, 7, 4, 5),
        WEST("west", 1, 0, 0, 2, 6, 5, 1),
        EAST("east", -1, 0, 0, 7, 3, 0, 4),
        UP("up", 0, 1, 0, 7, 6, 2, 3),
        DOWN("down", 0, -1, 0, 0, 1, 5, 4);

        final String name;
        final int nx, ny, nz;
        final int[] indices;

        Direction(String name, int nx, int ny, int nz, int... indices) {
            this.name = name;
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
            this.indices = indices;
        }
    }
}
