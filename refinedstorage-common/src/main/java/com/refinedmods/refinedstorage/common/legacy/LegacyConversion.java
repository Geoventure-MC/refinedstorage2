package com.refinedmods.refinedstorage.common.legacy;

import com.refinedmods.refinedstorage.api.resource.ResourceAmount;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.api.support.resource.ResourceContainerContents;
import com.refinedmods.refinedstorage.common.content.DataComponents;
import com.refinedmods.refinedstorage.common.content.Items;
import com.refinedmods.refinedstorage.common.support.resource.ItemResource;
import com.refinedmods.refinedstorage.common.support.resource.ResourceCodecs;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Creates the block entity data that is used now, from the data of a single Refined Storage 1 block.
 */
final class LegacyConversion {
    private static final Logger LOGGER = LoggerFactory.getLogger(LegacyConversion.class);
    private static final int FILTER_SIZE = 9;
    private static final int UPGRADE_SIZE = 4;
    private static final int INTERFACE_SIZE = 9;
    private static final int DISK_DRIVE_SIZE = 8;
    private static final int DISK_INTERFACE_SIZE = 3;
    private static final int SECURITY_CARDS_SIZE = 18;
    private static final int MATRIX_SIZE = 81;

    private final HolderLookup.Provider registries;
    private final int dataVersion;
    private final CompoundTag result = new CompoundTag();
    private final List<ItemStack> overflow = new ArrayList<>();

    LegacyConversion(final HolderLookup.Provider registries, final int dataVersion) {
        this.registries = registries;
        this.dataVersion = dataVersion;
    }

    CompoundTag getResult() {
        return result;
    }

    /**
     * The items for which there is no place anymore, they are dropped on top of the block.
     */
    List<ItemStack> getOverflow() {
        return overflow;
    }

    void controller(final CompoundTag data) {
        result.putInt("rm", data.getIntOr("RedstoneMode", 0));
        result.putLong("stored", data.getIntOr("Energy", 0));
    }

    void portableGrid(final CompoundTag data) {
        controller(data);
        inventory("inv", items(data, "Inventory_0", 1));
    }

    void node(final String id, final CompoundTag data, final ServerLevel level) {
        result.putInt("rm", data.getIntOr("RedstoneMode", 0));
        LegacyItems.readId(data, "Owner").ifPresent(owner -> result.store("pbpid", UUIDUtil.CODEC, owner));
        if (id.endsWith("_storage_block")) {
            storageBlock(id, data, level);
            return;
        }
        if (id.endsWith("grid")) {
            final int filters = data.getListOrEmpty("Inventory_2").size();
            if (filters > 0) {
                LOGGER.warn("{} filter items of a legacy {} were not converted, they do not exist anymore",
                    filters, id);
            }
        }
        switch (id) {
            case "disk_drive" -> {
                inventory("inv", items(data, "Inventory_0", DISK_DRIVE_SIZE));
                filter(data, "Inventory_1", FILTER_SIZE);
                storage(data);
            }
            case "disk_manipulator" -> diskInterface(data);
            case "external_storage" -> {
                filter(data, "Inventory_0", FILTER_SIZE);
                storage(data);
            }
            case "importer", "exporter", "constructor", "destructor" -> {
                filter(data, "Inventory_0", FILTER_SIZE);
                filterMode(data);
                upgrades(items(data, "Inventory_1", UPGRADE_SIZE), UPGRADE_SIZE);
                result.putBoolean("di", data.getBooleanOr("Drop", false));
                result.putBoolean("pi", data.getBooleanOr("Pickup", false));
            }
            case "detector" -> {
                filter(data, "Inventory_0", 1);
                result.putDouble("amount", data.getIntOr("Amount", 0));
                result.putInt("mode", data.getIntOr("Mode", 1));
            }
            case "storage_monitor" -> filter(data, "Inventory_0", 1);
            case "interface" -> itemInterface(data);
            case "fluid_interface" -> fluidInterface(data);
            case "crafter" -> crafter(data);
            case "crafting_grid" -> inventory("matrix", items(data, "Inventory_0", 9));
            case "pattern_grid" -> patternGrid(data);
            case "network_transmitter" -> inventory("nc", items(data, "Inventory_0", 1));
            case "wireless_transmitter" -> upgrades(items(data, "Inventory_0", UPGRADE_SIZE), UPGRADE_SIZE);
            case "security_manager" -> securityManager(data);
            // It used to connect everything around it.
            case "relay" -> result.putBoolean("passthrough", true);
            default -> {
                // There is nothing else to convert.
            }
        }
    }

