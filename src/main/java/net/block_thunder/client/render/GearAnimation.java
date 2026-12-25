package net.block_thunder.client.render;

import net.block_thunder.BlockThunder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.util.*;

/** Only the gear subtree is evaluated per frame. Coordinates are Bedrock pixels. */
final class GearAnimation {
    private record Key(float time, Vector3f value) {}
    private record Channel(List<Key> keys) {
        static Channel read(JsonElement node, float duration) {
            var keys = new ArrayList<Key>();
            if (node!=null && node.isJsonArray()) keys.add(new Key(0,vec(node.getAsJsonArray())));
            else if (node!=null) for (var entry:node.getAsJsonObject().entrySet())
                keys.add(new Key(Float.parseFloat(entry.getKey())/duration,vec(entry.getValue().getAsJsonArray())));
            keys.sort(Comparator.comparingDouble(Key::time));
            return new Channel(List.copyOf(keys));
        }

        void add(Vector3f out,float time) {
            if (keys.isEmpty()) return;
            Key a=keys.getFirst();
            if (time<=a.time) { out.add(a.value); return; }
            for (int i=1;i<keys.size();i++) {
                Key b=keys.get(i);
                if (time<=b.time) {
                    float f=(time-a.time)/(b.time-a.time);
                    out.fma(1-f,a.value).fma(f,b.value);
                    return;
                }
                a=b;
            }
            out.add(a.value);
        }
    }

    private record Track(Channel rotate, Channel move) {
        static Track read(JsonObject clip,String key) {
            var node=clip.getAsJsonObject("bones").getAsJsonObject(key);
            if(node==null) return null;
            float duration=clip.get("length").getAsFloat();
            return new Track(Channel.read(node.get("rotation"),duration),Channel.read(node.get("position"),duration));
        }
    }

    private record Bone(Vector3f pivot,Vector3f rest,Track up,Track down,float travel) {
        Vector3f rotation(float phase) {
            var angle=new Vector3f(rest);
            Track track=phase<0 ? down : up;
            if(track!=null) track.rotate.add(angle,phase<0 ? 1+phase : phase);
            // Keep the twin-wheel axle under the cockpit floor at full travel.
            angle.x*=travel;
            return angle.mul(Mth.DEG_TO_RAD);
        }
        void apply(PoseStack stack,float phase) {
            var angle=rotation(phase);
            var offset=new Vector3f(pivot);
            Track track=phase<0 ? down : up;
            if(track!=null) track.move.add(offset,phase<0 ? 1+phase : phase);
            stack.translate(offset.x/16,offset.y/16,offset.z/16);
            stack.mulPose(new Quaternionf().rotationZYX(-angle.z,angle.y,-angle.x));
            stack.translate(-pivot.x/16,-pivot.y/16,-pivot.z/16);
        }
    }

    private static Vector3f vec(JsonArray a) {
        return a==null ? new Vector3f() : new Vector3f(a.get(0).getAsFloat(),a.get(1).getAsFloat(),a.get(2).getAsFloat());
    }

    private final Map<String,Bone> bones=new HashMap<>();
    private final boolean reflectX;
    GearAnimation(ResourceManager resources,String asset,Map<String,JsonObject> model,boolean reflectX) throws IOException {
        this.reflectX=reflectX;
        String name=asset.equals("su30sm2")?"j16":asset;
        var path=BlockThunder.id("gear_clips/"+name+".json");
        if (resources.getResource(path).isEmpty()) return;
        try(var r=resources.openAsReader(path)) {
            var clips=JsonParser.parseReader(r).getAsJsonObject();
            for(var entry:model.entrySet()) {
                String id=entry.getKey();
                var node=entry.getValue();
                bones.put(id,new Bone(vec(node.getAsJsonArray("pivot")),vec(node.getAsJsonArray("rotation")),
                    Track.read(clips.getAsJsonObject("up"),id),Track.read(clips.getAsJsonObject("down"),id),
                    name.equals("j15t") && id.equals("Tyre") ? 95.5f/102.5f :
                    asset.equals("su30sm2") && id.equals("qqlj") ? 104.5f/99f : 1));
            }
        }
    }

    @FunctionalInterface
    interface Motion {
        void apply(PoseStack stack,float phase);
    }

