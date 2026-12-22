package com.refinedmods.refinedstorage.common.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.Dynamic;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Converts the item data of Refined Storage 1 (1.20.1) to the data components that are used now.
 */
public final class LegacyItems {
    static final int DATA_VERSION = 3465;

    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyItems.class);
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final String ENERGY = "refinedstorage:energy";
    private static final Set<String> NETWORK_ITEMS = Set.of(
        "wireless_grid",
        "creative_wireless_grid",
        "wireless_fluid_grid",
        "creative_wireless_fluid_grid",
        "wireless_crafting_monitor",
        "creative_wireless_crafting_monitor"
    );
    private static final Set<String> VIEW_KEYS = Set.of(
        "ViewType", "SortingType", "SortingDirection", "SearchBoxMode", "TabSelected", "TabPage", "Size"
    );
    private static final int MATRIX_SIZE = 81;
    // In the order of the identifiers of Refined Storage 1.
    private static final List<String> PERMISSIONS = List.of(
        "insert", "extract", "autocrafting", "open", "build", "security"
    );

    private LegacyItems() {
    }

    /**
     * Converts and removes the data that belongs to Refined Storage 1. Unknown data is left in the tag.
     *
     * @param id  the item ID, as saved
     * @param tag the item tag, will be modified
     * @return the data components that replace it
     */
    public static CompoundTag extractComponents(final String id, final CompoundTag tag) {
        final CompoundTag components = new CompoundTag();
        if (!LegacyIds.isOurs(id) || tag.isEmpty()) {
            return components;
        }
        final String path = LegacyIds.path(id);
        if (path.endsWith("_storage_disk") || path.endsWith("_storage_block")) {
            readId(tag, "Id").ifPresent(uuid -> {
                components.store("refinedstorage:storage_reference", UUIDUtil.CODEC, uuid);
                tag.remove("Id");
            });
        } else if (NETWORK_ITEMS.contains(path)) {
            extractLocation(tag, components, "Node");
            extractEnergy(tag, components);
            VIEW_KEYS.forEach(tag::remove);
        } else if ("network_card".equals(path)) {
            extractLocation(tag, components, "Receiver");
        } else if ("security_card".equals(path)) {
            extractSecurityCard(tag, components);
        } else if ("pattern".equals(path)) {
            extractPattern(tag, components);
        } else {
            extractBlockEntity(id, path, tag, components);
        }
        return components;
    }

    private static void extractBlockEntity(final String id,
                                           final String path,
                                           final CompoundTag tag,
                                           final CompoundTag components) {
        if (path.endsWith("portable_grid")) {
            extractPortableGrid(id, tag, components);
        } else if (path.endsWith("controller")) {
            extractEnergyIntoBlockEntity("refinedstorage:" + (path.contains("creative")
                ? "creative_controller" : "controller"), tag, components);
        }
    }

    /**
     * Converts an item that already has data components, but of which our data was kept as custom data.
     *
     * @param item the saved item, will be modified
     */
    public static void convertCustomData(final CompoundTag item) {
        final String id = item.getStringOr("id", "");
        final CompoundTag components = item.getCompoundOrEmpty("components");
        final CompoundTag customData = components.getCompoundOrEmpty(CUSTOM_DATA);
        if (!LegacyIds.isOurs(id) || customData.isEmpty()) {
            return;
        }
        final CompoundTag converted = extractComponents(id, customData);
        if (customData.isEmpty()) {
            components.remove(CUSTOM_DATA);
        }
        components.merge(converted);
    }

    static Optional<UUID> readId(final CompoundTag tag, final String key) {
        return tag.read(key, UUIDUtil.CODEC);
    }

    private static void extractEnergy(final CompoundTag tag, final CompoundTag components) {
        tag.getInt("Energy").ifPresent(energy -> components.putLong(ENERGY, energy));
        tag.remove("Energy");
    }

    private static void extractEnergyIntoBlockEntity(final String blockEntityId,
                                                     final CompoundTag tag,
                                                     final CompoundTag components) {
        tag.getInt("Energy").filter(energy -> energy > 0).ifPresent(energy -> {
            final CompoundTag blockEntity = new CompoundTag();
            blockEntity.putString("id", blockEntityId);
            blockEntity.putLong("stored", energy);
            blockEntity.putBoolean(LegacyNodes.TAG_MARKER, true);
            components.put("minecraft:block_entity_data", blockEntity);
        });
        tag.remove("Energy");
    }

    private static void extractLocation(final CompoundTag tag, final CompoundTag components, final String prefix) {
        final Optional<Integer> x = tag.getInt(prefix + "X");
        final Optional<Integer> y = tag.getInt(prefix + "Y");
        final Optional<Integer> z = tag.getInt(prefix + "Z");
        final Optional<String> dimension = tag.getString("Dimension");
        if (x.isEmpty() || y.isEmpty() || z.isEmpty() || dimension.isEmpty()) {
            return;
        }
        final CompoundTag location = new CompoundTag();
        location.putString("dimension", dimension.get());
        location.store("pos", BlockPos.CODEC, new BlockPos(x.get(), y.get(), z.get()));
        components.put("refinedstorage:network_location", location);
        List.of(prefix + "X", prefix + "Y", prefix + "Z", "Dimension").forEach(tag::remove);
    }

    private static void extractSecurityCard(final CompoundTag tag, final CompoundTag components) {
        final Optional<String> owner = tag.getString("Owner");
        owner.ifPresent(value -> {
            try {
                final CompoundTag player = new CompoundTag();
                player.store("playerId", UUIDUtil.CODEC, UUID.fromString(value));
                player.putString("playerName", tag.getStringOr("OwnerName", value));
                components.put("refinedstorage:security_card_bound_player", player);
            } catch (final IllegalArgumentException e) {
                LOGGER.warn("Ignoring invalid security card owner {}", value);
            }
        });
        final CompoundTag permissions = new CompoundTag();
        for (int i = 0; i < PERMISSIONS.size(); ++i) {
            // A permission that was never touched was denied.
            permissions.putBoolean("refinedstorage:" + PERMISSIONS.get(i), tag.getBooleanOr("Permission_" + i, false));
            tag.remove("Permission_" + i);
        }
        components.put("refinedstorage:security_card_permissions", permissions);
        tag.remove("Owner");
        tag.remove("OwnerName");
    }

    private static void extractPortableGrid(final String id, final CompoundTag tag, final CompoundTag components) {
        final CompoundTag blockEntity = new CompoundTag();
        blockEntity.putString("id", id);
        final ListTag disks = new ListTag();
        tag.getListOrEmpty("Inventory_4").compoundStream().findFirst().flatMap(old -> convert(old, DATA_VERSION))
            .ifPresent(disk -> {
                final CompoundTag slot = new CompoundTag();
                slot.putInt("slot", 0);
                slot.put("item", disk);
                disks.add(slot);
            });
        blockEntity.put("inv", disks);
        blockEntity.putInt("rm", tag.getIntOr("RedstoneMode", 0));
        blockEntity.putLong("stored", tag.getIntOr("Energy", 0));
        blockEntity.putBoolean(LegacyNodes.TAG_MARKER, true);
        components.put("minecraft:block_entity_data", blockEntity);
        for (int i = 0; i <= 4; ++i) {
            tag.remove("Inventory_" + i);
        }
        VIEW_KEYS.forEach(tag::remove);
        List.of("RedstoneMode", "Energy", "ItemStorageTrackerId", "FluidStorageTrackerId").forEach(tag::remove);
    }

    private static void extractPattern(final CompoundTag tag, final CompoundTag components) {
        final boolean processing = tag.getBooleanOr("Processing", false);
        final Map<Integer, CompoundTag> inputs = new HashMap<>();
        final Map<Integer, CompoundTag> outputs = new HashMap<>();
        for (int i = 0; i < MATRIX_SIZE; ++i) {
            extractPatternSlot(tag, "Input_" + i, "FluidInput_" + i, i, inputs, processing);
            extractPatternSlot(tag, "Output_" + i, "FluidOutput_" + i, i, outputs, processing);
        }
        final boolean fuzzy = !tag.getBooleanOr("Exact", false);
        final CompoundTag allowedTags = tag.getCompoundOrEmpty("AllowedTags").copy();
        List.of("Processing", "Exact", "AllowedTags", "Version").forEach(tag::remove);
        if (inputs.isEmpty()) {
            return;
        }
        final CompoundTag state = new CompoundTag();
        state.store("id", UUIDUtil.CODEC, UUID.randomUUID());
        state.putString("type", processing ? "processing" : "crafting");
        components.put("refinedstorage:pattern_state", state);
        if (processing) {
            components.put("refinedstorage:processing_pattern_state",
                createProcessingPattern(inputs, outputs, allowedTags));
        } else {
            components.put("refinedstorage:crafting_pattern_state", createCraftingPattern(inputs, fuzzy));
        }
    }

    private static void extractPatternSlot(final CompoundTag tag,
                                           final String itemKey,
                                           final String fluidKey,
                                           final int slot,
                                           final Map<Integer, CompoundTag> slots,
                                           final boolean processing) {
        tag.getCompound(itemKey).flatMap(old -> convert(old, DATA_VERSION)).ifPresent(stack -> slots.put(
            slot,
            processing ? createItemAmount(stack) : stack
        ));
        if (processing) {
            tag.getCompound(fluidKey).flatMap(LegacyItems::createFluidAmount).ifPresent(
                fluid -> slots.put(slot, fluid)
            );
        }
        tag.remove(itemKey);
        tag.remove(fluidKey);
    }

    private static CompoundTag createCraftingPattern(final Map<Integer, CompoundTag> inputs, final boolean fuzzy) {
        final int left = inputs.keySet().stream().mapToInt(i -> i % 3).min().orElse(0);
        final int right = inputs.keySet().stream().mapToInt(i -> i % 3).max().orElse(0);
        final int top = inputs.keySet().stream().mapToInt(i -> i / 3).min().orElse(0);
        final int bottom = inputs.keySet().stream().mapToInt(i -> i / 3).max().orElse(0);
        final ListTag items = new ListTag();
        for (int y = top; y <= bottom; ++y) {
            for (int x = left; x <= right; ++x) {
                items.add(inputs.getOrDefault(y * 3 + x, new CompoundTag()));
            }
        }
        final CompoundTag input = new CompoundTag();
        input.putInt("width", right - left + 1);
        input.putInt("height", bottom - top + 1);
        input.put("items", items);
        final CompoundTag positioned = new CompoundTag();
        positioned.put("input", input);
        positioned.putInt("left", left);
        positioned.putInt("top", top);
        final CompoundTag pattern = new CompoundTag();
        pattern.putBoolean("fuzzyMode", fuzzy);
        pattern.put("input", positioned);
        return pattern;
    }

    private static CompoundTag createProcessingPattern(final Map<Integer, CompoundTag> inputs,
                                                       final Map<Integer, CompoundTag> outputs,
                                                       final CompoundTag allowedTags) {
        final ListTag ingredients = new ListTag();
        final ListTag results = new ListTag();
        for (int i = 0; i < MATRIX_SIZE; ++i) {
            final CompoundTag ingredient = new CompoundTag();
            if (inputs.containsKey(i)) {
                final CompoundTag amount = inputs.get(i);
                final boolean fluid = "refinedstorage:fluid".equals(
                    amount.getCompoundOrEmpty("resource").getStringOr("type", "")
                );
                final CompoundTag value = new CompoundTag();
                value.put("input", amount);
                value.put("allowedAlternativeIds", allowedTags
                    .getListOrEmpty(fluid ? "AllowedFluidTags" : "AllowedItemTags")
                    .getListOrEmpty(i).copy());
                ingredient.put("input", value);
            }
            ingredients.add(ingredient);
            final CompoundTag result = new CompoundTag();
            if (outputs.containsKey(i)) {
                result.put("resource", outputs.get(i));
            }
            results.add(result);
        }
        final CompoundTag pattern = new CompoundTag();
        pattern.put("ingredients", ingredients);
        pattern.put("outputs", results);
        return pattern;
    }

    private static CompoundTag createItemAmount(final CompoundTag stack) {
        final CompoundTag resource = new CompoundTag();
        resource.putString("type", "refinedstorage:item");
        resource.putString("item", stack.getStringOr("id", ""));
        resource.put("components", stack.getCompoundOrEmpty("components").copy());
        return createAmount(resource, stack.getIntOr("count", 1));
    }

    static Optional<CompoundTag> createFluidAmount(final CompoundTag old) {
        final String name = old.getStringOr("FluidName", "");
        final int amount = old.getIntOr("Amount", 0);
        if (name.isEmpty() || "minecraft:empty".equals(name) || amount <= 0) {
            return Optional.empty();
        }
        final CompoundTag resource = createFluid(old);
        resource.putString("type", "refinedstorage:fluid");
        return Optional.of(createAmount(resource, amount));
    }

    static CompoundTag createFluid(final CompoundTag old) {
        final CompoundTag resource = new CompoundTag();
        resource.putString("fluid", old.getStringOr("FluidName", ""));
        final CompoundTag components = new CompoundTag();
        old.getCompound("Tag").filter(tag -> !tag.isEmpty()).ifPresent(
            tag -> components.put(CUSTOM_DATA, tag.copy())
        );
        resource.put("components", components);
        return resource;
    }

    private static CompoundTag createAmount(final CompoundTag resource, final long amount) {
        final CompoundTag result = new CompoundTag();
        result.put("resource", resource);
        result.putLong("amount", amount);
        return result;
    }

    /**
     * Converts a saved item stack to the current format.
     */
    static Optional<CompoundTag> convert(final CompoundTag old, final int dataVersion) {
        final String id = old.getStringOr("id", "");
        if (id.isEmpty() || "minecraft:air".equals(id) || old.getIntOr("Count", 1) <= 0) {
            return Optional.empty();
        }
        final CompoundTag copy = old.copy();
        copy.remove("Slot");
        copy.remove("ForgeCaps");
        final Tag result = DataFixers.getDataFixer().update(
            References.ITEM_STACK,
            new Dynamic<Tag>(NbtOps.INSTANCE, copy),
            dataVersion,
            SharedConstants.getCurrentVersion().dataVersion().version()
        ).getValue();
        return result.asCompound();
    }

    static ItemStack parse(final CompoundTag old, final int dataVersion, final HolderLookup.Provider registries) {
        return convert(old, dataVersion).map(tag -> ItemStack.CODEC
            .parse(registries.createSerializationContext(NbtOps.INSTANCE), tag)
            .resultOrPartial(error -> LOGGER.warn("Could not convert legacy item {}: {}", tag, error))
            .orElse(ItemStack.EMPTY)).orElse(ItemStack.EMPTY);
    }

    static List<ItemStack> parseInventory(final CompoundTag data,
                                          final String key,
                                          final int size,
                                          final int dataVersion,
                                          final HolderLookup.Provider registries) {
        final List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < size; ++i) {
            items.add(ItemStack.EMPTY);
        }
        data.getListOrEmpty(key).compoundStream().forEach(tag -> {
            final int slot = tag.getIntOr("Slot", -1);
            if (slot >= 0 && slot < size) {
                items.set(slot, parse(tag, dataVersion, registries));
            }
        });
        return items;
    }
}
