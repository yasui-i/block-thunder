package net.block_thunder.client.effects;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.lang.reflect.Method;

/** Submit after the translucent airframes on every renderer, while scene depth
 * is still available. This also keeps the effects out of Iris material passes. */
public final class PlumePass {
    private record Iris(Object api, Method shadow, Method pack) {
        static Iris find() {
            try {
                var type=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                return new Iris(type.getMethod("getInstance").invoke(null),
                    type.getMethod("isRenderingShadowPass"),type.getMethod("isShaderPackInUse"));
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return null;
            }
        }
        boolean query(Method method) {
            try { return (boolean)method.invoke(api); }
            catch (ReflectiveOperationException unavailable) { return false; }
        }
    }
    private static final Iris IRIS=Iris.find();
    private static MultiBufferSource.BufferSource batch;
    // Keep the windscreen separate. Changing layers in an immediate buffer would
    // flush the pending smoke during the entity pass, before the sky composite.
    private static MultiBufferSource.BufferSource windscreen;
    private static boolean glassPending;
    public static VertexConsumer glass(RenderType surface) {
        if (windscreen==null) {
            // endBatch draws the shared canopy first and the fixed HUD layer
            // second. Neither material may flush early when switching textures.
            var fixed=new java.util.LinkedHashMap<RenderType,ByteBufferBuilder>();
            fixed.put(Plumes.COMBINER,new ByteBufferBuilder(4096));
            windscreen=MultiBufferSource.immediateWithBuffers(fixed,new ByteBufferBuilder(32768));
        }
        glassPending=true;
        return windscreen.getBuffer(surface);
    }
    private static boolean pending;

    public static boolean shadow() { return IRIS!=null && IRIS.query(IRIS.shadow); }
    public static boolean shaderPackActive() { return IRIS!=null && IRIS.query(IRIS.pack); }
    static VertexConsumer buffer(RenderType type) {
        if (batch==null) batch=MultiBufferSource.immediate(new ByteBufferBuilder(65536));
        pending=true;
        return batch.getBuffer(type);
    }

    public static void draw(RenderLevelStageEvent event) {
        if ((!pending && !glassPending) || shadow()) return;
        var stack=RenderSystem.getModelViewStack();
        stack.pushMatrix();
        RenderSystem.backupProjectionMatrix();
        try {
            stack.set(event.getModelViewMatrix());
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(event.getProjectionMatrix(),VertexSorting.DISTANCE_TO_ORIGIN);
            if(pending) {pending=false;batch.endBatch();}
            if(glassPending) {glassPending=false;windscreen.endBatch();}
        } finally {
            RenderSystem.restoreProjectionMatrix();
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
        }
    }
    private PlumePass() {}
}
