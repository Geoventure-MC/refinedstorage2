package com.refinedmods.refinedstorage.common.legacy;

import com.refinedmods.refinedstorage.api.core.Action;
import com.refinedmods.refinedstorage.api.resource.ResourceKey;
import com.refinedmods.refinedstorage.api.storage.Actor;
import com.refinedmods.refinedstorage.common.api.storage.SerializableStorage;
import com.refinedmods.refinedstorage.common.api.storage.StorageContents;
import com.refinedmods.refinedstorage.common.api.storage.StorageRepository;
import com.refinedmods.refinedstorage.common.api.storage.StorageType;
import com.refinedmods.refinedstorage.common.storage.StorageTypes;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.refinedmods.refinedstorage.common.support.resource.ResourceCodecs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static com.refinedmods.refinedstorage.common.util.IdentifierUtil.createIdentifier;

/**
 * Imports the contents of the disks and storage blocks of Refined Storage 1, once.
 * Resources that do not exist (yet) are remembered, and tried again on each start.
 */
public final class LegacyStorages {
    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyStorages.class);
    private static final Map<Long, Long> CAPACITIES = Map.of(
        1000L, 1024L,
        4000L, 4096L,
        16000L, 16384L,
        64000L, 65536L
    );

    private LegacyStorages() {
    }

    public static void importStorages(final ServerLevel overworld, final StorageRepository repository) {
        final State state = overworld.getDataStorage().computeIfAbsent(State.TYPE);
        if (!isDone(state, repository)) {
            final LegacyFiles.LegacyFile file = LegacyFiles.read(overworld, "disks");
            if (file != null) {
                importFile(file, state, repository, overworld.registryAccess());
            }
        } else if (!state.pending.isEmpty()) {
            retryPending(state, repository, overworld.registryAccess());
        }
    }

    private static boolean isDone(final State state, final StorageRepository repository) {
        // If none of the imported storages are here, then the server stopped before they were saved.
        return state.done && (state.imported.isEmpty()
            || state.imported.stream().anyMatch(id -> repository.get(id).isPresent()));
    }

    private static void importFile(final LegacyFiles.LegacyFile file,
                                   final State state,
                                   final StorageRepository repository,
                                   final HolderLookup.Provider registries) {
        state.imported.clear();
        state.pending.clear();
        file.data().getListOrEmpty("Disks").compoundStream().forEach(disk -> {
            final UUID id = LegacyItems.readId(disk, "Id").orElse(null);
            if (id == null || repository.get(id).isPresent()) {
                return;
            }
            final boolean fluid = "refinedstorage:fluid".equals(disk.getStringOr("Type", ""));
            final StorageType type = fluid ? StorageTypes.FLUID : StorageTypes.ITEM;
            final StorageContents contents = createContents(
                type,
                disk.getCompoundOrEmpty("Data"),
                fluid,
                file.dataVersion(),
                registries,
                entry -> state.pending.add(new Pending(id, fluid, file.dataVersion(), entry))
            );
            repository.set(id, type.create(contents, repository::markAsChanged));
            state.imported.add(id);
        });
        state.done = true;
        state.setDirty();
        repository.markAsChanged();
        LOGGER.info(
            "Imported {} storages of Refined Storage 1 from {}, {} resources could not be converted",
            state.imported.size(),
            file.path(),
            state.pending.size()
        );
    }

    private static StorageContents createContents(final StorageType type,
                                                  final CompoundTag data,
                                                  final boolean fluid,
                                                  final int dataVersion,
                                                  final HolderLookup.Provider registries,
                                                  final Consumer<CompoundTag> failed) {
        final Map<ResourceKey, Long> amounts = new LinkedHashMap<>();
        data.getListOrEmpty(fluid ? "Fluids" : "Items").compoundStream().forEach(entry -> {
            final long amount = getAmount(entry, fluid);
            if (amount <= 0) {
                return;
            }
            final ResourceKey resource = parse(entry, fluid, dataVersion, registries);
            if (resource == null) {
                failed.accept(entry.copy());
            } else {
                amounts.merge(resource, amount, Long::sum);
            }
        });
        final long capacity = data.getIntOr("Capacity", -1);
        final long total = amounts.values().stream().mapToLong(Long::longValue).sum();
        final long newCapacity = fluid ? capacity : CAPACITIES.getOrDefault(capacity, capacity);
        final List<StorageContents.Stored> stored = new ArrayList<>();
        amounts.forEach((resource, amount) ->
            stored.add(new StorageContents.Stored(resource, amount, Optional.empty())));
        return new StorageContents(
            type,
            capacity < 0 ? Optional.empty() : Optional.of(Math.max(total, newCapacity)),
            stored
        );
    }

    private static long getAmount(final CompoundTag entry, final boolean fluid) {
        return entry.getIntOr(fluid ? "Amount" : "Quantity", 0);
    }

    @Nullable
    private static ResourceKey parse(final CompoundTag entry,
                                     final boolean fluid,
                                     final int dataVersion,
                                     final HolderLookup.Provider registries) {
        if (fluid) {
            return ResourceCodecs.FLUID_CODEC
                .parse(registries.createSerializationContext(NbtOps.INSTANCE), LegacyItems.createFluid(entry))
                .resultOrPartial(error -> LOGGER.warn("Could not convert legacy fluid {}: {}", entry, error))
                .orElse(null);
        }
        final CompoundTag old = new CompoundTag();
        old.putString("id", entry.getStringOr("Id", ""));
        old.putByte("Count", (byte) 1);
        entry.getCompound("NBT").ifPresent(tag -> old.put("tag", tag));
        final ItemStack stack = LegacyItems.parse(old, dataVersion, registries);
        return stack.isEmpty() ? null : ItemResource.ofItemStack(stack);
    }

    private static void retryPending(final State state,
                                     final StorageRepository repository,
                                     final HolderLookup.Provider registries) {
        final int before = state.pending.size();
        state.pending.removeIf(pending -> {
            final Optional<SerializableStorage> storage = repository.get(pending.storageId);
            if (storage.isEmpty()) {
                return false;
            }
            final ResourceKey resource = parse(pending.entry, pending.fluid, pending.dataVersion, registries);
            if (resource == null) {
                return false;
            }
            final long amount = getAmount(pending.entry, pending.fluid);
            final long inserted = storage.get().insert(resource, amount, Action.EXECUTE, Actor.EMPTY);
            if (inserted > 0 && inserted < amount) {
                pending.entry.putInt(pending.fluid ? "Amount" : "Quantity", (int) (amount - inserted));
                state.setDirty();
            }
            return inserted == amount;
        });
        if (before != state.pending.size()) {
            state.setDirty();
            repository.markAsChanged();
            LOGGER.info("Converted {} remaining resources of Refined Storage 1", before - state.pending.size());
        }
    }

    private record Pending(UUID storageId, boolean fluid, int dataVersion, CompoundTag entry) {
        private static final Codec<Pending> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("storage").forGetter(Pending::storageId),
            Codec.BOOL.fieldOf("fluid").forGetter(Pending::fluid),
            Codec.INT.fieldOf("version").forGetter(Pending::dataVersion),
            CompoundTag.CODEC.fieldOf("entry").forGetter(Pending::entry)
        ).apply(instance, Pending::new));
    }

    private static final class State extends SavedData {
        private static final Codec<State> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.BOOL.fieldOf("done").forGetter(state -> state.done),
            UUIDUtil.CODEC.listOf().fieldOf("imported").forGetter(state -> state.imported),
            Pending.CODEC.listOf().fieldOf("pending").forGetter(state -> state.pending)
        ).apply(instance, State::new));
        @SuppressWarnings("ConstantConditions") // Data fix type is null safe
        private static final SavedDataType<State> TYPE = new SavedDataType<>(
            createIdentifier("legacy_import"),
            State::new,
            CODEC,
            null
        );

        private final List<UUID> imported;
        private final List<Pending> pending;
        private boolean done;

        private State() {
            this(false, List.of(), List.of());
        }

        private State(final boolean done, final List<UUID> imported, final List<Pending> pending) {
            this.done = done;
            this.imported = new ArrayList<>(imported);
            this.pending = new ArrayList<>(pending);
        }
    }
}
