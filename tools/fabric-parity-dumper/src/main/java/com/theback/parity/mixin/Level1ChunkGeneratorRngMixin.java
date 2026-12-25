package com.theback.parity.mixin;

import com.sp.world.generation.chunk_generator.Level1ChunkGenerator;
import com.theback.parity.ParityRng;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = Level1ChunkGenerator.class, remap = false)
public abstract class Level1ChunkGeneratorRngMixin {
    @Redirect(
            method = "<init>",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/util/math/random/Random;create()Lnet/minecraft/util/math/random/Random;"
            ),
            remap = false
    )
    private Random parity$redirectInitRandomCreate() {
        return ParityRng.nextInitRandom("Level1ChunkGenerator");
    }
}
