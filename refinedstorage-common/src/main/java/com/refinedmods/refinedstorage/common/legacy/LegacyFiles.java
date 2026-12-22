package com.refinedmods.refinedstorage.common.legacy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the data files of Refined Storage 1. They are only read, never changed or removed.
 */
final class LegacyFiles {
    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyFiles.class);

    private LegacyFiles() {
    }

    @Nullable
    static LegacyFile read(final ServerLevel level, final String name) {
        final Path root = level.getServer().getWorldPath(LevelResource.ROOT);
        final ResourceKey<Level> dimension = level.dimension();
        final Path dimensionFolder = DimensionType.getStorageFolder(dimension, root);
        final Path oldFolder = getOldFolder(root, dimension);
        for (final Path folder : oldFolder == null ? List.of(dimensionFolder) : List.of(dimensionFolder, oldFolder)) {
            final Path data = folder.resolve("data");
            for (final Path path : List.of(
                data.resolve("refinedstorage_" + name + ".dat"),
                data.resolve("refinedstorage").resolve(name + ".dat"),
                data.resolve("minecraft").resolve("refinedstorage_" + name + ".dat")
            )) {
                if (Files.isRegularFile(path)) {
                    return readFile(path);
                }
            }
        }
        return null;
    }

    @Nullable
    private static Path getOldFolder(final Path root, final ResourceKey<Level> dimension) {
        if (dimension == Level.OVERWORLD) {
            return root;
        } else if (dimension == Level.NETHER) {
            return root.resolve("DIM-1");
        } else if (dimension == Level.END) {
            return root.resolve("DIM1");
        }
        return null;
    }

    @Nullable
    private static LegacyFile readFile(final Path path) {
        try {
            final CompoundTag tag = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
            return new LegacyFile(
                path,
                tag.getCompoundOrEmpty("data"),
                tag.getIntOr("DataVersion", LegacyItems.DATA_VERSION)
            );
        } catch (final IOException e) {
            LOGGER.error("Could not read the Refined Storage 1 data in {}", path, e);
            return null;
        }
    }

    record LegacyFile(Path path, CompoundTag data, int dataVersion) {
    }
}