    final class Chain implements Motion {
        private final List<Bone> nodes;
        private final int doorSide;
        Chain(List<Bone> nodes,int doorSide) { this.nodes=nodes; this.doorSide=doorSide; }
        @Override public void apply(PoseStack stack,float phase) {
            if(doorSide!=0) {
                // Both hinges follow the slope of the belly. Read the original
                // sequence for each direction so the doors clear the strut.
                var door=nodes.getLast();
                var track=phase<0?door.down:door.up;
                var rotation=new Vector3f();
                track.rotate.add(rotation,phase<0?1+phase:phase);
                float open=Mth.clamp(1+rotation.z/89.93998f,0,1);
                stack.translate(0,CarrierBay.Y/16,CarrierBay.Z/16);
                stack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-5));
                float hinge=doorSide*CarrierBay.HALF_WIDTH/16;
                stack.translate(hinge,.15f/16,0);
                stack.mulPose(com.mojang.math.Axis.ZP.rotationDegrees(doorSide*90*open));
                stack.translate(-hinge,-.15f/16,0);
                return;
            }
            // Animation keys still use the source axes. Conjugate the entire
            // chain including offsets, rotations and off-centre door pivots.
            if (reflectX) stack.scale(-1,1,1);
            for (var bone:nodes) bone.apply(stack,phase);
            if (reflectX) stack.scale(-1,1,1);
        }
    }

    // The J-15T Tyre clip rotates only about X. Its mounting lug moves with
    // the main strut, independently of nose-wheel steering and wheel spin.
    Motion carrierBrace(boolean sleeve) {
        var leg=bones.get("Tyre");
        float dy=17.17f-leg.pivot.y, dz=-41.5f-leg.pivot.z;
        float upperY=30.8f, upperZ=-22.3f;
        return (stack,phase)->{
            float a=-leg.rotation(phase).x;
            float cos=(float)Math.cos(a), sin=(float)Math.sin(a);
            float y=leg.pivot.y+cos*dy-sin*dz;
            float z=leg.pivot.z+sin*dy+cos*dz;
            // Two rigid lengths telescope between the moving lug and fixed belly pin.
            stack.translate(0,(sleeve?upperY:y)/16,(sleeve?upperZ:z)/16);
            stack.mulPose(com.mojang.math.Axis.XP.rotation(-(float)Math.atan2(upperY-y,upperZ-z)));
        };
    }

    Motion lowerDoor(int side) {
        var hinge=bones.get(side>0?"5":"8");
        if(hinge==null || hinge.up==null || hinge.down==null)return null;
        // Geometry is authored shut. Undo the closed pose before applying
        // the same pivot, translation and angle as the original outer leaf.
        float closed=hinge.rotation(1).z;
        var centre=new Vector3f(hinge.pivot);
        hinge.up.move.add(centre,1);
        return (stack,phase)->{
            hinge.apply(stack,phase);
            stack.translate(hinge.pivot.x/16,hinge.pivot.y/16,hinge.pivot.z/16);
            stack.mulPose(com.mojang.math.Axis.ZP.rotation(closed));
            stack.translate(-centre.x/16,-centre.y/16,-centre.z/16);
        };
    }

    Motion sukhoiDoor() {
        var hatch=bones.get("qjljcg");
        if(hatch==null || hatch.up==null || hatch.down==null)return null;
        // This skin is built in its closed position. Its starboard hinge
        // follows the belly slope in the reflected model coordinates.
        var axis=new Vector3f(0,.054f,1).normalize();
        return (stack,phase)->{
            var track=phase<0?hatch.down:hatch.up;
            var rotation=new Vector3f();
            track.rotate.add(rotation,phase<0?1+phase:phase);
            float open=Mth.clamp(1+rotation.z/73.13211f,0,1);
            stack.translate(5.4f/16,31.15f/16,-69.7f/16);
            stack.mulPose(new Quaternionf().rotationAxis(open*90*Mth.DEG_TO_RAD,axis));
            stack.translate(-5.4f/16,-31.15f/16,69.7f/16);
        };
    }

    boolean hasCarrierDoors() {
        var hatch=bones.get("ForwardHatch");
        return hatch!=null && hatch.up!=null && hatch.down!=null;
    }

    Chain carrierDoor(int side) {
        return new Chain(List.of(bones.get("ForwardHatch")),side);
    }

    Chain chain(List<String> lineage) {
        if(bones.isEmpty() || lineage.stream().noneMatch(k->bones.get(k).up!=null)) return null;
        return new Chain(lineage.reversed().stream().map(bones::get).filter(b->b.up!=null || b.rest.lengthSquared()>0).toList(),0);
    }
}
