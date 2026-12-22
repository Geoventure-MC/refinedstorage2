package com.refinedmods.refinedstorage.common.legacy;

import com.refinedmods.refinedstorage.common.util.IdentifierUtil;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.resources.Identifier;
import net.minecraft.world.item.DyeColor;

import static com.refinedmods.refinedstorage.common.util.IdentifierUtil.createIdentifier;

/**
 * The content that Refined Storage 1 registered under another name.
 */
public final class LegacyIds {
    private static final Map<String, String> COLORED = Map.of(
        "crafter", "autocrafter",
        "crafter_manager", "autocrafter_manager",
        "crafting_monitor", "autocrafting_monitor",
        "disk_manipulator", "disk_interface",
        "fluid_grid", "grid"
    );
    private static final Map<Identifier, Identifier> BLOCKS = new LinkedHashMap<>();
    private static final Map<Identifier, Identifier> ITEMS = new LinkedHashMap<>();
    private static final Map<Identifier, Identifier> BLOCK_ENTITIES = new LinkedHashMap<>();

    static {
        COLORED.forEach((from, to) -> {
            add(BLOCKS, from, to);
            add(BLOCK_ENTITIES, from, to);
            for (final DyeColor color : DyeColor.values()) {
                // The light blue variant is the default one, and has no prefix.
                add(BLOCKS, color.getName() + "_" + from,
                    color == DyeColor.LIGHT_BLUE ? to : color.getName() + "_" + to);
            }
        });
        add(BLOCKS, "fluid_interface", "interface");
        add(BLOCK_ENTITIES, "fluid_interface", "interface");
        Map.of("64k", "64b", "256k", "256b", "1024k", "1024b", "4096k", "4096b").forEach((from, to) -> {
            add(BLOCKS, from + "_fluid_storage_block", to + "_fluid_storage_block");
            add(BLOCK_ENTITIES, from + "_fluid_storage_block", to + "_fluid_storage_block");
            add(ITEMS, from + "_fluid_storage_disk", to + "_fluid_storage_disk");
            add(ITEMS, from + "_fluid_storage_part", to + "_fluid_storage_part");
        });
        add(ITEMS, "crafting_upgrade", "autocrafting_upgrade");
        add(ITEMS, "wireless_fluid_grid", "wireless_grid");
        add(ITEMS, "creative_wireless_fluid_grid", "creative_wireless_grid");
        add(ITEMS, "wireless_crafting_monitor", "wireless_autocrafting_monitor");
        add(ITEMS, "creative_wireless_crafting_monitor", "creative_wireless_autocrafting_monitor");
        ITEMS.putAll(BLOCKS);
    }

    private LegacyIds() {
    }

    private static void add(final Map<Identifier, Identifier> map, final String from, final String to) {
        map.put(createIdentifier(from), createIdentifier(to));
    }

    public static Map<Identifier, Identifier> getBlocks() {
        return BLOCKS;
    }

    public static Map<Identifier, Identifier> getItems() {
        return ITEMS;
    }

    public static Map<Identifier, Identifier> getBlockEntities() {
        return BLOCK_ENTITIES;
    }

    static boolean isOurs(final String id) {
        return id.startsWith(IdentifierUtil.MOD_ID + ":");
    }

    static String path(final String id) {
        return id.substring(id.indexOf(':') + 1);
    }
}
