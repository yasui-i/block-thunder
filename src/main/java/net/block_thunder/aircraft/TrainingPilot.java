package net.block_thunder.aircraft;

import net.block_thunder.BlockThunder;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

import static net.block_thunder.network.FlightNetwork.*;

/** A temporary, unarmed test flight. Only commands the normal flight controls. */
public record TrainingPilot(UUID owner,UUID host,Pattern pattern,float heading,double altitude) {
    private static final double CRUISE=650.0/72;

    public static Aircraft create(ServerPlayer pilot,Aircraft host,Training request) {
        var level=pilot.serverLevel();
        var target=BlockThunder.type(request.frame()).create(level);
        if(target==null)return null;
        float yaw=host.getYRot();
        Vec3 start=host.position().add(Attitude.direction(yaw,0).scale(request.distance()));
        // Pass just to starboard on a head-on run instead of ramming a
        // level, stationary test aircraft on the original centreline.
        if(request.pattern()==Pattern.APPROACH)start=start.add(new Attitude(yaw,0,0).right().scale(20));
        // Remain clear of unknown terrain without generating a column to query its height.
        double y=Math.max(start.y,level.getMaxBuildHeight()+40);
        float heading=Mth.wrapDegrees(yaw+(request.pattern()==Pattern.APPROACH?180:0));
        target.moveTo(start.x,y,start.z,heading,0);
        if(!level.getWorldBorder().isWithinBounds(target.getBoundingBox()))return null;
        target.setDeltaMovement(Attitude.direction(heading,0).scale(CRUISE));
        target.startTraining(new TrainingPilot(pilot.getUUID(),host.getUUID(),request.pattern(),heading,y));
        return target;
    }

    boolean control(Aircraft plane) {
        var player=plane.level().getPlayerByUUID(owner);
        if(player==null || !player.isAlive() || !(player.getVehicle() instanceof Aircraft hostPlane)
                || !hostPlane.getUUID().equals(host) || !hostPlane.isAlive() || plane.isVehicle()
                || plane.tickCount>=20*300 || plane.onGround() || plane.distanceToSqr(hostPlane)>60_000.0*60_000
                || !plane.level().getWorldBorder().isWithinBounds(plane.getBoundingBox()))return false;
        double seconds=plane.tickCount/20.;
        double weave=pattern==Pattern.WEAVE?Math.sin(seconds*Math.PI/7):0;
        float turn=switch(pattern) {
            case CIRCLE -> plane.getYRot()+16;
            case WEAVE -> heading+(float)(weave*32);
            default -> heading;
        };
        double height=altitude+weave*90;
        double correction=(height-plane.getY())*.045-plane.getDeltaMovement().y*1.3;
        float pitch=(float)-Mth.clamp(correction,-12,12);
        double error=CRUISE-plane.getDeltaMovement().length();
        double command=Mth.clamp((plane.airframe()==Airframe.F16C?.34:.31)+error*.65
            +Math.abs(plane.bank())*.003,0,1.1);
        int power=plane.throttle()<command-.025?THROTTLE_UP:plane.throttle()>command+.025?THROTTLE_DOWN:0;
        plane.acceptControls(turn,pitch,power);
        return true;
    }
}