    private void storageBlock(final String id, final CompoundTag data, final ServerLevel level) {
        LegacyItems.readId(data, "Id")
            .filter(uuid -> RefinedStorageApi.INSTANCE.getStorageRepository(level).get(uuid).isPresent())
            .ifPresentOrElse(
                uuid -> result.store("sid", UUIDUtil.CODEC, uuid),
                () -> LOGGER.warn("The contents of a legacy {} were not found, it will be empty", id)
            );
        if (id.contains("_fluid_")) {
            filter(data, fluids(data, "Filters", FILTER_SIZE));
        } else {
            filter(data, resources(items(data, "Inventory_0", FILTER_SIZE)));
        }
        storage(data);
    }

    private void diskInterface(final CompoundTag data) {
        final List<ItemStack> disks = items(data, "Inventory_4", DISK_INTERFACE_SIZE);
        disks.addAll(items(data, "Inventory_5", DISK_INTERFACE_SIZE));
        inventory("inv", disks);
        filter(data, "Inventory_1", FILTER_SIZE);
        filterMode(data);
        upgrades(items(data, "Inventory_3", UPGRADE_SIZE), UPGRADE_SIZE);
        result.putInt("tm", data.getIntOr("IOMode", 0));
    }

    private void itemInterface(final CompoundTag data) {
        result.putBoolean("fm", isFuzzy(data));
        container("rf", resources(items(data, "Inventory_1", INTERFACE_SIZE)));
        exported(resources(items(data, "Inventory_2", INTERFACE_SIZE)), items(data, "Inventory_0", INTERFACE_SIZE));
        upgrades(items(data, "Inventory_3", UPGRADE_SIZE), 1);
    }

    private void fluidInterface(final CompoundTag data) {
        container("rf", fluids(data, "Out", 1));
        final List<Optional<ResourceAmount>> contents = new ArrayList<>();
        contents.add(fluid(data.getCompoundOrEmpty("TankOut")));
        contents.add(fluid(data.getCompoundOrEmpty("TankIn")));
        while (contents.size() < INTERFACE_SIZE) {
            contents.add(Optional.empty());
        }
        exported(contents, items(data, "Inventory_1", 1));
        upgrades(items(data, "Inventory_0", UPGRADE_SIZE), 1);
    }

    // There is only a single inventory now, resources that were not requested are put in the network.
    private void exported(final List<Optional<ResourceAmount>> contents, final List<ItemStack> imported) {
        for (final ItemStack stack : imported) {
            if (stack.isEmpty()) {
                continue;
            }
            final int slot = contents.indexOf(Optional.<ResourceAmount>empty());
            if (slot == -1) {
                overflow.add(stack);
            } else {
                contents.set(slot, resource(stack));
            }
        }
        container("ei", contents);
    }

    private void crafter(final CompoundTag data) {
        inventory("patterns", items(data, "Inventory_0", 9));
        upgrades(items(data, "Inventory_1", UPGRADE_SIZE), UPGRADE_SIZE);
        result.putInt("lm", switch (data.getIntOr("Mode", 0)) {
            case 1 -> 4; // Unlocked by a signal
            case 2 -> 5; // Locked by a signal
            case 3 -> 1; // A pulse inserts the next set
            default -> 0;
        });
        result.putBoolean("locked", data.getBooleanOr("Locked", false));
        result.putBoolean("wp", data.getBooleanOr("WasPowered", false));
        data.getString("DisplayName").ifPresent(name ->
            store("CustomName", ComponentSerialization.CODEC, parseName(name)));
    }

    private Component parseName(final String json) {
        try {
            return ComponentSerialization.CODEC
                .parse(registries.createSerializationContext(JsonOps.INSTANCE), JsonParser.parseString(json))
                .result()
                .orElseGet(() -> Component.literal(json));
        } catch (final JsonParseException e) {
            return Component.literal(json);
        }
    }

    private void patternGrid(final CompoundTag data) {
        inventory("crafting_input", items(data, "Inventory_0", 9));
        final List<ItemStack> patterns = items(data, "Inventory_1", 2);
        inventory("pattern_input", patterns.subList(0, 1));
        inventory("pattern_output", patterns.subList(1, 2));
        result.putBoolean("fuzzy_mode", !data.getBooleanOr("Exact", false));
        result.putInt("processing", data.getBooleanOr("ProcessingPattern", false) ? 1 : 0);
        final List<Optional<ResourceAmount>> matrix = resources(items(data, "Inventory_3", MATRIX_SIZE * 2));
        final List<Optional<ResourceAmount>> fluids = fluids(data, "ProcessingMatrixFluids", MATRIX_SIZE * 2);
        for (int i = 0; i < matrix.size(); ++i) {
            if (matrix.get(i).isEmpty()) {
                matrix.set(i, fluids.get(i));
            }
        }
        container("processing_input", matrix.subList(0, MATRIX_SIZE));
        container("processing_output", matrix.subList(MATRIX_SIZE, MATRIX_SIZE * 2));
    }

