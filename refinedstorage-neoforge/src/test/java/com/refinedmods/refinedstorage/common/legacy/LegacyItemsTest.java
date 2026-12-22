package com.refinedmods.refinedstorage.common.legacy;

import com.refinedmods.refinedstorage.common.MinecraftIntegrationTest;
import com.refinedmods.refinedstorage.common.api.RefinedStorageApi;
import com.refinedmods.refinedstorage.common.autocrafting.PatternState;
import com.refinedmods.refinedstorage.common.content.DataComponents;
import com.refinedmods.refinedstorage.common.storage.FluidStorageVariant;
import com.refinedmods.refinedstorage.common.storage.ItemStorageVariant;

import java.util.Map;
import java.util.UUID;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import static com.refinedmods.refinedstorage.common.GameTestUtil.MOD_BLOCKS;
import static com.refinedmods.refinedstorage.common.GameTestUtil.MOD_ITEMS;
import static com.refinedmods.refinedstorage.common.util.IdentifierUtil.createIdentifier;

public final class LegacyItemsTest {
    private static final UUID ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private LegacyItemsTest() {
    }

    @MinecraftIntegrationTest
    public static void shouldFindRenamedContent(final GameTestHelper helper) {
        final Map<String, Item> expected = Map.of(
            "crafter", MOD_BLOCKS.getAutocrafter().getDefault().asItem(),
            "red_crafter", MOD_BLOCKS.getAutocrafter().get(DyeColor.RED).asItem(),
            "disk_manipulator", MOD_BLOCKS.getDiskInterface().getDefault().asItem(),
            "64k_fluid_storage_disk", MOD_ITEMS.getFluidStorageDisk(FluidStorageVariant.SIXTY_FOUR_B),
            "quartz_enriched_iron_block", MOD_BLOCKS.getQuartzEnrichedIronBlock().asItem()
        );
        expected.forEach((id, item) -> helper.assertValueEqual(
            BuiltInRegistries.ITEM.getValue(createIdentifier(id)),
            item,
            Component.literal(id)
        ));
        helper.succeed();
    }

    @MinecraftIntegrationTest
    public static void shouldConvertStorageDisk(final GameTestHelper helper) {
        final CompoundTag tag = new CompoundTag();
        tag.store("Id", UUIDUtil.CODEC, ID);
        final ItemStack disk = parse(helper, "1k_storage_disk", tag);
        helper.assertTrue(disk.is(MOD_ITEMS.getItemStorageDisk(ItemStorageVariant.ONE_K)), "Wrong item: " + disk);
        helper.assertValueEqual(
            disk.get(DataComponents.INSTANCE.getStorageReference()),
            ID,
            Component.literal("storage reference")
        );
        helper.assertFalse(
            disk.has(net.minecraft.core.component.DataComponents.CUSTOM_DATA),
            "Legacy data is still present"
        );
        helper.succeed();
    }

    @MinecraftIntegrationTest
    public static void shouldConvertCraftingPattern(final GameTestHelper helper) {
        final CompoundTag tag = new CompoundTag();
        tag.put("Input_0", item("minecraft:oak_log", 1));
        tag.putBoolean("Exact", true);
        final ItemStack pattern = parse(helper, "pattern", tag);
        final PatternState state = pattern.get(DataComponents.INSTANCE.getPatternState());
        helper.assertTrue(state != null, "Pattern state is missing");
        helper.assertTrue(
            pattern.has(DataComponents.INSTANCE.getCraftingPatternState()),
            "Crafting pattern is missing"
        );
        helper.assertTrue(
            RefinedStorageApi.INSTANCE
                .getPattern(pattern, helper.getLevel()).isPresent(),
            "Crafting pattern is not valid"
        );
        helper.succeed();
    }

    @MinecraftIntegrationTest
    public static void shouldConvertProcessingPattern(final GameTestHelper helper) {
        final CompoundTag tag = new CompoundTag();
        tag.putBoolean("Processing", true);
        tag.put("Input_0", item("minecraft:raw_iron", 2));
        tag.put("Output_0", item("minecraft:iron_ingot", 2));
        final ItemStack pattern = parse(helper, "pattern", tag);
        helper.assertTrue(
            RefinedStorageApi.INSTANCE
                .getPattern(pattern, helper.getLevel()).isPresent(),
            "Processing pattern is not valid"
        );
        helper.succeed();
    }

    private static CompoundTag item(final String id, final int count) {
        final CompoundTag item = new CompoundTag();
        item.putString("id", id);
        item.putByte("Count", (byte) count);
        return item;
    }

    private static ItemStack parse(final GameTestHelper helper, final String id, final CompoundTag tag) {
        final CompoundTag item = item("refinedstorage:" + id, 1);
        item.put("tag", tag);
        return LegacyItems.parse(item, LegacyItems.DATA_VERSION, helper.getLevel().registryAccess());
    }
}
