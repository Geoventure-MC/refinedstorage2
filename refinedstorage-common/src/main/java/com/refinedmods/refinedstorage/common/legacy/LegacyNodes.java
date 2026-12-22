package com.refinedmods.refinedstorage.common.legacy;

import com.refinedmods.refinedstorage.common.detector.DetectorBlock;
import com.refinedmods.refinedstorage.common.support.AbstractCableLikeBlockEntity;
import com.refinedmods.refinedstorage.common.support.direction.DefaultDirectionType;
import com.refinedmods.refinedstorage.common.util.PlatformUtil;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Containers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Refined Storage 1 kept the configuration of its blocks in a file per dimension, instead of in the block entity.
 * A block entity that was not saved by this version gets its configuration from there.
 */
public final class LegacyNodes {
    /**
     * Present in every block entity that was saved by this version.
     */
    public static final String TAG_MARKER = "rs2";

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyNodes.class);
    private static final Map<ServerLevel, Nodes> NODES = Collections.synchronizedMap(new WeakHashMap<>());

    private LegacyNodes() {
    }

    /**
     * Loads the legacy configuration, if there is any. Must be called before the block entity has a level.
     */
    public static void convert(final ServerLevel level, final BlockEntity blockEntity) {
        final Identifier type = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType());
        if (type == null) {
            return;
        }
        final Nodes nodes = NODES.computeIfAbsent(level, LegacyNodes::load);
        final long pos = blockEntity.getBlockPos().asLong();
        final LegacyConversion conversion = new LegacyConversion(level.registryAccess(), nodes.dataVersion);
        if (type.getPath().endsWith("controller")) {
            final CompoundTag network = nodes.networks.get(pos);
            if (network == null) {
                return;
            }
            conversion.controller(network);
        } else {
            final CompoundTag node = nodes.nodes.get(pos);
            if (node == null || !type.equals(getCurrentType(node.getStringOr("Id", "")))) {
                return;
            }
            conversion.node(LegacyIds.path(node.getStringOr("Id", "")), node.getCompoundOrEmpty("Data"), level);
        }
        apply(level, blockEntity, conversion);
    }

    /**
     * Converts a portable grid, the only block that kept its data in the block entity.
     */
    public static void convertPortableGrid(final ServerLevel level,
                                           final BlockEntity blockEntity,
                                           final CompoundTag data) {
        final LegacyConversion conversion = new LegacyConversion(level.registryAccess(), LegacyItems.DATA_VERSION);
        conversion.portableGrid(data);
        apply(level, blockEntity, conversion);
    }

    /**
     * Reads the data that is needed by {@link #convertPortableGrid}.
     */
    @Nullable
    public static CompoundTag readPortableGrid(final ValueInput input) {
        if (input.getBooleanOr(TAG_MARKER, false)) {
            return null;
        }
        return input.read("Inventory_0", CompoundTag.CODEC.listOf()).map(items -> {
            final CompoundTag data = new CompoundTag();
            data.store("Inventory_0", CompoundTag.CODEC.listOf(), items);
            data.putInt("RedstoneMode", input.getIntOr("RedstoneMode", 0));
            data.putInt("Energy", input.getIntOr("Energy", 0));
            return data;
        }).orElse(null);
    }

    private static void apply(final ServerLevel level,
                              final BlockEntity blockEntity,
                              final LegacyConversion conversion) {
        LOGGER.debug("Converting legacy block entity {} with {}", blockEntity, conversion.getResult());
        blockEntity.loadWithComponents(TagValueInput.create(
            ProblemReporter.DISCARDING,
            level.registryAccess(),
            conversion.getResult()
        ));
        final MinecraftServer server = level.getServer();
        server.schedule(server.wrapRunnable(() -> afterLoad(level, blockEntity, conversion.getOverflow())));
    }

    private static void afterLoad(final ServerLevel level,
                                  final BlockEntity blockEntity,
                                  final List<ItemStack> overflow) {
        final BlockPos pos = blockEntity.getBlockPos();
        if (blockEntity.isRemoved() || !level.isLoaded(pos)) {
            return;
        }
        blockEntity.setChanged();
        for (final ItemStack stack : overflow) {
            Containers.dropItemStack(level, pos.getX(), pos.getY() + 1D, pos.getZ(), stack);
        }
        overflow.clear();
        final BlockState state = blockEntity.getBlockState();
        if (state.getBlock() instanceof DetectorBlock) {
            // It could only be placed on the floor.
            level.setBlockAndUpdate(
                pos,
                state.setValue(DefaultDirectionType.FACE_CLICKED.getProperty(), Direction.DOWN)
            );
        }
        updateConnections(level, blockEntity);
        for (final Direction direction : Direction.values()) {
            final BlockPos neighborPos = pos.relative(direction);
            if (level.isLoaded(neighborPos)) {
                updateConnections(level, level.getBlockEntity(neighborPos));
            }
        }
    }

    private static void updateConnections(final ServerLevel level, @Nullable final BlockEntity blockEntity) {
        if (!(blockEntity instanceof AbstractCableLikeBlockEntity<?> cable)) {
            return;
        }
        for (final Direction direction : Direction.values()) {
            if (!level.isLoaded(cable.getBlockPos().relative(direction))) {
                return;
            }
        }
        cable.updateConnections();
        PlatformUtil.sendBlockUpdateToClient(level, cable.getBlockPos());
    }

    @Nullable
    private static Identifier getCurrentType(final String nodeId) {
        final Identifier id = Identifier.tryParse(nodeId);
        return id == null ? null : LegacyIds.getBlockEntities().getOrDefault(id, id);
    }

    private static Nodes load(final ServerLevel level) {
        final LegacyFiles.LegacyFile nodesFile = LegacyFiles.read(level, "nodes");
        final LegacyFiles.LegacyFile networksFile = LegacyFiles.read(level, "networks");
        final Map<Long, CompoundTag> nodes = new HashMap<>();
        final Map<Long, CompoundTag> networks = new HashMap<>();
        if (nodesFile != null) {
            nodesFile.data().getListOrEmpty("Nodes").compoundStream()
                .forEach(node -> nodes.put(node.getLongOr("Pos", 0), node));
        }
        if (networksFile != null) {
            networksFile.data().getListOrEmpty("Networks").compoundStream()
                .forEach(network -> networks.put(network.getLongOr("Pos", 0), network.getCompoundOrEmpty("Data")));
        }
        if (nodesFile != null || networksFile != null) {
            LOGGER.info("Found {} blocks and {} networks of Refined Storage 1 in {}",
                nodes.size(), networks.size(), level.dimension().identifier());
        }
        return new Nodes(
            nodesFile == null ? LegacyItems.DATA_VERSION : nodesFile.dataVersion(),
            nodes,
            networks
        );
    }

    private record Nodes(int dataVersion, Map<Long, CompoundTag> nodes, Map<Long, CompoundTag> networks) {
    }
}
