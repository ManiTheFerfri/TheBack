package com.theback.carrier;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable data records mirroring {@code resourcepack/carrier-manifest.json}.
 */
public final class CarrierDefinition {
    private CarrierDefinition() {}

    public record PbrConfig(
            boolean enabled,
            boolean enableHeight,
            double depthMult,
            double zoom,
            int resolution
    ) {}

    public record CarrierState(
            int stateId,
            String upstreamBlockId,
            Map<String, String> when,
            String category,
            String carrierType,
            String collider,
            Double narrowHalfWidth,
            String soundGroup,
            PbrConfig pbr,
            String carrierBlock,
            Map<String, String> carrierProps,
            String model,
            String itemModel,
            Integer legacyCmd,
            int mcEntity,
            int yRot,
            int xRot,
            Integer lightLeaseLevel
    ) {
        public CarrierState {
            Objects.requireNonNull(upstreamBlockId, "upstreamBlockId");
            when = Map.copyOf(Objects.requireNonNull(when, "when"));
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(carrierType, "carrierType");
            Objects.requireNonNull(collider, "collider");
            Objects.requireNonNull(soundGroup, "soundGroup");
            Objects.requireNonNull(pbr, "pbr");
            carrierProps = Map.copyOf(Objects.requireNonNull(carrierProps, "carrierProps"));
            Objects.requireNonNull(model, "model");
        }
    }

    public record ItemEntry(
            String id,
            String baseMaterial,
            int legacyCmd,
            String model
    ) {
        public ItemEntry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(baseMaterial, "baseMaterial");
            Objects.requireNonNull(model, "model");
        }
    }

    public record NoteBlockKey(String instrument, int note) {
        public NoteBlockKey {
            Objects.requireNonNull(instrument, "instrument");
            instrument = instrument.toLowerCase(Locale.ROOT);
        }
    }

    public record NbtRule(
            Map<String, String> match,
            String targetVisual,
            String model
    ) {
        public NbtRule {
            match = Map.copyOf(Objects.requireNonNull(match, "match"));
            Objects.requireNonNull(targetVisual, "targetVisual");
            Objects.requireNonNull(model, "model");
        }
    }

    public record BlockDefinition(
            String id,
            String category,
            String carrierType,
            String collider,
            Double narrowHalfWidth,
            String soundGroup,
            PbrConfig pbr,
            List<CarrierState> states,
            Set<String> blockAliases,
            List<NbtRule> nbtRules
    ) {
        public BlockDefinition {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(carrierType, "carrierType");
            Objects.requireNonNull(collider, "collider");
            Objects.requireNonNull(soundGroup, "soundGroup");
            Objects.requireNonNull(pbr, "pbr");
            states = List.copyOf(Objects.requireNonNull(states, "states"));
            blockAliases = Set.copyOf(Objects.requireNonNull(blockAliases, "blockAliases"));
            nbtRules = List.copyOf(Objects.requireNonNull(nbtRules, "nbtRules"));
        }
    }
}
