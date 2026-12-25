package com.theback.parity.mixin;

import com.sp.world.generation.chunk_generator.Level2ChunkGenerator;
import com.theback.parity.ParityRng;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = Level2ChunkGenerator.class, remap = false)
public abstract class Level2ChunkGeneratorRngMixin {
    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/math/random/Random;create()Lnet/minecraft/util/math/random/Random;"
            ),
            remap = false
    )
    private Random parity$redirectInitRandomCreate() {
        return ParityRng.nextInitRandom("Level2ChunkGenerator");
    }

    @Redirect(
            method = "getRoom",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/math/random/Random;create()Lnet/minecraft/util/math/random/Random;"
            ),
            remap = false
    )
    private Random parity$redirectRandomCreate() {
        return ParityRng.nextRandom();
    }
}
