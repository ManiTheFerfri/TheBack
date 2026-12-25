package com.theback.parity.mixin;

import com.sp.world.generation.chunk_generator.PoolroomsChunkGenerator;
import com.theback.parity.ParityRng;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PoolroomsChunkGenerator.class, remap = false)
public abstract class PoolroomsChunkGeneratorVisitMixin {
    @Inject(method = "generate", at = @At("HEAD"), remap = false)
    private void parity$enterGenerate(StructureWorldAccess world, Chunk chunk, CallbackInfo ci) {
        ParityRng.enterGenerate("poolrooms", chunk.getPos().x, chunk.getPos().z);
    }

    @Inject(method = "generate", at = @At("RETURN"), remap = false)
    private void parity$exitGenerate(StructureWorldAccess world, Chunk chunk, CallbackInfo ci) {
        ParityRng.exitGenerate();
    }
}