    private void securityManager(final CompoundTag data) {
        final List<ItemStack> cards = items(data, "Inventory_0", SECURITY_CARDS_SIZE);
        ItemStack fallback = ItemStack.EMPTY;
        for (int i = 0; i < cards.size(); ++i) {
            final ItemStack card = cards.get(i);
            if (card.isEmpty() || card.has(DataComponents.INSTANCE.getSecurityCardBoundPlayer())) {
                continue;
            }
            // A card without a player applied to everyone else, the last one was used.
            if (!fallback.isEmpty()) {
                overflow.add(fallback);
            }
            fallback = card.transmuteCopy(Items.INSTANCE.getFallbackSecurityCard());
            cards.set(i, ItemStack.EMPTY);
        }
        inventory("sc", cards);
        inventory("fsc", List.of(fallback));
        // The card that was being edited.
        items(data, "Inventory_1", 1).stream().filter(card -> !card.isEmpty()).forEach(overflow::add);
    }

    private void storage(final CompoundTag data) {
        result.putInt("pri", data.getIntOr("Priority", 0));
        result.putInt("epri", data.getIntOr("Priority", 0));
        result.putInt("am", data.getIntOr("AccessType", 0));
        filterMode(data);
    }

    private void filterMode(final CompoundTag data) {
        // The identifiers are the other way around.
        result.putInt("fim", data.getIntOr("Mode", 1) == 0 ? 1 : 0);
    }

    private static boolean isFuzzy(final CompoundTag data) {
        return (data.getIntOr("Compare", 1) & 1) == 0;
    }

    private void filter(final CompoundTag data, final String itemsKey, final int size) {
        if (data.getIntOr("Type", 0) == 1) {
            // The importer had a typing error in its key.
            filter(data, fluids(data, data.contains("FLuidFilters") ? "FLuidFilters" : "FluidFilters", size));
        } else {
            filter(data, resources(items(data, itemsKey, size)));
        }
    }

    private void filter(final CompoundTag data, final List<Optional<ResourceAmount>> filters) {
        result.putBoolean("fm", isFuzzy(data));
        container("rf", filters.stream()
            .map(filter -> filter.map(resource -> new ResourceAmount(resource.resource(), 1)))
            .toList());
    }

    private void upgrades(final List<ItemStack> upgrades, final int size) {
        final List<ItemStack> kept = new ArrayList<>();
        for (final ItemStack upgrade : upgrades) {
            if (upgrade.isEmpty()) {
                continue;
            }
            if (kept.size() < size) {
                kept.add(upgrade);
            } else {
                overflow.add(upgrade);
            }
        }
        inventory("upgr", kept);
    }

    private List<ItemStack> items(final CompoundTag data, final String key, final int size) {
        return LegacyItems.parseInventory(data, key, size, dataVersion, registries);
    }

    private static List<Optional<ResourceAmount>> resources(final List<ItemStack> items) {
        final List<Optional<ResourceAmount>> resources = new ArrayList<>();
        items.forEach(stack -> resources.add(resource(stack)));
        return resources;
    }

    private static Optional<ResourceAmount> resource(final ItemStack stack) {
        return stack.isEmpty()
            ? Optional.empty()
            : Optional.of(new ResourceAmount(ItemResource.ofItemStack(stack), stack.getCount()));
    }

    private List<Optional<ResourceAmount>> fluids(final CompoundTag data, final String key, final int size) {
        final CompoundTag slots = data.getCompoundOrEmpty(key);
        final List<Optional<ResourceAmount>> resources = new ArrayList<>();
        for (int i = 0; i < size; ++i) {
            resources.add(fluid(slots.getCompoundOrEmpty("Slot_" + i)));
        }
        return resources;
    }

    private Optional<ResourceAmount> fluid(final CompoundTag tag) {
        return LegacyItems.createFluidAmount(tag).flatMap(amount -> ResourceCodecs.AMOUNT_CODEC
            .parse(registries.createSerializationContext(NbtOps.INSTANCE), amount)
            .resultOrPartial(error -> LOGGER.warn("Could not convert legacy fluid {}: {}", tag, error)));
    }

    private void container(final String key, final List<Optional<ResourceAmount>> contents) {
        store(key, ResourceCodecs.CONTAINER_CONTENTS_CODEC, new ResourceContainerContents(contents));
    }

    private void inventory(final String key, final List<ItemStack> items) {
        store(key, ItemContainerContents.CODEC, ItemContainerContents.fromItems(items));
    }

    private <T> void store(final String key, final Codec<T> codec, final T value) {
        codec.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), value)
            .resultOrPartial(error -> LOGGER.warn("Could not convert legacy {}: {}", key, error))
            .ifPresent(tag -> result.put(key, tag));
    }
}
